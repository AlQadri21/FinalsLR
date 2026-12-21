# FinalsLR Progress

## Current status

**Versi aktif: FinalsLR-Rust `1.0.26-rust` / versionCode 31** (riwayat di `FinalsLR-Rust/CHANGELOG.md`; blok v0.7.x di bawah = aplikasi Kotlin lama). Perbaikan kebocoran alur NEW: mesin A1-A16, batch B1-B15, bukti di `FinalsLR-Rust/docs/AUDIT-2026-12-21-KEBOCORAN.md`. Belum uji HP, APK belum dibuild, belum merge, tidak ada OTA.

**Version:** `v0.7.24` / `versionCode 37`, packVersion 26 (branch `feat/reroll-external-swap-and-flow`; belum push/merge, OTA lokal saja; menunggu uji HP)
**v0.7.24:** perbaikan audit penuh fokus HP 2340x1080 (emulator/CLI ditinggalkan): NEW hanya akun dicentang urut centang + skipDoneToday ditaati, jadwal memaksa NEW + BOOT_COMPLETED/reschedule, Mulai REROLL benar-benar jalan + konfirmasi reset, label overlay menyebut mode, setting REROLL per-run semua dikabelkan + target satu sumber, Terms REROLL disiplin NEW, don't-show tracker, TEAM semua kandidat, backup screenshot needs-review + stop game + hash (plaintext /sdcard/BackupLR dicatat risikonya), overlay anti-kedip REROLL, VPN wajib UP + cek berkala, root HP berhenti di su -t 0 (fallback hanya emulator), status hub/overlay nyata, signing release gagal keras tanpa keystore, OTA anti-downgrade/Success/token HTTPS, swap mutex/journal/prune, log redact semua entri, UI mediums, CI versi+androidTest compile, latest.apk root basi dihapus. Detektor kuning tidak ditebak (butuh screenshot lobby kuning vs bukan kuning). Test 358/358 Debug+Release, lint/build lulus, tanda tangan sama fc6ec4d7…ca7, hash APK `3c818443…`. Belum uji HP, belum push/merge, OTA lokal saja.
**v0.7.23:** root emulator MuMu (root On di Developer options, tanpa popup, status tetap Perlu Izin): sesi root dicoba berurutan `su -t 0` (Magisk HP, persis seperti sebelumnya, selalu pertama) → `su` polos → `su 0`, tiap sesi baru dibuktikan probe `id` uid=0 sebelum perintah asli; fallback hanya bila sesi terbukti tidak bekerja (gagal start/EOF sebelum sentinel/shell bukan root), penolakan izin eksplisit dan probe timeout tidak di-fallback; log `root-jalur aktif=magisk-global` / `aktif=su-polos fallback-dari=... alasan=flag-tidak-dikenal` / `ditolak=... alasan=izin-ditolak tanpa-fallback`; baris Pengaturan "Root (Magisk/Emulator)" mengetuk = cek root ulang (tutup sesi lama bila bot tidak jalan), status Aktif dari jalur mana pun, subjudul jalur aktif. Perintah root lain (screencap/input/am/pm/dumpsys/path /data/user/0) standar Android, tidak diubah. Profil HP 2340x1080 tidak berubah. Test 351/351 Debug+Release (6 baru), lint/build lulus, tanda tangan sama, hash APK `8c134157…`. Belum uji MuMu/HP, belum push/merge, OTA lokal saja.
**v0.7.22:** profil emulator laptop James 720x1280/1280x720 240dpi sebagai tambahan murni: frame emulator terdeteksi otomatis lalu di-stretch ke kanvas kanonik HP 2340x1080/1080x2340 (template/ROI/geometri/logika lama apa adanya), tap/swipe dipetakan balik ke koordinat emulator termasuk Terms portrait, region oklusi overlay dipetakan ke kanonik, log `profil-layar aktif` + `tap-emulator` + `error-emulator`, screenshot error dari frame perangkat asli (emulator 720p apa adanya, HP identik) masuk zip log. Profil HP default identity persis v0.7.21, dikunci test regresi. Skor sintetis roundtrip screenshot HP: tutup_popup 0,999, home_7d 0,978, giftbox_header 0,999, accept_all 0,998, rewards 0,997, glow 0,987, popup_ok 0,893 (batas atas; layout 16:9 asli belum terkalibrasi, perlu screenshot emulator lobby/Terms/7D/Gift Box). Panduan `docs/emulator-720p.md`, script `tools/measure_emulator_720p.py`. APK tetap arm64-v8a (emulator perlu translasi ARM). Belum uji emulator/HP, belum push/merge, OTA lokal saja.
**v0.7.21:** dua laporan James 2026-12-13 dalam satu versi. (1) Overlay NEW menghalangi Terms: dulu hanya disembunyikan sesaat saat tap lalu muncul lagi selama settle/capture; kini `OverlayVisibilityGate.acquireHidden/releaseHidden` menahan overlay hilang sepanjang sesi Terms seperti `PassiveTermsWatcher`, muncul lagi sesudah 2 poll tanpa Terms atau run berakhir (`finally`), log `terms-overlay-sembunyi/muncul`, tanpa regresi anti-kedip. (2) Audit NEW/Gift Box keluar-masuk di lobby: X pada Gift Box terbuka (header 0.976, accept_all 0.399 log HP 06:17) dulu dianggap popup sehingga tutup->buka lagi 3x lalu `GIFTBOX_OPEN_TIMEOUT`; kini kosong (header terbuka Accept All tidak ada 2 poll/abu/OCR 0/200) = sudah di-claim = `EMPTY_NO_PENDING` terminal sekali jalan, sisa isi sesudah Accept All + OK = `LEFTOVER_MANUAL_CLAIM` dicatat `giftbox-sisa-claim-manual` untuk claim manual lalu lanjut, buka ulang hanya popup penghalang saat header tidak terbuka maks 2x lalu `GIFTBOX_POPUP_BLOCKED`. Audit loop lain: login/Terms/popup/7D/Gift Box semua tap+deadline terbatas; 7D tidak diubah. Test 339/339 Debug+Release (5 baru), lint lulus, build sukses, tanda tangan sama (`fc6ec4d7…ca7`), hash APK `3619176b…`. Belum uji HP, belum push/merge, OTA lokal saja.
**v0.7.20:** perbaikan Terms of Use NEW (log HP 2026-12-12 06:15: checkbox ditekan berulang, Agree 4x tanpa hasil): satu tap per checkbox lalu verifikasi tercentang dari frame segar sebelum tap berikut/Agree; satu pengamatan "belum tercentang" dianggap basi (`VERIFY_WAIT`), tap ulang hanya sesudah dua pengamatan segar, maks 2 tap per checkbox lalu `TERMS_CHECKBOX_NOT_VERIFIED`; Agree maks 2 tap lalu `TERMS_AGREE_NOT_CONFIRMED`; scroll tidak menghapus riwayat centang; settle 900ms (lantai 600ms, langit 2.000ms — config OTA lama 150ms tidak bisa lagi mempercepat); `termsCheckboxKey` stabil dipakai bot utama + `PassiveTermsWatcher` (watcher kini juga mencatat log keputusan, sebelumnya mengetuk tanpa log); setiap aksi Terms dicatat di BotLog (`terms-centang`, `terms-terverifikasi-tercentang`, `terms-agree`, `terms-gagal`). Test 334/334 Debug+Release (4 baru/diperbarui), lint 0 error, build lulus, tanda tangan sama (`fc6ec4d7…ca7`), hash APK `e1df68da…`. v0.7.19 adalah versi log rapi agen lain. Gift Box `GIFTBOX_OPEN_TIMEOUT` belum diperbaiki di versi ini. Belum uji HP, belum push/merge, OTA lokal saja.
**v0.7.19:** log rapi mudah dibaca manusia (ReadableLog.kt pure: `Login | Tekan Guest Login | OK | login_guest 0.82`, summary `Ringkasan NEW | Selesai: ... | Gagal: gift-box (GIFTBOX_OPEN_TIMEOUT)`, heartbeat digabung `06:15:28–06:16:09 NEW | Popup | Menunggu | idle 30x`, `log-rapi.txt` di Download Log Keseluruhan, baris rahasia disensor `<rahasia>`); `StateLog.format` lama tidak berubah, evt ringkas menempel di belakang format rapi; logika bot tidak berubah, perbaikan Terms ditunda ke v0.7.20. Test 334/334 Debug+Release (17 baru: ReadableLogTest 14 + LogExportTest 3; 4 test Terms sempat gagal flaky pada satu run lalu lolos). TIDAK ada APK v0.7.19 terpisah (build code32 dibatalkan karena tree sudah memuat kode Terms v0.7.20) — log rapi ini dikirim dalam APK v0.7.20 code33, hash `e1df68da…`, tanda tangan `fc6ec4d7…ca7`. Belum uji HP, belum push/merge.
**v0.7.18:** pemisahan NEW/REROLL sebagai dua fitur berdiri sendiri (design arah A yang disetujui James): `NewConfig`/`RerollFeatureConfig` tersimpan lokal (`new_config`/`reroll_config`, migrasi aman dari nilai lama), hub Kontrol dua kartu dengan Start/Stop per fitur, run gate `overlay-new`/`overlay-reroll`/`jadwal-new` (fitur lain ditolak dengan alasan tertulis), log terpisah per fitur (`new-log.txt`/`reroll-log.txt` di Download Log Keseluruhan), overlay per fitur (stage, akun/attempt, target, claim 7D/Gift Box), toggle claim 7D/Gift Box ditaati bot, REROLL manual saja (jadwal tetap NEW-only), MID/PROGRES tetap terkunci fail-closed. Test 314/314 Debug+Release (29 baru), lint/build lulus, tanda tangan sama (`fc6ec4d7…ca7`), hash APK `f0fbfe79…`. Belum uji HP, belum push/merge, OTA lokal saja. Catatan lingkungan: Gradle di VM ini butuh `-Djava.net.preferIPv4Stack=true` (launcher + daemon + test worker via `_JAVA_OPTIONS`).
**v0.7.17:** audit ulang UI/UX dengan UI UX Pro Max (kelewat di v0.7.15) di docs/audit-uiux-pro-max-0.7.17.md: jarak tombol header overlay 8dp, default icon button 48dp, dialog target reroll error inline dan tetap terbuka; kontras terhitung semua AA. Belum uji HP/push/merge.
**v0.7.16:** target reroll bisa diganti di aplikasi (Kontrol > TARGET REROLL: tambah/ubah/hapus/reset bawaan pack), tersimpan lokal `finalslr_local` terpisah dari bot-config/pack OTA sehingga bertahan sesudah update; bawaan awal izuku/katsuki/shoto dari pack. Engine memakai daftar lokal untuk vonis kartu pertama (normalisasi huruf/spasi/tanda baca, ejaan pengguna dipertahankan), nama folder backup dari nama target yang cocok (sanitasi), log mencatat target aktif, daftar kosong menolak run `REROLL_TARGET_EMPTY` sebelum reset. Entri CHANGELOG.md wajib sesuai aturan James. Test 285/285 Debug+Release, lint/build lulus, tanda tangan sama (`fc6ec4d7…ca7`), hash APK `bb3d600f…`. Belum uji HP, belum push/merge, OTA lokal saja.
**v0.7.15:** perbaikan audit keseluruhan di `docs/audit-keseluruhan-0.7.15.md`. Jadwal harian NEW-only + gerbang jalan tunggal overlay/jadwal, impor profil sebagian gagal tidak menghapus profil lama, OTA anti-downgrade/batas staging/token redirect, OCR teks tetap kembali saat elemen ragu, REROLL abort/timeout sesudah pull arsip needs-review, 7D tap hanya panel terbukti, UI kontras AA/target 48dp/label Overlay/semantik, CI tanpa secret signing. Test 277/277 Debug+Release, lint/build lulus, tanda tangan sama (`fc6ec4d7…ca7`), hash APK `0962726d…`. Belum uji HP, belum push/merge.
**v0.7.14:** audit dokumen rekomendasi arsitektur James (basis v0.7.12) terhadap kode v0.7.13, tabel di `docs/audit-rekomendasi-arsitektur-0.7.14.md`. Diterapkan celah paling bernilai: kontrak transisi tunggal `BotContract` (from->to+evidence), Gift Box state eksplisit EMPTY_NO_PENDING/PENDING/CONFIRM_DIALOG/CLAIMED_VERIFIED (ambigu `GIFTBOX_NEEDS_REVIEW`), REROLL OCR belum terbaca = UNKNOWN_NEEDS_REVIEW quarantine arsip `needs-review` + berhenti tanpa reset. Ditunda: migrasi Room attempt + refactor enam modul. Test 263/263 Debug+Release, lint/build lulus, tanda tangan sama, hash APK `a491b1f8…`.
**v0.7.13:** dari screenshot James: panel 7D dibedakan NEW PLAYERS (Attendance Day, scan warna 7 slot tiket, biru jenuh = claimable ditekan, GO tidak ditekan) vs COMEBACK PLAYERS (Login streak, template `comeback_get_yellow` dari crop ELERGames, GET kuning misi selesai ditekan). Akar lama: ROI glow x700-1200 tidak mencakup slot Day3+ dan template glow match juga di tiket abu-abu; tap rewards menekan teks bukan tombol OK. Gift Box Accept All→OK→All gifts accepted→tutup, dialog unclaimed ditangani. Overlay kedip diperbaiki: penyebab hide 45ms tiap capture poll 80ms, kini capture tanpa blackout + render hanya saat state berubah. Simulasi NEW/COMEBACK lulus; test 260/260, lint/build lulus, tanda tangan sama (`fc6ec4d7…ca7`), hash APK `f399681a…`. Dokumen alur ERD/flowchart/use case di `~/workspace/your_files/finalslr-alur-bot/` diperbarui ke v0.7.13.
**v0.7.12:** uji HP v0.7.11 (zip finalslr-log-20261211-040656.zip) lobby terdeteksi tetapi fase 7D gagal `SEVEN_DAY_UNVERIFIED`/`RETURN_TIMEOUT` dan claim 0 — akar: `home_7d` yang tetap match memblokir cek close/gift/gacha sehingga panel 7D tidak pernah ditutup dan lobby sesudah 7D tidak terdeteksi. Perbaikan: semua template fase 7D dicek tiap poll, tap buka-7d diverifikasi + retry maks 3x lalu `SEVEN_DAY_OPEN_FAILED`, panel dikenali dari tombol X, status terverifikasi + bukti lobby langsung lanjut Gift Box; Gift Box dialog OK "Accept all gifts?" didahulukan dari ACCEPT ALL (skor terukur screenshot: header 0,9871, accept_all 0,9848, popup_ok 0,8889). Simulasi replay log gagal sebelum, lulus sesudah; test 256/256.
**v0.7.11:** dari zip log 20261211-030415: bot sudah di lobby tetapi skor Gift Box 0,7417 (badge NEW menutupi ikon) di bawah batas 0,80 sehingga lobby tidak pernah terverifikasi dan bot diam idle. Lobby kini terbukti dari gabungan Gift Box/7D/Gacha, heartbeat idle mencatat skor ketiganya, Gift Box skor mendekati batas tetap dibuka dari titik pack. Test 253/253.
**v0.7.10:** audit+simulasi trial-and-error dari bot.log v0.7.9 (popup tertutup cleared 20+ tapi lobby tidak pernah terdeteksi, goal tetap login): ikon Gift Box kini dicek tiap poll juga saat banner ada (lobby terlihat = tidak menunggu banner habis), LOGIN terverifikasi saat popup pertama, heartbeat idle membawa skor home_giftbox. Checklist NEW menjadi login→popup→lobby→7d→tiket→gift-box→claim→ganti-akun: kalender 7D dibuka dulu, tiket diklaim (glow/rewards/OCR status SevenDayTicketChecklist), Gift Box ditahan sampai status 7D terverifikasi (sudah/belum bisa dengan bukti), tidak terbaca/tidak ditemukan = cek ulang terbatas lalu berhenti aman. Popup sesudah lobby ditutup lalu Gift Box dibuka lagi. Simulasi replay log + banner tanpa henti + banner terlambat + 7D bisa/sudah/terkunci/tidak terbaca lulus sebelum build.
**v0.7.9:** dari bot.log HP James: NEW tidak pernah sampai lobby/Gift Box karena budget popup 90s habis dimakan loading 26-47s dan checkbox don't-show ditekan berulang pada popup sama (toggle). Perbaikan: budget loading (180s) terpisah dari budget popup aktif (120s, diperpanjang progres), identitas popup (template+posisi+hash banner) dengan checkbox sekali per popup, verifikasi popup hilang, tutup maks 3x lalu `POPUP_CLOSE_FAILED`, log state per popup, boot 90s, tanpa fallback full-frame per poll. Ekspor Download Log Keseluruhan (zip: applog.txt, script-log.txt, settings.txt, device.txt, templates.txt, summary.txt, errors.txt, screenshot gagal terakhir bila ada).
**v0.7.6:** model kesadaran umum REROLL (`RerollAwareness`): checklist tahap reset→login→tutorial→stage→7D→tiket→gift-box→gacha→cek-team→backup, state layar terklasifikasi dari template, tahap wajib belum terverifikasi tidak dianggap selesai, tahap terlewat ditandai dan dicek ulang. Kasus wajib 7D/tiket (`SevenDayTicketChecklist`): status eksplisit BISA_DI_CLAIM/SUDAH_DI_CLAIM/BELUM_BISA_DI_CLAIM/TIDAK_DITEMUKAN/TIDAK_TERBACA/TIKET_SUDAH_ADA dari glow claim, badge NEW, popup hadiah, OCR teks claim/terkunci, dan bukti tiket di gacha; Gift Box/gacha tiket ditahan sampai 7D terverifikasi, menutup Gift Box bukan bukti tiket, tiket kosong di gacha memaksa cek ulang 7D maks 2 siklus lalu berhenti aman, cek 7D maks 3x lalu abort `7d_belum_terverifikasi`. Setiap keputusan tercatat di bot.log (tujuan, state, belum, aksi, hasil). Belum ada template layar 7D/tiket terkunci di pack — pembeda terkunci vs sudah-claim bergantung OCR/badge/popup dan perlu screenshot HP untuk kalibrasi. Server/releases tetap v0.7.2 sampai uji HP lolos.
**v0.7.5:** repair layar tak dikenal 12s→4s dan tidak lagi menggeser jam progres (batas no-rule 300s→90s), budget loading 300s→120s, tunggu ikon 7D 25s→6s, cooldown rule dipangkas (maks 900ms, network_retry 12s→3s), sleep buta dipotong (gacha_confirm 800→250ms, Terms 300/350/500→150/150/300ms, pending fixedTap 500→250ms, kartu stabil 6x600→4x350ms, swipe tim 900→500ms, drag 800→550ms), poll VPN 1s→300ms, heartbeat idle di bot.log tiap 2s. Server/releases tetap v0.7.2 sampai uji HP lolos.
**v0.7.4:**
- *Kecepatan REROLL:* `OpenCvTemplateMatcher` mendukung opsi `SINGLE_SCALE_FACTORS` (`1.0` khusus template terkalibrasi REROLL tanpa 6 scale resize tambahan; bot NEW tetap multi-scale), pencocokan rule lazy stop-on-first-match (`selectFirstMatchingRule` + skip rule cooldown/fase sebelum OpenCV + cache template per percobaan), `RerollVision` membaca langsung ROI/baris via `Bitmap.getPixels` tanpa alokasi `IntArray` 10,1 MB per frame (`skipSpinnerCheck` + cek `battle_hud` lazy), buffer reusable di `RootScreenCapture.captureRawOrNull()`, `DontShowToday` OCR hanya dipindai pada dialog `tutup_popup`/`tutup_popup_sorot` di area bawah frame (`y >= 55%`), overlay hanya disembunyikan saat `tap`/`swipe` menyentuh area overlay (`pointTouchesOccluded`/`segmentTouchesOccluded`), pacing `pollIntervalMs=60ms`, `postTapDelayMs=120ms`, `fastPostTapDelayMs=40ms`, dan penyesuaian cooldown `rules.json` (`battle_hud`/`touch_screen`/`touch_screen_bawah` 250ms, `gacha_skip` 300ms).
- *Perbaikan tombol REROLL yang tidak terpencet:* memulihkan 3 PNG template terkalibrasi yang hilang dari APK assets (`tutorial_arrow.png`, `tutup_popup.png`, `touch_screen_bawah.png` -> lengkap 51/51 sesuai `pack-manifest.json`), menghapus penguncian permanen `lastFiredIndex == rule.index` pada `RerollRuleState.canFire()` sehingga rule non-repeatable bisa menyala ulang setelah `cooldownMs` sambil menjaga batas `MAX_RULE_REPEAT=12` repair pada `aboveRule` maupun `normalRule`, menyembunyikan overlay saat `captureCleanFrame()` + melepas wrapper `OcclusionAwareTemplateMatcher` pada `rerollRunner` agar header kiri-atas (`gacha_header`, `team_header`, `home_level_3`, `team_leonard`, `terms_page`) tidak terblokir pil mini, menambah jeda settle `500ms` pada `pendingFixedTap` serta guard 3-frame null / 4 detik pasca-Agree di Terms portrait, dan memperbaiki `RerollJudge.findForwardButton()` agar memprioritaskan tombol aksi di bawah dibanding teks judul dialog serta mengenali salah-baca `0k`.
**v0.7.3:** mode `REROLL` diselaraskan penuh dengan `Rerol Master`: reset memakai `external_swap` (`mv` aset → `pm clear` → `mv` balik + conditional `chown`/`restorecon`, timeout root 180s), verifikasi tunnel VPN (`CheckVpnTunnel`) wajib aktif sebelum reset & sebelum launch, perbaikan parsing `<string name="USER_GAME_ID">` + auto-dedup folder & arsip zonk ke `/sdcard/BackupLRS/`, lanjut otomatis antar percobaan (`continueAfterTargetFound = true`), state machine gacha rubi vs gacha tiket (`gacha_ticket_cost` + ikon biru + `_gacha_skip` + spam-tap reveal), sinkronisasi Terms landscape `2340x1080` + loop scroll 4 tahap, tap relatif `_allow_notifikasi`, serta `RerollVision` + `RerollJudge` (`kartu_stabil`, fuzzy OCR, swipe fallback, recovery).
**v0.7.2:** bot NEW/REROLL mencentang checkbox "Don't show today" dan "Don't show again" (termasuk "Don't show again today" dan varian Indonesia) yang terdeteksi OCR sebelum menutup popup — kedua checkbox dicentang masing-masing sekali bila muncul bersamaan, offset checkbox `dontShowTodayCheckboxOffsetX` (default 48) di bot-config. Tanda tangan APK permanen: keystore di luar repo `~/workspace/.finalslr-signing/finalslr.keystore`, cert sama dengan v0.7.1 agar update via server selalu diterima (v0.7.0 memakai kunci debug lama yang sudah hilang). Belum teruji di HP.
**Bot modes:** `NEW` (login harian + claim Gift Box) dan `REROLL` (pack template+rules 2340x1080 dari James, target Izuku/Katsuki/Shoto, backup `/sdcard/BackupLR/<USER_GAME_ID>-<ranger>-<DD-MM>`) boleh jalan. `MID`/`PROGRES` ditolak aman (*fail-closed*). Kebijakan akun kuning: hanya boleh `NEW`; indikator tidak terbaca = akun dilewati. Detektor indikator kuning masih menunggu screenshot kalibrasi HP.
**Display:** keseluruhan automation di ukuran device James — landscape `2340x1080`, portrait `1080x2340` (`DisplayProfiles`, aspek 13:6; frame aspek sama dinormalisasi, aspek lain tidak diskalakan).
**App:** Premium Dark-Slate Modular UI (`SetupActivity` Top App Bar + menu Kontrol satu halaman scroll pola PGTools (section MODE BOT/OVERLAY/AUTO BOT/JADWAL/KALIBRASI, pilihan mode NEW/REROLL lokal mengalahkan OTA, saklar Overlay ON/OFF, log bot persisten; audit QA di `docs/qa-audit-0.7.1.md`) + tab `Profil` + tab `Lainnya` + Bottom Bar `Profil|Start/Kontrol|Lainnya`), single-window overlay (Mini Pill ↔ Control Card), `CalibrationActivity`, `LineRangersAutoBot` + `PassiveTermsWatcher`, folder replace-sync + nested subfolder scan, persistent root shell, Trident + Cocos session cleanup dengan settle delay, anti-rate-limit pacing, Rust Update Server (`server/`), dan Android Hybrid OTA Client.
**Device:** Redmi Note 8 Pro (`begonia`, `gyhmzldqo7huh6hu`), Android 13, Magisk root terverifikasi. Tidak ada perubahan root/game yang dilakukan oleh rilis ini.
**Toolchain:** JDK 21, SDK Platform 35, Build-Tools 35.0.0 (sekarang dinyatakan eksplisit sebagai `buildToolsVersion` di `app/build.gradle.kts`), Gradle 8.9.

