package com.finals.lr.data.db

import com.finals.lr.domain.model.AutomationState
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.domain.model.RunResult
import com.finals.lr.domain.model.TaskType
import java.time.LocalDate

interface RunLedger {
    suspend fun isComplete(profileId: ProfileId, localDate: LocalDate, taskType: TaskType): Boolean

    suspend fun markComplete(
        profileId: ProfileId,
        localDate: LocalDate,
        taskType: TaskType,
        result: RunResult,
    )

    suspend fun recordFailure(
        profileId: ProfileId,
        localDate: LocalDate,
        taskType: TaskType,
        state: AutomationState,
        errorCode: String,
    )
}

class DefaultRunLedger(
    private val repository: TaskRunRepository,
) : RunLedger {
    override suspend fun isComplete(
        profileId: ProfileId,
        localDate: LocalDate,
        taskType: TaskType,
    ): Boolean = repository.find(profileId.value, localDate.toString(), taskType.name)?.succeeded == true

    override suspend fun markComplete(
        profileId: ProfileId,
        localDate: LocalDate,
        taskType: TaskType,
        result: RunResult,
    ) {
        require(result.succeeded) { "Only a successful result can mark a task complete" }
        require(result.taskType == taskType) { "Run result task type does not match ledger task type" }
        repository.markComplete(
            TaskRunRecord(
                profileId = profileId.value,
                localDate = localDate.toString(),
                taskType = taskType.name,
                succeeded = true,
                completedAtEpochMillis = result.completedAtEpochMillis,
            ),
        )
    }

    override suspend fun recordFailure(
        profileId: ProfileId,
        localDate: LocalDate,
        taskType: TaskType,
        state: AutomationState,
        errorCode: String,
    ) {
        val safeErrorCode = errorCode.trim()
        require(ERROR_CODE_PATTERN.matches(safeErrorCode)) { "Error code must be a sanitized identifier" }
        repository.recordFailureIfIncomplete(
            TaskRunRecord(
                profileId = profileId.value,
                localDate = localDate.toString(),
                taskType = taskType.name,
                succeeded = false,
                completedAtEpochMillis = System.currentTimeMillis(),
                failureState = state.name,
                errorCode = safeErrorCode,
            ),
        )
    }

    private companion object {
        val ERROR_CODE_PATTERN = Regex("[A-Z0-9_]{1,64}")
    }
}
