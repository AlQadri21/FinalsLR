package com.finals.lr.ui.overlay

import com.finals.lr.domain.model.AutomationState

/**
 * The seven phases a person reads, mapped from the eighteen [AutomationState]
 * values the machine runs on.
 *
 * Progress is derived from [step], not from the state ordinal: a bar driven by
 * eighteen uneven states jumps around, and a jumping bar reads as a fault.
 *
 * See docs/design/04-overlay-ux.md section 3.
 */
enum class RunPhase(val step: Int) {
    IDLE(0),
    PREFLIGHT(1),
    SWITCHING(2),
    LAUNCHING(3),
    WORKING(4),
    SAVING(5),
    FINISHING(6),

    /** Terminal, and not a progress step. */
    FAILED(-1),

    /** The profile was already complete for this window. Not a failure. */
    SKIPPED(-2),
    ;

    val isTerminal: Boolean
        get() = this == FINISHING || this == FAILED || this == SKIPPED

    val isRunning: Boolean
        get() = step >= 1 && this != FINISHING

    /** 0..100, monotonic across a healthy run. */
    val progressPercent: Int
        get() = when {
            this == FINISHING -> 100
            this == FAILED || this == SKIPPED -> 0
            else -> (step * 100) / PROGRESS_STEPS
        }

    companion object {
        const val PROGRESS_STEPS: Int = 6

        fun of(state: AutomationState): RunPhase = when (state) {
            AutomationState.CHECK_ROOT,
            AutomationState.CHECK_PERMISSIONS,
            -> PREFLIGHT

            AutomationState.SELECT_PROFILE,
            AutomationState.BACKUP_ACTIVE_PROFILE,
            AutomationState.STOP_GAME,
            AutomationState.SWAP_PROFILE,
            AutomationState.VERIFY_PROFILE,
            -> SWITCHING

            AutomationState.LAUNCH_GAME,
            AutomationState.WAIT_FOR_HOME,
            -> LAUNCHING

            AutomationState.LOGIN_DAILY,
            AutomationState.OPEN_EVENT,
            AutomationState.CLAIM_TASKS,
            -> WORKING

            AutomationState.VERIFY_RESULTS,
            AutomationState.SAVE_RUN,
            AutomationState.MARK_PROFILE_COMPLETE,
            -> SAVING

            AutomationState.NEXT_PROFILE,
            AutomationState.FINISHED,
            -> FINISHING

            AutomationState.FAILED -> FAILED
        }

        /**
         * The only phase where a profile swap can be half-applied, so the only
         * phase where stopping has to wait for the current step to finish.
         */
        fun cancellationIsDeferred(phase: RunPhase): Boolean = phase == SWITCHING
    }
}
