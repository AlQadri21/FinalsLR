# FinalsLR Rebuild Rust — Arsitektur dan Urutan Susun Ulang

Keputusan James 2026-12-15: rombak total, susun ulang satu per satu,
pakai Rust supaya ringan. Dokumen ini peta prosesnya.

## Prinsip yang tidak boleh dilanggar

1. **v0.7.25 tetap hidup** sebagai cadangan dan sumber perilaku terbukti
   sampai versi Rust terbukti setara di HP. Rebuild ini proyek baru di
   `~/workspace/FinalsLR-Rust/`, repo lama tidak dihapus/diubah, GitHub
   main tidak disentuh.
2. **Fokus HP 2340x1080 / 1080x2340 saja.** Emulator/CLI ditinggalkan.
   FinalsLR-CLI hanya bahan komponen yang dinilai ulang.
3. **Perilaku terbukti dipertahankan persis** (daftar di bawah). Yang
   dirombak adalah susunan kode, bukan aturan bot yang sudah benar.
4. **Tidak ada tahap yang dilompati tanpa gerbang bukti**: test replay
   skenario lama harus lulus sebelum fitur berikutnya dipindah, dan
   bukti HP wajib sebelum fitur lama ditinggalkan.

## Kenapa aplikasi sekarang berat (terukur dari APK v0.7.25)

APK 18 MB terkompresi, 39 MB isi. Rinciannya:

| Isi | Ukuran | Nasib di rebuild |
|---|---:|---|
| OpenCV `libopencv_java4.so` | 20,9 MB | **Dibuang.** Template matching NCC ditulis Rust murni |
| ML Kit OCR pipeline | 11,1 MB + model ±1,5 MB | Keputusan tahap OCR (lihat bawah) |
| `libc++_shared.so` | 1,0 MB | Ikut hilang bersama OpenCV/ML Kit bundled |
| Kode Kotlin `classes.dex` | 2,8 MB | Menyusut jadi shell tipis |
| Template PNG + aset | ±1 MB | Dipertahankan, memang dibutuhkan |

Inti Rust tahap 1 terukur: library host 305 KB (stripped, LTO).
Jadi penghematan terbesar bukan dari bahasanya saja, tapi dari membuang
OpenCV. Itu hanya aman karena NCC Rust sudah terbukti di FinalsLR-CLI
dan sekarang dikunci test di core.

## Pembagian Rust vs shell Android (jujur, bukan 100% Rust)

Overlay, notifikasi, jadwal (AlarmManager/WorkManager), izin runtime,
DocumentTree folder picker, dan OCR ML Kit adalah API Android.
Memaksanya 100% Rust native activity akan membuat overlay/izin/OCR
rapuh. Susunan yang dipilih:

- **Rust core** (`finalslr-core`, tanpa dependensi eksternal): semua
  keputusan bot. State machine NEW/REROLL, disiplin Terms, popup
  tracker, 7D/Gift Box, run gate, config, log rapi + redaksi, scan
  folder profil .xml, root allowlist, verifikasi OTA, visi NCC,
  SHA-256. Murni, tanpa IO, teruji di host.
- **Shell Android setipis mungkin** (Kotlin, tahap berikutnya): ambil
  screenshot root, jalankan tap/root dari allowlist core, overlay,
  jadwal, notifikasi, izin, folder picker, OCR, UI Kontrol/Setting.
  Shell tidak mengambil keputusan bot; ia memberi observasi ke core
  dan menjalankan aksi yang core putuskan.
- Jembatan: JNI tipis atau UniFFI, diputuskan di tahap shell dengan
  syarat tidak menambah dependensi berat.

OCR: pilihan tahap berikutnya, urut dari paling ringan —
(1) ML Kit via Play Services (model tidak dibundel di APK, diunduh
sistem), (2) ML Kit bundled seperti sekarang (paling terbukti, paling
berat), (3) OCR Rust. Default rekomendasi (1) bila terbukti jalan di
HP James; bila tidak, tetap (2) dan APK tetap jauh lebih ringan karena
OpenCV sudah hilang.

## Peta modul lama -> modul baru

Aplikasi lama: ±24.300 baris Kotlin, file terbesar RerollEngine 2.366,
SetupActivity 2.323, LineRangersAutoBot 2.201 baris. God-file inilah
yang dipecah.

| Modul lama | Tugasnya | Modul Rust baru | Nasib |
|---|---|---|---|
| LineRangersAutoBot + NewAwareness | Alur NEW | `new_bot.rs` | Ditulis ulang, perilaku sama |
| RerollEngine + RerollJudge + RerollAwareness | Alur REROLL + vonis | `reroll.rs` | Ditulis ulang, perilaku sama |
| TermsOfUseDetector + PassiveTermsWatcher | Terms + overlay hilang | `terms.rs` (+ deteksi piksel tahap visi) | Disiplin sama |
| PopupDismissTracker + DontShowToday | Popup + don't-show | `popup.rs` | Sama |
| SevenDayTicketChecklist + Gift Box di bot | 7D/tiket/Gift Box | `rewards.rs` | Sama, tidak diubah aturannya |
| FeatureConfigs + RerollTargets | Setting NEW/REROLL terpisah | `config.rs` | Sama |
| FeatureRunGate + BotActivity | Satu bot, jadwal paksa NEW | `gate.rs` | Sama |
| ReadableLog + BotLog + StateLog + LogExport | Log rapi + ekspor | `log.rs` (+ ekspor tahap shell) | Format sama |
| ProfileFolderSyncer + DocumentTreeProfileScanner + vault | Folder profil .xml apa pun | `profile.rs` (+ IO shell) | Sama, isi .xml tidak dibaca |
| RootCommand + MagiskRootShell | Root allowlist Magisk | `root.rs` (+ eksekusi shell) | Sama, HP tidak fallback |
| HybridOtaUpdater + RemoteBotConfig | OTA GitHub + hash | `ota.rs` (+ unduh shell) | Sama, downgrade ditolak |
| TemplateMatcher (OpenCV) | Template matching | `vision.rs` NCC Rust | **OpenCV dibuang** |
| MlKitOcrEngine | OCR | Shell (keputusan OCR di atas) | Tetap API Android |
| FloatingOverlayService + OverlayController | Overlay per fitur anti-kedip | Shell | Tetap Android, state dari core |
| SetupActivity + SetupViewModel + UiKit | UI Kontrol/Setting | Shell | Ditulis ulang tipis |
| DailyScheduler + TaskWorker | Jadwal NEW | Shell, keputusan gate di core | Sama |
| Room DB + vault KeyStore | Data profil/riwayat | Shell, format data dipertahankan | Migrasi aman wajib |
| Mascot/maskot, CalibrationActivity | Hiasan/kalibrasi | — | Dinilai ulang, bukan prioritas |
| DisplayProfiles emulator 720p | Profil emulator | — | **Dibuang dari rebuild** (fokus HP) |
| FinalsLR-CLI (ADB) | Bot PC-side | — | **Ditinggalkan**, komponen dinilai ulang saja |

