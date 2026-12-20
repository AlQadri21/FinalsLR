# FinalsLR-Rust

Rebuild total FinalsLR: inti Rust ringan + shell Android tipis.
Fokus HP 2340x1080. Aplikasi lama v0.7.25 tetap cadangan dan
tidak diubah; package berdampingan `com.finals.lr.rustshell`,
tanda tangan permanen yang sama. Dipush ke repo ini atas
permintaan James 2026-12-20; template binary dan paket OTA
menyusul lewat unggahan web (lihat HANDOFF-CLAUDE.md).

Versi sekarang: **1.0.10-rust (versionCode 15)**. Serah terima
untuk penyempurnaan berikutnya di `HANDOFF-CLAUDE.md` (baca itu
dulu). Detail di `CHANGELOG.md` dan `docs/AUDIT-2026-12-20.md`.
Belum teruji di HP; gerbang tes
urut aman di `docs/PANDUAN-TES-HP.md`. Arsitektur di
`docs/ARSITEKTUR-REBUILD.md`.

## Yang sudah tertanam

- NEW penuh: swap profil `.xml` bernama bebas, Guest Login,
  Terms sekali klik + verifikasi 900 ms (overlay hilang selama
  Terms), popup + don't-show sekali per popup terverifikasi,
  lobby bukti gabungan, 7D dulu, Gift Box kosong = selesai,
  sisa claim manual, catat Level/Ruby/Tiket dari menu gacha
  lalu Back tanpa pull, jadwal NEW AlarmManager/BootReceiver
  (jadwal tidak pernah menjalankan REROLL).
- REROLL penuh: reset sesi terkonfirmasi, tutorial/stage 1,
  7D, Gift Box, pull rubi multi/satuan dulu baru tiket,
  anti-loss sesudah pull (arsip terbukti sebelum reset),
  TEAM needs-review terarsip karena OCR TEAM belum tersedia,
  banner target wajib konfirmasi manual James hari yang sama.
- NEW dan REROLL terpisah, satu bot jalan dalam satu waktu.
  MID/PROGRES terkunci.
- UI Kontrol/Setting NEW/Setting REROLL/Log/Lainnya
  Dark-Slate, overlay + Stop, log rapi tersensor fail-closed,
  inventaris CSV persisten per attempt, cadangan
  profil+pengaturan terenkripsi berpassword (impor allowlist),
  OTA GitHub terverifikasi hash + tolak downgrade di
  `server/rust-releases/` (terpisah dari OTA aplikasi lama).
- Tanpa OpenCV, tanpa ML Kit. Template `.gray` tertanam di
  core; vision NCC bertingkat top-K.

Aturan tetap: isi file profil `.xml` tidak pernah
dibaca/dilog/dicommit, folder profil menerima `.xml` bernama
apa pun, 7D jangan diubah aturannya, Gift Box kosong selesai,
Terms/don't-show sekali klik + verifikasi 900 ms.

Lubang jujur: OCR TEAM belum tersedia (hasil pull selalu
needs-review terarsip + screenshot TEAM), banner target gacha
butuh konfirmasi manual, lobby kuning level sama belum
terkalibrasi, skor template REROLL belum terukur ulang di HP.

## Build dan uji

```bash
export PATH=$HOME/.cargo/bin:$PATH
cd ~/workspace/FinalsLR-Rust
cargo test --release
cd android-shell/bridge && cargo test --release
cd ~/workspace/FinalsLR-Rust
android-shell/build-apk.sh
python3 tools/make_server_zip.py
```

Syarat build APK: NDK r27d di
`~/workspace/android-sdk/ndk/27.3.13750724`, SDK build-tools
35.0.0 + platform android-35, JDK 21, cargo. Versi APK satu
sumber di `android-shell/app/AndroidManifest.xml`;
`build-apk.sh` membacanya, tidak hardcode terpisah.

Hasil: `~/workspace/your_files/FinalsLR-Rust-shell.apk` dan
`~/workspace/your_files/FinalsLR-Rust-server.zip` (lokal,
belum dipublish). Isi folder `rust-releases/` dari zip hanya
diupload ke `server/rust-releases/` repo GitHub bila James
menyetujui. Riwayat versi di `CHANGELOG.md`.
