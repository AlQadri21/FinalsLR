# Changelog FinalsLR

Catatan setiap versi: update/fitur, perbaikan, bug yang diperbaiki, dan
yang diketahui/belum teruji (termasuk status uji HP dan push/merge/OTA).
Versi terbaru di atas. Entri v0.7.5–v0.7.15 di-backfill 2026-12-11 dari
`PROGRESS.md` dan dokumen QA/audit di `docs/`.

## v0.7.24 — 2026-12-13

- versionCode: 37 · packVersion: 26
- Perbaikan audit penuh fokus HP 2340x1080/1080x2340 (James 2026-12-13:
  emulator/CLI ditinggalkan, sempurnakan APK di HP). Profil HP dan jalur
  Magisk `su -t 0` pertama tidak berubah; perilaku claim 7D dan Gift Box
  (kosong = sudah claim terminal, sisa = claim manual) tidak diubah.

### Update/Fitur

- NEW hanya memproses akun yang dicentang, sesuai urutan centang,
  termasuk akun nonaktif yang dicentang; `skipDoneToday=false` benar-benar
  mengulang akun selesai hari ini. Jalur lama "Jalankan Bot Semua Akun"
  disamakan aturannya menjadi "Jalankan NEW Akun Dicentang".
- Jadwal NEW memaksa NEW: mode lokal terakhir REROLL tidak lagi menolak
  batch diam-diam dan tidak pernah memicu REROLL. Jadwal dipasang ulang
  sesudah reboot (BOOT_COMPLETED) dan tiap aplikasi dibuka.
- Mulai REROLL di Kontrol benar-benar memulai REROLL, sesudah dialog
  konfirmasi eksplisit "REROLL akan reset sesi game saat ini…". Tombol
  overlay menyebut mode ("Mulai NEW"/"Mulai REROLL"/"Hentikan …", bukan
  "Bot: OFF"); mulai REROLL dari overlay butuh ketuk konfirmasi kedua.
- Setting REROLL dikabelkan semua dan dibaca ulang per-run: pull
  multi/satuan, folder backup, reset sesi on/off, maks percobaan, VPN,
  backup non-target; target satu sumber (`reroll_config` ↔ target store
  disinkronkan dua arah).
- Status hub/overlay dari state aktif nyata (tahap, akun, attempt,
  selesai/total, kartu terakhir), hub refresh berkala saat bot jalan,
  panel overlay status multi-baris.
- Log: semua entri teks zip + salin log per fitur disensor rahasia,
  settings.txt tanpa kunci duplikat, subtitle download menyebut
  log-rapi.txt. Kode error dipetakan ke teks manusia.
- UI: setting tampil tepat di bawah kartu pemiliknya, pill top bar
  48dp + contentDescription, badge overlay 11sp, konfirmasi hapus
  profil/log, dialog OTA tombol update positif + sync pack hanya bila
  lebih baru, jeda pasca-tukar menampilkan nilai aktif, ikon Profil
  benar, bottom nav semantics. `latest.apk` basi di root repo dihapus;
  handover hanya `server/releases/apk/latest.apk` + berkas your_files.
- CI: cek konsistensi versi (gradle ↔ manifest ↔ release.json),
  compile release Kotlin + androidTest tanpa mengklaim signature.

### Perbaikan

- PassiveTermsWatcher ikut membaca `BotActivity.isRunning`: NEW
  background/jadwal tidak lagi balapan mengetuk checkbox Terms.
- Terms REROLL disamakan disiplin NEW: satu tap checkbox, settle
  900ms, verifikasi frame segar, maks 2 tap/checkbox, Agree maks 2,
  fallback portrait hanya bila template `terms_page` terbukti. Terms NEW:
  Agree ikut settle 900ms, checkbox terverifikasi yang lepas lagi
  diketuk ulang (maks 2). Don't-show REROLL memakai PopupDismissTracker
  seperti NEW; don't-show NEW ditandai hanya sesudah tap terjadi.
- TEAM mengecek semua kandidat OCR sebelum vonis bukan-target.
- Backup reroll: screenshot needs-review dulu, game di-stop + settle
  sebelum salin, hash salinan diverifikasi terhadap sumber. Folder
  tetap `/sdcard/BackupLR` (James mengambilnya dari sana) — RISIKO:
  backup plaintext di /sdcard, aplikasi lain dengan izin storage bisa
  membacanya; jaga folder itu.
- Overlay tidak kedip tiap capture selama REROLL (matcher
  OcclusionAware seperti NEW, capture tanpa hide paksa). ACTION_SHOW
  tidak memunculkan overlay di tengah Terms; register gate tidak
  mereset hold Terms.
- VPN guard: interface tun/wg wajib state UP, dicek berkala ter-throttle
  selama attempt; putus = abort, sesudah tiket masuk needs-review.
- Root fokus HP: fallback `su`/`su 0` hanya bila emulator terdeteksi
  (720x1280/Build); di HP berhenti di `su -t 0`, penolakan Magisk diam
  tidak memicu prompt lagi. `close()` root lewat mutex.
- Signing release gagal keras bila keystore permanen absen (tidak lagi
  diam-diam debug); password dari env/file lokal di luar repo dengan
  fallback nilai lama agar build ini tetap jalan — rotasi password
  keputusan James. Keystore/signature tidak diganti.
- OTA: updater menolak downgrade APK sendiri, wajib output "Success",
  token hanya HTTPS host+port sama, redirect sesama host tetap di bawah
  base path artefak. Cleartext global dipertahankan hanya agar URL LAN
  sah tidak putus; token tetap HTTPS-only.
- Swap: mutex switcher, cek game berhenti lagi sebelum commit, journal
  korup = error eksplisit, prune backup swap (10) + screenshot gagal
  (20), screenshot gagal NEW selalu diambil walau swap tidak terjadi.

### Bug yang diperbaiki

- Checklist akun NEW tidak menyaring antrean (semua profil aktif urut id
  yang jalan), urutan centang diabaikan, akun nonaktif dicentang tidak
  jalan, skipDoneToday pajangan.
- Start REROLL di Kontrol hanya memilih mode + membuka overlay.
- Jadwal NEW ditolak diam-diam bila mode lokal terakhir REROLL.
- Setting REROLL pajangan (pull/folder/reset diabaikan, maks/VPN/backup
  dibaca sekali saat runner dibuat, target dua sumber bisa beda).
- Terms REROLL mengetuk semua checkbox 150ms berurutan + Agree langsung
  + fallback tap buta portrait; don't-show bisa toggle dua kali; TEAM
  hanya kandidat OCR pertama; backup saat game jalan tanpa hash;
  overlay kedip tiap capture; VPN tanpa state UP; status hub/overlay
  statis (attempt 0/20 terus).