> Bagian **Completed**, **Not started**, dan **Change log** di bawah adalah
> riwayat per versi. Bila bertentangan dengan blok ini, blok ini yang berlaku.

## Completed

- Confirmed project location: `C:\Bots\FinalsLR`
- Confirmed the project directory was empty before documentation setup.
- Scanned the connected Android device non-destructively.
- Confirmed ADB connectivity.
- Identified device as Redmi Note 8 Pro, Android 13.
- Identified active display profile as `1080x1920`.
- Identified game package as `com.linecorp.LGRGS`.
- Identified game version `12.4.4` (version code `201244`) and data directory
  `/data/user/0/com.linecorp.LGRGS`.
- Identified launcher activity `com.linecorp.LGRGS/.LineRangersAdr`; scanned
  app UID is `10177` and must be discovered at runtime, not hardcoded.
- Located the active profile file by filename and metadata only:
  `/data/user/0/com.linecorp.LGRGS/shared_prefs/_LINE_COCOS_PREF_KEY.xml`.
  Its contents were not read or copied.
- Confirmed root access through Magisk:
  `su -c id` returned `uid=0(root)`.
- Agreed on native Android APK direction.
- Agreed that “reroll” means switching prepared profile files, not creating
  accounts.
- Defined the floating overlay requirements.
- Created `AGENTS.md`.
- Created `SPEC.md`.
- Created `docs/superpowers/plans/2026-12-06-finals-lr-implementation.md`.
- Self-reviewed the implementation plan: 12 tasks and 67 executable checklist
  steps.
