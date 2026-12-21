package com.finals.lr.rustshell;

import java.util.Locale;

/** Peta kode gagal bot -> label pendek, judul, penjelasan (DESIGN-UI-1.0.13 bagian 5). */
final class FailReason {
    final String code;
    final String shortLabel;
    final String title;
    final String explanation;

    private FailReason(String code, String shortLabel, String title, String explanation) {
        this.code = code;
        this.shortLabel = shortLabel;
        this.title = title;
        this.explanation = explanation;
    }

    private static final String[][] TABLE = {
        {"GUEST_LOGIN_STUCK", "Login macet", "Login macet di tombol Guest", "Server sering lambat. Biasanya berhasil kalau dicoba lagi nanti."},
        {"LOGIN_REJECTED", "Login ditolak", "Login ditolak server", "Biasanya berhasil kalau dicoba lagi 10-25 menit kemudian."},
        {"SESSION_DROPPED", "Terlempar ke login", "Game kembali ke layar login di tengah tugas", "Biasanya koneksi putus sebentar. Coba lagi."},
        {"TERMS_", "Terms macet", "Halaman Terms tidak bisa dilewati", "Buka sekali dengan Pakai manual, setujui, lalu jalankan bot."},
        {"TAP_TO_START_STUCK", "Tap to start macet", "Layar \"Tap to start\" macet", "Biasanya berhasil kalau dicoba lagi."},
        {"GAME_BOOT_TIMEOUT", "Game lambat terbuka", "Game terlalu lama terbuka", "Cek koneksi, lalu coba lagi."},
        {"GAME_LAUNCH_FAILED", "Game tidak terbuka", "Game tidak bisa dibuka", "Pastikan LINE Rangers masih terpasang."},
        {"GAME_CLOSED", "Game tertutup", "Game tertutup sendiri di tengah tugas", "Biasanya memori HP penuh. Tutup aplikasi lain, lalu coba lagi."},
        {"ERROR_NETWORK", "Jaringan putus", "Jaringan atau server bermasalah", "Bot sudah jeda dan mencoba ulang. Cek koneksi, lalu coba lagi."},
        {"POPUP_CLOSE_FAILED", "Popup tidak tertutup", "Ada popup yang tidak mau tertutup", "Tutup dengan Pakai manual, lalu jalankan bot."},
        {"POPUP_TOO_MANY", "Popup terlalu banyak", "Popup terlalu banyak", "Biasanya karena event baru. Coba lagi."},
        {"POPUP_DISMISS_TIMEOUT", "Popup lambat", "Popup terlalu lama", "Biasanya berhasil kalau dicoba lagi."},
        {"POPUP_LOADING_TIMEOUT", "Loading lambat", "Loading sesudah popup terlalu lama", "Cek koneksi, lalu coba lagi."},
        {"END_GAME_STUCK", "Dialog keluar macet", "Dialog keluar game tidak mau tertutup", "Tekan CANCEL dengan Pakai manual, lalu jalankan bot."},
        {"DONT_SHOW_NOT_VERIFIED", "Centang popup gagal", "Centang \"jangan tampilkan lagi\" tidak terbukti", "Biasanya berhasil kalau dicoba lagi."},
        {"LOBBY_NOT_DETECTED", "Lobby tidak muncul", "Lobby tidak muncul", "Lihat screenshot; mungkin ada layar baru."},
        {"SEVEN_DAY_NOT_FOUND", "7 Hari tidak ada", "Tombol 7 Hari tidak ketemu", "Event mungkin sudah habis. Cek dengan Pakai manual."},
        {"SEVEN_DAY_OPEN_FAILED", "7 Hari tidak terbuka", "Panel 7 Hari tidak terbuka", "Biasanya berhasil kalau dicoba lagi."},
        {"SEVEN_DAY_UNVERIFIED", "7 Hari tidak terbaca", "Panel 7 Hari tidak terbaca", "Cek dengan Pakai manual, klaim bila ada."},
        {"SEVEN_DAY_RETURN_TIMEOUT", "7 Hari macet", "Tidak bisa kembali dari panel 7 Hari", "Biasanya berhasil kalau dicoba lagi."},
        {"GIFTBOX_OPEN_TIMEOUT", "Gift Box tidak terbuka", "Gift Box tidak terbuka", "Biasanya berhasil kalau dicoba lagi."},
        {"GIFTBOX_CLAIM_TIMEOUT", "Gift Box lambat", "Gift Box terlalu lama diklaim", "Biasanya koneksi lambat dan berhasil kalau dicoba lagi."},
        {"GIFTBOX_CONGRATULATIONS_STUCK", "Hadiah Gift Box macet", "Layar hadiah Gift Box macet", "Tekan OK dengan Pakai manual, lalu jalankan bot."},
        {"GIFTBOX_POPUP_BLOCKED", "Gift Box tertutup popup", "Popup menutupi Gift Box", "Tutup dengan Pakai manual, lalu jalankan bot."},
        {"GIFTBOX_EXIT_LOST", "Nyasar sesudah Gift Box", "Sesudah Gift Box tidak bisa kembali ke lobby", "Bot berhenti supaya tidak salah langkah di layar lain. Cek dengan Pakai manual, lalu jalankan bot."},
        {"NEW_ACCOUNT_TIMEOUT", "Lewat batas waktu", "Akun melewati batas waktu", "Lihat log untuk tahu macet di mana."},
        {"ACCOUNT_TIMEOUT", "Lewat batas waktu", "Akun melewati batas waktu", "Lihat log untuk tahu macet di mana."},
        {"SCREENSHOT_GAGAL", "Layar tak terlihat", "Bot tidak bisa melihat layar", "Cek izin root FinalsLR di Magisk."},
        {"TAP_GAGAL", "Ketukan gagal", "Bot tidak bisa mengetuk layar", "Cek izin root FinalsLR di Magisk."},
        {"ENGINE_TIDAK_TERBACA", "Error internal", "Bot mengalami error internal", "Bagikan log untuk diperiksa."},
        {"RUST_PANIC", "Error internal", "Bot mengalami error internal", "Bagikan log untuk diperiksa."},
        {"CORE_PANIC", "Error internal", "Bot mengalami error internal", "Bagikan log untuk diperiksa."},
        {"BOT_ERROR", "Error internal", "Bot mengalami error internal", "Bagikan log untuk diperiksa."},
        {"ENGINE_BELUM_MULAI", "Error internal", "Bot mengalami error internal", "Bagikan log untuk diperiksa."},
        {"FRAME_TIDAK_VALID", "Error internal", "Bot mengalami error internal", "Bagikan log untuk diperiksa."},
        {"AUTOMATION_FAILED", "Error internal", "Bot mengalami error internal", "Bagikan log untuk diperiksa."},
    };

    /** status contoh: "Gagal GIFTBOX_CLAIM_TIMEOUT", "Gagal swap", "Dihentikan James". */
    static FailReason fromStatus(String status) {
        String s = status == null ? "" : status.trim();
        String upper = s.toUpperCase(Locale.US);
        if (upper.contains("SWAP")) {
            return new FailReason("SWAP", "Ganti akun gagal", "Ganti akun gagal",
                    "Profil lama aman. Lihat Lainnya > Pulihkan backup.");
        }
        if (upper.startsWith("DIHENTIKAN")) {
            return new FailReason("STOP", "Dihentikan", "Dihentikan sebelum selesai",
                    "Jalankan bot lagi untuk menuntaskan akun ini.");
        }
        for (String[] row : TABLE) {
            if (upper.contains(row[0])) {
                return new FailReason(row[0], row[1], row[2], row[3]);
            }
        }
        String code = s.replaceFirst("(?i)^gagal\\s*", "");
        return new FailReason(code, "Lainnya", "Bot berhenti aman",
                "Lihat screenshot, lalu coba lagi.");
    }
}
