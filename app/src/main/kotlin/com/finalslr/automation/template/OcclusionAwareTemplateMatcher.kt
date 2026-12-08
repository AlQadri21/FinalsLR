package com.finals.lr.automation.template

import android.graphics.Bitmap
import android.graphics.Rect
import com.finals.lr.ui.overlay.OcclusionPolicy
import com.finals.lr.ui.overlay.OverlayOcclusion
import com.finals.lr.ui.overlay.ScreenRegion

/**
 * Rejects a match that lands under our own overlay pixels.
 *
 * AGENTS.md: "Never perform blind taps after a template match failure." The
 * subtler version of that failure is a match that succeeds for the wrong
 * reason - overlay chrome scoring against a template - and then authorises a
 * tap at coordinates the game has nothing at. A hit touching our pixels at all
 * is discarded; there is no partial credit, because a partly covered button is
 * not safe to press either.
 *
 * A decorator rather than a change inside [OpenCvTemplateMatcher]: the match
 * loop is the hot path and has no business knowing about windows.
 */
class OcclusionAwareTemplateMatcher(
    private val delegate: TemplateMatcher,
    private val occludedRegions: () -> List<ScreenRegion> = OverlayOcclusion::regions,
) : TemplateMatcher {

    override fun find(
        frame: Bitmap,
        template: Template,
        minConfidence: Float,
    ): MatchResult = screen(delegate.find(frame, template, minConfidence))

    override fun findInRegion(
        frame: Bitmap,
        template: Template,
        minConfidence: Float,
        region: Rect?,
    ): MatchResult = screen(delegate.findInRegion(frame, template, minConfidence, region))

    private fun screen(result: MatchResult): MatchResult {
        val bounds = result.bounds ?: return result
        if (!result.found) return result
        val match = ScreenRegion(bounds.left, bounds.top, bounds.right, bounds.bottom)
        return if (rejects(match)) NO_MATCH else result
    }

    /**
     * The decision itself, free of android.graphics.Rect so it can be tested on
     * the JVM: Rect is a stub there and its fields read back as zero.
     */
    internal fun rejects(match: ScreenRegion): Boolean {
        val occluded = occludedRegions()
        if (occluded.isEmpty()) return false
        return OcclusionPolicy.rejectsMatch(occluded, match)
    }

    private companion object {
        val NO_MATCH = MatchResult(found = false, confidence = 0f, bounds = null)
    }
}