- Confirmed the local profile source folder exists at
  `C:\Bots\FinalsLR\account`.
- Added `account/` and other sensitive local data paths to `.gitignore`.
- Installed and verified Android SDK Platform 35 and Build-Tools 35.0.0.
- Installed official Android command-line tools after verifying the published
  SHA-1 checksum.
- Created the minimal Android Gradle/Kotlin scaffold and smoke test.
- Generated the Gradle 8.9 wrapper.
- Smoke test passed with package contract `com.finals.lr`.
- Debug APK built at `app/build/outputs/apk/debug/app-debug.apk`.
- Added validated profile/domain models and a state machine that rejects skipped
  safety states and requires root verification to be the initial state.
- Unit tests cover profile ID/hash validation, state order, failure handling,
  and the complete planned state sequence.
- Added Room profile/run/result/template entities, DAOs, schema export, and a
  unique daily completion key `(profileId, localDate, taskType)`.
- Added a run ledger that is idempotent, preserves successful completion
  records, and permits retry after failure.
- RunLedger unit tests passed; in-memory Room instrumentation passed on Android
  device `SM-P615N - 12`; full `test` and `assembleDebug` passed.
- Added a typed Magisk root gateway with allowlisted game commands, validated
  paths/coordinates, timeout bounds, and sanitized process failures.
