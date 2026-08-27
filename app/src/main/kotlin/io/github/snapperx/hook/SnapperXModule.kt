package io.github.snapperx.hook

import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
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
            SnapperXCore.install(this, param.packageName, param.defaultClassLoader, isHookEnabled())
        } catch (t: Throwable) {
            logError("onPackageLoaded failed; native screenshot unaffected", t)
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

    override fun observe(target: Executable, onResult: (Any?) -> Unit): Boolean =
        try {
            hook(target)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val result = chain.proceed()
                    try {
                        onResult(result)
                    } catch (_: Throwable) {
                        // Observation must never alter the host's behaviour.
                    }
                    result
                }
            true
        } catch (t: Throwable) {
            logError("Failed to install observer on $target", t)
            false
        }

    override fun injectAfter(target: Executable, inject: (Any?) -> Unit): Boolean =
        try {
            hook(target)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val result = chain.proceed()
                    try {
                        inject(result)
                    } catch (t: Throwable) {
                        // A failed injection must never alter/crash the host — native ActionBar stays intact.
                        logError("Key injection failed; native ActionBar unaffected", t)
                    }
                    result
                }
            true
        } catch (t: Throwable) {
            logError("Failed to install injector on $target", t)
            false
        }

    override fun captureThis(target: Executable, onInstance: (Any?) -> Unit): Boolean =
        try {
            hook(target)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val result = chain.proceed()
                    try {
                        // After proceed() the constructor has finished, so the receiver is fully initialised.
                        onInstance(chain.thisObject)
                    } catch (_: Throwable) {
                        // Capturing must never alter the host's behaviour.
                    }
                    result
                }
            true
        } catch (t: Throwable) {
            logError("Failed to install receiver capture on $target", t)
            false
        }

    override fun interceptBefore(target: Executable, interceptor: io.github.snapperx.hook.api.BeforeHookContext.() -> Unit): Boolean =
        try {
            hook(target)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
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
                        logError("Before-hook interceptor failed; original method proceeds", t)
                    }
                    if (skip) replacement else chain.proceed()
                }
            true
        } catch (t: Throwable) {
            logError("Failed to install before-hook on $target", t)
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
