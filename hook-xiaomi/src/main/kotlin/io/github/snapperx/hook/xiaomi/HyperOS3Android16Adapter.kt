package io.github.snapperx.hook.xiaomi

import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Build
import android.os.Looper
import android.os.Message
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import android.widget.RadioGroup
import android.widget.RelativeLayout
import android.widget.TextView
import io.github.snapperx.feature.ocr.OcrText
import io.github.snapperx.feature.ocr.XiaomiTaiyiOcr
import io.github.snapperx.feature.ocr.XiaomiVisionOcr
import io.github.snapperx.feature.translate.NativeTranslateLauncher
import io.github.snapperx.hook.api.CroppedRegionCache
import io.github.snapperx.hook.api.HookArgumentTransform
import io.github.snapperx.hook.api.HookHost
import io.github.snapperx.hook.api.HookPoints
import io.github.snapperx.hook.api.RomEnvironment
import io.github.snapperx.hook.api.ScreenshotHookAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.lang.reflect.Constructor
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Properties

/**
 * Primary adapter for the first-target baseline:
 *   Xiaomi 13 `fuxi` · HyperOS OS3.0 · Android 16 (API 36) · com.miui.screenshot v1.6.2.18 (vc 10602018).
 *
 * Two responsibilities, both driven by the shipped version-keyed profile ([PROFILE_RESOURCE]):
 *  - **H4** — read-only observe the crop result + cache an immutable copy ([CroppedRegionCache]) as the OCR
 *    image source (IMG-CACHE-001).
 *  - **H6 / UI-INJECT** — after the native ActionBar ViewBinding is bound (`q2.C0713a.a(View)`), inject three
 *    keys (OCR / translate / screenshot) that reuse the native row and in-process screenshot flow.
 *
 * WHY NO DexKit IN THE HOST: LSPosed loads this module into com.miui.screenshot under a *restricted* linker
 * namespace (permitted_paths=/data:/mnt/expand), where DexKit's libdexkit.so cannot resolve its C++ deps —
 * and a full dex scan on the screenshot path violates the "Thin Hook" rule (AGENTS.md). So obfuscated symbols
 * are resolved OFFLINE (read-only RE) and shipped as a profile; at runtime we match versionCode, load the
 * class, *structurally verify* each signature, then hook. DexKit's job (profile generation) is offline (RE-004).
 *
 * FAIL-SAFE throughout: [resolve] never throws (empty [HookPoints] on failure); each hook installs only when
 * its target resolved; every injected-key action is guarded. Any failure — unknown version, symbol drift,
 * missing class/method, injection error — leaves the native screenshot completely untouched.
 */
