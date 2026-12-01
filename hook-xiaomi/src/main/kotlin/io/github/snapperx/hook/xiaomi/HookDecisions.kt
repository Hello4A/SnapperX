package io.github.snapperx.hook.xiaomi

import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/** Pure, host-independent decisions kept separate so the obfuscated Hook plumbing stays testable. */
internal fun effectiveScreenshotType(messageWhat: Int, requestObjectType: Int?): Int? =
    if (messageWhat == 0) requestObjectType else messageWhat

internal fun forcePartialMessageWhat(
    messageWhat: Int,
    requestObjectType: Int?,
    bypassForcePartial: Boolean = false,
): Int? =
    if (!bypassForcePartial && (messageWhat == 1 || (messageWhat == 0 && requestObjectType == 1))) 3 else null

internal data class ActionBarGeometry(
    val buttonPx: Int,
    val gapPx: Int,
) {
    fun totalWidthPx(cellCount: Int): Int = cellCount * buttonPx + (cellCount - 1) * gapPx

    fun totalHeightPx(cellCount: Int): Int = cellCount * buttonPx + (cellCount - 1) * gapPx
}

internal data class VerticalRailPlacement(
    val topPx: Int,
    val endMarginPx: Int,
)

/**
 * Place a fixed-size vertical action rail inside the safe display area.
 *
 * Returns null rather than shrinking the buttons when the rail cannot fit; the caller then keeps Xiaomi's proven
 * horizontal action bar. [anchorFraction] is measured from the top of the safe area and is clamped so the whole rail
 * remains between the top/bottom safety margins.
 */
internal fun solveVerticalRailPlacement(
    screenHeightPx: Int,
    railHeightPx: Int,
    safeTopPx: Int,
    safeBottomPx: Int,
    safeEndPx: Int,
    edgeMarginPx: Int,
    anchorFraction: Float,
): VerticalRailPlacement? {
    require(screenHeightPx > 0)
    require(railHeightPx > 0)
    require(safeTopPx >= 0)
    require(safeBottomPx >= 0)
    require(safeEndPx >= 0)
    require(edgeMarginPx >= 0)
    require(anchorFraction in 0f..1f)

    val minimumTop = safeTopPx + edgeMarginPx
    val maximumBottom = screenHeightPx - safeBottomPx - edgeMarginPx
    if (maximumBottom - minimumTop < railHeightPx) return null

    val safeHeight = (screenHeightPx - safeTopPx - safeBottomPx).coerceAtLeast(0)
    val targetCenter = safeTopPx + (safeHeight * anchorFraction).roundToInt()
    val maximumTop = maximumBottom - railHeightPx
    val top = (targetCenter - railHeightPx / 2).coerceIn(minimumTop, maximumTop)
    return VerticalRailPlacement(
        topPx = top,
        endMarginPx = maxOf(edgeMarginPx, safeEndPx),
    )
}

internal data class SelectionBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

internal enum class SnapMotion {
    DOWN,
    MOVE,
    UP,
    CANCEL,
    OTHER,
}

/** How the two actions that remain available without a selection should be rendered this frame. */
internal enum class PersistentActionPresentation {
    FORCE_VISIBLE,
    MIRROR_NATIVE,
}

/**
 * Selection/action-bar state for the portrait-only Close and Screenshot cells.
 *
 * Xiaomi hides its normal action cells both while the rectangle is being manipulated and while no rectangle exists.
 * SnapperX must distinguish those cases: the two persistent actions hide during a gesture, but remain available when
 * the user has not selected anything (including after Repaint clears the rectangle).
 */
internal class PersistentActionVisibilityState {
    private var gestureActive = false
    private var hasSelection = false
    private var nativeWasVisibleForSelection = false

    @Synchronized
    fun reset() {
        gestureActive = false
        hasSelection = false
        nativeWasVisibleForSelection = false
    }

    @Synchronized
    fun onGestureStart() {
        gestureActive = true
    }

    @Synchronized
    fun onGestureEnd(hasValidSelection: Boolean) {
        gestureActive = false
        hasSelection = hasValidSelection
        nativeWasVisibleForSelection = false
    }

    @Synchronized
    fun presentation(nativeActionsVisible: Boolean): PersistentActionPresentation {
        if (gestureActive) return PersistentActionPresentation.MIRROR_NATIVE
        if (!hasSelection) return PersistentActionPresentation.FORCE_VISIBLE

        if (nativeActionsVisible) {
            nativeWasVisibleForSelection = true
        } else if (nativeWasVisibleForSelection) {
            // No gesture caused this visible -> hidden transition, so Xiaomi cleared the selection (Repaint).
            hasSelection = false
            nativeWasVisibleForSelection = false
            return PersistentActionPresentation.FORCE_VISIBLE
        }
        return PersistentActionPresentation.MIRROR_NATIVE
    }
}

