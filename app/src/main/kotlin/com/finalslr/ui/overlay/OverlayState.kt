package com.finals.lr.ui.overlay

import com.finals.lr.domain.model.AutomationState
import com.finals.lr.domain.model.ProfileId

data class OverlayState(
    val profileId: ProfileId?,
    val state: AutomationState,
    val queuePosition: Int,
    val lastError: String?,
    val isRunning: Boolean = false,
    val isBotActive: Boolean = false,
)

sealed interface OverlayAction {
    data object Previous : OverlayAction
    data object Next : OverlayAction
    data object SwitchProfile : OverlayAction
    data object Restart : OverlayAction
    data object Start : OverlayAction
    data object Stop : OverlayAction
    data object ToggleBot : OverlayAction
}

interface ProfileQueue {
    val currentProfileId: ProfileId?
    val currentPosition: Int
    suspend fun previous(): ProfileId?
    suspend fun next(): ProfileId?
}
