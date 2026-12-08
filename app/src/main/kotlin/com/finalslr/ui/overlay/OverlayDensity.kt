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
        /** A run opens at HUD: unread detail only gets in the way of the game. */
        val RUN_DEFAULT: OverlayDensity = HUD
    }
}