internal enum class SelectionDragMode {
    CREATE,
    MOVE,
    LEFT,
    TOP,
    RIGHT,
    BOTTOM,
    LEFT_TOP,
    RIGHT_TOP,
    LEFT_BOTTOM,
    RIGHT_BOTTOM,
    OUTSIDE,
}

internal data class SnappedPoint(val x: Float, val y: Float)

/** Xiaomi's handle hit test, mirrored from `s2.a#d` so whole-selection movement can snap without touching fields. */
internal fun classifySelectionDrag(bounds: SelectionBounds, x: Float, y: Float): SelectionDragMode {
    val tolerance = when {
        bounds.width <= 200 || bounds.height <= 200 -> 25
        bounds.width <= 300 || bounds.height <= 300 -> 50
        bounds.width <= 400 || bounds.height <= 400 -> 75
        bounds.width <= 500 || bounds.height <= 500 -> 100
        bounds.width <= 600 || bounds.height <= 600 -> 125
        else -> 150
    }.toFloat()
    val toleranceSquared = tolerance * tolerance
    fun near(px: Float, py: Float): Boolean {
        val dx = x - px
        val dy = y - py
        return dx * dx + dy * dy <= toleranceSquared
    }

    if (near(bounds.left.toFloat(), bounds.top.toFloat())) return SelectionDragMode.LEFT_TOP
    if (near(bounds.right.toFloat(), bounds.top.toFloat())) return SelectionDragMode.RIGHT_TOP
    if (near(bounds.left.toFloat(), bounds.bottom.toFloat())) return SelectionDragMode.LEFT_BOTTOM
    if (near(bounds.right.toFloat(), bounds.bottom.toFloat())) return SelectionDragMode.RIGHT_BOTTOM
    if (near(bounds.left.toFloat(), (bounds.top + bounds.bottom) / 2f)) return SelectionDragMode.LEFT
    if (near((bounds.left + bounds.right) / 2f, bounds.top.toFloat())) return SelectionDragMode.TOP
    if (near(bounds.right.toFloat(), (bounds.top + bounds.bottom) / 2f)) return SelectionDragMode.RIGHT
    if (near((bounds.left + bounds.right) / 2f, bounds.bottom.toFloat())) return SelectionDragMode.BOTTOM
    return if (x in bounds.left.toFloat()..bounds.right.toFloat() &&
        y in bounds.top.toFloat()..bounds.bottom.toFloat()
    ) {
        SelectionDragMode.MOVE
    } else {
        SelectionDragMode.OUTSIDE
    }
}

/**
 * Stateful rectangle-edge snap policy. It adjusts only pointer coordinates; Xiaomi still creates, resizes, moves,
 * draws and crops its own selection object. Enter/exit thresholds are separate to prevent edge jitter.
 */
internal class RectangleEdgeSnapSession {
    private enum class Edge { LOW, HIGH }
    private data class Latch(val edge: Edge, val rawAnchor: Float)

    private class AxisState {
        private var latch: Latch? = null

        fun reset() {
            latch = null
        }

        fun captureTranslation(start: Int, end: Int, maximum: Int, raw: Float, enterPx: Int) {
            val lowDistance = start.coerceAtLeast(0)
            val highDistance = (maximum - end).coerceAtLeast(0)
            latch = when {
                lowDistance <= enterPx && lowDistance <= highDistance -> Latch(Edge.LOW, raw)
                highDistance <= enterPx -> Latch(Edge.HIGH, raw)
                else -> null
            }
        }

        fun direct(raw: Float, maximum: Int, enterPx: Int, exitPx: Int): Float {
            latch?.let { active ->
                val released = when (active.edge) {
                    Edge.LOW -> raw - active.rawAnchor > exitPx
                    Edge.HIGH -> active.rawAnchor - raw > exitPx
                }
                if (!released) return if (active.edge == Edge.LOW) 0f else maximum.toFloat()
                latch = null
                return raw
            }

            val nearLow = raw <= enterPx
            val nearHigh = maximum - raw <= enterPx
            return when {
                nearLow && nearHigh && kotlin.math.abs(raw) <= kotlin.math.abs(maximum - raw) -> {
                    latch = Latch(Edge.LOW, raw)
                    0f
                }
                nearLow && !nearHigh -> {
                    latch = Latch(Edge.LOW, raw)
                    0f
                }
                nearHigh -> {
                    latch = Latch(Edge.HIGH, raw)
                    maximum.toFloat()
                }
                else -> raw
            }
        }