Komponen CLI yang dipakai lagi setelah dinilai: algoritma NCC
(ditulis ulang sebagai `vision.rs` tanpa PNG/ADB), SHA-256 murni
(`sha256.rs`). Yang tidak dipakai: ADB, config TOML CLI, menu terminal.

## Perilaku yang wajib sama persis

NEW/REROLL terpisah, satu bot jalan, jadwal memaksa NEW, REROLL manual
default, Terms centang sekali + tunggu 900ms + verifikasi frame segar
+ Agree, overlay hilang selama Terms dan anti-kedip, 7D claim tiket
bila bisa, Gift Box kosong = selesai dan sisa = claim manual, checklist
akun NEW urut centang + skip selesai hari ini, target REROLL bisa
diubah dan kosong ditolak, folder profil menerima .xml bernama apa
pun, log rapi + Download Log Keseluruhan + screenshot error, OTA
GitHub raw + verifikasi hash + tolak downgrade, tanda tangan permanen
sama, CHANGELOG tiap versi, isi file profil tidak pernah dibaca/log.

## Tahap pembangunan dan gerbang bukti

### Tahap 0 — Bongkar dan petakan (selesai di dokumen ini)
Inventaris modul, peta lama -> baru, urutan, gerbang bukti.

### Tahap 1 — Fondasi Rust core (selesai, teruji host)
Crate `finalslr-core` tanpa dependensi: config, gate, new_bot, reroll,
terms, popup, rewards, log, profile, root, ota, vision, sha256.
Gerbang: `cargo test --release` lulus, termasuk replay NEW utuh
(Terms -> popup -> 7D -> Gift Box kosong), replay REROLL target dan
needs-review, replay double-tap Terms dari log HP tidak bisa terjadi.

### Tahap 2 — Bukti build Android (sebagian, jujur)
Sudah terbukti: core ter-compile untuk `aarch64-linux-android`
(`cargo check --target aarch64-linux-android` lulus; std target
diunduh 146 MB di VM). Library host 305 KB.
Belum bisa di VM ini: link `.so` arm64 dan APK shell, karena Android
NDK (clang linker arm64) tidak terpasang dan ukurannya ±1 GB lebih.
Rencana persisnya: pasang NDK r27+ lewat sdkmanager di
`~/workspace/android-sdk`, `cargo build --release --target
aarch64-linux-android` dengan linker NDK, atau cargo-ndk; lalu shell
Kotlin minimal memanggil core lewat JNI, tanda tangan permanen yang
sama, ukur APK dan bandingkan dengan 18 MB sekarang. Gerbang: APK
shell terpasang di HP James tanpa uninstall (tanda tangan sama) dan
menampilkan status dari core.

### Tahap 3 — Migrasi fitur satu per satu
Urutan, masing-masing gerbang bukti HP sebelum lanjut:
1. Shell + overlay + Stop (status dari core, anti-kedip, hilang di Terms)
2. Swap profil .xml + root Magisk + backup/rollback + hash
3. NEW penuh di HP (1 akun diawasi, lalu batch + notifikasi hasil)
4. Jadwal NEW + riwayat + Download Log Keseluruhan + screenshot error
5. OTA GitHub raw dari shell, verifikasi di core
6. UI Kontrol/Setting NEW/REROLL (antislop, status terbaca 2 detik)
7. REROLL penuh (target, backup stop-game+hash, needs-review)
8. Keputusan OCR final dan pelepasan OpenCV dari APK rilis

Sampai tahap 3 nomor 3 terbukti di HP, v0.7.25 tetap aplikasi harian
James. Tidak ada fitur lama yang ditinggalkan sebelum penggantinya
terbukti setara.

## Risiko yang dicatat jujur

- NCC Rust harus diukur skornya pada screenshot HP asli untuk semua
  template sebelum menggantikan OpenCV (CLI sudah memberi bukti awal,
  bukan bukti final di HP).
- OCR Play Services bisa tidak tersedia/berbeda di HP James.
- JNI/UniFFI yang salah pilih bisa menambah ukuran dan kerumitan.
- Data Room/vault lama harus termigrasi tanpa kehilangan profil.

## Data ELERGames (2026-12-15)

Sumber: github.com/AlQadri21/ELERGames commit
`1f2d994e19558f0a19940697113fdb8fccc9e636` (salinan lokal
`~/workspace/ELERGames` sama dengan head itu; diverifikasi lewat
GitHub connector, bukan cuma tarball). Isi: 9 goal by_goal, 273
states, 266 transisi, 50 tipe layar, 34 cropped template RGB,
1.124 sprite PNG (1.122 RGBA, 1.102 bertransparansi), keyframe dan
before/after per goal. Total aset mentah ±93 MB di by_goal saja —
tidak dibawa masuk; yang masuk ke proyek ini 52 KB.