### Diketahui/belum teruji

- Belum diuji di HP James untuk versi ini; belum push/merge, OTA lokal
  saja. Test 358/358 Debug dan 358/358 Release (7 baru AuditHpFixTest,
  test-first), lint lulus, compile androidTest lulus, assembleRelease
  offline sukses, tanda tangan sama fc6ec4d7…ca7, hash APK
  3c818443… cocok di manifest packVersion 26, APK langsung,
  server/releases/apk/latest.apk, dan APK di dalam server zip.
- Detektor akun kuning TIDAK ditebak: `BotModePolicy` tetap tanpa
  detektor produksi. Butuh screenshot HP James 2340x1080: lobby akun
  kuning vs lobby akun bukan kuning (indikator level terlihat jelas),
  untuk kalibrasi gate kuning.
- Juga belum dikerjakan tanpa bukti HP: threshold template baru,
  identitas popup banner animasi, bukti negatif timing render
  7D/Gift Box, lobby+popup bersamaan, tap kena overlay posisi default.
  Screenshot yang dibutuhkan: lobby kuning vs bukan kuning, popup
  banner event yang sedang tayang, Gift Box/7D saat render lambat bila
  masih gagal, dan overlay posisi default di atas lobby.
- Urutan tes HP berikutnya: install APK, cek label overlay mode NEW,
  NEW 1 akun dicentang (urutan + skipDoneToday), jadwal dengan mode
  lokal REROLL, Mulai REROLL (dialog konfirmasi, 1 attempt diawasi,
  VPN nyala), Terms saat login guest, lalu Download Log Keseluruhan.

## v0.7.23 — 2026-12-13

- versionCode: 36 · packVersion: 25
- Root emulator MuMu: root sudah On di Developer options MuMu, tapi
  tidak ada popup persetujuan dan aplikasi tetap "Root Magisk:
  Perlu Izin". Profil HP 2340x1080 dan jalur Magisk HP tidak berubah.

### Update/Fitur

- Sesi root kini dicoba berurutan: `su -t 0` (Magisk global mount
  namespace, jalur HP persis seperti sebelumnya) → `su` polos →
  `su 0`. Setiap sesi baru dibuktikan dulu dengan probe `id`
  (`uid=0(root)`) sebelum perintah asli dikirim; sesi yang terbukti
  root dipakai persisten seperti sebelumnya.
- Fallback hanya bila sesi sebelumnya terbukti tidak bekerja: gagal
  start, EOF sebelum sentinel (su emulator tidak mengenal flag
  `-t`), atau shell bukan root. Penolakan izin eksplisit
  ("Permission denied" dan sejenisnya) tidak di-fallback — jalur lain
  tidak boleh melewati keputusan pengguna — dan probe timeout juga
  tidak di-fallback karena popup persetujuan bisa sedang menunggu.
- Log mencatat jalur aktif dan alasan fallback:
  `root-jalur aktif=magisk-global`,
  `root-jalur aktif=su-polos fallback-dari=magisk-global
  alasan=flag-tidak-dikenal`, `root-jalur ditolak=magisk-global
  alasan=izin-ditolak tanpa-fallback`.
- Baris Pengaturan menjadi "Root (Magisk/Emulator)" dengan subjudul
  jalur aktif; mengetuknya menutup sesi lama (bila bot tidak jalan)
  dan memeriksa root ulang, sehingga permintaan `su` baru terkirim
  dan popup Superuser bisa muncul. Status Aktif bila `uid=0`
  terbukti dari jalur mana pun.
- Audit perintah root lain: `screencap`, `input tap/swipe/keyevent`,
  `am`, `pm`, `pidof`, `dumpsys`, `sha256sum`, path
  `/data/user/0/com.linecorp.LGRGS/...` semuanya perintah Android
  standar, tidak khusus Magisk, jadi tidak diubah untuk emulator.

### Perbaikan

- `docs/emulator-720p.md`: MuMu Developer options > Enable root On,
  tidak perlu Magisk Manager, popup persetujuan mungkin tidak muncul
  karena root MuMu langsung diberikan lewat jalur su-polos.

### Bug yang diperbaiki

- Root emulator tidak pernah aktif karena satu-satunya jalur sesi
  adalah `su -t 0` khusus Magisk; su bawaan MuMu mati sebelum shell
  root terbuka, jadi tidak ada popup dan status selalu Perlu Izin.
- Baris Root di Pengaturan dulu hanya menampilkan toast dan tidak
  memicu permintaan root ulang.

### Diketahui/belum teruji

- Belum diuji di MuMu asli James maupun HP untuk versi ini; jalur
  Magisk HP dikunci test (dicoba pertama, tanpa fallback bila
  berhasil, penolakan tidak di-bypass) dan simulasi NEW/REROLL +
  regresi profil HP tetap lulus. Test 351/351 Debug dan 351/351
  Release (6 baru), lint lulus, assembleRelease offline sukses,
  tanda tangan sama fc6ec4d7…ca7, hash APK 8c134157… cocok di
  manifest packVersion 25, APK langsung, server/releases/apk/
  latest.apk, dan APK di dalam server zip. Sesudah install: buka Pengaturan,
  ketuk baris Root (Magisk/Emulator), status harus Aktif dengan
  jalur su-polos, lalu lanjut izin overlay + baterai.
- Akses `/data/user/0/<package-game>` lewat su polos emulator belum
  terbukti di MuMu asli; bila swap profil gagal di emulator, kirim
  zip log (baris `root-jalur` menunjukkan jalur yang dipakai).
- Belum push/merge, OTA lokal saja.

## v0.7.22 — 2026-12-13

- versionCode: 35 · packVersion: 24
- Dukungan emulator laptop James 720x1280 / 1280x720, 240 dpi,
  sebagai profil tambahan. Profil HP 2340x1080 / 1080x2340 tetap
  default dan berperilaku persis v0.7.21.

### Update/Fitur

- Profil emulator terdeteksi otomatis dari ukuran frame capture
  (persis 1280x720 landscape / 720x1280 portrait). Frame di-stretch
  anisotropik ke kanvas kanonik HP 2340x1080 / 1080x2340 sehingga
  seluruh template, ROI, geometri, dan logika NEW/REROLL lama jalan
  apa adanya; tap/swipe dipetakan balik ke koordinat emulator di
  `RootInputController`, termasuk Terms portrait 720x1280. Region
  oklusi overlay dipetakan ke koordinat kanonik. Pendekatan profil
  kedua dengan template turunan ditolak karena menggandakan template
  + rules/geometri dan membuka peluang regresi jalur HP.
