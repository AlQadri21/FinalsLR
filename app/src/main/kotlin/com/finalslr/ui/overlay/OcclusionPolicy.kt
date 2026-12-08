package com.finals.lr.ui.overlay

/** A rectangle in screen pixels. Right and bottom are exclusive. */
data class ScreenRegion(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    init {
        require(right >= left && bottom >= top) { "ScreenRegion must not be inverted" }
    }

    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val area: Long get() = width.toLong() * height.toLong()

    fun intersects(other: ScreenRegion): Boolean =
        left < other.right && other.left < right && top < other.bottom && other.top < bottom
}

/**
 * `RootScreenCapture` shells out to `screencap`, which records the whole
 * framebuffer — our overlay windows and the mascot included. Anything that
 * consumes a capture has to know which pixels are ours.
 *
 * Two contracts, both implemented here:
 *  - [rejectsMatch]  the no-flicker path: a template hit that lands under our
 *    own pixels is not a hit. Prevents false matches, and prevents the blind
 *    taps AGENTS.md forbids.
 *  - [shouldCollapseBeforeCapture]  when we cover too much of the screen to
 *    mask our way out of it, the overlay collapses to the bubble first.
 *
 * See docs/design/04-overlay-ux.md section 6.
 */
object OcclusionPolicy {

    /** Above this share of the screen, masking is no longer good enough. */
    const val COLLAPSE_THRESHOLD: Float = 0.15f

    /** A template hit touching our pixels at all is rejected; no partial credit. */
    fun rejectsMatch(occluded: List<ScreenRegion>, match: ScreenRegion): Boolean =
        occluded.any { it.intersects(match) }

    /** Union area, so overlapping overlay windows are not counted twice. */
    fun coveredArea(regions: List<ScreenRegion>): Long {
        val rects = regions.filter { it.area > 0 }
        if (rects.isEmpty()) return 0L
        val xs = rects.flatMap { listOf(it.left, it.right) }.distinct().sorted()
        var total = 0L
        for (i in 0 until xs.size - 1) {
            val x0 = xs[i]
            val x1 = xs[i + 1]
            val slabWidth = (x1 - x0).toLong()
            if (slabWidth <= 0L) continue
            val spans = rects
                .filter { it.left <= x0 && it.right >= x1 }
                .map { it.top to it.bottom }
                .sortedBy { it.first }
            var covered = 0L
            var cursor = Int.MIN_VALUE
            for ((top, bottom) in spans) {
                val start = maxOf(top, cursor)
                if (bottom > start) {
                    covered += (bottom - start).toLong()
                    cursor = bottom
                }
            }
            total += covered * slabWidth
        }
        return total
    }

    fun coverage(regions: List<ScreenRegion>, screenWidth: Int, screenHeight: Int): Float {
        val screenArea = screenWidth.toLong() * screenHeight.toLong()
        if (screenArea <= 0L) return 0f
        return (coveredArea(regions).toDouble() / screenArea.toDouble()).toFloat()
    }

    fun shouldCollapseBeforeCapture(
        regions: List<ScreenRegion>,
        screenWidth: Int,
        screenHeight: Int,
    ): Boolean = coverage(regions, screenWidth, screenHeight) > COLLAPSE_THRESHOLD
}
