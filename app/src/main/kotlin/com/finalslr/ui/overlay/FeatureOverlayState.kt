package com.finals.lr.ui.overlay

import com.finals.lr.domain.model.AutomationState
import com.finals.lr.domain.model.BotMode

/**
 * Render overlay per fitur (v0.7.18, kontrak DESIGN.md R5/R8/R10).
 *
 * Aturan: pill dan panel hanya membaca field milik fitur aktif. Bila
 * `featureMode` NEW, tidak ada satu pun field REROLL yang dibaca, dan
 * sebaliknya. Fitur lain hanya mendapat pesan terkunci beserta fitur
 * yang sedang jalan dan tahapnya.
 */
object FeatureOverlayState {
    val NEW_STAGES: List<String> = listOf("Login", "Popup", "Lobby", "7D", "Gift", "Klaim")
    val REROLL_STAGES: List<String> = listOf("Reset", "Login", "Stage", "7D", "Gacha", "Kartu", "Backup")

    /** Tahap NEW dari state automation; null bila state bukan tahap NEW. */
    fun newStageFor(state: AutomationState): String? = when (state) {
        AutomationState.CHECK_ROOT,
        AutomationState.CHECK_PERMISSIONS,
        AutomationState.SELECT_PROFILE,
        AutomationState.STOP_GAME,
        AutomationState.BACKUP_ACTIVE_PROFILE,
        AutomationState.SWAP_PROFILE,
        AutomationState.VERIFY_PROFILE,
        AutomationState.LAUNCH_GAME,
        AutomationState.WAIT_FOR_HOME,
        -> "Login"
        AutomationState.LOGIN_DAILY -> "Popup"
        AutomationState.OPEN_EVENT -> "Gift"
        AutomationState.CLAIM_TASKS,
        AutomationState.VERIFY_RESULTS,
        -> "Klaim"
        AutomationState.SAVE_RUN,
        AutomationState.MARK_PROFILE_COMPLETE,
        AutomationState.NEXT_PROFILE,
        AutomationState.FINISHED,
        -> "Klaim"
        else -> null
    }

    fun startLabel(mode: BotMode, running: Boolean): String =
        if (running) "Hentikan ${mode.label}" else "Mulai ${mode.label}"

    const val REROLL_CONFIRM_TEXT: String =
        "REROLL akan reset sesi game saat ini lalu membuat akun guest baru berulang. " +
            "Akun yang sedang aktif di game akan diganti. Lanjutkan?"

    fun lockedText(running: BotMode, runningStage: String?, requested: BotMode): String {
        val stage = runningStage?.let { " (tahap $it)" }.orEmpty()
        return "Terkunci — ${requested.label} tidak bisa jalan karena ${running.label} sedang berjalan$stage"
    }
}

/** Teks pill mini: status + tahap + akun/percobaan fitur aktif saja. */
fun OverlayState.featurePillText(): String = when (featureMode) {
    BotMode.NEW -> "NEW · ${newStage ?: "-"} · ${activeAccount ?: "-"} · $doneToday/$totalToday selesai"
    BotMode.REROLL -> buildString {
        append("REROLL · ${rerollStage ?: "-"} · Percobaan $rerollAttempt/$rerollMaxAttempts")
        lastCard?.let { append(" · $it") }
    }
    else -> "Siap"
}

/** Baris panel expanded: hanya setting turunan fitur aktif. */
fun OverlayState.featurePanelLines(): List<String> = when (featureMode) {
    BotMode.NEW -> listOf(
        "Tahap: ${newStage ?: "-"}",
        "Akun aktif: ${activeAccount ?: "-"}",
        "Selesai hari ini: $doneToday/$totalToday",
        "7D: ${if (claim7d) "Aktif" else "Mati"}",
        "Gift Box: ${if (claimGiftBox) "Aktif" else "Mati"}",
    )
    BotMode.REROLL -> listOf(
        "Tahap: ${rerollStage ?: "-"}",
        "Percobaan: $rerollAttempt/$rerollMaxAttempts",
        "Target: ${rerollTargets.joinToString(" · ").ifBlank { "-" }}",
        "Kartu terakhir: ${lastCard ?: "-"}",
        "Pull: $pullMode",
        "Backup: $backupFolder",
    )
    else -> emptyList()
}
