package com.finals.lr.domain.model

/**
 * Mode kerja FinalsLR.
 *
 * [NEW] dan [REROLL] boleh dijalankan (REROLL memakai pack template/rules
 * 2340x1080 dari James). [MID] dan [PROGRES] sengaja fail-closed: memilihnya
 * tidak boleh diam-diam menjalankan alur lain.
 */
enum class BotMode(
    val label: String,
    val description: String,
    val runnable: Boolean,
    val blockedReasonCode: String?,
    val allowsBattle: Boolean,
    val allowsLevelUp: Boolean,
    val requiresServerDaySchedule: Boolean,
) {
    NEW(
        label = "NEW",
        description = "Login harian + claim Gift Box, lalu selesai",
        runnable = true,
        blockedReasonCode = null,
        allowsBattle = false,
        allowsLevelUp = false,
        requiresServerDaySchedule = false,
    ),
    MID(
        label = "MID",
        description = "Tugas non-battle mengikuti hari server, tanpa naik level",
        runnable = false,
        blockedReasonCode = "MID_TASK_LIST_NOT_CONFIGURED",
        allowsBattle = false,
        allowsLevelUp = false,
        requiresServerDaySchedule = true,
    ),
    PROGRES(
        label = "PROGRES",
        description = "Progres akun baru (tutorial, Special Quest, stage)",
        runnable = false,
        blockedReasonCode = "PROGRES_FLOW_NOT_CALIBRATED",
        allowsBattle = true,
        allowsLevelUp = true,
        requiresServerDaySchedule = false,
    ),
    REROLL(
        label = "REROLL",
        description = "Reroll akun baru mencari target di TARGET REROLL (pack 2340x1080)",
        runnable = true,
        blockedReasonCode = null,
        allowsBattle = true,
        allowsLevelUp = true,
        requiresServerDaySchedule = false,
    ),
    ;

    companion object {
        /** Nilai konfigurasi tidak dikenal menghasilkan null agar pemanggil menolaknya. */
        fun fromConfigValue(raw: String?): BotMode? {
            val normalized = raw?.trim()?.uppercase().orEmpty()
            if (normalized.isEmpty()) return NEW
            return entries.firstOrNull { it.name == normalized }
        }
    }
}

/** Hasil klasifikasi indikator level akun dari layar. */
enum class AccountLevelMark {
    YELLOW,
    NOT_YELLOW,
    UNKNOWN,
}

data class ModeGateDecision(
    val allowed: Boolean,
    val errorCode: String? = null,
)

object BotModePolicy {
    /**
     * Gerbang mode + akun kuning.
     *
     * Akun kuning hanya boleh memakai alur aman [BotMode.NEW]. Indikator yang
     * tidak terbaca tidak boleh ditebak: akun dilewati dengan kode error jelas.
     */
    fun evaluate(mode: BotMode, mark: AccountLevelMark): ModeGateDecision {
        if (!mode.runnable) {
            return ModeGateDecision(false, mode.blockedReasonCode ?: "MODE_NOT_READY")
        }
        return when (mark) {
            AccountLevelMark.UNKNOWN -> ModeGateDecision(false, "ACCOUNT_LEVEL_UNKNOWN")
            AccountLevelMark.YELLOW ->
                if (mode == BotMode.NEW) {
                    ModeGateDecision(true)
                } else {
                    ModeGateDecision(false, "YELLOW_ACCOUNT_RESTRICTED")
                }
            AccountLevelMark.NOT_YELLOW -> ModeGateDecision(true)
        }
    }
}
