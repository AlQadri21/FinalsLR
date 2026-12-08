package com.finals.lr.automation

import android.graphics.Bitmap
import android.graphics.Rect
import com.finals.lr.automation.template.MatchResult
import com.finals.lr.automation.template.OcclusionAwareTemplateMatcher
import com.finals.lr.automation.template.Template
import com.finals.lr.automation.template.TemplateMatcher
import com.finals.lr.ui.overlay.ScreenRegion
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exercises the screening decision, not the frame handling: android.graphics
 * types are stubs in a JVM unit test, so a Rect built here reads back as zero
 * and would prove nothing.
 */
class OcclusionAwareTemplateMatcherTest {
    private val overlay = listOf(ScreenRegion(0, 0, 240, 100))

    private fun rejects(match: ScreenRegion, occluded: List<ScreenRegion> = overlay): Boolean =
        OcclusionAwareTemplateMatcher(
            delegate = NoMatcher,
            occludedRegions = { occluded },
        ).rejects(match)

    @Test
    fun `a match under the overlay is rejected`() {
        assertTrue(rejects(ScreenRegion(20, 20, 60, 60)))
    }

    @Test
    fun `a match that only clips the overlay corner is still rejected`() {
        // A partly covered button is not safe to press either, so no partial credit.
        assertTrue(rejects(ScreenRegion(230, 90, 300, 160)))
    }

    @Test
    fun `a match flush against the overlay edge is allowed`() {
        // Right and bottom are exclusive, so touching at x=240 is not overlap.
        assertFalse(rejects(ScreenRegion(240, 0, 300, 100)))
    }

    @Test
    fun `a match clear of the overlay is allowed`() {
        assertFalse(rejects(ScreenRegion(400, 400, 460, 460)))
    }

    @Test
    fun `with no overlay on screen nothing is rejected`() {
        assertFalse(rejects(ScreenRegion(0, 0, 50, 50), occluded = emptyList()))
    }

    private object NoMatcher : TemplateMatcher {
        override fun find(frame: Bitmap, template: Template, minConfidence: Float): MatchResult =
            throw AssertionError("the screening decision must not run the delegate")

        override fun findInRegion(
            frame: Bitmap,
            template: Template,
            minConfidence: Float,
            region: Rect?,
        ): MatchResult = find(frame, template, minConfidence)
    }
}
