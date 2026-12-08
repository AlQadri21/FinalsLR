package com.finals.lr.ui.overlay

import com.finals.lr.domain.model.AutomationState

/**
 * The reading layer over [OverlayState].
 *
 * [OverlayState.state] is the machine's contract: eighteen values, named for the
 * step they run, not for what a person needs to know. These extensions collapse
 * it to the seven phases in docs/design/04-overlay-ux.md section 3 and expose
 * the safety gates from section 4 as values the views can render, so a locked
 * control is visibly locked instead of silently refusing after it is pressed.
 */
val OverlayState.phase: RunPhase
    get() = when {
        lastError != null -> RunPhase.FAILED
        state == AutomationState.FINISHED && !isRunning -> RunPhase.FINISHING
        !isRunning && !isBotActive -> RunPhase.IDLE
        else -> RunPhase.of(state)
    }

/** 0..100, derived from the phase index so the bar never jumps backwards. */
val OverlayState.progressPercent: Int
    get() = phase.progressPercent

/**
 * AGENTS.md: "Do not switch profiles while a task is still running."
 * The nav arrows and Pakai read this; they do not guess from [isRunning] alone,
 * because an active bot queue is also mid-run even between profiles.
 */
val OverlayState.canSwitchProfile: Boolean
    get() = !isRunning && !isBotActive

/**
 * AGENTS.md: "Stop the game before swapping a profile." A swap that is half
 * applied must finish its step, so Stop defers instead of cutting in.
 */
val OverlayState.stopIsDeferred: Boolean
    get() = RunPhase.cancellationIsDeferred(phase)

// RunPhase.SKIPPED is unreachable from OverlayState as it stands: the bot loop
// tracks RunEvent.AlreadyComplete in a local, so "already done today" never
// reaches lastError. Surfacing it needs a field on OverlayState, not a guess
// here; until then a skipped profile reads as a normal finish.
