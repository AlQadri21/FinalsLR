# QA Audit FinalsLR 0.7.1

Tanggal: 2026-12-09. Lingkup: UI/UX, bot NEW, bot REROLL, overlay, OTA,
root commands, profil/vault, jadwal, kalibrasi, izin, lifecycle, keamanan,
performa, kasus tepi. Audit statis kode + unit test; belum ada uji HP asli
untuk rilis ini.

## Temuan kritis

Tidak ditemukan temuan kritis baru di kode. Risiko terbesar tetap yang sudah
diketahui: klik/template/OCR/reset-backup belum teruji di HP asli.

## Temuan tinggi

1. **Detektor akun kuning belum terhubung.** `BotModePolicy`/`AccountLevelMark`
   (`domain/model/BotMode.kt`) tidak dipanggil dari jalur bot mana pun; mode
   NEW hanya memeriksa mode runnable. Dampak: akun kuning bisa ikut diproses
   tanpa klasifikasi. Status: **ditunda** — butuh screenshot indikator kuning
   dan bukan kuning dari HP James; menebak indikator dilarang.
2. **Error reroll tak terduga ditelan tanpa jejak.**
   `RerollEngine.kt` menangkap `Exception` menjadi `REROLL_FAILED` tanpa
   mencatat penyebab. Status: **diperbaiki** — dicatat ke log bot dengan
   stacktrace ringkas.
3. **Tidak ada log bot persisten untuk diagnosis.** Error hanya tampil sesaat
   di overlay/toast. Status: **diperbaiki** — `BotLog` file berputar
   `filesDir/bot-logs/bot.log` (512 KB, rotasi `bot.log.1`), tulis async,
   section LOG BOT (lihat/salin/bagikan/hapus) di menu Kontrol.
4. **Overlay tidak punya saklar ON/OFF**; tombol X mematikan layanan dan
   ikut menghentikan bot lewat teardown service. Status: **diperbaiki** —
   saklar Overlay ON/OFF tersimpan di menu Kontrol, OFF hanya menyembunyikan
   overlay (bot tetap jalan), tombol X menjadi OFF, Keluar Aplikasi terpisah
   dan menghentikan layanan overlay, status ON dipulihkan saat app dibuka.

## Temuan sedang

5. **Token bearer OTA plaintext** di SharedPreferences
   (`update/UpdateSettingsStore.kt`). Status: **diperbaiki** — terenkripsi
   Android Keystore AES-GCM, nilai lama dimigrasi.
6. **Menu Kontrol terpisah 4 tab fitur** (Overlay/Auto Bot/Jadwal/Kalibrasi),
   mode hanya bisa diganti lewat bot-config OTA. Status: **diperbaiki** —
   satu halaman scroll pola PGTools (MODE BOT → OVERLAY → AUTO BOT → JADWAL →
   KALIBRASI → LOG BOT), pilihan mode NEW/REROLL lokal mengalahkan OTA,
   MID/PROGRES tampil belum siap/fail-closed.
7. **MID/PROGRES belum siap.** Status: **ditunda** — daftar tugas MID per
   hari dan kalibrasi PROGRES menunggu bahan James; keduanya fail-closed.
8. **Jadwal memakai `setAndAllowWhileIdle`** (bukan exact alarm): jam jalan
   bisa bergeser saat Doze. Status: **ditunda/diterima** — menghindari izin
   exact alarm; catat bila James butuh tepat waktu.
9. **Service overlay `START_NOT_STICKY`**: proses dibunuh sistem = overlay
   dan bot overlay berhenti, tidak bangkit sendiri. Status: **ditunda** —
   perilaku aman (tidak jalan sendiri tanpa pengawasan); saklar ON tersimpan
   memulihkan overlay saat app dibuka lagi.
10. **OTA dari repo publik**: hash manifest dan APK berada di repo yang sama,
    keamanan bergantung akun GitHub. Status: **ditunda** — mitigasi 2FA;
    tanda tangan manifest adalah pekerjaan berikutnya bila diperlukan.

## Temuan rendah / sudah baik

- Root commands bertipe allowlist dengan pola regex path/koordinat; tidak ada
  shell bebas selain `su -t 0` persisten (`MagiskRootShell.kt`).
- OTA: path artefak menolak `..`/backslash, SHA-256 + ukuran diverifikasi
  sebelum commit/pasang, staging semua template sebelum ditulis, URL HTTP
  hanya localhost/LAN privat (`UpdateUrlValidator.kt`).
- `bot-config.json` OTA semua nilai dibatasi rentang aman (polling, timeout,
  confidence) di `RemoteBotConfig.kt`.
- Template store memvalidasi ID/profil dan canonical path
  (`TemplateRepository.kt`).
- Polling bot 180 ms dengan batas idle; capture/OCR hanya saat dibutuhkan
  state machine. Log bot async agar tidak memperlambat loop.
- Komponen Android selain launcher `exported=false`; izin overlay/notifikasi/
  baterai ditampilkan di tab Lainnya dengan status.
- Kasus tepi yang sudah ditangani: template tidak ketemu = gagal aman tanpa
  tap buta, OCR kosong reroll = tunggu frame berikutnya, jaringan error
  beruntun = cooldown, storage log berputar 512 KB.

## Rekomendasi berikutnya

1. Uji HP asli: NEW satu akun diawasi, lalu REROLL satu percobaan; kirim log
   bot dari menu Kontrol bila error.
2. Screenshot indikator kuning/bukan kuning + lobby/Mission/Gift Box untuk
   detektor akun kuning dan kalibrasi.
3. Daftar tugas MID per hari dari James.
4. Pertimbangkan tanda tangan manifest OTA dan exact alarm bila dibutuhkan.