Lubang cakupan yang tetap diakui: hanya 156 state unik, 120/266
aksi transisi generik, 03 Special dan 06 PVP belum ada battle,
awal reroll (login/terms/nickname) dan kalender 7D tidak terekam,
11/34 cropped confidence di bawah 0,80. ELERGames adalah peta
layar dan bahan kandidat, bukan bukti bot bisa jalan.

### Yang diambil dan dipakai

1. **Peta layar/transisi** menjadi `src/screen_map.rs`: enum layar
   dari 50 tipe ELERGames yang dipadatkan ke layar core, tabel
   transisi sah per layar dari transisi teramati berulang, ditambah
   layar terbukti FinalsLR yang tidak terekam ELERGames (Terms,
   Guest Login, panel 7D NEW/COMEBACK). Transisi ilegal ditolak
   test: Gift Box tidak bisa langsung jadi hasil gacha, Terms tidak
   bisa langsung jadi battle, Unknown tidak ditebak jadi Lobby.
   Layar goal 02-07 (stage, guild, PVP, friend) ikut terdaftar
   sebagai bahan MID/PROGRES, status belum terkalibrasi.
2. **Alpha-mask NCC** di `vision.rs` (`MaskedTemplate`,
   `find_template_masked`): cropped ELERGames RGB tanpa alpha,
   tetapi 1.102 sprite-nya RGBA bertransparansi. Mask mengabaikan
   piksel alpha <128, terbukti test latar transparan acak tidak
   merusak skor. Skala sprite di layar 2340 belum terkalibrasi,
   jadi belum ada sprite yang masuk aset.
3. **Template kandidat terukur** masuk `assets/templates/eler/`
   (total 52 KB) dan terdaftar di `ELER_CANDIDATES` dengan skor,
   threshold, dan catatan pakainya. Terukur 2026-12-15 dengan
   `tools/measure_eler_templates.py` (rumus NCC sama dengan
   vision.rs) pada 7 screenshot HP James 2340x1080:

   | Template | Skor NCC | Catatan |
   |---|---:|---|
   | btn_cancel | 0,996 | Baru, CANCEL dialog konfirmasi |
   | btn_ok_eler | 0,956 | Lawan popup_ok aktif 0,891 di screenshot sama |
   | btn_accept | 1,000 | ACCEPT satuan Gift Box, baru |
   | btn_go | 1,000 | Deteksi saja, tidak pernah ditekan di panel 7D |

   Kejujuran pengukuran: sebagian screenshot James berasal dari
   keyframe ELERGames yang sama, jadi skor 1,000 bukan bukti
   independen penuh. Gerbangnya tetap run HP diawasi.

### Yang ditolak dan kenapa

- `chk_dont_show_today` (0,527), `nav_giftbox` (0,469),
  `nav_mission` (0,579), `nav_my_team` (0,439), `nav_upgrade`
  (0,425), `btn_get` (0,584), `btn_once_more` (0,547),
  `btn_go_to_team` (0,529), `btn_skip` (0,580), `tab_rangers`
  (0,477), `tab_gear` (0,538): layarnya tidak ada di screenshot
  yang tersedia (tidak ada lobby bersih, popup don't-show, menu
  gacha, atau layar TEAM), jadi skor rendah berarti layar salah,
  bukan template terbukti buruk. Tidak dipaksa masuk; ukur ulang
  sesudah ada screenshot lobby/gacha/TEAM HP.
- `btn_accept_all` ELERGames 1,000 tetapi template aktif juga
  1,000 dan lebih kecil; yang aktif dipertahankan.
- Keyframe, before/after, extracted, game_resources, dan sprite
  mentah: referensi peta layar saja, tidak masuk proyek supaya
  rebuild tetap ringan.
- Urutan flow goal 02-07 untuk MID/PROGRES: dicatat di peta layar,
  belum jadi state machine, menunggu kalibrasi dan keputusan
  daftar tugas per hari dari James.

### Gerbang bukti sebelum data ini dipercaya di HP

1. Template kandidat harus ketemu di run HP diawasi pada layar
   aslinya, bukan hanya screenshot sumber ELERGames.
2. Transisi ilegal dari peta layar harus muncul sebagai log
   peringatan dulu, bukan penghenti run, sampai terbukti tidak ada
   transisi sah yang belum tercatat.
3. Sprite alpha-mask baru boleh dipakai sesudah skalanya diukur di
   screenshot HP dan skornya lolos threshold di layar aslinya.

## Tahap 2 selesai: NDK + APK shell Rust (2026-12-15)

James menyetujui unduh NDK. Yang terpasang persisten di
`~/workspace/android-sdk/ndk/27.3.13750724`: Android NDK r27d
(revision 27.3.13750724), arsip resmi
`android-ndk-r27d-linux.zip` 663.956.036 byte, SHA-1
`22105e410cf29afcf163760cc95522b9fb981121` cocok dengan checksum
resmi. Terpasang 2,0 GB. sdkmanager tidak bisa mengambil manifest
di VM ini, jadi arsip resmi diunduh langsung dari dl.google.com dan
diverifikasi checksum-nya sebelum diekstrak.

Shell di `android-shell/`, sengaja tanpa Gradle/AndroidX/Kotlin
plugin supaya ringan dan tidak menarik dependensi:

- `bridge/` crate Rust `finalslr-shell-bridge`, jembatan JNI tanpa
  crate eksternal, dua fungsi ekspor: versi core dan uji nyata
  state machine NEW/REROLL dari core (bukan mock).
- `app/` satu Activity Java, UI programatik Dark-Slate Control
  Room: status core, versi, tombol uji 56dp, hasil uji terbaca.
- `build-apk.sh` build ulang persis: cargo arm64 dengan linker
  NDK `aarch64-linux-android29-clang`, javac, d8, aapt2, zipalign,
  apksigner tanda tangan permanen FinalsLR yang sama
  (fingerprint `fc6ec4d7...ca7`, sama dengan v0.7.25).

Hasil terukur:

| Artefak | Ukuran |
|---|---:|
| `libfinalslr_shell.so` arm64 (core + bridge, stripped) | 295.184 byte |
| APK shell `FinalsLR-Rust-shell.apk` | 168.467 byte |
| APK lama v0.7.25 | ±18 MB |

