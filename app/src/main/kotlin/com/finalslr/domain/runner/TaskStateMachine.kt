package com.finals.lr.domain.runner

import com.finals.lr.domain.model.AutomationState

class TaskStateMachine(
    initial: AutomationState = AutomationState.CHECK_ROOT,
) {
    var currentState: AutomationState = initial
        private set

    var failureCode: String? = null
        private set

    init {
        require(initial == AutomationState.CHECK_ROOT) {
            "Automation must begin with the root safety check"
        }
    }

    fun transition(command: TaskCommand): TransitionResult {
        if (currentState.isTerminal()) {
            return TransitionResult.Rejected(RejectionReason.TERMINAL_STATE)
        }

        return when (command) {
            is TaskCommand.AdvanceTo -> advance(command.state)
            is TaskCommand.Fail -> fail(command.errorCode)
        }
    }

    private fun advance(target: AutomationState): TransitionResult {
        if (currentState.next() != target) {
            return TransitionResult.Rejected(RejectionReason.OUT_OF_ORDER_STATE)
        }
        currentState = target
        return TransitionResult.Accepted(currentState)
    }

    private fun fail(errorCode: String): TransitionResult {
        val sanitizedCode = errorCode.trim()
        if (!ERROR_CODE_PATTERN.matches(sanitizedCode)) {
            return TransitionResult.Rejected(RejectionReason.INVALID_ERROR_CODE)
        }
        failureCode = sanitizedCode
        currentState = AutomationState.FAILED
        return TransitionResult.Accepted(currentState)
    }

    private fun AutomationState.isTerminal(): Boolean =
        this == AutomationState.FINISHED || this == AutomationState.FAILED

    private fun AutomationState.next(): AutomationState? = when (this) {
        AutomationState.CHECK_ROOT -> AutomationState.CHECK_PERMISSIONS
        AutomationState.CHECK_PERMISSIONS -> AutomationState.SELECT_PROFILE
        AutomationState.SELECT_PROFILE -> AutomationState.STOP_GAME
        AutomationState.STOP_GAME -> AutomationState.BACKUP_ACTIVE_PROFILE
        AutomationState.BACKUP_ACTIVE_PROFILE -> AutomationState.SWAP_PROFILE
        AutomationState.SWAP_PROFILE -> AutomationState.VERIFY_PROFILE
        AutomationState.VERIFY_PROFILE -> AutomationState.LAUNCH_GAME
        AutomationState.LAUNCH_GAME -> AutomationState.WAIT_FOR_HOME
        AutomationState.WAIT_FOR_HOME -> AutomationState.LOGIN_DAILY
        AutomationState.LOGIN_DAILY -> AutomationState.OPEN_EVENT
        AutomationState.OPEN_EVENT -> AutomationState.CLAIM_TASKS
        AutomationState.CLAIM_TASKS -> AutomationState.VERIFY_RESULTS
        AutomationState.VERIFY_RESULTS -> AutomationState.SAVE_RUN
        AutomationState.SAVE_RUN -> AutomationState.MARK_PROFILE_COMPLETE
        AutomationState.MARK_PROFILE_COMPLETE -> AutomationState.NEXT_PROFILE
        AutomationState.NEXT_PROFILE -> AutomationState.FINISHED
        AutomationState.FINISHED,
        AutomationState.FAILED,
        -> null
    }

    private companion object {
        val ERROR_CODE_PATTERN = Regex("[A-Z0-9_]{1,64}")
    }
}
