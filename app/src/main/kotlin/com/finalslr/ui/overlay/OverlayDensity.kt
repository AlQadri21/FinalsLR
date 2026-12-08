package com.finals.lr.ui.overlay

/**
 * Three information densities. Each answers one question; see
 * docs/design/04-overlay-ux.md section 2.
 */
enum class OverlayDensity {
    /** "Is it running?" */
    BUBBLE,

    /** "How far along?" */
    HUD,

    /** "Why, and what next?" */
    PANEL,
    ;

    fun next(): OverlayDensity = entries[(ordinal + 1) % entries.size]

    companion object {
        /**
         * A run parks at BUBBLE, not at HUD as docs/design/04-overlay-ux.md
         * section 2 proposed.
         *
         * The reason is the capture path, found in the running code rather than
         * in the design: `screencap` records our own windows, so
         * FloatingOverlayService only keeps the overlay visible through a
         * capture while it fits the top-left safe zone that the game's own UI
         * does not use. A HUD-sized card does not fit, so defaulting to HUD
         * would hide and re-show the overlay on every template match - a flicker
         * for the whole run, in exchange for detail nobody reads while playing.
         * HUD stays the middle level a person chooses deliberately.
         */
        val RUN_DEFAULT: OverlayDensity = BUBBLE
    }
}
