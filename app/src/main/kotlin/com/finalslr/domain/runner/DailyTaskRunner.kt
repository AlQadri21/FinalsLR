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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

class DailyTaskRunner(
    private val dependencies: DailyTaskDependencies,
) : TaskRunner {
    override fun run(profileId: ProfileId, definitions: List<TaskDefinition>): Flow<RunEvent> = flow {
        require(definitions.isNotEmpty()) { "At least one task definition is required" }
        require(definitions.map { it.taskType }.distinct().size == definitions.size) {
            "Task types must not be repeated"
        }
        val machine = dependencies.stateMachineFactory?.invoke() ?: dependencies.stateMachine
        require(machine.currentState == AutomationState.CHECK_ROOT) {
            "DailyTaskRunner requires a fresh task state machine for each run"
        }

        var activeTaskType = definitions.first().taskType
        var swapResult: com.finals.lr.platform.game.SwapResult? = null
        try {
            if (!dependencies.preflight.checkRoot()) fail("ROOT_DENIED")
            advance(machine, AutomationState.CHECK_PERMISSIONS)
            if (!dependencies.preflight.checkPermissions()) fail("PERMISSION_DENIED")
            advance(machine, AutomationState.SELECT_PROFILE)

            val today = dependencies.localDate()
            val incomplete = definitions.filterNot { definition ->
                dependencies.ledger.isComplete(profileId, today, definition.taskType)
            }
            if (incomplete.isEmpty()) {
                emit(RunEvent.AlreadyComplete(profileId))
                return@flow
            }

            advance(machine, AutomationState.STOP_GAME)
            dependencies.gameController.stop()
            advance(machine, AutomationState.BACKUP_ACTIVE_PROFILE)
            advance(machine, AutomationState.SWAP_PROFILE)
            swapResult = dependencies.profileSwitcher.switchTo(profileId)
            if (swapResult?.profileId != profileId ||
                swapResult?.activeHash?.matches(SHA256_PATTERN) != true
            ) {
                fail("PROFILE_VERIFY_FAILED")
            }
            advance(machine, AutomationState.VERIFY_PROFILE)
            advance(machine, AutomationState.LAUNCH_GAME)
            dependencies.gameController.launch()

            advance(machine, AutomationState.WAIT_FOR_HOME)
            verifyText(dependencies.homeConfirmationText, dependencies.homeWaitTimeoutMs)

            val definitionsByType = definitions.associateBy { it.taskType }
            listOf(
                TaskType.DAILY_LOGIN to AutomationState.LOGIN_DAILY,
                TaskType.EVENTS to AutomationState.OPEN_EVENT,
                TaskType.MISSIONS to AutomationState.CLAIM_TASKS,
            ).forEach { (taskType, state) ->
                activeTaskType = taskType
                advance(machine, state)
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
            advance(machine, AutomationState.VERIFY_RESULTS)
            advance(machine, AutomationState.SAVE_RUN)
            advance(machine, AutomationState.MARK_PROFILE_COMPLETE)
            advance(machine, AutomationState.NEXT_PROFILE)
            advance(machine, AutomationState.FINISHED)
            emit(RunEvent.Completed(profileId))
        } catch (timeout: TimeoutCancellationException) {
            reportFailure(
                machine,
                profileId,
                activeTaskType,
                machine.currentState,
                "TASK_TIMEOUT",
                swapResult,
            )
        } catch (cancelled: CancellationException) {
            val state = machine.currentState
            machine.transition(TaskCommand.Fail("RUN_CANCELLED"))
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
                machine,
                profileId,
                activeTaskType,
                machine.currentState,
                errorCode,
                swapResult,
            )
        }
    }

    private suspend fun FlowCollector<RunEvent>.advance(
        machine: TaskStateMachine,
        target: AutomationState,
    ) {
        val result = machine.transition(TaskCommand.AdvanceTo(target))
        check(result == TransitionResult.Accepted(target)) { "STATE_TRANSITION_REJECTED" }
        emit(RunEvent.StateChanged(target))
    }

    private suspend fun FlowCollector<RunEvent>.executeAction(action: TemplateAction) {
        val deadlineNanos = System.nanoTime() + action.timeoutMs * NANOS_PER_MILLI
        withTimeout(action.timeoutMs) {
            for (attempt in 0..action.retryLimit) {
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
                if (attempt < action.retryLimit && dependencies.pollIntervalMs > 0L) {
                    val remainingMs = (deadlineNanos - System.nanoTime()) / NANOS_PER_MILLI
                    if (remainingMs <= 0L) fail("TASK_TIMEOUT")
                    delay(minOf(dependencies.pollIntervalMs, remainingMs))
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
        val deadlineNanos = System.nanoTime() + timeoutMs * NANOS_PER_MILLI
        withTimeout(timeoutMs) {
            while (true) {
                enforceDeadline(deadlineNanos)
                val frame = dependencies.frameSource.capture()
                val result = try {
                    dependencies.ocr.read(frame)
                } finally {
                    recycle(frame)
                }
                val failureCode = when (result.status) {
                    OcrStatus.AMBIGUOUS -> fail("OCR_AMBIGUOUS")
                    OcrStatus.FAILED -> fail("OCR_FAILED")
                    OcrStatus.EMPTY -> "OCR_EMPTY"
                    OcrStatus.SUCCESS -> {
                        if (result.text.orEmpty().contains(expectedText, ignoreCase = true)) {
                            return@withTimeout
                        }
                        "VERIFICATION_FAILED"
                    }
                }
                val remainingMs = (deadlineNanos - System.nanoTime()) / NANOS_PER_MILLI
                if (remainingMs <= 0L) fail(failureCode)
                if (dependencies.pollIntervalMs > 0L) {
                    delay(minOf(dependencies.pollIntervalMs, remainingMs))
                } else {
                    // Single-shot mode when pollIntervalMs == 0: retry if remaining attempts exist or fail?
                    // Only wait if pollIntervalMs > 0; avoid busy-spinning indefinitely on mock frames.
                    delay(1L)
                }
            }
        }
    }

    private suspend fun FlowCollector<RunEvent>.reportFailure(
        machine: TaskStateMachine,
        profileId: ProfileId,
        taskType: TaskType,
        state: AutomationState,
        errorCode: String,
        swapResult: com.finals.lr.platform.game.SwapResult?,
    ) {
        val sanitized = errorCode.takeIf { ERROR_CODE_PATTERN.matches(it) } ?: "AUTOMATION_FAILED"
        val current = machine.currentState
        if (current != AutomationState.FAILED && current != AutomationState.FINISHED) {
            machine.transition(TaskCommand.Fail(sanitized))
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
