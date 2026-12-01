package io.github.snapperx.hook.api

import java.lang.reflect.Executable

/**
 * A libxposed-free seam between ROM adapters (`:hook-xiaomi`) and the Xposed module (`:app`).
 *
 * Adapters describe WHAT to observe ([HookPoints]) and hand the host a plain Kotlin callback; the host
 * owns the actual `io.github.libxposed` wiring. This keeps `:hook-api` and `:hook-xiaomi` free of any
 * libxposed types, so they stay framework-agnostic and unit-testable.
 *
 * FAIL-SAFE CONTRACT: [observe] MUST NOT let a hook alter the host's behaviour. Implementations run the
 * original method, deliver its return value to `onResult` inside a swallow-all guard, and always return
 * the untouched original result to the host process. A `false` return means "could not install" — the
 * caller treats that as "keep native, disable this hook".
 */
interface HookHost {

    /** Structured info log. Never pass user pixels/OCR text/translation content (AGENTS.md red line). */
    fun logInfo(message: String)

    /** Structured error log; [error] optional. */
    fun logError(message: String, error: Throwable? = null)

    /**
     * Report an integrity failure in Hook installation or execution. Unlike [logError], this contributes to the
     * process-local circuit breaker. Expected compatibility fallback and OCR/translation availability failures
     * MUST use ordinary logging instead.
     */
    fun reportHookFailure(message: String, error: Throwable? = null)

    /**
     * Install a READ-ONLY around-observer on [target]. The host invokes the original method, passes its
     * return value to [onResult] (guarded — any throwable there is swallowed), then returns the original
     * result unchanged so the host sees behaviour identical to no hook at all.
     *
     * @return true if the observer was installed; false on any failure (caller keeps the native path).
     */
    fun observe(target: Executable, onResult: (Any?) -> Unit): Boolean

    /**
     * Install an after-hook on [target] that runs [inject] for its SIDE EFFECTS, then returns the host's
     * ORIGINAL result unchanged. Unlike [observe] (strictly read-only), [inject] is permitted to MUTATE the
     * view tree reachable from the result — this is exactly how the OCR / translate keys are added to the
     * native ActionBar (H6 / UI-INJECT).
     *
     * FAIL-SAFE: [inject] runs inside a swallow-all guard; any throwable is logged and ignored, and the
     * host still receives the untouched original result. A failed injection therefore leaves the native
     * ActionBar (and the whole screenshot flow) intact.
     *
     * @return true if the after-hook was installed; false on any failure (caller keeps the native ActionBar).
     */
    fun injectAfter(target: Executable, inject: (result: Any?) -> Unit): Boolean

    /**
     * Install a READ-ONLY after-hook on [target] that reports the RECEIVER (`this`) the host method/constructor
     * ran on. Used to obtain a live handle on Xiaomi's partial-screenshot controller by hooking its constructor
     * (IMG-CACHE-001 rev 2): the controller owns the full-screen source Bitmap and the selection listener, so the
     * OCR / translate keys can derive the cropped region AT CLICK TIME.
     *
     * WHY THIS EXISTS: Xiaomi computes the crop LAZILY — only on save/share — so observing the crop method
     * ([HookPoints.cropResult]) yields nothing while the user is still choosing what to do with the selection.
     * Device-verified: zero crop hits during a whole selection session.
     *
     * FAIL-SAFE: [onInstance] runs inside a swallow-all guard and receives the receiver only; the host's original
     * result is always returned untouched. Callers MUST hold the instance weakly — never keep the host's Activity/
     * controller (and therefore its Bitmaps) alive past its natural lifetime.
     *
     * @return true if installed; false on any failure (caller keeps the native path).
     */
    fun captureThis(target: Executable, onInstance: (Any?) -> Unit): Boolean

    /**
     * Install a before-hook on [target]. The [interceptor] runs BEFORE the original method and can inspect/modify
     * arguments or skip the original call entirely by calling [BeforeHookContext.setResult]. If [setResult] is NOT
     * called, the original method proceeds normally with the original arguments.
     *
     * FAIL-SAFE: [interceptor] runs inside a swallow-all guard; any throwable is logged and the original method
     * proceeds as if the hook was never there.
     *
     * @return true if installed; false on any failure (caller keeps the native behaviour).
     */
    fun interceptBefore(target: Executable, interceptor: BeforeHookContext.() -> Unit): Boolean

    /**
     * Install an around-hook that may replace the arguments passed to the original method, but may neither skip the
     * original nor replace its result. The host owns `proceed(...)` and invokes [HookArgumentTransform.onComplete]
     * in `finally`, so adapters can safely lend short-lived objects such as copied MotionEvents without coupling to
     * libxposed's Chain type.
     *
     * Returning null keeps the original argument array. Transformer failure also falls back to the original call;
     * the native host method always remains the final authority.
     */
    fun transformArguments(
        target: Executable,
        transformer: (thisObject: Any?, args: Array<out Any?>) -> HookArgumentTransform?,
    ): Boolean

    /**
     * Read a boolean preference from the module's remote shared preferences. Used by adapters to check user toggles
     * (e.g. force-partial-screenshot) at hook time without coupling to the Xposed framework.
     */
    fun getPreference(name: String, key: String, defaultValue: Boolean): Boolean
}

/** Replacement arguments plus a mandatory-safe cleanup callback run after the original method returns or throws. */
data class HookArgumentTransform(
    val arguments: Array<Any?>,
    val onComplete: () -> Unit = {},
)

/**
 * Context passed to a before-hook interceptor. Provides access to the call's receiver, arguments, and the ability
 * to skip the original method by setting a result.
 */
interface BeforeHookContext {
    /** The receiver (`this`) of the intercepted call, or null for static methods. */
    val thisObject: Any?

    /** The arguments passed to the intercepted call. */
    val args: Array<out Any?>

    /**
     * Skip the original method and return [value] to the caller instead. Once called, the original method does NOT run.
     * If never called, the original method proceeds normally.
     */
    fun setResult(value: Any?)
}
