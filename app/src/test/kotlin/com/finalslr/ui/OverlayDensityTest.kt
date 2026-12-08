package com.finals.lr.ui

import com.finals.lr.ui.overlay.OverlayDensity
import org.junit.Assert.assertEquals
import org.junit.Test

class OverlayDensityTest {
    @Test
    fun `cycles bubble to hud to panel and back`() {
        assertEquals(OverlayDensity.HUD, OverlayDensity.BUBBLE.next())
        assertEquals(OverlayDensity.PANEL, OverlayDensity.HUD.next())
        assertEquals(OverlayDensity.BUBBLE, OverlayDensity.PANEL.next())
    }

    @Test
    fun `a run parks at the capsule so the capture path does not flicker`() {
        assertEquals(OverlayDensity.BUBBLE, OverlayDensity.RUN_DEFAULT)
    }
}