APK shell sekitar 1% ukuran APK lama. Isinya hanya manifest,
classes.dex 5.832 byte, dan .so di atas. Tidak ada OpenCV, tidak
ada ML Kit, tidak ada keystore/profil.

Package shell `com.finals.lr.rustshell` versi `0.1.0-shell`
(versionCode 1), sengaja beda dari `com.finals.lr` supaya
terpasang berdampingan dan data aplikasi lama James aman. Ini APK
tes tahap rebuild, bukan rilis OTA, dan tidak menimpa identitas
v0.7.25 di server.

Gerbang bukti tahap ini di HP James: install shell, buka, versi
core tampil, ketuk "Jalankan uji core Rust", semua baris LULUS.
Sesudah itu tahap 3 nomor 1: shell + overlay + Stop.

## Tahap 3 nomor 1-2 selesai di kode: overlay + Stop, swap profil (2026-12-15)

Gerbang tahap 2 lulus di HP James 2026-12-15 07:06 WITA: semua uji
core shell LULUS. Tahap berikutnya dikerjakan satu per satu:

### Overlay + Stop

- Core baru `src/overlay.rs`: state mode NEW/REROLL + tahap, status
  terbaca 2 detik, Stop hanya aktif saat bot jalan, sembunyi pilihan
  James tanpa mematikan bot, anti-kedip (render hanya bila kunci
  render berubah; peek UI tidak mengonsumsi perubahan overlay), dan
  Terms session hold bertumpuk (`acquire_terms_hold` /
  `release_terms_hold`) supaya overlay hilang sepanjang Terms, bukan
  kedip per tap. Selama swap profil Stop dimatikan dengan alasan
  terbaca, karena menghentikan swap di tengah bisa meninggalkan
  profil setengah terpasang.
- Shell `OverlayService`: foreground service, kartu floating
  Dark-Slate bisa diseret dari judul, tombol Stop 52dp dan Sembunyi,
  notifikasi ongoing dengan aksi Stop dan Overlay. Izin overlay
  diminta lewat alur sistem dengan penjelasan di UI.
- Aktivitas uji overlay di shell membuktikan Start/Stop/mode/Terms
  hold di HP sebelum NEW penuh dipindah. Ini bukan bot game dan
  tidak menyentuh LINE Rangers.

### Swap profil

- Core baru `src/swap.rs`: rencana langkah wajib berurutan — cek
  root, hentikan game, buktikan berhenti (`pidof` kosong), hash
  profil aktif, backup + verifikasi hash, stage + verifikasi hash,
  cek game tetap berhenti, commit, verifikasi hash terpasang.
  Commit tidak pernah mendahului backup/hash (dikunci test).
  Gagal sesudah backup = rollback; gagal sebelum backup = batal
  tanpa menyentuh profil aktif.
- `root.rs` allowlist ditambah perintah swap yang sama perilakunya
  dengan aplikasi lama: backup profil + sidecar trident/cocos,
  stage dengan owner/mode/konteks SELinux mengikuti profil aktif,
  commit + bersihkan sesi lama, restore + verifikasi. Path backup
  dan staging dikunci ke folder privat shell
  `com.finals.lr.rustshell`; folder aplikasi lama tidak disentuh.
  Root HP tetap hanya Magisk `su -t 0`, tanpa fallback.
- Folder profil: semua berkas `*.xml` bernama apa pun terbaca
  sebagai akun (scan rekursif kedalaman 3, nama akun diputuskan
  core, duplikat diberi sufiks, berkas bernama persis lama memakai
  nama folder). Isi berkas tidak pernah ditampilkan/dilog; shell
  menyalin byte-per-byte ke staging privat (maks 2 MB), menghitung
  SHA-256, lalu root memasangnya dengan nama yang dibutuhkan game.
- Jurnal privat mencatat backup swap yang sedang jalan; swap
  terputus (HP mati) memunculkan peringatan dan tombol
  "Pulihkan backup terakhir". Akun aktif tercatat dan ditandai di
  daftar akun. Log rapi mencatat tiap langkah swap/overlay dalam
  bahasa manusia + evt ringkas, terlihat di shell.

Hasil terukur tahap ini: core 39 test lulus (37 unit + 2 replay),
bridge 2 test lulus, APK shell 205.331 byte (0,2.0-overlay-swap,
versionCode 2), package tetap `com.finals.lr.rustshell`
berdampingan, tanda tangan permanen sama (`fc6ec4d7...ca7`).

Gerbang bukti HP tahap ini: install menimpa shell lama, beri izin
overlay, tampilkan overlay di atas game, Stop dari overlay dan dari
notifikasi, uji sembunyi Terms, pilih folder profil berisi `.xml`
bernama bebas, swap satu akun lalu buka game membuktikan akunnya
aktif, dan tombol pulihkan backup bekerja. Jangan swap saat bot
FinalsLR lama jalan. Sesudah gerbang ini lulus: NEW penuh di HP.

## Alur lama vs alur rebuild (jawaban jujur, 2026-12-15)

Yang sudah lebih bagus di susunan rebuild, teruji di host dan
sebagian di HP:

- Keputusan bot terpisah dari Android: state machine, gate,
  overlay, swap, log, dan visi bisa diuji tanpa HP, jadi regresi
  ketahuan sebelum APK dibuat. Aplikasi lama mencampur keputusan
  dan API Android di file raksasa.
- Peta layar ELERGames + transisi ilegal ditolak: bot punya tabel
  layar yang sah, layar tak dikenal tidak ditebak jadi Lobby.
- Jadwal memaksa NEW, satu bot jalan, hasil run dan kegagalan tidak
  terhapus jadi "Selesai" bersih, folder profil `.xml` bebas, log
  rapi: semua dikunci test core, bukan sekadar janji UI.
- Ukuran: shell 205 KB lawan APK lama ±18 MB, karena OpenCV dibuang
  dan diganti NCC Rust.