- Root security unit tests passed. Instrumentation ran on `SM-P615N - 12`;
  actual root check was skipped because it is not the authorized Redmi target.
- Added Android Keystore AES-GCM profile storage, SHA-256 manifests, streaming
  import for Android document-picker content, fixed game-data location
  validation, and a persistent swap journal.
- Safe switch engine tests cover stopped-game requirement, hash verification,
  rollback on failure/cancellation, retry recovery, and failure injection.
- Full unit suite and debug APK build passed after Task 5.
- Added typed process control, bounded stop polling, root-backed input,
  app-specific screenshot capture, and a supported-display guard for `1080x1920`.
- Fake-adapter unit tests, `compileDebugAndroidTestKotlin`, full unit/build
  verification, and connected instrumentation passed on `SM-P615N - 12`.
- Synthetic screenshot instrumentation passed; tests requiring the authorized
  `begonia` skipped on the Samsung. No game stop/start or game-file action ran.
- Added profile-scoped template storage/recording, confidence-gated tap decisions,
  OpenCV exact/scaled image matching, and bundled ML Kit OCR with explicit
  ambiguous/empty/failure results.
- Synthetic OpenCV tests cover exact, scaled, missing, unrelated, and mismatched
  display-profile cases. OCR ambiguity and configurable confidence contracts
  have JVM tests.
- Focused instrumentation and full `test assembleDebug` passed after Task 7;
  no real game screenshots or inputs were used.
- Added a single-profile runner with preflight checks, ordered state transitions,
  per-task idempotency, template-gated taps, OCR confirmation, timeouts/retries,
  typed failure events, and cancellation recovery.
- Failure-path JVM tests cover root denial, missing templates, ambiguous OCR,
  slow matcher timeout, game crash, rollback recovery, and cancellation. Full
  `test assembleDebug` passed after Task 8.
- Completed Task 9 setup UI, encrypted document-picker profile import flow,
  `SafeDryRunSimulator`, `AppContainer` runtime wiring in `FinalsLRApplication`,
  `OverlayController`, and foreground `FloatingOverlayService` (fixing notification
  target to `SetupActivity`, unifying state/notification observation, and gating
  stop confirmation safely).
- Completed Task 10 multi-profile queue and daily scheduler: `ProfileQueue`
  (deterministic ordering, disabled/completed filtering, failed-profile retry
  eligibility), `ScheduleConfig`, `SharedPreferencesScheduleStore`,
  `AlarmManagerScheduleAlarm`, `DailyScheduler`, `TaskWorker`,
  `ScheduledTaskService`, `ScheduledRunReceiver`, and `stateMachineFactory`
  support in `DailyTaskRunner` for multi-profile sequential runs.
- Verified on `begonia` (`Redmi Note 8 Pro - 13`): fixed `DeviceDisplayProfile.from()`
  to read `WindowManager.maximumWindowMetrics` (`1080x1920` instead of usable
  `1080x1798`), fixed Android Toybox compatibility in `RootCommand` (`stat -c`
  + `chown`/`chmod`/`chcon` instead of unsupported `--reference`), and added
  `/data/data` path support in `GameDataLocator` / `RootedProfileSwapStore`.
- Added OCR/action polling (`homeWaitTimeoutMs`, `pollIntervalMs`) in
  `DailyTaskRunner`, diagnostic failure PNG persistence in `SafeRecoveryManager`,
  `FileTaskDefinitionStore`, profile/run-history management in `SetupActivity`,
  and in-app `CalibrationActivity` for template recording & task configuration.
- Added `README.md`, `docs/operations.md`, and `docs/device-calibration.md`.
- Verified with `gradlew.bat test lint assembleDebug assembleRelease --no-daemon`:
  **69/69** JVM unit tests across 20 suites passed (`0` failures, `0` skipped),
  `lint` passed with `0` errors, `app-debug.apk` and
  `app-release-unsigned.apk` built cleanly, and `app-debug.apk` was installed
  on `begonia` (`gyhmzldqo7huh6hu`). Earlier `connectedDebugAndroidTest` on
  `begonia` confirmed `AppDatabaseTest`, `OpenCvTemplateMatcherTest`,
  `OverlayServiceTest`, and synthetic `GameDeviceSmokeTest` pass, while
  `RootStatusCheckerTest` returned `Denied(COMMAND_FAILED)` pending manual
  Magisk Superuser grant for `com.finals.lr`.
- Scanned account-folder metadata only: 16 profile directories, each with
  `_LINE_COCOS_PREF_KEY.xml`, `info.txt`, and `team.png`; file contents were
  not read.
- Audited the existing presentation layer: no `res/` directory, no theme, no
  overlay service, and a single placeholder `TextView` — the UI layer is
  greenfield, not a consolidation problem.
- Wrote the "Verdant Overlay" dark-gradient-green design system under
  `docs/design/`: interface inventory and reference analysis, three-tier design
  tokens with measured WCAG contrast, nine component specifications, overlay UX
  with a 18-state-to-7-phase mapping, mascot specification, and a curated asset
  manifest.
- Curated 19 assets (±84 KB) from the 3,499-image inventory. Discovered that
  `u32-brown-body.png` is a parts atlas, not a flat sprite; sliced it into 14
  named parts plus `rig.json` so the mascot animates per limb.
- Built a self-contained interactive prototype at `docs/design/preview/index.html`
  (assets embedded as base64; opens offline) covering all three overlay
  densities, the safety gating, the capture-blackout behaviour, and the full
  mascot poke/drag reaction ladder.
- Rejected `color-text-tertiary` at 40% alpha after measuring 3.53:1 contrast;
  raised to 54% (5.34:1) to meet WCAG AA.
- Design system approved by the owner; implementation started.
- Added the resource foundation: `colors.xml` (three-tier tokens), `dimens.xml`,
  `strings.xml` (all UI text, nothing hardcoded in Kotlin), `themes.xml`, 24
  shape/gradient drawables, 14 vector control icons, and the 19 curated PNGs in
  `drawable-nodpi`.
- Added pure, JVM-tested overlay logic: `RunPhase` (18 states to 7 phases),
  `OverlayUiState` (safety gating lives in the state, not in the views),
  `OverlayStateReducer`, `OcclusionPolicy`, `CaptureGate`, `BrownRig`, and
  `MascotReaction`.
- Added the Android layer: `OverlayController` (four separate windows so the game
  keeps the rest of the screen), `OverlayService` (foreground service, specialUse
  type, secret-visibility notification), `BrownMascotView` (eight-part rig),
  `ProgressRingView`, `DragHandler`, `OverlayBus`, and a rewritten `MainActivity`
  setup screen with permission and display checks.
- Stop confirmation is rendered inline in the card rather than as a dialog, so it
  does not take focus from the game while the person decides.
- Manifest now declares `SYSTEM_ALERT_WINDOW`, `FOREGROUND_SERVICE`,
  `FOREGROUND_SERVICE_SPECIAL_USE`, and `POST_NOTIFICATIONS`.
- Fixed during self-review: `BrownMascotView` consumed ACTION_DOWN, which would
  have made the mascot undraggable; the mascot host is now a fixed-size window so
  a longer speech bubble cannot move him.
- Verification after Task 9: `test assembleDebug` passed. 84 unit tests, 0
  failures (35 new). No Kotlin warnings. Debug APK built.

## Current decisions

- Final product: native Android APK.
- Primary language: Kotlin.
- Runtime ADB dependency: none.
- Root access: Magisk `su`, granted per application.
- UI automation: screenshot/template matching first, OCR where needed.
- Initial target resolution: `1080x1920`.
- Persistence: Room/SQLite.
- Sensitive data: app-private storage and no raw-secret logging.
- Development workflow: Superpowers brainstorming → approved design →
  implementation plan → test-first implementation → verification.

## Next steps

1. Open **FinalsLR** on the connected Redmi Note 8 Pro (`begonia`) and grant
   **Magisk Superuser** access to `com.finals.lr` (plus overlay/notification/battery
   permissions), then re-run `connectedDebugAndroidTest` to verify
   `RootStatusCheckerTest` and `GameDeviceSmokeTest` pass on `begonia`.
2. Confirm the open decisions below (`info.txt`/`team.png` metadata handling,
   first-release task flow, schedule time/timezone, and max profiles per run).
3. Use **Kalibrasi template & alur tugas** (`CalibrationActivity`) on `begonia`
   to record `1080x1920` UI templates and save `TaskDefinition` flows, test
   dry-run, and test one authorized profile (Task 11).
4. After acceptance on device, sign release APK and mark `SPEC.md` as
   Implemented (Task 12).
5. Finish the design integration in `docs/design/07-integrasi.md` §6: swap the `UiKit`
   tokens, add the HUD density, wire `OcclusionPolicy` into `OverlayVisibilityGate`, and
   attach the Brown mascot window.
6. Decide whether to import `info.txt` and `team.png` as optional profile metadata.

## Not started

- The overlay has never been rendered on a device.
- `OverlayBus` has no producer: the overlay renders whatever state is submitted,
  and nothing submits yet. The HUD's primary button reports "runner belum
  terhubung" instead of pretending to start a run.
