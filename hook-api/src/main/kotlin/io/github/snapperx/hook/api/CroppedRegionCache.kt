package io.github.snapperx.hook.api

import android.graphics.Bitmap

/**
 * Process-local, single-slot cache for the most recent H4 cropped-region Bitmap — so the in-process OCR /
 * translate keys added to the native ActionBar (H6, see
 * docs/reverse-engineering/hyperos-3-a16-fuxi/hook-candidates.md) can read the exact pixels the user just
 * selected WITHOUT any IPC, HardwareBuffer marshalling, or re-capture. This is the whole reason the MVP can
 * stay "Thin Hook": the crop already lives in the com.miui.screenshot heap; we just borrow a copy of it.
 *
 * ── WHY A DEFENSIVE COPY ──
 * The host's crop return (`s2.a#c(...)`, observed at H4) is `mutable=true` and is handed straight to the
 * native save AsyncTask, which may recycle/reuse that Bitmap immediately after. Holding the raw reference
 * would be a use-after-free. So [put] stores an immutable ARGB_8888 COPY we own; the host is free to recycle
 * its original.
 *
 * ── OWNERSHIP ──
 * The cache owns the stored copy and recycles the previous one on every [put]/[clear]. Readers obtain an
 * independent immutable copy via [snapshot] and own that returned Bitmap; they MUST recycle it when their
 * asynchronous action finishes. A session clear can therefore never recycle pixels still used by OCR.
 *
 * ── RED LINES (AGENTS.md) ──
 * Pixels live only in this process' heap; they are NEVER logged or persisted here. The copy is made only
 * inside the com.miui.screenshot host, only while the main switch is ON, and only for the crop the user
 * explicitly produced.
 *
 * Thread-safe: [put] runs on the host's save worker thread; [snapshot] on the OCR/UI action thread.
 */
object CroppedRegionCache {

    private val lock = Any()
    private var slot: Bitmap? = null

    /**
     * Store an immutable copy of [source], recycling any previous slot. If the source is recycled or the
     * copy fails, the previous slot is invalidated as well: returning an older selection is worse than
     * returning no selection.
     */
    fun put(source: Bitmap): Boolean = synchronized(lock) {
        val copy = try {
            if (source.isRecycled) null
            else source.copy(Bitmap.Config.ARGB_8888, /* isMutable = */ false)
        } catch (_: Throwable) {
            null
        }
        if (copy == null) {
            clearLocked()
            return false
        }
        val previous = slot
        slot = copy
        if (previous != null && previous !== copy && !previous.isRecycled) {
            runCatching { previous.recycle() }
        }
        true
    }

    /** Return an immutable caller-owned copy of the current crop. The caller MUST recycle it. */
    fun snapshot(): Bitmap? = synchronized(lock) {
        val current = slot
        if (current == null || current.isRecycled) {
            slot = null
            return null
        }
        try {
            current.copy(Bitmap.Config.ARGB_8888, /* isMutable = */ false)
        } catch (_: Throwable) {
            null
        }
    }

    /** Drop and recycle the cached crop (e.g. when the screenshot UI dismisses). Idempotent. */
    fun clear() {
        synchronized(lock) {
            clearLocked()
        }
    }

    private fun clearLocked() {
        val previous = slot
        slot = null
        if (previous != null && !previous.isRecycled) {
            runCatching { previous.recycle() }
        }
    }
}
