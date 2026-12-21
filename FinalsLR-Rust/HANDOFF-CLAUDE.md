# HANDOFF untuk Claude Pro — FinalsLR-Rust

Ditulis 2026-12-20 atas permintaan James (Muhammad Al Qadri, Makassar,
Asia/Makassar): push ke GitHub supaya Claude Pro-nya menyempurnakan
keseluruhan. Baca file ini pertama, lalu `README.md`, `CHANGELOG.md`,
`docs/ARSITEKTUR-REBUILD.md`, `docs/AUDIT-2026-12-20.md`,
`docs/PANDUAN-TES-HP.md`.

## Keadaan sekarang

- Versi: **1.0.10-rust, versionCode 15**, package berdampingan
  `com.finals.lr.rustshell`, tanda tangan permanen yang sama dengan
  aplikasi lama (sertifikat SHA-256 `fc6ec4d7…bc4ca7`).
- APK 1.090.067 byte, SHA-256
  `1d5657c72d2d5b2a0f8fe606bbbbd427b4a3423ee658ae55233ba80cd1313282`.
- Test host: core 136 unit + 2 replay lulus, bridge 5/5 lulus.
- **BELUM teruji di HP.** 1.0.7, 1.0.8, 1.0.9, 1.0.10 bertumpuk
  tanpa tes HP di antaranya. Run NEW HP terakhir yang ada lognya
  adalah versi sebelum 1.0.10: 4 selesai, gagal
  `GUEST_LOGIN_STUCK` + `POPUP_CLOSE_FAILED`, sisa claim manual 3,
  57 tidak diproses. REROLL penuh belum pernah jalan diawasi di HP.
  Jangan klaim HP-tested tanpa log/screenshot James.
- Aplikasi lama Kotlin v0.7.25 di root repo ini adalah cadangan dan
  patokan perilaku; jangan diubah/dihapus sebelum Rust terbukti di HP.
- OTA Rust menunjuk `server/rust-releases/` (terpisah dari OTA lama
  `server/releases/`). Paket server lokal ada, **belum publish**:
  file binary-nya belum di repo (lihat bagian binary di bawah).

## Arsitektur

- `src/` inti Rust murni: keputusan bot NEW/REROLL, Terms, popup,
  7D/Gift Box, vision NCC bertingkat top-K (tanpa OpenCV), OCR digit
  font game (tanpa ML Kit), log rapi tersensor fail-closed, swap
  profil, OTA verifikasi hash, cadangan terenkripsi, panel database
  akun, aturan cut pack (`cutpack_rules.rs`).
- `android-shell/` shell Android tipis Java + bridge Rust JNI:
  overlay + pemilih akun, jadwal AlarmManager/BootReceiver,
  notifikasi Stop, folder picker, root Magisk allowlist.
  Tanpa Gradle/AndroidX; build manual `android-shell/build-apk.sh`.
- `assets/templates/` template `.gray`/`.png` (binary, lihat bawah).
  Template `.gray` tertanam ke core saat build.
- `tests/replay.rs` replay kegagalan HP nyata. `tools/` generator
  template dan paket server.

## Build dan test

```bash
export PATH=$HOME/.cargo/bin:$PATH
cd FinalsLR-Rust
cargo test --release
cd android-shell/bridge && cargo test --release
../tests/batch/run.sh   # simulasi batch NEW, JDK saja
cd ../.. && android-shell/build-apk.sh
python3 tools/make_server_zip.py
```

Build APK butuh Android SDK + NDK r27d dan keystore permanen di luar
repo (`~/.finalslr-signing/` di mesin James/Muse; password tidak di
repo, jangan minta James menempelkannya di chat). Tanpa keystore itu
APK hasil build tidak bisa menimpa instalasi yang ada.

## Aturan tetap James (jangan dilanggar)

1. Isi file profil `.xml` / `_LINE_COCOS_PREF_KEY.xml` tidak pernah
   dibaca, dilog, atau dicommit. Itu kredensial akun.
2. Folder profil menerima `.xml` bernama apa pun; nama file = nama
   akun; swap memasangnya dengan nama yang game wajibkan, game
   berhenti terbukti dulu, backup + hash + rollback.
3. NEW dan REROLL terpisah penuh, satu bot jalan dalam satu waktu.
   Jadwal NEW tidak pernah memicu REROLL. MID/PROGRES terkunci
   sampai daftar tugas James ada.
4. 7D sudah bagus, jangan ubah perilakunya. GO tidak pernah ditekan
   di 7D. Gift Box kosong = sudah claim, selesai, jangan dibuka
   berulang; sisa sesudah claim = claim manual James.
5. Terms dan don't-show: sekali klik, settle 900 ms, verifikasi
   frame segar, retry hanya sesudah bukti belum tercentang.
   Overlay sembunyi selama Terms.
