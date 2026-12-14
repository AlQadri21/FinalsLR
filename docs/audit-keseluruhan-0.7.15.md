# Audit keseluruhan FinalsLR v0.7.15

Versi: 0.7.15, versionCode 28, packVersion 17. Branch
`feat/reroll-external-swap-and-flow`. Tidak di-push, tidak di-merge.
Dokumen ini mencatat temuan audit, perbaikan aman yang diterapkan sekarang,
dan pekerjaan yang sengaja ditunda beserta urutan roadmapnya. Arah visual
tetap desain James; antislop hanya filter, bukan gaya yang dipaksakan.
Tidak ada skill terinstall bernama persis "UI UX Ultra Pro Master"; yang
dipakai adalah padanan nyata yang terinstall (daftar di bawah), dan
`antislop-pixel` tidak dipakai karena tidak ada referensi ukur yang disetujui.

## Skill per area

| Area | Skill yang dibaca/dipakai |
|---|---|
| Android native, lifecycle, target sentuh, safe area | `android-native-dev`, `mobile-app-designer` |
| Kotlin, coroutine, cancellation, state | `kotlin-pro` |
| Automation bot NEW/REROLL, kesadaran state | `automation-builder` |
| QA, simulasi layar, regresi | `senior-qa`, `testing-pro` |
| Diagnosis log/akar masalah | `debugging-pro` |
| Review kode, keamanan OTA/profil | `code-reviewer` |
| Refactor aman tanpa mengubah perilaku | `refactoring-pro` |
| UI/UX mobile, thumb zone, hierarki | `mobile-app-designer`, `figma-expert` (struktur/varian state, bukan redesign Figma) |
| Token warna/spacing/radius/tipografi | `design-systems`, `color-theory`, `typography-expert` |
| Filter UI/copy/kode | `antislop` mode `during`, `antislop-ui`, `antislop-layoutmobile`, `antislop-human`, `antislop-copywriting`, `antislop-code` |

## Temuan per severity dan status

### Critical

1. **Jadwal harian bisa menjalankan REROLL.** Bukti sebelum perbaikan:
   `AppContainer.createTaskWorker()` memakai `taskRunner`
   (`ModeRoutingTaskRunner`), yang memilih `RerollEngine` bila mode terpilih
   REROLL; `TaskWorker.runScheduledBatch()` tidak memeriksa mode.
   **Diperbaiki:** `createTaskWorker()` hanya memakai runner NEW, dan
   `TaskWorker` menolak batch mode bukan NEW dengan kode
   `SCHEDULED_MODE_NOT_NEW_<MODE>` sebelum runner disentuh. Test:
   `TaskWorkerTest.scheduledBatchRejectsRerollModeWithoutTouchingRunner`.

### High

2. **Overlay dan jadwal bisa jalan bersamaan.** Bukti: `BotActivity` hanya
   mencatat sumber berjalan, tidak ada gerbang eksklusif; overlay dan
   `ScheduledTaskService` sama-sama bisa start.
   **Diperbaiki:** `BotActivity.tryAcquire/release` atomik di bawah lock yang
   sama (tanpa menunggu, jadi tanpa deadlock). Jalur start overlay
   (Start, bot loop, REROLL, ganti profil, restart) dan batch jadwal wajib
   memegang gerbang; yang kalah ditolak `BOT_ALREADY_RUNNING`.
   Test: `BotActivityTest.tryAcquireIsExclusiveAcrossSourcesAndSameSource`,
   `TaskWorkerTest.scheduledBatchRejectsWhenOverlayBotAlreadyRunning`,
   `OverlayControllerTest.startRejectedWhileScheduledBotHoldsGate`.
3. **Impor profil sebagian gagal menghapus profil lama.** Bukti:
   `ProfileFolderSyncer.sync()` menghapus semua profil lama yang tidak ada di
   hasil impor selama minimal satu impor berhasil, walau folder lain gagal;
   `runCatching` juga menelan `CancellationException`.
   **Diperbaiki:** penghapusan stale hanya bila tidak ada kegagalan impor;
   `CancellationException` diteruskan. Test partial-failure dan cancellation
   di `ProfileFolderSyncTest`.
