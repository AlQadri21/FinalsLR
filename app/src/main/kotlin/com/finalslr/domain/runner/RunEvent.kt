package com.finals.lr.domain.runner

import com.finals.lr.domain.model.AutomationState
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.domain.model.TaskType

sealed interface RunEvent {
    data class StateChanged(val state: AutomationState) : RunEvent
    data class TaskCompleted(val taskType: TaskType) : RunEvent
    data class TaskSkipped(val taskType: TaskType) : RunEvent
    data class Failed(
        val profileId: ProfileId,
        val state: AutomationState,
        val errorCode: String,
        val rollbackRequired: Boolean,
    ) : RunEvent
    data class Completed(val profileId: ProfileId) : RunEvent
    data class AlreadyComplete(val profileId: ProfileId) : RunEvent
}
