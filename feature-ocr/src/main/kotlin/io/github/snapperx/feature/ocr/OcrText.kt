package io.github.snapperx.feature.ocr

/**
 * Result of an OCR pass. MVP carries the full recognized text ([text]); per-line geometry
 * (`OCRLine.line_text` + `Location`) can be added later when we draw selection overlays.
 *
 * NEVER log [text] — it is user content (AGENTS.md red line).
 */
data class OcrText(val text: String) {
    val isBlank: Boolean get() = text.isBlank()
}
