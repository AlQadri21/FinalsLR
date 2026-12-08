package com.finals.lr.ui

import com.finals.lr.ui.overlay.OcclusionPolicy
import com.finals.lr.ui.overlay.ScreenRegion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcclusionPolicyTest {

    private val screenWidth = 1080
    private val screenHeight = 1920

    @Test
    fun aTemplateHitUnderOurOwnPixelsIsRejected() {
        val hud = ScreenRegion(10, 1500, 1070, 1700)

        val underTheHud = ScreenRegion(400, 1550, 520, 1620)
        val clearOfTheHud = ScreenRegion(400, 900, 520, 970)

        assertTrue(OcclusionPolicy.rejectsMatch(listOf(hud), underTheHud))
        assertFalse(OcclusionPolicy.rejectsMatch(listOf(hud), clearOfTheHud))
    }

    @Test
    fun aHitTouchingTheOverlayEdgeIsStillRejected() {
        val card = ScreenRegion(100, 100, 200, 200)
        val grazing = ScreenRegion(199, 150, 300, 180)

        assertTrue(OcclusionPolicy.rejectsMatch(listOf(card), grazing))
    }

    @Test
    fun aHitThatOnlyAbutsTheOverlayIsAllowed() {
        val card = ScreenRegion(100, 100, 200, 200)
        val abutting = ScreenRegion(200, 150, 300, 180)

        assertFalse(OcclusionPolicy.rejectsMatch(listOf(card), abutting))
    }

    @Test
    fun overlappingOverlayWindowsAreNotCountedTwice() {
        val a = ScreenRegion(0, 0, 100, 100)
        val b = ScreenRegion(50, 50, 150, 150)

        // 10000 + 10000 - 2500 overlap
        assertEquals(17_500L, OcclusionPolicy.coveredArea(listOf(a, b)))
    }

    @Test
    fun anEmptyOverlayCoversNothing() {
        assertEquals(0L, OcclusionPolicy.coveredArea(emptyList()))
        assertEquals(0L, OcclusionPolicy.coveredArea(listOf(ScreenRegion(5, 5, 5, 40))))
    }

    @Test
    fun theBubbleAloneDoesNotForceACollapse() {
        val bubble = ScreenRegion(24, 700, 192, 868)
        val mascot = ScreenRegion(860, 1300, 1060, 1550)

        assertFalse(
            OcclusionPolicy.shouldCollapseBeforeCapture(
                listOf(bubble, mascot),
                screenWidth,
                screenHeight,
            ),
        )
    }

    @Test
    fun anOpenPanelForcesACollapseBeforeCapture() {
        val panel = ScreenRegion(30, 1000, 1050, 1800)

        assertTrue(
            OcclusionPolicy.shouldCollapseBeforeCapture(
                listOf(panel),
                screenWidth,
                screenHeight,
            ),
        )
    }

    @Test
    fun coverageIsSafeOnAZeroSizedScreen() {
        assertEquals(0f, OcclusionPolicy.coverage(listOf(ScreenRegion(0, 0, 10, 10)), 0, 0), 0f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun anInvertedRegionIsRejected() {
        ScreenRegion(100, 0, 10, 50)
    }
}