Yang belum boleh diklaim lebih bagus: alur penuh dari buka aplikasi
sampai bot NEW/REROLL selesai di game. Shell tahap ini baru
membuktikan overlay, Stop, dan swap; NEW penuh, jadwal, riwayat,
Download Log Keseluruhan, OTA, UI Kontrol/Setting, dan REROLL penuh
masih tahap berikutnya dengan gerbang HP masing-masing. Sampai NEW
penuh terbukti di HP, v0.7.25 tetap aplikasi harian yang alurnya
terbukti, dan rebuild adalah susunan yang lebih rapi yang sedang
membuktikan diri satu tahap demi satu tahap.

## Ranger Kiwi /res sebagai sumber aset (dinilai ulang 2026-12-15)

Sumber: https://ranger-kiwi.com/res, ditunjuk James lagi
2026-12-15. Riset 2026-12-10 di
`~/workspace/goals/line-rangers-reroll-automation/files/ranger-kiwi-resource-plan.md`
tetap berlaku: 817 pack aset game bernama mengikuti aset asli,
terbukti berguna untuk navigation/menu, battle/stage, shop, PVP,
guild, lab/expedition, mission/popup, tutorial, dan skill icons;
belum terbukti untuk Gift Box lobby, attendance, gacha banner,
balloon, tower, event, dan don't-show. Halaman `/res` adalah
aplikasi JavaScript (teks fetch hanya "Loading..."), jadi isi pack
tidak bisa diverifikasi sebagai teks dari sini.

Keputusan tahap overlay+swap: belum ada aset ranger-kiwi yang
diambil, karena tahap ini tidak butuh template layar baru dan
mengambil aset tanpa pengukuran hanya menambah berat. Yang
disiapkan untuk tahap berikutnya:

- Kandidat pack UI untuk peta layar MID/PROGRES dan penanda state:
  `h_menu_guild`, `battle_shop_ui`, `pvp_popup`,
  `pop_mission_frame_sticker`, `skill_effect_icon`,
  `tutorial-cony`, `user_profile_img`, `endless_yellowbox`
  (perlu cek, belum tentu Gift Box lobby).
- Sprite UI bertransparansi dari pack itu cocok dengan alpha-mask
  NCC yang sudah ada di `vision.rs`, sama seperti sprite ELERGames.
- Gerbangnya tetap: skala aset bukan 2340x1080, tidak ada
  koordinat/ROI/flow, situs fan bisa basi, dan aset milik LINE.
  Kandidat hanya masuk proyek sesudah diukur skor NCC-nya di
  screenshot HP James 2340x1080 dan lolos threshold di layar
  aslinya; aset mentah besar tidak dimasukkan supaya rebuild
  tetap ringan. Template yang sudah terbukti dari screenshot HP
  dan ELERGames tetap didahulukan.

## Hasil tes HP overlay+swap dan perbaikan Stop/log (2026-12-15)

Tes HP James 2026-12-15 07:40 WITA untuk shell 0.2.0:

- **Swap profil lolos**: bekerja, akun pilihan aktif di game.
- **Overlay lolos**: tampil di atas game, bisa diseret, tidak
  berkedip. Uji sembunyi Terms benar: saat uji aktif overlay hilang,
  saat diakhiri overlay muncul lagi. James hanya kurang tahu itu
  memang perilaku yang diharapkan, jadi copy-nya diperjelas:
  "Uji Terms aktif: overlay sengaja disembunyikan" dan tombol
  "Akhiri uji Terms (overlay muncul lagi)".
- **Bug Stop overlay**: tombol Stop di overlay tidak bisa dipencet,
  Stop hanya bekerja dari notifikasi (status jadi NEW Berhenti,
  dihentikan James). Akar masalahnya di state, bukan sentuh: core
  mematikan Stop saat fase bukan Running, dan flag Stop yang
  dimatikan selama swap tidak pernah dihidupkan lagi sesudah swap
  selesai, jadi sesudah swap tombolnya terlihat tapi mati total.
  Stop notifikasi tidak melewati gerbang itu, makanya terasa bekerja.
  Perbaikan: Stop overlay selalu bisa dipencet kecuali swap sedang
  berjalan (satu-satunya pengecualian, dengan label "Swap berjalan"),
  swap menghidupkan lagi flag Stop di semua jalur selesai/gagal/
  pulih, tombol Stop 56dp, render overlay sekarang mengonsumsi
  perubahan (anti-kedip nyata, view tidak disentuh berulang), dan
  log mencatat sumber Stop (overlay atau notifikasi). Dikunci test
  core `stop_pressable_idle_and_after_swap` dan test bridge.
- **Log susah dibaca**: tumpukan sampai 300 baris monospace dengan
  bukti `evt=` di tiap baris. Perbaikan: tampilan bawaan ringkasan
  dari core (`log::display_summary`) — hitungan catatan/gagal plus
  8 baris bahasa manusia terakhir tanpa `evt=`, huruf normal bukan
  monospace. Log penuh tidak dibuang, dibuka lewat tombol
  "Lihat log penuh" untuk diagnosis.

Hasil terukur perbaikan: core 41 test lulus (39 unit + 2 replay),
bridge 2 test lulus, APK shell 209.427 byte
(0.2.1-stop-log, versionCode 3), package tetap
`com.finals.lr.rustshell` berdampingan, tanda tangan permanen sama.
Aplikasi lama v0.7.25 tidak diubah.

Gerbang bukti ulang di HP: install menimpa shell, tampilkan overlay,
Mulai uji overlay NEW, Stop dari overlay (status Berhenti), ulangi
dan Stop dari notifikasi, baca ringkasan log lalu buka log penuh,
dan uji Terms dengan copy baru. Sesudah lolos: NEW penuh di HP.

## Tahap NEW penuh Rust (2026-12-15)