6. Dialog "Do you want to end the game?" hanya CANCEL, OK tidak
   pernah. Bot tidak boleh diam di layar apa pun dan tidak boleh
   ganti akun sebelum antrean popup habis + lobby/7D/Gift Box
   terbukti.
7. Banner gacha target tidak ditebak: konfirmasi manual James hari
   yang sama sampai pola pull/kata kunci/scroll diputuskan James.
8. Anti-loss REROLL: sesudah pull akun diarsip terbukti sebelum
   reset apa pun; OCR kosong = needs-review, tidak pernah zonk.
9. Fokus HP James saja: Redmi Note 8 Pro, 2340x1080 landscape.
   Emulator/CLI diparkir, jangan hidupkan tanpa James.
10. Tiap versi wajib entri CHANGELOG: fitur, perbaikan, belum
    teruji, status tes HP, status push/OTA. Tanda tangan sama.
11. Jangan tiru HaruBot. James sudah memutuskan tidak.
12. Log harus rapi dan dimengerti James (ala PGTools), rahasia
    tersensor fail-closed.

## Yang sudah ada di 1.0.10

NEW penuh (swap, Guest Login cooldown, Terms, popup antrean sampai
habis, lobby bukti gabungan, 7D dulu, Gift Box termasuk
Congratulations claim satuan dan guard FREE iklan, Catat maks 45
detik Level/Ruby/Tiket, jadwal), REROLL penuh (reset terkonfirmasi,
tutorial/stage 1, pull rubi lalu tiket, verifikasi COST, anti-loss,
TEAM needs-review), panel Database Akun (Nama File, Level, Ruby,
Tiket, Stamp Reward Earned dari popup attendance event, Terakhir
Login, ekspor CSV), overlay pemilih akun untuk login file tertentu,
inventaris CSV, cadangan terenkripsi, OTA hash + tolak downgrade.

## Masalah terbuka / belum terbukti

- Tes HP 1.0.10 belum jalan: NEW 2–3 akun diawasi, overlay pemilih
  akun, panel Database terisi, lalu REROLL 1 percobaan diawasi.
  Ini langkah berikutnya, bukan fitur baru.
- Stamp attendance baru teruji sintetis dari cut pack, belum popup
  attendance native di HP. OCR teks reward popup belum ada (record
  baru sumber + hash). Gacha tiket event belum jalur pull aktif.
- Detektor akun kuning belum aktif: butuh screenshot lobby kuning
  vs bukan kuning pada level sama dari James. Badge emas level 3
  bukan bukti kuning.
- Ditunda sadar (butuh bukti HP/keputusan): jurnal swap terputus
  penuh, deteksi frame basi, verifikasi COST rubi penuh, batas
  umur catch-up jadwal, retensi screenshot Review, template pack
  OTA eksternal (belum dimuat core), jam monotonic engine.
- Skor template REROLL belum terukur ulang di HP.

## Keputusan yang masih milik James

- Pola pull (tiket saja atau rubi juga) + kata kunci banner target
  + batas scroll banner. Satu keputusan membuka gacha event,
  pencarian banner OCR, verifikasi COST penuh.
- OCR TEAM otomatis (ukuran ML Kit) vs needs-review manual.
- Daftar tugas MID per hari; kalibrasi PROGRES.
- Pindah package menimpa aplikasi lama (hanya sesudah NEW+REROLL
  terbukti di HP) dan publish OTA `server/rust-releases/`.
- Screenshot native yang ditunggu: dialog unstable network asli,
  pull tiket/event + dialog COST, popup Rewards obtained, lobby
  kuning vs bukan kuning level sama.

## File binary yang belum di repo

Push dari Muse hanya teks UTF-8. Yang tertinggal dan harus
diunggah James lewat GitHub web (zip disiapkan terpisah):

- `FinalsLR-Rust/assets/templates/**` — 110 file `.png`/`.gray`.
  Tanpa ini clone repo tidak bisa build APK yang sama.
- `server/rust-releases/**` — paket OTA: `release.json`,
  `manifest.json`, `apk/latest.apk`, `templates/**`. Tanpa ini OTA
  Rust belum live.

Jangan commit: keystore/password, profil `.xml`, log HP, screenshot
akun, `target/`, `android-shell/build/`.

## Langkah penyempurnaan berikutnya (urutan dampak)

1. Minta James tes HP 1.0.10 + zip log; perbaiki dari bukti itu.
2. REROLL 1 percobaan diawasi (VPN, banner terkonfirmasi, akun
   aktif boleh hilang/sudah dibackup).
3. Keputusan pola pull/banner dari James, lalu tuntaskan gacha
   event + COST.
4. Publish OTA dan pindah package sesudah terbukti.
5. MID/OCR TEAM terakhir, sesudah fondasi terbukti.
