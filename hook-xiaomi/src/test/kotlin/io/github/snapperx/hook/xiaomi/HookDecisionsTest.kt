package io.github.snapperx.hook.xiaomi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HookDecisionsTest {

    @Test
    fun fullscreenMessagesRewriteToNativePartialCase() {
        assertEquals(3, forcePartialMessageWhat(messageWhat = 1, requestObjectType = null))
        assertEquals(3, forcePartialMessageWhat(messageWhat = 0, requestObjectType = 1))
    }

    @Test
    fun nonFullscreenMessagesRemainUntouched() {
        assertNull(forcePartialMessageWhat(messageWhat = 3, requestObjectType = null))
        assertNull(forcePartialMessageWhat(messageWhat = 0, requestObjectType = 3))
        assertNull(forcePartialMessageWhat(messageWhat = 0, requestObjectType = null))
    }

    @Test
    fun internalFullscreenRequestBypassesForcePartialExactlyOnce() {
        val bypass = OneShotForcePartialBypass()
        assertFalse(bypass.isArmed())
        bypass.arm()
        assertTrue(bypass.isArmed())
        assertTrue(bypass.consumeIfArmed())
        assertFalse(bypass.consumeIfArmed())
        assertFalse(bypass.isArmed())
        assertEquals(3, forcePartialMessageWhat(messageWhat = 1, requestObjectType = null))
    }

    @Test
    fun internalFullscreenBypassExpiresAndCanBeCancelled() {
        var now = 100L
        val bypass = OneShotForcePartialBypass(timeoutNanos = 10L) { now }

        bypass.arm()
        now = 111L
        assertFalse(bypass.consumeIfArmed())

        bypass.arm()
        assertTrue(bypass.cancel())
        assertFalse(bypass.consumeIfArmed())
        assertFalse(bypass.cancel())
    }

    @Test
    fun effectiveTypeUsesRequestObjectOnlyForZeroWhat() {
        assertEquals(1, effectiveScreenshotType(0, 1))
        assertEquals(3, effectiveScreenshotType(3, 1))
        assertNull(effectiveScreenshotType(0, null))
    }

    @Test
    fun unknownRunningVersionUsesStructuralVerification() {
        assertTrue(matchesHookProfileVersion(0, 10602018))
        assertTrue(matchesHookProfileVersion(10602018, 10602018))
        assertFalse(matchesHookProfileVersion(10602019, 10602018))
    }

    @Test
    fun canonicalTypeNamesHandlePrimitiveAndObjectArrays() {
        assertEquals("[F", canonicalHookTypeName("float[]"))
        assertEquals("[Landroid.view.View;", canonicalHookTypeName("android.view.View[]"))
        assertEquals("int", canonicalHookTypeName("int"))
    }

    @Test
    fun sevenCellsFitBaselineWidthByShrinkingEveryButtonUniformly() {
        val geometry = solveActionBarGeometry(
            availablePx = 1026, // 1080px baseline minus two 10dp/27px side margins at 440dpi.
            nativeButtonPx = 154,
            cellCount = 7,
            preferredGapPx = 38,
            minimumGapPx = 16,
        )

        assertEquals(132, geometry.buttonPx)
        assertEquals(16, geometry.gapPx)
        assertEquals(66, actionIconSize(geometry.buttonPx))
        assertTrue(geometry.totalWidthPx(7) <= 1026)
    }

    @Test
    fun sevenCellsFitXiaomi13PortraitRailAtBaseEdgeMarginWhenEndInsetIsZero() {
        val geometry = solveActionBarGeometry(
            availablePx = 1026,
            nativeButtonPx = 154,
            cellCount = 7,
            preferredGapPx = 38,
            minimumGapPx = 16,
        )
        val railHeight = geometry.totalHeightPx(8)

        val placement = solveVerticalRailPlacement(
            screenHeightPx = 2400,
            railHeightPx = railHeight,
            safeTopPx = 88,
            safeBottomPx = 72,
            safeEndPx = 0,
            edgeMarginPx = 22,
            anchorFraction = 0.42f,
        )

        requireNotNull(placement)
        assertEquals(132, geometry.buttonPx)
        assertEquals(16, geometry.gapPx)
        assertEquals(1168, railHeight)
        assertEquals(445, placement.topPx)
        assertEquals(22, placement.endMarginPx)
        assertTrue(placement.topPx >= 88 + 22)
        assertTrue(placement.topPx + railHeight <= 2400 - 72 - 22)
    }

    @Test
    fun persistentActionsRemainVisibleWheneverThereIsNoSelection() {
        val state = PersistentActionVisibilityState()

        assertEquals(
            PersistentActionPresentation.FORCE_VISIBLE,
            state.presentation(nativeActionsVisible = false),
        )

        state.onGestureStart()
        assertEquals(
            PersistentActionPresentation.MIRROR_NATIVE,
            state.presentation(nativeActionsVisible = false),
        )

        state.onGestureEnd(hasValidSelection = false)
        assertEquals(
            PersistentActionPresentation.FORCE_VISIBLE,
            state.presentation(nativeActionsVisible = false),
        )
    }

    @Test
    fun persistentActionsFollowNativeBarForAValidSelectionAndReturnAfterRepaint() {
        val state = PersistentActionVisibilityState()

        state.onGestureStart()
        state.onGestureEnd(hasValidSelection = true)
        assertEquals(
            PersistentActionPresentation.MIRROR_NATIVE,
            state.presentation(nativeActionsVisible = true),
        )
        assertEquals(
            PersistentActionPresentation.FORCE_VISIBLE,
            state.presentation(nativeActionsVisible = false),
        )
    }

    @Test
    fun persistentActionsResetForANewScreenshotSession() {
        val state = PersistentActionVisibilityState()
        state.onGestureStart()
        state.onGestureEnd(hasValidSelection = true)
        state.presentation(nativeActionsVisible = true)

        state.reset()

        assertEquals(
            PersistentActionPresentation.FORCE_VISIBLE,
            state.presentation(nativeActionsVisible = false),
        )
    }

    @Test
    fun portraitRailAnchorClampsInsideSafeTopAndBottomEdges() {
        val topPlacement = solveVerticalRailPlacement(
            screenHeightPx = 1200,
            railHeightPx = 800,
            safeTopPx = 100,
            safeBottomPx = 100,
            safeEndPx = 0,
            edgeMarginPx = 20,
            anchorFraction = 0f,
        )
        val bottomPlacement = solveVerticalRailPlacement(
            screenHeightPx = 1200,
            railHeightPx = 800,
            safeTopPx = 100,
            safeBottomPx = 100,
            safeEndPx = 0,
            edgeMarginPx = 20,
            anchorFraction = 1f,
        )

        assertEquals(120, requireNotNull(topPlacement).topPx)
        assertEquals(280, requireNotNull(bottomPlacement).topPx)
    }

    @Test
    fun portraitRailFallsBackWhenSafeHeightIsTooShort() {
        assertNull(
            solveVerticalRailPlacement(
                screenHeightPx = 900,
                railHeightPx = 800,
                safeTopPx = 60,
                safeBottomPx = 60,
                safeEndPx = 0,
                edgeMarginPx = 20,
                anchorFraction = 0.42f,
            ),
        )
    }

    @Test
    fun rectangleHitTestMatchesNativeHandlesBeforeCenterMove() {
        val bounds = SelectionBounds(left = 100, top = 100, right = 900, bottom = 1200)

        assertEquals(SelectionDragMode.LEFT_TOP, classifySelectionDrag(bounds, 100f, 100f))
        assertEquals(SelectionDragMode.RIGHT, classifySelectionDrag(bounds, 900f, 650f))
        assertEquals(SelectionDragMode.MOVE, classifySelectionDrag(bounds, 500f, 650f))
        assertEquals(SelectionDragMode.OUTSIDE, classifySelectionDrag(bounds, 50f, 1500f))
    }

    @Test
    fun newRectangleSnapsToEdgeAndUsesReleaseHysteresis() {
        val snap = RectangleEdgeSnapSession()

        assertEquals(
            SnappedPoint(0f, 300f),
            snap.transform(SnapMotion.DOWN, 20f, 300f, 1080, 2400, null, 33, 50),
        )
        assertEquals(
            SnappedPoint(0f, 300f),
            snap.transform(SnapMotion.MOVE, 50f, 300f, 1080, 2400, null, 33, 50),
        )
        assertEquals(
            SnappedPoint(80f, 300f),
            snap.transform(SnapMotion.MOVE, 80f, 300f, 1080, 2400, null, 33, 50),
        )
        assertEquals(
            SnappedPoint(1080f, 300f),
            snap.transform(SnapMotion.MOVE, 1055f, 300f, 1080, 2400, null, 33, 50),
        )
    }

    @Test
    fun rightHandleSnapsAndDoesNotJitterAtBoundary() {
        val snap = RectangleEdgeSnapSession()
        val bounds = SelectionBounds(left = 200, top = 300, right = 1030, bottom = 1200)

        assertEquals(
            SnappedPoint(1030f, 750f),
            snap.transform(SnapMotion.DOWN, 1030f, 750f, 1080, 2400, bounds, 33, 50),
        )
        assertEquals(
            SnappedPoint(1080f, 750f),
            snap.transform(SnapMotion.MOVE, 1055f, 750f, 1080, 2400, bounds, 33, 50),
        )
        assertEquals(
            SnappedPoint(1080f, 750f),
            snap.transform(SnapMotion.MOVE, 1025f, 750f, 1080, 2400, bounds, 33, 50),
        )
        assertEquals(
            SnappedPoint(995f, 750f),
            snap.transform(SnapMotion.MOVE, 995f, 750f, 1080, 2400, bounds, 33, 50),
        )
    }

    @Test
    fun movingWholeRectangleSnapsNearestEdgeWithoutChangingSize() {
        val snap = RectangleEdgeSnapSession()

        var bounds = SelectionBounds(left = 600, top = 400, right = 1000, bottom = 900)
        assertEquals(
            SnappedPoint(800f, 650f),
            snap.transform(SnapMotion.DOWN, 800f, 650f, 1080, 2400, bounds, 33, 50),
        )
        assertEquals(
            SnappedPoint(830f, 650f),
            snap.transform(SnapMotion.MOVE, 830f, 650f, 1080, 2400, bounds, 33, 50),
        )

        bounds = SelectionBounds(left = 630, top = 400, right = 1030, bottom = 900)
        assertEquals(
            SnappedPoint(880f, 650f),
            snap.transform(SnapMotion.MOVE, 850f, 650f, 1080, 2400, bounds, 33, 50),
        )

        bounds = SelectionBounds(left = 680, top = 400, right = 1080, bottom = 900)
        assertEquals(
            SnappedPoint(880f, 650f),
            snap.transform(SnapMotion.MOVE, 860f, 650f, 1080, 2400, bounds, 33, 50),
        )
        assertEquals(
            SnappedPoint(820f, 650f),
            snap.transform(SnapMotion.MOVE, 790f, 650f, 1080, 2400, bounds, 33, 50),
        )
        assertEquals(400, bounds.width)
        assertEquals(500, bounds.height)
    }

    @Test
    fun rectangleCornerCanSnapBothAxesInOneMove() {
        val snap = RectangleEdgeSnapSession()
        val bounds = SelectionBounds(left = 100, top = 100, right = 900, bottom = 2100)

        snap.transform(SnapMotion.DOWN, 100f, 100f, 1080, 2400, bounds, 33, 50)
        assertEquals(
            SnappedPoint(0f, 0f),
            snap.transform(SnapMotion.MOVE, 20f, 25f, 1080, 2400, bounds, 33, 50),
        )
    }

    @Test
    fun sixCellSolverKeepsNativeButtonSizeWhenTighterGapsAreEnough() {
        val geometry = solveActionBarGeometry(
            availablePx = 1026,
            nativeButtonPx = 154,
            cellCount = 6,
            preferredGapPx = 38,
            minimumGapPx = 16,
        )

        assertEquals(154, geometry.buttonPx)
        assertEquals(20, geometry.gapPx)
        assertTrue(geometry.totalWidthPx(6) <= 1026)
    }

    @Test
    fun extremelyNarrowRowsStillStayWithinAvailableWidth() {
        val geometry = solveActionBarGeometry(
            availablePx = 20,
            nativeButtonPx = 56,
            cellCount = 7,
            preferredGapPx = 14,
            minimumGapPx = 6,
        )

        assertTrue(geometry.buttonPx > 0)
        assertTrue(geometry.gapPx >= 0)
        assertTrue(geometry.totalWidthPx(7) <= 20)
    }
}
