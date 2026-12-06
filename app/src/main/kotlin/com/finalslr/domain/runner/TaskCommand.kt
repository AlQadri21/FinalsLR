package com.finals.lr.domain.runner

import com.finals.lr.domain.model.AutomationState

sealed interface TaskCommand {
    data class AdvanceTo(val state: AutomationState) : TaskCommand
    data class Fail(val errorCode: String) : TaskCommand
}

sealed interface TransitionResult {
    data class Accepted(val state: AutomationState) : TransitionResult

    data class Rejected(val reason: RejectionReason) : TransitionResult
}

enum class RejectionReason {
    OUT_OF_ORDER_STATE,
    TERMINAL_STATE,
    INVALID_ERROR_CODE,
}
