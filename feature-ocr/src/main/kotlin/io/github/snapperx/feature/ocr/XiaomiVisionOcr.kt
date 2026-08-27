package io.github.snapperx.feature.ocr

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * In-process client for Xiaomi's **native OCR** (`com.xiaomi.aicr` / `IVisionService`). Runs inside the
 * `com.miui.screenshot` host process (where SnapperX is hooked), reusing the host's OWN bundled classes by
 * reflection — so we ship no AIDL stubs and no native OCR engine.
 *
 * ── WHY THIS IS SAFE IN-PROCESS ──
 * `com.miui.screenshot` already uses this exact stack (privacy-mosaic, see `VisionMosaicHandler`). The heavy
 * native OCR (ONNX/OpenCV) runs in the SEPARATE `com.xiaomi.aicr` process; we only make a Binder call. A native
 * crash there cannot take down our host. No `:ocr` worker process, no `:ipc` marshalling — the input Bitmap is
 * already in our process (derived from the live selection at click time).
 *
 * ── THE CALL SEQUENCE, AND WHY IT IS THIS ONE (device-verified 08-27) ──
 * `VisionManager`'s constructor does the whole handshake: startForegroundService + bindService(AiCrCoreService)
 * → onServiceConnected → getPluginBinder("…IVisionService","V0") → `IVisionService.Stub.asInterface` → private
 * field `mService`. `connected` flips only once `mService != null`.
 *
 * We then call the SUPPORTED capability API:
 *   `detect(Bitmap, VisionAttribute)` → `doDetect` (transaction 5) → `VisionResult` → text via `VisionObject`s.
 *
 * We deliberately do NOT lead with `doOCRRecognize` (transaction 4): although it is declared on the AIDL
 * interface, NOTHING in the ROM calls it (the host itself only ever calls `detect`), and on this device the
 * remote answers it with a plain `null` ~5 ms after connecting — accepted image id, no inference. That dead
 * side door was the real cause of the "recognized nothing" bug; it is kept only as a last-resort fallback.
 *
 * FAIL-SAFE: [recognize] never throws; returns null on any failure (service absent, model still downloading on
 * first use, timeout, reflection/version drift). Caller keeps the native path / raw state.
 *
 * PRIVACY (AGENTS.md red line): the [log] sink receives STATUSES AND LENGTHS ONLY — never pixels, never
 * recognized text.
 */
object XiaomiVisionOcr {

    private const val VISION_MANAGER = "com.xiaomi.aicr.vision.VisionManager"
    private const val VISION_ATTRIBUTE = "com.xiaomi.aicr.vision.VisionAttribute"
    private const val IVISION_SERVICE = "com.xiaomi.aicr.plugin.IVisionService"

    /**
     * `VisionAttribute.VISION_TYPE_*` text capabilities, broadest first. Values are inlined compile-time
     * constants in the ROM, so reading them reflectively would be pointless — but each is verified against
     * `com/xiaomi/aicr/vision/VisionAttribute.java` (vc 10602018).
     */
    private val TEXT_TYPES = listOf(
        16777216 to "CLASS_TEXT",
        16777218 to "TEXT_PARAGRAPH",
        16777217 to "TEXT_LINE",
    )

    /** `Constants.STATUS_DEFINE` ordinals — the status ints `VisionResult.getStatus()` reports. */
    private val STATUS_NAMES = listOf(
        "OK", "DOWNLOADING_FIRST_USE", "NEED_UPGRADE", "SERVICE_NOT_CONNECTED",
        "SERVICE_ERROR", "NOT_FOUND", "SET_IMAGE_FAIL", "UNSUPPORTED_CAPABILITY", "PERMISSION_DENIED",
    )
    private const val STATUS_OK = 0

    private fun statusName(status: Int?): String =
        STATUS_NAMES.getOrNull(status ?: -1) ?: "UNKNOWN($status)"

    /**
     * Recognize text in [bitmap] using Xiaomi native OCR.
     *
     * @param context     a host Context able to bind services (the screenshot app Context).
     * @param bitmap      the region to OCR (the crop derived from the live selection). Not recycled here.
     * @param connectTimeoutMs how long to wait for the aicr plugin to connect (must run off the main thread).
     * @param log         step-level diagnostics sink. STATUSES/LENGTHS ONLY — never pixels or recognized text.
     * @return recognized text, or null on any failure (caller keeps native / raw state).
     */
    suspend fun recognize(
        context: Context,
        bitmap: Bitmap,
        connectTimeoutMs: Long = 4000L,
        log: (String) -> Unit = {},
    ): OcrText? = withContext(Dispatchers.IO) {
        runCatching {
            val cl = context.classLoader // host classLoader — bundles com.xiaomi.aicr.*
            val vmClass = cl.loadClass(VISION_MANAGER)

            // Static provisioning gate: reads aicr's plugin config table. false => the IVisionService plugin is
            // not provisioned on this device/build, so no amount of waiting will connect.
            val supported = runCatching {
                vmClass.getMethod("isSupport", Context::class.java).invoke(null, context) as Boolean
            }.getOrNull()
            log("ocr: isSupport=$supported")

            val vm = vmClass.getConstructor(Context::class.java).newInstance(context)
            try {
                // waitForConnection refuses the main thread by contract; we are on Dispatchers.IO.
                val startedAt = System.currentTimeMillis()
                val connected = vmClass.getMethod("waitForConnection", java.lang.Long.TYPE)
                    .invoke(vm, connectTimeoutMs) as Boolean
                if (!connected) {
                    // Triage the two distinct failures, which need opposite fixes:
                    //  - coreBound=false => bindService to AiCrCoreService never connected at all
                    //  - coreBound=true  => core bound, but getPluginBinder didn't return OK, i.e. the
                    //    IVisionService plugin is missing / needs upgrade / DOWNLOADING_FIRST_USE.
                    val coreBound = runCatching {
                        vmClass.superclass?.getDeclaredField("mCoreService")
                            ?.apply { isAccessible = true }?.get(vm) != null
                    }.getOrNull()
                    log("ocr: not connected after ${System.currentTimeMillis() - startedAt}ms coreBound=$coreBound")
                    return@withContext null
                }
                log("ocr: connected in ${System.currentTimeMillis() - startedAt}ms")

                // PRIMARY: the capability API the ROM itself uses.
                detectText(cl, vmClass, vm, bitmap, log)?.let { return@withContext OcrText(it) }

                // FALLBACK: the raw plugin transaction. Unused by the ROM and null-answering on the baseline
                // device, but harmless to try and may work on other builds.
                rawOcrRecognize(cl, vmClass, vm, bitmap, log)?.let { return@withContext OcrText(it) }

                null
            } finally {
                // Best-effort: drop the connection so aicr can unbind when idle.
                runCatching { vmClass.getMethod("releaseConnect").invoke(vm) }
            }
        }.onFailure { log("ocr: threw ${it.javaClass.simpleName}: ${it.message}") }.getOrNull()
    }

