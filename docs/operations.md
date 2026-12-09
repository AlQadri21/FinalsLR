# FinalsLR Operations Guide

## 1. First-Time Device Setup

1. Install the APK (`app-debug.apk` or signed release APK) on the rooted Redmi Note 8 Pro (`begonia`).
2. Open **FinalsLR** (`SetupActivity`).
3. Grant **Magisk Superuser** access when prompted for `com.finals.lr` (or enable it in Magisk Manager → Superuser).
4. Tap **Izinkan tampilan overlay** (`SYSTEM_ALERT_WINDOW`).
5. Tap **Izinkan notifikasi** (`POST_NOTIFICATIONS` on Android 13).
6. Tap **Pengaturan optimasi baterai** and exempt FinalsLR so background/scheduled runs are not killed.

## 2. Importing Prepared Profiles

1. Tap **Pilih berkas profil siap pakai** and pick a `_LINE_COCOS_PREF_KEY.xml` file (start with a dummy fixture before real profiles).
2. Confirm the `ProfileId` and display name in the dialog. Contents are never shown or logged.
3. The app computes SHA-256, encrypts a copy into `files/profile-vault/<id>.vault` using Android Keystore, and records metadata in Room (`profiles` table).
4. Use **Kelola profil tersimpan** to inspect hashes, enable/disable profiles, or delete test profiles from the vault.

## 3. Calibration & Safe Dry-Run

1. Tap **Uji aman (tanpa membuka game)** to verify the state machine and runner pipeline with in-memory fakes (zero root commands, zero taps).
2. Tap **Kalibrasi template & alur tugas** (`CalibrationActivity`) to capture `1080x2340` templates and bind `DAILY_LOGIN`, `EVENTS`, or `MISSIONS` definitions with OCR confirmation text.

## 4. Mode Bot

Mode aktif tampil di **Kontrol → Auto Bot → Mode Bot** dan dipilih lewat
`mode` di `bot-config.json` (OTA):

- `NEW` — login harian + claim Gift Box dari antrean profil.
- `REROLL` — reroll akun guest baru memakai pack 2340x1080, tanpa antrean
  profil; target Izuku/Katsuki/Shoto di-backup ke `/sdcard/BackupLR/`.
  Hentikan kapan pun dengan tombol stop overlay.
- `MID` / `PROGRES` — belum siap; bot menolak jalan dengan kode error jelas
  sebelum menyentuh game (tidak diam-diam menjalankan mode lain).

## 5. Floating Controls & Daily Schedule

- Tap **Tampilkan kontrol mengambang** to start `FloatingOverlayService`:
  - `‹` / `›` switches the selected profile (blocked while a task is running).
  - `Restart` stops and relaunches `com.linecorp.LGRGS` (blocked while a task is running).
  - `Mulai` starts `DailyTaskRunner` for the selected profile.
  - `Hentikan` asks for confirmation if running, cancels the job, records `RUN_CANCELLED`, and triggers safe rollback if a profile was swapped.
- Use **Atur jam jadwal harian** to schedule daily runs via `AlarmManager` + `ScheduledTaskService`. Completed `(profileId, localDate, taskType)` keys are skipped automatically.

## 6. Logs, Failure Screenshots & Safe Shutdown

- View recent task runs and error codes under **Riwayat & log error**.
- When a failure occurs after profile swap, `SafeRecoveryManager` captures and stores a diagnostic PNG under app-private `files/failure-captures/`, stops the game, and restores the backed-up previous profile.
- Never force-kill `com.linecorp.LGRGS` manually during a swap; if an unexpected reboot occurs, `FileSwapJournal` recovers the unfinished swap on the next run.

## 7. Tanda Tangan APK Permanen

APK FinalsLR ditandatangani kunci permanen yang sama untuk semua rilis agar
update lewat server (OTA) selalu diterima Android tanpa uninstall. Keystore
berada **di luar repo** di `~/workspace/.finalslr-signing/finalslr.keystore`
(chmod 600) dan dikonfigurasi di `app/build.gradle.kts` (`signingConfigs.finalslr`,
fallback debug bawaan bila file tidak ada). Sertifikatnya sama dengan APK v0.7.1 dan seterusnya
(v0.7.0 sempat memakai kunci debug lama yang sudah tidak ada) (SHA-256
`fc6ec4d7851e2c7004adaf3a27d5dcb96d21a14e858451270f2f54cfbcbc4ca7`).

Kunci ini **tidak boleh diganti** (APK bertanda tangan lain akan ditolak
sebagai update) dan **tidak boleh diunggah/commit** ke repo atau dibagikan;
`.gitignore` menutup `*.keystore`/`*.jks`. Cadangkan file keystore secara
pribadi; bila hilang, update OTA berikutnya tidak bisa dipasang di atas
aplikasi yang ada.