- Log rapi mencatat `profil-layar aktif=1280x720` saat profil
  berubah, tiap `tap-emulator`/`swipe-emulator` dengan titik
  emulator + kanonik, dan `error-emulator` (profil, state, tahap,
  layar, kode error) saat NEW gagal di emulator. Ekspor log
  mencatat profil aktif + densityDpi di settings.txt/device.txt.
- Screenshot error diambil dari frame perangkat apa adanya: di
  emulator 1280x720/720x1280 asli (bukan upscale) untuk kalibrasi,
  masuk Download Log Keseluruhan seperti sebelumnya, dicatat
  `screenshot-error berkas=... ukuran=... state=... error=...`.
  Di HP hasilnya identik dengan sebelumnya.
- Panduan setting + urutan tes emulator di `docs/emulator-720p.md`;
  script pengukuran skor template sintetis yang bisa diulang di
  `tools/measure_emulator_720p.py`.

### Perbaikan

- Frame aspek 13:6 ukuran selain HP kini tap-nya dipetakan balik ke
  ukuran perangkat sebenarnya (sebelumnya tap diteruskan dalam
  koordinat kanonik). Profil HP persis tidak terpengaruh (identity).

### Bug yang diperbaiki

- Tidak ada bug HP yang diperbaiki di versi ini; murni tambahan
  profil emulator. Regresi profil HP dikunci test: pemetaan HP
  identity, tap HP diteruskan persis, simulasi NEW/REROLL lama tetap
  lulus.

### Diketahui/belum teruji

- Emulator BELUM terkalibrasi dan belum diuji di emulator asli.
  Aspek 16:9 berbeda dari HP 13:6: layout asli game bisa berbeda
  dari hasil stretch (UI menempel tepi), jadi template/titik tetap
  bisa meleset. Skor sintetis roundtrip screenshot HP
  2340->1280x720->2340 untuk template yang ada di layar: tutup_popup
  0,999, home_7d 0,978, giftbox_header 0,999, giftbox_accept_all
  0,998, rewards_obtained 0,997, new_players_glow 0,987, popup_ok
  0,893 — batas atas, bukan bukti layout emulator sama. Perlu
  screenshot emulator asli (lobby, Terms, 7D, Gift Box) + zip log
  dari tes NEW 1 akun diawasi untuk kalibrasi.
- APK tetap arm64-v8a; emulator harus mendukung aplikasi ARM64
  (translasi ARM MuMu/LDPlayer). Bila install gagal
  INSTALL_FAILED_NO_MATCHING_ABIS perlu build x86_64 terpisah.
- Overlay pada 240 dpi memakai dp Android seperti biasa; ukuran
  relatifnya terhadap lebar 720px lebih besar daripada di HP.
- Belum uji HP untuk versi ini (perilaku HP dikunci test regresi),
  belum push/merge, OTA lokal saja.

## v0.7.21 — 2026-12-13

- versionCode: 34 · packVersion: 23
- Dua perbaikan laporan James 2026-12-13 dalam satu versi: overlay
  NEW menghalangi layar Terms of Use, dan audit keseluruhan NEW
  karena di lobby bot klik Gift Box keluar-masuk berulang. Perilaku
  7D yang sudah benar (claim tiket bila bisa di-claim) tidak diubah.

### Update/Fitur

- Overlay hilang sepanjang layar Terms of Use, seperti pola
  `PassiveTermsWatcher` yang sudah menyembunyikan overlay untuk
  seluruh sesi Terms-nya: `OverlayVisibilityGate` kini punya hold
  sesi (`acquireHidden`/`releaseHidden`, depth counter yang sama
  dengan hide sesaat), bot utama NEW menahan overlay sembunyi sejak
  Terms terdeteksi sampai 2 poll berturut-turut tanpa Terms, lalu
  overlay muncul lagi otomatis dengan status yang sama (tombol Stop
  kembali terjangkau). Run selesai/gagal/dihentikan selalu
  memunculkan lagi overlay (`finally` di `run()`).
- Log rapi mencatat `terms-overlay-sembunyi` /
  `terms-overlay-muncul` (bot utama dan watcher) supaya jelas kenapa
  overlay hilang, serta keputusan Gift Box
  `giftbox-kosong-sudah-claim`, `giftbox-sisa-claim-manual`, dan
  `giftbox-selesai` dengan bukti skor template
  header/accept-all/OK.
- Hasil terminal Gift Box baru `LEFTOVER_MANUAL_CLAIM`
  (`GiftBoxState`/`GiftBoxOutcome` di `BotContract.kt`): sisa isi
  sesudah Accept All + OK terverifikasi dicatat untuk claim manual
  oleh James, tahap dianggap selesai, bot lanjut ganti akun.

### Perbaikan

- Gift Box kosong = sudah di-claim = terminal selesai sekali jalan:
  header Gift Box terbuka tapi Accept All tidak ada (2 poll, untuk
  lag render) atau Accept All abu, atau OCR 0/200, semuanya
  `EMPTY_NO_PENDING`, ditutup sekali, tidak dibuka lagi, tidak
  ditandai gagal.
- Buka ulang Gift Box hanya bila popup sesudah lobby terbukti
  menghalangi (header Gift Box TIDAK terbuka), maks 2x
  (`MAX_GIFTBOX_REOPENS`, tercatat `popup-sesudah-lobby
  tutup=x/2` dan `giftbox-buka-ulang tap=x maks=3`); sesudah itu
  gagal tertutup `GIFTBOX_POPUP_BLOCKED`, bukan loop/idle.
- Audit loop NEW keseluruhan (login, Terms, popup, lobby, 7D,
  Gift Box, claim, ganti akun): login maks 6 tap, Terms maks 16
  aksi/2 tap checkbox/2 Agree/2 scroll, popup maks 3 tutup per
  popup + 40 tap + budget loading/popup terpisah, 7D maks 3 buka/
  2 glow/3 GET/2 rewards/3 tutup/3 cek + deadline 60 detik,
  Gift Box maks 3 Accept/3 OK/2 rewards + deadline 30 detik.
  Semua titik lain sudah terbatas; satu-satunya keluar-masuk
  tanpa bukti baru adalah Gift Box di atas.

### Bug yang diperbaiki

- Overlay NEW menghalangi Terms: dulu overlay hanya disembunyikan
  sesaat saat tap checkbox/Agree lalu muncul lagi selama settle
  900ms/capture, menghalangi checkbox/Agree dan kedip tiap tap.
  Kini hilang sekali sepanjang sesi Terms, muncul lagi sesudahnya,
  tanpa regresi anti-kedip v0.7.13 (hide bersarang di dalam hold
  sesi tidak memunculkan overlay).