    /**
     * The supported path: `detect(Bitmap, VisionAttribute)`, tried across the text capability types until one
     * yields text. Mirrors `VisionMosaicHandler.detect()` in the host, differing only in the requested type.
     */
    private fun detectText(
        cl: ClassLoader,
        vmClass: Class<*>,
        vm: Any,
        bitmap: Bitmap,
        log: (String) -> Unit,
    ): String? {
        val attrClass = try {
            cl.loadClass(VISION_ATTRIBUTE)
        } catch (t: Throwable) {
            log("ocr: VisionAttribute missing (${t.javaClass.simpleName})")
            return null
        }
        val builderClass = try {
            cl.loadClass("$VISION_ATTRIBUTE\$Builder")
        } catch (t: Throwable) {
            log("ocr: VisionAttribute.Builder missing (${t.javaClass.simpleName})")
            return null
        }
        val detect = try {
            vmClass.getMethod("detect", Bitmap::class.java, attrClass)
        } catch (t: Throwable) {
            log("ocr: detect(Bitmap,VisionAttribute) missing (${t.javaClass.simpleName})")
            return null
        }

        for ((type, typeName) in TEXT_TYPES) {
            val attr = runCatching {
                val builder = builderClass.getConstructor().newInstance()
                builderClass.getMethod("setType", Integer.TYPE).invoke(builder, type)
                builderClass.getMethod("build").invoke(builder)
            }.getOrNull() ?: continue

            val result = runCatching { detect.invoke(vm, bitmap, attr) }.getOrNull()
            if (result == null) {
                log("ocr: detect($typeName) returned null")
                continue
            }
            val status = runCatching {
                result.javaClass.getMethod("getStatus").invoke(result) as? Int
            }.getOrNull()
            if (status != STATUS_OK) {
                log("ocr: detect($typeName) status=${statusName(status)}")
                continue
            }
            val text = extractText(result)
            log("ocr: detect($typeName) OK len=${text?.length ?: 0}") // length only, never content
            if (!text.isNullOrBlank()) return text
        }
        return null
    }

    /**
     * Pull the recognized strings out of a `VisionResult`.
     *
     * Uses `getVisionObject()` + `VisionObject.asText().getText()` rather than `getAllText()`: the latter
     * delegates to a `getAllText(float[])` box filter, so it needs a region we do not have (we already cropped
     * to the selection) and would filter everything out.
     */
    private fun extractText(result: Any): String? {
        val objects = runCatching {
            result.javaClass.getMethod("getVisionObject").invoke(result) as? List<*>
        }.getOrNull() ?: return null
        val parts = objects.filterNotNull().mapNotNull { obj ->
            runCatching {
                val asText = obj.javaClass.getMethod("asText").invoke(obj) ?: return@runCatching null
                asText.javaClass.getMethod("getText").invoke(asText) as? String
            }.getOrNull()
        }
        return parts.filter { it.isNotBlank() }.joinToString("\n").takeIf { it.isNotBlank() }
    }

    /** Last resort: raw `setImage` + `doOCRRecognize` plugin transactions (see the class KDoc for the caveat). */
    private fun rawOcrRecognize(
        cl: ClassLoader,
        vmClass: Class<*>,
        vm: Any,
        bitmap: Bitmap,
        log: (String) -> Unit,
    ): String? = runCatching {
        val service = vmClass.getDeclaredField("mService")
            .apply { isAccessible = true }
            .get(vm) ?: run {
            log("ocr: plugin binder null (first-use download?)")
            return null
        }
        val ivs = cl.loadClass(IVISION_SERVICE)
        val imageId = ivs.getMethod("setImage", Bitmap::class.java).invoke(service, bitmap) as Int
        if (imageId < 0) {
            log("ocr: raw setImage rejected id=$imageId")
            return null
        }
        val ocrResult = ivs.getMethod("doOCRRecognize", Integer.TYPE).invoke(service, imageId)
        if (ocrResult == null) {
            log("ocr: raw doOCRRecognize returned null")
            return null
        }
        // OCRRes.OCRResult.total_text is a public field (see aicr/vision/ocr/OCRRes.java).
        val total = ocrResult.javaClass.getField("total_text").get(ocrResult) as? String
        log("ocr: raw result len=${total?.length ?: 0}") // length only, never content
        total?.takeIf { it.isNotBlank() }
    }.getOrNull()
}
