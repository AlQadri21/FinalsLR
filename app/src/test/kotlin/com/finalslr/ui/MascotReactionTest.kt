package com.finals.lr.ui

import com.finals.lr.ui.mascot.BrownRig
import com.finals.lr.ui.mascot.MascotReaction
import com.finals.lr.ui.mascot.RigPart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MascotReactionTest {

    @Test
    fun pokesEscalateInPairs() {
        assertEquals(0, MascotReaction.tierFor(1))
        assertEquals(0, MascotReaction.tierFor(2))
        assertEquals(1, MascotReaction.tierFor(3))
        assertEquals(1, MascotReaction.tierFor(4))
        assertEquals(2, MascotReaction.tierFor(5))
        assertEquals(2, MascotReaction.tierFor(6))
        assertEquals(3, MascotReaction.tierFor(7))
    }

    @Test
    fun theTierIsCappedSoHeCannotEscalateForever() {
        assertEquals(MascotReaction.MAX_TIER, MascotReaction.tierFor(99))
    }

    @Test
    fun rageBeginsExactlyWhereTheTopTierDoes() {
        assertFalse(MascotReaction.isRage(6))
        assertTrue(MascotReaction.isRage(MascotReaction.RAGE_AT))
        assertEquals(MascotReaction.MAX_TIER, MascotReaction.tierFor(MascotReaction.RAGE_AT))
    }

    @Test
    fun pokesInsideTheWindowAccumulate() {
        val count = MascotReaction.nextPokeCount(previousCount = 3, lastPokeAtMs = 1_000L, nowMs = 2_000L)

        assertEquals(4, count)
    }

    @Test
    fun heForgetsOnceLeftAlone() {
        val count = MascotReaction.nextPokeCount(
            previousCount = 6,
            lastPokeAtMs = 1_000L,
            nowMs = 1_000L + MascotReaction.RESET_WINDOW_MS + 1L,
        )

        assertEquals(1, count)
    }

    @Test
    fun theFirstPokeStartsAtOne() {
        assertEquals(1, MascotReaction.nextPokeCount(previousCount = 0, lastPokeAtMs = 0L, nowMs = 0L))
    }

    @Test
    fun sparksStayInsideThePerformanceBudget() {
        (1..40).forEach { pokes ->
            val sparks = MascotReaction.sparkCount(MascotReaction.tierFor(pokes))
            assertTrue("$sparks sparks exceeds the budget", sparks <= MascotReaction.MAX_SPARKS)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun aTierCannotBeAskedForZeroPokes() {
        MascotReaction.tierFor(0)
    }

    @Test
    fun theRigDrawsEveryPartExactlyOnce() {
        assertEquals(RigPart.entries.size, RigPart.DRAW_ORDER.size)
        assertEquals(RigPart.entries.toSet(), RigPart.DRAW_ORDER.toSet())
    }

    @Test
    fun partsThatCanStealTapsNearACardEdgeAreNotTouchable() {
        listOf(RigPart.SHADOW, RigPart.CAPE, RigPart.LEG_LEFT, RigPart.LEG_RIGHT)
            .forEach { assertFalse("$it must not take taps", it.touchable) }
        assertTrue(RigPart.HEAD.touchable)
        assertTrue(RigPart.TORSO.touchable)
    }

    @Test
    fun everyPartFitsInsideTheRigCanvas() {
        RigPart.entries.forEach { part ->
            assertTrue("$part overflows horizontally", part.x + part.width <= BrownRig.CANVAS_WIDTH)
            assertTrue("$part overflows vertically", part.y + part.height <= BrownRig.CANVAS_HEIGHT)
            assertTrue("$part starts off-canvas", part.x >= 0 && part.y >= 0)
        }
    }
}
