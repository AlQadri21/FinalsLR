package com.finals.lr.automation.bot

/** Kode error internal -> teks manusia untuk UI/log rapi. Kode asli tetap dicatat di log. */
object ErrorText {
    fun human(code: String): String = when {
        code.startsWith("VPN_") -> "VPN tidak tersambung. Nyalakan VPN lalu coba lagi. ($code)"
        code.startsWith("TERMS_") -> "Terms of Use belum terverifikasi. Centang semua kotak lalu tekan Agree di game, atau coba lagi. ($code)"
        code.startsWith("SEVEN_DAY_") || code.startsWith("7D") -> "Kalender 7D belum terverifikasi, tiket belum tentu bisa diklaim. ($code)"
        code.startsWith("POPUP_") -> "Popup tidak bisa ditutup dengan aman. Tutup popup di game lalu coba lagi. ($code)"
        code == "REROLL_TARGET_EMPTY" -> "Target reroll masih kosong. Isi target dulu di Setting REROLL. ($code)"
        code == "REROLL_NEEDS_REVIEW" -> "Hasil gacha belum terbaca, akun diarsip needs-review dan bot berhenti agar akun tidak terbuang. ($code)"
        code.startsWith("REROLL_") -> "REROLL berhenti aman. Cek log REROLL untuk tahap terakhir. ($code)"
        code.startsWith("GIFTBOX_") -> "Gift Box belum selesai diverifikasi. Buka Gift Box manual bila ada sisa hadiah. ($code)"
        code == "ROOT_DENIED" -> "Izin root Magisk ditolak. Izinkan FinalsLR di Magisk lalu coba lagi. ($code)"
        code == "BOT_ALREADY_RUNNING" -> "Bot lain sedang berjalan. Hentikan dulu sebelum memulai yang ini. ($code)"
        else -> "Berhenti aman: $code"
    }
}
