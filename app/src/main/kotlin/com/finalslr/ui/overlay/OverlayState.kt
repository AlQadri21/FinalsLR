package com.finals.lr.ui.overlay

import com.finals.lr.domain.model.AutomationState
import com.finals.lr.domain.model.BotMode
import com.finals.lr.domain.model.ProfileId

/**
 * State overlay per fitur (v0.7.18, kontrak DESIGN.md).
 *
 * `featureMode` adalah fitur yang sedang jalan (null bila idle). Field
 * NEW dan REROLL hidup berdampingan di data class, tetapi render hanya
 * membaca field milik fitur aktif (lihat FeatureOverlayState); field
 * fitur lain tidak pernah ditampilkan bersamaan.
 */
data class OverlayState(
    val profileId: ProfileId?,
    val state: AutomationState,
    val queuePosition: Int,
    val lastError: String?,
    val isRunning: Boolean = false,
    val isBotActive: Boolean = false,
    val featureMode: BotMode? = null,
    // NEW: tahap Login/Popup/Lobby/7D/Gift/Klaim.
    val newStage: String? = null,
    val activeAccount: String? = null,
    val doneToday: Int = 0,
    val totalToday: Int = 0,
    val claim7d: Boolean = true,
    val claimGiftBox: Boolean = true,
    // REROLL: tahap Reset/Login/Stage/7D/Gacha/Kartu/Backup.
    val rerollStage: String? = null,
    val rerollAttempt: Int = 0,
    val rerollMaxAttempts: Int = 20,
    val rerollTargets: List<String> = emptyList(),
    val lastCard: String? = null,
    val pullMode: String = "multi",
    val backupFolder: String = "/sdcard/BackupLR",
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
