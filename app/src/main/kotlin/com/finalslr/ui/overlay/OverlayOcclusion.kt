package com.finals.lr.ui.overlay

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

    fun regions(): List<ScreenRegion> = provider?.invoke() ?: emptyList()
}
