# FinalsLR di emulator 720×1280 (240 dpi)

Profil tambahan sejak v0.7.22 (root emulator sejak v0.7.23) untuk emulator laptop James. Profil HP
2340×1080 / 1080×2340 tetap default dan tidak berubah; dukungan
emulator murni tambahan dan **belum terkalibrasi** sampai ada
screenshot emulator asli.

## Cara kerja

Frame emulator 1280×720 (landscape) / 720×1280 (portrait) terdeteksi
otomatis dari ukuran capture, lalu di-stretch ke kanvas kanonik HP
2340×1080 / 1080×2340 sebelum diproses. Semua template, ROI, dan
logika NEW/REROLL lama jalan apa adanya; tap/swipe dipetakan balik ke
koordinat emulator. Log rapi mencatat `profil-layar aktif=1280x720`
dan tiap `tap-emulator` dengan titik emulator + titik kanoniknya.

Risiko utama: aspek emulator 16:9 berbeda dari HP 13:6. Layout asli
game di 16:9 bisa berbeda dari hasil stretch (UI menempel tepi
layar), jadi sebagian template/titik tetap bisa meleset. Simulasi
sintetis (screenshot HP di-downscale ke 1280×720 lalu di-upscale
balik) menunjukkan skor template yang memang ada di layar nyaris
tidak berubah (tutup_popup 0,999; home_7d 0,978; giftbox_header
0,999; giftbox_accept_all 0,998; rewards_obtained 0,997;
new_players_glow 0,987; popup_ok 0,893), tetapi itu batas atas,
bukan bukti layout emulator sama.

## Setting emulator

1. Resolusi custom **720×1280**, DPI **240**. Jangan lebih besar
   (performa laptop) dan jangan ukuran 16:9 lain — profil lain
   sengaja ditolak bot.
2. Aktifkan **root** di emulator, lalu restart emulator bila
   diminta. Di **MuMu**: Device Settings > **Developer options** >
   **Enable root** = **On**. Tidak perlu Magisk Manager di emulator
   dan popup persetujuan root mungkin **tidak muncul sama sekali** —
   root MuMu langsung diberikan begitu aplikasi meminta `su`.
   Sejak v0.7.23 aplikasi mencoba `su -t 0` (jalur Magisk HP) dulu,
   lalu otomatis fallback ke `su` polos bawaan emulator bila jalur
   itu tidak bekerja; log mencatat
   `root-jalur aktif=su-polos fallback-dari=magisk-global`.
   Bot memakai `su` untuk screenshot, tap, dan ganti profil; tanpa
   root bot tidak jalan.
3. Emulator harus bisa menjalankan aplikasi **ARM64** (APK FinalsLR
   arm64-v8a). MuMu/LDPlayer umumnya mendukung lewat translasi ARM.
   Bila install gagal `INSTALL_FAILED_NO_MATCHING_ABIS`, catat error
   persisnya dan kirim — itu butuh build x86_64 terpisah.
4. Install LINE Rangers, login manual sekali sampai lobby untuk
   memastikan game-nya sendiri jalan di emulator (termasuk VPN
   1.1.1.1 bila dipakai untuk reroll).
5. Install APK FinalsLR v0.7.23, buka tab **Lainnya** (Pengaturan),
   ketuk baris **Root (Magisk/Emulator)** — status harus berubah
   **Aktif** dengan subjudul jalur aktif `su-polos` (popup mungkin
   tidak muncul, itu normal di MuMu). Lalu beri izin **overlay**
   (tampil di atas aplikasi lain) dan **Bebas Optimasi Baterai**
   dari baris di bawahnya sampai status 4/4.
6. Impor profil akun seperti di HP. Password tidak disimpan di
   aplikasi.

## Urutan tes pertama

1. Jalankan **NEW 1 akun** sambil diawasi penuh. Perhatikan:
   Guest Login, Terms (overlay hilang selama Terms, checkbox
   tercentang sekali, Agree sekali), popup, lobby, 7D, Gift Box.
2. Buka Download Log Keseluruhan dan cek `log-rapi.txt`: harus ada
   `profil-layar aktif=1280x720` (atau `720x1280` saat Terms) dan
   baris `tap-emulator`.
3. Bila berhenti/error: jangan hapus log. Screenshot error diambil
   otomatis pada resolusi emulator asli (1280×720/720×1280, bukan
   upscale) dan masuk zip log di folder `screenshots/`, disertai
   baris `error-emulator` (profil, state, tahap, layar, kode error)
   dan skor template di baris evidence/`templates.txt`.

## Screenshot untuk kalibrasi

Kirim zip log-nya; bila bot berhenti sebelum screenshot error
terambil, kirim screenshot manual pada resolusi emulator apa adanya
(jangan di-resize) untuk layar: **lobby, Terms of Use, panel 7D,
Gift Box terbuka**. Dari situ template/titik yang meleset di aspek
16:9 bisa dikalibrasi tanpa menebak.