Gerbang overlay+swap lolos di HP James 2026-12-15 08:02 WITA
("sudah bagus"). NEW penuh dibangun sebagai engine core
`new_engine.rs`: satu frame RGB masuk, satu perintah keluar
(tap/swipe/wait/done/fail + log + terms hold). Shell Java hanya
swap, buka game, screencap root ke berkas privat, decode Bitmap,
kirim RGB lewat JNI byte[], jalankan tap root allowlist, overlay,
notifikasi hasil, screenshot error. Keputusan layar tetap di Rust.

Perilaku persis patokan v0.7.25: checklist akun urutan centang,
lewati selesai hari ini (persisten per tanggal), swap aman yang
sudah lolos, Guest Login/confirm, Terms piksel port detektor lama
+ disiplin centang sekali/tunggu/verifikasi/Agree dengan overlay
sembunyi sepanjang Terms, popup tracker don't-show sekali per
popup, lobby bukti gabungan gift/7D/gacha, 7D dulu sebelum Gift
Box, attendance biru slot, COMEBACK GET kuning, GO tidak ditekan,
rewards OK titik tetap, Gift Box Accept All/dialog OK/kosong
selesai/sisa claim manual, buka ulang hanya bila popup menghalangi
maks 2, kegagalan per akun lanjut akun berikut kecuali swap tidak
aman, Stop overlay/notifikasi, hasil run di shell + notifikasi.

Visi tanpa OpenCV dan tanpa ML Kit: NCC Rust tersampling langkah
4 lalu perhalus 2 dan 1, ROI/threshold patokan lama, registry
`templates.rs` mencatat sumber dan skor HP lama tiap template.
Template .gray dari pack lama + ELERGames di-include core
(`tools/gen_new_templates.py`), total aset mentah ±382 KB sebelum
kompresi APK. ROI terlebar popup_ok terukur 90 ms di host release.
OCR tidak dimasukkan: ML Kit bundled aplikasi lama 11,1 MB akan
menghapus keuntungan ringan. Penggantinya jujur: Terms detektor
piksel, panel 7D dari konteks tap home_7d + bukti glow/attendance/
GET/rewards, don't-show template ELERGames `chk_dont_show_today`
threshold 0,80 yang BELUM terukur di popup HP asli (skor lama
0,527 di layar salah), dan bukti claim dari template/warna.
Risiko tahap ini ada di don't-show dan panel tanpa OCR; gerbang
HP 1 akun diawasi yang menentukan, log mencatat skor buktinya.

Shell 0.3.0-new (versionCode 4), package berdampingan, tanda
tangan permanen sama. Test core dan bridge lulus semua termasuk
replay NEW lobby->7D sudah claim->Gift Box kosong, popup tidak
tertutup, 7D tidak ditemukan tidak lompat Gift Box, dan Gift Box
sisa claim manual. Aplikasi lama v0.7.25 tidak diubah, OTA tidak
disentuh tahap ini.

Gerbang HP: 1 akun dicentang diawasi dulu, bot lama tidak jalan,
overlay di kiri atas atau disembunyikan bila menutupi, perhatikan
swap/login/Terms/popup/lobby/7D/Gift Box dan hasil akhir. Bila
berhenti, kirim screenshot error + log penuh. Sesudah 1 akun
lolos, naik 2-3 akun. Berikutnya sesudah lolos: jadwal + log
keseluruhan, OTA, UI Kontrol/Setting, REROLL penuh.

## Integrasi akhir 1.0.0-rust (2026-12-15)

James: gas keseluruhan, perbaiki sesudah tes HP. Semua tahap
digabung jadi satu APK shell `com.finals.lr.rustshell`
versionCode 5, pack template 1, tanda tangan permanen sama.
Aplikasi lama v0.7.25 tidak diubah, tidak ada push/merge.

- Template REROLL: 38 PNG pack lama dikonversi `.gray`
  (`tools/gen_reroll_templates.py`, total 1.047.970 byte) masuk
  registry core dengan varian macro folder reroll; 14 template
  bersama memakai ulang NEW. ROI/threshold/titik tap persis
  `assets/templates/reroll/REGISTRY.md`.
- `reroll_observe.rs`: frame menjadi observasi konteks-gated per
  fase. Tap tetap hanya sesudah template bukti match. Loading/
  download hanya penanda tunggu.
- REROLL shell menjalankan `reroll_engine.rs` apa adanya:
  serialize anti-loss disimpan sebelum tiap aksi, reset sesi
  external_swap patokan lama hanya sesudah konfirmasi + gerbang
  anti-loss, backup target/zonk/needs-review dengan game
  dihentikan + terbukti berhenti + hash sumber=tujuan, Stop
  sesudah pull berubah jadi arsip dulu.
- Jadwal NEW: keputusan core `schedule.rs`, AlarmManager +
  BootReceiver di shell, selalu NEW, catch-up satu kali,
  BLOCKED dievaluasi lagi sesudah bot selesai.
- UI Dark-Slate Control Room: Kontrol hub dua kartu, Setting
  NEW/REROLL, Log + zip tersensor + screenshot error, Lainnya
  (izin, OTA, inventaris, cadangan, tentang), MID/PROGRES
  terkunci jelas, target sentuh >=48dp, kontras AA.
- OTA: URL bawaan GitHub raw, `release.json` + `manifest.json`,
  verifikasi ukuran/SHA-256 core, downgrade ditolak, error
  menyebut berkas, pasang APK lewat root allowlist. Paket
  server lokal `FinalsLR-Rust-server.zip`, belum dipublish.
- Inventaris CSV persisten kolom spreadsheet James; cadangan
  profil+pengaturan terenkripsi `backup_vault.rs` dengan
  salt/nonce SecureRandom, password salah ditolak.
- Keamanan: satu bot jalan, Stop semua keadaan kecuali swap,
  root allowlist, log tersensor, peringatan folder backup,
  akun kuning tidak ditebak, isi profil tidak dibaca/dilog.