4. **OTA: token ikut redirect lintas host, downgrade pack, staging tak
   terbatas.** Bukti: `UrlConnectionUpdateHttpClient` memasang
   `Authorization` di setiap hop redirect; `syncBotPack()` tidak menolak
   `packVersion` lebih rendah; manifest bisa berisi template tanpa batas
   jumlah/total dan id duplikat.
   **Diperbaiki:** `OtaRedirectPolicy` hanya mengirim Authorization bila
   scheme+host sama dengan URL awal; redirect non-http/https ditolak;
   downgrade pack ditolak (re-sync versi sama tetap boleh); staging dibatasi
   256 template, total deklarasi 64 MiB, id unik per displayProfile, dicek
   sebelum unduhan. Test di `HybridOtaUpdaterTest`.
5. **REROLL abort/timeout sesudah tiket ditarik bisa membuang akun.**
   Bukti: cabang `Aborted/TimedOut` langsung lanjut percobaan berikutnya
   yang me-reset sesi; `isResumableAbort` default `true` untuk alasan tak
   dikenal; `gachaDone` tidak ikut carried state.
   **Diperbaiki:** carried state membawa `tiketDitarik` dan `gachaDone`;
   abort/timeout sesudah pull wajib arsip `needs-review` lalu berhenti
   `REROLL_NEEDS_REVIEW` sebelum reset apa pun; alasan abort tak dikenal
   tidak resumable (allowlist eksplisit). Test kebijakan dan simulasi
   timeout sesudah pull di `RerollEngineTest`.
6. **7D NEW menekan attendance tanpa bukti panel.** Bukti: cabang
   attendance/glow di `claimSevenDayTicket()` tidak mensyaratkan tombol X
   panel; status `SUDAH_DI_CLAIM` bisa lahir hanya dari tap klaim atau
   kembali ke lobby.
   **Diperbaiki:** tap attendance/glow hanya bila close X usable (panel
   terbukti); status sudah-claim hanya dari rewards, OCR, atau panel dikenal
   tanpa claimable selama 2 poll. Simulasi sah diperbarui agar frame glow
   menyertakan X panel. Test baru glow tanpa panel tidak pernah ditekan di
   `LineRangersAutoBotTest`.
7. **OCR satu elemen ragu membatalkan seluruh teks; bitmap bisa di-recycle
   saat task ML Kit masih jalan.** Bukti: `MlKitOcrEngine` mengembalikan
   `AMBIGUOUS` dengan `text=null` bila ada elemen confidence rendah, tanpa
   timeout, dan `finally` me-recycle bitmap crop walau coroutine dibatalkan.
   **Diperbaiki:** teks penuh tetap dikembalikan dengan status `AMBIGUOUS`
   dan kandidat elemen ragu (`ocrResultFromElements`); proses dibatasi
   timeout 5 detik; bitmap crop hanya di-recycle dari complete-listener task.
   Test di `OcrContractTest`.

### Medium (ditunda, lihat roadmap)

8. Gerbang akun kuning mati: `BotModePolicy.evaluate()` dan
   `AccountLevelMark` di `domain/model/BotMode.kt` tidak dipanggil jalur bot
   mana pun; detektor indikator belum ada. Butuh screenshot kalibrasi HP.
9. Gift Box satu frame, popup+lobby, judge kartu pertama: keputusan masih
   bisa lahir dari satu frame/kartu; perlu konfirmasi multi-frame terukur di HP.
10. Scheduler boot/doze/retry: `DailyScheduler`/`ScheduleAlarm` belum
    membuktikan perilaku sesudah reboot, doze, dan retry gagal.
11. Vision cache race dan alpha-mask: `TemplateMatcher` belum mendukung
    alpha-mask; cache template bersama perlu audit konkurensi.
