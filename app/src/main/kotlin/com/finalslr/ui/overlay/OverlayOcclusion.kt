package com.finals.lr.ui.overlay

import com.finals.lr.domain.model.ActiveDisplayMapping
import com.finals.lr.domain.model.ScreenPoint

/**
 * Where our own windows are, in screen pixels, for whoever consumes a capture.
 *
 * `RootScreenCapture` shells out to `screencap`, which records the whole
 * framebuffer, so a template that sits under the overlay cannot be found and a
 * stray overlay pixel can raise a match score. [OverlayVisibilityGate] answers
 * that by hiding the windows; this answers it by naming the pixels, which costs
 * no flicker. The two are complementary, not alternatives.
 *
 * Registered by FloatingOverlayService while its windows exist. With nothing
 * registered the list is empty, which is the honest answer: no overlay, no
 * occlusion.
 *
 * See docs/design/04-overlay-ux.md section 6.
 */
object OverlayOcclusion {
    @Volatile
    private var provider: (() -> List<ScreenRegion>)? = null

    fun register(provider: () -> List<ScreenRegion>) {
        this.provider = provider
    }

    fun unregister() {
        provider = null
    }

    /**
     * Region overlay dalam koordinat kanonik HP, bahasa yang sama
     * dengan frame hasil normalisasi dan titik tap bot. Provider
     * melaporkan piksel perangkat; di HP pemetaannya identity
     * (tidak berubah), di emulator 1280x720 region diskalakan ke
     * kanvas 2340x1080 supaya penolakan match di bawah overlay tetap
     * tepat.
     */
    fun regions(): List<ScreenRegion> {
        val deviceRegions = provider?.invoke() ?: return emptyList()
        val mapping = ActiveDisplayMapping.current()
        if (mapping.isIdentity) return deviceRegions
        return deviceRegions.map { region ->
            val topLeft = mapping.deviceToCanonical(
                ScreenPoint(region.left, region.top),
            )
            val bottomRight = mapping.deviceToCanonical(
                ScreenPoint(
                    (region.right - 1).coerceAtLeast(region.left),
                    (region.bottom - 1).coerceAtLeast(region.top),
                ),
            )
            ScreenRegion(
                left = topLeft.x,
                top = topLeft.y,
                right = bottomRight.x + 1,
                bottom = bottomRight.y + 1,
            )
        }
    }
}
