package io.github.snapperx.hook.api

import java.lang.reflect.Executable

/**
 * The set of resolved Xiaomi screenshot hook targets for one ROM.
 *
 * Every field is nullable: `null` means "not resolved on this ROM". Callers MUST treat a null target
 * as "disable that hook and keep the native screenshot path" — never crash the host process.
 *
 * Priority of interest (see docs/HOOKING.md): [cropResult] > [screenshotDispatcher] >
 * [partialController] > [selectionChanged] > [saveMethod] > the rest.
 */
data class HookPoints(
    /** Unified screenshot request dispatch (full vs partial). H1. */
    val screenshotDispatcher: Executable? = null,
    val fullScreenshotEntry: Executable? = null,
    val partialScreenshotEntry: Executable? = null,
    /** The partial-screenshot controller class, if one exists. H2. */
    val partialController: Class<*>? = null,
    /** Concrete rectangle touch listener used by H3's coordinate-only edge snapping. */
    val selectionChanged: Executable? = null,
    val selectionConfirmed: Executable? = null,
    /** Bitmap/HardwareBuffer of the cropped region — the single most valuable hook. H4. */
    val cropResult: Executable? = null,
    val saveMethod: Executable? = null,
    val toolbarBuilder: Executable? = null,
    /**
     * Generation-neutral "partial screenshot UI is ready" choke point. HyperOS 4 no longer returns a
     * ViewBinding object: its `i1.w#w(int, RectF, callback)` method wires the existing view hierarchy in
     * place. Adapters may hook this target and obtain the receiver/callback from the invocation.
     */
    val partialUiReady: Executable? = null,
    /**
     * ViewBinding factory for the native bottom ActionBar (`Q2.C0713a#c(LayoutInflater,ViewGroup,boolean)`
     * on vc 10602018). After it returns the bound binding, we inject the OCR / translate keys into its
     * bottom RelativeLayout. H6 / UI-INJECT — see docs .../hook-candidates.md and RE-006. Null => no key
     * injection on this ROM (native ActionBar stays as-is).
     */
    val actionBarBinder: Executable? = null,
    /**
     * Constructor of Xiaomi's partial-screenshot controller (`p2.o(Context,int,float[],Handler)` on vc 10602018).
     * Hooked only to CAPTURE the instance ([HookHost.captureThis]) — the controller owns the full-screen source
     * Bitmap and the selection touch-listener, which together let the OCR / translate keys derive the cropped
     * region AT CLICK TIME. Required because Xiaomi crops lazily at save/share, so [cropResult] never fires while
     * the selection UI is still open. Null => keys fall back to [CroppedRegionCache]. H7 / IMG-CACHE-001 rev 2.
     */
    val partialControllerInit: Executable? = null,
) {
    /** True when at least the minimum viable routing (dispatcher or partial entry) resolved. */
    val canRoute: Boolean
        get() = screenshotDispatcher != null || partialScreenshotEntry != null
}
