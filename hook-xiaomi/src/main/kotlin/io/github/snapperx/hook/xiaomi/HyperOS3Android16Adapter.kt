package io.github.snapperx.hook.xiaomi

import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import android.widget.RelativeLayout
import android.widget.TextView
import io.github.snapperx.feature.ocr.OcrText
import io.github.snapperx.feature.ocr.XiaomiTaiyiOcr
import io.github.snapperx.feature.ocr.XiaomiVisionOcr
import io.github.snapperx.feature.translate.NativeTranslateLauncher
import io.github.snapperx.hook.api.CroppedRegionCache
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
 *  - **H6 / UI-INJECT** — after the native ActionBar ViewBinding is bound (`q2.C0713a.a(View)`), inject two
 *    keys (OCR / translate) that read the cached crop and call the in-process feature modules.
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
class HyperOS3Android16Adapter : ScreenshotHookAdapter {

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
     * The controller calls it on the four native action buttons; we call it on our two injected buttons so they get
     * the EXACT same MIUI blur instead of a flat grey icon_bg. Null => unresolved / drift => injected keys keep their
     * cloned icon_bg (which is what the natives themselves show when the device's blur feature is off).
     */
    @Volatile
    private var blurMethod: Method? = null

    /**
     * H10 force-partial — the real screenshot message dispatcher: TakeScreenshotService's inner Handler
     * (`TakeScreenshotService$e#handleMessage(Message)`, the class `onBind` returns `new Messenger(f8385j)`
     * for). We rewrite msg.what 1 (fullscreen) → 3 (region) in a before-hook and let the original method run,
     * so power+volume-down reuses the EXACT native region-screenshot path — including the static `f8374m`
     * "partial in progress" init that a direct call to method A cannot replicate (that's why the earlier
     * "hook method B → reflectively call A" attempt showed no UI and raised "无法保存屏幕截图").
     */
    @Volatile
    private var handleMessageMethod: Method? = null

    override fun canHandle(env: RomEnvironment): Boolean =
        env.hyperOsVersion?.startsWith("OS3") == true && env.sdkInt >= 36

    override fun resolve(env: RomEnvironment, classLoader: ClassLoader, host: HookHost): HookPoints =
        try {
            resolveFromProfile(env, classLoader, host)
        } catch (t: Throwable) {
            host.logError("Profile resolve failed; disabling interception (native screenshot unaffected)", t)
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
        if (env.screenshotVersionCode != 0L && env.screenshotVersionCode != profile.versionCode) {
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
        if (profile.handlerClass != null) {
            handleMessageMethod = resolveMethod(
                classLoader, profile.handlerClass, profile.handlerMethod!!, profile.handlerReturn!!,
                profile.handlerParams!!, "H10 handleMessage", host,
            )
        }

        return HookPoints(cropResult = crop, actionBarBinder = binder, partialControllerInit = controllerInit)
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
        val wanted = paramTypeNames.map(::canonicalTypeName)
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

    /** Map source-form type names in the profile (`float[]`, `int`) to JVM `Class.getName()` form (`[F`, `int`). */
    private fun canonicalTypeName(name: String): String = when (name) {
        "float[]" -> "[F"
        "int[]" -> "[I"
        "byte[]" -> "[B"
        "long[]" -> "[J"
        else -> if (name.endsWith("[]")) "[L${name.dropLast(2)};" else name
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
        val wanted = paramTypeNames.map(::canonicalTypeName)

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
        installKeyInjection(points, host)
        installForcePartial(host)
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
    private fun installForcePartial(host: HookHost) {
        val hm = handleMessageMethod
        if (hm == null) {
            host.logInfo("H10 force-partial: handleMessage unresolved; feature disabled")
            return
        }
        val installed = host.interceptBefore(hm) {
            val message = args.getOrNull(0) as? android.os.Message ?: return@interceptBefore
            try {
                val what = message.what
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
                host.logInfo("H10 handleMessage: what=$what obj=${obj?.javaClass?.name ?: "null"} getType=$objType")
                // Fullscreen entry = what==1 directly, or what==0 with obj.getType()==1. Rewrite to 3 (region) so
                // the native dispatcher's switch takes case 3 and runs its own f8374m=true + v() + A() init.
                val isFullscreen = what == 1 || (what == 0 && objType == 1)
                if (isFullscreen) {
                    message.what = 3
                    host.logInfo("H10 HIT: rewrote what $what→3 (fullscreen→region), proceeding native dispatcher")
                }
            } catch (t: Throwable) {
                host.logError("H10: rewrite failed; proceeding native dispatcher", t)
            }
            // Never setResult: the original handleMessage must run its own case-3 body (f8374m=true, v(), A()).
        }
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
                controllerRef = WeakReference(instance)
                host.logInfo("H7 HIT: controller captured (${instance.javaClass.name})")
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
     * native flow is entirely unaffected. Never throws. The returned Bitmap is owned by the host — do not recycle.
     */
    private fun currentCrop(host: HookHost): Bitmap? {
        val controller = controllerRef?.get()
        if (controller == null) {
            host.logInfo("crop: no controller captured; trying cache")
            return CroppedRegionCache.peek()
        }
        return try {
            val source = uniqueFieldValue(controller, Bitmap::class.java) as? Bitmap
            val listener = uniqueFieldValue(controller, View.OnTouchListener::class.java)
            if (source == null || source.isRecycled || listener == null) {
                host.logInfo(
                    "crop: source=${if (source == null) "null" else "${source.width}x${source.height}"} " +
                        "listener=${listener != null}; trying cache",
                )
                return CroppedRegionCache.peek()
            }
            cropViaListener(listener, source, host)
                ?: cropViaRect(listener, source, host)
                ?: CroppedRegionCache.peek()
        } catch (t: Throwable) {
            host.logError("crop: derivation failed; trying cache", t)
            CroppedRegionCache.peek()
        }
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
     * Inject the two keys DIRECTLY INTO the native action bar, as one true row:
     *   `[ 重画  分享  编辑  保存 | 识别  翻译 ]`
     *
     * ── HOW THE OLD "DRIFT" BUG IS AVOIDED ──
     * partial_screenshot.xml lays the four native buttons out as a `layout_toEndOf` chain inside a bar whose
     * `gravity=center_horizontal` centres the WHOLE group. An earlier build added a floating child here and it
     * "drifted" because that centred group silently re-measured when the natives flipped invisible→visible. This
     * version embraces the chain instead of fighting it: the two new buttons are appended to the SAME chain
     * (识别 `toEndOf` btn_save, 翻译 `toEndOf` 识别) with labels below, so the bar centres all six together — no
     * drift, because our keys are legitimate members of the group rather than an overlay on top of it.
     *
     * Six 56dp buttons don't fit at the native 21.8dp gap (445dp > a ~393dp screen), so [layoutMetrics] tightens
     * the inter-button gap first and only shrinks the buttons if a narrow screen still overflows. The natives ship
     * `visibility=invisible` until a selection exists AND fade/scale in when it is confirmed, so each new view clones
     * its native template's chrome ([makeKeyButton]/[makeKeyLabel]) and rides the native button's live entrance/exit
     * animation ([mirrorReveal]) — not just its final visibility — so all six appear and disappear as one.
     *
     * Fail-safe: a single missing native button aborts the whole injection (native bar untouched); every mutation
     * is guarded and idempotent (a re-inflate re-runs cleanly; a tagged key short-circuits a double add).
     */
    private fun injectKeys(binding: Any?, host: HookHost) {
        val root = findRootView(binding) as? ViewGroup
            ?: run { host.logInfo("inject: root view not found"); return }
        val ctx = root.context
        // The four native keys, by STABLE resource id (ids aren't obfuscated). ALL are required — a missing one
        // means the layout drifted from our profile, so we abort and stay fully native.
        val repaint = findNativeKey(root, ctx, "btn_repaint")
        val share = findNativeKey(root, ctx, "btn_share")
        val edit = findNativeKey(root, ctx, "btn_edit")
        val save = findNativeKey(root, ctx, "btn_save")
        if (repaint == null || share == null || edit == null || save == null) {
            host.logInfo(
                "inject: native keys incomplete (repaint=${repaint != null} share=${share != null} " +
                    "edit=${edit != null} save=${save != null}); staying native",
            )
            return
        }
        val bar = save.parent as? ViewGroup
            ?: run { host.logInfo("inject: ActionBar (btn_save parent) not found"); return }
        if (bar.findViewWithTag<View?>(TAG_KEYS) != null) {
            host.logInfo("inject: keys already present; skipping")
            return
        }
        if (save.id == View.NO_ID) {
            host.logInfo("inject: btn_save has no id; cannot chain, staying native")
            return
        }

        val m = layoutMetrics(ctx, save)
        // 1) Reflow the native four so six fit: tighten each non-head button's start margin (and shrink sizes +
        //    labels only if the solver had to). Guarded per-view; a failure on one leaves the rest untouched.
        reflowNative(
            ctx,
            listOf(repaint to "text_repaint", share to "text_share", edit to "text_edit", save to "text_save"),
            m,
        )

        // The native label cell (text_save) — cloned for our labels' colour/size/alpha/typeface and used as their
        // reveal anchor (labels ship at a lower base alpha than buttons, so they must follow the label, not the icon).
        val saveLabel = findNativeKey(root, ctx, "text_save") as? TextView
        // Icon size = the solver's [BarMetrics.iconPx] (half the button, floored at 18dp) — the sizing that read well
        // for the scan glyph before. (An earlier build sized from the native icon's intrinsic width, which came back
        // oversized/blurry; reverted per user.)
        val iconPx = m.iconPx

        // 2) Append 识别 + 翻译 to the same chain, each an icon (ImageView) with a label below — CLONED from btn_save /
        //    text_save so the new cells are visually indistinguishable from the native four.
        val ocrBtn = makeKeyButton(ctx, save, makeScanIcon(ctx, iconPx)).apply { id = View.generateViewId() }
        val transBtn = makeKeyButton(ctx, save, makeTranslateIcon(ctx, iconPx)).apply { id = View.generateViewId() }
        ocrBtn.tag = TAG_KEYS
        transBtn.tag = TAG_KEYS
        ocrBtn.setOnClickListener { v -> guarded(host, "识别") { onOcrClick(v, host) } }
        transBtn.setOnClickListener { v -> guarded(host, "翻译") { onTranslateClick(v, host) } }
        val ocrLabel = makeKeyLabel(ctx, saveLabel, "识别")
        val transLabel = makeKeyLabel(ctx, saveLabel, "翻译")

        bar.addView(ocrBtn, keyLayout(m, endOf = save.id, alignTop = save.id))
        bar.addView(transBtn, keyLayout(m, endOf = ocrBtn.id, alignTop = save.id))
        bar.addView(ocrLabel, labelLayout(m, below = ocrBtn.id, alignStart = ocrBtn.id))
        bar.addView(transLabel, labelLayout(m, below = transBtn.id, alignStart = transBtn.id))

        // Give the two new buttons the EXACT native frosted background — reuse Xiaomi's own blur helper (H9, `C2.d.h`)
        // instead of drawing a flat grey icon_bg. The helper POSTs its work and reads window state, so it must run
        // after the button is attached; applied via an attach listener. Unresolved / feature-off => the cloned icon_bg
        // shows, which is exactly what the native buttons fall back to in that case.
        applyNativeBlur(ocrBtn, "识别", host)
        applyNativeBlur(transBtn, "翻译", host)

        // Reveal in lockstep with the native cells: buttons ride btn_save's entrance/exit animation, labels ride
        // text_save's (matching base alpha + curve), so the six appear and disappear as one coherent group.
        val labelAnchor = saveLabel ?: save
        for ((view, anchor) in listOf(
            ocrBtn to save, transBtn to save, ocrLabel to labelAnchor, transLabel to labelAnchor,
        )) {
            view.visibility = anchor.visibility
            view.alpha = anchor.alpha
            mirrorReveal(anchor, view, host)
        }
        host.logInfo("inject: 6-in-row added (gap=${m.gapPx}px btn=${m.btnPx}px icon=${iconPx}px shrunk=${m.shrunk})")
    }

    /** Run [block], swallowing anything it throws so a key click can never crash the host. */
    private inline fun guarded(host: HookHost, label: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            host.logError("key '$label' click failed; ignored", t)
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

    /**
     * Resolved geometry for one action-bar row of SIX cells, computed from the real screen width and the native
     * btn_save size. The native gap (21.8dp) overflows at six buttons, so we shrink the GAP first (down to
     * [MIN_GAP_DP]); only if a narrow/dense screen still overflows do we shrink the BUTTONS ([shrunk] = true), which
     * also triggers native-label narrowing so labels stay under their buttons.
     */
    private class BarMetrics(
        val btnPx: Int,
        val gapPx: Int,
        val iconPx: Int,
        val labelWidthPx: Int,
        val labelMarginTopPx: Int,
        val shrunk: Boolean,
    )

    private fun layoutMetrics(ctx: Context, save: View): BarMetrics {
        val dm = ctx.resources.displayMetrics
        val cells = 6
        val side = dp(ctx, SIDE_MARGIN_DP)
        val avail = (dm.widthPixels - 2 * side).coerceAtLeast(dp(ctx, 240))
        val nativeBtn = save.layoutParams?.width?.takeIf { it > 0 } ?: dp(ctx, 56)

        var btn = nativeBtn
        var gap = dp(ctx, DEFAULT_GAP_DP)
        if (cells * btn + (cells - 1) * gap > avail) {
            gap = (avail - cells * btn) / (cells - 1)
        }
        var shrunk = false
        val minGap = dp(ctx, MIN_GAP_DP)
        if (gap < minGap) {
            gap = minGap
            if (cells * btn + (cells - 1) * gap > avail) {
                btn = ((avail - (cells - 1) * gap) / cells).coerceAtLeast(dp(ctx, 40))
                shrunk = true
            }
        }
        return BarMetrics(
            btnPx = btn,
            gapPx = gap.coerceAtLeast(dp(ctx, 4)),
            iconPx = (btn * 0.5f).toInt().coerceAtLeast(dp(ctx, 18)),
            labelWidthPx = btn,
            labelMarginTopPx = dp(ctx, 6),
            shrunk = shrunk,
        )
    }

    /**
     * Tighten the native four so six cells fit. Non-head buttons get [BarMetrics.gapPx] as their start margin (the
     * head keeps its zero start); when the solver shrank the cell, buttons AND their labels are resized too. Each
     * view is mutated under its own guard so one failure can't cascade — the native flow is never broken.
     */
    private fun reflowNative(ctx: Context, entries: List<Pair<View, String>>, m: BarMetrics) {
        entries.forEachIndexed { i, (btn, labelName) ->
            runCatching {
                (btn.layoutParams as? RelativeLayout.LayoutParams)?.let { lp ->
                    if (m.shrunk) {
                        lp.width = m.btnPx
                        lp.height = m.btnPx
                    }
                    if (i > 0) {
                        lp.marginStart = m.gapPx
                        lp.leftMargin = m.gapPx
                    }
                    btn.layoutParams = lp
                }
                if (m.shrunk) {
                    findNativeKey(btn.rootView, ctx, labelName)?.let { label ->
                        label.layoutParams?.let { lp -> lp.width = m.labelWidthPx; label.layoutParams = lp }
                    }
                }
            }
        }
    }

    /**
     * An icon cell CLONED from the native [template] button (btn_save), so the new keys are pixel-consistent with
     * the native four: same background drawable, scaleType, padding, elevation and base alpha — only the centred
     * icon differs. The cloned background is [Drawable.mutate]d so the H9 blur helper's `background.setAlpha(0)` on
     * our copy can never bleed through shared constant state into the native btn_save. Falls back to a fresh
     * [keyBackground] if the template's background can't be duplicated.
     */
    private fun makeKeyButton(ctx: Context, template: View, icon: Drawable): ImageView =
        ImageView(ctx).apply {
            setImageDrawable(icon)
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
     * alpha and gravity — so 识别/翻译 read identically to 重画/分享/编辑/保存. Falls back to sane whites if the native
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
        }

    private fun keyLayout(m: BarMetrics, endOf: Int, alignTop: Int): RelativeLayout.LayoutParams =
        RelativeLayout.LayoutParams(m.btnPx, m.btnPx).apply {
            addRule(RelativeLayout.ALIGN_TOP, alignTop) // share the natives' vertical baseline exactly
            addRule(RelativeLayout.END_OF, endOf)       // continue the native layout_toEndOf chain
            marginStart = m.gapPx
            leftMargin = m.gapPx
        }

    private fun labelLayout(m: BarMetrics, below: Int, alignStart: Int): RelativeLayout.LayoutParams =
        RelativeLayout.LayoutParams(m.labelWidthPx, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            addRule(RelativeLayout.BELOW, below)
            addRule(RelativeLayout.ALIGN_START, alignStart)
            topMargin = m.labelMarginTopPx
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

    /** OCR key icon: a white "scan viewfinder" (four corner brackets + a centre scan line). Pure Canvas, no assets. */
    private fun makeScanIcon(ctx: Context, sizePx: Int): Drawable {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeWidth = sizePx * 0.075f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val pad = sizePx * 0.22f
        val arm = sizePx * 0.17f
        val far = sizePx - pad
        // top-left, top-right, bottom-left, bottom-right corner brackets
        c.drawLine(pad, pad + arm, pad, pad, p); c.drawLine(pad, pad, pad + arm, pad, p)
        c.drawLine(far - arm, pad, far, pad, p); c.drawLine(far, pad, far, pad + arm, p)
        c.drawLine(pad, far - arm, pad, far, p); c.drawLine(pad, far, pad + arm, far, p)
        c.drawLine(far - arm, far, far, far, p); c.drawLine(far, far - arm, far, far, p)
        c.drawLine(pad + arm * 0.5f, sizePx / 2f, far - arm * 0.5f, sizePx / 2f, p) // scan line
        return BitmapDrawable(ctx.resources, bmp)
    }

    /**
     * Translate key icon — the user's OWN artwork, bundled as [TRANSLATE_ICON_RESOURCE] and loaded exactly like the
     * hook profile: a classloader resource STREAM decoded with [BitmapFactory], no Android resource-id lookup (which
     * is unreliable for our module's resources inside the host process). The PNG is a white 中 / A + sparkle glyph on
     * a transparent background; btn_save uses `scaleType=center`, which honours the drawable's intrinsic size, so we
     * scale the bitmap to [sizePx] and tint it pure white (SRC_IN through its alpha) to match the native icons.
     *
     * Any failure — resource missing, decode error — falls back to [drawTranslateGlyph] so the key is never icon-less.
     */
    private fun makeTranslateIcon(ctx: Context, sizePx: Int): Drawable {
        val decoded = try {
            val stream = javaClass.classLoader?.getResourceAsStream(TRANSLATE_ICON_RESOURCE)
                ?: javaClass.getResourceAsStream("/$TRANSLATE_ICON_RESOURCE")
            stream?.use { BitmapFactory.decodeStream(it) }
        } catch (_: Throwable) {
            null
        } ?: return drawTranslateGlyph(ctx, sizePx)

        val scaled = if (decoded.width == sizePx && decoded.height == sizePx) {
            decoded
        } else {
            Bitmap.createScaledBitmap(decoded, sizePx, sizePx, true).also { if (it !== decoded) decoded.recycle() }
        }
        return BitmapDrawable(ctx.resources, scaled).apply {
            setTint(0xFFFFFFFF.toInt())            // crisp pure white through the glyph's alpha, like the native four
            setTintMode(PorterDuff.Mode.SRC_IN)
        }
    }

    /** Vector fallback for [makeTranslateIcon]: white 中 (top-left) + large A (bottom-right), drawn on Canvas. */
    private fun drawTranslateGlyph(ctx: Context, sizePx: Int): Drawable {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val s = sizePx.toFloat()
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            typeface = Typeface.DEFAULT_BOLD
        }
        // 中 — source language, top-left, slightly smaller.
        p.textAlign = Paint.Align.LEFT
        p.textSize = s * 0.46f
        c.drawText("中", s * 0.04f, s * 0.47f, p)
        // A — target language, bottom-right, larger; overlaps 中 diagonally like the reference glyph.
        p.textAlign = Paint.Align.RIGHT
        p.textSize = s * 0.60f
        c.drawText("A", s * 0.98f, s * 0.96f, p)
        return BitmapDrawable(ctx.resources, bmp)
    }

    /** Loading-spinner icon: a white 270° arc (open ring), same stroke language as the scan glyph. Rotated by [startSpinner]. */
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
     * Swap [iv]'s icon for a spinning loading arc while an action runs, WITHOUT touching the frosted background: only
     * the ImageView's drawable and imageMatrix change (the background layer is left alone). Returns a "stop" lambda
     * that cancels the animation and restores the original icon + scaleType — call it when the action finishes
     * (success or failure). Only the image content rotates (via [Matrix] about the view centre), never the whole View,
     * so the magic-blur background stays perfectly still. Fully guarded: any failure yields a no-op stop lambda and
     * leaves the key usable.
     */
    private fun startSpinner(iv: ImageView?, ctx: Context): () -> Unit {
        if (iv == null) return {}
        return try {
            val original = iv.drawable
            val originalScale = iv.scaleType
            val size = original?.intrinsicWidth?.takeIf { it > 0 } ?: dp(ctx, 20)
            val spinner = makeSpinnerIcon(ctx, size)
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
            return {
                runCatching { animator.cancel() }
                runCatching {
                    iv.setImageDrawable(original)
                    iv.scaleType = originalScale
                    iv.imageMatrix = Matrix()
                }
            }
        } catch (t: Throwable) {
            {}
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

    private fun onOcrClick(v: View, host: HookHost) {
        val bmp = currentCrop(host)
        if (bmp == null) {
            host.logInfo("OCR key: no selection available")
            showTip(v, "请先框选区域")
            return
        }
        val ctx = v.context.applicationContext
        v.isClickable = false                      // block double-taps while the op runs
        val stopSpin = startSpinner(v as? ImageView, ctx)
        uiScope.launch {
            try {
                val ocr = recognizeCrop(ctx, bmp, host)
                if (ocr == null || ocr.isBlank) {
                    host.logInfo("OCR key: empty result (service absent / model downloading / no text)")
                    showTip(v, "未识别到文字")
                    return@launch
                }
                host.logInfo("OCR key: recognized len=${ocr.text.length}") // length only, never content
                copyToClipboard(ctx, ocr.text)
                // Recognized and copied successfully → dismiss the screenshot overlay so the user can paste elsewhere.
                dismissScreenshot(host)
            } finally {
                stopSpin()
                v.isClickable = true
            }
        }
    }

    private fun onTranslateClick(v: View, host: HookHost) {
        val bmp = currentCrop(host)
        if (bmp == null) {
            host.logInfo("translate key: no selection available")
            showTip(v, "请先框选区域")
            return
        }
        val ctx = v.context.applicationContext
        v.isClickable = false                      // block double-taps while the op runs
        val stopSpin = startSpinner(v as? ImageView, ctx)
        uiScope.launch {
            try {
                val ocr = recognizeCrop(ctx, bmp, host)
                if (ocr == null || ocr.isBlank) {
                    host.logInfo("translate key: empty OCR result")
                    showTip(v, "未识别到文字")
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
                stopSpin()
                v.isClickable = true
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
    private fun dismissScreenshot(host: HookHost) {
        val m = dismissMethod ?: run {
            host.logInfo("dismiss: method unresolved; screenshot overlay stays open")
            return
        }
        val controller = controllerRef?.get()
        if (controller == null) {
            host.logInfo("dismiss: no controller captured; screenshot overlay stays open")
            return
        }
        // Faithful BACK order: deactivate the controller (flip its "alive" flag) BEFORE the dismissal static. This is
        // load-bearing — TakeScreenshotService only clears its own "partial screenshot in progress" state when that
        // flag is already false, so skipping it rejects the NEXT region-screenshot trigger. Best-effort + separately
        // guarded: a null/throw here must never block the dismissal static below.
        deactivateMethod?.let { d ->
            try {
                d.invoke(controller, false)
                host.logInfo("dismiss: controller deactivated")
            } catch (t: Throwable) {
                host.logInfo("dismiss: deactivate failed (${t.javaClass.simpleName}); proceeding with dismissal")
            }
        }
        try {
            m.invoke(null, controller)
            host.logInfo("dismiss: screenshot overlay closed")
        } catch (t: Throwable) {
            host.logError("dismiss: invoke failed; screenshot overlay stays open", t)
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

    private data class HookProfile(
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

    private fun loadProfile(host: HookHost): HookProfile? =
        try {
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

                HookProfile(
                    versionCode = p.getProperty("screenshot.versionCode")?.trim()?.toLongOrNull() ?: 0L,
                    cropClass = p.getProperty("crop.class").orEmpty().trim(),
                    cropMethod = p.getProperty("crop.method").orEmpty().trim(),
                    cropReturn = p.getProperty("crop.return").orEmpty().trim(),
                    cropParams = params("crop.params"),
                    actionbarClass = if (abComplete) abClass else null,
                    actionbarMethod = if (abComplete) abMethod else null,
                    actionbarReturn = if (abComplete) abReturn else null,
                    actionbarParams = if (abComplete) abParams else null,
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
            host.logError("Failed to load hook profile resource '$PROFILE_RESOURCE'", t)
            null
        }

    private companion object {
        const val PKG_SCREENSHOT = "com.miui.screenshot"
        const val BASELINE_SCREENSHOT_VERSION_CODE = 10602018L
        const val PROFILE_RESOURCE = "snapperx/hookprofile-hyperos3-a16.properties"
        /** User-supplied translate-key artwork, bundled in module resources; loaded via classloader stream. */
        const val TRANSLATE_ICON_RESOURCE = "snapperx/ic_translate.png"
        const val TAG_KEYS = "snapperx_keys"
        const val TAG_TIP = "snapperx_tip"

        /** Remote prefs name; MUST match SettingsActivity's PREFS constant. */
        const val PREFS_NAME = "snapperx"
        /** Hook master switch key; MUST match SettingsActivity's KEY_HOOK_ENABLED. */
        const val KEY_HOOK_ENABLED = "hook_enabled"
        /** Force-partial toggle key; MUST match SettingsActivity's KEY_FORCE_PARTIAL. */
        const val KEY_FORCE_PARTIAL = "force_partial_screenshot"

        /** How long the in-window tip stays up. Toasts are unusable here (host window draws above them). */
        const val TIP_MS = 1600L

        /** One full rotation of the loading spinner on a key while OCR/translate runs. */
        const val SPINNER_PERIOD_MS = 700L

        /** Below this, a "selection" is a stray tap, not a region worth OCR-ing. */
        const val MIN_CROP_PX = 8

        // Six-in-a-row layout solver ([layoutMetrics]). Native gap is 21.8dp, which overflows at six buttons.
        const val SIDE_MARGIN_DP = 10 // breathing room reserved at each end of the bar
        const val DEFAULT_GAP_DP = 14 // preferred inter-button gap when it fits
        const val MIN_GAP_DP = 6      // floor before we start shrinking the buttons themselves
    }
}
