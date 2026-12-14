package com.finals.lr.automation.bot

import com.finals.lr.domain.model.BotMode

/**
 * Gerbang satu bot, dibedakan per fitur (v0.7.18).
 *
 * Sumber lama "overlay" dan "jadwal" tidak lagi dipakai untuk start baru:
 * overlay NEW memakai `overlay-new`, overlay REROLL memakai
 * `overlay-reroll`, jadwal memakai `jadwal-new` (NEW saja, tidak pernah
 * memicu REROLL). Pemetaan sumber lama ke fitur sengaja null supaya
 * pemanggil lama yang masih memegang sumber itu tidak disangka fitur.
 */
object FeatureRunGate {
    const val SOURCE_OVERLAY_NEW = "overlay-new"
    const val SOURCE_OVERLAY_REROLL = "overlay-reroll"
    const val SOURCE_SCHEDULE_NEW = "jadwal-new"

    /** Sumber lama, hanya untuk pelepasan kompatibilitas; bukan fitur. */
    const val SOURCE_OVERLAY_LEGACY = "overlay"
    const val SOURCE_SCHEDULE_LEGACY = "jadwal"

    fun featureOf(source: String): BotMode? = when (source) {
        SOURCE_OVERLAY_NEW, SOURCE_SCHEDULE_NEW -> BotMode.NEW
        SOURCE_OVERLAY_REROLL -> BotMode.REROLL
        else -> null
    }

    fun sourceFor(feature: BotMode, scheduled: Boolean = false): String = when (feature) {
        BotMode.NEW -> if (scheduled) SOURCE_SCHEDULE_NEW else SOURCE_OVERLAY_NEW
        BotMode.REROLL -> SOURCE_OVERLAY_REROLL
        else -> SOURCE_OVERLAY_NEW
    }

    /** Alasan tertulis saat fitur diminta sementara fitur lain jalan. */
    fun lockedMessage(running: BotMode, requested: BotMode): String =
        "Terkunci — ${requested.label} tidak bisa jalan karena ${running.label} sedang berjalan"
}