- Gift Box keluar-masuk di lobby: X pada Gift Box yang sudah
  terbuka (header 0.976, accept_all 0.399 di log HP 2026-12-12
  06:17) dianggap popup sesudah lobby, sehingga bot tutup -> buka
  lagi berulang 3x lalu `GIFTBOX_OPEN_TIMEOUT`. Kini keadaan itu
  kosong/sudah claim dan selesai; sisa isi sesudah claim juga
  tidak lagi di-Accept All berulang sampai `GIFTBOX_CLAIM_TIMEOUT`.

### Diketahui/belum teruji

- Belum uji HP: jalankan NEW 1 akun, perhatikan overlay hilang
  saat Terms dan muncul lagi sesudahnya, Terms tetap tercentang
  benar sekali per checkbox lalu Agree; di lobby Gift Box dibuka
  sekali, kosong langsung selesai, sisa isi tercatat
  `giftbox-sisa-claim-manual` untuk claim manual. Kirim Download
  Log Keseluruhan bila ada yang berhenti.
- Verifikasi: unit test 339/339 Debug+Release (5 baru: hold sesi
  overlay, overlay Terms hilang-muncul, overlay pulih saat Terms
  gagal, Gift Box kosong tidak dibuka ulang, sisa Gift Box tidak
  di-Accept ulang), lint lulus, `assembleRelease` offline sukses,
  tanda tangan sama `fc6ec4d7…ca7`, hash APK `3619176b…` cocok di
  manifest packVersion 23 (57 template), APK langsung, dan APK di
  server zip.
- Belum push/merge, OTA lokal saja (branch masih di v0.7.13 commit
  `f1e10694`; v0.7.14–v0.7.21 menunggu jawaban push James).

## v0.7.20 — 2026-12-12

- versionCode: 33 · packVersion: 22
- Perbaikan Terms of Use NEW: checkbox ditekan sekali lalu diverifikasi
  tercentang dari frame segar sebelum tap berikut/Agree (settle 900ms,
  lantai 600ms, langit 2.000ms; config OTA lama 150ms tidak bisa lagi
  mempercepat). v0.7.19 adalah versi log rapi agen lain; Terms menyusul
  di versi ini sesuai catatan CHANGELOG v0.7.19.

### Update/Fitur

- Setiap aksi Terms kini dicatat di BotLog sebagai keputusan
  (`terms-centang`, `terms-terverifikasi-tercentang`, `terms-centang-ulang`,
  `terms-agree`, `terms-gagal`) dengan titik + status, dalam format log
  rapi v0.7.19 — bukan lagi hanya "Tap (x,y)" mentah.
- Identitas per-checkbox stabil `termsCheckboxKey` (grid 64px) dipakai
  bot utama dan `PassiveTermsWatcher` supaya tap, verifikasi, dan retry
  selalu merujuk checkbox yang sama.

### Perbaikan

- `termsCheckboxDelayMs` default 150ms → 900ms dan dicap 600–2.000ms di
  kode (`server/releases/bot-config.json` ikut 150 → 900) supaya config
  OTA lama tidak bisa lagi mempercepat tap Terms.
- `tryHandleTermsOfUse` (`LineRangersAutoBot.kt`): satu tap per checkbox,
  lalu tunggu verifikasi; satu pengamatan "masih belum tercentang"
  dianggap bacaan basi (aksi `VERIFY_WAIT`), tap ulang hanya sesudah
  dua pengamatan segar berturut-turut, maks 2 tap per checkbox lalu
  gagal tertutup `TERMS_CHECKBOX_NOT_VERIFIED`; Agree hanya bila semua
  checkbox terverifikasi tercentang, maks 2 tap lalu
  `TERMS_AGREE_NOT_CONFIRMED`; scroll tidak lagi menghapus riwayat
  centang terverifikasi.
- `PassiveTermsWatcher.kt`: disiplin yang sama (verifikasi + settle +
  maks tap + log keputusan); sebelumnya watcher mengetuk Terms tanpa
  log sama sekali dan tanpa verifikasi.

### Bug yang diperbaiki

- Terms of Use: bot mengetuk terlalu cepat/double-click sehingga
  checkbox tidak tercentang (log HP 2026-12-12 06:15: titik yang sama
  ditekan berulang, Agree ditekan 4x tanpa hasil). Penyebab terbukti di
  simulasi: jeda 150ms + tap ulang tanpa verifikasi pada checkbox yang
  adalah toggle sehingga tap kedua mematikan centang pertama.
- Dedupe jalur ganda: bot utama dan watcher kini memakai identitas
  checkbox dan aturan verifikasi yang sama, sehingga tidak ada lagi
  dua jalur yang mengetuk tanpa koordinasi.

### Diketahui/belum teruji

- Belum uji HP: uji 1 akun, perhatikan Terms — tiap checkbox ditekan
  sekali, tunggu sebentar, terverifikasi tercentang, lalu Agree sekali.
  Bila berhenti `TERMS_CHECKBOX_NOT_VERIFIED`/`TERMS_AGREE_NOT_CONFIRMED`,
  kirim Download Log Keseluruhan (baris `terms-*` menunjukkan titik +
  status).
- Gift Box `GIFTBOX_OPEN_TIMEOUT` dari log 2026-12-12 06:17 bukan bagian
  versi ini dan belum diperbaiki.
- Belum push/merge, OTA lokal saja (branch masih di v0.7.13 commit
  `f1e10694`; v0.7.14–v0.7.20 menunggu jawaban push James).

## v0.7.19 — 2026-12-12

- versionCode: 32 · packVersion: 21
- Format log yang mudah dibaca manusia; logika bot tidak berubah
  (popup/7D/Gift Box/Terms sama seperti v0.7.18). Perbaikan Terms
  DITUNDA dan menyusul di v0.7.20.

### Update/Fitur

- Log rapi (`ReadableLog.kt`, pure Kotlin tanpa Android): keputusan bot
  kini tertulis `Login | Tekan Guest Login | OK | login_guest 0.82`
  (tahap label Indonesia, aksi slug jadi kata manusia, hasil OK/Gagal/
  info, evidence `template:0.968` jadi `template 0.97`, semua skor 0.0
  jadi `tidak ada bukti lobby`).
- `StateLog.formatReadable`/`summaryReadable`: output utama format rapi
  dengan evt ringkas menempel di belakang (`[evt=decision mode=NEW
  goal=login screen=LOGIN_GUEST action=tekan-guest-login]`) agar tetap
  bisa di-grep/di-parse; `StateLog.format`/`summary` lama tidak berubah.
- `NewAwareness`/`RerollAwareness.decisionLog`/`summaryLog` memakai
  format rapi; stop keseluruhan (`BotActivity`) dan ringkasan jadwal
  (`TaskWorker`) juga memakai format rapi. Ringkasan jadwal/overlay
  `OverlayController` masih format lama (sengaja tidak disentuh; tetap
  dikonversi saat ekspor).