12. Backup eksternal plaintext, manifest OTA belum ditandatangani, vault
    tanpa AAD terikat konteks, journal swap malformed, root cancellation:
    semuanya butuh desain format/kompatibilitas, bukan tambalan cepat.
13. Room: entitas mati, FK, dan `enabled` yang ter-reset saat upsert;
    migrasi attempt belum ada. Butuh migrasi teruji dengan data lama.
14. Lifecycle `runCatching` yang menelan cancellation di jalur lain,
    signing fallback, test HTTP/contract server, capture sekitar 10 MB/poll:
    perlu audit jalur satu-satu dan pengukuran HP.

### Low / dokumentasi

15. README menyebut versi lama 0.7.2. **Diperbaiki** ke 0.7.15/code28/pack17
    dan catatan jadwal NEW-only. PROGRESS.md historis tidak ditulis ulang.
16. Tidak ada CI. **Diperbaiki:** `.github/workflows/ci.yml` menjalankan
    test + lint + assembleDebug (tanpa secret signing) dan `cargo test`.

## UI/UX Kontrol dan overlay

Permukaan yang diaudit: halaman Kontrol/Profil/Lainnya di
`ui/setup/SetupActivity.kt`, komponen `ui/common/UiKit.kt`, overlay
`ui/overlay/FloatingOverlayService.kt`, layout `res/layout/overlay_*.xml`,
token `res/values/colors.xml` dan `res/values/dimens.xml`. Ini audit dan
perbaikan aman, bukan redesign.

### Hierarki satu tugas utama

- Kontrol adalah satu halaman scroll berurutan MODE BOT, OVERLAY, AUTO BOT,
  JADWAL, KALIBRASI, LOG BOT (`SetupActivity.renderKontrolTab`). Urutannya
  masuk akal, tetapi semua section tampil setara; tugas utama (nyalakan
  overlay/bot) tidak lebih menonjol dari kalibrasi/log. Ditunda ke roadmap
  redesign: satu aksi utama di thumb zone, section sekunder dilipat.
- Overlay sudah punya hierarki lebih jelas: header status, profil, aksi
  utama (Pakai/Bot), utilitas (Restart/Setup). Dipertahankan.

### Thumb zone dan target sentuh min 48dp

- Temuan: tombol close/minimize overlay 34dp, nav profil 40dp, baris aksi
  overlay 44dp dan 36dp, mini pill 40dp, tombol tengah Kontrol 44dp,
  tombol UiKit 46dp, token `dock_button` 42dp dan `nav_button` 44dp,
  layout panel close 36dp dan tombol 44dp. Token `touch_min` sebenarnya
  sudah 48dp, jadi ini drift implementasi dari token sendiri.
- **Diperbaiki sekarang:** semua target di atas dinaikkan ke 48dp tanpa
  mengubah glyph/ikon (padding ikon nav disesuaikan). Baris setting sudah
  min 52dp. Sisa risiko: panel overlay bertambah tinggi; perlu cek visual HP
  landscape agar tidak menutupi area game penting.

### Safe area / notch

- Portrait 1080x2340 dan landscape 2340x1080: `UiKit.applySafeInsets`
  sudah memakai system bars + display cutout semua sisi.
- Temuan: top/bottom bar `SetupActivity` hanya mengambil inset atas/bawah,
  mengabaikan cutout kiri/kanan saat landscape.
- **Diperbaiki sekarang:** kedua bar kini menambahkan inset kiri/kanan
  cutout. Overlay adalah window mengambang yang bisa digeser dan di-clamp
  ke layar; perilaku notch overlay tetap perlu verifikasi HP.

### State kosong/loading/error/disabled/aktif/selesai/gagal

- Kosong: profil kosong, jadwal belum diatur, log kosong, dan riwayat
  kosong sudah punya copy spesifik di `SetupActivity`.
- Aktif/selesai/gagal: badge overlay memakai label fase teks (bukan hanya
  warna) plus langkah progres; notifikasi menyebut Bot ON/proses aktif;
  error overlay diterjemahkan ke copy manusiawi di `readableError`, dengan
  kode mentah hanya untuk kode tak dikenal.