        fun translationDelta(
            raw: Float,
            rawDelta: Float,
            start: Int,
            end: Int,
            maximum: Int,
            enterPx: Int,
            exitPx: Int,
        ): Float {
            val clampedDelta = rawDelta.coerceIn(-start.toFloat(), (maximum - end).toFloat())
            latch?.let { active ->
                val released = when (active.edge) {
                    Edge.LOW -> raw - active.rawAnchor > exitPx
                    Edge.HIGH -> active.rawAnchor - raw > exitPx
                }
                if (!released) {
                    return if (active.edge == Edge.LOW) -start.toFloat() else (maximum - end).toFloat()
                }
                latch = null
                // Catch the rectangle up to the finger when hysteresis releases. Using only the latest raw delta
                // would leave a permanent offset after one or more stationary frames at the edge.
                return (raw - active.rawAnchor).coerceIn(-start.toFloat(), (maximum - end).toFloat())
            }

            val candidateStart = start + clampedDelta
            val candidateEnd = end + clampedDelta
            val nearLow = candidateStart <= enterPx
            val nearHigh = maximum - candidateEnd <= enterPx
            if (!nearLow && !nearHigh) return clampedDelta

            val lowCorrection = -start.toFloat()
            val highCorrection = (maximum - end).toFloat()
            return if (nearLow && (!nearHigh || kotlin.math.abs(lowCorrection) <= kotlin.math.abs(highCorrection))) {
                latch = Latch(Edge.LOW, raw)
                lowCorrection
            } else {
                latch = Latch(Edge.HIGH, raw)
                highCorrection
            }
        }
    }

    private var mode = SelectionDragMode.OUTSIDE
    private var active = false
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var lastForwardedX = 0f
    private var lastForwardedY = 0f
    private val horizontal = AxisState()
    private val vertical = AxisState()

    @Synchronized
    fun reset() {
        active = false
        mode = SelectionDragMode.OUTSIDE
        horizontal.reset()
        vertical.reset()
    }

    @Synchronized
    fun transform(
        action: SnapMotion,
        x: Float,
        y: Float,
        viewWidth: Int,
        viewHeight: Int,
        bounds: SelectionBounds?,
        enterPx: Int,
        exitPx: Int,
    ): SnappedPoint {
        if (viewWidth <= 0 || viewHeight <= 0 || enterPx < 0 || exitPx < enterPx) {
            if (action == SnapMotion.UP || action == SnapMotion.CANCEL) reset()
            return SnappedPoint(x, y)
        }
        return when (action) {
            SnapMotion.DOWN -> start(x, y, viewWidth, viewHeight, bounds, enterPx, exitPx)
            SnapMotion.MOVE -> move(x, y, viewWidth, viewHeight, bounds, enterPx, exitPx)
            SnapMotion.UP, SnapMotion.CANCEL -> SnappedPoint(x, y).also { reset() }
            SnapMotion.OTHER -> SnappedPoint(x, y)
        }
    }

    private fun start(
        x: Float,
        y: Float,
        viewWidth: Int,
        viewHeight: Int,
        bounds: SelectionBounds?,
        enterPx: Int,
        exitPx: Int,
    ): SnappedPoint {
        reset()
        mode = if (bounds == null) SelectionDragMode.CREATE else classifySelectionDrag(bounds, x, y)
        active = mode != SelectionDragMode.OUTSIDE
        var forwardedX = x
        var forwardedY = y
        if (mode == SelectionDragMode.CREATE) {
            forwardedX = horizontal.direct(x, viewWidth, enterPx, exitPx)
            forwardedY = vertical.direct(y, viewHeight, enterPx, exitPx)
        } else if (mode == SelectionDragMode.MOVE && bounds != null) {
            horizontal.captureTranslation(bounds.left, bounds.right, viewWidth, x, enterPx)
            vertical.captureTranslation(bounds.top, bounds.bottom, viewHeight, y, enterPx)
        }
        lastRawX = x
        lastRawY = y
        lastForwardedX = forwardedX
        lastForwardedY = forwardedY
        return SnappedPoint(forwardedX, forwardedY)
    }

