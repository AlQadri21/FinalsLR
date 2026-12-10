# QAC Keseluruhan FinalsLR — v0.7.9

Tanggal: 2026-12-11. Lingkup: NEW, REROLL, overlay/Start-Stop/notifikasi,
log/download log, OTA server, profil/swap, jadwal, keamanan, UI Kontrol.
Dasar: audit statis kode, unit test, dan bot.log asli HP James 2026-12-11.
Belum uji HP untuk rilis ini.

## Kritis (diperbaiki di v0.7.9)

1. **NEW tidak pernah sampai lobby/Gift Box.** Dari log HP: sesudah login,
   jeda loading 26–47 detik memakan budget popup 90 detik; lalu siklus
   centang don't-show (499,994) + tutup popup (1964,76) berputar sampai
   `POPUP_DISMISS_TIMEOUT`, akun diganti tanpa claim. Akar: budget popup
   dimulai sebelum loading selesai, dan flag checkbox di-reset sesudah tiap
   tap tutup sehingga checkbox popup yang sama ditekan lagi (toggle lepas).
   Perbaikan: budget loading 180 detik terpisah dari budget popup aktif
   120 detik (diperpanjang progres nyata), identitas popup
   (template+posisi+hash isi banner), checkbox sekali per popup, verifikasi
   popup hilang, tutup maks 3x lalu `POPUP_CLOSE_FAILED` dengan evidence di
   log state, boot 90 detik, lantai config agar bot-config OTA lama tidak
   menurunkan budget, dan penghapusan fallback full-frame per poll.
2. **Log lama tidak cukup untuk diagnosis jarak jauh.** Perbaikan: Download
   Log Keseluruhan (zip) berisi `applog.txt`, `script-log.txt`,
   `settings.txt`, `device.txt`, `templates.txt`, `summary.txt`,
   `errors.txt`, dan screenshot gagal terakhir bila ada
   (`screenshots/failure-<waktu>-<state>-<error>-<id>.png`, dicatat di
   settings.txt). Tanpa token/kredensial/isi profil; kunci settings berbau
   rahasia dibuang, error disanitasi.

## Tinggi

- **REROLL tanpa_tiket (dari log HP, ditunda kalibrasi).** Sesudah glow 7D
  dan buka Gift Box, yang cocok hanya `giftbox_header` (tutup), tidak ada
  `giftbox_accept_all`; tiket tidak terlihat di gacha, putaran berakhir
  `tanpa_tiket` sesudah 2x cek. Kesadaran 7D sudah mencegah lanjut diam-diam,
  tetapi penyebab tiket tidak masuk belum terbukti: Gift Box kosong, tombol
  Accept All abu-abu/tidak cocok template, atau claim 7D belum benar-benar
  memberi tiket. Butuh screenshot layar 7D + Gift Box dari HP; jangan tebak
  threshold.
- **GAME_BOOT_TIMEOUT pada sebagian profil** (log HP). Boot dinaikkan
  45→90 detik di v0.7.9; bila masih terjadi, device.txt + script-log akan
  menunjukkan apakah loading game memang >90 detik.
- **Detektor akun kuning belum terhubung** (sejak v0.7.1). Indikator tidak
  ditebak; butuh screenshot kuning/bukan dari HP.

## Sedang/rendah (dicatat, tidak dibangun sekarang)

- Jadwal memakai `setAndAllowWhileIdle`: run bisa bergeser saat Doze.
  Exact alarm butuh izin khusus; keputusan James.
- OTA: hash manifest berada di repo yang sama dengan APK; keamanan rilis
  bergantung akun GitHub. 2FA + token fine-grained bila repo di-privatekan.
- Service overlay `START_NOT_STICKY`: proses terbunuh = overlay tidak hidup
  sendiri (perilaku aman, disengaja).
- Template layar 7D/tiket terkunci belum ada di pack; pembeda status tiket
  mengandalkan badge/popup/OCR.
- UI Kontrol: baris Download Log Keseluruhan mengikuti pola settingRow yang
  ada (antislop scoped PASS, tanpa dekorasi baru).

## Yang sudah baik (terverifikasi audit)

- Root hanya lewat allowlist `RootCommand` + shell persisten Magisk;
  komponen non-launcher `exported=false`, `allowBackup=false`.
- OTA memverifikasi ukuran + SHA-256 config/template/APK terhadap manifest;
  token OTA terenkripsi Keystore.
- Start/Stop satu sumber state (`BotActivity`) lintas halaman, overlay,
  notifikasi, dan jadwal; Stop tercatat di log.
- Swap profil: stop game dulu, backup, verifikasi hash, rollback saat gagal.
- Log state terstruktur NEW/REROLL (tujuan, layar, pending, aksi, evidence).

## Saran fitur berikutnya (paling bernilai, butuh persetujuan/bahan)

1. Screenshot kalibrasi 7D (bisa claim/terkunci/sudah claim) + Gift Box
   berisi tiket → template status tiket yang pasti.
2. Screenshot indikator akun kuning/bukan → detektor kuning terhubung.
3. MID per hari (daftar tugas non-battle MON–FRI dari James) → mode MID jalan.
4. Checklist tugas per akun (Stage/PVP Friends-Public/dll) di atas model
   kesadaran yang sudah ada.
