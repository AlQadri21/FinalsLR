package com.finals.lr.domain.runner

import android.graphics.Bitmap
import com.finals.lr.automation.ocr.OcrStatus
import com.finals.lr.automation.template.TemplateAction
import com.finals.lr.domain.model.AutomationState
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.domain.model.RunResult
import com.finals.lr.domain.model.TaskType
import com.finals.lr.platform.game.ProfileSwapException
import com.finals.lr.platform.game.GameProcessException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

class DailyTaskRunner(
    private val dependencies: DailyTaskDependencies,
) {
    fun run(profileId: ProfileId, definitions: List<TaskDefinition>): Flow<RunEvent> = flow {
        require(definitions.isNotEmpty()) { "At least one task definition is required" }
        require(definitions.map { it.taskType }.distinct().size == definitions.size) {
            "Task types must not be repeated"
        }
        require(dependencies.stateMachine.currentState == AutomationState.CHECK_ROOT) {
            "DailyTaskRunner requires a fresh task state machine for each run"
        }

        var activeTaskType = definitions.first().taskType
        var swapResult: com.finals.lr.platform.game.SwapResult? = null
        try {
            if (!dependencies.preflight.checkRoot()) fail("ROOT_DENIED")
            advance(AutomationState.CHECK_PERMISSIONS)
            if (!dependencies.preflight.checkPermissions()) fail("PERMISSION_DENIED")
            advance(AutomationState.SELECT_PROFILE)

            val today = dependencies.localDate()
            val incomplete = definitions.filterNot { definition ->
                dependencies.ledger.isComplete(profileId, today, definition.taskType)
            }
            if (incomplete.isEmpty()) {
                emit(RunEvent.AlreadyComplete(profileId))
                return@flow
            }

            advance(AutomationState.STOP_GAME)
            dependencies.gameController.stop()
            advance(AutomationState.BACKUP_ACTIVE_PROFILE)
            advance(AutomationState.SWAP_PROFILE)
            swapResult = dependencies.profileSwitcher.switchTo(profileId)
            if (swapResult?.profileId != profileId ||
                swapResult?.activeHash?.matches(SHA256_PATTERN) != true
            ) {
                fail("PROFILE_VERIFY_FAILED")
            }
            advance(AutomationState.VERIFY_PROFILE)
            advance(AutomationState.LAUNCH_GAME)
            dependencies.gameController.launch()

            advance(AutomationState.WAIT_FOR_HOME)
            verifyText(dependencies.homeConfirmationText)

            val definitionsByType = definitions.associateBy { it.taskType }
            listOf(
                TaskType.DAILY_LOGIN to AutomationState.LOGIN_DAILY,
                TaskType.EVENTS to AutomationState.OPEN_EVENT,
                TaskType.MISSIONS to AutomationState.CLAIM_TASKS,
            ).forEach { (taskType, state) ->
                activeTaskType = taskType
                advance(state)
                val definition = definitionsByType[taskType]
                if (definition == null) {
                    emit(RunEvent.TaskSkipped(taskType))
                } else if (dependencies.ledger.isComplete(profileId, today, taskType)) {
                    emit(RunEvent.TaskSkipped(taskType))
                } else {
                    definition.actions.forEach { action -> executeAction(action) }
                    verifyText(
                        definition.expectedConfirmationText,
                        definition.actions.last().timeoutMs,
                    )
                    dependencies.ledger.markComplete(
                        profileId = profileId,
                        localDate = today,
                        taskType = taskType,
                        result = RunResult(
                            taskType = taskType,
                            succeeded = true,
                            completedAtEpochMillis = dependencies.clockMillis(),
                        ),
                    )
                    emit(RunEvent.TaskCompleted(taskType))
                }
            }
            advance(AutomationState.VERIFY_RESULTS)
            advance(AutomationState.SAVE_RUN)
            advance(AutomationState.MARK_PROFILE_COMPLETE)
            advance(AutomationState.NEXT_PROFILE)
            advance(AutomationState.FINISHED)
            emit(RunEvent.Completed(profileId))
        } catch (timeout: TimeoutCancellationException) {
            reportFailure(
                profileId,
                activeTaskType,
                dependencies.stateMachine.currentState,
                "TASK_TIMEOUT",
                swapResult,
            )
        } catch (cancelled: CancellationException) {
            val state = dependencies.stateMachine.currentState
            dependencies.stateMachine.transition(TaskCommand.Fail("RUN_CANCELLED"))
            withContext(NonCancellable) {
                runCatching {
                    dependencies.ledger.recordFailure(
                        profileId,
                        dependencies.localDate(),
                        activeTaskType,
                        state,
                        "RUN_CANCELLED",
                    )
                }
                runCatching {
                    dependencies.recovery.recover(
                        RunnerRecoveryContext(
                            profileId = profileId,
                            state = state,
                            errorCode = "RUN_CANCELLED",
                            swapResult = swapResult,
                        ),
                    )
                }
            }
            throw cancelled
        } catch (failure: Throwable) {
            val errorCode = failure.toErrorCode()
            reportFailure(
                profileId,
                activeTaskType,
                dependencies.stateMachine.currentState,
                errorCode,
                swapResult,
            )
        }
    }

    private suspend fun FlowCollector<RunEvent>.advance(target: AutomationState) {
        val result = dependencies.stateMachine.transition(TaskCommand.AdvanceTo(target))
        check(result == TransitionResult.Accepted(target)) { "STATE_TRANSITION_REJECTED" }
        emit(RunEvent.StateChanged(target))
    }

    private suspend fun FlowCollector<RunEvent>.executeAction(action: TemplateAction) {
        val deadlineNanos = System.nanoTime() + action.timeoutMs * NANOS_PER_MILLI
        withTimeout(action.timeoutMs) {
            repeat(action.retryLimit + 1) {
                enforceDeadline(deadlineNanos)
                val frame = dependencies.frameSource.capture()
                try {
                    enforceDeadline(deadlineNanos)
                    val template = dependencies.templateResolver.resolve(action.templateId)
                        ?: fail("TEMPLATE_MISSING")
                    val match = dependencies.matcher.find(frame, template, action.minConfidence)
                    enforceDeadline(deadlineNanos)
                    val point = action.tapPoint(match)
                    if (point != null) {
                        dependencies.inputController.tap(point)
                        return@withTimeout
                    }
                } finally {
                    recycle(frame)
                }
            }
            fail("TEMPLATE_NOT_FOUND")
        }
    }

    private fun enforceDeadline(deadlineNanos: Long) {
        if (System.nanoTime() >= deadlineNanos) fail("TASK_TIMEOUT")
    }

    private suspend fun FlowCollector<RunEvent>.verifyText(
        expectedText: String,
        timeoutMs: Long = DEFAULT_VERIFY_TIMEOUT_MS,
    ) {
        withTimeout(timeoutMs) {
            val frame = dependencies.frameSource.capture()
            val result = try {
                dependencies.ocr.read(frame)
            } finally {
                recycle(frame)
            }
            when (result.status) {
                OcrStatus.AMBIGUOUS -> fail("OCR_AMBIGUOUS")
                OcrStatus.EMPTY -> fail("OCR_EMPTY")
                OcrStatus.FAILED -> fail("OCR_FAILED")
                OcrStatus.SUCCESS -> {
                    if (!result.text.orEmpty().contains(expectedText, ignoreCase = true)) {
                        fail("VERIFICATION_FAILED")
                    }
                }
            }
        }
    }

    private suspend fun FlowCollector<RunEvent>.reportFailure(
        profileId: ProfileId,
        taskType: TaskType,
        state: AutomationState,
        errorCode: String,
        swapResult: com.finals.lr.platform.game.SwapResult?,
    ) {
        val sanitized = errorCode.takeIf { ERROR_CODE_PATTERN.matches(it) } ?: "AUTOMATION_FAILED"
        val current = dependencies.stateMachine.currentState
        if (current != AutomationState.FAILED && current != AutomationState.FINISHED) {
            dependencies.stateMachine.transition(TaskCommand.Fail(sanitized))
            emit(RunEvent.StateChanged(AutomationState.FAILED))
        }
        runCatching {
            dependencies.ledger.recordFailure(profileId, dependencies.localDate(), taskType, state, sanitized)
        }
        val recovery = runCatching {
            dependencies.recovery.recover(
                RunnerRecoveryContext(profileId, state, sanitized, swapResult),
            )
        }.getOrDefault(com.finals.lr.automation.recovery.RecoveryResult(false, false))
        emit(
            RunEvent.Failed(
                profileId = profileId,
                state = state,
                errorCode = sanitized,
                rollbackRequired = sanitized == "PROFILE_ROLLBACK_REQUIRED" ||
                    (recovery.rollbackAttempted && !recovery.rollbackSucceeded),
            ),
        )
    }

    private fun Throwable.toErrorCode(): String = when (this) {
        is RunnerFailure -> errorCode
        is ProfileSwapException -> if (rollbackRequired) "PROFILE_ROLLBACK_REQUIRED" else "PROFILE_SWAP_FAILED"
        is GameProcessException -> errorCode
        else -> "AUTOMATION_FAILED"
    }

    private fun recycle(frame: Bitmap) {
        if (!frame.isRecycled) frame.recycle()
    }

    private fun fail(errorCode: String): Nothing = throw RunnerFailure(errorCode)

    private class RunnerFailure(val errorCode: String) : IllegalStateException(errorCode)

    private companion object {
        const val DEFAULT_VERIFY_TIMEOUT_MS = 5_000L
        const val NANOS_PER_MILLI = 1_000_000L
        val SHA256_PATTERN = Regex("[a-fA-F0-9]{64}")
        val ERROR_CODE_PATTERN = Regex("[A-Z0-9_]{1,64}")
    }
}