- Loading: readiness pill mulai dari "CEK…" dan update OTA memakai toast
  proses; belum ada skeleton/progress determinate untuk sinkronisasi pack.
  Ditunda: state loading inline yang tidak hilang seperti toast.
- Disabled: baris nonaktif memakai alpha 0.42 di `UiKit.settingRow`;
  alpha serendah itu menurunkan kontras efektif di bawah AA. Ditunda:
  token disabled khusus yang tetap terbaca, bukan alpha global.
- Error terpotong: subtitle setting dibatasi 2 baris ellipsize; pesan error
  panjang dari server bisa terpotong di toast. Ditunda: permukaan error
  persisten di halaman, bukan toast saja.

### Status bot terbaca sekilas, tidak hanya warna

- Badge fase + teks status + elapsed + label tombol Bot ON/OFF sudah
  memberi kanal teks. Mini pill memakai titik warna plus label teks.
- Temuan: label tombol tengah "Start" padahal aksinya menampilkan overlay,
  bukan memulai bot. **Diperbaiki:** label menjadi "Overlay" (content
  description ikut), "Stop" tetap saat bot jalan.
- Semantik: `UiKit.settingRow` kini satu node accessibility gabungan
  judul+subtitle+trailing; chevron dan anak teks tidak dibaca terpisah.

### Kontras WCAG AA terhitung

