package com.finals.lr.automation.bot

import com.finals.lr.domain.model.BotMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Test-first v0.7.18: gerbang satu bot dibedakan per fitur.
 * Sumber: overlay-new / overlay-reroll / jadwal-new (bukan satu "overlay").
 */
class FeatureRunGateTest {
    @Before fun setUp() = BotActivity.clearForTest()
    @After fun tearDown() = BotActivity.clearForTest()

    @Test
    fun featureSourcesAreDistinctPerFeature() {
        assertEquals(BotMode.NEW, FeatureRunGate.featureOf(FeatureRunGate.SOURCE_OVERLAY_NEW))
        assertEquals(BotMode.REROLL, FeatureRunGate.featureOf(FeatureRunGate.SOURCE_OVERLAY_REROLL))
        assertEquals(BotMode.NEW, FeatureRunGate.featureOf(FeatureRunGate.SOURCE_SCHEDULE_NEW))
        assertNull(FeatureRunGate.featureOf("overlay"))
        assertNull(FeatureRunGate.featureOf("jadwal"))
    }

    @Test
    fun lockedMessageNamesBothFeatures() {
        val msg = FeatureRunGate.lockedMessage(running = BotMode.NEW, requested = BotMode.REROLL)
        assertTrue(msg.contains("REROLL"))
        assertTrue(msg.contains("NEW"))
        assertTrue(msg.contains("Terkunci"))
    }

    @Test
    fun runningFeatureReflectsTheHoldingSource() {
        assertNull(BotActivity.runningFeature())
        assertTrue(BotActivity.tryAcquire(FeatureRunGate.SOURCE_OVERLAY_REROLL))
        assertEquals(BotMode.REROLL, BotActivity.runningFeature())
        assertEquals(
            "Terkunci — NEW tidak bisa jalan karena REROLL sedang berjalan",
            BotActivity.lockedReasonFor(BotMode.NEW),
        )
        assertNull(BotActivity.lockedReasonFor(BotMode.REROLL))
        BotActivity.release(FeatureRunGate.SOURCE_OVERLAY_REROLL)
        assertNull(BotActivity.runningFeature())
        assertNull(BotActivity.lockedReasonFor(BotMode.NEW))
    }

    @Test
    fun scheduleSourceIsNewOnly() {
        assertTrue(BotActivity.tryAcquire(FeatureRunGate.SOURCE_SCHEDULE_NEW))
        assertEquals(BotMode.NEW, BotActivity.runningFeature())
        assertFalse(BotActivity.tryAcquire(FeatureRunGate.SOURCE_OVERLAY_REROLL))
        assertTrue(BotActivity.lockedReasonFor(BotMode.REROLL)?.contains("NEW") == true)
        BotActivity.release(FeatureRunGate.SOURCE_SCHEDULE_NEW)
    }

    @Test
    fun secondFeatureStartIsDeniedWhileFirstRuns() {
        assertTrue(BotActivity.tryAcquire(FeatureRunGate.SOURCE_OVERLAY_NEW))
        assertFalse(BotActivity.tryAcquire(FeatureRunGate.SOURCE_OVERLAY_REROLL))
        assertFalse(BotActivity.tryAcquire(FeatureRunGate.SOURCE_SCHEDULE_NEW))
        BotActivity.release(FeatureRunGate.SOURCE_OVERLAY_NEW)
        assertTrue(BotActivity.tryAcquire(FeatureRunGate.SOURCE_OVERLAY_REROLL))
        BotActivity.release(FeatureRunGate.SOURCE_OVERLAY_REROLL)
    }

    @Test
    fun stopOfOneFeatureReleasesOnlyItsOwnSource() {
        BotActivity.tryAcquire(FeatureRunGate.SOURCE_OVERLAY_NEW)
        BotActivity.release(FeatureRunGate.SOURCE_OVERLAY_REROLL)
        assertTrue(BotActivity.isRunning.value)
        BotActivity.release(FeatureRunGate.SOURCE_OVERLAY_NEW)
        assertFalse(BotActivity.isRunning.value)
    }
}