class HyperOS3Android16Adapter internal constructor(
    private val selectedProfile: SelectedHookProfile?,
) : ScreenshotHookAdapter {

    constructor() : this(null)

    // One scope per host process (install runs once). Main dispatcher: click handlers touch views/toasts;
    // the suspend OCR call hops to IO internally (XiaomiVisionOcr.recognize).
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /**
     * The live partial-screenshot controller (`p2.o`), captured at its constructor (H7).
     *
     * WEAK ON PURPOSE: the controller holds the full-screen source Bitmap, so a strong reference would keep several
     * MB of the host's pixels (and its Context) alive after the screenshot UI closes. A cleared reference simply
     * means "no selection available" — the keys say so and the native flow is untouched.
     */
    @Volatile
    private var controllerRef: WeakReference<Any>? = null

    /**
     * Obfuscated taiyi `ocr_ner` client class name (`y3.a`), from the version-keyed profile. Null => taiyi OCR is
     * not provisioned for this ROM, so [recognizeCrop] uses only the `IVisionService` path. H8 / OCR-002.
     */
    @Volatile
    private var taiyiOcrClass: String? = null

    /**
     * The controller's own dismissal static (`p2.o.C(p2.o)`, the same path the native BACK key takes). Resolved by
     * name + shape in [resolveFromProfile]; null => the 翻译 key leaves the screenshot overlay open (user closes it
     * by hand — native unaffected). Invoked only on a successful translation launch, on the main thread.
     */
    @Volatile
    private var dismissMethod: Method? = null

    /**
     * The controller's `deactivate` flag-setter (`p2.o.c0(boolean)`, the unique (boolean)->void instance method):
     * flips the controller's "alive" flag to false. The native BACK path calls it BEFORE the dismissal static, and
     * it is load-bearing: [TakeScreenshotService.t] only clears its own `partial-screenshot-in-progress` state when
     * this flag is already false. Skipping it (calling [dismissMethod] alone) leaves the service thinking a partial
     * screenshot is still running, so the next trigger is rejected. Resolved STRUCTURALLY (unique shape), no name.
     */
    @Volatile
    private var deactivateMethod: Method? = null

    /**
     * The native "apply frosted background blur to a view" helper (`C2.d.h(View[])`, H9), resolved by shape alone.
     * The controller calls it on the four native action buttons; we call it on our three injected buttons so they get
     * the EXACT same MIUI blur instead of a flat grey icon_bg. Null => unresolved / drift => injected keys keep their
     * cloned icon_bg (which is what the natives themselves show when the device's blur feature is off).
     */
    @Volatile
    private var blurMethod: Method? = null

    /** Rectangle listener's `d(): Rect`, paired with H3 `onTouch` for coordinate-only edge snapping. */
    @Volatile
    private var selectionRectMethod: Method? = null

    /** One UI-thread gesture session; reset on every DOWN and whenever the screenshot session closes. */
    private val rectangleEdgeSnap = RectangleEdgeSnapSession()

    /** True only when H3 can also provide reliable selection gesture boundaries to the portrait action rail. */
    @Volatile
    private var selectionInteractionHookInstalled = false

    /** Current portrait rail state; null for landscape, fallback layouts, and closed screenshot sessions. */
    @Volatile
    private var persistentActionVisibilityState: PersistentActionVisibilityState? = null

    /**
     * H10 force-partial — the real screenshot message dispatcher: TakeScreenshotService's inner Handler
     * (`TakeScreenshotService$e#handleMessage(Message)`, the class `onBind` returns `new Messenger(f8385j)`
     * for). We rewrite msg.what 1 (fullscreen) → 3 (region) in a before-hook and let the original method run,
     * so power+volume-down reuses the EXACT native region-screenshot path — including the static `f8374m`
     * "partial in progress" init that a direct call to method A cannot replicate (that's why the earlier
     * "hook method B → reflectively call A" attempt showed no UI and raised "无法保存屏幕截图").
     */
    /** The live Xiaomi screenshot dispatcher captured by H10; weak so the service lifecycle remains native-owned. */
    @Volatile
    private var screenshotDispatcherRef: WeakReference<Handler>? = null

    /** One-shot cross-thread marker for the framework request emitted by H11. */
    private val nativeFullscreenRequest = OneShotForcePartialBypass()

    /** True only after H10's before-hook is live; H11 must not close the overlay without its one-shot bypass. */
    @Volatile
    private var forcePartialInstalled = false

    override fun canHandle(env: RomEnvironment): Boolean =
        env.hyperOsVersion?.startsWith("OS3") == true && env.sdkInt >= 34

    override fun resolve(env: RomEnvironment, classLoader: ClassLoader, host: HookHost): HookPoints =
        try {
            resolveFromProfile(env, classLoader, host)
        } catch (t: Throwable) {
            host.reportHookFailure("Profile resolve failed; disabling interception (native screenshot unaffected)", t)
            HookPoints()
        }

    private fun resolveFromProfile(env: RomEnvironment, classLoader: ClassLoader, host: HookHost): HookPoints {
        val profile = loadProfile(host) ?: run {
            host.logInfo("No bundled hook profile found; staying fully native")
            return HookPoints()
        }

        // Version gating: obfuscated symbols are version-bound. If we KNOW the running versionCode and it
        // differs from the profile's, do not risk a mismatched hook — stay native (a future profile / RE-004
        // resolver covers new versions). Unknown (0) falls through to structural verification, itself a gate.
        if (
            selectedProfile?.matchMode != ProfileMatchMode.STRUCTURAL_ALIAS &&
            !matchesHookProfileVersion(env.screenshotVersionCode, profile.versionCode)
        ) {
            host.logInfo(
                "Screenshot vc=${env.screenshotVersionCode} != profile vc=${profile.versionCode}; " +
                    "no verified profile, staying fully native",
            )
            return HookPoints()
        }

        // H8 — the OCR client class is loaded lazily at click time (in XiaomiTaiyiOcr); here we only carry its
        // profile name forward once the versionCode gate has passed.
        taiyiOcrClass = profile.taiyiOcrClass?.also { host.logInfo("H8 taiyi OCR client: $it [vc=$profileVc]") }

        val crop = resolveMethod(
            classLoader, profile.cropClass, profile.cropMethod, profile.cropReturn, profile.cropParams, "H4 crop", host,
        )
        val binder = if (profile.actionbarClass != null) {
            resolveMethod(
                classLoader, profile.actionbarClass, profile.actionbarMethod!!, profile.actionbarReturn!!,
                profile.actionbarParams!!, "H6 actionbar", host,
            )
        } else {
            null
        }
        val selectionTouch = if (profile.selectionClass != null) {
            resolveMethod(
                classLoader, profile.selectionClass, profile.selectionMethod!!, profile.selectionReturn!!,
                profile.selectionParams!!, "H3 rectangle touch", host,
            )
        } else {
            null
        }
        selectionRectMethod = selectionTouch?.declaringClass?.declaredMethods?.singleOrNull {
            !Modifier.isStatic(it.modifiers) && it.parameterCount == 0 && it.returnType == Rect::class.java
        }?.also {
            it.isAccessible = true
            host.logInfo("H3 rectangle bounds resolved: ${it.declaringClass.name}#${it.name}() -> Rect")
        }
        if (selectionTouch != null && selectionRectMethod == null) {
            host.logInfo("H3 rectangle bounds unresolved; magnetic edges disabled")
        }
        val controllerInit = if (profile.controllerClass != null) {
            resolveConstructor(classLoader, profile.controllerClass, profile.controllerParams!!, "H7 controller", host)
        } else {
            null
        }
        // H7 dismiss — only meaningful when the controller itself resolved. Resolved here (once) and stored; invoked
        // by the 翻译 key. Name + shape, since the class has several `(p2.o) -> void` statics.
        dismissMethod = if (controllerInit != null && profile.controllerDismiss != null) {
            resolveMethod(
                classLoader, profile.controllerClass!!, profile.controllerDismiss!!, profile.controllerDismissReturn!!,
                profile.controllerDismissParams!!, "H7 dismiss", host,
            )
        } else {
            null
        }
        // H7 deactivate — the controller's unique (boolean)->void instance method, resolved by shape alone (no name).
        // Called BEFORE dismissMethod so TakeScreenshotService sees the controller as inactive and resets its own
        // "partial screenshot in progress" state (otherwise the next region-screenshot trigger is rejected).
        deactivateMethod = if (controllerInit != null) {
            resolveDeactivate(classLoader, profile.controllerClass!!, host)
        } else {
            null
        }
        // H9 blur — the native frosted-background helper, resolved by shape alone (only the class is version-keyed).
        // Purely cosmetic: unresolved => our injected keys simply show the cloned icon_bg. Never gates the hook.
        blurMethod = if (profile.blurClass != null) resolveBlur(classLoader, profile.blurClass, host) else null

        // H10 force-partial — rewrite msg.what in the message dispatcher (TakeScreenshotService$e#handleMessage).
        val screenshotDispatcher = if (profile.handlerClass != null) {
            resolveMethod(
                classLoader, profile.handlerClass, profile.handlerMethod!!, profile.handlerReturn!!,
                profile.handlerParams!!, "H10 handleMessage", host,
            )
        } else {
            null
        }

        val criticalTargets = listOf(
            "crop" to crop,
            "actionbar" to binder,
            "selection" to selectionTouch,
            "controller" to controllerInit,
            "dismiss" to dismissMethod,
            "dispatcher" to screenshotDispatcher,
        )
        val missingCritical = criticalTargets.filter { it.second == null }.map { it.first }
        if (missingCritical.isNotEmpty()) {
            host.logInfo(
                "H3 profile=${selectedProfile?.profile?.id ?: "legacy-$profileVc"} " +
                    "missing core targets=${missingCritical.joinToString()}; zero hooks installed",
            )
            return HookPoints()
        }

        return HookPoints(
            screenshotDispatcher = screenshotDispatcher,
            selectionChanged = selectionTouch,
            cropResult = crop,
            actionBarBinder = binder,
            partialControllerInit = controllerInit,
        )
    }

    /**
     * Load [className] and return the constructor whose parameter types match [paramTypeNames] exactly, or — if
     * none does — a UNIQUE constructor with the right arity. Never throws; null => stay native for this hook.
     */
    private fun resolveConstructor(
        classLoader: ClassLoader,
        className: String,
        paramTypeNames: List<String>,
        label: String,
        host: HookHost,
    ): Constructor<*>? {
        val clazz = try {
            classLoader.loadClass(className)
        } catch (t: Throwable) {
            host.logInfo("$label: class '$className' not present (version drift?); staying native for this hook")
            return null
        }
        val wanted = paramTypeNames.map(::canonicalHookTypeName)
        val ctors = clazz.declaredConstructors
        ctors.firstOrNull { c ->
            c.parameterTypes.size == wanted.size && c.parameterTypes.withIndex().all { (i, p) -> p.name == wanted[i] }
        }?.let {
            host.logInfo(
                "$label resolved: $className#<init>(${it.parameterTypes.joinToString { p -> p.simpleName }}) " +
                    "[vc=$profileVc]",
            )
            return it
        }
        val byArity = ctors.filter { it.parameterTypes.size == wanted.size }
        return when (byArity.size) {
            1 -> byArity[0].also {
                host.logInfo("$label: exact params not found; matched unique <init> by arity=${wanted.size}")
            }
            else -> {
                host.logInfo("$label: no unique constructor in '$className'; staying native for this hook")
                null
            }
        }
    }

    /**
     * Load [className] and return the method matching [methodName] + exact signature, or — failing that — a
     * UNIQUE structural match (same return + param types). The structural check is the real safety gate: no
     * match => null => stay native for this hook. Never throws.
     */
    private fun resolveMethod(
        classLoader: ClassLoader,
        className: String,
        methodName: String,
        returnTypeName: String,
        paramTypeNames: List<String>,
        label: String,
        host: HookHost,
    ): Method? {
        val clazz = try {
            classLoader.loadClass(className)
        } catch (t: Throwable) {
            host.logInfo("$label: class '$className' not present (version drift?); staying native for this hook")
            return null
        }
        val wanted = paramTypeNames.map(::canonicalHookTypeName)

        fun Method.matchesShape(): Boolean =
            returnType.name == returnTypeName &&
                parameterTypes.size == wanted.size &&
                parameterTypes.withIndex().all { (i, p) -> p.name == wanted[i] }

        clazz.declaredMethods.firstOrNull { it.name == methodName && it.matchesShape() }?.let {
            host.logInfo(
                "$label resolved: ${clazz.name}#${it.name}" +
                    "(${it.parameterTypes.joinToString { p -> p.simpleName }}) -> ${it.returnType.simpleName} " +
                    "[vc=${profileVc}]",
            )
            return it
        }
        val byShape = clazz.declaredMethods.filter { it.matchesShape() }
        return when (byShape.size) {
            1 -> byShape[0].also {
                host.logInfo("$label: '$methodName' not found by name; matched unique '${it.name}' by signature")
            }
            else -> {
                host.logInfo("$label: no unique structural match in '$className'; staying native for this hook")
                null
            }
        }
    }

    /**
     * Resolve the controller's `deactivate` flag-setter — the single non-static `(boolean) -> void` method
     * (`p2.o.c0` on vc 10602018). Structural match by shape only (no obfuscated name): it is the sole method with
     * that shape, so a name would only add drift risk. Null on ambiguity/drift => the dismissal still runs but the
     * service state may not fully reset (harmless — the native path is untouched and the user can re-trigger after
     * the service times out).
     */
    private fun resolveDeactivate(classLoader: ClassLoader, className: String, host: HookHost): Method? {
        val clazz = try {
            classLoader.loadClass(className)
        } catch (t: Throwable) {
            return null
        }
        val m = clazz.declaredMethods.singleOrNull {
            !Modifier.isStatic(it.modifiers) &&
                it.returnType == java.lang.Void.TYPE &&
                it.parameterTypes.size == 1 &&
                it.parameterTypes[0] == java.lang.Boolean.TYPE
        }
        if (m != null) {
            host.logInfo("H7 deactivate resolved: ${clazz.name}#${m.name}(boolean) -> void")
        } else {
            host.logInfo("H7 deactivate unresolved: no unique (boolean)->void instance method; dismiss still runs")
        }
        return m
    }

    /**
     * Resolve the native frosted-blur helper (`C2.d.h(View[])` on vc 10602018) — the single STATIC `(View[]) -> void`
     * method in the class. Matched by shape ALONE (no obfuscated name in the profile), so it survives method-name
     * churn as long as the class name holds. Null on ambiguity/drift/missing class => injected keys keep their cloned
     * icon_bg (identical to native buttons when the blur feature is off). Purely cosmetic; never affects the hook.
     */
    private fun resolveBlur(classLoader: ClassLoader, className: String, host: HookHost): Method? {
        val clazz = try {
            classLoader.loadClass(className)
        } catch (t: Throwable) {
            host.logInfo("H9 blur: class '$className' not present (version drift?); injected keys use flat icon_bg")
            return null
        }
        val viewArrayType = Array<View>::class.java // View[].class — the helper's varargs parameter erases to this
        val m = clazz.declaredMethods.singleOrNull {
            Modifier.isStatic(it.modifiers) &&
                it.returnType == java.lang.Void.TYPE &&
                it.parameterTypes.size == 1 &&
                it.parameterTypes[0] == viewArrayType
        }
        if (m != null) {
            m.isAccessible = true
            host.logInfo("H9 blur resolved: ${clazz.name}#${m.name}(View[]) -> void [vc=$profileVc]")
        } else {
            host.logInfo("H9 blur unresolved: no unique static (View[])->void in '$className'; injected keys use flat icon_bg")
        }
        return m
    }

    override fun install(points: HookPoints, host: HookHost) {
        installCropObserver(points, host)
        installControllerCapture(points, host)
        installDismissCleanup(host)
        installRectangleEdgeSnap(points, host)
        installKeyInjection(points, host)
        installForcePartial(points, host)
    }

    private fun clearScreenshotSession(reason: String, host: HookHost) {
        controllerRef = null
        rectangleEdgeSnap.reset()
        persistentActionVisibilityState?.reset()
        persistentActionVisibilityState = null
        CroppedRegionCache.clear()
        host.logInfo("crop session cleared ($reason)")
    }

    /**
     * H3 — feed Xiaomi's rectangle listener a short-lived MotionEvent copy whose local coordinates snap to the
     * four edges. The native listener remains responsible for hit-testing, minimum size, drawing and crop geometry.
     */
    private fun installRectangleEdgeSnap(points: HookPoints, host: HookHost) {
        selectionInteractionHookInstalled = false
        val target = points.selectionChanged
        val rectMethod = selectionRectMethod
        if (target == null || rectMethod == null) {
            host.logInfo("H3 magnetic edges unresolved; native rectangle interaction retained")
            return
        }
        val installed = host.transformArguments(target) { receiver, args ->
            val view = args.getOrNull(0) as? View ?: return@transformArguments null
            val event = args.getOrNull(1) as? MotionEvent ?: return@transformArguments null
            if (receiver == null) return@transformArguments null

            val action = when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> SnapMotion.DOWN
                MotionEvent.ACTION_MOVE -> SnapMotion.MOVE
                MotionEvent.ACTION_UP -> SnapMotion.UP
                MotionEvent.ACTION_CANCEL -> SnapMotion.CANCEL
                else -> SnapMotion.OTHER
            }
            val railState = persistentActionVisibilityState
            when (action) {
                SnapMotion.DOWN -> railState?.let {
                    it.onGestureStart()
                    host.logInfo("H3/H6 rail gesture started; persistent actions follow native hide animation")
                    view.postInvalidateOnAnimation()
                }
                SnapMotion.UP, SnapMotion.CANCEL -> if (railState != null) {
                    // Xiaomi's wrapper starts its SHOW animation only after the shape listener returns on ACTION_UP.
                    // Post the state transition so Close/Screenshot observe that same native animation frame.
                    view.post {
                        if (persistentActionVisibilityState !== railState) return@post
                        val hasValidSelection = try {
                            val selection = rectMethod.invoke(receiver) as? Rect
                            selection != null && selection.width() >= MIN_CROP_PX && selection.height() >= MIN_CROP_PX
                        } catch (t: Throwable) {
                            host.reportHookFailure("H3/H6: failed to read selection after gesture", t)
                            false
                        }
                        railState.onGestureEnd(hasValidSelection)
                        host.logInfo("H3/H6 rail gesture ended; validSelection=$hasValidSelection")
                        view.postInvalidateOnAnimation()
                    }
                }
                SnapMotion.MOVE, SnapMotion.OTHER -> Unit
            }
            if (event.pointerCount != 1) {
                rectangleEdgeSnap.reset()
                return@transformArguments null
            }
            val rect = rectMethod.invoke(receiver) as? Rect
            val bounds = rect?.let { SelectionBounds(it.left, it.top, it.right, it.bottom) }
            val snapped = rectangleEdgeSnap.transform(
                action = action,
                x = event.x,
                y = event.y,
                viewWidth = view.width,
                viewHeight = view.height,
                bounds = bounds,
                enterPx = dp(view.context, EDGE_SNAP_ENTER_DP),
                exitPx = dp(view.context, EDGE_SNAP_EXIT_DP),
            )
            if (snapped.x == event.x && snapped.y == event.y) return@transformArguments null

            val adjusted = MotionEvent.obtain(event).apply { setLocation(snapped.x, snapped.y) }
            val replacement = Array<Any?>(args.size) { index -> args[index] }
            replacement[1] = adjusted
            HookArgumentTransform(replacement) { adjusted.recycle() }
        }
        selectionInteractionHookInstalled = installed
        host.logInfo(
            if (installed) {
                "H3 magnetic edges installed (enter=${EDGE_SNAP_ENTER_DP}dp exit=${EDGE_SNAP_EXIT_DP}dp)"
            } else {
                "H3 magnetic edges install failed; native rectangle interaction retained"
            },
        )
    }

    /** Observe Xiaomi's own BACK/dismiss path so every close route releases the session crop. */
    private fun installDismissCleanup(host: HookHost) {
        val target = dismissMethod ?: run {
            host.logInfo("H7 dismiss unresolved; session still clears on next request/controller")
            return
        }
        val installed = host.observe(target) {
            clearScreenshotSession("native dismiss", host)
        }
        host.logInfo(if (installed) "H7 dismiss cleanup installed" else "H7 dismiss cleanup install failed")
    }

    /**
     * H10 — reroute native full-screen screenshot (power+volume-down) to region-selection by rewriting msg.what
     * in TakeScreenshotService's real dispatcher (`TakeScreenshotService$e#handleMessage`).
     *
     * Device-verified from jadx-debug decompile of handleMessage: case 1/2/4 → method B (fullscreen);
     * case 3/5 → method A (region), and ONLY that branch does `f8374m = true` + `v(message)` before calling A —
     * the static "partial in progress" init a direct reflective call to A cannot set. So we rewrite 1 → 3 and
     * let the original handleMessage run its own case-3 body. Never setResult.
     */
    private fun installForcePartial(points: HookPoints, host: HookHost) {
        val hm = points.screenshotDispatcher
        if (hm == null) {
            host.logInfo("H10 force-partial: handleMessage unresolved; feature disabled")
            return
        }
        val installed = host.interceptBefore(hm) {
            (thisObject as? Handler)?.let { screenshotDispatcherRef = WeakReference(it) }
            val message = args.getOrNull(0) as? Message ?: return@interceptBefore
            val originalWhat = message.what
            try {
                val what = originalWhat
                // Power+volume-down sends what=0 with the real type in message.obj.getType() (handleMessage's
                // `if (i5 == 0) i5 = obj.getType()` branch). Read it to know what the native dispatcher will see.
                val obj = message.obj
                val objType = if (obj != null) {
                    try {
                        obj.javaClass.getMethod("getType").invoke(obj) as? Int
                    } catch (t: Throwable) {
                        null
                    }
                } else {
                    null
                }
                val effectiveWhat = effectiveScreenshotType(what, objType)
                if (effectiveWhat in 1..5) {
                    clearScreenshotSession("new request type=$effectiveWhat", host)
                }
                host.logInfo("H10 handleMessage: what=$what obj=${obj?.javaClass?.name ?: "null"} getType=$objType")
                // Fullscreen entry = what==1 directly, or what==0 with obj.getType()==1. Rewrite to 3 (region) so
                // the native dispatcher's switch takes case 3 and runs its own f8374m=true + v() + A() init.
                val bypassForcePartial = effectiveWhat == 1 && nativeFullscreenRequest.consumeIfArmed()
                val rewrittenWhat = forcePartialMessageWhat(what, objType, bypassForcePartial)
                if (rewrittenWhat != null) {
                    message.what = rewrittenWhat
                    host.logInfo("H10 HIT: rewrote what $what→3 (fullscreen→region), proceeding native dispatcher")
                } else if (bypassForcePartial && effectiveWhat == 1) {
                    host.logInfo("H10 BYPASS: H11 internal request proceeding as native fullscreen")
                }
            } catch (t: Throwable) {
                message.what = originalWhat
                host.reportHookFailure("H10: rewrite failed; restored original request and proceeding native", t)
            }
            // Never setResult: the original handleMessage must run its own case-3 body (f8374m=true, v(), A()).
        }
        forcePartialInstalled = installed
        host.logInfo(if (installed) "H10 force-partial installed" else "H10 force-partial install failed")
    }

    /**
     * H7 — capture the partial-screenshot controller instance so the keys can derive the crop at CLICK time.
     * Held weakly: the controller owns the full-screen Bitmap and must die with the host's screenshot session.
     */
    private fun installControllerCapture(points: HookPoints, host: HookHost) {
        val target = points.partialControllerInit ?: run {
            host.logInfo("H7 controller unresolved; keys fall back to the crop cache")
            return
        }
        val installed = host.captureThis(target) { instance ->
            if (instance != null) {
                // H6's binding callback runs inside this constructor and has already created the portrait rail
                // state by the time captureThis observes the completed instance. Clearing the whole session here
                // used to null that freshly-created state, so H3 DOWN/UP could never switch Close/Screenshot out of
                // FORCE_VISIBLE. A new request/native dismiss already owns full UI-state cleanup; controller capture
                // only invalidates image/gesture data belonging to the previous controller.
                rectangleEdgeSnap.reset()
                CroppedRegionCache.clear()
                controllerRef = WeakReference(instance)
                host.logInfo("H7 HIT: controller captured (${instance.javaClass.name}); crop/gesture data reset")
            }
        }
        host.logInfo(if (installed) "H7 capture installed" else "H7 capture install failed (keys use crop cache)")
    }

    private fun installCropObserver(points: HookPoints, host: HookHost) {
        val target = points.cropResult ?: run {
            host.logInfo("H4 target unresolved; no crop observer (native screenshot unaffected)")
            return
        }
        val installed = host.observe(target) { result ->
            // Type/dimensions are logged (never pixels — AGENTS.md). Additionally, IMG-CACHE-001: keep an
            // immutable in-process COPY of the crop so the H6 keys can read it without any IPC. The copy
            // stays in this process' heap and is never logged/persisted.
            val bmp = result as? Bitmap
            if (bmp != null) {
                host.logInfo("H4 HIT: Bitmap ${bmp.width}x${bmp.height} config=${bmp.config} mutable=${bmp.isMutable}")
                val cached = CroppedRegionCache.put(bmp)
                host.logInfo(if (cached) "H4 crop cached for OCR keys" else "H4 crop cache skipped (recycled/copy failed)")
            } else {
                host.logInfo("H4 HIT: non-Bitmap result type=${result?.javaClass?.name ?: "null"}")
            }
        }
        host.logInfo(if (installed) "H4 observer installed" else "H4 observer install failed (native screenshot unaffected)")
    }

    // ── on-demand crop (H7): derive the selected region AT CLICK TIME ────────────────────────────────

    /**
     * The pixels the user has selected, resolved at click time.
     *
     * Xiaomi crops lazily (only on save/share), so the H4 cache is normally EMPTY while the selection UI is still
     * open — that was the "no cached crop" bug. So we ask the captured controller instead, reusing Xiaomi's OWN
     * crop routine, and only fall back to the cache.
     *
     * All members are resolved STRUCTURALLY (unique field/method by TYPE, never by obfuscated name):
     *  1. the controller's single Bitmap field       -> full-screen source
     *  2. its single View.OnTouchListener field      -> selection listener (`r2.d`)
     *  3. that listener's `(Bitmap) -> Bitmap`       -> Xiaomi's crop, shape mask included
     *  4. fallback: its `() -> Rect` + createBitmap  -> rectangular crop, if the crop method drifts
     *
     * Returns null when nothing is selected yet or the shape drifted; the caller then tells the user, and the
     * native flow is entirely unaffected. Never throws. A non-null result is a caller-owned immutable snapshot;
     * the OCR/translation action must recycle it in `finally`.
     */
    private fun currentCrop(host: HookHost): Bitmap? {
        val controller = controllerRef?.get()
        if (controller == null) {
            host.logInfo("crop: no controller captured; trying cache")
            return CroppedRegionCache.snapshot()
        }
        return try {
            val source = uniqueFieldValue(controller, Bitmap::class.java) as? Bitmap
            val listener = uniqueFieldValue(controller, View.OnTouchListener::class.java)
            if (source == null || source.isRecycled || listener == null) {
                host.logInfo(
                    "crop: source=${if (source == null) "null" else "${source.width}x${source.height}"} " +
                        "listener=${listener != null}; trying cache",
                )
                return CroppedRegionCache.snapshot()
            }
            val derived = cropViaListener(listener, source, host)
                ?: cropViaRect(listener, source, host)
            if (derived == null) return CroppedRegionCache.snapshot()
            try {
                immutableActionSnapshot(derived) ?: CroppedRegionCache.snapshot()
            } finally {
                // This Bitmap was created by our reflective crop invocation. The host owns [source],
                // while the action owns only the immutable snapshot returned above.
                if (derived !== source && !derived.isRecycled) runCatching { derived.recycle() }
            }
        } catch (t: Throwable) {
            host.reportHookFailure("crop: derivation failed; trying cache", t)
            CroppedRegionCache.snapshot()
        }
    }

    /** Caller-owned immutable copy; the OCR/translation action recycles it in its finally block. */
    private fun immutableActionSnapshot(source: Bitmap): Bitmap? = try {
        if (source.isRecycled) null else source.copy(Bitmap.Config.ARGB_8888, false)
    } catch (_: Throwable) {
        null
    }

    /** Xiaomi's own crop: the listener's unique `(Bitmap) -> Bitmap` method (`r2.d#b`), shape mask included. */
    private fun cropViaListener(listener: Any, source: Bitmap, host: HookHost): Bitmap? {
        val m = listener.javaClass.methods.firstOrNull {
            it.returnType == Bitmap::class.java &&
                it.parameterTypes.size == 1 && it.parameterTypes[0] == Bitmap::class.java
        } ?: return null
        return try {
            m.isAccessible = true
            (m.invoke(listener, source) as? Bitmap)?.takeUnless { it.isRecycled }?.also {
                host.logInfo("crop: derived via listener ${it.width}x${it.height}")
            }
        } catch (t: Throwable) {
            host.logInfo("crop: listener crop threw (${t.javaClass.simpleName}); trying rect fallback")
            null
        }
    }

    /** Fallback: the listener's unique `() -> Rect` selection bounds (`r2.d#d`), clamped to the source. */
    private fun cropViaRect(listener: Any, source: Bitmap, host: HookHost): Bitmap? {
        val m = listener.javaClass.methods.firstOrNull {
            it.returnType == Rect::class.java && it.parameterCount == 0
        } ?: return null
        return try {
            m.isAccessible = true
            val r = m.invoke(listener) as? Rect ?: return null
            val left = r.left.coerceIn(0, source.width)
            val top = r.top.coerceIn(0, source.height)
            val right = r.right.coerceIn(left, source.width)
            val bottom = r.bottom.coerceIn(top, source.height)
            if (right - left < MIN_CROP_PX || bottom - top < MIN_CROP_PX) {
                host.logInfo("crop: selection too small (${right - left}x${bottom - top})")
                return null
            }
            Bitmap.createBitmap(source, left, top, right - left, bottom - top).also {
                host.logInfo("crop: derived via rect ${it.width}x${it.height}")
            }
        } catch (t: Throwable) {
            host.logInfo("crop: rect fallback threw (${t.javaClass.simpleName})")
            null
        }
    }

    /** Value of the receiver's ONLY field assignable to [type], or null if absent/ambiguous (drift guard). */
    private fun uniqueFieldValue(target: Any, type: Class<*>): Any? {
        val fields = target.javaClass.declaredFields.filter { type.isAssignableFrom(it.type) }
        val field = fields.singleOrNull() ?: return null
        return try {
            field.isAccessible = true
            field.get(target)
        } catch (_: Throwable) {
            null
        }
    }

    private fun installKeyInjection(points: HookPoints, host: HookHost) {
        val binder = points.actionBarBinder ?: run {
            host.logInfo("H6 binder unresolved; no keys injected (native ActionBar unaffected)")
            return
        }
        val installed = host.injectAfter(binder) { binding -> injectKeys(binding, host) }
        host.logInfo(if (installed) "H6 injector installed" else "H6 injector install failed (native ActionBar unaffected)")
    }

    // ── UI injection (H6) ──────────────────────────────────────────────────────────────────────────

    /**
     * Inject the three keys DIRECTLY INTO Xiaomi's native action bar:
     *  - portrait: a right-side text-button rail; when structurally safe, Xiaomi's original Cancel view is moved
     *    into it as the first cell (Close → Screenshot → native four → OCR → Translate)
     *  - landscape (and portrait safety fallback): the existing seven-key bottom row with in-button text
     *
     * ── HOW THE OLD "DRIFT" BUG IS AVOIDED ──
     * partial_screenshot.xml lays the four native buttons out as a `layout_toEndOf` chain inside a bar whose
     * `gravity=center_horizontal` centres the WHOLE group. An earlier build added a floating child here and it
     * "drifted" because that centred group silently re-measured when the natives flipped invisible→visible. This
     * version embraces the chain instead of fighting it: the three new buttons are appended to the SAME chain
     * (识别 → 翻译 → 截图 after btn_save), so the bar centres all seven together. Normal foreground icons are
     * cleared and the native-style labels are aligned inside each cell; OCR/translate temporarily reuse the
     * ImageView foreground for their loading ring.
     *
     * Seven native-size buttons do not fit a ~393dp screen, so [layoutMetrics] tightens the inter-button gap first
     * and then uniformly shrinks all seven buttons as needed. The natives ship
     * `visibility=invisible` until a selection exists AND fade/scale in when it is confirmed, so each new view clones
     * its native template's chrome ([makeKeyButton]/[makeKeyLabel]) and rides the native button's live entrance/exit
     * animation ([mirrorReveal]) — not just its final visibility — so all seven appear and disappear as one.
     *
     * Fail-safe: a single missing native button aborts the whole injection (native bar untouched); every mutation
     * is guarded and idempotent (a re-inflate re-runs cleanly; a tagged key short-circuits a double add).
     */
    private fun injectKeys(binding: Any?, host: HookHost) {
        val root = findRootView(binding) as? ViewGroup
            ?: run { host.logInfo("inject: root view not found"); return }
        val ctx = root.context
        suppressSelectionTutorial(root, host)
        enforceRectangleOnly(root, host)
        // The four native keys, by STABLE resource id (ids aren't obfuscated). ALL are required — a missing one
        // means the layout drifted from our profile, so we abort and stay fully native.
        val repaint = findNativeKey(root, ctx, "btn_repaint") as? ImageView
        val share = findNativeKey(root, ctx, "btn_share") as? ImageView
        val edit = findNativeKey(root, ctx, "btn_edit") as? ImageView
        val save = findNativeKey(root, ctx, "btn_save") as? ImageView
        if (repaint == null || share == null || edit == null || save == null) {
            host.logInfo(
                "inject: native keys incomplete (repaint=${repaint != null} share=${share != null} " +
                    "edit=${edit != null} save=${save != null}); staying native",
            )
            return
        }
        val bar = save.parent as? RelativeLayout
            ?: run { host.logInfo("inject: ActionBar (btn_save parent) is not RelativeLayout"); return }
        if (bar.findViewWithTag<View?>(TAG_KEYS) != null) {
            host.logInfo("inject: keys already present; skipping")
            return
        }
        if (save.id == View.NO_ID) {
            host.logInfo("inject: btn_save has no id; cannot chain, staying native")
            return
        }

        val m = layoutMetrics(ctx, save)
        val nativeButtons = listOf(repaint, share, edit, save)
        if (nativeButtons.any { it.id == View.NO_ID || it.layoutParams !is RelativeLayout.LayoutParams }) {
            host.logInfo("inject: native button ids/layout params incomplete; staying native")
            return
        }
        val nativeLabels = listOf("text_repaint", "text_share", "text_edit", "text_save").map { name ->
            findNativeKey(root, ctx, name) as? TextView
        }
        if (nativeLabels.any {
                it == null || it.parent !== bar || it.layoutParams !is RelativeLayout.LayoutParams
            }
        ) {
            host.logInfo("inject: native text labels incomplete or outside ActionBar; staying native")
            return
        }
        val resolvedNativeLabels = nativeLabels.filterNotNull()
        val saveLabel = resolvedNativeLabels.last()
        val spinnerPx = m.spinnerPx
        val portrait = ctx.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        val cancel = findNativeKey(root, ctx, "btn_cancel") as? ImageView

        val ocrBtn = makeKeyButton(ctx, save).apply { id = View.generateViewId() }
        val transBtn = makeKeyButton(ctx, save).apply { id = View.generateViewId() }
        val screenshotBtn = makeKeyButton(ctx, save).apply { id = View.generateViewId() }
        val closeBtn = makeKeyButton(ctx, save).apply { id = View.generateViewId() }
        val ocrLabel = makeKeyLabel(ctx, saveLabel, "识别")
        val transLabel = makeKeyLabel(ctx, saveLabel, "翻译")
        val screenshotLabel = makeKeyLabel(ctx, saveLabel, "截图")
        val closeLabel = makeKeyLabel(ctx, saveLabel, "关闭")
        ocrBtn.contentDescription = "识别"
        transBtn.contentDescription = "翻译"
        screenshotBtn.contentDescription = "截图"
        closeBtn.contentDescription = "关闭"
        ocrBtn.tag = TAG_KEYS
        transBtn.tag = TAG_KEYS
        screenshotBtn.tag = TAG_KEYS
        closeBtn.tag = TAG_KEYS
        ocrBtn.setOnClickListener { v -> guarded(host, "识别") { onOcrClick(v, ocrLabel, spinnerPx, host) } }
        transBtn.setOnClickListener { v -> guarded(host, "翻译") { onTranslateClick(v, transLabel, spinnerPx, host) } }
        screenshotBtn.setOnClickListener { v -> guarded(host, "截图") { onScreenshotClick(v, host) } }
        closeBtn.setOnClickListener {
            guarded(host, "关闭") {
                val nativeCancel = cancel
                if (nativeCancel == null || !nativeCancel.performClick()) {
                    host.reportHookFailure(
                        "H6: native Cancel click listener unavailable; overlay left open",
                        IllegalStateException("btn_cancel.performClick() returned false"),
                    )
                }
            }
        }

        val injectedButtons = listOf(ocrBtn, transBtn, screenshotBtn)
        val injectedLabels = listOf(ocrLabel, transLabel, screenshotLabel)
        val movableCancel = cancel?.takeIf {
            selectionInteractionHookInstalled && it.id != View.NO_ID && it.parent is ViewGroup
        }
        if (portrait && movableCancel == null) {
            host.logInfo(
                "inject: portrait Close relocation unavailable " +
                    "(cancel=${cancel != null} selectionTouch=$selectionInteractionHookInstalled); keeping top-left Cancel",
            )
        }
        val vertical = if (portrait) {
            installVerticalActionRail(
                root = root,
                bar = bar,
                nativeButtons = nativeButtons,
                nativeLabels = resolvedNativeLabels,
                injectedButtons = injectedButtons,
                injectedLabels = injectedLabels,
                cancelButton = movableCancel,
                closeButton = closeBtn.takeIf { movableCancel != null },
                closeLabel = closeLabel.takeIf { movableCancel != null },
                m = m,
                host = host,
            )
        } else {
            null
        }
        if (vertical == null && !installHorizontalActionBar(
                bar = bar,
                nativeButtons = nativeButtons,
                nativeLabels = resolvedNativeLabels,
                injectedButtons = injectedButtons,
                injectedLabels = injectedLabels,
                m = m,
                host = host,
            )
        ) {
            host.logInfo("inject: layout transaction failed; native ActionBar restored")
            return
        }

        // Give the three new buttons the EXACT native frosted background — reuse Xiaomi's own blur helper (H9, `C2.d.h`)
        // instead of drawing a flat grey icon_bg. The helper POSTs its work and reads window state, so it must run
        // after the button is attached; applied via an attach listener. Unresolved / feature-off => the cloned icon_bg
        // shows, which is exactly what the native buttons fall back to in that case.
        applyNativeBlur(ocrBtn, "识别", host)
        applyNativeBlur(transBtn, "翻译", host)
        applyNativeBlur(screenshotBtn, "截图", host)
        vertical?.closeVisual?.let { applyNativeBlur(it, "关闭", host) }

        // Buttons and their in-cell labels both follow btn_save's native reveal animation.
        for ((view, anchor) in injectedButtons.map { it to save }) {
            if (vertical?.persistentClose == true && view === screenshotBtn) continue
            view.visibility = anchor.visibility
            view.alpha = anchor.alpha
            mirrorReveal(anchor, view, host)
        }
        host.logInfo(
            if (vertical?.persistentClose == true) {
                "inject: 8-key portrait text rail added; Close/Screenshot persist without selection " +
                    "(gap=${m.gapPx}px btn=${m.btnPx}px spinner=${spinnerPx}px)"
            } else if (vertical != null) {
                "inject: 7-key portrait text rail added; top-left Cancel retained " +
                    "(gap=${m.gapPx}px btn=${m.btnPx}px spinner=${spinnerPx}px)"
            } else {
                "inject: 7-key text row added (gap=${m.gapPx}px btn=${m.btnPx}px spinner=${spinnerPx}px shrunk=${m.shrunk})"
            },
        )
    }

    /**
     * Remove Xiaomi's looping "draw a selection" lesson without touching the real selection surface.
     *
     * The host layout contains two separate children:
     *  - `partial_screenshot_selector` — the real touch/draw surface; SnapperX must never replace or hide it.
     *  - `lottie_ellipse` — a centred Lottie lesson. Despite the historical id, rectangle mode loads `raw/rect`
     *    (the composition itself is named "方框引导").
     *
     * A one-shot `GONE` is insufficient: Xiaomi explicitly calls play + VISIBLE when the UI opens, after Repaint,
     * and after a gesture ends without a valid selection. Keep alpha at zero as the no-flash guard, then enforce
     * GONE and drawable invisibility immediately before each draw. Making the drawable invisible is important: the
     * host configured this composition to loop, and Lottie uses drawable visibility to pause deferred/running work.
     * The listener belongs only to this screenshot root and removes itself on detach, so no View or Context survives
     * the native session lifecycle.
     */
    private fun suppressSelectionTutorial(root: ViewGroup, host: HookHost) {
        val guide = findNativeKey(root, root.context, "lottie_ellipse") as? ImageView ?: run {
            host.logInfo("tutorial: lottie_ellipse unavailable; native guidance retained")
            return
        }
        var failureReported = false

        fun suppress() {
            guide.alpha = 0f
            guide.visibility = View.GONE
            guide.isEnabled = false
            guide.isClickable = false
            guide.isFocusable = false
            guide.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            guide.clearAnimation()
            guide.drawable?.setVisible(false, false)
        }

        fun suppressSafely() {
            try {
                suppress()
            } catch (t: Throwable) {
                if (!failureReported) {
                    failureReported = true
                    host.reportHookFailure("tutorial: failed to suppress native selection guidance", t)
                }
            }
        }

        suppressSafely()
        val preDraw = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                // Xiaomi may have called setVisibility(VISIBLE) and restarted Lottie since the preceding frame.
                if (guide.alpha != 0f || guide.visibility != View.GONE || guide.drawable?.isVisible == true) {
                    suppressSafely()
                }
                return true
            }
        }
        val observer = root.viewTreeObserver
        try {
            observer.addOnPreDrawListener(preDraw)
            root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit

                override fun onViewDetachedFromWindow(v: View) {
                    suppressSafely()
                    if (observer.isAlive) observer.removeOnPreDrawListener(preDraw)
                    v.removeOnAttachStateChangeListener(this)
                }
            })
            // Runs after the controller's listener wiring posted by [enforceRectangleOnly].
            root.post(::suppressSafely)
            host.logInfo("tutorial: native selection guidance suppressed")
        } catch (t: Throwable) {
            if (observer.isAlive) runCatching { observer.removeOnPreDrawListener(preDraw) }
            host.reportHookFailure("tutorial: failed to install guidance suppression", t)
            suppressSafely()
        }
    }

    /**
     * Remove Xiaomi's shape switcher and select its native rectangle implementation.
     *
     * The host persists the last choice in `sys.miui.screentshot.partial.shape`, so hiding `rg_shape` alone is not
     * enough: a previous ellipse/free-form choice would silently remain active. The binding hook runs while the
     * controller is still wiring listeners, therefore the actual `clearCheck -> check(rect)` is posted to the main
     * queue. That deliberately drives Xiaomi's own checked-change callback, which swaps the controller listener and
     * updates its persisted state; SnapperX never constructs or replaces a selection object itself.
     */
    private fun enforceRectangleOnly(root: ViewGroup, host: HookHost) {
        val group = findNativeKey(root, root.context, "rg_shape") as? RadioGroup ?: run {
            host.logInfo("shape: rg_shape unavailable; native selector left untouched")
            return
        }
        val rectangle = findNativeKey(root, root.context, "rbtn_rect") ?: run {
            host.logInfo("shape: rbtn_rect unavailable; native selector left untouched")
            return
        }
        if (rectangle.id == View.NO_ID) {
            host.logInfo("shape: rbtn_rect has no id; native selector left untouched")
            return
        }

        fun hideSelector() {
            group.visibility = View.GONE
            group.isEnabled = false
            group.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }

        hideSelector()
        group.post {
            try {
                // Force a transition even when the XML initially marks rectangle checked. This guarantees Xiaomi's
                // listener receives the rectangle id after it has been attached and cannot revive a persisted shape.
                group.clearCheck()
                group.check(rectangle.id)
                hideSelector()
                host.logInfo("shape: rectangle-only active")
            } catch (t: Throwable) {
                host.reportHookFailure("shape: failed to enforce rectangle-only mode", t)
                runCatching { hideSelector() }
            }
        }
    }

    /** Keep landscape byte-for-byte equivalent in behaviour to the existing seven-key bottom row. */
    private fun installHorizontalActionBar(
        bar: ViewGroup,
        nativeButtons: List<ImageView>,
        nativeLabels: List<TextView>,
        injectedButtons: List<ImageView>,
        injectedLabels: List<TextView>,
        m: BarMetrics,
        host: HookHost,
    ): Boolean {
        val relativeBar = bar as? RelativeLayout ?: run {
            host.logInfo("inject: horizontal ActionBar is not RelativeLayout; staying native")
            return false
        }
        val nativeSnapshots = nativeButtons.associateWith { button ->
            HorizontalButtonSnapshot(copyLayoutParams(button.layoutParams), button.drawable)
        }
        val labelSnapshots = nativeLabels.associateWith(::snapshotLabel)
        val added = ArrayList<View>(6)
        return try {
            reflowNative(nativeButtons, m)
            val (ocrBtn, transBtn, screenshotBtn) = injectedButtons
            val allButtons = nativeButtons + injectedButtons
            val allLabels = nativeLabels + injectedLabels
            val titles = listOf("重画", "分享", "编辑", "保存", "识别", "翻译", "截图")

            fun add(view: View, lp: RelativeLayout.LayoutParams) {
                relativeBar.addView(view, lp)
                added += view
            }
            add(ocrBtn, keyLayout(m, endOf = nativeButtons.last().id, alignTop = nativeButtons.last().id))
            add(transBtn, keyLayout(m, endOf = ocrBtn.id, alignTop = nativeButtons.last().id))
            add(screenshotBtn, keyLayout(m, endOf = transBtn.id, alignTop = nativeButtons.last().id))

            nativeButtons.forEach { it.setImageDrawable(null) }
            allButtons.zip(allLabels).zip(titles).forEach { (pair, title) ->
                val (button, label) = pair
                configureInButtonLabel(label, title)
                val lp = inButtonLabelLayout(m, button.id)
                if (label.parent == null) add(label, lp) else label.layoutParams = lp
                label.bringToFront()
            }

            val labelAnchor = nativeLabels.last()
            for (label in injectedLabels) {
                label.visibility = labelAnchor.visibility
                label.alpha = labelAnchor.alpha
                mirrorReveal(labelAnchor, label, host)
            }
            true
        } catch (t: Throwable) {
            added.asReversed().forEach { view ->
                runCatching { if (view.parent === relativeBar) relativeBar.removeView(view) }
            }
            nativeSnapshots.forEach { (button, snapshot) ->
                button.layoutParams = copyLayoutParams(snapshot.layoutParams)
                button.setImageDrawable(snapshot.drawable)
            }
            labelSnapshots.forEach { (label, snapshot) -> restoreLabel(label, snapshot) }
            host.reportHookFailure("H6: horizontal ActionBar transaction failed; restored native layout", t)
            false
        }
    }

    private data class VerticalRailResult(
        val persistentClose: Boolean,
        val closeVisual: ImageView?,
    )

    private data class CancelRelocationSnapshot(
        val parent: ViewGroup,
        val parentIndex: Int,
        val parentVisibility: Int,
        val layoutParams: ViewGroup.LayoutParams,
        val drawable: Drawable?,
        val background: Drawable?,
        val visibility: Int,
        val alpha: Float,
        val elevation: Float,
        val scaleType: ImageView.ScaleType,
        val contentDescription: CharSequence?,
        val accessibilityTraversalAfter: Int,
        val paddingLeft: Int,
        val paddingTop: Int,
        val paddingRight: Int,
        val paddingBottom: Int,
    )

    /**
     * Reuse Xiaomi's own action-bar RelativeLayout as a narrow right-side rail. On the verified portrait layout the
     * original Cancel ImageView remains in Xiaomi's top container so the controller can wire its native listener and
     * private Folme state exactly as before. A native-styled proxy in the rail delegates clicks through performClick;
     * keeping the visual proxy out of btn_cancel's independent Folme controller prevents two animation writers from
     * collapsing Close and Screenshot onto the same rendered position.
     */
    private fun installVerticalActionRail(
        root: ViewGroup,
        bar: ViewGroup,
        nativeButtons: List<ImageView>,
        nativeLabels: List<TextView>,
        injectedButtons: List<ImageView>,
        injectedLabels: List<TextView>,
        cancelButton: ImageView?,
        closeButton: ImageView?,
        closeLabel: TextView?,
        m: BarMetrics,
        host: HookHost,
    ): VerticalRailResult? {
        val relativeBar = bar as? RelativeLayout ?: run {
            host.logInfo("inject: portrait rail unavailable (ActionBar is not RelativeLayout); using bottom row")
            return null
        }
        if (bar.parent !is RelativeLayout || bar.layoutParams !is RelativeLayout.LayoutParams) {
            host.logInfo("inject: portrait rail unavailable (root/layout params drift); using bottom row")
            return null
        }
        if (nativeButtons.any { it.id == View.NO_ID || it.layoutParams !is RelativeLayout.LayoutParams }) {
            host.logInfo("inject: portrait rail unavailable (native button ids/layout drift); using bottom row")
            return null
        }
        if (nativeLabels.any { it.layoutParams !is RelativeLayout.LayoutParams || it.parent !== relativeBar }) {
            host.logInfo("inject: portrait rail unavailable (native labels incomplete); using bottom row")
            return null
        }
        val shadow = findNativeKey(root, root.context, "bottom_shadow") ?: run {
            host.logInfo("inject: portrait rail unavailable (bottom shadow missing); using bottom row")
            return null
        }

        val useCloseProxy = cancelButton != null && closeButton != null && closeLabel != null
        val cancelSnapshot = if (useCloseProxy) {
            val parent = cancelButton.parent as? ViewGroup
            val params = cancelButton.layoutParams
            if (parent == null || params == null) {
                host.logInfo("inject: btn_cancel parent/layout unavailable; keeping top-left Cancel")
                null
            } else {
                CancelRelocationSnapshot(
                    parent = parent,
                    parentIndex = parent.indexOfChild(cancelButton),
                    parentVisibility = parent.visibility,
                    layoutParams = copyLayoutParams(params),
                    drawable = cancelButton.drawable,
                    background = cancelButton.background,
                    visibility = cancelButton.visibility,
                    alpha = cancelButton.alpha,
                    elevation = cancelButton.elevation,
                    scaleType = cancelButton.scaleType,
                    contentDescription = cancelButton.contentDescription,
                    accessibilityTraversalAfter = cancelButton.accessibilityTraversalAfter,
                    paddingLeft = cancelButton.paddingLeft,
                    paddingTop = cancelButton.paddingTop,
                    paddingRight = cancelButton.paddingRight,
                    paddingBottom = cancelButton.paddingBottom,
                )
            }
        } else {
            null
        }
        val persistentClose = useCloseProxy && cancelSnapshot != null

        val cellCount = if (persistentClose) PORTRAIT_ACTION_CELL_COUNT else HORIZONTAL_ACTION_CELL_COUNT
        val railHeight = m.totalHeightPx(cellCount)
        val insets = currentSafeInsets(root)
        val screenHeight = root.height.takeIf { it > 0 } ?: root.resources.displayMetrics.heightPixels
        val placement = solveVerticalRailPlacement(
            screenHeightPx = screenHeight,
            railHeightPx = railHeight,
            safeTopPx = insets.top,
            safeBottomPx = insets.bottom,
            safeEndPx = insets.end,
            edgeMarginPx = dp(root.context, RAIL_EDGE_MARGIN_DP),
            anchorFraction = RAIL_ANCHOR_FRACTION,
        ) ?: run {
            host.logInfo("inject: portrait rail does not fit safe height; using bottom row")
            return null
        }

        val barSnapshot = copyRelativeLayoutParams(bar.layoutParams as RelativeLayout.LayoutParams)
        val nativeSnapshots = nativeButtons.associateWith {
            ButtonSnapshot(
                layoutParams = copyRelativeLayoutParams(it.layoutParams as RelativeLayout.LayoutParams),
                accessibilityTraversalAfter = it.accessibilityTraversalAfter,
                drawable = it.drawable,
            )
        }
        val labelSnapshots = nativeLabels.associateWith(::snapshotLabel)
        val shadowSnapshot = ViewSnapshot(copyLayoutParams(shadow.layoutParams), shadow.visibility)
        val originalGravity = relativeBar.gravity
        val originalClipChildren = relativeBar.clipChildren
        val originalClipToPadding = relativeBar.clipToPadding
        val originalMinimumHeight = relativeBar.minimumHeight
        val ancestorClipSnapshots = ArrayList<ClipSnapshot>()
        val added = ArrayList<View>(if (persistentClose) 8 else 6)
        var visibilityState: PersistentActionVisibilityState? = null
        var restored = false

        fun restoreNativeLayout() {
            if (restored) return
            restored = true
            if (persistentActionVisibilityState === visibilityState) persistentActionVisibilityState = null
            added.asReversed().forEach { view ->
                runCatching { if (view.parent === relativeBar) relativeBar.removeView(view) }
            }
            if (persistentClose) {
                val nativeCancel = requireNotNull(cancelButton)
                val snapshot = requireNotNull(cancelSnapshot)
                runCatching {
                    if (nativeCancel.parent !== snapshot.parent) {
                        (nativeCancel.parent as? ViewGroup)?.removeView(nativeCancel)
                        val index = snapshot.parentIndex.coerceIn(0, snapshot.parent.childCount)
                        snapshot.parent.addView(
                            nativeCancel,
                            index,
                            copyLayoutParams(snapshot.layoutParams),
                        )
                    } else {
                        nativeCancel.layoutParams = copyLayoutParams(snapshot.layoutParams)
                    }
                    nativeCancel.setImageDrawable(snapshot.drawable)
                    nativeCancel.background = snapshot.background
                    nativeCancel.visibility = snapshot.visibility
                    nativeCancel.alpha = snapshot.alpha
                    nativeCancel.elevation = snapshot.elevation
                    nativeCancel.scaleType = snapshot.scaleType
                    nativeCancel.contentDescription = snapshot.contentDescription
                    nativeCancel.accessibilityTraversalAfter = snapshot.accessibilityTraversalAfter
                    nativeCancel.setPadding(
                        snapshot.paddingLeft,
                        snapshot.paddingTop,
                        snapshot.paddingRight,
                        snapshot.paddingBottom,
                    )
                    snapshot.parent.visibility = snapshot.parentVisibility
                }
            }
            nativeSnapshots.forEach { (view, snapshot) ->
                view.layoutParams = copyRelativeLayoutParams(snapshot.layoutParams)
                view.accessibilityTraversalAfter = snapshot.accessibilityTraversalAfter
                view.setImageDrawable(snapshot.drawable)
            }
            labelSnapshots.forEach { (view, snapshot) -> restoreLabel(view, snapshot) }
            bar.layoutParams = copyRelativeLayoutParams(barSnapshot)
            relativeBar.gravity = originalGravity
            relativeBar.clipChildren = originalClipChildren
            relativeBar.clipToPadding = originalClipToPadding
            relativeBar.minimumHeight = originalMinimumHeight
            ancestorClipSnapshots.asReversed().forEach { snapshot ->
                snapshot.group.clipChildren = snapshot.clipChildren
                snapshot.group.clipToPadding = snapshot.clipToPadding
            }
            shadow.layoutParams = copyLayoutParams(shadowSnapshot.layoutParams)
            shadow.visibility = shadowSnapshot.visibility
        }

        return try {
            relativeBar.gravity = Gravity.CENTER_HORIZONTAL
            relativeBar.clipChildren = false
            relativeBar.clipToPadding = false
            relativeBar.minimumHeight = railHeight
            var ancestor = relativeBar.parent as? ViewGroup
            while (ancestor != null) {
                ancestorClipSnapshots += ClipSnapshot(
                    group = ancestor,
                    clipChildren = ancestor.clipChildren,
                    clipToPadding = ancestor.clipToPadding,
                )
                ancestor.clipChildren = false
                ancestor.clipToPadding = false
                if (ancestor === root) break
                ancestor = ancestor.parent as? ViewGroup
            }
            relativeBar.layoutParams = verticalBarLayout(root.context, m, railHeight, placement)

            val (ocrBtn, transBtn, screenshotBtn) = injectedButtons
            val (ocrLabel, transLabel, screenshotLabel) = injectedLabels
            val allButtons = if (persistentClose) {
                listOf(requireNotNull(closeButton), screenshotBtn) + nativeButtons + listOf(ocrBtn, transBtn)
            } else {
                nativeButtons + injectedButtons
            }
            val allLabels = if (persistentClose) {
                listOf(requireNotNull(closeLabel), screenshotLabel) + nativeLabels + listOf(ocrLabel, transLabel)
            } else {
                nativeLabels + injectedLabels
            }
            val titles = if (persistentClose) {
                listOf("关闭", "截图", "重画", "分享", "编辑", "保存", "识别", "翻译")
            } else {
                listOf("重画", "分享", "编辑", "保存", "识别", "翻译", "截图")
            }
            allButtons.forEachIndexed { index, button ->
                val previousId = allButtons.getOrNull(index - 1)?.id
                val lp = verticalKeyLayout(m, previousId)
                if (button.parent == null) {
                    relativeBar.addView(button, lp)
                    added += button
                } else if (button.parent !== relativeBar) {
                    (button.parent as? ViewGroup)?.removeView(button)
                    relativeBar.addView(button, lp)
                } else {
                    button.layoutParams = lp
                }
                button.accessibilityTraversalAfter = previousId ?: View.NO_ID
            }

            nativeButtons.forEach { it.setImageDrawable(null) }
            if (persistentClose) {
                val nativeCancel = requireNotNull(cancelButton)
                val topParent = cancelSnapshot?.parent
                if (topParent != null) {
                    val remainingVisibleContent = (0 until topParent.childCount)
                        .map(topParent::getChildAt)
                        .any { it !== nativeCancel && it.visibility == View.VISIBLE }
                    if (!remainingVisibleContent) {
                        topParent.visibility = View.GONE
                    } else {
                        nativeCancel.visibility = View.INVISIBLE
                    }
                }
            }
            allButtons.zip(allLabels).zip(titles).forEach { (pair, title) ->
                val (button, label) = pair
                configureInButtonLabel(label, title)
                val lp = inButtonLabelLayout(m, button.id)
                if (label.parent == null) {
                    relativeBar.addView(label, lp)
                    added += label
                } else {
                    label.layoutParams = lp
                }
                label.bringToFront()
            }
            val labelAnchor = nativeLabels.last()
            val normalInjectedLabels = if (persistentClose) listOf(ocrLabel, transLabel) else injectedLabels
            normalInjectedLabels.forEach { label ->
                label.visibility = labelAnchor.visibility
                label.alpha = labelAnchor.alpha
                mirrorReveal(labelAnchor, label, host)
            }
            if (persistentClose) {
                val nativeCancel = requireNotNull(cancelButton)
                val closeVisual = requireNotNull(closeButton)
                val closeText = requireNotNull(closeLabel)
                visibilityState = PersistentActionVisibilityState().also {
                    persistentActionVisibilityState = it
                }
                val state = requireNotNull(visibilityState)
                showPersistentAction(closeVisual)
                showPersistentAction(screenshotBtn)
                showPersistentAction(closeText)
                showPersistentAction(screenshotLabel)
                mirrorPersistentReveal(nativeButtons.last(), nativeButtons.last(), closeVisual, state, host)
                mirrorPersistentReveal(nativeButtons.last(), nativeButtons.last(), screenshotBtn, state, host)
                mirrorPersistentReveal(labelAnchor, nativeButtons.last(), closeText, state, host)
                mirrorPersistentReveal(labelAnchor, nativeButtons.last(), screenshotLabel, state, host)
                installNativeCancelIsolation(
                    observerHost = relativeBar,
                    nativeCancel = nativeCancel,
                    nativeParent = requireNotNull(cancelSnapshot).parent,
                    isActive = { !restored && persistentActionVisibilityState === state },
                )
            }
            installVerticalRailGeometryGuard(
                bar = relativeBar,
                buttons = allButtons,
                labels = allLabels,
                m = m,
                railHeight = railHeight,
                host = host,
                isActive = { !restored },
            )
            shadow.layoutParams = copyLayoutParams(shadow.layoutParams).apply { height = 0 }
            shadow.visibility = View.GONE
            scheduleVerticalRailInsetUpdate(
                root = root,
                bar = relativeBar,
                railHeight = railHeight,
                host = host,
                onDoesNotFit = {
                    restoreNativeLayout()
                    val horizontal = installHorizontalActionBar(
                        bar = bar,
                        nativeButtons = nativeButtons,
                        nativeLabels = nativeLabels,
                        injectedButtons = injectedButtons,
                        injectedLabels = injectedLabels,
                        m = m,
                        host = host,
                    )
                    if (horizontal) {
                        val labels = listOf("识别", "翻译", "截图")
                        injectedButtons.forEachIndexed { index, button ->
                            button.visibility = nativeButtons.last().visibility
                            button.alpha = nativeButtons.last().alpha
                            applyNativeBlur(button, labels[index], host)
                            mirrorReveal(nativeButtons.last(), button, host)
                        }
                    }
                    host.logInfo(
                        if (horizontal) {
                            "inject: attached safe height too small; restored seven-key bottom row"
                        } else {
                            "inject: attached safe height too small; restored native ActionBar"
                        },
                    )
                },
            )
            VerticalRailResult(
                persistentClose = persistentClose,
                closeVisual = closeButton.takeIf { persistentClose },
            )
        } catch (t: Throwable) {
            restoreNativeLayout()
            host.reportHookFailure("H6: portrait rail transaction failed; restored native layout", t)
            null
        }
    }

    /** Run [block], swallowing anything it throws so a key click can never crash the host. */
    private inline fun guarded(host: HookHost, label: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            host.reportHookFailure("key '$label' click failed; ignored", t)
        }
    }

    /**
     * Keep [follower] in lockstep with the native [anchor]'s reveal — not just its final visibility but its LIVE
     * animated transform (alpha / translation / scale). Xiaomi flips its cells invisible→visible and fades/scales
     * them in when a selection is confirmed; a plain visibility snap made our keys pop in a frame ahead of that
     * animation (the "incoherent reveal" the user saw). By copying the anchor's current transform every pre-draw
     * pass, the follower rides whatever entrance/exit animation the native cell runs — same curve, same timing —
     * without hooking any selection callback. Cheap (no reflection, no polling), and self-detaching when the
     * follower leaves the window. Each property is copied only when it actually differs, so a settled cell adds no
     * per-frame work and can never spin the draw loop.
     */
    private fun mirrorReveal(anchor: View, follower: View, host: HookHost) {
        val vto = follower.viewTreeObserver ?: return
        val listener = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                try {
                    if (!follower.isAttachedToWindow) {
                        follower.viewTreeObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(this)
                        return true
                    }
                    if (follower.visibility != anchor.visibility) follower.visibility = anchor.visibility
                    if (follower.alpha != anchor.alpha) follower.alpha = anchor.alpha
                    if (follower.translationY != anchor.translationY) follower.translationY = anchor.translationY
                    if (follower.translationX != anchor.translationX) follower.translationX = anchor.translationX
                    if (follower.scaleX != anchor.scaleX) follower.scaleX = anchor.scaleX
                    if (follower.scaleY != anchor.scaleY) follower.scaleY = anchor.scaleY
                } catch (_: Throwable) {
                    // Never interfere with the host's draw pass.
                }
                return true
            }
        }
        try {
            vto.addOnPreDrawListener(listener)
        } catch (t: Throwable) {
            host.logInfo("inject: reveal mirror unavailable (${t.javaClass.simpleName}); keys stay visible")
            follower.visibility = View.VISIBLE
        }
    }

    /** Baseline shown state for Close/Screenshot while Xiaomi has no selection and its normal cells are invisible. */
    private fun showPersistentAction(view: View) {
        view.visibility = View.VISIBLE
        view.translationX = 0f
        view.translationY = 0f
        view.scaleX = 1f
        view.scaleY = 1f
    }

    /**
     * Mirror Xiaomi's native reveal while a selection exists or is being manipulated, but force the two persistent
     * actions visible whenever the state machine says there is no selection. The listener self-removes when this
     * rail is restored/falls back or the view leaves the screenshot window.
     */
    private fun mirrorPersistentReveal(
        animationAnchor: View,
        visibilityAnchor: View,
        follower: View,
        state: PersistentActionVisibilityState,
        host: HookHost,
    ) {
        val shownAlpha = follower.alpha
        val vto = follower.viewTreeObserver ?: return
        val listener = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                try {
                    if (!follower.isAttachedToWindow || persistentActionVisibilityState !== state) {
                        follower.viewTreeObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(this)
                        return true
                    }
                    when (state.presentation(visibilityAnchor.visibility == View.VISIBLE)) {
                        PersistentActionPresentation.FORCE_VISIBLE -> {
                            if (follower.visibility != View.VISIBLE) follower.visibility = View.VISIBLE
                            if (follower.alpha != shownAlpha) follower.alpha = shownAlpha
                            if (follower.translationX != 0f) follower.translationX = 0f
                            if (follower.translationY != 0f) follower.translationY = 0f
                            if (follower.scaleX != 1f) follower.scaleX = 1f
                            if (follower.scaleY != 1f) follower.scaleY = 1f
                        }
                        PersistentActionPresentation.MIRROR_NATIVE -> {
                            if (follower.visibility != animationAnchor.visibility) {
                                follower.visibility = animationAnchor.visibility
                            }
                            if (follower.alpha != animationAnchor.alpha) follower.alpha = animationAnchor.alpha
                            if (follower.translationY != animationAnchor.translationY) {
                                follower.translationY = animationAnchor.translationY
                            }
                            if (follower.translationX != animationAnchor.translationX) {
                                follower.translationX = animationAnchor.translationX
                            }
                            if (follower.scaleX != animationAnchor.scaleX) follower.scaleX = animationAnchor.scaleX
                            if (follower.scaleY != animationAnchor.scaleY) follower.scaleY = animationAnchor.scaleY
                            if (follower.pivotX != animationAnchor.pivotX) follower.pivotX = animationAnchor.pivotX
                            if (follower.pivotY != animationAnchor.pivotY) follower.pivotY = animationAnchor.pivotY
                        }
                    }
                } catch (_: Throwable) {
                    // Never interfere with Xiaomi's draw pass.
                }
                return true
            }
        }
        try {
            vto.addOnPreDrawListener(listener)
        } catch (t: Throwable) {
            host.logInfo("inject: persistent reveal mirror unavailable (${t.javaClass.simpleName})")
            showPersistentAction(follower)
        }
    }

    /** A native button by stable resource id name (ids are NOT obfuscated — resource names are stable). */
    private fun findNativeKey(root: View, ctx: Context, idName: String): View? {
        val id = ctx.resources.getIdentifier(idName, "id", PKG_SCREENSHOT)
        if (id == 0) return null
        return root.findViewById<View?>(id)
    }

    /** Root view = the binding's unique no-arg method returning a View subclass (obfuscated `b()`). */
    private fun findRootView(binding: Any?): View? {
        if (binding == null) return null
        return try {
            val m = binding.javaClass.declaredMethods.firstOrNull {
                it.parameterCount == 0 && View::class.java.isAssignableFrom(it.returnType)
            } ?: return null
            m.isAccessible = true
            m.invoke(binding) as? View
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * Feedback rendered INSIDE the screenshot view tree — deliberately NOT a Toast.
     *
     * Device-verified 08-27: the partial-screenshot window sits above the toast layer, so every Toast we posted was
     * invisible until the user dismissed the screenshot UI (they then saw the whole queue drain at once). A plain
     * child view in Xiaomi's own root is the only feedback the user can actually see here.
     *
     * Self-removing, guarded, and never touches the native views.
     */
    private fun showTip(anchor: View, msg: String) {
        runCatching {
            val root = injectedRoot(anchor) ?: return
            val ctx = root.context
            root.findViewWithTag<View?>(TAG_TIP)?.let { old -> runCatching { root.removeView(old) } }
            val tip = TextView(ctx).apply {
                tag = TAG_TIP
                text = msg
                setTextColor(0xFFFFFFFF.toInt())
                textSize = 13f
                gravity = Gravity.CENTER
                val padH = dp(ctx, 16)
                val padV = dp(ctx, 9)
                setPadding(padH, padV, padH, padV)
                background = GradientDrawable().apply {
                    cornerRadius = dp(ctx, 18).toFloat()
                    setColor(0xE6000000.toInt())
                }
            }
            val lp = RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                addRule(RelativeLayout.CENTER_HORIZONTAL)
                // Sit at the top of the bar, above the key row (which starts ~36dp down) rather than over it.
                addRule(RelativeLayout.ALIGN_PARENT_TOP)
            }
            root.addView(tip, lp)
            Handler(Looper.getMainLooper()).postDelayed({
                runCatching { (tip.parent as? ViewGroup)?.removeView(tip) }
            }, TIP_MS)
        }
    }

    /** The container we injected into: the parent of our own key bar, walking up from a key. */
    private fun injectedRoot(anchor: View): ViewGroup? {
        var v: View? = anchor
        while (v != null) {
            if (v.tag == TAG_KEYS) return v.parent as? ViewGroup
            v = v.parent as? View
        }
        return anchor.rootView as? ViewGroup
    }

    /** Geometry for the unchanged seven-cell horizontal row, also reused by the portrait rail. */
    private class BarMetrics(
        val btnPx: Int,
        val gapPx: Int,
        val spinnerPx: Int,
        val shrunk: Boolean,
    ) {
        fun totalHeightPx(cellCount: Int): Int = cellCount * btnPx + (cellCount - 1) * gapPx
    }

    private data class SafeInsets(val top: Int, val bottom: Int, val end: Int)

    private data class LabelSnapshot(
        val layoutParams: RelativeLayout.LayoutParams,
        val visibility: Int,
        val importantForAccessibility: Int,
        val gravity: Int,
        val includeFontPadding: Boolean,
        val maxLines: Int,
        val text: CharSequence,
        val isClickable: Boolean,
        val isLongClickable: Boolean,
        val isFocusable: Boolean,
    )

    private data class ButtonSnapshot(
        val layoutParams: RelativeLayout.LayoutParams,
        val accessibilityTraversalAfter: Int,
        val drawable: Drawable?,
    )

    private data class HorizontalButtonSnapshot(
        val layoutParams: ViewGroup.LayoutParams,
        val drawable: Drawable?,
    )

    private data class ViewSnapshot(val layoutParams: ViewGroup.LayoutParams, val visibility: Int)

    private data class ClipSnapshot(
        val group: ViewGroup,
        val clipChildren: Boolean,
        val clipToPadding: Boolean,
    )

    private fun layoutMetrics(ctx: Context, save: View): BarMetrics {
        val dm = ctx.resources.displayMetrics
        val side = dp(ctx, SIDE_MARGIN_DP)
        val avail = (dm.widthPixels - 2 * side).coerceAtLeast(1)
        val nativeBtn = save.layoutParams?.width?.takeIf { it > 0 } ?: dp(ctx, 56)
        val geometry = solveActionBarGeometry(
            availablePx = avail,
            nativeButtonPx = nativeBtn,
            cellCount = HORIZONTAL_ACTION_CELL_COUNT,
            preferredGapPx = dp(ctx, DEFAULT_GAP_DP),
            minimumGapPx = dp(ctx, MIN_GAP_DP),
        )
        return BarMetrics(
            btnPx = geometry.buttonPx,
            gapPx = geometry.gapPx,
            spinnerPx = actionIconSize(geometry.buttonPx),
            shrunk = geometry.buttonPx != nativeBtn,
        )
    }

    private fun verticalBarLayout(
        ctx: Context,
        m: BarMetrics,
        railHeight: Int,
        placement: VerticalRailPlacement,
    ): RelativeLayout.LayoutParams =
        RelativeLayout.LayoutParams(m.btnPx + 2 * dp(ctx, RAIL_SIDE_PADDING_DP), railHeight).apply {
            addRule(RelativeLayout.ALIGN_PARENT_TOP)
            addRule(RelativeLayout.ALIGN_PARENT_END)
            topMargin = placement.topPx
            marginEnd = placement.endMarginPx
            rightMargin = placement.endMarginPx
        }

    private fun verticalKeyLayout(m: BarMetrics, previousId: Int?): RelativeLayout.LayoutParams =
        RelativeLayout.LayoutParams(m.btnPx, m.btnPx).apply {
            addRule(RelativeLayout.CENTER_HORIZONTAL)
            if (previousId == null) {
                addRule(RelativeLayout.ALIGN_PARENT_TOP)
            } else {
                addRule(RelativeLayout.BELOW, previousId)
                topMargin = m.gapPx
            }
        }

    /**
     * Xiaomi performs another layout pass after the binding hook and can rewrite the original Cancel/ActionBar
     * params. Keep every cell on a stable layout origin while still copying the complete native reveal transform.
     * This protects geometry only; visibility, alpha, translation, scale and pivot remain driven by Xiaomi.
     */
    private fun installVerticalRailGeometryGuard(
        bar: RelativeLayout,
        buttons: List<ImageView>,
        labels: List<TextView>,
        m: BarMetrics,
        railHeight: Int,
        host: HookHost,
        isActive: () -> Boolean,
    ) {
        var loggedCorrection = false
        val expectedWidth = m.btnPx + 2 * dp(bar.context, RAIL_SIDE_PADDING_DP)
        val listener = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                try {
                    if (!isActive() || !bar.isAttachedToWindow) {
                        bar.viewTreeObserver.takeIf { it.isAlive }?.removeOnPreDrawListener(this)
                        return true
                    }
                    var corrected = false
                    val barParams = bar.layoutParams as? RelativeLayout.LayoutParams
                    if (barParams != null && (barParams.width != expectedWidth || barParams.height != railHeight)) {
                        barParams.width = expectedWidth
                        barParams.height = railHeight
                        bar.layoutParams = barParams
                        corrected = true
                    }
                    if (bar.minimumHeight != railHeight) {
                        bar.minimumHeight = railHeight
                        corrected = true
                    }
                    buttons.forEachIndexed { index, button ->
                        val previousId = buttons.getOrNull(index - 1)?.id
                        val actual = button.layoutParams as? RelativeLayout.LayoutParams
                        if (actual == null || !isVerticalKeyLayout(actual, m, previousId)) {
                            button.layoutParams = verticalKeyLayout(m, previousId)
                            corrected = true
                        }
                    }
                    labels.forEachIndexed { index, label ->
                        val buttonId = buttons[index].id
                        val actual = label.layoutParams as? RelativeLayout.LayoutParams
                        if (actual == null || !isInButtonLabelLayout(actual, m, buttonId)) {
                            label.layoutParams = inButtonLabelLayout(m, buttonId)
                            corrected = true
                        }
                    }
                    if (corrected && !loggedCorrection) {
                        loggedCorrection = true
                        host.logInfo("inject: restored portrait rail geometry after Xiaomi post-layout rewrite")
                    }
                } catch (_: Throwable) {
                    // Never interfere with Xiaomi's draw pass; structural failures still use the transaction fallback.
                }
                return true
            }
        }
        try {
            bar.viewTreeObserver.addOnPreDrawListener(listener)
        } catch (t: Throwable) {
            host.logInfo("inject: portrait geometry guard unavailable (${t.javaClass.simpleName})")
        }
    }

    /**
     * Keep Xiaomi's real btn_cancel in its original hierarchy for listener/Folme wiring, but never let that separate
     * Folme target render on top of the rail proxy. The proxy alone mirrors btn_save, so Close and Screenshot share
     * one animation source and cannot be collapsed by competing property writers. If the top mask contains no other
     * visible controls it remains gone; otherwise only btn_cancel is hidden. Programmatic performClick still routes
     * the proxy click through Xiaomi's original listener.
     */
    private fun installNativeCancelIsolation(
        observerHost: View,
        nativeCancel: View,
        nativeParent: ViewGroup,
        isActive: () -> Boolean,
    ) {
        val listener = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                try {
                    if (!isActive() || !observerHost.isAttachedToWindow) {
                        observerHost.viewTreeObserver.takeIf { it.isAlive }?.removeOnPreDrawListener(this)
                        return true
                    }
                    val hasOtherVisibleContent = (0 until nativeParent.childCount)
                        .map(nativeParent::getChildAt)
                        .any { it !== nativeCancel && it.visibility == View.VISIBLE }
                    if (hasOtherVisibleContent) {
                        if (nativeCancel.visibility != View.INVISIBLE) nativeCancel.visibility = View.INVISIBLE
                    } else if (nativeParent.visibility != View.GONE) {
                        nativeParent.visibility = View.GONE
                    }
                } catch (_: Throwable) {
                    // Cosmetic isolation must never interfere with Xiaomi's draw pass or native close listener.
                }
                return true
            }
        }
        runCatching { observerHost.viewTreeObserver.addOnPreDrawListener(listener) }
    }

    private fun isVerticalKeyLayout(
        actual: RelativeLayout.LayoutParams,
        m: BarMetrics,
        previousId: Int?,
    ): Boolean =
        actual.width == m.btnPx &&
            actual.height == m.btnPx &&
            actual.getRule(RelativeLayout.CENTER_HORIZONTAL) == RelativeLayout.TRUE &&
            if (previousId == null) {
                actual.getRule(RelativeLayout.ALIGN_PARENT_TOP) == RelativeLayout.TRUE &&
                    actual.getRule(RelativeLayout.BELOW) == 0 &&
                    actual.topMargin == 0
            } else {
                actual.getRule(RelativeLayout.ALIGN_PARENT_TOP) == 0 &&
                    actual.getRule(RelativeLayout.BELOW) == previousId &&
                    actual.topMargin == m.gapPx
            }

    private fun isInButtonLabelLayout(
        actual: RelativeLayout.LayoutParams,
        m: BarMetrics,
        buttonId: Int,
    ): Boolean {
        val alignedStart = actual.getRule(RelativeLayout.ALIGN_START) == buttonId ||
            actual.getRule(RelativeLayout.ALIGN_LEFT) == buttonId
        return actual.width == m.btnPx &&
            actual.height == m.btnPx &&
            actual.getRule(RelativeLayout.ALIGN_TOP) == buttonId &&
            alignedStart
    }

    /**
     * Android's edge-to-edge contract distinguishes drawing, cutout and gesture insets. The screenshot host is
     * immersive, so use bars/cutout ignoring visibility and combine them with the currently active gesture inset.
     */
    private fun currentSafeInsets(root: View): SafeInsets {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return SafeInsets(0, 0, 0)
        val windowInsets = root.rootWindowInsets ?: return SafeInsets(0, 0, 0)
        return runCatching {
            val drawing = windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            val gestures = windowInsets.getInsets(
                WindowInsets.Type.systemGestures() or WindowInsets.Type.mandatorySystemGestures(),
            )
            SafeInsets(
                top = maxOf(drawing.top, gestures.top),
                bottom = maxOf(drawing.bottom, gestures.bottom),
                end = maxOf(drawing.right, gestures.right),
            )
        }.getOrElse { SafeInsets(0, 0, 0) }
    }

    /** Re-read insets after attachment; injection happens while Xiaomi is still inflating the root window. */
    private fun scheduleVerticalRailInsetUpdate(
        root: View,
        bar: RelativeLayout,
        railHeight: Int,
        host: HookHost,
        onDoesNotFit: () -> Unit,
    ) {
        var completed = false
        fun update() {
            if (completed) return
            completed = true
            val rootHeight = root.height.takeIf { it > 0 } ?: root.resources.displayMetrics.heightPixels
            val insets = currentSafeInsets(root)
            val placement = solveVerticalRailPlacement(
                screenHeightPx = rootHeight,
                railHeightPx = railHeight,
                safeTopPx = insets.top,
                safeBottomPx = insets.bottom,
                safeEndPx = insets.end,
                edgeMarginPx = dp(root.context, RAIL_EDGE_MARGIN_DP),
                anchorFraction = RAIL_ANCHOR_FRACTION,
            )
            if (placement == null) {
                onDoesNotFit()
                return
            }
            val lp = bar.layoutParams as? RelativeLayout.LayoutParams ?: return
            lp.height = railHeight
            lp.topMargin = placement.topPx
            lp.marginEnd = placement.endMarginPx
            lp.rightMargin = placement.endMarginPx
            bar.layoutParams = lp
            host.logInfo(
                "inject: portrait rail insets top=${insets.top} bottom=${insets.bottom} " +
                    "end=${insets.end} topMargin=${placement.topPx}",
            )
        }

        if (root.isAttachedToWindow) {
            root.post { update() }
        } else {
            root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    v.removeOnAttachStateChangeListener(this)
                    v.post { update() }
                }

                override fun onViewDetachedFromWindow(v: View) = Unit
            })
        }
    }

    private fun copyLayoutParams(source: ViewGroup.LayoutParams): ViewGroup.LayoutParams = when (source) {
        is RelativeLayout.LayoutParams -> copyRelativeLayoutParams(source)
        is ViewGroup.MarginLayoutParams -> ViewGroup.MarginLayoutParams(source)
        else -> ViewGroup.LayoutParams(source)
    }

    private fun copyRelativeLayoutParams(source: RelativeLayout.LayoutParams): RelativeLayout.LayoutParams =
        RelativeLayout.LayoutParams(source.width, source.height).also { copy ->
            copy.leftMargin = source.leftMargin
            copy.topMargin = source.topMargin
            copy.rightMargin = source.rightMargin
            copy.bottomMargin = source.bottomMargin
            copy.marginStart = source.marginStart
            copy.marginEnd = source.marginEnd
            source.rules.forEachIndexed { verb, anchor ->
                if (anchor != 0) copy.addRule(verb, anchor)
            }
        }

    /**
     * Apply the same solved cell size to all native buttons. Non-head buttons receive the same start gap; the head
     * keeps its native zero start. In-button labels are aligned to these final bounds separately.
     */
    private fun reflowNative(buttons: List<ImageView>, m: BarMetrics) {
        buttons.forEachIndexed { i, btn ->
            runCatching {
                (btn.layoutParams as? RelativeLayout.LayoutParams)?.let { lp ->
                    lp.width = m.btnPx
                    lp.height = m.btnPx
                    if (i > 0) {
                        lp.marginStart = m.gapPx
                        lp.leftMargin = m.gapPx
                    }
                    btn.layoutParams = lp
                }
            }
        }
    }

    /** A blank native-style cell; a centred TextView supplies its normal content and the ImageView hosts loading. */
    private fun makeKeyButton(ctx: Context, template: View): ImageView =
        ImageView(ctx).apply {
            setImageDrawable(null)
            background = template.background?.constantState?.newDrawable(ctx.resources)?.mutate() ?: keyBackground(ctx)
            scaleType = (template as? ImageView)?.scaleType ?: ImageView.ScaleType.CENTER
            setPadding(template.paddingLeft, template.paddingTop, template.paddingRight, template.paddingBottom)
            alpha = template.alpha
            elevation = template.elevation
            isClickable = true
            isFocusable = true
        }

    /**
     * A label CLONED from the native [template] label (text_save) — same colour, pixel text size, typeface, base
     * alpha and gravity — so 识别/翻译/截图 read identically to 重画/分享/编辑/保存. Falls back to sane whites if the native
     * label wasn't found.
     */
    private fun makeKeyLabel(ctx: Context, template: TextView?, text: String): TextView =
        TextView(ctx).apply {
            this.text = text
            if (template != null) {
                setTextColor(template.textColors)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, template.textSize)
                typeface = template.typeface
                alpha = template.alpha
                gravity = template.gravity
            } else {
                setTextColor(0xFFFFFFFF.toInt())
                alpha = 0.8f
                textSize = 11f
                gravity = Gravity.CENTER
            }
            isSingleLine = true
            includeFontPadding = false
            isClickable = false
            isLongClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

    private fun keyLayout(m: BarMetrics, endOf: Int, alignTop: Int): RelativeLayout.LayoutParams =
        RelativeLayout.LayoutParams(m.btnPx, m.btnPx).apply {
            addRule(RelativeLayout.ALIGN_TOP, alignTop) // share the natives' vertical baseline exactly
            addRule(RelativeLayout.END_OF, endOf)       // continue the native layout_toEndOf chain
            marginStart = m.gapPx
            leftMargin = m.gapPx
        }

    private fun inButtonLabelLayout(m: BarMetrics, buttonId: Int): RelativeLayout.LayoutParams =
        RelativeLayout.LayoutParams(m.btnPx, m.btnPx).apply {
            addRule(RelativeLayout.ALIGN_START, buttonId)
            addRule(RelativeLayout.ALIGN_TOP, buttonId)
        }

    private fun configureInButtonLabel(label: TextView, title: String) {
        label.text = title
        label.gravity = Gravity.CENTER
        label.includeFontPadding = false
        label.isSingleLine = true
        label.maxLines = 1
        label.isClickable = false
        label.isLongClickable = false
        label.isFocusable = false
        label.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun snapshotLabel(label: TextView): LabelSnapshot = LabelSnapshot(
        layoutParams = copyRelativeLayoutParams(label.layoutParams as RelativeLayout.LayoutParams),
        visibility = label.visibility,
        importantForAccessibility = label.importantForAccessibility,
        gravity = label.gravity,
        includeFontPadding = label.includeFontPadding,
        maxLines = label.maxLines,
        text = label.text,
        isClickable = label.isClickable,
        isLongClickable = label.isLongClickable,
        isFocusable = label.isFocusable,
    )

    private fun restoreLabel(label: TextView, snapshot: LabelSnapshot) {
        label.layoutParams = copyRelativeLayoutParams(snapshot.layoutParams)
        label.visibility = snapshot.visibility
        label.importantForAccessibility = snapshot.importantForAccessibility
        label.gravity = snapshot.gravity
        label.includeFontPadding = snapshot.includeFontPadding
        label.maxLines = snapshot.maxLines
        label.text = snapshot.text
        label.isClickable = snapshot.isClickable
        label.isLongClickable = snapshot.isLongClickable
        label.isFocusable = snapshot.isFocusable
    }

    /** A FRESH copy of the native key background per view (no shared-state bleed), or null => transparent. */
    private fun keyBackground(ctx: Context): Drawable? = runCatching {
        val id = ctx.resources.getIdentifier("icon_bg", "drawable", PKG_SCREENSHOT)
        if (id != 0) ctx.getDrawable(id) else null
    }.getOrNull()

    /**
     * Apply the native MIUI frosted blur ([blurMethod] = `C2.d.h(View[])`) to [view] so it matches the native four.
     *
     * The helper POSTs its blur work and reads the view's window state (it calls `setPassWindowBlurEnabled` and
     * `MiuiBlurUtils.setBackgroundBlur`), so it must run once the view is ATTACHED — hence the attach listener.
     * (At inject time the action bar isn't on the WindowManager yet; the natives themselves are blurred only after
     * attach, at controller wiring.) It also does `background.setAlpha(0)` on the view, which is why our cloned
     * background is mutated — so only our copy goes transparent and the blur shows through.
     *
     * Fully cosmetic and fully guarded: unresolved method, a throw, or the device's blur feature being off all leave
     * the cloned icon_bg visible, which is exactly the native fallback. Never touches the native views.
     */
    private fun applyNativeBlur(view: View, label: String, host: HookHost) {
        val m = blurMethod ?: return
        fun run() = try {
            m.invoke(null, arrayOf<View>(view)) // varargs View[] -> pass the one-element array as a single argument
            host.logInfo("inject: native blur applied to $label")
        } catch (t: Throwable) {
            host.logInfo("inject: native blur on $label failed (${t.javaClass.simpleName}); flat icon_bg kept")
        }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = run()
            override fun onViewDetachedFromWindow(v: View) {}
        })
        if (view.isAttachedToWindow) run() // re-inflate onto an already-attached bar: apply now too (idempotent)
    }

    /** Loading-spinner icon: a white 270° arc shown in place of the in-button text while work is running. */
    private fun makeSpinnerIcon(ctx: Context, sizePx: Int): Drawable {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeWidth = sizePx * 0.10f
            strokeCap = Paint.Cap.ROUND
        }
        val inset = sizePx * 0.16f + p.strokeWidth / 2f
        c.drawArc(RectF(inset, inset, sizePx - inset, sizePx - inset), -90f, 270f, false, p)
        return BitmapDrawable(ctx.resources, bmp)
    }

    /**
     * Temporarily clear [label], show a spinning loading arc in [iv], and leave the frosted background untouched.
     * The returned state can either restore immediately or replace the spinner with a two-second "无" result before
     * restoring. Only image content rotates; the button View and its blur never move.
     */
    private fun startSpinner(
        iv: ImageView?,
        label: TextView,
        ctx: Context,
        sizePx: Int,
        loadingDescription: String,
    ): ButtonLoadingState {
        if (iv == null) return ButtonLoadingState(null, label, null, null, label.text, null)
        val original = iv.drawable
        val originalScale = iv.scaleType
        val originalText = label.text
        val originalDescription = iv.contentDescription
        val animator = try {
            label.text = ""
            iv.contentDescription = loadingDescription
            val spinner = makeSpinnerIcon(ctx, sizePx.coerceAtLeast(dp(ctx, 16)))
            val iw = spinner.intrinsicWidth.toFloat()
            val ih = spinner.intrinsicHeight.toFloat()
            iv.scaleType = ImageView.ScaleType.MATRIX
            iv.setImageDrawable(spinner)
            val animator = ValueAnimator.ofFloat(0f, 360f).apply {
                duration = SPINNER_PERIOD_MS
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { a ->
                    try {
                        val cx = iv.width / 2f
                        val cy = iv.height / 2f
                        iv.imageMatrix = Matrix().apply {
                            postTranslate(cx - iw / 2f, cy - ih / 2f)
                            postRotate(a.animatedValue as Float, cx, cy)
                        }
                    } catch (_: Throwable) {
                        // Never let a stray frame crash the host's animation pump.
                    }
                }
            }
            animator.start()
            animator
        } catch (t: Throwable) {
            runCatching {
                iv.setImageDrawable(original)
                iv.scaleType = originalScale
                iv.imageMatrix = Matrix()
                label.text = originalText
                iv.contentDescription = originalDescription
            }
            null
        }
        return ButtonLoadingState(iv, label, animator, originalScale, originalText, originalDescription, original)
    }

    private class ButtonLoadingState(
        private val image: ImageView?,
        private val label: TextView,
        private val animator: ValueAnimator?,
        private val originalScale: ImageView.ScaleType?,
        private val originalText: CharSequence,
        private val originalDescription: CharSequence?,
        private val originalDrawable: Drawable? = null,
    ) {
        private var restored = false

        fun restore() {
            if (restored) return
            restored = true
            runCatching { animator?.cancel() }
            runCatching {
                image?.setImageDrawable(originalDrawable)
                if (originalScale != null) image?.scaleType = originalScale
                image?.imageMatrix = Matrix()
                label.text = originalText
                image?.contentDescription = originalDescription
            }
        }

        fun showNoResult(onFinished: () -> Unit) {
            if (restored) {
                onFinished()
                return
            }
            runCatching { animator?.cancel() }
            runCatching {
                image?.setImageDrawable(originalDrawable)
                if (originalScale != null) image?.scaleType = originalScale
                image?.imageMatrix = Matrix()
                label.text = "无"
                image?.contentDescription = "未识别到文字"
            }.onFailure {
                restore()
                onFinished()
                return
            }
            val posted = label.postDelayed({
                restore()
                onFinished()
            }, NO_TEXT_INDICATOR_MS)
            if (!posted) {
                restore()
                onFinished()
            }
        }
    }

    // ── key actions (in-process; read cached crop; NEVER log pixels/text content) ────────────────────

    /**
     * Recognize the selected region, taiyi `ocr_ner` first (the stack the host itself uses), then `IVisionService`
     * as a fallback. Both are guarded; a null/blank from taiyi cleanly cascades. Runs its heavy work off the main
     * thread internally, so callers may invoke it from the UI scope. Never throws.
     */
    private suspend fun recognizeCrop(ctx: Context, bmp: Bitmap, host: HookHost): OcrText? {
        taiyiOcrClass?.let { cls ->
            val taiyi = try {
                XiaomiTaiyiOcr.recognize(ctx, bmp, cls) { step -> host.logInfo("OCR taiyi: $step") }
            } catch (t: Throwable) {
                host.logError("OCR taiyi: recognize failed", t)
                null
            }
            if (taiyi != null && !taiyi.isBlank) return taiyi
            host.logInfo("OCR taiyi: empty; trying IVisionService")
        }
        return try {
            XiaomiVisionOcr.recognize(ctx, bmp) { step -> host.logInfo("OCR vision: $step") }
        } catch (t: Throwable) {
            host.logError("OCR vision: recognize failed", t)
            null
        }
    }

    private fun onOcrClick(v: View, label: TextView, spinnerSizePx: Int, host: HookHost) {
        val bmp = currentCrop(host)
        if (bmp == null) {
            host.logInfo("OCR key: no selection available")
            showTip(v, "请先框选区域")
            return
        }
        val ctx = v.context.applicationContext
        v.isClickable = false                      // block double-taps while the op runs
        val loading = startSpinner(v as? ImageView, label, ctx, spinnerSizePx, "正在识别")
        uiScope.launch {
            var noText = false
            try {
                val ocr = recognizeCrop(ctx, bmp, host)
                if (ocr == null || ocr.isBlank) {
                    host.logInfo("OCR key: empty result (service absent / model downloading / no text)")
                    noText = true
                    return@launch
                }
                host.logInfo("OCR key: recognized len=${ocr.text.length}") // length only, never content
                copyToClipboard(ctx, ocr.text)
                // Recognized and copied successfully → dismiss the screenshot overlay so the user can paste elsewhere.
                dismissScreenshot(host)
            } finally {
                if (!bmp.isRecycled) runCatching { bmp.recycle() }
                if (noText) {
                    loading.showNoResult { v.isClickable = true }
                } else {
                    loading.restore()
                    v.isClickable = true
                }
            }
        }
    }

    private fun onTranslateClick(v: View, label: TextView, spinnerSizePx: Int, host: HookHost) {
        val bmp = currentCrop(host)
        if (bmp == null) {
            host.logInfo("translate key: no selection available")
            showTip(v, "请先框选区域")
            return
        }
        val ctx = v.context.applicationContext
        v.isClickable = false                      // block double-taps while the op runs
        val loading = startSpinner(v as? ImageView, label, ctx, spinnerSizePx, "正在翻译")
        uiScope.launch {
            var noText = false
            try {
                val ocr = recognizeCrop(ctx, bmp, host)
                if (ocr == null || ocr.isBlank) {
                    host.logInfo("translate key: empty OCR result")
                    noText = true
                    return@launch
                }
                val launched = NativeTranslateLauncher.translate(ctx, ocr.text)
                host.logInfo("translate key: launched=$launched (ocr len=${ocr.text.length})")
                if (launched) {
                    // The translation card opens BEHIND the screenshot overlay; dismiss so it becomes visible.
                    dismissScreenshot(host)
                } else {
                    showTip(v, "原生翻译不可用")
                }
            } finally {
                if (!bmp.isRecycled) runCatching { bmp.recycle() }
                if (noText) {
                    loading.showNoResult { v.isClickable = true }
                } else {
                    loading.restore()
                    v.isClickable = true
                }
            }
        }
    }

    /**
     * H11 — close the partial overlay first, verify its root is detached, then send the same Xiaomi capture
     * broadcast used by this screenshot APK's own optional full-screen button.
     * [nativeFullscreenRequest] bypasses H10 exactly once; external fullscreen requests remain forced to partial.
     */
    private fun onScreenshotClick(v: View, host: HookHost) {
        val dispatcher = screenshotDispatcherRef?.get()
        val controller = controllerRef?.get()
        if (
            !forcePartialInstalled || dispatcher == null || controller == null ||
            deactivateMethod == null || dismissMethod == null
        ) {
            host.logInfo(
                "H11 screenshot unavailable: h10=$forcePartialInstalled dispatcher=${dispatcher != null} " +
                    "controller=${controller != null} " +
                    "deactivate=${deactivateMethod != null} dismiss=${dismissMethod != null}",
            )
            showTip(v, "原生截图不可用")
            return
        }
        // Use a separate Handler on the exact dispatcher Looper. TakeScreenshotService.onDestroy() clears pending
        // work from its own Handler; scheduling here keeps our one delayed dispatch alive without changing threads.
        val scheduler = Handler(dispatcher.looper)

        val overlayRoot = v.rootView
        v.isClickable = false
        var dispatchScheduled = false
        var fullscreenDelayMs = FALLBACK_FULLSCREEN_AFTER_DISMISS_MS
        var detachListener: View.OnAttachStateChangeListener? = null
        lateinit var detachTimeout: Runnable

        fun scheduleNativeFullscreen() {
            if (dispatchScheduled) return
            dispatchScheduled = true
            detachListener?.let { runCatching { overlayRoot.removeOnAttachStateChangeListener(it) } }
            scheduler.removeCallbacks(detachTimeout)

            val posted = scheduler.postDelayed({
                nativeFullscreenRequest.arm()
                try {
                    // This is the host APK's own H3 full-screen action (C2/D2.j#h). It exists on the
                    // supplied API-34-compatible packages and avoids depending on KEYCODE_SCREENSHOT,
                    // which the Android framework only added in API 35.
                    v.context.sendBroadcast(Intent(ACTION_CAPTURE_SCREENSHOT))
                    host.logInfo("H11 screenshot: native Xiaomi capture broadcast sent after overlay detach")
                } catch (t: Throwable) {
                    nativeFullscreenRequest.cancel()
                    host.reportHookFailure("H11: native capture broadcast failed; not retrying", t)
                }
            }, fullscreenDelayMs)
            if (!posted) {
                host.reportHookFailure(
                    "H11: dispatcher rejected native fullscreen request; not retrying",
                    IllegalStateException("screenshot dispatcher looper is not accepting work"),
                )
            }
        }

        detachTimeout = Runnable {
            if (!dispatchScheduled && overlayRoot.isAttachedToWindow) {
                detachListener?.let { runCatching { overlayRoot.removeOnAttachStateChangeListener(it) } }
                v.isClickable = true
                host.reportHookFailure(
                    "H11: partial overlay did not detach before timeout; fullscreen request cancelled",
                    IllegalStateException("partial screenshot root remained attached after native dismiss"),
                )
                showTip(v, "原生截图不可用")
            }
        }
        val listener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) {
                host.logInfo("H11 screenshot: partial overlay detached; scheduling native fullscreen")
                scheduleNativeFullscreen()
            }
        }
        detachListener = listener
        overlayRoot.addOnAttachStateChangeListener(listener)

        // Xiaomi's PartialTheme applies a 300ms exit alpha animation. Detach is reported before that Surface has
        // necessarily disappeared from composition, so a fullscreen request can still capture the fading overlay.
        // Make this one window fully transparent and remove its animation before following the native BACK path.
        // Keep a restorable copy: if strict dismissal fails, the user must not be left with an invisible live UI.
        val fastDismissState = prepareFastDismissWindow(overlayRoot, controller, host)
        if (fastDismissState != null) {
            fullscreenDelayMs = FAST_FULLSCREEN_AFTER_DISMISS_MS
        }
        if (!dismissScreenshot(host, requireDeactivate = true, controllerOverride = controller)) {
            fastDismissState?.restore(host)
            detachListener?.let { overlayRoot.removeOnAttachStateChangeListener(it) }
            v.isClickable = true
            showTip(v, "原生截图不可用")
            return
        }
        if (!overlayRoot.isAttachedToWindow) {
            scheduleNativeFullscreen()
        } else {
            host.logInfo("H11 screenshot: waiting for partial overlay detach")
            val timeoutPosted = scheduler.postDelayed(detachTimeout, DETACH_CONFIRM_TIMEOUT_MS)
            if (!timeoutPosted) {
                detachListener?.let { overlayRoot.removeOnAttachStateChangeListener(it) }
                v.isClickable = true
                host.reportHookFailure(
                    "H11: dispatcher rejected detach timeout guard; fullscreen request cancelled",
                    IllegalStateException("screenshot dispatcher looper is not accepting work"),
                )
            }
        }
    }

    /**
     * Hide the current partial-screenshot window at the compositor level before Xiaomi removes it. A View alpha
     * change alone would require another draw and its last buffer could remain visible; window alpha is carried by
     * WindowManager.LayoutParams and applies to the whole Surface. Setting windowAnimations to zero also prevents
     * PartialTheme's exit animation from keeping that Surface alive for another 300ms.
     */
    private fun prepareFastDismissWindow(root: View, controller: Any, host: HookHost): FastDismissWindowState? {
        val current = root.layoutParams as? WindowManager.LayoutParams ?: run {
            host.logInfo("H11 fast-close unavailable: root has no WindowManager.LayoutParams")
            return null
        }
        val manager = root.context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: run {
            host.logInfo("H11 fast-close unavailable: WindowManager missing")
            return null
        }
        // p2.o.C(controller) performs one last updateViewLayout using the LayoutParams stored in the controller
        // immediately before removeView. Updating only root.layoutParams is therefore insufficient: the native call
        // would restore PartialTheme and its 300ms exit animation. Resolve that controller-owned object by type and
        // identity instead of baking its obfuscated field name into code.
        val live = findControllerWindowLayoutParams(controller, current) ?: run {
            host.logInfo("H11 fast-close unavailable: controller WindowManager.LayoutParams not found uniquely")
            return null
        }
        val original = WindowManager.LayoutParams().apply { copyFrom(live) }
        live.alpha = 0f
        live.windowAnimations = 0
        return try {
            manager.updateViewLayout(root, live)
            host.logInfo("H11 fast-close: controller window alpha=0 and exit animation disabled")
            FastDismissWindowState(manager, root, live, original)
        } catch (t: Throwable) {
            live.copyFrom(original)
            runCatching { if (root.isAttachedToWindow) manager.updateViewLayout(root, live) }
            host.reportHookFailure("H11: fast-close window update failed; using delayed fallback", t)
            null
        }
    }

    private fun findControllerWindowLayoutParams(
        controller: Any,
        rootParams: WindowManager.LayoutParams,
    ): WindowManager.LayoutParams? {
        val candidates = ArrayList<WindowManager.LayoutParams>(1)
        var type: Class<*>? = controller.javaClass
        while (type != null && type != Any::class.java) {
            type.declaredFields.forEach { field ->
                if (Modifier.isStatic(field.modifiers)) return@forEach
                val holder = runCatching {
                    field.isAccessible = true
                    field.get(controller)
                }.getOrNull()
                val candidate = when (holder) {
                    is WindowManager.LayoutParams -> holder
                    null -> null
                    else -> {
                        // Host Kotlin is loaded by com.miui.screenshot's ClassLoader, so `holder is Lazy<*>` is not
                        // reliable from the module ClassLoader. Resolve Lazy structurally through its public getter.
                        val lazyLike = field.type.name.startsWith("kotlin.") ||
                            holder.javaClass.name.startsWith("kotlin.") ||
                            holder.javaClass.interfaces.any { it.name.startsWith("kotlin.") }
                        val getter = if (lazyLike) {
                            holder.javaClass.methods.firstOrNull { it.name == "getValue" && it.parameterCount == 0 }
                        } else {
                            null
                        }
                        runCatching { getter?.invoke(holder) as? WindowManager.LayoutParams }.getOrNull()
                    }
                }
                if (candidate != null && candidates.none { it === candidate }) candidates += candidate
            }
            type = type.superclass
        }
        return candidates.firstOrNull { it === rootParams } ?: candidates.singleOrNull()
    }

    private class FastDismissWindowState(
        private val manager: WindowManager,
        private val root: View,
        private val live: WindowManager.LayoutParams,
        private val original: WindowManager.LayoutParams,
    ) {
        fun restore(host: HookHost) {
            if (!root.isAttachedToWindow) return
            try {
                live.copyFrom(original)
                manager.updateViewLayout(root, live)
                host.logInfo("H11 fast-close: restored window after dismissal failure")
            } catch (t: Throwable) {
                host.reportHookFailure("H11: failed to restore window after dismissal failure", t)
            }
        }
    }

    /**
     * Close the partial-screenshot overlay via the controller's own dismissal static (`p2.o.C`), the same path the
     * native BACK key takes. Called after a successful translation launch so the translation card — which opens
     * BEHIND the overlay — becomes visible without the user closing the overlay by hand.
     *
     * Fail-safe: unresolved method / missing controller / invoke failure all leave the overlay open and log only;
     * the native screenshot flow is untouched and the user can still dismiss it manually.
     */
    private fun dismissScreenshot(
        host: HookHost,
        requireDeactivate: Boolean = false,
        controllerOverride: Any? = null,
    ): Boolean {
        val m = dismissMethod ?: run {
            host.logInfo("dismiss: method unresolved; screenshot overlay stays open")
            return false
        }
        val controller = controllerOverride ?: controllerRef?.get()
        if (controller == null) {
            host.logInfo("dismiss: no controller captured; screenshot overlay stays open")
            return false
        }
        // Faithful BACK order: deactivate the controller (flip its "alive" flag) BEFORE the dismissal static. This is
        // load-bearing — TakeScreenshotService only clears its own "partial screenshot in progress" state when that
        // flag is already false, so skipping it rejects the NEXT region-screenshot trigger. Best-effort + separately
        // guarded: a null/throw here must never block the dismissal static below.
        val deactivate = deactivateMethod
        if (requireDeactivate && deactivate == null) {
            host.logInfo("dismiss: deactivate unresolved; strict dismissal cancelled")
            return false
        }
        deactivate?.let { d ->
            try {
                d.invoke(controller, false)
                host.logInfo("dismiss: controller deactivated")
            } catch (t: Throwable) {
                if (requireDeactivate) {
                    host.reportHookFailure("dismiss: strict deactivate failed; screenshot overlay stays open", t)
                    return false
                }
                host.logInfo("dismiss: deactivate failed (${t.javaClass.simpleName}); proceeding with dismissal")
            }
        }
        try {
            m.invoke(null, controller)
            clearScreenshotSession("SnapperX dismiss", host)
            host.logInfo("dismiss: screenshot overlay closed")
            return true
        } catch (t: Throwable) {
            host.reportHookFailure("dismiss: invoke failed; screenshot overlay stays open", t)
            return false
        }
    }

    private fun copyToClipboard(ctx: Context, text: String) {
        runCatching {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("snapperx_ocr", text))
        }
    }

    private fun dp(ctx: Context, value: Int): Int = (value * ctx.resources.displayMetrics.density).toInt()

    // ── version-keyed hook profile (shipped cache of the offline-resolved descriptors) ────────────────

    private var profileVc: Long = 0L

    private data class LegacyHookProfile(
        val versionCode: Long,
        val cropClass: String,
        val cropMethod: String,
        val cropReturn: String,
        val cropParams: List<String>,
        // H6 ActionBar binder (optional — absent on ROMs we haven't resolved the UI for yet).
        val actionbarClass: String?,
        val actionbarMethod: String?,
        val actionbarReturn: String?,
        val actionbarParams: List<String>?,
        // H3 rectangle selection listener. Coordinates may be transformed, but the original method always runs.
        val selectionClass: String?,
        val selectionMethod: String?,
        val selectionReturn: String?,
        val selectionParams: List<String>?,
        // H7 controller constructor (optional — absent => keys fall back to the crop cache).
        val controllerClass: String?,
        val controllerParams: List<String>?,
        // H7 controller dismissal static (optional — absent => 翻译 key leaves the overlay open).
        val controllerDismiss: String?,
        val controllerDismissReturn: String?,
        val controllerDismissParams: List<String>?,
        // H8 taiyi ocr_ner client class (optional — absent => OCR uses only the IVisionService path).
        val taiyiOcrClass: String?,
        // H9 blur helper class (optional — absent => injected keys use the flat cloned icon_bg). Method by shape.
        val blurClass: String?,
        // H10 force-partial — rewrite msg.what 1→3 in TakeScreenshotService$e#handleMessage.
        val handlerClass: String?,
        val handlerMethod: String?,
        val handlerReturn: String?,
        val handlerParams: List<String>?,
    )

    private fun loadProfile(host: HookHost): LegacyHookProfile? {
        selectedProfile?.profile?.let { selected ->
            if (selected.family != HyperOsFamily.HYPER_OS_3) return null
            profileVc = selected.versionCode
            return LegacyHookProfile(
                versionCode = selected.versionCode,
                cropClass = selected.crop.className,
                cropMethod = selected.crop.methodName,
                cropReturn = selected.crop.returnType,
                cropParams = selected.crop.parameterTypes,
                actionbarClass = selected.actionBar?.className,
                actionbarMethod = selected.actionBar?.methodName,
                actionbarReturn = selected.actionBar?.returnType,
                actionbarParams = selected.actionBar?.parameterTypes,
                selectionClass = selected.selectionTouch.className,
                selectionMethod = selected.selectionTouch.methodName,
                selectionReturn = selected.selectionTouch.returnType,
                selectionParams = selected.selectionTouch.parameterTypes,
                controllerClass = selected.controller.className,
                controllerParams = selected.controller.parameterTypes,
                controllerDismiss = selected.dismiss?.methodName,
                controllerDismissReturn = selected.dismiss?.returnType,
                controllerDismissParams = selected.dismiss?.parameterTypes,
                taiyiOcrClass = selected.taiyiOcrClass,
                blurClass = selected.blurClass,
                handlerClass = selected.dispatcher.className,
                handlerMethod = selected.dispatcher.methodName,
                handlerReturn = selected.dispatcher.returnType,
                handlerParams = selected.dispatcher.parameterTypes,
            )
        }
        return try {
            val stream = javaClass.classLoader?.getResourceAsStream(PROFILE_RESOURCE)
                ?: javaClass.getResourceAsStream("/$PROFILE_RESOURCE")
            stream?.use { input ->
                val p = Properties().apply { load(input) }
                fun params(key: String): List<String> =
                    p.getProperty(key).orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }

                val abClass = p.getProperty("actionbar.class")?.trim()?.takeIf { it.isNotEmpty() }
                val abMethod = p.getProperty("actionbar.method")?.trim()?.takeIf { it.isNotEmpty() }
                val abReturn = p.getProperty("actionbar.return")?.trim()?.takeIf { it.isNotEmpty() }
                val abParams = params("actionbar.params")
                val abComplete = abClass != null && abMethod != null && abReturn != null && abParams.isNotEmpty()

                val selectionClass = p.getProperty("selection.class")?.trim()?.takeIf { it.isNotEmpty() }
                val selectionMethod = p.getProperty("selection.method")?.trim()?.takeIf { it.isNotEmpty() }
                val selectionReturn = p.getProperty("selection.return")?.trim()?.takeIf { it.isNotEmpty() }
                val selectionParams = params("selection.params")
                val selectionComplete = selectionClass != null && selectionMethod != null &&
                    selectionReturn != null && selectionParams.isNotEmpty()

                // H7 needs only a class + param list; both must be present or the hook stays off.
                val ctrlClass = p.getProperty("controller.class")?.trim()?.takeIf { it.isNotEmpty() }
                val ctrlParams = params("controller.params")
                val ctrlComplete = ctrlClass != null && ctrlParams.isNotEmpty()

                // H7 dismiss — name + return + param list, all present (and only when the controller itself resolved).
                val ctrlDismiss = p.getProperty("controller.dismiss")?.trim()?.takeIf { it.isNotEmpty() }
                val ctrlDismissReturn = p.getProperty("controller.dismiss.return")?.trim()?.takeIf { it.isNotEmpty() }
                val ctrlDismissParams = params("controller.dismiss.params")
                val ctrlDismissComplete = ctrlDismiss != null && ctrlDismissReturn != null && ctrlDismissParams.isNotEmpty()

                // H8 — just a class name; the client verifies its own method/ctor/field structurally at call time.
                val taiyiClass = p.getProperty("taiyi.ocr.class")?.trim()?.takeIf { it.isNotEmpty() }

                // H9 — just a class name; the blur method is matched by shape (static (View[])->void) at resolve time.
                val blurClass = p.getProperty("blur.class")?.trim()?.takeIf { it.isNotEmpty() }

                // H10 force-partial — the message dispatcher (TakeScreenshotService$e#handleMessage) whose msg.what we rewrite.
                val hClass = p.getProperty("screenshot.handler.class")?.trim()?.takeIf { it.isNotEmpty() }
                val hMethod = p.getProperty("screenshot.handler.method")?.trim()?.takeIf { it.isNotEmpty() }
                val hReturn = p.getProperty("screenshot.handler.return")?.trim()?.takeIf { it.isNotEmpty() }
                val hParams = params("screenshot.handler.params")
                val h10Complete = hClass != null && hMethod != null && hReturn != null && hParams.isNotEmpty()

                LegacyHookProfile(
                    versionCode = p.getProperty("screenshot.versionCode")?.trim()?.toLongOrNull() ?: 0L,
                    cropClass = p.getProperty("crop.class").orEmpty().trim(),
                    cropMethod = p.getProperty("crop.method").orEmpty().trim(),
                    cropReturn = p.getProperty("crop.return").orEmpty().trim(),
                    cropParams = params("crop.params"),
                    actionbarClass = if (abComplete) abClass else null,
                    actionbarMethod = if (abComplete) abMethod else null,
                    actionbarReturn = if (abComplete) abReturn else null,
                    actionbarParams = if (abComplete) abParams else null,
                    selectionClass = if (selectionComplete) selectionClass else null,
                    selectionMethod = if (selectionComplete) selectionMethod else null,
                    selectionReturn = if (selectionComplete) selectionReturn else null,
                    selectionParams = if (selectionComplete) selectionParams else null,
                    controllerClass = if (ctrlComplete) ctrlClass else null,
                    controllerParams = if (ctrlComplete) ctrlParams else null,
                    controllerDismiss = if (ctrlComplete && ctrlDismissComplete) ctrlDismiss else null,
                    controllerDismissReturn = if (ctrlComplete && ctrlDismissComplete) ctrlDismissReturn else null,
                    controllerDismissParams = if (ctrlComplete && ctrlDismissComplete) ctrlDismissParams else null,
                    taiyiOcrClass = taiyiClass,
                    blurClass = blurClass,
                    handlerClass = if (h10Complete) hClass else null,
                    handlerMethod = if (h10Complete) hMethod else null,
                    handlerReturn = if (h10Complete) hReturn else null,
                    handlerParams = if (h10Complete) hParams else null,
                ).takeIf {
                    it.versionCode != 0L && it.cropClass.isNotEmpty() && it.cropMethod.isNotEmpty() &&
                        it.cropReturn.isNotEmpty() && it.cropParams.isNotEmpty()
                }?.also { profileVc = it.versionCode }
            }
        } catch (t: Throwable) {
            host.reportHookFailure("Failed to load hook profile resource '$PROFILE_RESOURCE'", t)
            null
        }
    }

    private companion object {
        const val PKG_SCREENSHOT = "com.miui.screenshot"
        const val BASELINE_SCREENSHOT_VERSION_CODE = 10602018L
        const val PROFILE_RESOURCE = "snapperx/hookprofile-hyperos3-a16.properties"
        const val TAG_KEYS = "snapperx_keys"
        const val TAG_TIP = "snapperx_tip"

        /** Remote prefs name; MUST match SettingsActivity's PREFS constant. */
        const val PREFS_NAME = "snapperx"
        /** Hook master switch key; MUST match SettingsActivity's KEY_HOOK_ENABLED. */
        const val KEY_HOOK_ENABLED = "hook_enabled"
        /** Force-partial toggle key; MUST match SettingsActivity's KEY_FORCE_PARTIAL. */
        const val KEY_FORCE_PARTIAL = "force_partial_screenshot"
        const val ACTION_CAPTURE_SCREENSHOT = "android.intent.action.CAPTURE_SCREENSHOT"

        /** How long the in-window tip stays up. Toasts are unusable here (host window draws above them). */
        const val TIP_MS = 1600L

        /** One full rotation of the loading spinner on a key while OCR/translate runs. */
        const val SPINNER_PERIOD_MS = 700L
        /** Empty OCR feedback stays inside the tapped key, then restores its normal label. */
        const val NO_TEXT_INDICATOR_MS = 2_000L

        /** Fast path: the window is already transparent and has no exit animation; retain only a compositor margin. */
        const val FAST_FULLSCREEN_AFTER_DISMISS_MS = 100L
        /** If the window parameters cannot be changed, wait beyond two 300ms native exit-animation intervals. */
        const val FALLBACK_FULLSCREEN_AFTER_DISMISS_MS = 700L
        /** Stop waiting if Xiaomi never detaches the dismissed partial-screenshot root. */
        const val DETACH_CONFIRM_TIMEOUT_MS = 500L

        /** Below this, a "selection" is a stray tap, not a region worth OCR-ing. */
        const val MIN_CROP_PX = 8

        /** Rectangle edge enters at 12dp and releases at 18dp to avoid visible boundary jitter. */
        const val EDGE_SNAP_ENTER_DP = 12
        const val EDGE_SNAP_EXIT_DP = 18

        // Seven-in-a-row layout solver ([layoutMetrics]). 48dp is deliberately not a hard minimum here.
        const val HORIZONTAL_ACTION_CELL_COUNT = 7
        const val PORTRAIT_ACTION_CELL_COUNT = 8
        const val SIDE_MARGIN_DP = 10 // breathing room reserved at each end of the bar
        const val DEFAULT_GAP_DP = 14 // preferred inter-button gap when it fits
        const val MIN_GAP_DP = 6      // floor before we start shrinking the buttons themselves

        // Portrait-only right rail. It reuses the already-shrunk horizontal geometry by user choice.
        const val RAIL_EDGE_MARGIN_DP = 8
        const val RAIL_SIDE_PADDING_DP = 6
        const val RAIL_ANCHOR_FRACTION = 0.42f
    }
}
