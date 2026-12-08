package com.finals.lr.ui.mascot

/**
 * The poke ladder: how annoyed Brown gets, and when he forgets about it.
 * Pure so the escalation is unit tested rather than tapped at by hand.
 *
 * See docs/design/05-maskot-brown.md section 3.
 */
object MascotReaction {

    /** Pokes stop accumulating once he has been left alone this long. */
    const val RESET_WINDOW_MS: Long = 2_600L

    /** Poke count at which he stops being polite. */
    const val RAGE_AT: Int = 7

    const val MAX_TIER: Int = 3

    const val EASTER_EGG_AT: Int = 25

    /** Hard cap from the performance budget: 14 live particles. */
    const val MAX_SPARKS: Int = 14

    fun nextPokeCount(previousCount: Int, lastPokeAtMs: Long, nowMs: Long): Int =
        if (previousCount <= 0 || nowMs - lastPokeAtMs > RESET_WINDOW_MS) 1 else previousCount + 1

    /** Tiers 0..3 over pairs of pokes: 1-2, 3-4, 5-6, 7+. */
    fun tierFor(pokeCount: Int): Int {
        require(pokeCount >= 1) { "A poke count starts at 1" }
        return minOf(MAX_TIER, (pokeCount - 1) / 2)
    }

    fun isRage(pokeCount: Int): Boolean = pokeCount >= RAGE_AT

    fun sparkCount(tier: Int): Int =
        if (tier >= MAX_TIER) MAX_SPARKS else minOf(MAX_SPARKS, 3 + tier * 3)

    fun isEasterEgg(totalPokes: Int): Boolean = totalPokes == EASTER_EGG_AT
}
