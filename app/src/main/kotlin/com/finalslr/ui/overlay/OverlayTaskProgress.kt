package com.finals.lr.ui.overlay

import com.finals.lr.domain.model.AutomationState

enum class TaskRowStatus {
    PENDING,
    ACTIVE,
    DONE,
    FAILED,
}

data class OverlayTaskRowState(
    val key: String,
    val status: TaskRowStatus,
)

/** Maps [OverlayState] to the three human-facing task checklist rows and timer string. */
object OverlayTaskProgress {
    const val KEY_DAILY_LOGIN = "daily_login"
    const val KEY_EVENTS = "events"
    const val KEY_MISSIONS = "missions"

    fun rowsFor(state: OverlayState): List<OverlayTaskRowState> {
        val isFailed = state.lastError != null || state.state == AutomationState.FAILED
        if (isFailed) {
            return when (state.state) {
                AutomationState.OPEN_EVENT -> listOf(
                    OverlayTaskRowState(KEY_DAILY_LOGIN, TaskRowStatus.DONE),
                    OverlayTaskRowState(KEY_EVENTS, TaskRowStatus.FAILED),
                    OverlayTaskRowState(KEY_MISSIONS, TaskRowStatus.PENDING),
                )
                AutomationState.CLAIM_TASKS,
                AutomationState.VERIFY_RESULTS,
                -> listOf(
                    OverlayTaskRowState(KEY_DAILY_LOGIN, TaskRowStatus.DONE),
                    OverlayTaskRowState(KEY_EVENTS, TaskRowStatus.DONE),
                    OverlayTaskRowState(KEY_MISSIONS, TaskRowStatus.FAILED),
                )
                else -> listOf(
                    OverlayTaskRowState(KEY_DAILY_LOGIN, TaskRowStatus.FAILED),
                    OverlayTaskRowState(KEY_EVENTS, TaskRowStatus.PENDING),
                    OverlayTaskRowState(KEY_MISSIONS, TaskRowStatus.PENDING),
                )
            }
        }

        if (!state.isRunning && !state.isBotActive && state.state != AutomationState.FINISHED) {
            return all(TaskRowStatus.PENDING)
        }

        return when (state.state) {
            AutomationState.LOGIN_DAILY -> listOf(
                OverlayTaskRowState(KEY_DAILY_LOGIN, TaskRowStatus.ACTIVE),
                OverlayTaskRowState(KEY_EVENTS, TaskRowStatus.PENDING),
                OverlayTaskRowState(KEY_MISSIONS, TaskRowStatus.PENDING),
            )
            AutomationState.OPEN_EVENT -> listOf(
                OverlayTaskRowState(KEY_DAILY_LOGIN, TaskRowStatus.DONE),
                OverlayTaskRowState(KEY_EVENTS, TaskRowStatus.ACTIVE),
                OverlayTaskRowState(KEY_MISSIONS, TaskRowStatus.PENDING),
            )
            AutomationState.CLAIM_TASKS,
            AutomationState.VERIFY_RESULTS,
            -> listOf(
                OverlayTaskRowState(KEY_DAILY_LOGIN, TaskRowStatus.DONE),
                OverlayTaskRowState(KEY_EVENTS, TaskRowStatus.DONE),
                OverlayTaskRowState(KEY_MISSIONS, TaskRowStatus.ACTIVE),
            )
            AutomationState.SAVE_RUN,
            AutomationState.MARK_PROFILE_COMPLETE,
            AutomationState.NEXT_PROFILE,
            AutomationState.FINISHED,
            -> all(TaskRowStatus.DONE)
            else -> all(TaskRowStatus.PENDING)
        }
    }

    fun formatElapsed(elapsedSeconds: Long): String {
        val safe = elapsedSeconds.coerceAtLeast(0L)
        val minutes = safe / 60L
        val seconds = safe % 60L
        return "%02d:%02d".format(minutes, seconds)
    }

    private fun all(status: TaskRowStatus): List<OverlayTaskRowState> = listOf(
        OverlayTaskRowState(KEY_DAILY_LOGIN, status),
        OverlayTaskRowState(KEY_EVENTS, status),
        OverlayTaskRowState(KEY_MISSIONS, status),
    )
}