- Download Log Keseluruhan kini berisi `log-rapi.txt`: header ringkasan
  (run, akun, ringkasan terakhir per fitur, durasi, jumlah popup/claim)
  lalu semua baris kronologis format rapi; heartbeat berurutan yang
  sama digabung (`06:15:28–06:16:09 NEW | Popup | Menunggu | idle 30x`).
  File lama (applog/script-log/new-log/reroll-log/settings/summary/
  errors) tetap ada dan isinya tidak berubah.
- Baris berisi token/kredensial/nama file profil disensor jadi
  `<rahasia>` di log rapi.

### Perbaikan

- Baris log lama (format `evt=decision ... pending=[...]`) bisa
  dikonversi ke format rapi lewat `ReadableLog.readableLine` tanpa
  mengubah file log asli; baris non-evt (Start mode=, Tap (...),
  Template match=) dipertahankan apa adanya.
- Transisi tercatat rapi (`Lobby -> Gift Box | ...`).

### Bug yang diperbaiki

- Tidak ada perbaikan logika bot di versi ini; hanya format log.

### Diketahui/belum teruji

- Catatan rilis: TIDAK ada APK v0.7.19 terpisah. Saat versi ini
  selesai, tree sudah berisi perbaikan Terms v0.7.20 (agen paralel),
  sehingga APK code32 dari tree itu akan diam-diam mengandung
  perbaikan Terms — build code32 yang sempat disiapkan di salinan
  terpisah DIBATALKAN. Log rapi v0.7.19 dikirim bersama v0.7.20
  (code33, APK hash `e1df68da…`, tanda tangan `fc6ec4d7…ca7`).
- Belum uji HP: format rapi baru tertulis di bot.log sesudah update;
  log lama di HP tetap terbaca lewat konversi `log-rapi.txt` saat ekspor.
- Perbaikan Terms DITUNDA ke v0.7.20 (James melaporkan bot mengetuk
  terlalu cepat/double-click sehingga checkbox Terms tidak tercentang).
- 4 unit test Terms sempat gagal pada satu run lalu lolos pada run
  ulang (flaky, bergantung waktu: `LineRangersAutoBotTest`
  doesNotDoubleTapCheckboxWhenFreshDetectionStillShowsUnchecked,
  stuckTermsScreenFailsWithTermsAcceptTimeout,
  staleUncheckedReadingDoesNotRetapCheckboxBeforeVerification, dan
  `PassiveTermsWatcherTest`
  doesNotToggleCheckboxOffWhenFreshDetectionStillShowsUnchecked) —
  perbaikan Terms tetap dijadwalkan v0.7.20.
- Belum push/merge; OTA lokal saja (APK + server zip di
  `~/workspace/your_files/`).

## v0.7.18 — 2026-12-11

- versionCode: 31 · packVersion: 20
- Menggabungkan v0.7.17 (audit UI/UX Pro Max, jarak tombol overlay 8dp,
  target sentuh ikon 48dp, dialog target reroll error inline).

### Update/Fitur

- Pemisahan NEW/REROLL sebagai dua fitur yang berdiri sendiri sesuai
  design arah A yang disetujui James (preview
  `finalslr-redesign-preview.html`).
- Config terpisah tersimpan lokal: `NewConfig` (prefs `new_config`:
  daftar akun NEW tercentang + urutan, claim 7D, claim Gift Box, popup
  handling, skipDoneToday, jadwal NEW) dan `RerollFeatureConfig`
  (prefs `reroll_config`: targets reuse `RerollTargetStore`, maxAttempts
  default 20, pullMode multi/satuan, backupFolder, backupNonTarget,
  requireVpn, resetSession). Migrasi aman dari nilai lama
  (`AutoBotConfig`/RerollConfig hardcode/targets lama) tanpa reset
  diam-diam; nilai rusak kembali ke default.
- Hub Kontrol dua kartu FITUR NEW / FITUR REROLL: status 20sp di atas
  judul, tahap (stepper), progres, Start/Stop 48dp per fitur, tombol
  Setting per fitur. MID/PROGRES tetap terkunci fail-closed.
- Setting NEW dan Setting REROLL sebagai section terpisah: NEW berisi
  checklist akun (centang per akun + urutan), toggle claim 7D / claim
  Gift Box / skipDoneToday, dan kartu Jadwal NEW (NEW-only); REROLL
  berisi target, maxAttempts 1–100, pull multi/satuan, folder backup,
  resetSession, dan info "Jadwal REROLL: Mati, manual saja".