    private fun move(
        x: Float,
        y: Float,
        viewWidth: Int,
        viewHeight: Int,
        bounds: SelectionBounds?,
        enterPx: Int,
        exitPx: Int,
    ): SnappedPoint {
        if (!active) return SnappedPoint(x, y)
        var forwardedX = x
        var forwardedY = y
        when (mode) {
            SelectionDragMode.CREATE -> {
                forwardedX = horizontal.direct(x, viewWidth, enterPx, exitPx)
                forwardedY = vertical.direct(y, viewHeight, enterPx, exitPx)
            }
            SelectionDragMode.MOVE -> if (bounds != null) {
                val dx = horizontal.translationDelta(
                    raw = x,
                    rawDelta = x - lastRawX,
                    start = bounds.left,
                    end = bounds.right,
                    maximum = viewWidth,
                    enterPx = enterPx,
                    exitPx = exitPx,
                )
                val dy = vertical.translationDelta(
                    raw = y,
                    rawDelta = y - lastRawY,
                    start = bounds.top,
                    end = bounds.bottom,
                    maximum = viewHeight,
                    enterPx = enterPx,
                    exitPx = exitPx,
                )
                forwardedX = lastForwardedX + dx
                forwardedY = lastForwardedY + dy
            }
            SelectionDragMode.LEFT -> forwardedX = horizontal.direct(x, viewWidth, enterPx, exitPx)
            SelectionDragMode.RIGHT -> forwardedX = horizontal.direct(x, viewWidth, enterPx, exitPx)
            SelectionDragMode.TOP -> forwardedY = vertical.direct(y, viewHeight, enterPx, exitPx)
            SelectionDragMode.BOTTOM -> forwardedY = vertical.direct(y, viewHeight, enterPx, exitPx)
            SelectionDragMode.LEFT_TOP,
            SelectionDragMode.RIGHT_TOP,
            SelectionDragMode.LEFT_BOTTOM,
            SelectionDragMode.RIGHT_BOTTOM
            -> {
                forwardedX = horizontal.direct(x, viewWidth, enterPx, exitPx)
                forwardedY = vertical.direct(y, viewHeight, enterPx, exitPx)
            }
            SelectionDragMode.OUTSIDE -> Unit
        }
        lastRawX = x
        lastRawY = y
        lastForwardedX = forwardedX
        lastForwardedY = forwardedY
        return SnappedPoint(forwardedX, forwardedY)
    }
}

/**
 * One-shot marker for the next framework-originated fullscreen request.
 *
 * H11 asks Android's input/window-policy path to take the screenshot. The resulting service Message arrives later on
 * Xiaomi's dispatcher thread, so a ThreadLocal cannot bridge the request. The deadline prevents a failed injection
 * from leaving a permanent hole in H10; non-fullscreen messages never consume the marker.
 */
internal class OneShotForcePartialBypass(
    private val timeoutNanos: Long = 3_000_000_000L,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private val expiresAtNanos = AtomicLong(0L)

    fun arm() {
        expiresAtNanos.set(nanoTime() + timeoutNanos)
    }

    fun consumeIfArmed(): Boolean {
        while (true) {
            val expiresAt = expiresAtNanos.get()
            if (expiresAt == 0L) return false
            if (nanoTime() > expiresAt) {
                if (expiresAtNanos.compareAndSet(expiresAt, 0L)) return false
                continue
            }
            if (expiresAtNanos.compareAndSet(expiresAt, 0L)) return true
        }
    }

    fun cancel(): Boolean = expiresAtNanos.getAndSet(0L) != 0L

    fun isArmed(): Boolean {
        val expiresAt = expiresAtNanos.get()
        return expiresAt != 0L && nanoTime() <= expiresAt
    }
}

internal fun actionIconSize(buttonPx: Int): Int = (buttonPx * 0.5f).toInt().coerceAtLeast(1)

/**
 * Preserve the native button size when possible, then tighten the gaps, then shrink every cell uniformly.
 * The final emergency gap cap keeps the row inside [availablePx] even on displays narrower than the baseline.
 */
internal fun solveActionBarGeometry(
    availablePx: Int,
    nativeButtonPx: Int,
    cellCount: Int,
    preferredGapPx: Int,
    minimumGapPx: Int,
): ActionBarGeometry {
    require(availablePx > 0)
    require(nativeButtonPx > 0)
    require(cellCount > 1)

    val preferredGap = preferredGapPx.coerceAtLeast(0)
    val minimumGap = minimumGapPx.coerceIn(0, preferredGap)
    val preferredWidth = cellCount * nativeButtonPx + (cellCount - 1) * preferredGap
    if (preferredWidth <= availablePx) return ActionBarGeometry(nativeButtonPx, preferredGap)

    val gapWithNativeButtons = (availablePx - cellCount * nativeButtonPx) / (cellCount - 1)
    if (gapWithNativeButtons >= minimumGap) {
        return ActionBarGeometry(nativeButtonPx, gapWithNativeButtons.coerceAtMost(preferredGap))
    }

    val gap = minimumGap.coerceAtMost(((availablePx - cellCount) / (cellCount - 1)).coerceAtLeast(0))
    val button = ((availablePx - (cellCount - 1) * gap) / cellCount).coerceAtLeast(1)
    return ActionBarGeometry(button, gap)
}

internal fun matchesHookProfileVersion(runningVersionCode: Long, profileVersionCode: Long): Boolean =
    runningVersionCode == 0L || runningVersionCode == profileVersionCode

/** Map source-form profile names to JVM Class.name form. */
internal fun canonicalHookTypeName(name: String): String = when (name) {
    "float[]" -> "[F"
    "int[]" -> "[I"
    "byte[]" -> "[B"
    "long[]" -> "[J"
    else -> if (name.endsWith("[]")) "[L${name.dropLast(2)};" else name
}
