package com.finals.lr.automation.bot

/**
 * Status checklist tiket event 7D dalam satu percobaan reroll.
 *
 * Bot hanya boleh lanjut ke Gift Box/gacha tiket dari status terverifikasi.
 * Status lain berarti bot belum tahu keadaan tiketnya dan wajib mengecek
 * ulang 7D secara terbatas, lalu berhenti aman — bukan diam-diam lanjut.
 */
enum class SevenDayTicketStatus {
    BELUM_DICEK,
    BISA_DI_CLAIM,
    SUDAH_DI_CLAIM,
    BELUM_BISA_DI_CLAIM,
    TIDAK_DITEMUKAN,
    TIDAK_TERBACA,
    TIKET_SUDAH_ADA,
    ;

    val terverifikasi: Boolean
        get() = this == SUDAH_DI_CLAIM ||
            this == BELUM_BISA_DI_CLAIM ||
            this == TIKET_SUDAH_ADA
}

/** Bukti visual yang benar-benar tersedia di pack saat ini. */
data class SevenDayEvidence(
    val home7dVisible: Boolean = false,
    val newBadgeVisible: Boolean = false,
    val claimGlowVisible: Boolean = false,
    val rewardsObtainedVisible: Boolean = false,
    val ticketPullVisible: Boolean = false,
    val claimTapDone: Boolean = false,
    val returnedHomeAfterClaimTap: Boolean = false,
    val ocrText: String? = null,
)

object SevenDayTicketChecklist {
    const val MAX_SEVEN_DAY_CHECKS = 3
    const val MAX_TICKET_RECHECK_CYCLES = 2

    /**
     * Klasifikasi dari bukti visual. Urutan dari bukti terkuat:
     * tiket terbukti ada di gacha > popup hadiah > glow claim > badge NEW >
     * badge hilang setelah tap claim > teks OCR > tidak terbaca.
     */
    fun classify(evidence: SevenDayEvidence): SevenDayTicketStatus = when {
        evidence.ticketPullVisible -> SevenDayTicketStatus.TIKET_SUDAH_ADA
        evidence.rewardsObtainedVisible -> SevenDayTicketStatus.SUDAH_DI_CLAIM
        evidence.claimGlowVisible -> SevenDayTicketStatus.BISA_DI_CLAIM
        evidence.newBadgeVisible -> SevenDayTicketStatus.BISA_DI_CLAIM
        evidence.returnedHomeAfterClaimTap && evidence.home7dVisible ->
            SevenDayTicketStatus.SUDAH_DI_CLAIM
        else -> classifyOcrText(evidence.ocrText)
            ?: if (evidence.home7dVisible) {
                SevenDayTicketStatus.TIDAK_TERBACA
            } else {
                SevenDayTicketStatus.TIDAK_DITEMUKAN
            }
    }

    /**
     * Baca status dari teks layar 7D. Null bila teks tidak memberi bukti apa
     * pun — pemanggil wajib memperlakukannya sebagai belum terverifikasi.
     */
    fun classifyOcrText(text: String?): SevenDayTicketStatus? {
        val normalized = text?.lowercase()?.replace(Regex("[^a-z0-9 ]"), " ")
            ?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
        if (normalized.isBlank()) return null
        val words = normalized.split(" ").toSet()
        return when {
            // "claimed"/"already" harus dicek sebelum "claim".
            "claimed" in words || "already" in words ||
                "sudah" in words && ("diambil" in words || "diklaim" in words) ->
                SevenDayTicketStatus.SUDAH_DI_CLAIM
            "locked" in words || "unlock" in words || "tomorrow" in words ||
                "terkunci" in words || "besok" in words ||
                ("not" in words && "yet" in words) ||
                ("belum" in words && ("bisa" in words || "tersedia" in words)) ->
                SevenDayTicketStatus.BELUM_BISA_DI_CLAIM
            "claim" in words || "klaim" in words || "ambil" in words ->
                SevenDayTicketStatus.BISA_DI_CLAIM
            else -> null
        }
    }

    /** Gerbang Gift Box: hanya status 7D terverifikasi yang boleh lewat. */
    fun canProceedToGiftBox(status: SevenDayTicketStatus): Boolean =
        status.terverifikasi

    /** Gerbang gacha tiket: sama, ditambah Gift Box sudah dicek/di-accept. */
    fun canProceedToTicketGacha(
        status: SevenDayTicketStatus,
        giftBoxChecked: Boolean,
        ticketsClaimed: Boolean,
    ): Boolean = status.terverifikasi && (giftBoxChecked || ticketsClaimed)

    /**
     * Keputusan saat tiket tidak terlihat di gacha: wajib cek ulang 7D dulu
     * (bukan Gift Box saja), terbatas [MAX_TICKET_RECHECK_CYCLES] siklus.
     */
    fun shouldRecheckSevenDay(recheckCyclesDone: Int): Boolean =
        recheckCyclesDone < MAX_TICKET_RECHECK_CYCLES

    /** Cek 7D berikutnya masih boleh, atau sudah habis dan harus berhenti aman. */
    fun shouldCheckSevenDayAgain(checksDone: Int, status: SevenDayTicketStatus): Boolean =
        !status.terverifikasi && checksDone < MAX_SEVEN_DAY_CHECKS
}

/** Panel 7D yang terbuka: layout NEW PLAYERS dan COMEBACK PLAYERS mirip
 *  tapi beda tugas — NEW: Attendance Day N di strip bawah; COMEBACK:
 *  Login streak + tombol GET kuning misi selesai. Bot wajib membedakan
 *  sebelum menekan apa pun di panel. */
enum class SevenDayPanel { NEW_PLAYERS, COMEBACK_PLAYERS, UNKNOWN }

fun classifySevenDayPanel(ocrText: String?): SevenDayPanel {
    val t = ocrText?.lowercase().orEmpty()
    return when {
        "comeback" in t || "login streak" in t -> SevenDayPanel.COMEBACK_PLAYERS
        "new players" in t || "attendance" in t -> SevenDayPanel.NEW_PLAYERS
        else -> SevenDayPanel.UNKNOWN
    }
}