Keputusan OCR final tahap ini: tidak ada OCR ringan tanpa ML Kit/
OpenCV yang jujur untuk nama Ranger di TEAM. ML Kit Play Services
butuh dependensi Play Services dan belum terbukti di HP James;
bundled 11,1 MB menghapus keuntungan ringan. Hasil pull selalu
needs-review terarsip + screenshot TEAM. Banner target tidak
punya template: pull hanya sesudah konfirmasi manual James +
`gacha_header` terbukti. Keduanya lubang terbuka, bukan diklaim
selesai.

Gerbang HP: `docs/PANDUAN-TES-HP.md` urut aman dari cek dasar,
NEW 1 akun, jadwal, log/inventaris/cadangan, OTA cek, terakhir
REROLL 1 percobaan diawasi.

## Perbaikan tes HP 1.0.1-rust (2026-12-15)

Laporan James: loading lama masuk lobby membuat bot mati, proses
umum sudah bagus, minta catat level/ruby/tiket lewat menu gacha.

- Akar loading: budget boot NEW 90 dtk dan idle lobby 75 dtk
  terlalu pendek untuk loading HP asli. Sekarang 300 dtk,
  loading terbukti template memperpanjang budget + heartbeat
  15 dtk di log/overlay, batas akun shell 15 menit, REROLL
  GuestLogin/Lobby 300 dtk. Replay test: loading 400 dtk lalu
  lobby lanjut; tanpa akhir berhenti `GAME_BOOT_TIMEOUT`.
- Tahap Catat sesudah claim NEW (`stats.rs` + fase Stats):
  lobby -> menu gacha -> screenshot `stats-<akun>-gacha.png` ->
  Back tanpa pull. Angka masuk log, hasil run, CSV Level/Ruby/
  Tiket. ROI digit belum terkalibrasi (belum ada screenshot
  lobby bersih/menu gacha berangka), jadi kosong jujur
  "belum terbaca" sampai screenshot stats HP dipakai kalibrasi.

## Paket gas lagi 1.0.2-rust (2026-12-15)

- Review needs-review manual menutup lubang OCR TEAM secara
  aman: antrean + screenshot TEAM + verdict manual ke log/CSV,
  target manual tidak pernah ter-reset.
- VPN mengunci REROLL dengan jalan sadar tanpa VPN tercatat;
  banner gacha terkonfirmasi bertimestamp + pengingat cek ulang.
- `digit_ocr.rs` dan `yellow.rs` siap kalibrasi, bawaan belum
  terkalibrasi dan tidak mengubah perilaku/angka sekarang.
  Gerbang: screenshot menu gacha/lobby berangka untuk digit,
  screenshot lobby kuning vs bukan kuning untuk detektor.
- Core 102/102, bridge 5/5, APK 791.059 byte. Belum teruji HP.

## Cek ELERGames + bug don't-show 1.0.3-rust (2026-12-15)

James bertanya bahan kalibrasi tidak ada di ELERGames kah, plus
bug HP: don't-show diklik 2x sampai centang mati, lalu X, run
tidak sampai menu gacha. GitHub head sama dengan lokal:
commit 1f2d994.

Inventaris per kebutuhan:

- Digit level/ruby/tiket: ADA. Font resmi
  `game_resources/fonts/linebold.ttf`, metadata PaddleOCR
  `bbox_2340` Lobby (level 28 x208..281,y130..183; ruby kanan
  tetap x~1895) dan Gacha Menu (ruby 130/140 x1258..1319,
  y39..74; tiket biru 9; M 1.040 x1764..1841), kartu compare
  1920x580 `by_goal/08_gacha/before_after/v06_step_01_compare.jpg`
  memperlihatkan lobby level 28 + ruby 140 dan gacha ruby 140,
  tiket 9, M 1.040, F 0. Template digit dirender dari font,
  terukur di kartu itu: 140 skor 0,83/0,72/0,74, 9 skor 0,66,
  0 skor 0,78. Terkalibrasi di `digit_ocr::DigitCalibration::
  elergames`, level dibaca di lobby, ruby/tiket di menu gacha.
  Bukti dari bahan kalibrasi yang sama, bukan independen;
  gerbang HP tetap.
- Sprite ruby/tiket/level: ruby ada (`fx25-ruby` 14 frame,
  `pop_gift_icon_ruby`, `shop_ruby_img01`), levelbox ada
  (`intro_myhome_levelbox`, `intro_super_levelbox` kuning
  126x54, badge master/super), sprite tiket gacha khusus tidak
  ada namanya di 977 sprite. Jangkar ROI memakai bbox OCR,
  bukan sprite.
- Kuning: TIDAK ADA sisi kuning. Semua 34 state Lobby satu
  akun level 28 badge biru; tidak ada label kuning/yellow
  selain Yellow Stone cerita. `intro_super_levelbox` kuning
  tidak terbukti indikator akun kuning, detektor tidak
  diaktifkan. Tetap butuh screenshot HP kuning vs bukan.
- TEAM/nama Ranger: Team & Item Setup ada, hasil gacha bernama
  ada (Balance Ball, Twins Cony, Mozart, High Schooler Brown,
  Wayward Traveler Moon), layar TEAM sesudah pull multi tidak
  ada. OCR TEAM tetap manual Review.
- Keyframe PNG layar penuh tidak ada di clone: semua folder
  `keyframes/` kosong, `asset_available: false`. Yang ada kartu
  compare + OCR bbox + 34 cropped + 977 sprite + font.