- `text_tertiary` lama `#64748B`: 3.48:1 di `ink_850` (#1B1F24), gagal AA
  untuk teks normal.
- **Diperbaiki:** `#8496B0` menghasilkan 5.50:1 di ink_850, 6.12:1 di
  ink_900 (#121417), 4.92:1 di ink_700 (#232830). Tetap lebih redup dari
  `text_secondary` #94A3B8 (6.46:1 di ink_850) sehingga hierarki terjaga.
- Catatan: teks di atas permukaan alpha (surface_1/2/3, card_bg) dan state
  disabled alpha belum terhitung penuh; masuk roadmap audit token.

### Token warna/spacing/radius/tipografi

- Token warna dua tier di `colors.xml`, spacing 4dp di `dimens.xml`,
  radius 8/12/16/20/999, skala font 10-20sp. Drift yang ditemukan:
  banyak ukuran teks dan radius ditulis literal di Kotlin (11.5sp, 13.5sp,
  radius 10) di luar token; `dock_button`/`nav_button` di bawah touch_min.
- **Diperbaiki sekarang:** token touch dinaikkan ke 48dp dan warna tertiary
  diperbaiki di sumber token, bukan di pemanggil.
- Ditunda: konsolidasi literal ke token dan dokumentasi varian komponen
  (default/aktif/disabled/error/loading) ala design-systems/figma-expert,
  tanpa mengubah arah visual James.

### Copy spesifik dan manusiawi

- Copy status/error umumnya spesifik ("Belum ada profil di brankas",
  "Aktifkan izin overlay terlebih dahulu"). Label "Start" yang menyesatkan
  sudah diganti "Overlay". Tidak ada kontrol mati yang ditemukan di jalur
  Kontrol/overlay yang diaudit; mode MID/PROGRES tampil "Belum siap" dan
  ditolak fail-closed, bukan tombol palsu.

### Motion dan performa render

- Overlay tidak me-render ulang state yang sama
  (`renderOverlayState` membandingkan `lastRenderedState`), sesuai perbaikan
  kedip sebelumnya. Tidak ada animasi dekoratif baru ditambahkan.
- Dampak capture/matching: overlay yang menutupi area capture memaksa
  penyembunyian sesaat; capture frame besar tiap poll adalah biaya dominan,
  bukan render UI. Pengukuran performa capture/matching di HP masuk roadmap;
  menaikkan target sentuh tidak menambah redraw.

### Perbaikan UI aman sekarang vs redesign roadmap

- Sekarang: kontras tertiary AA, target sentuh 48dp, semantik settingRow,
  label Overlay, safe-area kiri/kanan.
- Roadmap redesign (butuh keputusan James + cek HP): hierarki satu aksi
  utama Kontrol, lipat section sekunder, state loading/error persisten,
  token disabled tanpa alpha, konsolidasi literal ke token, audit kontras
  permukaan alpha, varian komponen terdokumentasi.

### Delivery Gate antislop (scoped)

- R-03 PASS: target sentuh yang disentuh kini min 48dp; tidak ada layout
  baru yang bisa overflow.
- R-25 PASS: text_tertiary 5.50:1 di ink_850 (terhitung di atas).
- R-26 PASS: tidak ada kontrol baru; label Overlay sesuai aksi nyata.
- R-27 PASS scoped: state kosong/error yang ada dipertahankan; kekurangan
  loading persisten dicatat sebagai roadmap, bukan disembunyikan.
- R-02/R-15/R-16/R-36/R-38 PASS scoped: copy yang diubah hanya label
  "Overlay" dan deskripsinya, spesifik dan tanpa klaim baru.
- R-35: verifikasi build/test ada di bagian Verifikasi dokumen ini; klik
  visual di HP belum dilakukan dan dinyatakan apa adanya.
- Untouched blocks (di luar edit ini): liveliness/redesign tidak disentuh,
  arah visual tetap desain James.

## Ditunda dan roadmap berurutan

1. Gerbang kuning detektor: screenshot kalibrasi HP, detektor indikator,
   pasang `BotModePolicy` di jalur NEW/REROLL/jadwal, test kuning/bukan/
   tidak dikenal.
2. Konfirmasi multi-frame Gift Box/popup/lobby dan judge kartu, dari log HP.
3. Scheduler boot/doze/retry dengan bukti perangkat.
4. Room migrasi attempt + entitas mati/FK/enabled, test migrasi data lama.
5. Refactor modul/god-file (`RerollEngine`, `LineRangersAutoBot`,
   `SetupActivity`, `FloatingOverlayService`) sesudah perilaku terkunci test.
6. Manifest OTA ditandatangani dan test HTTP/contract server.
7. Backup eksternal terenkripsi dan vault AAD, journal malformed recovery.
8. Alpha-mask template matching dan audit cache vision.
9. Capture performa: ukur biaya poll, kurangi frame/area tanpa mengorbankan
   bukti template.
10. MID/PROGRES: daftar tugas per hari dan kalibrasi alur sebelum runnable.
11. UI redesign roadmap di bagian UI/UX, sesudah cek visual HP v0.7.15.

## Verifikasi

- Perintah: `gradle test lint assembleRelease --offline --no-daemon` dengan
  JDK 21 dan Android SDK lokal. Hasil: BUILD SUCCESSFUL.
- Unit test: 277/277 lulus di Debug dan 277/277 di Release (0 gagal,
  0 error, 0 skip). Lint lulus.
- APK: `FinalsLR-v0.7.15-audit-fix.apk` dan `server/releases/apk/latest.apk`
  identik, SHA-256
  `0962726d080ea8bc4231a2dca69eac91e1b15158a7881425429b24880fccda0f`.
- Manifest regen `server/make-manifest.py`: packVersion 17, 57 template,
  APK versionCode 28 / 0.7.15; hash APK di manifest sama dengan APK di atas
  dan semua hash template cocok dengan file di `server/releases`.
- Zip server berisi `server/releases` (67 entri); APK di dalam zip hash-nya
  sama, manifest di dalam zip packVersion 17.
- Tanda tangan APK: cert SHA-256 `fc6ec4d7…ca7`, sama dengan rilis
  sebelumnya.
- Belum teruji di HP: perilaku overlay 48dp, 7D panel, jadwal, dan REROLL
  needs-review perlu uji perangkat James sebelum OTA dianggap live.
  CI baru belum pernah jalan di GitHub (tidak di-push).
