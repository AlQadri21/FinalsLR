package com.finals.lr.automation.bot

/**
 * Kesadaran mode NEW: checklist tahap login harian per akun.
 * Tahap wajib yang belum terverifikasi tidak pernah dianggap selesai;
 * ganti akun hanya sah sesudah claim Gift Box terverifikasi.
 */
enum class NewStage(val label: String) {
    LOGIN("login"),
    POPUP("popup"),
    LOBBY("lobby"),
    EVENT_7D("7d"),
    TIKET("tiket"),
    GIFT_BOX("gift-box"),
    CLAIM("claim"),
    GANTI_AKUN("ganti-akun"),
}

enum class NewStageStatus {
    BELUM,
    SEDANG,
    TERVERIFIKASI,
    TERLEWAT_BELUM_BERES,
}

class NewAwareness {
    private val stages = linkedMapOf<NewStage, NewStageStatus>().apply {
        NewStage.entries.forEach { put(it, NewStageStatus.BELUM) }
    }

    var screen: String = "UNKNOWN"
        private set

    fun status(stage: NewStage): NewStageStatus = stages.getValue(stage)

    fun markInProgress(stage: NewStage) {
        if (stages[stage] != NewStageStatus.TERVERIFIKASI) {
            stages[stage] = NewStageStatus.SEDANG
        }
    }

    fun markVerified(stage: NewStage) {
        stages[stage] = NewStageStatus.TERVERIFIKASI
    }

    fun isVerified(stage: NewStage): Boolean =
        stages[stage] == NewStageStatus.TERVERIFIKASI

    fun pendingBefore(stage: NewStage): List<NewStage> =
        NewStage.entries.filter { it.ordinal < stage.ordinal && !isVerified(it) }

    fun pending(): List<NewStage> = NewStage.entries.filter { !isVerified(it) }

    fun currentGoal(): NewStage? = pending().firstOrNull()

    /** Gerbang anti-terlewat: masuk tahap hanya bila tahap wajib sebelumnya beres. */
    fun canEnter(stage: NewStage): Boolean = pendingBefore(stage).isEmpty()

    fun detectMissedBefore(stage: NewStage): List<NewStage> {
        val missed = pendingBefore(stage)
        missed.forEach { stages[it] = NewStageStatus.TERLEWAT_BELUM_BERES }
        return missed
    }

    fun observeScreen(next: String): String {
        val previous = screen
        screen = next
        return previous
    }

    fun decisionLog(
        action: String,
        result: String? = null,
        evidence: String? = null,
        transition: String? = null,
        event: String = "decision",
    ): String = StateLog.formatReadable(
        event = event,
        mode = "NEW",
        goal = currentGoal()?.label,
        screen = screen,
        pending = pending().map { it.label },
        action = action,
        result = result,
        evidence = evidence,
        transition = transition,
    )

    fun summaryLog(failed: String? = null, reason: String? = null): String =
        StateLog.summaryReadable(
            mode = "NEW",
            done = NewStage.entries.filter { isVerified(it) }.map { it.label },
            failed = failed ?: currentGoal()?.label,
            reason = reason,
        )
}
