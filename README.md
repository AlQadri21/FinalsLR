# FinalsLR

Native Android APK (Kotlin) untuk mengelola profil LINE Rangers yang sudah
disiapkan pengguna di Redmi Note 8 Pro rooted (Android 13, `1080x2340` /
landscape `2340x1080`). Aplikasi menukar `_LINE_COCOS_PREF_KEY.xml` dengan
verifikasi SHA-256 dan rollback otomatis, menjalankan tugas harian
terkalibrasi lewat template matching OpenCV + OCR ML Kit, dan menyediakan
kontrol mengambang (overlay).

Versi saat ini: **0.7.1** (`versionCode 14`).

Semua fitur memakai satu profil layar device James: portrait **1080×2340**
dan landscape **2340×1080** (`DisplayProfiles`, aspek 13:6). Frame tangkapan
dengan aspek sama tetapi ukuran lain dinormalisasi ke ukuran itu sebelum
template matching, OCR, dan tap; frame aspek lain tidak diskalakan.

## Mode bot

| Mode | Isi | Status |
|---|---|---|
| `NEW` | Login harian + claim Gift Box, lalu selesai | **Siap** |
| `MID` | Tugas non-battle mengikuti hari server (MON–FRI), tanpa naik level | Belum siap — daftar tugas per hari belum diatur |
| `PROGRES` | Progres akun baru (tutorial, Special Quest, stage) | Belum siap — alur belum terkalibrasi |
| `REROLL` | Reroll akun baru mencari Izuku/Katsuki/Shoto (pack template+rules 2340x1080) | **Siap** — belum teruji di HP |

Menu **Kontrol** adalah satu halaman scroll pola PGTools (section
MODE BOT → OVERLAY → AUTO BOT → JADWAL → KALIBRASI, tanpa tab fitur terpisah).
Mode dipilih langsung di section **MODE BOT** (ketuk NEW/REROLL), tersimpan
lokal di aplikasi dan mengalahkan `mode` di `bot-config.json` (OTA); tanpa
pilihan lokal, mode OTA yang berlaku. `MID`/`PROGRES` ditolak aman (*fail-closed*) sebelum
game disentuh. `REROLL` menjalankan `RerollEngine` (bukan antrean profil):
reset sesi, jalankan rules pack berurutan prioritas, nilai layar TEAM dengan
OCR, backup akun target ke `/sdcard/BackupLR/<USER_GAME_ID>-<ranger>-<DD-MM>`,
atau ulangi sampai batas percobaan. Tombol stop overlay menghentikannya.

## Aturan keamanan

- **Reroll atas permintaan pemilik device:** mode `REROLL` membuat sesi guest
  baru di device James sendiri dan mem-backup pref akun target; isi file pref
  tidak pernah dicetak, di-commit, atau diunggah.
- **Tanpa tap buta:** aksi butuh template match di atas ambang confidence dan
  konfirmasi OCR; template tidak ketemu berarti berhenti, bukan menebak.
- **Root gateway fail-closed:** `RootCommand.kt` hanya menerima perintah
  bertipe yang masuk allowlist; tidak ada eksekusi shell bebas.
- **Brankas profil terenkripsi:** `ProfileVault.kt` mengenkripsi profil
  dengan Android Keystore (`AES/GCM/NoPadding`) dan tidak pernah mencatat
  isi XML mentah.
- **Akun kuning:** kebijakan `BotModePolicy` hanya mengizinkan akun kuning
  pada mode `NEW`; indikator level yang tidak terbaca berarti akun dilewati,
  bukan ditebak. Detektor indikatornya masih menunggu screenshot kalibrasi
  dari perangkat.

## Build & verifikasi

Butuh JDK 21 dan Android SDK Platform 35 + Build-Tools 35.0.0. Set
`ANDROID_HOME`, lalu:

```powershell
.\gradlew.bat test lint assembleDebug assembleRelease
```

Di Linux/macOS gunakan `./gradlew` dengan perintah yang sama.

Test instrumentasi di perangkat `begonia` yang terotorisasi:

```powershell
.\gradlew.bat connectedDebugAndroidTest
```

## Dokumentasi

- [SPEC.md](SPEC.md) — spesifikasi teknis dan keputusan desain.
- [PROGRESS.md](PROGRESS.md) — status implementasi dan riwayat perubahan.
- [docs/operations.md](docs/operations.md) — setup awal, impor profil,
  mode bot, kontrol mengambang, jadwal, dan pemulihan.
- [docs/device-calibration.md](docs/device-calibration.md) — inventaris
  perangkat `begonia` dan checklist kalibrasi UI.
- [server/README.md](server/README.md) — server update Rust (OTA bot pack
  dan APK).