- Authorized-device process/display/root smoke test remains pending.
- No game file has been read, copied, or modified.
- No game data file has been read, copied, or modified.
- Vault and swap tests use dummy profiles/fake stores; no real profile has been
  imported or switched.
- No UI template has been captured.
- No automation action has been executed.
- No scheduler has been configured.
- No real profile has been used in testing.

## Open questions

- **Capture blackout (blocking for the overlay task):** `RootScreenCapture` uses
  root `screencap`, which records the whole framebuffer including our own
  overlay windows and the mascot. Decide between the occlusion-mask contract and
  the hide-and-settle contract described in `docs/design/04-overlay-ux.md` §6
  before the overlay ships; without it, template matching can fail or match on
  our own pixels.
- Should the mascot be enabled by default, or opt-in on first run?
- Confirm whether `info.txt` and `team.png` should be imported as profile
  metadata or left only in the source folder. No secret contents are needed.
- The current proposal is to import/copy profiles into protected app storage;
  confirm whether that matches the intended workflow.
- Which exact daily login, event, and mission steps belong in version one?
- How many profiles should one scheduled run process?
- What local time should the daily schedule use?

## Change log

### 2026-12-10

- **Penyempurnaan fitur `REROLL` (`v0.7.3` / `versionCode 16`, branch `feat/reroll-external-swap-and-flow`):**
  - `RootCommand.kt` + `MagiskRootShell.kt`: tambah `CheckVpnTunnel` (`ip -o link show`, deteksi `tun\d*`/`wg\d*`), `PressBackKey` (`input keyevent 4`), `ResetRerollSession` memakai `external_swap` (`mv` `/storage/emulated/0/Android/data/com.linecorp.LGRGS` → `.rerollbak` → `pm clear` dengan auto-undo bila gagal → `mv` balik → conditional `chown -R`/`restorecon -R` pada `/data/media/0/Android/data/com.linecorp.LGRGS` hanya jika UID berubah, timeout `180s`), perbaiki `ReadRerollUserGameId` untuk `<string name="USER_GAME_ID">...</string>`, dan perluas `BackupRerollAccount` mendukung target (`/sdcard/BackupLR/`) & non-target (`/sdcard/BackupLRS/`) dengan auto-deduplikasi `-2`, `-3` dan validasi path ketat.
  - `TermsOfUseDetector.kt`: sinkronisasi perbaikan mode landscape dari `terms.py` (ambang `minRowTeal`/`minPillWidth` berbasis `height`, fallback tepi kanan `0.93..0.99` / `0.963 * width` saat pil tertutup ikon rotasi, dan `findAgreeButton` berbasis `minOf(width, height)`).
  - `RerollVision.kt` & `RerollJudge.kt`: detektor ikon tiket gacha biru, lencana merah 7D, kecerahan tombol, layar kosong, spinner loading, panah tutorial berbasis kecerahan, cincin sorot kuning `sorot_tutorial`, tombol X kuning, normalisasi/fuzzy OCR (`1zuku`/`Sh0to`/`lzuku`), penyaringan nama ranger bersih, dan recovery `LIAPP ALERT` / `Apple OAuth` / `tanpa_guest` / `TOMBOL_MAJU`.
  - `RerollPack.kt`, `RerollEngine.kt`, `AppContainer.kt`: parsing `aboveOverlay`, `templates` manifest (`gacha_ticket_cost`, `quest_1_3`, `quest_2_3`, `home_quest_2_3`, `home_level_3`), dan `backupPolicy`; guard VPN pra-reset (`VPN_NOT_CONNECTED`) & pasca-reset (`VPN_NOT_CONNECTED_POST_RESET`); alur gacha rubi vs gacha tiket penuh + `_gacha_skip` + reveal spam-tap; loop scroll Terms landscape tanpa pernah menyentuh fallback portrait; `_allow_notifikasi` relatif; `kartu_stabil` + fallback swipe baris TEAM; arsip target ke `/sdcard/BackupLR/`, zonk ke `/sdcard/BackupLRS/`, dan lanjut otomatis antar putaran (`continueAfterTargetFound = true`).

### 2026-12-09

- **Mode bot `NEW|MID|PROGRES|REROLL` (`v0.6.0` / `versionCode 12`):** ditambah `BotMode` + `BotModePolicy` + `AccountLevelMark` (kuning hanya boleh `NEW`, indikator tak terbaca = lewati akun), field `mode` di `AutoBotConfig` dan `bot-config.json` OTA (nilai tak dikenal ditolak), gerbang fail-closed di `LineRangersAutoBot` untuk mode belum siap, baris **Mode Bot** di tab Auto Bot, dan pesan error overlay berbahasa Indonesia untuk kode mode/akun kuning. Unit test baru: `BotModePolicyTest`, penolakan mode belum siap di `LineRangersAutoBotTest`, parsing `mode` di `HybridOtaUpdaterTest`.
- **Satu profil layar:** semua fitur disamakan ke layar James — portrait `1080x1920`, landscape `1920x1080` — lewat konstanta tunggal `DisplayProfiles`; frame tangkapan 16:9 berukuran lain (mis. `720x1280`/`1280x720`) dinormalisasi ke ukuran target di `RootScreenCapture` sebelum template matching/OCR/tap. Tidak ada lagi profil `720x1280` di kode aplikasi. Unit test baru: `DisplayProfilesTest`.
- **Verifikasi `v0.6.0`:** `testDebugUnitTest lintDebug assembleDebug` sukses — 179/179 unit test lulus, lint 0 error (241 warning lama), `app-debug.apk` ±45 MB terbangun. Satu test lama (`authenticationFailedPhrasesMatchNetworkErrorAndRetryThenFailCleanly`) diperbaiki: frame Gift Box-nya kurang satu sehingga bot gagal sebelum fase klaim. Belum diuji/diinstal di `begonia`.
- **APK rilis diperkecil:** build release minify+shrink+legacy packaging menghasilkan APK ±18 MB (di bawah batas upload web GitHub 25 MB), menggantikan APK debug ±46 MB di `server/releases/apk/latest.apk`.
- **Rilis OTA v0.6.0 disiapkan:** `packVersion 5`, APK di `server/releases/apk/latest.apk`, `manifest.json` statis dibuat `server/make-manifest.py` agar update bisa disajikan dari GitHub raw tanpa server Rust; belum di-push. James minta update berikutnya lewat server saja, bukan kirim APK berulang.
- **v0.7.0 — device 2340x1080 + Reroll Account:** `DisplayProfiles` jadi 2340x1080/1080x2340 (13:6), ROI bot NEW diskalakan x*2340/1920, template bawaan+server pindah ke `2340x1080` (51 PNG pack James; ID NEW memakai tap_to_start/home_giftbox/giftbox_accept_all/popup_ok/tutup_popup). `RerollEngine` menjalankan 54 rules pack berurutan prioritas (cooldown/once/repeatable, ROI+threshold, fixedTap, aksi bernama dari geometri pack, Terms portrait detector+fallback, penilaian OCR ROI_KARTU1), reset sesi + backup lewat typed root commands baru (`ResetRerollSession`, `ReadRerollUserGameId`, `BackupRerollAccount`), batas 20 percobaan, stop overlay membatalkan. Mode REROLL runnable dan terhubung lewat `ModeRoutingTaskRunner` + jalur start overlay tanpa antrean profil; MID/PROGRES tetap fail-closed. Rilis OTA `packVersion 6`. Verifikasi: `testDebugUnitTest assembleDebug --offline` sukses, 188/188 unit test lulus, APK debug 0.7.0/code 13 (±46 MB) disalin ke `server/releases/apk/latest.apk`, manifest diregenerasi (51 template 2340x1080). Belum diuji di HP: klik asli, template match layar asli, root reset/backup.
- **Perapian repo:** `gradlew` kini executable, `buildToolsVersion = "35.0.0"` dinyatakan eksplisit, bytecode Python (`__pycache__/*.pyc`) dikeluarkan dari Git dan masuk `.gitignore`, README/SPEC/PROGRESS/operations diselaraskan ke status `v0.6.0` (SPEC tidak lagi berstatus draft).

### 2026-12-08

- Implemented the floating overlay foundation against the approved design system
  (resources, pure logic with tests, windows, service, mascot, setup screen).
- `test assembleDebug` passed; 84 unit tests, 0 failures.
- Added `local.properties` to this worktree so Gradle can find the SDK; it stays
  gitignored.
- Audited the presentation layer and recorded that it is greenfield.
- Added the "Verdant Overlay" design system under `docs/design/` (6 documents),
  19 curated assets, a mascot rig manifest, and a self-contained interactive
  prototype.
- Raised the capture-blackout contract as a blocking question for the overlay
  implementation task.
- No implementation code was written; no device, root state, or game data was
  touched.

### 2026-12-06

- Initialized project documentation.
- Recorded device and root verification results.
- Added initial technical specification and workflow rules.

### 2026-12-07

