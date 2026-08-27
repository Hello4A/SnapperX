package io.github.snapperx.feature.ocr

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * In-process client for Xiaomi's **taiyi** OCR stack (`com.xiaomi.taiyi.*`), the one the screenshot host itself
 * actually calls. Runs inside `com.miui.screenshot` and reuses the host's OWN bundled SDK by reflection — we ship
 * no SDK classes and no OCR engine.
 *
 * ── WHY THIS STACK, NOT `IVisionService` (device-verified 08-27) ──
 * `com.xiaomi.aicr` / `IVisionService.detect(Bitmap,VisionAttribute)` answers OK but with ZERO text objects on this
 * build for every text capability type — that capability simply isn't served here (the host only ever asks it for
 * PRIVATE_INFO). The taiyi `ocr_ner` client, by contrast, has REAL callers in the ROM: the host's own mosaic /
 * privacy features drive `y3.a.x(Bitmap)` → a result holder whose joined recognized text is set internally. Trust
 * only paths with real callers — that lesson is exactly what unmasked the dead `doOCRRecognize` side door.
 *
 * ── WHY IN-PROCESS IS SAFE, AND PERMISSION-CLEAN ──
 * The heavy native inference runs in the SEPARATE `com.xiaomi.aiservice` process (`AICoreService`, bound via
 * `IAICoreService`, a LOCAL Binder — no network anywhere in the taiyi package). A crash there cannot take down our
 * host. `AICoreService` is guarded by `com.xiaomi.aiservice.permission.AI_ABILITY` (prot=normal); `com.miui.screenshot`
 * requests AND holds it, so our in-process call inherits caller identity and binds cleanly.
 *
 * ── OBFUSCATION DISCIPLINE ──
 * The client class name is obfuscated (`y3.a` on vc 10602018) and version-bound, so it is NOT hard-coded here — it
 * arrives via the shipped hook profile ([recognize]'s [ocrClassName]) exactly like the crop/actionbar/controller
 * symbols. Everything else is resolved STRUCTURALLY at runtime (unique method by shape, unique field by type), never
 * by the jadx display name. Any drift — class gone, method/field ambiguous — returns null and the caller falls back
 * (to `IVisionService`, then to the native screenshot). Never throws.
 *
 * ── THREADING (hard requirement) ──
 * The taiyi base `execute`/`start` refuse the main thread (`ERROR_WORK_ON_MAIN_THREAD`). [recognize] therefore hops
 * to [Dispatchers.IO]; callers may invoke it from any dispatcher.
 *
 * PRIVACY (AGENTS.md red line): the [log] sink receives STEP NAMES AND LENGTHS ONLY — never pixels, never text.
 */
object XiaomiTaiyiOcr {

    /**
     * Recognize text in [bitmap] via the host's taiyi `ocr_ner` client.
     *
     * @param context      a host Context able to bind services (the screenshot app Context).
     * @param bitmap       the region to OCR. Not recycled here.
     * @param ocrClassName the obfuscated client class from the hook profile (e.g. `y3.a`). Loaded + verified here.
     * @param log          step-level diagnostics. STEPS/LENGTHS ONLY — never pixels or recognized text.
     * @return recognized text, or null on any failure (caller keeps its fallback / native path).
     */
    suspend fun recognize(
        context: Context,
        bitmap: Bitmap,
        ocrClassName: String,
        log: (String) -> Unit = {},
    ): OcrText? = withContext(Dispatchers.IO) {
        runCatching {
            val cl = context.classLoader // host classLoader — bundles com.xiaomi.taiyi.* + the y3/B3 clients
            val clazz = try {
                cl.loadClass(ocrClassName)
            } catch (t: Throwable) {
                log("class '$ocrClassName' absent (version drift?)")
                return@withContext null
            }

            // STRUCTURAL VERIFY (never by name): the ocr client exposes exactly one (Bitmap) -> <holder> method
            // (`x` on vc 10602018). Anything else means we loaded the wrong/ drifted class -> bail to fallback.
            val recognizeMethod = clazz.declaredMethods.singleOrNull { m ->
                m.parameterTypes.size == 1 &&
                    m.parameterTypes[0] == Bitmap::class.java &&
                    !m.returnType.isPrimitive &&
                    m.returnType != Void.TYPE
            } ?: run {
                log("no unique (Bitmap)->holder method on '$ocrClassName'")
                return@withContext null
            }

            // Its constructor is (Context) — `super(context,"ocr_ner")` wires the shared connect layer.
            val ctor = try {
                clazz.getDeclaredConstructor(Context::class.java)
            } catch (t: Throwable) {
                log("no (Context) constructor on '$ocrClassName'")
                return@withContext null
            }

            val instance = try {
                ctor.isAccessible = true
                ctor.newInstance(context.applicationContext)
            } catch (t: Throwable) {
                log("construct failed: ${t.cause?.javaClass?.simpleName ?: t.javaClass.simpleName}")
                return@withContext null
            }

            val holder = try {
                recognizeMethod.isAccessible = true
                recognizeMethod.invoke(instance, bitmap)
            } catch (t: Throwable) {
                // The synchronous start/bind + inference happens inside here; a first-use model download surfaces
                // as an empty holder, not a throw, so a throw means real drift.
                log("recognize invoke failed: ${t.cause?.javaClass?.simpleName ?: t.javaClass.simpleName}")
                return@withContext null
            } ?: run { log("recognize returned null holder"); return@withContext null }

            val text = extractText(holder, log)
            log("done len=${text?.length ?: 0}") // length only, never content
            text?.takeIf { it.isNotBlank() }?.let { OcrText(it) }
        }.onFailure { log("threw ${it.javaClass.simpleName}") }.getOrNull()
    }

    /**
     * Pull recognized text out of the result holder (`y3.e`).
     *
     * PRIMARY: the holder's single `String` field — the host's OWN joined text (it internally reconstructs the
     * lines into this field). Resolved structurally as the unique String-typed field, never by the jadx name.
     *
     * FALLBACK: rebuild from the OCR lines when the joined field is blank (it can be, e.g. when the entity list the
     * joiner needs is absent). Any List field whose leaves expose a public `line_text` is treated as the line data;
     * we try each so we never depend on field ORDER.
     */
    private fun extractText(holder: Any, log: (String) -> Unit): String? {
        val fields = holder.javaClass.declaredFields

        fields.singleOrNull { it.type == String::class.java }?.let { f ->
            val joined = runCatching {
                f.isAccessible = true
                f.get(holder) as? String
            }.getOrNull()
            if (!joined.isNullOrBlank()) {
                log("text via joined field")
                return joined
            }
        }

        for (f in fields.filter { List::class.java.isAssignableFrom(it.type) }) {
            val text = runCatching {
                f.isAccessible = true
                (f.get(holder) as? List<*>)?.let(::joinLines)
            }.getOrNull()
            if (!text.isNullOrBlank()) {
                log("text via lines field")
                return text
            }
        }
        return null
    }

    /** Join `List<List<OCRLine>>` by each line's public `line_text`, tolerating any non-matching shape. */
    private fun joinLines(outer: List<*>): String? {
        val sb = StringBuilder()
        for (inner in outer) {
            val lines = inner as? List<*> ?: continue
            for (line in lines) {
                line ?: continue
                val lineText = runCatching {
                    line.javaClass.getField("line_text").get(line) as? String
                }.getOrNull() ?: continue
                if (lineText.isNotEmpty()) sb.append(lineText).append(' ')
            }
            sb.append('\n')
        }
        return sb.toString().trim().takeIf { it.isNotBlank() }
    }
}
