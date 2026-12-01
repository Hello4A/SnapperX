package io.github.snapperx.hook.xiaomi

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Message
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.RelativeLayout
import android.widget.TextView
import android.widget.Toast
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
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.WeakHashMap

/** HyperOS 4's rewritten partial-screenshot stack (`i1.w` + `i1.j`). */
internal class HyperOs4Strategy(
    private val selected: SelectedHookProfile,
) : ScreenshotHookAdapter {
    private val profile = selected.profile
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val edgeSnap = RectangleEdgeSnapSession()
    private val fullscreenBypass = OneShotForcePartialBypass()
    private val injectedRoots = Collections.synchronizedMap(WeakHashMap<View, Boolean>())

    @Volatile private var selectionRectMethod: Method? = null
    @Volatile private var uiCropMethod: Method? = null
    @Volatile private var callbackDismissMethod: Method? = null
    @Volatile private var callbackScreenshotMethod: Method? = null
    @Volatile private var partialViewRef: WeakReference<ViewGroup>? = null
    @Volatile private var callbackRef: WeakReference<Any>? = null
    @Volatile private var forcePartialInstalled = false

    override fun canHandle(env: RomEnvironment): Boolean =
        env.sdkInt >= 34 && env.hyperOsVersion?.startsWith("OS4") == true

    override fun resolve(env: RomEnvironment, classLoader: ClassLoader, host: HookHost): HookPoints {
        if (!canHandle(env)) return HookPoints()
        return try {
            val crop = profile.crop.resolve(classLoader)
            val selection = profile.selectionTouch.resolve(classLoader)
            val controller = profile.controller.resolve(classLoader)
            val dispatcher = profile.dispatcher.resolve(classLoader)
            val uiReady = profile.uiReady?.resolve(classLoader)
            uiCropMethod = profile.uiCrop?.resolve(classLoader)
            callbackDismissMethod = profile.callbackDismiss?.resolve(classLoader)
            callbackScreenshotMethod = profile.callbackScreenshot?.resolve(classLoader)
            selectionRectMethod = selection?.declaringClass?.declaredMethods?.singleOrNull { method ->
                !Modifier.isStatic(method.modifiers) && method.parameterCount == 0 && method.returnType == Rect::class.java
            }?.apply { isAccessible = true }

            val criticalTargets = listOf(
                "crop" to crop,
                "selection" to selection,
                "controller" to controller,
                "dispatcher" to dispatcher,
                "uiReady" to uiReady,
                "uiCrop" to uiCropMethod,
                "callbackDismiss" to callbackDismissMethod,
                "callbackScreenshot" to callbackScreenshotMethod,
            )
            criticalTargets.forEach { (name, target) ->
                host.logInfo("H4 profile=${profile.id} target=$name resolved=${target != null}")
            }
            val missingCritical = criticalTargets.filter { it.second == null }.map { it.first }
            if (missingCritical.isNotEmpty()) {
                host.logInfo(
                    "H4 profile=${profile.id} missing core targets=${missingCritical.joinToString()}; zero hooks installed",
                )
                return HookPoints()
            }
            HookPoints(
                screenshotDispatcher = dispatcher,
                partialControllerInit = controller,
                selectionChanged = selection,
                cropResult = crop,
                partialUiReady = uiReady,
            )
        } catch (t: Throwable) {
            host.reportHookFailure("HyperOS 4 profile resolution failed; staying native", t)
            HookPoints()
        }
    }

    override fun install(points: HookPoints, host: HookHost) {
        installCropObserver(points, host)
        installRectangleEdgeSnap(points, host)
        installUiReady(points, host)
        installForcePartial(points, host)
    }

    private fun installCropObserver(points: HookPoints, host: HookHost) {
        val target = points.cropResult ?: return
        val installed = host.observe(target) { result ->
            val bitmap = result as? Bitmap ?: return@observe
            val cached = CroppedRegionCache.put(bitmap)
            host.logInfo("H4/OS4 crop observed ${bitmap.width}x${bitmap.height}; cached=$cached")
        }
        host.logInfo("H4/OS4 crop observer installed=$installed")
    }

    private fun installRectangleEdgeSnap(points: HookPoints, host: HookHost) {
        val target = points.selectionChanged ?: return
        val rectMethod = selectionRectMethod ?: return
        val installed = host.transformArguments(target) { receiver, args ->
            val view = args.getOrNull(0) as? View ?: return@transformArguments null
            val event = args.getOrNull(1) as? MotionEvent ?: return@transformArguments null
            if (receiver == null || event.pointerCount != 1) {
                edgeSnap.reset()
                return@transformArguments null
            }
            val action = when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> SnapMotion.DOWN
                MotionEvent.ACTION_MOVE -> SnapMotion.MOVE
                MotionEvent.ACTION_UP -> SnapMotion.UP
                MotionEvent.ACTION_CANCEL -> SnapMotion.CANCEL
                else -> SnapMotion.OTHER
            }
            val rect = runCatching { rectMethod.invoke(receiver) as? Rect }.getOrNull()
            val bounds = rect?.let { SelectionBounds(it.left, it.top, it.right, it.bottom) }
            val transformed = edgeSnap.transform(
                action = action,
                x = event.x,
                y = event.y,
                viewWidth = view.width,
                viewHeight = view.height,
                bounds = bounds,
                enterPx = dp(view.context, 12),
                exitPx = dp(view.context, 18),
            )
            if (transformed.x == event.x && transformed.y == event.y) return@transformArguments null
            val adjusted = MotionEvent.obtain(event).apply { setLocation(transformed.x, transformed.y) }
            val replacement = Array<Any?>(args.size) { args[it] }
            replacement[1] = adjusted
            HookArgumentTransform(replacement) { adjusted.recycle() }
        }
        host.logInfo("H3/OS4 magnetic rectangle installed=$installed")
    }

    private fun installUiReady(points: HookPoints, host: HookHost) {
        val target = points.partialUiReady ?: run {
            host.logInfo("H6/OS4 UI target unresolved; native UI retained")
            return
        }
        val installed = host.interceptBefore(target) {
            val root = thisObject as? ViewGroup ?: return@interceptBefore
            val callback = args.getOrNull(2) ?: return@interceptBefore
            partialViewRef = WeakReference(root)
            callbackRef = WeakReference(callback)
            CroppedRegionCache.clear()
            edgeSnap.reset()
            // Run after Xiaomi's w(...) finishes wiring the native UI and callback.
            root.post { injectStraightPhoneUi(root, callback, host) }
        }
        host.logInfo("H6/OS4 UI-ready hook installed=$installed")
    }

    private fun installForcePartial(points: HookPoints, host: HookHost) {
        val dispatcher = points.screenshotDispatcher ?: run {
            host.logInfo("H10/OS4 dispatcher unresolved; force-partial disabled")
            return
        }
        val installed = host.interceptBefore(dispatcher) {
            if (!host.getPreference(PREFS_NAME, KEY_FORCE_PARTIAL, true)) return@interceptBefore
            val message = args.getOrNull(0) as? Message ?: return@interceptBefore
            val originalWhat = message.what
            try {
                val objectType = message.obj?.let { request ->
                    runCatching { request.javaClass.getMethod("getType").invoke(request) as? Int }.getOrNull()
                }
                val effectiveType = effectiveScreenshotType(originalWhat, objectType)
                if (effectiveType in 1..100) clearSession("new request type=$effectiveType", host)
                val bypass = effectiveType == 1 && fullscreenBypass.consumeIfArmed()
                forcePartialMessageWhat(originalWhat, objectType, bypass)?.let { rewritten ->
                    message.what = rewritten
                    host.logInfo("H10/OS4 HIT: full-screen request rewritten to partial")
                }
                if (bypass) host.logInfo("H10/OS4 BYPASS: SnapperX native full-screen request")
            } catch (t: Throwable) {
                message.what = originalWhat
                host.reportHookFailure("H10/OS4 rewrite failed; original request restored", t)
            }
        }
        forcePartialInstalled = installed
        host.logInfo("H10/OS4 force-partial installed=$installed")
    }

    private fun injectStraightPhoneUi(root: ViewGroup, callback: Any, host: HookHost) {
        if (root.resources.configuration.smallestScreenWidthDp >= 600) {
            host.logInfo("H6/OS4 large-screen layout detected; native UI retained")
            return
        }
        if (injectedRoots.put(root, true) != null) return
        try {
            val screenshot = findByIdName(root, "take_screenshot") ?: error("take_screenshot missing")
            screenshot.visibility = View.VISIBLE
            screenshot.setOnClickListener {
                val method = callbackScreenshotMethod
                if (method == null) {
                    showTip(root.context, "原生截图不可用")
                    return@setOnClickListener
                }
                if (forcePartialInstalled) fullscreenBypass.arm()
                try {
                    method.invoke(callback)
                    clearSession("native full-screen callback", host)
                } catch (t: Throwable) {
                    fullscreenBypass.cancel()
                    host.reportHookFailure("H11/OS4 native full-screen callback failed", t)
                    showTip(root.context, "原生截图不可用")
                }
            }

            val repaint = findByIdName(root, "btn_repaint") ?: error("btn_repaint missing")
            val share = findByIdName(root, "btn_share") ?: error("btn_share missing")
            val edit = findByIdName(root, "btn_edit") ?: error("btn_edit missing")
            val save = findByIdName(root, "btn_save") ?: error("btn_save missing")
            val parent = save.parent as? RelativeLayout ?: error("action parent is not RelativeLayout")
            val ocr = makeActionText(root.context, save, "识别")
            val translate = makeActionText(root.context, save, "翻译")
            parent.addView(ocr)
            parent.addView(translate)
            val actions = listOf(repaint, share, edit, save, ocr, translate)
            parent.post { reflowActions(parent, actions) }

            val visibilityMirror = object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    ocr.visibility = save.visibility
                    translate.visibility = save.visibility
                    return true
                }
            }
            parent.viewTreeObserver.addOnPreDrawListener(visibilityMirror)
            parent.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) {
                    if (parent.viewTreeObserver.isAlive) {
                        parent.viewTreeObserver.removeOnPreDrawListener(visibilityMirror)
                    }
                    injectedRoots.remove(root)
                    clearSession("partial UI detached", host)
                }
            })
            ocr.setOnClickListener { onOcrClick(ocr, callback, host) }
            translate.setOnClickListener { onTranslateClick(translate, callback, host) }
            host.logInfo("H6/OS4 straight-phone actions injected")
        } catch (t: Throwable) {
            injectedRoots.remove(root)
            host.reportHookFailure("H6/OS4 action injection failed; native UI retained", t)
        }
    }

    private fun makeActionText(context: Context, template: View, title: String): TextView = TextView(context).apply {
        id = View.generateViewId()
        text = title
        gravity = android.view.Gravity.CENTER
        setTextColor(0xFFFFFFFF.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
        isSingleLine = true
        isClickable = true
        isFocusable = true
        contentDescription = title
        visibility = template.visibility
        background = template.background?.constantState?.newDrawable(context.resources)?.mutate()
        layoutParams = RelativeLayout.LayoutParams(template.layoutParams.width, template.layoutParams.height)
    }

    private fun reflowActions(parent: RelativeLayout, actions: List<View>) {
        if (parent.width <= 0) return
        val nativeSize = actions.firstNotNullOfOrNull { it.width.takeIf { width -> width > 0 } }
            ?: dp(parent.context, 48)
        val gap = dp(parent.context, 8)
        val side = dp(parent.context, 10)
        val available = (parent.width - side * 2).coerceAtLeast(actions.size)
        val size = minOf(nativeSize, (available - gap * (actions.size - 1)) / actions.size).coerceAtLeast(1)
        val total = size * actions.size + gap * (actions.size - 1)
        val start = ((parent.width - total) / 2).coerceAtLeast(side)
        actions.forEachIndexed { index, view ->
            val old = view.layoutParams as? RelativeLayout.LayoutParams
            view.layoutParams = RelativeLayout.LayoutParams(size, size).apply {
                old?.let {
                    topMargin = it.topMargin
                    addRule(RelativeLayout.ALIGN_TOP, actions.first().id)
                }
                addRule(RelativeLayout.ALIGN_PARENT_START)
                marginStart = start + index * (size + gap)
            }
        }
    }

    private fun onOcrClick(button: TextView, callback: Any, host: HookHost) {
        val bitmap = currentCrop(host) ?: run {
            showTip(button.context, "请先框选区域")
            return
        }
        button.isEnabled = false
        val original = button.text
        button.text = "…"
        uiScope.launch {
            try {
                val result = recognizeCrop(button.context.applicationContext, bitmap, host)
                if (result == null || result.isBlank) {
                    button.text = "无"
                    button.postDelayed({ button.text = original }, 2_000L)
                } else {
                    val clipboard = button.context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("snapperx_ocr", result.text))
                    dismiss(callback, host)
                }
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
                button.isEnabled = true
                if (button.text == "…") button.text = original
            }
        }
    }

    private fun onTranslateClick(button: TextView, callback: Any, host: HookHost) {
        val bitmap = currentCrop(host) ?: run {
            showTip(button.context, "请先框选区域")
            return
        }
        button.isEnabled = false
        val original = button.text
        button.text = "…"
        uiScope.launch {
            try {
                val result = recognizeCrop(button.context.applicationContext, bitmap, host)
                if (result == null || result.isBlank) {
                    button.text = "无"
                    button.postDelayed({ button.text = original }, 2_000L)
                } else if (NativeTranslateLauncher.translate(button.context, result.text)) {
                    dismiss(callback, host)
                } else {
                    showTip(button.context, "原生翻译不可用")
                }
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
                button.isEnabled = true
                if (button.text == "…") button.text = original
            }
        }
    }

    private suspend fun recognizeCrop(context: Context, bitmap: Bitmap, host: HookHost): OcrText? {
        profile.taiyiOcrClass?.let { className ->
            val result = runCatching {
                XiaomiTaiyiOcr.recognize(context, bitmap, className) { host.logInfo("OCR/OS4 taiyi: $it") }
            }.getOrNull()
            if (result != null && !result.isBlank) return result
        }
        return runCatching {
            XiaomiVisionOcr.recognize(context, bitmap) { host.logInfo("OCR/OS4 vision: $it") }
        }.getOrNull()
    }

    private fun currentCrop(host: HookHost): Bitmap? {
        val root = partialViewRef?.get()
        val controller = callbackRef?.get()
        val crop = uiCropMethod
        if (root == null || controller == null || crop == null) return CroppedRegionCache.snapshot()
        val source = uniqueBitmapField(controller)?.let { field ->
            runCatching { field.isAccessible = true; field.get(controller) as? Bitmap }.getOrNull()
        } ?: return CroppedRegionCache.snapshot()
        if (source.isRecycled) return null
        return try {
            val derived = crop.invoke(root, source) as? Bitmap ?: return CroppedRegionCache.snapshot()
            val snapshot = derived.copy(derived.config ?: Bitmap.Config.ARGB_8888, false)
            if (derived !== source && !derived.isRecycled) derived.recycle()
            snapshot
        } catch (t: Throwable) {
            host.reportHookFailure("H7/OS4 current crop failed", t)
            CroppedRegionCache.snapshot()
        }
    }

    private fun uniqueBitmapField(instance: Any): Field? {
        val fields = buildList {
            var type: Class<*>? = instance.javaClass
            while (type != null && type != Any::class.java) {
                addAll(type.declaredFields.filter { !Modifier.isStatic(it.modifiers) && it.type == Bitmap::class.java })
                type = type.superclass
            }
        }
        return fields.singleOrNull()
    }

    private fun dismiss(callback: Any, host: HookHost) {
        val method = callbackDismissMethod ?: return
        try {
            method.invoke(callback, 0)
            clearSession("callback dismiss", host)
        } catch (t: Throwable) {
            host.reportHookFailure("H7/OS4 callback dismiss failed", t)
        }
    }

    private fun clearSession(reason: String, host: HookHost) {
        partialViewRef = null
        callbackRef = null
        edgeSnap.reset()
        CroppedRegionCache.clear()
        host.logInfo("OS4 screenshot session cleared ($reason)")
    }

    private fun findByIdName(root: View, name: String): View? {
        val id = root.resources.getIdentifier(name, "id", PKG_SCREENSHOT)
        return if (id == 0) null else root.findViewById(id)
    }

    private fun showTip(context: Context, text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private companion object {
        const val PKG_SCREENSHOT = "com.miui.screenshot"
        const val PREFS_NAME = "snapperx"
        const val KEY_FORCE_PARTIAL = "force_partial_screenshot"
    }
}