- Fixed floating overlay crash, added `VIBRATE` click/hold haptics, compacted floating layout, and switched floating bot control to single-button Option B (`Bot: OFF ↔ Bot: ON` sequential runner via `OverlayAction.ToggleBot`).
- Bundled 5 calibrated `1920x1080` LINE Rangers UI templates, implemented `LineRangersAutoBot` (title → popup dismissal → daily login → Gift Box claim), and filtered debug APK ABI to `arm64-v8a` (~44 MB).
- Implemented **"Upgrade Ngebut + Anti Rate-Limit"**:
  - `CaptureScreenRaw` + `RawScreencapDecoder` (raw `screencap` with auto-fallback to PNG) enabled in `AppContainer`.
  - `PersistentRootProcessRunner` (`su -t 0` persistent shell with UUID sentinels, subshell isolation for `set -eu`, timeout recovery, and broken-pipe reconnect).
  - `OpenCvTemplateMatcher` single-frame grayscale caching + zero-copy ROI scanning (`findInRegion`), preserving `0.75..1.25` scales for instrumentation.
  - Fixed `LineRangersAutoBot.isAcceptAllButtonActive` vivid-pixel detection (`isVividButtonPixel`) so active yellow `ACCEPT ALL` buttons are tapped properly while greyed/dimmed buttons close cleanly; added ROI queries, already-running profile skip, and fast `NETWORK_ERROR` retry-once/fail-fast detection.
  - Added `BotPacingConfig` (4s inter-profile delay, 20s every 10 accounts, +12s on `NETWORK_ERROR`, auto-halt after 3 consecutive `NETWORK_ERROR`s with `NETWORK_RATE_LIMITED`) across `OverlayController`, `FloatingOverlayService`, `TaskWorker`, and `AppContainer`.
- Verified with `gradlew.bat testDebugUnitTest lint assembleDebug compileDebugAndroidTestKotlin --no-daemon`: **95/95** JVM unit tests across **24** suites passed (`0` failures, `0` skipped), `lint` passed with `0` errors, `compileDebugAndroidTestKotlin` compiled, and `app-debug.apk` (44 MB) installed via `adb install -r` onto `begonia` (`gyhmzldqo7huh6hu`).

### 2026-12-08

- Audited live `begonia` logs and `com.linecorp.LGRGS/shared_prefs/` after account-switch & overlay-flicker feedback:
  - **Fixed `su -t 0` process leak:** Implemented `AutoCloseable` on `MagiskRootShell` / `RootShell.kt` (`PersistentRootProcessRunner.close()`) and updated `SetupViewModel.loadStatus()` to reuse `container.rootStatusChecker` (eliminating repeated shell spawns and Magisk toast quota spam).
  - **Backup & clear stale Trident session cache on swap:** Updated `RootCommand` (`backupCommand`, `commitCommand`, `restoreCommand`) to back up `trident.preferences.xml` as `.trident.bak`, remove stale `trident.preferences.xml` + `.bak` after atomic profile swap commit without touching `Cocos2dxPrefsFile.xml` or `files/.res`, and restore `.trident.bak` symmetrically on rollback.
  - **Eliminated overlay flicker during bot screenshots:** Extended `OverlayVisibilityGate` with an `isObstructing` predicate and updated `FloatingOverlayService` to anchor top-left (`Gravity.TOP | Gravity.START`), auto-collapse to a compact Mini Pill in the top-left safe zone when `Bot: ON`, and skip screenshot hiding unless the user drags the panel over active controls.
- Added unit coverage in `PersistentRootShellTest`, `ProfileSwapRootCommandTest`, and `OverlayVisibilityGateTest`.
- Verified with `gradlew.bat testDebugUnitTest lint assembleDebug compileDebugAndroidTestKotlin --no-daemon`: **99/99** JVM unit tests across **25** suites passed (`0` failures, `0` skipped), `lint` passed with `0` errors, `compileDebugAndroidTestKotlin` compiled, and `app-debug.apk` (44 MB) installed via `adb install -r` onto `begonia` (`gyhmzldqo7huh6hu`) with no leaked `su` processes running.
- Implemented **Rust Update Server + Android Hybrid OTA Client**:
  - Created Rust server in `server/` (`Cargo.toml`, `src/main.rs`, `README.md`, `releases/` seeded with `release.json`, `bot-config.json`, and 5 `1920x1080` PNG templates) serving `/health`, live-SHA-256 `/manifest.json`, `/bot-config.json`, `/templates/{display_profile}/{file_name}`, and streaming `/apk/latest.apk` with optional `FINALS_UPDATE_TOKEN` Bearer auth. `cargo test` passed (`4/4`) and `cargo build --release` built `finalslr-update-server.exe` (`1.45 MB`).
  - Added Android OTA client under `app/src/main/kotlin/com/finalslr/update/` (`MinimalJson`, `UpdateUrlValidator`, `RemoteBotConfigStore`, `UpdateSettingsStore`, `HybridOtaUpdater`), added `INTERNET` + `network_security_config.xml` + root `InstallApkUpdate` (`pm install -r`, 60s timeout), wired hot-reload config providers into `LineRangersAutoBot`, `OverlayController`, `TaskWorker`, and `AppContainer`, and added the **UPDATE DARI SERVER (OTA)** card/dialogs in `SetupActivity` + `SetupViewModel`.
- Verified with `gradlew.bat testDebugUnitTest lint assembleDebug compileDebugAndroidTestKotlin --no-daemon`: **105/105** JVM unit tests across **26** suites passed (`0` failures, `0` skipped), `lint` passed with `0` errors, `compileDebugAndroidTestKotlin` compiled, and `app-debug.apk` (`44.08 MB`) installed via `adb install -r` onto `begonia` (`gyhmzldqo7huh6hu`).
- Implemented **Auto-Centang & Auto-Accept LINE GAME Terms of Use** (`v0.2.0` / `versionCode 2` / `packVersion 2`):
  - Added `TermsOfUseDetector` (`detectTermsOfUse`, `analyzeTermsOfUsePixels`, `isTermsTitleText`, `isAgreeButtonText`) calibrated from live `LINE GAME` Terms screenshot: verifies solid `#00B900` top header, light neutral page background, teal `Full Text >` pills (`#56C39C`), dynamic checkbox bounding boxes positioned above each pill with inner-50%-core checked-state classification, and solid green `Agree` button (distinguishing it from `Disagree` text).
  - Added display-dimension-aware `InputController.swipe(from, to, durationMs, displayWidth, displayHeight)` and `RootInputController` override backed by `InputSwipe`.
  - Integrated portrait Terms handling into `LineRangersAutoBot` (`waitForGameAndEnter` + `dismissPopupsUntilLobby`) using isolated OCR region verification (title band below header, header text excluding top-right `X`, padded `Agree` box), sequential tapping of unchecked checkboxes (`MAX_CHECKBOX_RETRIES = 2`), `Agree` tap once all checkboxes are ticked, bounded swipe-up fallback (`MAX_TERMS_SCROLLS = 2`), and action cap (`MAX_TERMS_ACTIONS = 16`, `TERMS_ACCEPT_TIMEOUT` / `TERMS_AGREE_NOT_FOUND`).
  - Added `autoAcceptTerms` and `termsCheckboxDelayMs` to `AutoBotConfig`, `RemoteBotConfigStore`, and `server/releases/bot-config.json`; bumped `app/build.gradle.kts` (`versionCode = 2`, `versionName = "0.2.0"`), updated `server/releases/release.json` (`packVersion = 2`, `apkVersionCode = 2`), and synced `server/releases/apk/latest.apk` (`43.97 MB`).
  - Verified with `gradlew.bat testDebugUnitTest lint assembleDebug compileDebugAndroidTestKotlin --no-daemon` (**115/115** JVM unit tests across **27** suites passed with `0` failures, `0` errors, `0` skipped; `lint` `0` errors; `compileDebugAndroidTestKotlin` compiled), `cargo test` in `server/` (**4/4** passed), and `adb -s gyhmzldqo7huh6hu install -r app-debug.apk` (`Success`).
- Implemented **Surgical `Cocos2dxPrefsFile.xml` Session Cleanup + Stop/Post-Swap Settle Delays** (`v0.2.1` / `versionCode 3` / `packVersion 3`):
  - Extended `RootCommand` (`backupCommand`, `commitCommand`, `restoreCommand`) to back up `Cocos2dxPrefsFile.xml` as `.cocos.bak`, remove stale `.bak` backups (`_LINE_COCOS_PREF_KEY.xml.bak`, `trident.preferences.xml.bak`, `Cocos2dxPrefsFile.xml.bak`), and strip only the 6 stale identity/session keys (`LRTKEY`, `USER_GAME_ID`, `thirdPartyToken`, `thirdPartyRefreshToken`, `userType`, `PROFILE_CACHE_RESET_INTERVAL_KEY`) from `Cocos2dxPrefsFile.xml` with `</map>` validation and atomic `chown`/`chmod`/`chcon`/`mv` swap while preserving resource/language keys (`KEY_RESOURCE_STATUS`, `UDK_ANDROID_*`, `LANGUAGE_TYPE_SETTING_KEY`, `LAST_RESOLUTION_KEY`) and restoring `.cocos.bak` on rollback. Verified the exact `grep -vE` script read-only on `begonia` (`raw=171 filtered=165 has_end=1 has_res=1`).
  - Added `postStopSettleMs` (`600L` in `AppContainer`) on `RootGameProcessController.stop()` and configurable `postSwapLaunchDelayMs` (`1500L` default, `0..15000 ms` via `RemoteBotConfigStore` / `bot-config.json`) between `VERIFY_PROFILE` and `LAUNCH_GAME` in both `LineRangersAutoBot.run()` (**Bot: ON**) and `OverlayController.switchProfileOnly()` (**Pakai** via `OverlayDependencies.postSwapLaunchDelayMsProvider`).
  - Bumped `app/build.gradle.kts` (`versionCode = 3`, `versionName = "0.2.1"`), updated `server/releases/bot-config.json` & `server/releases/release.json` (`packVersion = 3`), synced `server/releases/apk/latest.apk` (`43.97 MB`), and added unit coverage in `ProfileSwapRootCommandTest`, `GameAdapterTest`, `OverlayControllerTest`, `LineRangersAutoBotTest`, and `HybridOtaUpdaterTest`.
  - Verified with `gradlew.bat testDebugUnitTest lint assembleDebug compileDebugAndroidTestKotlin --no-daemon` (**118/118** JVM unit tests across **27** suites passed with `0` failures, `0` errors, `0` skipped; `lint` `0` errors; `compileDebugAndroidTestKotlin` compiled), `cargo test` in `server/` (**4/4** passed), and `adb -s gyhmzldqo7huh6hu install -r app-debug.apk` (`Success`).
