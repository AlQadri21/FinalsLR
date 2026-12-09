package com.finals.lr.ui

import com.finals.lr.domain.model.AutomationState
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.ui.overlay.OverlayState
import com.finals.lr.ui.overlay.OverlayTaskProgress
import com.finals.lr.ui.overlay.TaskRowStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class OverlayTaskProgressTest {
    @Test
    fun mapsAutomationStatesToThreeChecklistRows() {
        val idle = state(AutomationState.CHECK_ROOT, isRunning = false)
        assertEquals(
            listOf(TaskRowStatus.PENDING, TaskRowStatus.PENDING, TaskRowStatus.PENDING),
            OverlayTaskProgress.rowsFor(idle).map { it.status },
        )

        val login = state(AutomationState.LOGIN_DAILY, isRunning = true)
        assertEquals(
            listOf(TaskRowStatus.ACTIVE, TaskRowStatus.PENDING, TaskRowStatus.PENDING),
            OverlayTaskProgress.rowsFor(login).map { it.status },
        )

        val events = state(AutomationState.OPEN_EVENT, isRunning = true)
        assertEquals(
            listOf(TaskRowStatus.DONE, TaskRowStatus.ACTIVE, TaskRowStatus.PENDING),
            OverlayTaskProgress.rowsFor(events).map { it.status },
        )

        val missions = state(AutomationState.CLAIM_TASKS, isRunning = true)
        assertEquals(
            listOf(TaskRowStatus.DONE, TaskRowStatus.DONE, TaskRowStatus.ACTIVE),
            OverlayTaskProgress.rowsFor(missions).map { it.status },
        )

        val finished = state(AutomationState.FINISHED, isRunning = false)
        assertEquals(
            listOf(TaskRowStatus.DONE, TaskRowStatus.DONE, TaskRowStatus.DONE),
            OverlayTaskProgress.rowsFor(finished).map { it.status },
        )

        val failed = state(AutomationState.FAILED, isRunning = false, lastError = "NETWORK_ERROR")
        assertEquals(
            listOf(TaskRowStatus.FAILED, TaskRowStatus.PENDING, TaskRowStatus.PENDING),
            OverlayTaskProgress.rowsFor(failed).map { it.status },
        )
    }

    @Test
    fun formatsElapsedSecondsAsMinutesAndSeconds() {
        assertEquals("00:00", OverlayTaskProgress.formatElapsed(0))
        assertEquals("00:00", OverlayTaskProgress.formatElapsed(-5))
        assertEquals("01:05", OverlayTaskProgress.formatElapsed(65))
        assertEquals("61:01", OverlayTaskProgress.formatElapsed(3661))
    }

    private fun state(
        automationState: AutomationState,
        isRunning: Boolean,
        lastError: String? = null,
    ) = OverlayState(
        profileId = ProfileId("acc-01"),
        state = automationState,
        queuePosition = 1,
        lastError = lastError,
        isRunning = isRunning,
        isBotActive = false,
    )
}
