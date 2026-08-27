package io.github.snapperx.feature.translate

import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * Launches Xiaomi's **native translation card** (the floating dictionary card, e.g. Hello → 你好) with a
 * caller-supplied text — HyperOS' own "识屏/翻译" surface. This is the MVP "OCR-then-translate" path
 * (方案乙): we do NOT build our own translation UI, API key, or network stack; we hand the OCR'd text to
 * `com.xiaomi.aiasst.vision` and let it recognise + display.
 *
 * ── VERIFIED CONTRACT (on-device, user-confirmed; cross-checked against aiasst vc 540120420) ──
 * Target : com.xiaomi.aiasst.vision / .intent.IntentAiTranslateServiceActivity  (exported, no permission)
 * Action : miui.intent.action.IntentAiTranslateServiceActivity  (+ category DEFAULT)
 * Extras : from="contentextension"                               → passes the gate in translation/d.java
 *          floatingWindowType="startDictionaryTranslationWindow" → dispatches to translation/b#w0()
 *          text=<the text to translate>                          → read as FuncParams.KEY_TEXT
 *          sourceLang / destLang = "" (auto-detect)              → read by translation/b#w0()
 * Handler: control/translation/b#w0() → f6313e.v0(sourceLang, destLang, text) shows the dictionary card.
 *
 * The extra keys are documented at docs/reverse-engineering/hyperos-3-a16-fuxi/native-translation.md and
 * are version-bound; a future ROM that renames them is handled the same way as a hook miss — we log and
 * the button simply no-ops (the native screenshot / OCR result is unaffected).
 *
 * FAIL-SAFE: [translate] never throws. If the target activity is absent or launch is rejected, it returns
 * false and the caller keeps whatever it already had (e.g. the raw OCR text).
 */
object NativeTranslateLauncher {

    const val TARGET_PACKAGE = "com.xiaomi.aiasst.vision"
    const val TARGET_ACTIVITY = "com.xiaomi.aiasst.vision.intent.IntentAiTranslateServiceActivity"
    const val ACTION = "miui.intent.action.IntentAiTranslateServiceActivity"

    // Extra keys (verified). Kept as constants so the resolver/tests can reference them by name.
    private const val EXTRA_FROM = "from"
    private const val EXTRA_FUNCTION = "function"
    private const val EXTRA_FLOATING_WINDOW_TYPE = "floatingWindowType"
    private const val EXTRA_TEXT = "text"
    private const val EXTRA_SOURCE_LANG = "sourceLang"
    private const val EXTRA_DEST_LANG = "destLang"

    private const val VAL_FROM = "contentextension"           // required to pass translation/d gate
    private const val VAL_FLOATING = "startDictionaryTranslationWindow"
    private const val VAL_FUNCTION = "snapperX"

    /**
     * Show Xiaomi's native translation card for [text].
     *
     * @param sourceLang BCP-47 code, or "" to auto-detect (default).
     * @param destLang   BCP-47 code, or "" to let Xiaomi pick the user's preferred target (default).
     * @return true if the launch was dispatched; false on blank text or any failure (caller keeps native).
     */
    fun translate(context: Context, text: String, sourceLang: String = "", destLang: String = ""): Boolean {
        if (text.isBlank()) return false
        return try {
            val intent = Intent(ACTION).apply {
                component = ComponentName(TARGET_PACKAGE, TARGET_ACTIVITY)
                addCategory(Intent.CATEGORY_DEFAULT)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(EXTRA_FROM, VAL_FROM)
                putExtra(EXTRA_FUNCTION, VAL_FUNCTION)
                putExtra(EXTRA_FLOATING_WINDOW_TYPE, VAL_FLOATING)
                putExtra(EXTRA_TEXT, text)
                putExtra(EXTRA_SOURCE_LANG, sourceLang)
                putExtra(EXTRA_DEST_LANG, destLang)
            }
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            // Activity missing / launch rejected (ROM drift) => no-op; caller keeps the OCR text.
            false
        }
    }
}