- Implemented **Passive Terms of Use Auto-Acceptor (Bot OFF support)** (`v0.2.2` / `versionCode 4`):
  - Added read-only `QueryFocusedWindow` (`dumpsys window displays | grep -E 'mCurrentFocus|mFocusedApp' || true`) and `isTermsOfUseWindowFocused(...)` in `RootCommand.kt` so idle polling performs zero `screencap` calls when `LineGamePrivacyPolicyTermsActivity` is not focused.
  - Upgraded `OverlayVisibilityGate` with re-entrant `AtomicInteger` `hideDepth` and `forceHide = true` parameter, and updated `FloatingOverlayService.isInTopLeftSafeZone()` to return `false` in portrait mode so the overlay hides cleanly once during Terms handling and never blocks the `LINE GAME` header/checkboxes/Agree button while remaining flicker-free in landscape.
  - Extracted shared `isTermsOfUseVerifiedByOcr` in `TermsOfUseDetector.kt`, created `PassiveTermsWatcher.kt` (`runLoop()` / `acceptCurrentTermsSession()` with OCR verification, retry loading, sequential checkbox ticking, Agree tap, scroll fallback, busy pause, and failure cooldown), and wired `passiveTermsWatcherFactory` via `OverlayDependencies` + `AppContainer` into `FloatingOverlayService` (`Dispatchers.Default`, cancelled in `onDestroy()`).
  - Bumped `app/build.gradle.kts` (`versionCode = 4`, `versionName = "0.2.2"`), updated `server/releases/release.json` (`apkVersionCode = 4`, `packVersion = 3`), and synced `server/releases/apk/latest.apk` (`44 MB`).
  - Added unit coverage in `FakeRootShellTest`, `OverlayVisibilityGateTest`, and `PassiveTermsWatcherTest`; verified `cargo test` (`4/4` passed), `gradlew.bat testDebugUnitTest lint assembleDebug compileDebugAndroidTestKotlin --no-daemon` (**123/123** JVM unit tests across **28** suites passed with `0` failures, `0` errors, `0` skipped; `lint` `0` errors; `compileDebugAndroidTestKotlin` compiled), and `adb -s gyhmzldqo7huh6hu install -r app-debug.apk` (`Success`).
- Completed **Verdant Overlay UI/UX Dark-Gradient Redesign & Brown Mascot Integration** (`v0.3.0` / `versionCode 5`):
  - Fast-forward merged `claude/ui-ux-dark-gradient-redesign-add9b3` (`9234d59`, 5 commits `4b047ad..9234d59`) into `main` (`f7ec39a..9234d59`), bringing `docs/design/` assets & specs, `res/` (`colors.xml`, `dimens.xml`, `strings.xml`, `themes.xml`, shapes/icons, `brown_*`/`fx_*` PNGs, overlay XML layouts), `UiKit` dark-gradient recolor, `RunPhase`/`OverlayStatePhase` (18 states → 7 phases), `OverlayDensity` (`BUBBLE` ↔ `HUD` ↔ `PANEL`), `ProgressRingView`, `DragHandler`, `OcclusionPolicy`/`OverlayOcclusion`/`OcclusionAwareTemplateMatcher`, and `MascotWindow`/`BrownMascotView`/`BrownRig`/`MascotReaction` while preserving `PassiveTermsWatcher`, `OverlayVisibilityGate`, and `Cocos2dxPrefsFile` cleanup.
  - Resolved 2 `UseAppTint` lint errors in `app/src/main/res/layout/overlay_hud.xml` (`tools:ignore="UseAppTint"` on `@+id/hudPrimary` and `@+id/hudStop`, since `:app` does not depend on `androidx.appcompat` and targets `minSdk = 29`).
  - Bumped `app/build.gradle.kts` (`versionCode = 5`, `versionName = "0.3.0"`), updated `server/releases/release.json` (`apkVersionCode = 5`, `packVersion = 3`), and synced `server/releases/apk/latest.apk` (`44.26 MB`).
  - Verified `cargo test` in `server/` (`4/4` passed), `gradlew.bat testDebugUnitTest lint assembleDebug compileDebugAndroidTestKotlin --no-daemon` (**156/156** JVM unit tests across **33** suites passed with `0` failures, `0` errors, `0` skipped; `lint` `0` errors; `compileDebugAndroidTestKotlin` compiled), and `adb -s gyhmzldqo7huh6hu install -r app-debug.apk` (`Success`).
- Fixed **Profile Folder Replace-Sync & Nested Subfolder Discovery** (`v0.3.1` / `versionCode 6`):
  - Added `ProfileQueue.resetSelection()` and `AppContainer.clearLastSwitchedProfile()` so switching to a new overall profiles folder clears stale in-memory queue pointers, daily dispatched tracking, and cached switched profile ID.
  - Upgraded `DocumentTreeProfileScanner.scan` to recursively discover `_LINE_COCOS_PREF_KEY.xml` across nested subfolders up to depth `3` (with `visitedDocIds` cycle guard and lowercase sorting at each level) and added `removedCount` to `FolderImportSummary`.
  - Created fail-closed `ProfileFolderSyncer` (`sync(folders, replaceExisting = true)`), wired it into `SetupViewModel.importProfileFolders` & `deleteImportedProfile`, and updated `SetupActivity.showSelectedProfileFolder` to offer **"Ganti & sinkronkan"** (replace old profiles so vault/queue exactly mirror the selected folder) alongside **"Tambahkan saja"** (append) when profiles already exist.
  - Added unit tests in `ProfileFolderSyncTest` and `ProfileQueueTest`; bumped `app/build.gradle.kts` (`versionCode = 6`, `versionName = "0.3.1"`) and `server/releases/release.json`; synced `server/releases/apk/latest.apk` (`44.27 MB`); verified `cargo test` (`4/4` passed), `gradlew.bat testDebugUnitTest lint assembleDebug compileDebugAndroidTestKotlin --no-daemon` (**161/161** JVM unit tests across **34** suites passed with `0` failures, `0` errors, `0` skipped; `lint` `0` errors; `compileDebugAndroidTestKotlin` compiled), and `adb -s gyhmzldqo7huh6hu install -r app-debug.apk` (`Success`).
- Completed **Full UI/UX Audit & Professional Verdant Polish (`v0.4.0` / `versionCode 7`)**:
  - Extended `themes.xml` (`Theme.FinalsLR.Dialog`, `Widget.FinalsLR.DialogButton.*`) and `UiKit.kt` (`dialogBuilder`, `applyCanvasBackground`, `hairlineView`, `cardHeader`, `kpiTile`, `buttonRow`, `compactButton`, `accentSecondaryButton`, `labeledInput`, `vectorIconButton`).
  - Created `DashboardFormatter.kt` (`DashboardMetrics`, `readinessBadge`, `shouldAutoExpandReadiness`, `formatProfileFraction`, `formatVersionFooter`) + unit tests in `DashboardFormatterTest.kt`.
  - Redesigned `SetupActivity.kt` with a clear single gradient primary CTA hero card (**Tampilkan Kontrol Mengambang**) + 2-column action grids, live 2×2 KPI strip (`Profil Aktif`, `Template Siap`, `Tugas Harian`, `Screenshot Error`), auto-collapsible **Status Perangkat** (`4/4 SIAP` collapses cleanly while missing permissions auto-expand), Verdant gradient canvas (`@drawable/bg_canvas`), dark-themed dialogs/inputs/TimePickerDialog, and version footer.
  - Polished `CalibrationActivity.kt` with Verdant canvas gradient, removed legacy color helpers, `UiKit.ACCENT_PRIMARY` preview overlay with live `coordLabel` readout, 2-column action grids, and themed labeled/spinner dialogs.
  - Upgraded `FloatingOverlayService.kt` with bundled vector icons (`ic_restart`, `ic_face` with active/muted toggle state, `ic_density`, `ic_prev`, `ic_next`, centered `ImageSpan` `ic_play`/`ic_stop` on Bot toggle), unified `gated` click/alpha lock across `Button` & `ImageButton`, `UiKit.hairlineView` dividers, gradient **Pakai** CTA, and slightly roomier `220dp` HUD / `244dp` Panel widths within the landscape top-left safe zone.
  - Bumped `app/build.gradle.kts` (`versionCode = 7`, `versionName = "0.4.0"`), updated `server/releases/release.json`, and synced `server/releases/apk/latest.apk` (`44.63 MB`, `46797054` bytes, SHA-256 `bc196bee0d6651ad0448bda4e3790b460f8893deb0c5a635b2ceb4912941c3fe`).
  - Verified `gradlew.bat testDebugUnitTest lint assembleDebug compileDebugAndroidTestKotlin --no-daemon` (**165/165** JVM unit tests across **35** suites passed with `0` failures, `0` errors, `0` skipped; `lint` `0` errors / `236` warnings; `compileDebugAndroidTestKotlin` compiled) and `cargo test` in `server/` (`4/4` passed); skipped `adb install -r` because `adb devices` reported no attached devices.
