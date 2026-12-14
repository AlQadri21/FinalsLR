package com.finals.lr.automation.bot

/**
 * Kesadaran REROLL: bot selalu tahu tujuannya (checklist tahap), dia sedang
 * di mana (state layar), tahap mana yang sudah terverifikasi dan mana yang
 * belum/terlewat, lalu aksi sah berikutnya dari pertemuan ketiganya.
 *
 * Tahap wajib yang belum terverifikasi tidak pernah dianggap selesai.
 * Bila bot menemukan dirinya sudah melewati tahap wajib yang belum beres,
 * tahap itu ditandai TERLEWAT dan harus dicek kembali, bukan dilanjutkan.
 */
enum class RerollStage(val label: String) {
    RESET("reset"),
    LOGIN("login"),
    TUTORIAL("tutorial"),
    STAGE("stage"),
    EVENT_7D("7D"),
    TIKET("tiket"),
    GIFT_BOX("gift-box"),
    GACHA("gacha"),
    CEK_TEAM("cek-team"),
    BACKUP("backup"),
}

enum class RerollStageStatus {
    BELUM,
    SEDANG,
    TERVERIFIKASI,
    TERLEWAT_BELUM_BERES,
}

enum class RerollScreenState {
    TERMS,
    TITLE_LOADING,
    POPUP,
    HOME_LOBBY,
    EVENT_7D,
    GIFT_BOX,
    GACHA,
    BATTLE_STAGE,
    TEAM,
    SHOP,
    UNKNOWN,
}

class RerollAwareness {
    private val stages = linkedMapOf<RerollStage, RerollStageStatus>().apply {
        RerollStage.entries.forEach { put(it, RerollStageStatus.BELUM) }
    }

    var screen: RerollScreenState = RerollScreenState.UNKNOWN
        private set

    fun status(stage: RerollStage): RerollStageStatus = stages.getValue(stage)

    fun markInProgress(stage: RerollStage) {
        if (stages[stage] != RerollStageStatus.TERVERIFIKASI) {
            stages[stage] = RerollStageStatus.SEDANG
        }
    }

    fun markVerified(stage: RerollStage) {
        stages[stage] = RerollStageStatus.TERVERIFIKASI
    }

    /** Tahap dibuka kembali untuk dicek ulang (mis. tiket tidak ditemukan). */
    fun reopen(stage: RerollStage, missed: Boolean = true) {
        stages[stage] = if (missed) {
            RerollStageStatus.TERLEWAT_BELUM_BERES
        } else {
            RerollStageStatus.BELUM
        }
    }

    fun isVerified(stage: RerollStage): Boolean =
        stages[stage] == RerollStageStatus.TERVERIFIKASI

    /** Tahap wajib sebelum [stage] yang belum terverifikasi, urut checklist. */
    fun pendingBefore(stage: RerollStage): List<RerollStage> =
        RerollStage.entries.filter { it.ordinal < stage.ordinal && !isVerified(it) }

    fun pending(): List<RerollStage> =
        RerollStage.entries.filter { !isVerified(it) }

    /** Tujuan saat ini: tahap pertama yang belum terverifikasi. */
    fun currentGoal(): RerollStage? = pending().firstOrNull()

    /**
     * Boleh masuk tahap ini hanya bila semua tahap wajib sebelumnya sudah
     * terverifikasi. Inilah gerbang anti-terlewat.
     */
    fun canEnter(stage: RerollStage): Boolean = pendingBefore(stage).isEmpty()

    /**
     * Bot sadar dirinya sudah berada di/melewati [stage] padahal tahap wajib
     * sebelumnya belum beres: tandai yang terlewat, kembalikan daftarnya.
     */
    fun detectMissedBefore(stage: RerollStage): List<RerollStage> {
        val missed = pendingBefore(stage)
        missed.forEach { stages[it] = RerollStageStatus.TERLEWAT_BELUM_BERES }
        return missed
    }

    /** Kembalikan state sebelumnya agar transisi bisa dicatat. */
    fun observeScreen(next: RerollScreenState): RerollScreenState {
        val previous = screen
        screen = next
        return previous
    }

    /** Satu baris keputusan untuk bot.log: tujuan × state × checklist × aksi. */
    fun decisionLog(
        action: String,
        result: String? = null,
        evidence: String? = null,
        transition: String? = null,
        event: String = "decision",
    ): String = StateLog.formatReadable(
        event = event,
        mode = "REROLL",
        goal = currentGoal()?.label,
        screen = screen.name,
        pending = pending().map { it.label },
        action = action,
        result = result,
        evidence = evidence,
        transition = transition,
    )

    fun summaryLog(failed: String? = null, reason: String? = null): String =
        StateLog.summaryReadable(
            mode = "REROLL",
            done = RerollStage.entries.filter { isVerified(it) }.map { it.label },
            failed = failed ?: currentGoal()?.label,
            reason = reason,
        )

    companion object {
        /** Klasifikasi state layar dari template rule yang cocok. */
        fun classifyScreen(templateId: String): RerollScreenState = when (templateId) {
            "terms_page" -> RerollScreenState.TERMS
            "tap_to_start", "login_guest", "guest_confirm", "select_language",
            "loading_line_game", "loading_12th", "loading_user", "loading_data",
            "touch_screen", "touch_screen_bawah",
            -> RerollScreenState.TITLE_LOADING
            "popup_ok", "tutup_popup", "tutup_popup_sorot", "izin_notifikasi",
            "rewards_obtained", "beginner_bonus", "level_up", "clear_bonus",
            "restart_check", "network_retry",
            -> RerollScreenState.POPUP
            "home_7d", "home_giftbox", "home_gacha", "home_myteam",
            "home_quest_2_3", "home_level_3",
            -> RerollScreenState.HOME_LOBBY
            "new_players_glow" -> RerollScreenState.EVENT_7D
            "giftbox_header", "giftbox_accept_all", "accept_all_confirm",
            "all_gifts_accepted",
            -> RerollScreenState.GIFT_BOX
            "gacha_header", "gacha_confirm", "gacha_skip", "gacha_ticket_cost",
            "go_to_team",
            -> RerollScreenState.GACHA
            "battle_hud", "battle_skip", "stage_satu", "stage_start",
            "quest_1_3", "quest_2_3", "tutorial_arrow", "arrow_up",
            "skip_tutorial",
            -> RerollScreenState.BATTLE_STAGE
            "team_header", "team_leonard", "team_drag_hint", "team_add_hint",
            "save_team",
            -> RerollScreenState.TEAM
            "shop_header", "item_free" -> RerollScreenState.SHOP
            else -> RerollScreenState.UNKNOWN
        }
    }
}