- Run gate satu bot: source dibedakan `overlay-new` / `overlay-reroll` /
  `jadwal-new`; fitur lain ditolak dengan alasan tertulis di UI dan log
  ("Terkunci — <fitur> tidak bisa jalan karena <fitur> sedang
  berjalan"). Stop satu fitur tidak mematikan setting/progres/log fitur
  lain.
- Log terpisah per fitur: tag NEW/REROLL di BotLog/StateLog, filter
  "Lihat Log NEW" / "Lihat Log REROLL" di layar Log, dan Download Log
  Keseluruhan kini juga berisi `new-log.txt` dan `reroll-log.txt`
  (entri lama tidak berubah).
- Overlay per fitur: `OverlayState` membawa mode + field per fitur
  (NEW: stage, activeAccount, doneToday, claim7d, claimGiftBox;
  REROLL: stage, attempt/maxAttempts, targets, lastCard, pullMode,
  backupFolder). Pill + panel hanya menampilkan fitur aktif beserta
  setting turunannya; fitur lain hanya "Terkunci — … sedang berjalan"
  dan tombol Stop fitur aktif saja. Render tetap hanya saat state
  berubah (anti-kedip dipertahankan).
- Toggle claim 7D / Gift Box di NEW benar-benar ditaati bot: 7D mati
  = tahap 7D dilewati terverifikasi dan langsung ke Gift Box; Gift Box
  mati = tahap Gift Box dilewati terverifikasi. Default keduanya hidup
  sehingga perilaku lama tidak berubah.

### Perbaikan

- Hierarki status > judul di kartu fitur, spacing konsisten token,
  copy spesifik manusiawi di state kosong/error Setting NEW (tidak ada
  akun dicentang) dan Setting REROLL (target kosong).
- Jadwal tetap NEW-only di dua lapis (TaskWorker + runner); REROLL
  tidak punya jadwal dan tidak bisa dipicu jadwal.

### Bug yang diperbaiki

- `OverlayController.startReroll` sebelumnya memakai
  `ProfileId("reroll")` semu; kini memakai run gate per fitur dengan
  config REROLL asli.
- `NewConfigStore.decode` sebelumnya meng-clamp
  `maxPopupCloseAttempts` di luar rentang menjadi 1; kini kembali ke
  default 3.

### Diketahui/belum teruji

- Belum uji HP: hub dua kartu, checklist akun NEW, toggle 7D/Gift Box,
  run gate (NEW jalan lalu REROLL ditolak), overlay per fitur, log
  terpisah. Belum push/merge; OTA lokal saja.
- Test 314/314 Debug+Release (285 lama + 29 baru), lint/build lulus,
  tanda tangan sama (`fc6ec4d7…ca7`), hash APK `f0fbfe79…`.
- Catatan lingkungan: Gradle di VM ini butuh
  `-Djava.net.preferIPv4Stack=true` (launcher + daemon + test worker
  via `_JAVA_OPTIONS`); tanpa itu daemon dan test executor gagal
  berkomunikasi lewat loopback.

## v0.7.17 — 2026-12-11

- versionCode: 30 · packVersion: 19

### Update/Fitur

- Audit ulang UI/UX memakai UI UX Pro Max (audit v0.7.15 melewatkannya),
  laporan di `docs/audit-uiux-pro-max-0.7.17.md`.

### Perbaikan

- Jarak antar tombol header overlay 2dp menjadi 8dp (target tetap 48dp).
- Default tombol ikon vektor 34dp menjadi 48dp agar tidak regresi.
- Dialog target reroll: nama invalid/duplikat menampilkan error inline dan
  dialog tetap terbuka, input tidak hilang.

### Bug yang diperbaiki

- Error form target reroll sebelumnya hanya toast dan dialog tertutup.

### Diketahui/belum teruji

- Belum uji HP (font terbesar/TalkBack), belum push/merge, OTA lokal saja.

## v0.7.16 — 2026-12-11

- versionCode: 29 · packVersion: 18

### Update/Fitur

- Target reroll bisa diganti di aplikasi: Kontrol > TARGET REROLL untuk
  tambah, ubah, dan hapus nama target, plus reset ke bawaan pack.
- Daftar target tersimpan lokal di aplikasi dan tidak ditimpa update APK
  maupun sinkron Bot Pack; bawaan awal tetap izuku/katsuki/shoto dari pack
  selama belum pernah diedit.
- Bot REROLL memakai daftar itu untuk vonis kartu pertama dan nama folder
  backup (mis. "Izuku Midoriya" menjadi `izuku-midoriya`), dan mencatat
  target aktif di log saat run mulai.

### Perbaikan

- Pencocokan OCR target mengabaikan huruf besar/kecil, spasi, dan tanda
  baca; nama yang cocok dikembalikan sesuai ejaan catatan pengguna.
- Daftar target kosong menolak REROLL sebelum reset sesi
  (`REROLL_TARGET_EMPTY`), bukan jalan diam-diam tanpa target.

### Bug yang diperbaiki

- Target reroll sebelumnya terkunci di pack (izuku/katsuki/shoto);
  menggantinya harus menunggu update aplikasi/pack.
- Nama folder backup target sebelumnya membuang spasi dan memakai
  fallback "izuku" bila label kosong.

### Diketahui/belum teruji

- Belum uji HP: edit target di Kontrol, run REROLL dengan target custom,
  dan daftar kosong. Belum push/merge; OTA lokal saja.
- Test 285/285 Debug+Release, lint/build lulus, tanda tangan sama
  (`fc6ec4d7…ca7`), hash APK `bb3d600f…`.

## v0.7.15 — 2026-12-11

- versionCode: 28 · packVersion: 17

### Update/Fitur

- CI GitHub Actions: test + lint + build debug + cargo test, tanpa secret
  signing.
- Gerbang jalan tunggal: overlay dan jadwal saling menolak bila bot lain
  sedang berjalan.

### Perbaikan

- Jadwal harian NEW-only; mode REROLL ditolak sebelum runner disentuh.
- Impor folder yang sebagian gagal tidak menghapus profil lama;
  cancellation diteruskan.
- OTA: Authorization hanya ke scheme+host yang sama, downgrade pack
  ditolak, staging dibatasi dan id duplikat ditolak.
- OCR mengembalikan teks penuh walau ada elemen confidence rendah, ada
  timeout, bitmap tidak di-recycle sebelum ML Kit selesai.
- REROLL abort/timeout sesudah tiket ditarik wajib arsip needs-review
  sebelum reset.
- Tap attendance 7D hanya bila panel terbukti.
- UI: kontras teks tersier 5.50:1 (WCAG AA), target sentuh overlay 48dp,
  semantik aksesibilitas baris pengaturan, label Start menjadi Overlay,
  safe-area cutout.

### Bug yang diperbaiki

- Kritis: jadwal harian bisa menjalankan REROLL dan me-reset sesi akun
  bila mode terakhir REROLL.
- Overlay dan jadwal bisa berjalan bersamaan.
- Satu elemen OCR confidence rendah membatalkan seluruh teks.
- Abort sesudah gacha membuang akun tanpa arsip.
- Impor folder sebagian gagal bisa menghapus profil lama.
- Token OTA ikut redirect lintas host; pack bisa downgrade.
- Target sentuh overlay 34–44dp di bawah standar 48dp; kontras
  `text_tertiary` 3.48:1 gagal WCAG AA; label Start menyesatkan.

### Diketahui/belum teruji

- Belum uji HP. Belum push/merge; OTA lokal saja. CI belum pernah jalan
  di GitHub.
- Roadmap: detektor akun kuning (butuh screenshot kalibrasi HP), Gift Box
  multi-frame, scheduler boot/doze, migrasi Room, manifest OTA
  bertanda tangan, alpha-mask template, MID/PROGRES.
- Test 277/277 Debug+Release, lint/build lulus, tanda tangan sama.

## v0.7.14 — 2026-12-11

- versionCode: 27 · packVersion: 16

### Update/Fitur

- Kontrak transisi state tunggal `BotContract`: log
  `evt=transition … from=… to=… action=… evidence=… result=…`.
- State Gift Box eksplisit: EMPTY_NO_PENDING / PENDING / CONFIRM_DIALOG /
  CLAIMED_VERIFIED, dengan hasil terminal `GiftBoxOutcome`.
- Vonis REROLL `RerollVerdictPolicy`: PASS / FAIL_CONFIRMED / UNKNOWN.

### Perbaikan

- Gift Box ambigu gagal jelas `GIFTBOX_NEEDS_REVIEW` dan tidak ditandai
  selesai.
- Hasil REROLL belum terbaca menjadi UNKNOWN_NEEDS_REVIEW: akun diarsip
  label `needs-review`, sesi berhenti, tidak di-reset/dibuang.

### Bug yang diperbaiki

- OCR tak konsisten sebelumnya divonis bukan target (akun jelek), dan OCR
  kosong sesudah relog habis berujung reset.
- Hasil terminal Gift Box sebelumnya tidak dibedakan kosong/pending/claimed.

### Diketahui/belum teruji

- Belum uji HP. Belum push/merge; OTA lokal saja.
- Ditunda: migrasi Room attempt/session dan refactor enam modul.
- Test 263/263 Debug+Release, lint/build lulus, tanda tangan sama.

## v0.7.13 — 2026-12-11

- versionCode: 26 · packVersion: 15

### Update/Fitur

- Panel 7D dibedakan NEW PLAYERS (Attendance Day, scan warna 7 slot
  tiket, tiket biru jenuh = claimable ditekan, GO tidak ditekan) vs
  COMEBACK PLAYERS (Login streak, template `comeback_get_yellow`, GET
  kuning misi selesai ditekan).
- Gift Box: Accept All → OK → "All gifts accepted." → tutup; dialog
  unclaimed gift ditangani.

### Perbaikan

- Overlay tidak kedip: capture tanpa blackout, render hanya saat state
  berubah.

### Bug yang diperbaiki

- ROI glow lama x700–1200 tidak mencakup slot attendance Day3+, dan
  template glow juga match di tiket abu-abu sehingga claimable tidak
  terbedakan.
- Tap rewards menekan teks "Rewards obtained", bukan tombol OK.
- Overlay berkedip karena disembunyikan 45ms tiap capture poll 80ms.

### Diketahui/belum teruji

- Simulasi NEW/COMEBACK lulus; belum uji HP akun NEW + COMEBACK.
- Kode teks ter-push ke GitHub branch `feat/reroll-external-swap-and-flow`
  commit `f1e10694`; belum merge ke main, APK + template PNG belum
  ter-upload sehingga OTA belum live.
- Test 260/260, lint/build lulus, tanda tangan sama.

## v0.7.12 — 2026-12-11

- versionCode: 25 · packVersion: 14

### Update/Fitur

- Heartbeat `idle-giftbox` dengan skor header/accept/OK.

### Perbaikan

- Fase 7D: semua template dicek tiap poll, tidak ada yang memblokir.
- Tap buka-7D diverifikasi, retry maks 3x lalu gagal jelas
  `SEVEN_DAY_OPEN_FAILED`; panel dikenali dari tombol X.
- Status 7D terverifikasi + bukti lobby langsung lanjut Gift Box.
- Dialog "Accept all gifts?" OK didahulukan dari ACCEPT ALL yang masih
  terlihat di belakangnya.

### Bug yang diperbaiki

- `home_7d` yang tetap match memblokir cek close/gift/gacha, sehingga
  panel 7D tidak pernah ditutup dan lobby sesudah 7D tidak terdeteksi
  (`SEVEN_DAY_UNVERIFIED`/`SEVEN_DAY_RETURN_TIMEOUT`, claim 0 di uji HP
  v0.7.11).

### Diketahui/belum teruji

- Simulasi replay log v0.7.11 gagal sebelum perbaikan, lulus sesudahnya;
  belum uji HP versi ini saat dirilis (kemudian screenshot James
  menunjukkan panel NEW/COMEBACK perlu dibedakan, ditangani v0.7.13).
- Belum push/merge; OTA lokal saja.
- Test 256/256, lint/build lulus, tanda tangan sama.

## v0.7.11 — 2026-12-11

- versionCode: 24 · packVersion: 13

### Update/Fitur

- Bukti lobby gabungan: `home_giftbox` atau `home_7d` atau `home_gacha`.
- Heartbeat idle mencatat skor ketiga template lobby; heartbeat `idle-7d`.

### Perbaikan

- Idle tanpa lobby 75 detik gagal jelas `LOBBY_NOT_DETECTED`.
- Gift Box dengan skor mendekati threshold tetap dibuka dari titik pack
  sesudah 7D terverifikasi.

### Bug yang diperbaiki

- Bot sudah di lobby tetapi skor Gift Box 0,7417 (badge NEW menutupi
  ikon) di bawah threshold 0,80, sehingga lobby tidak pernah terverifikasi
  dan bot diam idle sampai timeout popup.

### Diketahui/belum teruji

- Simulasi replay skor nyata 0,74177206 lulus. Uji HP versi ini: lobby
  terdeteksi, tetapi fase 7D gagal (ditangani v0.7.12).
- Belum push/merge; OTA lokal saja.
- Test 253/253, lint/build lulus, tanda tangan sama.

## v0.7.10 — 2026-12-11

- versionCode: 23 · packVersion: 12

### Update/Fitur

- Checklist NEW menjadi login → popup → lobby → 7d → tiket → gift-box →
  claim → ganti-akun: kalender 7D dibuka dulu dan tiket diklaim sebelum
  Gift Box.
- Popup yang muncul lagi sesudah lobby ditutup, lalu Gift Box dibuka lagi.

### Perbaikan

- Ikon Gift Box dicek tiap poll juga saat banner ada; lobby terlihat =
  tidak menunggu banner habis.
- LOGIN terverifikasi saat popup pertama terlihat, checklist maju.
- Heartbeat idle membawa skor `home_giftbox` dan state UNKNOWN, bukan
  POPUP basi.
- Gift Box ditahan sampai status 7D terverifikasi; tidak terbaca/tidak
  ditemukan = cek ulang terbatas lalu berhenti aman
  (`SEVEN_DAY_UNVERIFIED`/`SEVEN_DAY_NOT_FOUND`).

### Bug yang diperbaiki

- Popup tertutup 20+ di uji HP v0.7.9 tetapi lobby tidak pernah
  terdeteksi dan goal tetap login, karena Gift Box hanya dicek bila tidak
  ada popup.

### Diketahui/belum teruji

- Audit + simulasi trial-and-error lulus sebelum build. Uji HP versi ini:
  popup selesai tetapi bot diam tidak membuka 7D/Gift Box (ditangani
  v0.7.11).
- Belum push/merge; OTA lokal saja.
- Test 250/250, lint/build lulus, tanda tangan sama.

## v0.7.9 — 2026-12-11

- versionCode: 22 · packVersion: 11

### Update/Fitur

- Download Log Keseluruhan: satu zip berisi applog.txt, script-log.txt,
  settings.txt, device.txt, templates.txt, summary.txt, errors.txt, dan
  screenshot gagal terakhir bila ada (tanpa token/kredensial/isi profil).
- Log state per popup dengan bukti template:skor.

### Perbaikan

- Budget loading 180s terpisah dari budget popup aktif 120s yang
  diperpanjang progres nyata; boot 45s → 90s.
- Identitas popup (template + posisi + hash banner): checkbox don't-show
  sekali per popup yang sama, popup diverifikasi hilang, tutup maks 3x
  lalu `POPUP_CLOSE_FAILED`.
- Deteksi murah-dulu, tanpa fallback full-frame per poll.

### Bug yang diperbaiki

- NEW tidak pernah sampai lobby/Gift Box: budget popup 90s habis dimakan
  loading 26–47s, dan checkbox don't-show ditekan berulang pada popup
  yang sama (toggle) sampai `POPUP_DISMISS_TIMEOUT`.

### Diketahui/belum teruji

- Uji HP versi ini: popup tertutup satu-satu, tetapi lobby tidak pernah
  terdeteksi (ditangani v0.7.10).
- REROLL `tanpa_tiket` dan detektor akun kuning masih butuh screenshot HP.
- Belum push/merge; OTA lokal saja.
- Test 243/243, lint/build lulus, tanda tangan sama.

## v0.7.8 — 2026-12-11

- versionCode: 21 · packVersion: 10

### Update/Fitur

- Tombol Start halaman Kontrol berubah menjadi Stop saat bot berjalan,
  mengikuti state bot sebenarnya lintas overlay/background/jadwal.
- Aksi Stop di notifikasi overlay dan notifikasi jadwal; log `evt=stop`
  dan summary alasan dihentikan pengguna.

### Perbaikan

- State aktivitas bot satu sumber kebenaran (`BotActivity`) agar tombol
  Kontrol tetap sinkron walau bot dimulai dari overlay/jadwal.

### Bug yang diperbaiki

- Tidak ada bug spesifik yang dicatat untuk versi ini; ini penambahan
  kontrol Stop total (overlay ON/OFF tetap terpisah).

### Diketahui/belum teruji

- Belum uji HP: Stop dari Kontrol dan dari notifikasi.
- Belum push/merge; OTA lokal saja.
- Test 234/234, lint/build lulus, tanda tangan sama.

## v0.7.7 — 2026-12-11

- versionCode: 20 · packVersion: 9

### Update/Fitur

- Kesadaran tahap NEW (`NewAwareness`): checklist login → popup → lobby →
  gift-box → claim → ganti-akun dengan gerbang anti-terlewat.
- Log state terstruktur satu baris per keputusan
  (`evt=decision … goal=… screen=… pending=[…] action=… evidence=…`),
  heartbeat idle, dan summary per akun/percobaan, untuk NEW dan REROLL.

### Perbaikan

- Guest Login/Log In ditekan otomatis di fase boot dan popup
  (`login_guest`/`guest_confirm` ROI+threshold pack), maks 6x lalu
  `GUEST_LOGIN_STUCK`.
- Kecepatan NEW: poll 180ms → 80ms, post-tap 500ms → 200ms, OCR
  don't-show sekali per popup, nilai bot-config OTA lama di-cap di kode.

### Bug yang diperbaiki

- Guest Login tidak pernah ditekan karena jalur NEW tidak memuat/mencari
  template login; layar login idle sampai timeout.
- Claim Gift Box bisa dianggap sukses tanpa konfirmasi dan ledger ditandai
  selesai; kini timeout = `GIFTBOX_CLAIM_TIMEOUT`, ledger tidak ditandai.

### Diketahui/belum teruji

- Uji HP versi ini: Guest Login bekerja, tetapi NEW berputar di popup
  sampai `POPUP_DISMISS_TIMEOUT`, tidak sampai Gift Box (ditangani
  v0.7.9).
- Detektor akun kuning belum terhubung; butuh screenshot indikator HP.
- Belum push/merge; paket server OTA disiapkan lokal, belum live.
- Test 231/231, lint/build lulus, tanda tangan sama.

## v0.7.6 — 2026-12-11

- versionCode: 19 · packVersion: tidak naik (server/releases tetap v0.7.2)

### Update/Fitur

- Model kesadaran REROLL (`RerollAwareness`): checklist tahap reset →
  login → tutorial → stage → 7D → tiket → gift-box → gacha → cek-team →
  backup, state layar terklasifikasi, tahap terlewat ditandai dan dicek
  ulang.
- Status tiket 7D eksplisit (`SevenDayTicketChecklist`): BISA_DI_CLAIM /
  SUDAH_DI_CLAIM / BELUM_BISA_DI_CLAIM / TIDAK_DITEMUKAN / TIDAK_TERBACA /
  TIKET_SUDAH_ADA.
- Setiap keputusan REROLL tercatat di bot.log (tujuan, state, belum, aksi,
  hasil).

### Perbaikan

- Gift Box dan gacha tiket ditahan sampai 7D terverifikasi; menutup Gift
  Box bukan bukti tiket.
- Tiket kosong di gacha memaksa cek ulang 7D maks 2 siklus lalu berhenti
  aman; cek 7D maks 3x lalu abort `7d_belum_terverifikasi`.

### Bug yang diperbaiki

- Bot tidak tahu tiket 7D mana yang bisa diklaim dan mana yang belum;
  bila tidak dapat tiket ia hanya membuka Gift Box tanpa mengecek 7D dan
  tidak merasa ada yang terlewat.

### Diketahui/belum teruji

- Belum ada template layar 7D/tiket terkunci di pack; pembeda terkunci vs
  sudah-claim bergantung OCR/badge/popup dan perlu screenshot HP.
- Belum push/merge; OTA tetap v0.7.2 sampai uji HP lolos.
- Test 227/227, lint/build lulus, tanda tangan sama.

## v0.7.5 — 2026-12-11

- versionCode: 18 · packVersion: tidak naik (server/releases tetap v0.7.2)

### Update/Fitur

- Heartbeat idle di bot.log tiap 2 detik (durasi idle, rule terakhir,
  jumlah repair).

### Perbaikan

- Repair layar tak dikenal 12s → 4s dan tidak lagi menggeser jam progres;
  batas no-rule 300s → 90s.
- Budget loading 300s → 120s; tunggu ikon 7D 25s → 6s.
- Cooldown rule dipangkas (maks 900ms, network_retry 12s → 3s) dan sleep
  buta dipotong (gacha_confirm, Terms, pending fixedTap, kartu stabil,
  swipe tim, drag, poll VPN).

### Bug yang diperbaiki

- Auto-reroll lambat dan di beberapa titik bot hanya diam idle lama
  sebelum bertindak atau menyerah.

### Diketahui/belum teruji

- Belum uji HP versi ini; kemudian ditahan/digantikan v0.7.6 sesudah
  masalah tiket 7D dilaporkan.
- Belum push/merge; OTA tetap v0.7.2 sampai uji HP lolos.
- Test 218/218, lint/build lulus, tanda tangan sama.
