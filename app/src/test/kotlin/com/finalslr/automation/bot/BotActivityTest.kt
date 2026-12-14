package com.finals.lr.automation.bot

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BotActivityTest {
    @Before fun setUp() = BotActivity.clearForTest()
    @After fun tearDown() = BotActivity.clearForTest()

    @Test
    fun runningStateAggregatesAllSources() {
        assertFalse(BotActivity.isRunning.value)
        BotActivity.setRunning("overlay", true)
        BotActivity.setRunning("jadwal", true)
        assertTrue(BotActivity.isRunning.value)
        BotActivity.setRunning("overlay", false)
        assertTrue(BotActivity.isRunning.value)
        BotActivity.setRunning("jadwal", false)
        assertFalse(BotActivity.isRunning.value)
    }

    @Test
    fun requestStopInvokesEveryRegisteredHandler() {
        val stopped = mutableListOf<String>()
        BotActivity.registerStopHandler("overlay") { stopped += "overlay" }
        BotActivity.registerStopHandler("jadwal") { stopped += "jadwal" }
        BotActivity.setRunning("overlay", true)

        BotActivity.requestStop("test")

        assertEquals(setOf("overlay", "jadwal"), stopped.toSet())
    }

    @Test
    fun tryAcquireIsExclusiveAcrossSourcesAndSameSource() {
        assertTrue(BotActivity.tryAcquire("overlay"))
        assertFalse(BotActivity.tryAcquire("jadwal"))
        assertFalse(BotActivity.tryAcquire("overlay"))
        assertTrue(BotActivity.isRunningBy("overlay"))
        assertTrue(BotActivity.isRunningByOther("jadwal"))
        BotActivity.release("jadwal") // bukan pemilik: tidak melepas overlay
        assertTrue(BotActivity.isRunning.value)
        BotActivity.release("overlay")
        assertFalse(BotActivity.isRunning.value)
        assertTrue(BotActivity.tryAcquire("jadwal"))
        BotActivity.release("jadwal")
    }

    @Test
    fun unregisterClearsRunningSource() {
        BotActivity.registerStopHandler("overlay") {}
        BotActivity.setRunning("overlay", true)
        BotActivity.unregisterStopHandler("overlay")
        assertFalse(BotActivity.isRunning.value)
    }
}