Bug don't-show akar: hash banner lama mencakup strip checkbox
(y sampai 900), klik pertama mengubah identitas popup sehingga
klik kedua mematikan centang; tracker menghitung tutup tiap
observasi sampai batas 3 lalu POPUP_CLOSE_FAILED sebelum lobby.
Perbaikan: hash area tengah terkuantisasi tanpa checkbox/X,
observasi tidak menghitung tutup, don't-show disiplin Terms
(klik sekali, settle 900ms, verifikasi kotak berubah, retry
hanya dua observasi segar belum tercentang maks 2, X hanya
sesudah terverifikasi atau popup tanpa don't-show), log
dont-show-tercentang-terverifikasi + popup-terverifikasi-hilang,
alur lanjut lobby/7D/Gift Box/menu gacha Catat.

## Audit bukti HP 1.0.4-rust (2026-12-15 09:21 WITA)

Run NEW 7 akun dari zip log James: 2 selesai claim, 4 gagal
(POPUP_DISMISS_TIMEOUT, GIFTBOX_POPUP_BLOCKED 2x,
SEVEN_DAY_UNVERIFIED), akun ke-7 dihentikan James. Screenshot
error membuktikan overlay menutupi sisi kiri layar di frame
capture, jadi jangkar keputusan tidak boleh bergantung area
x<900,y120..470: header Gift Box skor 0,35-0,37 dan header 7D
tertutup overlay. Jangkar kanan baru dari crop screenshot
error itu sendiri: tab FRIENDSHIP POINTS (1,000 di Gift Box
terbuka, <=0,33 layar lain) dan header PLAYERS (1,000 di panel
NEW PLAYERS, <=0,24 layar lain).

Angka di screenshot HP asli terbaca: level 3 mask cokelat
skor 0,52, ruby 6 skor 0,80, tiket 0 skor 0,87 sesudah ROI
dipersempit. Badge emas LEVEL 3 rasio kuning 0,739 lawan badge
biru LEVEL 28 ELERGames; belum terbukti indikator akun kuning
(semua akun baru level 3 emas), gerbang kuning tetap mati
sampai ada screenshot kuning vs bukan pada level yang sama.

## Audit bukti HP 1.0.5-rust (2026-12-15 10:36 WITA)

Run sesudah 1.0.4: 09:33 satu akun selesai Level 3 Ruby 6
Tiket 3; 09:55 enam akun, 2 selesai 4 gagal. Jangkar Gift Box
dan 7D bekerja, don't-show tidak muncul/tidak dobel di run ini.
Kegagalan baru: GAME_BOOT_TIMEOUT 2x ternyata layar GUEST
Login dengan ROI login_guest terpotong (skor penuh 0,802 pusat
1132,961, ROI lama x=1000 memotong kiri template 969) — ROI
diperlebar dan boot heartbeat berskor ditambah.
POPUP_DISMISS_TIMEOUT ternyata Tap to Start di-tap titik sama
sekitar 50x; kini maks 8 tap titik bergantian lalu
TAP_TO_START_STUCK. GIFTBOX_CLAIM_TIMEOUT ternyata dialog
reward/material box sesudah ACCEPT satuan; 3 poll dialog
terbukti = claimed, tutup X, lanjut Catat. Tahap Catat diam
120 dtk kini heartbeat berskor + tap geometri gacha bila lobby
terbukti dari ikon lain. Zip log hanya screenshot run terakhir.


## Audit fokus 1.0.6-rust (2026-12-15)

Audit senior QA run panjang + REROLL pertama menemukan lubang
di shell, bukan engine layar: gate satu-bot tidak atomik,
gerbang pemulihan tidak lintas mode, state anti-loss/jurnal
swap apply() asinkron, FAIL tanpa STATE menghapus latch,
rollback swap sebelum commit, batch tanpa budget/circuit
breaker, OTA bertabrakan namespace aplikasi lama dan paket
server basi, berkas privat tumbuh tanpa retensi. Semua
diperbaiki di 1.0.6 (lihat CHANGELOG), checklist pra-run
REROLL menggerbang di aplikasi, OTA Rust pindah ke
server/rust-releases. Belum terbukti di HP; gerbang berikutnya
tes HP urut di PANDUAN-TES-HP.md bagian 1.0.6. Keputusan
James tersisa: push GitHub Rust, pindah package, OCR TEAM
otomatis, daftar tugas MID.

## Kecepatan klik + anti-toko 1.0.7-rust (2026-12-15)

Laporan HP James: bagus semua, respons klik lama, kadang masuk
toko. Profil host frame lobby asli: find popup_ok 91 ms,
stage_satu 205 ms, poll NEW lobby 191 ms, observe REROLL
TutorialSkip 742 ms per poll, ditambah screencap PNG + decode
+ konversi Java 2,5 jt piksel dan sleep 300-350 ms tiap langkah.
Perbaikan: NCC bertingkat kasar-sedang-halus dengan cache titik
sampling, find hanya fase yang memakai, screencap raw RGBA
(fallback PNG), poll 120 ms / post-tap 180 ms / loading 600 ms,
overlay-log tidak memperlambat. Sesudah: poll NEW lobby 11 ms,
observe TutorialSkip 58 ms di host yang sama. Settle Terms dan
don't-show tetap 900 ms.

Masuk toko: SHOP lobby berpusat (1197,938); tap tetap lama
(1208,915/920) mendarat persis di sana bila layar sudah lobby.
Template home_shop dari crop screenshot James (1,000 lobby,
0,237 gacha) jadi gerbang tap tetap itu. Attendance butuh bukti
panel, tap geometri gacha butuh bukti deretan tombol lobby, dan
layar nyasar sesudah tap dipulihkan Back aman maks 2x per fase
dengan log layar-nyasar-kembali. Belum teruji di HP.

## Integrasi cut pack 1.0.9-rust (2026-12-20)

Cut UI master pack James (112 item) diukur lawan frame native
2340x1080. Masuk: giftbox_counter_empty_0 (0,989 native,
threshold 0,93), giftbox_free_ads (0,987), attendance
claimed check (0,993), pasangan error unstable network +
RETRY (absent maks 0,313/0,576, belum positif native).
Aturan di `src/cutpack_rules.rs`: record reward popup +
tanda duplikat tanpa penjumlahan, guard FREE, verifikasi
COST/Amount owned, RETRY jaringan maks 3 backoff, vonis
penghitung Gift Box. Ditolak yang kalah template aktif
native; ditunda yang belum ada screenshot native layarnya.
Kata kunci banner, pola pull, batas scroll tetap keputusan
James; konfirmasi banner manual tetap gerbang REROLL.
1.0.9 belum teruji HP, belum push, OTA lokal.
