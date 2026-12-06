package com.finals.lr.domain

import com.finals.lr.domain.model.AutomationState
import com.finals.lr.domain.runner.TaskCommand
import com.finals.lr.domain.runner.TaskStateMachine
import com.finals.lr.domain.runner.TransitionResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskStateMachineTest {
    @Test
    fun advancesOnlyToTheNextSafetyState() {
        val machine = TaskStateMachine()

        val accepted = machine.transition(TaskCommand.AdvanceTo(AutomationState.CHECK_PERMISSIONS))
        val skipped = machine.transition(TaskCommand.AdvanceTo(AutomationState.SWAP_PROFILE))

        assertEquals(TransitionResult.Accepted(AutomationState.CHECK_PERMISSIONS), accepted)
        assertTrue(skipped is TransitionResult.Rejected)
        assertEquals(AutomationState.CHECK_PERMISSIONS, machine.currentState)
    }

    @Test
    fun failureIsRecordedAndCannotBeAdvancedPast() {
        val machine = TaskStateMachine()

        val failed = machine.transition(TaskCommand.Fail("ROOT_DENIED"))
        val advance = machine.transition(TaskCommand.AdvanceTo(AutomationState.CHECK_PERMISSIONS))

        assertEquals(TransitionResult.Accepted(AutomationState.FAILED), failed)
        assertTrue(advance is TransitionResult.Rejected)
        assertEquals("ROOT_DENIED", machine.failureCode)
    }

    @Test(expected = IllegalArgumentException::class)
    fun cannotInitializePastRootCheck() {
        TaskStateMachine(AutomationState.SWAP_PROFILE)
    }

    @Test
    fun fullSafetySequenceCanReachFinished() {
        val machine = TaskStateMachine()
        val sequence = listOf(
            AutomationState.CHECK_PERMISSIONS,
            AutomationState.SELECT_PROFILE,
            AutomationState.STOP_GAME,
            AutomationState.BACKUP_ACTIVE_PROFILE,
            AutomationState.SWAP_PROFILE,
            AutomationState.VERIFY_PROFILE,
            AutomationState.LAUNCH_GAME,
            AutomationState.WAIT_FOR_HOME,
            AutomationState.LOGIN_DAILY,
            AutomationState.OPEN_EVENT,
            AutomationState.CLAIM_TASKS,
            AutomationState.VERIFY_RESULTS,
            AutomationState.SAVE_RUN,
            AutomationState.MARK_PROFILE_COMPLETE,
            AutomationState.NEXT_PROFILE,
            AutomationState.FINISHED,
        )

        sequence.forEach { target ->
            assertEquals(
                TransitionResult.Accepted(target),
                machine.transition(TaskCommand.AdvanceTo(target)),
            )
        }
    }
}