- Completed **Verdant Overlay 1:1 Prototype Rewrite (`v0.4.1` / `versionCode 8`)**:
  - Added pure helper `OverlayTaskProgress.kt` (`rowsFor`, `formatElapsed`) + unit tests in `OverlayTaskProgressTest.kt`.
  - Updated `strings.xml` and `overlay_panel.xml` (added `@+id/panelClose`, `@+id/panelSwitch` **Pakai Akun**, and `@+id/panelBotToggle` **Bot: OFF/Hentikan Bot**).
  - Rewrote `FloatingOverlayService.kt` to inflate the exact Verdant XML windows (`overlay_bubble.xml` with `ProgressRingView` + `DragHandler`, bottom-centered `overlay_hud.xml` with LED + queue chip + live `MM:SS` timer + 5-button `48dp` bar, `overlay_panel.xml` with angled `Kendali` tab + 3 live `view_task_row.xml` task rows + monospace log, inline `overlay_confirm.xml`, and bottom 5-icon `overlay_dock.xml` with auto-hide during bubble bot runs + 2.5s manual blackout button) while preserving `OverlayVisibilityGate`, `OverlayOcclusion`, `PassiveTermsWatcher`, and `MascotWindow`.
  - Bumped `app/build.gradle.kts` (`versionCode = 8`, `versionName = "0.4.1"`), updated `server/releases/release.json`, and synced `server/releases/apk/latest.apk` (`44.31 MB`, `46457681` bytes, SHA-256 `b613cb4cd0047db5bf1ee5a28cd6c4b8eb84a2a0f731b582601cdaa9f27c1384`).
  - Verified `gradlew.bat testDebugUnitTest lint assembleDebug compileDebugAndroidTestKotlin --no-daemon` (**167/167** JVM unit tests across **36** suites passed with `0` failures, `0` errors, `0` skipped; `lint` `0` errors / `159` warnings; `compileDebugAndroidTestKotlin` compiled), `cargo test` in `server/` (`4/4` passed), and `adb -s gyhmzldqo7huh6hu install -r app-debug.apk` (`Success`).
- Simplified **Floating Overlay to Single-Window 2-Mode UX (`v0.4.2` / `versionCode 9`)**:
  - Replaced the 4-window Dock/HUD/Panel/Mascot stack in `FloatingOverlayService.kt` with a clean single `WindowManager` container (`FrameLayout`) toggling between a draggable **Mini Pill** (`40dp` pill with status dot, phase/timer, and active `#N · profile` label) and an expanded **`264dp` Control Card** (draggable header with `FinalsLR` + status pill + minimize `—` + close `✕`; `[ ‹ ]` / `[ › ]` profile switcher + 1-line live status/timer; conditional `3dp` progress bar; gradient **Pakai** + 1-tap **Bot: OFF / Stop Bot / Batalkan** with inline vector icons; and utility row **Restart | Setup**).
  - Disabled default `MascotWindow` attachment and redundant confirmation overlay while keeping `OverlayVisibilityGate` capture blackout, `OverlayOcclusion`, landscape top-left safe-zone parking, and `PassiveTermsWatcher` intact.
  - Bumped `app/build.gradle.kts` (`versionCode = 9`, `versionName = "0.4.2"`), updated `server/releases/release.json`, and synced `server/releases/apk/latest.apk` (`44.29 MB`, `46441301` bytes, SHA-256 `28cf6c2eb762cfc3097972948a6fefa04f400b0ceae203bd694158f5ccd274a1`).
  - Verified `gradlew.bat testDebugUnitTest lint assembleDebug compileDebugAndroidTestKotlin --no-daemon` (**167/167** JVM unit tests across **36** suites passed with `0` failures, `0` errors, `0` skipped; `lint` `0` errors / `241` warnings; `compileDebugAndroidTestKotlin` compiled) and `cargo test` in `server/` (`4/4` passed); skipped `adb install -r` because `adb devices` reported no attached devices.
- Completed **Premium Dark-Slate Modular UI Redesign (`v0.5.0` / `versionCode 10`)**:
  - Refined `colors.xml`, `bg_canvas.xml`, and `themes.xml` to a calm dark-slate palette (`#121417` canvas, `#1B1F24` grouped cards, `#181C21` top/bottom chrome, `#232830` active pills, `#282E36` `1dp` dividers, `#F1F5F9`/`#94A3B8`/`#64748B` slate text, emerald `#22D47F` accent) and added `UiKit.BG_BAR`, `groupedCard`, `rowDivider`, `dividerHairline`, `settingRow`, `solidPrimaryButton`, and `outlinedButton`.
  - Created pure state helper `SetupNavigation.kt` (`MainTab`, `FeatureTab`, `SetupNavState`, `centerActionShowsStart`) + unit tests in `SetupNavigationTest.kt`.
  - Rebuilt `SetupActivity.kt` with fixed Top App Bar (Brown avatar badge, contextual title/subtitle, readiness pill + top bar/cutout insets), fixed 3-slot Bottom Navigation Bar (`Profil` | prominent emerald `▶ Start` / `Kontrol` | `Lainnya` + nav bar insets), 4 modular per-feature tabs inside `Kontrol` (`Overlay | Auto Bot | Jadwal | Kalibrasi`) with grouped chevron settings cards + shared quick-access group (`BRANKAS PROFIL`, `UPDATE SERVER (OTA)`, `IZIN & ROOT PERANGKAT`), card-based `Profil` Vault view, and grouped `Lainnya` Settings/Permissions/OTA view.
  - Bumped `app/build.gradle.kts` (`versionCode = 10`, `versionName = "0.5.0"`), updated `server/releases/release.json`, and synced `server/releases/apk/latest.apk` (`44.32 MB`, `46473977` bytes, SHA-256 `b805bf999ac700df70239d5e055ecfeb7b6bfebf6c81e352e5ebbc8cc725a5d5`).
  - Verified `gradlew.bat testDebugUnitTest lint assembleDebug compileDebugAndroidTestKotlin --no-daemon` (**170/170** JVM unit tests across **37** suites passed with `0` failures, `0` errors, `0` skipped; `lint` `0` errors / `241` warnings; `compileDebugAndroidTestKotlin` compiled), `cargo test` in `server/` (`4/4` passed), and `adb -s gyhmzldqo7huh6hu install -r app-debug.apk` (`Success`).


- v0.7.8/code21: tombol Start halaman Kontrol berubah Stop mengikuti state bot sebenarnya (BotActivity lintas overlay/background/jadwal) dan menghentikan keseluruhan aktivitas bot; aksi Stop di notifikasi overlay dan jadwal; log evt=stop + summary. Test/lint/build offline lulus, rilis OTA lokal packVersion 10.

- v0.7.11/code24: NEW anti-diam sesudah popup dari zip log HP James (Cony-4 cleared=17 lalu idle home_giftbox:0.74177206 sampai POPUP_DISMISS_TIMEOUT; screenshot gagal membuktikan layar lobby, home_7d 0.957/home_gacha 0.984 terukur pada screenshot itu). Bukti lobby gabungan gift/7d/gacha, heartbeat idle dengan skor ketiganya, idle lobby 75 detik gagal jelas LOBBY_NOT_DETECTED, heartbeat idle-7d, titik pack Gift Box bila skor gift mendekati threshold sesudah 7D terverifikasi. Simulasi replay skor nyata 0.74177206 lulus.

- v0.7.12/code25: NEW 7D/tiket/Gift Box Accept dari zip log HP v0.7.11 (lobby terdeteksi, buka-7d tap tapi home_7d tetap 0.955-0.980 idle-7d polls 10..130, rewards_obtained berulang, SEVEN_DAY_RETURN_TIMEOUT, claimTerverifikasi=0; screenshot gagal Gift Box dialog Accept all gifts CANCEL/OK). Akar: rantai prioritas lama, home_7d usable memblokir cek close/gift/gacha. Perbaikan: semua template dicek tiap poll, verifikasi transisi+retry tap buka-7d maks 3 (SEVEN_DAY_OPEN_FAILED), rewards/glow/close tap terbatas, status terverifikasi+lobby langsung lanjut Gift Box, dialog OK didahulukan dari ACCEPT ALL (skor terukur screenshot: giftbox_header 0.9871, giftbox_accept_all 0.9848, popup_ok 0.8889), heartbeat idle-giftbox. Simulasi replay v0.7.11 gagal sebelum perbaikan, lulus sesudahnya. Rilis OTA lokal packVersion 14.
