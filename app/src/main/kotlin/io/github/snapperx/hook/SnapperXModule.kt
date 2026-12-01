package io.github.snapperx.hook

import android.os.Build
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import io.github.snapperx.hook.api.HookArgumentTransform
import io.github.snapperx.hook.api.HookHost
import java.lang.reflect.Executable

/**
 * SnapperX Xposed entry point (modern libxposed API). Discovered by name via
 * `META-INF/xposed/java_init.list`. LSPosed constructs this class with the public no-arg constructor,
 * calls `attachFramework(base)` to wire the [XposedInterface] delegate, then delivers callbacks.
 *
 * This class is intentionally THIN: it only adapts the modern framework callbacks + `hook()` primitive
 * to a [HookHost], then hands off to [SnapperXCore]. All gating, profile-based resolution, and the
 * read-only H4 observer live in [SnapperXCore] / `:hook-xiaomi`.
 *
 * ── HARD RULES (AGENTS.md / docs/HOOKING.md) ──
 * - FAIL-SAFE: ANY exception / unresolved target / version mismatch => do nothing, native screenshot
 *   proceeds untouched. The native screenshot is the permanent escape hatch.
 * - Never hook raw Power/Volume KeyEvents. Never bypass FLAG_SECURE.
 * - Never run OCR/network here (host process). Never push large Bitmaps through ordinary Binder.
 * - Never write user pixels to logs.
 */
class SnapperXModule : XposedModule(), HookHost {

    override fun onPackageLoaded(param: PackageLoadedParam) {
        // TOP-LEVEL FAIL-SAFE: nothing below may propagate into the host process.
        try {
            if (!param.isFirstPackage) return
            // libxposed API 101 marks onPackageLoaded/defaultClassLoader as Android Q+. The shipped Xiaomi
            // adapter targets Android 16, but keep the runtime guard explicit for minSdk 26 and Lint.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
            SnapperXCore.install(this, param.packageName, param.defaultClassLoader, isHookEnabled())
        } catch (t: Throwable) {
            reportHookFailure("onPackageLoaded failed; native screenshot unaffected", t)
        }
    }

    // ── HookHost (modern libxposed wiring lives ONLY here) ─────────────────────────────────────────

    override fun logInfo(message: String) {
        try {
            log(Log.INFO, TAG, message)
        } catch (_: Throwable) {
            // Logging must never crash the host.
        }
    }

    override fun logError(message: String, error: Throwable?) {
        try {
            if (error != null) log(Log.ERROR, TAG, message, error) else log(Log.ERROR, TAG, message)
        } catch (_: Throwable) {
            // ignore
        }
    }

    override fun reportHookFailure(message: String, error: Throwable?) {
        val trippedNow = SnapperXCore.recordHookFailure()
        if (trippedNow) {
            logError("Circuit breaker tripped after repeated Hook failures; callbacks disabled for this process", error)
        } else {
            logError(message, error)
        }
    }

    private fun callbacksAllowed(): Boolean = !SnapperXCore.isCircuitBreakerTripped

    override fun observe(target: Executable, onResult: (Any?) -> Unit): Boolean =
        try {
            hook(target)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val result = chain.proceed()
                    if (callbacksAllowed()) {
                        try {
                            onResult(result)
                        } catch (t: Throwable) {
                            reportHookFailure("Observer callback failed; native result preserved", t)
                        }
                    }
                    result
                }
            true
        } catch (t: Throwable) {
            reportHookFailure("Failed to install observer on $target", t)
            false
        }

    override fun injectAfter(target: Executable, inject: (Any?) -> Unit): Boolean =
        try {
            hook(target)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val result = chain.proceed()
                    if (callbacksAllowed()) {
                        try {
                            inject(result)
                        } catch (t: Throwable) {
                            reportHookFailure("Key injection failed; native ActionBar unaffected", t)
                        }
                    }
                    result
                }
            true
        } catch (t: Throwable) {
            reportHookFailure("Failed to install injector on $target", t)
            false
        }

    override fun captureThis(target: Executable, onInstance: (Any?) -> Unit): Boolean =
        try {
            hook(target)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val result = chain.proceed()
                    if (callbacksAllowed()) {
                        try {
                            // After proceed() the constructor has finished, so the receiver is fully initialised.
                            onInstance(chain.thisObject)
                        } catch (t: Throwable) {
                            reportHookFailure("Receiver capture callback failed; native result preserved", t)
                        }
                    }
                    result
                }
            true
        } catch (t: Throwable) {
            reportHookFailure("Failed to install receiver capture on $target", t)
            false
        }

    override fun interceptBefore(target: Executable, interceptor: io.github.snapperx.hook.api.BeforeHookContext.() -> Unit): Boolean =
        try {
            hook(target)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    if (!callbacksAllowed()) return@intercept chain.proceed()
                    var skip = false
                    var replacement: Any? = null
                    val ctx = object : io.github.snapperx.hook.api.BeforeHookContext {
                        override val thisObject: Any? get() = chain.thisObject
                        override val args: Array<out Any?> get() = chain.args.toTypedArray()
                        override fun setResult(value: Any?) {
                            skip = true
                            replacement = value
                        }
                    }
                    try {
                        interceptor(ctx)
                    } catch (t: Throwable) {
                        // A failed interceptor must never alter/crash the host — original method proceeds.
                        reportHookFailure("Before-hook interceptor failed; original method proceeds", t)
                    }
                    if (skip) replacement else chain.proceed()
                }
            true
        } catch (t: Throwable) {
            reportHookFailure("Failed to install before-hook on $target", t)
            false
        }

    override fun transformArguments(
        target: Executable,
        transformer: (thisObject: Any?, args: Array<out Any?>) -> HookArgumentTransform?,
    ): Boolean =
        try {
            hook(target)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    if (!callbacksAllowed()) return@intercept chain.proceed()
                    val transformed = try {
                        transformer(chain.thisObject, chain.args.toTypedArray())
                    } catch (t: Throwable) {
                        reportHookFailure("Argument transformer failed; original arguments preserved", t)
                        null
                    }
                    if (transformed == null) return@intercept chain.proceed()
                    try {
                        chain.proceed(transformed.arguments)
                    } finally {
                        try {
                            transformed.onComplete()
                        } catch (t: Throwable) {
                            reportHookFailure("Argument-transform cleanup failed", t)
                        }
                    }
                }
            true
        } catch (t: Throwable) {
            reportHookFailure("Failed to install argument transformer on $target", t)
            false
        }

    override fun getPreference(name: String, key: String, defaultValue: Boolean): Boolean =
        try {
            getRemotePreferences(name).getBoolean(key, defaultValue)
        } catch (_: Throwable) {
            defaultValue
        }

    // ── internals ────────────────────────────────────────────────────────────────────────────────

    private fun isHookEnabled(): Boolean =
        try {
            getRemotePreferences(PREFS).getBoolean(KEY_HOOK_ENABLED, true)
        } catch (_: Throwable) {
            // Prefs unavailable (e.g. Settings not yet written / service not ready) => default ON.
            // Observation is read-only, so defaulting on is safe; an explicit OFF is always honoured.
            true
        }

    private companion object {
        const val TAG = "SnapperX"
        const val PREFS = "snapperx"
        const val KEY_HOOK_ENABLED = "hook_enabled"
    }
}
