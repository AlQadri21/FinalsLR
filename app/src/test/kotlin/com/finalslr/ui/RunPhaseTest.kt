package com.finals.lr.ui

import com.finals.lr.domain.model.AutomationState
import com.finals.lr.ui.overlay.RunPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunPhaseTest {

    @Test
    fun everyMachineStateHasAHumanPhase() {
        val mapped = AutomationState.entries.associateWith { RunPhase.of(it) }

        assertEquals(AutomationState.entries.size, mapped.size)
        assertEquals(18, mapped.size)
    }

    @Test
    fun theSwapSequenceCollapsesIntoOneSwitchingPhase() {
        val switching = listOf(
            AutomationState.SELECT_PROFILE,
            AutomationState.BACKUP_ACTIVE_PROFILE,
            AutomationState.STOP_GAME,
            AutomationState.SWAP_PROFILE,
            AutomationState.VERIFY_PROFILE,
        )

        switching.forEach { assertEquals(RunPhase.SWITCHING, RunPhase.of(it)) }
    }

    @Test
    fun progressNeverGoesBackwardsAcrossAHealthyRun() {
        val healthyRun = AutomationState.entries.filter { it != AutomationState.FAILED }

        val progress = healthyRun.map { RunPhase.of(it).progressPercent }

        progress.zipWithNext { previous, next ->
            assertTrue("progress fell from $previous to $next", next >= previous)
        }
        assertEquals(100, progress.last())
    }

    @Test
    fun terminalPhasesAreNotRunning() {
        assertFalse(RunPhase.IDLE.isRunning)
        assertFalse(RunPhase.FINISHING.isRunning)
        assertFalse(RunPhase.FAILED.isRunning)
        assertFalse(RunPhase.SKIPPED.isRunning)
        assertTrue(RunPhase.WORKING.isRunning)
        assertTrue(RunPhase.SAVING.isRunning)
    }

    @Test
    fun failureAndSkipReportNoProgress() {
        assertEquals(0, RunPhase.FAILED.progressPercent)
        assertEquals(0, RunPhase.SKIPPED.progressPercent)
    }

    @Test
    fun onlyTheSwapPhaseDefersCancellation() {
        RunPhase.entries.forEach { phase ->
            assertEquals(
                "deferral wrong for $phase",
                phase == RunPhase.SWITCHING,
                RunPhase.cancellationIsDeferred(phase),
            )
        }
    }
}
