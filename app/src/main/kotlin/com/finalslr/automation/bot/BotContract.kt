package com.finals.lr.automation.bot

/**
 * Kontrak transisi/evidence tunggal (v0.7.14, dari audit rekomendasi
 * arsitektur): setiap keputusan penting dicatat sebagai transisi
 * from->to dengan aksi, evidence, dan hasil verifikasi — bukan sekadar
 * "tombol sudah ditekan". UNKNOWN tidak pernah memicu aksi destruktif.
 */
object BotContract {
    fun transitionLog(
        mode: String,
        from: String,
        to: String,
        action: String,
        evidence: String? = null,
        result: String? = null,
    ): String = buildString {
        append("evt=transition mode=").append(clean(mode))
        append(" from=").append(clean(from))
        append(" to=").append(clean(to))
        append(" action=").append(clean(action))
        evidence?.let { append(" evidence=").append(clean(it)) }
        result?.let { append(" result=").append(clean(it)) }
    }

    private fun clean(value: String): String =
        value.trim().replace(Regex("\\s+"), "_").ifEmpty { "-" }
}

/** State Gift Box eksplisit: kosong != pending != ter-claim. */
enum class GiftBoxState {
    UNKNOWN,
    EMPTY_NO_PENDING,
    PENDING,
    CONFIRM_DIALOG,
    CLAIMED_VERIFIED,

    /** Sisa isi sesudah Accept All + OK: claim manual, terminal. */
    LEFTOVER_MANUAL_CLAIM,
}

/** Hasil terminal Gift Box yang sah untuk lanjut ganti akun. */
enum class GiftBoxOutcome {
    EMPTY_NO_PENDING,
    CLAIMED_VERIFIED,

    /**
     * Masih ada sisa gift sesudah Accept All + OK terverifikasi.
     * Aturan James (2026-12-13): sisa itu di-claim manual olehnya;
     * bot mencatatnya dan lanjut ganti akun, tidak keluar-masuk
     * Gift Box atau memaksa Accept All berulang.
     */
    LEFTOVER_MANUAL_CLAIM,
}

object GiftBoxClassifier {
    fun classify(
        headerUsable: Boolean,
        acceptAllUsable: Boolean,
        acceptAllActive: Boolean,
        okUsable: Boolean,
        rewardsUsable: Boolean,
        claimEvidence: Boolean,
        acceptTaps: Int,
        confirmedOk: Boolean = false,
    ): GiftBoxState = when {
        claimEvidence -> GiftBoxState.CLAIMED_VERIFIED
        rewardsUsable && acceptTaps > 0 -> GiftBoxState.CLAIMED_VERIFIED
        okUsable && (acceptTaps > 0 || headerUsable || acceptAllUsable) ->
            GiftBoxState.CONFIRM_DIALOG
        // Accept All masih aktif sesudah Accept + OK terverifikasi:
        // sisa isi untuk claim manual, bukan pending yang dikejar bot.
        acceptAllUsable && acceptAllActive && acceptTaps > 0 && confirmedOk ->
            GiftBoxState.LEFTOVER_MANUAL_CLAIM
        acceptAllUsable && acceptAllActive -> GiftBoxState.PENDING
        acceptAllUsable && !acceptAllActive && acceptTaps == 0 ->
            GiftBoxState.EMPTY_NO_PENDING
        acceptAllUsable && !acceptAllActive && acceptTaps > 0 ->
            GiftBoxState.CLAIMED_VERIFIED
        // Header Gift Box terbuka tapi Accept All tidak ada: kosong /
        // sudah di-claim (log HP header 0.976, accept_all 0.399).
        // Bot tetap menunggu 2 poll sebelum terminal untuk lag render.
        headerUsable && !acceptAllUsable && acceptTaps == 0 ->
            GiftBoxState.EMPTY_NO_PENDING
        headerUsable -> GiftBoxState.PENDING
        else -> GiftBoxState.UNKNOWN
    }
}

/** Vonis REROLL: hasil belum terbaca bukan akun jelek. */
enum class RerollVerdict {
    PASS,
    FAIL_CONFIRMED,
    UNKNOWN_NEEDS_REVIEW,
    ABORTED,
}

object RerollVerdictPolicy {
    /**
     * FAIL_CONFIRMED hanya bila kartu pertama terbaca konsisten non-target.
     * Teks OCR lain yang tidak konsisten / roster tak lengkap = UNKNOWN.
     */
    fun verdict(
        targetFound: Boolean,
        firstCardConsistentNonTarget: Boolean,
        seenNames: List<String>,
    ): RerollVerdict = when {
        targetFound -> RerollVerdict.PASS
        firstCardConsistentNonTarget && seenNames.isNotEmpty() ->
            RerollVerdict.FAIL_CONFIRMED
        else -> RerollVerdict.UNKNOWN_NEEDS_REVIEW
    }

    /** UNKNOWN wajib quarantine: arsipkan + berhenti, jangan reset/buang. */
    fun mustQuarantine(verdict: RerollVerdict): Boolean =
        verdict == RerollVerdict.UNKNOWN_NEEDS_REVIEW
}
