# CHANGELOG FinalsLR Rust

## 1.0.26-rust (versionCode 31) — 2026-12-21

- packVersion: tidak berubah (template sama)
- Rincian tiap kebocoran dan buktinya: `docs/AUDIT-2026-12-21-KEBOCORAN.md`
  (A1-A16 mesin, B1-B15 batch).

### Update/Fitur
- Hasil 7D per akun (diklaim / sudah diklaim / tidak ada) di ringkasan dan log, jumlah "7D tidak ada", dan 1 screenshot lobby per batch (`lobby-*.jpg`, ikut zip log).
- 3 akun beruntun gagal kode sama: jeda 10 lalu 20 menit dan lanjut, kali ketiga baru berhenti. Kerusakan di HP/app (root, screenshot, tap, swap) tetap langsung berhenti.
- Layar HP dinyalakan sebelum game dibuka dan dijaga menyala selama batch (izin baru `WAKE_LOCK`). PIN/pola tidak pernah dilewati.
- "Run terakhir" ditulis sejak batch mulai. Kalau aplikasi tertutup di tengah jalan, kartu NEW menulis "belum sampai selesai".

### Perbaikan
- 7D: sesudah Gift Box, ikon 7D dicek sekali lagi; kalau muncul, 7D + Gift Box diulang sekali.
- 7D: ikon hilang sesudah ditekan = cek lobby lagi (9 dtk), tidak menunggu 60 dtk. Akun tidak pernah ditandai permanen "tidak punya 7D".
- Popup yang cuma punya OK di 7D / sebelum Gift Box ditekan (maks 3x, tidak pernah bila ada CANCEL).
- Terlempar ke layar login di tengah 7D/Gift Box = `SESSION_DROPPED`; game crash = `GAME_CLOSED` (±8 dtk, dulu sampai 5 menit). Dua-duanya dibuka ulang sekali.
- Login yang gagal diulang paling cepat 10 menit kemudian.
- `ERROR_NETWORK` sesudah restart game ikut jeda jaringan; jatah jeda mulai ulang tiap ada akun selesai.
- Akun lewat batas waktu dibuka maks 2x, dulu 4x (48 menit).
- Swap gagal diulang sekali di akhir batch, kecuali keadaan profil tidak aman.
- Loading atau dialog jaringan di tengah tahap tidak memakan jatah waktu tahap (maks 150 dtk per akun).
- Pulang dari Gift Box ditunggu penuh 25 dtk, tetap maks 3 Back.
- Semua kode gagal NEW punya penjelasan di aplikasi.

### Bug yang diperbaiki
- "Tidak diproses" menyebut nama akun yang salah bila urutan run berubah.
- Popup X susulan sebelum 7D dibuka membuat ikon 7D tidak pernah ditekan.
- "Sukses" palsu Gift Box: layar kosong sesaat dianggap claim, atau Accept All menyisakan item ber-ACCEPT.
- Tahap Catat bisa menggagalkan akun yang claim-nya sudah beres.
- Dialog keluar game yang macet ditekan CANCEL ratusan kali; kini maks 8x lalu `END_GAME_STUCK`.
- Satu error Java menutup aplikasi dan seluruh batch; kini hanya akun itu yang gagal (`BOT_ERROR`).
- Tombol Stop di overlay tersembunyi selama jeda bila akun terakhir gagal di Terms.
- Jam HP berubah ikut menggeser jeda dan batas waktu.
- Ringkasan: akun "Anya" menghapus baris "Anya 2"; batch yang kena batas 6 jam ditulis "NEW selesai".
- Tombol Back di tahap mana pun dicatat "Keluar menu gacha tanpa pull".

### Diketahui/belum teruji
- **Belum diuji di HP.** Lulus di komputer: 157 unit + 27 kebocoran + 2 replay, bridge 6, simulasi batch 31 skenario (`android-shell/tests/batch/run.sh`), dan semua Java terkompilasi terhadap Android 15.
- APK belum dibuild: butuh NDK + keystore permanen di PC James.
- Template tombol OK (`popup_ok`) belum pernah dicek terhadap screenshot lobby asli. Pengaman: selama lobby terlihat, OK hanya ditekan bila ikon tidak merespons.
- HP yang sudah terkunci PIN/pola tetap tidak bisa dibuka bot. Untuk jadwal, pakai kunci layar Geser atau tanpa kunci.
- 4 usulan menunggu keputusan James (dokumen audit bagian D). REROLL tidak diaudit.
- Ada di branch `claude/happy-albattani-bxaqke`, belum merge. Tidak ada OTA.

## 1.0.25-rust (versionCode 30) — 2026-12-21

- packVersion: tidak berubah (template sama)

### Update/Fitur
- Jeda jaringan: error jaringan/server = bot tutup game, jeda 2/5/10/10 menit, lalu ulangi akun yang sama. Tidak dihitung gagal beruntun.
- Urutan run: akun yang sudah gagal hari ini diproses paling akhir.
- Zip log: semua screenshot bukti 24 jam terakhir (maks 80), tidak lagi hilang karena run pendek.

### Perbaikan
- Gift Box: sisa hanya item FREE iklan = selesai (claimed), bukan "sisa claim manual".
- Gift Box: ACCEPT biasa yang tersisa sesudah Accept All dicoba ACCEPT satuan (maks 2 ronde) sebelum vonis manual.
- 7D: ikon 7D tidak ada (lobby bersih 9 dtk, skor < 0,75) = lanjut Gift Box, bukan SEVEN_DAY_NOT_FOUND.
- 7D: popup lobby susulan sebelum 7D dibuka ditutup, bukan SEVEN_DAY_UNVERIFIED.
- Login: dialog error sebelum loading lalu Tap to Start diabaikan = LOGIN_REJECTED cepat (3 tap, bukan 8).
- Kode gagal fase login tidak restart di tempat; langsung dijadwalkan ulang akhir batch.
- Catat: menu gacha yang telat terbuka tetap dibaca; jeda tap ulang 10 dtk.

### Bug yang diperbaiki
- Selesai 0 sepanjang hari: semua akun divonis "sisa claim manual" karena FREE iklan.
- TERMS_STUCK saat Terms muncul kedua kali (sesi Terms lama tidak pernah dimulai ulang).
- Backoff RETRY terakhir (30 dtk) tidak ditunggu; kode ERROR_NEEDS_REVIEW jadi ERROR_NETWORK.
- Screenshot error jaringan menimpa stats-*-gacha.png.
- Status database "Sisa claim manual" ditimpa "Dihentikan James" hari yang sama.
- Inventaris: ruby/tiket yang sudah terbaca hilang ditimpa baris kosong.

### Diketahui/belum teruji
- Belum diuji di HP. cargo test penuh 157/157 lulus.
- Isi dialog error login (hash e830247c / 5bbe7532) belum diketahui; perlu screenshot error-*.png dari HP.
- Sudah di-push ke branch rust-1.0.12-ui-simple. Tidak ada OTA.

## 1.0.24-rust (versionCode 29) — 2026-12-21

Overlay baru (kecil) + 20 celah kecil dari audit app. Engine Rust tidak
diubah. packVersion: tidak berubah.

### Update/Fitur

- **Overlay jadi pil kecil** satu baris (titik status + tahap + akun,
  ■ Stop saat jalan). Ketuk = panel 232 dp; ✕ / ketuk judul = kecil lagi.
- Bot mulai jalan: overlay otomatis jadi pil (tidak menutupi template).
- Seret overlay: menempel ke tepi kiri/kanan, tidak keluar layar.
- Pemilih akun muat di landscape: daftar 170 dp, tombol 36 dp, baris
  dua baris (nama / status). Pilih akun = daftar disembunyikan, hanya
  konfirmasi. Tombol **Tutup** dan tombol Back menutup pemilih.
- Run sukses tampil "Selesai" (hijau), bukan "Berhenti" seperti Stop.
- Switcher: akun yang sudah selesai / sedang aktif minta **ketuk dua
  kali** sebelum swap.
- **Hapus log** (tab Log), **Kosongkan inventaris** (Lainnya), tombol
  **Pakai URL bawaan** OTA, **Kembalikan ke menunggu review** (Review).
- Centang semua / Kosongkan sekarang bisa **Urungkan**.
- Screenshot statistik (`stats-*.png`) kini terlihat dan ikut Hapus log.

### Perbaikan

- Tombol filter log aktif ditandai ✓; label jujur "300 baris terakhir"
  untuk Lihat/Salin/Bagikan; kartu screenshot menulis "10 terbaru dari N".
- Saklar Jadwal NEW langsung tersimpan; log jam ditulis 6:05 (bukan 6:5).
- Mulai REROLL menolak bila isian belum disimpan (dulu diam-diam pakai
  setting lama).
- Verdict Review minta konfirmasi; yang sudah divonis disembunyikan di
  balik tombol Tampilkan.
- ShellLog membaca ekor 256 KB saja saat app dibuka (dulu sampai 6 MB di
  thread UI).
- Penolakan Jalankan/Pakai dari overlay tampil di panel, tidak hilang.

### Bug yang diperbaiki

- Salin/Bagikan log memakai file 6 MB (regresi 1.0.23) → crash. Kini 300
  baris tersensor.
- "Dipakai manual" dan "Batalkan selesai" tampil "Klaim manual · ada
  sisa hadiah". Urungkan kini mengembalikan alasan gagal lama.
- Ganti folder profil: centang lama tidak dibuang, tombol jadi "Semua
  akun selesai" dan mati tanpa alasan.
- Hapus log ikut menghapus screenshot TEAM yang masih ditunggu Review
  (juga pangkas 50 file di REROLL). Sekarang dipertahankan.
- Bagikan inventaris CSV bisa crash bila besar (TransactionTooLarge).
- Kunci attempt REROLL masuk database akun sebagai "akun" palsu.
- Stop saat tidak ada bot menimpa alasan gagal terakhir; Stop saat swap
  tidak memberi tanda apa-apa di notifikasi.
- Jalankan NEW dari overlay melewati cek recovery dan menutup panel.
- Daftar ‹ › overlay tidak diperbarui sesudah ganti folder.
- Pencarian lama di pemilih terbawa saat dibuka lagi; jumlah tidak
  memperhitungkan filter.
- URL OTA kosong tersimpan dan URL bawaan tidak bisa kembali.

### Diketahui/belum teruji

- **Belum dites di HP.** Hanya build lulus. Ukuran overlay dihitung dari
  angka dp (layar landscape ~393 dp), belum dilihat langsung.
- Zip log tidak memuat `stats-*.png` (PNG penuh ~61 akun terlalu besar).
- 1.0.24 sudah di-push ke branch rust-1.0.12-ui-simple (07166aa). Tidak ada OTA.

## 1.0.23-rust (versionCode 28) — 2026-12-21

Log dan zip diperbaiki supaya satu batch penuh bisa diaudit.
Engine Rust tidak diubah. packVersion: tidak berubah.

### Update/Fitur

- Zip log sekarang memuat **berkas log penuh** (maks 6 MB, sekitar dua
  batch 61 akun), bukan 300 baris terakhir layar.
- Baris tanggal `=== Tanggal YYYY-MM-DD ===` ditulis saat hari berganti
  atau app dibuka, karena log berisi beberapa hari.
- Bukti Gift Box: saat bot memutuskan "sisa claim manual", frame yang
  dinilai engine disimpan sebagai `gift-<akun>-sisa.jpg` (JPEG setengah
  resolusi). File ini ikut zip.

### Perbaikan

- Berkas log dipangkas ke 3 MB terakhir bila lewat 6 MB (dulu 512 KB
  bila lewat 2 MB), dan selalu dipotong di awal baris.

### Bug yang diperbaiki

- Zip HP 2026-12-21 hanya memuat ~3 akun dari 28: tampilan dan ekspor
  memakai buffer 300 baris yang sama.
- "Pakai & masuk" sesudah batch menggeser penanda run, jadi 7
  screenshot error batch tidak ikut zip ("disertakan: 0").

### Diketahui/belum teruji

- **Belum dites di HP.** Hanya build lulus.
- Layar log di app tetap menampilkan 300 baris terakhir (sengaja).
- 1.0.22 dan 1.0.23 belum di-push, tidak ada OTA.

## 1.0.22-rust (versionCode 27) — 2026-12-21

Pulih bertingkat untuk akun gagal. Engine Rust tidak diubah.
packVersion: tidak berubah.

### Update/Fitur

- **Tingkat 1, restart sekali:** akun yang gagal (mis.
  TAP_TO_START_STUCK) langsung dicoba lagi: game ditutup paksa, tunggu
  2,5 dtk, dibuka ulang dengan akun yang sama. Log `evt=new-restart-sekali`.
- **Tingkat 2, putaran ulang:** kalau masih gagal, akun ditaruh di
  antrean akhir batch dan diproses sekali lagi (swap ulang + login).
  Log `evt=new-jadwal-ulang` dan `evt=new-putaran-ulang`.
- Kalau ulangan sukses, gagal lama dihapus dari ringkasan.

### Perbaikan

- Tidak ada.

### Bug yang diperbaiki

- Log HP 2026-12-21: 6 dari 28 akun gagal TAP_TO_START_STUCK, padahal
  Brown-1 masuk lobby saat dibuka ulang lewat "Pakai & masuk".

### Diketahui/belum teruji

- **Belum dites di HP.** Hanya build lulus.
- Swap gagal tidak diulang (sengaja, keamanan profil).
- Circuit breaker 3 gagal kode sama tetap berlaku.
- Belum push, tidak ada OTA.

## 1.0.21-rust (versionCode 26) — 2026-12-21

Popup Sale tidak lagi mematikan bot, dan status "selesai hari ini"
sekarang dikunci ke isi XML, bukan nama folder.
packVersion: tidak berubah.

### Update/Fitur

- Status "Selesai hari ini" sekarang disimpan per **hash SHA-256 isi
  XML akun**, bukan per nama. XML hanya dibaca untuk hash; isinya
  tidak diubah dan tidak dilog. Hash dihitung saat folder dipindai.

### Perbaikan

- Sesudah popup terverifikasi hilang, bot menunggu loading sampai
  150 dtk (dulu 60 dtk). Tetap dibatasi plafon 12 menit per akun.

### Bug yang diperbaiki

- Popup Sale: sesudah X ada loading ~1 menit, lalu bot mati
  `POPUP_DISMISS_TIMEOUT`. Tes replay baru:
  `popup_sale_loading_satu_menit_sesudah_x_tidak_mati`.
- Akun bernama sama di folder lain (mis. Cony-1 di folder A dan
  folder X) ikut tercatat selesai. Sekarang hanya XML yang benar-benar
  sama yang dianggap selesai.

### Diketahui/belum teruji

- **Belum dites di HP.** Tes engine lulus, build lulus.
- Centang Don't show sudah ada sejak lama, tapi template hanya teks
  "Don't show today". Popup "Don't show again" belum dikenali:
  butuh screenshot untuk template baru.
- Catatan selesai hari ini dari versi lama (berbasis nama) hanya
  berlaku sampai ganti hari.
- Belum push, tidak ada OTA.

## 1.0.20-rust (versionCode 25) — 2026-12-20

Switcher overlay bisa memilih semua akun. Engine Rust tidak diubah.
packVersion: tidak berubah.

### Update/Fitur

- ‹ › di overlay sekarang melewati **semua akun** di folder, termasuk
  yang sudah selesai hari ini (dulu hanya sisa).
- Status akun: "Selesai hari ini" (hijau), "Dipakai manual" (biru),
  "Gagal · alasan", "Klaim manual", atau "Belum".
- Penghitung: "3/61 · 12 sisa ▾".

### Perbaikan

- Tidak ada.

### Bug yang diperbaiki

- Akun yang dipakai lewat "Pakai & masuk" (status "Login manual overlay")
  salah tampil sebagai "Klaim manual".

### Diketahui/belum teruji

- **Belum dites di HP.** Hanya build lulus.
- Belum commit/push (1.0.19 juga belum), tidak ada OTA.

## 1.0.19-rust (versionCode 24) — 2026-12-20

"Pakai & masuk" sampai Lobby benar-benar bersih. packVersion: tidak
berubah.

### Update/Fitur

- Mode Login saja baru berhenti sesudah Lobby terlihat **tanpa popup
  selama 4 detik**. Popup event yang muncul susulan ditutup bot (X/OK,
  centang don't show), lalu jeda 4 detik dihitung ulang.
- Terms (centang checkbox + Agree) sudah dikerjakan otomatis oleh engine
  NEW yang sama; tidak berubah.

### Perbaikan

- Tidak ada.

### Bug yang diperbaiki

- 1.0.18: Login saja berhenti di frame lobby pertama, sehingga popup
  susulan tertinggal untuk James.

### Diketahui/belum teruji

- **Belum dites di HP.** Lulus tes Rust baru
  `login_only_popup_susulan_ditutup_dulu` dan build.
- Popup yang tidak dikenali template (tanpa X/OK) tetap tidak disentuh
  (aturan tanpa tap buta).
- Belum commit/push, tidak ada OTA.

## 1.0.18-rust (versionCode 23) — 2026-12-20

Overlay "Pakai & masuk": pilih akun lalu tekan, bot swap + buka game +
login otomatis sampai Lobby, lalu berhenti. packVersion: tidak berubah.

### Update/Fitur

- Mode **Login saja** (`NewConfig.login_only`): engine NEW yang sama
  (loading, Terms, guest login, TAP TO START, tutup popup) berhenti
  begitu Lobby terbukti, outcome `login-only`. 7D, Gift Box, dan Catat
  tidak dijalankan.
- Tombol overlay "Pakai manual" → **"Pakai & masuk"**, memakai jalur NEW
  (backup, cek hash, Stop aktif) untuk satu akun.
- Hasil: overlay "<akun> sudah di lobby. Silakan main."; database akun
  dicatat "Login manual overlay".
- JNI `nativeNewStart(claim7d, claimGiftBox, loginOnly)`.

### Perbaikan

- Login saja tidak menimpa "Run terakhir" NEW dan tidak menandai akun
  selesai hari ini.

### Bug yang diperbaiki

- Tidak ada.

### Diketahui/belum teruji

- **Belum dites di HP.** Lulus tes Rust (termasuk tes baru
  `login_only_berhenti_di_lobby_tanpa_7d_giftbox`) dan build.
- Tombol "Pakai & masuk" ada di mode besar overlay (tekan "+").
- Jalur lama (swap + buka game tanpa login) disimpan sebagai cadangan
  di kode, tidak dipakai.
- Belum commit/push, tidak ada OTA.

## 1.0.17-rust (versionCode 22) — 2026-12-20

Overlay dikecilkan atas permintaan James (terlalu besar, takut menutupi
layar game yang dibaca bot). Engine Rust tidak diubah. packVersion: tidak
berubah.

### Update/Fitur

- Overlay dibuka **kecil** secara default: baris judul + Stop + "+", lalu
  ‹ nama akun · status ›. Tekan "+" untuk tombol Pakai manual / Jalankan.
- Posisi awal pojok kiri atas (8 dp); tetap bisa diseret dari judul.

### Perbaikan

- Lebar 210 dp (kecil) / 260 dp (besar), sebelumnya 280–320 dp.
- Tinggi baris switcher 40 dp (sebelumnya 72), panah 36 dp, tombol aksi
  34 dp, Stop/± 32 dp, teks 11–13 sp, padding 8/6 dp.
- Daftar akun (ketuk nama) 340 × 240 dp, sebelumnya 430 × 360 dp.
- Lebar awal overlay kini mengikuti mode (dulu selalu 320 dp).

### Bug yang diperbaiki

- Menutup daftar akun mengembalikan lebar ke 320 dp apa pun modenya.

### Diketahui/belum teruji

- **Belum dites di HP.** Hanya build lulus.
- Target sentuh panah 36×40 dp sedikit di bawah anjuran 48 dp (kompromi
  ukuran).
- Overlay ikut terekam di screencap bot; sebaiknya diseret ke area yang
  tidak dipakai template (mis. pojok kiri atas).
- Belum commit/push, tidak ada OTA.

## 1.0.16-rust (versionCode 21) — 2026-12-20

Audit overlay switcher ganti akun. Engine Rust tidak diubah.
packVersion: tidak berubah.

### Update/Fitur

- Tidak ada fitur baru.

### Perbaikan

- `ShellState.notifyChanged()` tidak lagi membuang perubahan terakhir
  saat dibatasi 4×/detik: satu redraw susulan 300 ms dijadwalkan.
- `releaseBot()`/`releaseSwap()` memberi tahu overlay sesudah kunci lepas.

### Bug yang diperbaiki

- Switcher ‹ › tidak pernah muncul lagi sesudah NEW/swap selesai.
  Penyebab: akhir NEW mengubah status overlay di core sebelum
  `releaseBot()`, sehingga render terakhir melihat bot masih jalan dan
  menyembunyikan switcher; render berikutnya dilewati karena core
  "tidak berubah". Sekarang switcher dirender di setiap render overlay.

### Diketahui/belum teruji

- **Belum dites di HP.** Hanya build lulus.
- Selama bot jalan/swap switcher tetap disembunyikan (disengaja).
- Belum commit/push, tidak ada OTA.

## 1.0.15-rust (versionCode 20) — 2026-12-20

Perbaikan overlay. Engine Rust tidak diubah. packVersion: tidak berubah.

### Update/Fitur

- Mode ringkas overlay sekarang tetap menampilkan baris ‹ nama akun ›;
  yang disembunyikan hanya teks detail dan tombol aksi.
- Tombol ringkas berganti label "−" (kecilkan) / "+" (besarkan).

### Perbaikan

- Lebar overlay ringkas 280 dp (sebelumnya 250) supaya nama akun muat.

### Bug yang diperbaiki

- Laporan James 2026-12-20: switcher ganti akun ‹ › tidak terlihat.
  Penyebab: overlay dibuka dalam mode ringkas (default) yang
  menyembunyikan seluruh baris switcher, dan tombol tetap berlabel "−".
  Sekarang overlay dibuka dalam mode besar.

### Diketahui/belum teruji

- **Belum dites di HP.** Hanya build lulus.
- Switcher disembunyikan selama bot jalan/swap (disengaja).
- Belum commit/push, tidak ada OTA.

## 1.0.14-rust (versionCode 19) — 2026-12-20

Perbaikan Gift Box tahap pertama dari `docs/DESIGN-ALUR-BOT-SADAR-LAYAR.md`
(bot sadar layar + tangga pemulihan). packVersion: tidak berubah.

### Update/Fitur

- **Gerbang keluar Gift Box** (fase `GiftExit`): sesudah Gift Box beres,
  bot wajib melihat Lobby terbukti (≥2 ikon lobby, stabil 600 ms) sebelum
  tahap Catat. Kalau masih ada dialog → tekan OK/X terbukti; layar asing
  (mis. Shop) stabil → Back aman maks 3×; tetap tidak ke lobby → gagal
  jelas `GIFTBOX_EXIT_LOST`, tidak pernah lanjut di layar salah.
- Log baru: `kembali-lobby-terbukti`, `keluar-ok`, `keluar-tutup`.
- `FailReason`: label "Nyasar sesudah Gift Box".

### Perbaikan

- ACCEPT satuan (saat Accept All tidak ada) maksimal 2 ronde per akun;
  sesudah itu item sisa diserahkan "claim manual", bukan ditekan terus.
- Hasil "claimed"/"empty" dihitung dari bukti (pernah ada ACCEPT + daftar
  kosong stabil), bukan dari hitungan tap.

### Bug yang diperbaiki

- Laporan HP 2026-12-20: tanpa Accept All, bot menekan ACCEPT satuan,
  muncul dialog lain, lalu bot menutup X dan langsung menganggap
  "claimed" + pindah ke Catat/ganti akun padahal belum beres. Sekarang
  dialog ditutup lalu isi Gift Box dicek ulang.
- Panel Gift Box tidak lagi dianggap terbuka hanya karena tombol ACCEPT
  yang mau ditekan terlihat (bukti melingkar).
- Bot tidak lagi masuk tahap Catat dari Shop/layar asing sesudah Gift Box.

### Diketahui/belum teruji

- **Belum dites di HP.** Lulus tes unit/replay sintetis saja.
- Belum ada template layar Shop & pembaca penghitung n/200; layar asing
  dikenali sebagai "bukan lobby/bukan dialog terbukti".
- Tahap Login/Popup/7D/Catat belum dipindah ke pola sadar layar.
- Batas waktu per akun tetap 12 menit (usulan 6 menit belum diputuskan).
- Belum commit/push, tidak ada OTA.

## 1.0.13-rust (versionCode 18) — 2026-12-20

UI dirapikan dengan dasar desain (hirarki, grid, jarak, skala huruf,
warna) sesuai `docs/DESIGN-UI-1.0.13.md`. Logika bot, swap, engine Rust,
dan format data tidak diubah. packVersion: tidak berubah.

### Update/Fitur

- **Hari ini**: angka sisa besar, bilah progres + rincian satu baris,
  baris Kendala (label pendek per alasan), tab Sisa · Selesai · Semua,
  baris akun dengan ikon status + "Status · alasan".
- **Bilah aksi tetap di bawah**: "Jalankan N akun sisa" berubah jadi Stop
  di tempat yang sama. Navigasi pindah ke bawah (Hari ini, Akun, Lainnya).
- **Detail akun** (ketuk baris): alasan gagal dalam kata biasa, angka akun,
  tombol Jalankan bot / Pakai manual / Tandai selesai (+ Urungkan).
- **Overlay kiri-kanan**: ‹ nama akun › hanya melewati akun sisa, status
  tiap akun, Pakai manual · Jalankan bot. Ketuk tengah = daftar + cari.
  Panah hilang saat bot jalan. Tombol − untuk mengecilkan.
- `FailReason.java`: peta kode gagal → label pendek, judul, penjelasan.

### Perbaikan

- Palet baru dengan kontras dihitung (Stop #DC2626, teks redup #94A3B8).

### Bug yang diperbaiki

- Tidak ada (rilis UI).

### Diketahui/belum teruji

- Belum dites di HP. Jurnal akun (bagian 8 desain) belum dikerjakan.
- Belum di-commit/push/merge; tidak ada OTA.

## 1.0.12-rust (versionCode 17) — 2026-12-20

UI aplikasi dan overlay disederhanakan atas permintaan James
("simple ajah, membantu"). Logika bot, swap, aturan keamanan, dan
format data tersimpan tidak diubah; core Rust tetap 1.0.11-rust.
packVersion: tidak berubah (tidak ada template/OTA baru).

### Update/Fitur

- **3 tab tetap** (Beranda, Akun, Lainnya) menggantikan 6 tab
  geser + halaman Review terpisah. Sub-halaman punya tombol
  Kembali.
- **Beranda "Hari ini"**: jumlah Selesai / Gagal / Klaim manual /
  Belum dari akun dicentang (atau semua akun bila belum ada yang
  dicentang), satu tombol Mulai NEW, status bot, REROLL ringkas.
- **Bagikan daftar akun belum selesai**: teks berisi nama file XML
  + status (Gagal dengan kode, Klaim manual, Belum) untuk dikerjakan
  manual. Isi profil tidak pernah ikut.
- **Tab Akun**: daftar akun + status hari ini berwarna + Level/Ruby/
  Tiket terakhir + Swap, pencarian, tombol Centang semua /
  Kosongkan. Menggabungkan tab Database dan daftar akun Setting NEW.
- **Overlay ringkas**: default hanya judul + Stop. Ketuk judul
  untuk perbesar (detail, Akun, Sembunyi); seret judul tetap
  memindahkan overlay.
- **Jalankan NEW satu akun dari overlay**: buka Akun di overlay,
  pilih XML, tekan "Jalankan NEW akun ini". Bot yang stop game,
  backup, swap + cek hash, lalu login harian akun itu saja.
  "Login saja" tetap ada untuk ganti akun tanpa bot.

### Perbaikan

- Tombol Mulai NEW tidak lagi muncul ganda di dua tab.
- REROLL memakai tombol sekunder di Beranda supaya tidak tertekan
  tanpa sengaja.

### Bug yang diperbaiki

- Tidak ada bug bot baru yang diperbaiki di versi ini.

### Diketahui/belum teruji

- BELUM teruji di HP. Java ter-compile dan APK terbangun di PC.
- APK ditandatangani kunci debug Android (bukan keystore permanen)
  atas persetujuan James: harus uninstall versi lama dulu, data
  aplikasi ikut terhapus.
- Status "Gagal/Klaim manual hari ini" dibaca dari kolom status
  Database Akun; akun yang login manual lewat overlay tampil Belum.
- Belum push, belum merge, OTA belum publish.

## 1.0.11-rust (versionCode 16) — 2026-12-20

Perbaikan akar GUEST_LOGIN_STUCK dan POPUP_CLOSE_FAILED dari run
NEW HP terakhir (4 selesai, 57 tidak diproses). Kedua kegagalan
direproduksi dulu sebagai test yang gagal di 1.0.10, lalu
diperbaiki. Aplikasi lama tidak diubah, package berdampingan.
BELUM teruji di HP. APK belum dibangun (keystore permanen tidak
ada di mesin ini), belum push, OTA belum publish.

### Perbaikan

- **GUEST_LOGIN_STUCK terlalu cepat.** 1.0.10 menekan Guest Login
  tiap 1,5 dtk maks 8 kali total, jadi login server yang lambat
  (tombol masih terlihat di balik spinner) divonis stuck dalam
  ±12 dtk. Modul baru `login.rs` (LoginPacer): jeda tap bertambah
  1,5 / 3 / 4,5 / 6 dtk selama layar login tidak berubah; layar
  login hilang atau berganti ke dialog konfirmasi = progres dan
  hitungan mulai lagi. Stuck hanya sesudah 8 tap beruntun tanpa
  progres (±39 dtk) atau 20 tap total per akun. Log tap
  menyebut percobaan, total, dan jeda berikutnya; log gagal
  menyebut berapa detik layar login sama.
- **POPUP_CLOSE_FAILED di antrean popup.** Batas tutup popup
  hanya reset bila jeda sejak X terakhir >=1500 ms. Di HP popup
  berikutnya sering muncul ±1 dtk sesudah X, jadi popup ke-4
  antrean di posisi X yang sama dianggap "popup yang sama yang
  tidak mau tertutup" dan akun gagal padahal tiap X berhasil.
  Sekarang popup baru juga dikenali bila banner berganti dan
  stabil di 2 frame beruntun (bot menunggu satu poll), atau bila
  layar sempat bersih sejak X terakhir. Animasi popup yang sama
  tetap tidak mereset batas.
- **Popup yang benar-benar beku** diberi jeda X bertambah
  0,9 / 1,8 / 2,7 dtk (dulu 0,9 dtk rata, gagal dalam ±2,7 dtk)
  sebelum POPUP_CLOSE_FAILED, karena HP kadang lambat menjawab X.
  Kode gagal dan batas 40 tap popup tidak berubah.

### Stabilitas: panic dan unwrap

- Panic di core tidak lagi mematikan aplikasi. Profil release
  sekarang `panic = "unwind"` (sebelumnya `abort`), dan setiap
  fungsi JNI dibungkus `jni_guard`: panic menjadi balasan
  `ERR:RUST_PANIC:<fungsi>` alih-alih menutup proses.
- Panic di jalur poll NEW/REROLL: engine dibuang dan balasannya
  `FAIL\tCORE_PANIC`, sehingga akun berjalan sebagai gagal aman
  dan akun berikutnya mulai dari new_start. REROLL tidak mereset
  akun setelah panic; arsip yang sudah tersimpan tetap ada.
- Unwrap di jalur produksi diganti penanganan eksplisit:
  Attendance 7D, Accept All Gift Box, Gift Box accept, folder
  backup REROLL, jadwal (config tidak valid = `SCHEDULE_CONFIG_INVALID`),
  advance stage NEW, terms agree, dan CString shell.
- Tersisa dengan sengaja: `templates.rs` dan `digit_ocr.rs`
  (ukuran template konstanta compile-time, dijaga tes registry).

### Tidak diubah

- REROLL masih memakai batas Guest Login lama (6 tap, throttle
  observer). Belum pernah jalan di HP; disamakan sesudah NEW
  1.0.11 terbukti di HP.
- Perilaku 7D, Gift Box, Terms, don't-show, dialog keluar game
  CANCEL: tidak disentuh.

### Uji

Core 147 unit + 2 replay lulus, bridge 5/5. Test baru: antrean
20 popup cepat tidak gagal, popup mirip dengan layar bersih di
antaranya, Guest Login lambat 30 dtk bukan stuck tapi layar macet
tetap GUEST_LOGIN_STUCK, Guest -> konfirmasi = progres, plus unit
LoginPacer dan PopupTracker. Tes HP: NEW 3-5 akun baru diawasi,
perhatikan log `tekan-guest-login` (jeda bertambah) dan
`tutup-popup` (percobaan kembali 1 tiap popup antrean baru).

## 1.0.10-rust (versionCode 15) — 2026-12-20

Audit dari log NEW HP James 2026-12-20 (4 selesai, gagal
GUEST_LOGIN_STUCK + POPUP_CLOSE_FAILED, sisa claim manual 3,
tahap Catat ±117 dtk angka kosong) + panel database + overlay
pemilih akun. Aplikasi lama tidak diubah, package berdampingan,
tanda tangan permanen sama. BELUM teruji di HP.

Push GitHub 2026-12-20 atas permintaan James: kode teks +
HANDOFF-CLAUDE.md ke main folder FinalsLR-Rust/ commit
b5a74868b1f7f5c1bf553c3f9591690694cc3989 (67 file). Template
binary dan paket OTA server/rust-releases belum di repo,
menunggu unggahan web James; OTA belum publish.

### Bot tidak diam / tidak terlalu cepat

- Dialog "Do you want to end the game?" dikenali dari
  screenshot error HP James: hanya CANCEL ditekan, OK hijau
  tidak pernah. Back nyasar di fase Popup NEW dihapus (itu
  pemicu dialognya); antrean popup ditunggu sampai habis,
  lobby di belakang popup tidak memotong antrean.
- Guest Login cooldown 1,5 dtk + titik alternatif, maks 8 tap
  berjarak (log lama: 6 tap dalam 2 dtk lalu stuck). Tutup
  popup cooldown 900 ms + verifikasi frame segar.
- Gift Box Congratulations / "You got rewards" (cut pack):
  judul terbukti -> OK terbukti -> verifikasi kembali Gift
  Box, lanjut claim. Maks 3 tap lalu kode jelas + screenshot.
- Tahap Catat maks 45 dtk (bukan 117): tutup panel maks 2x,
  retry gacha 4 dtk, heartbeat 5 dtk, gagal baca menyimpan
  screenshot layar angka + alasan di log, akun tetap selesai.

### Panel Database Akun + stamp

- Tab Database: Nama File, Level, Ruby, Tiket, Stamp Reward
  Earned, Terakhir Login, status terakhir, cari nama, ekspor
  + bagikan CSV. Persisten per akun, terisi run NEW/REROLL
  dan login manual overlay; belum terbaca tampil jujur;
  update parsial tidak menghapus angka lama.
- Stamp dihitung dari popup ATTENDANCE EVENT cut pack
  (banner terbukti + find_all stempel REWARD EARNED, maks 28).
  Bukan popup attendance = belum terbaca, bukan 0 karangan.

### Overlay pemilih akun

- Tombol Akun di overlay membuka pemilih: daftar file .xml
  folder profil, cari nama, scroll, akun AKTIF ditandai,
  urutan NEW #n, selesai hari ini, Level/Ruby/Tiket/Stamp +
  status terakhir dari panel database, target sentuh 64dp.
- Ketuk akun -> konfirmasi -> swap aman yang sama persis
  (game berhenti terbukti, backup, hash, rollback) -> game
  dibuka untuk login. Terkunci saat bot/swap jalan; Stop
  tetap bisa kecuali swap berjalan; sembunyi selama Terms;
  checklist NEW tidak diubah; seret overlay ter-clamp layar.

### Audit lain yang diperbaiki aman

- Ulangi backup/arsip REROLL tidak bisa pull lagi: restore
  khusus arsip memaksa arsip needs-review fase apa pun;
  banner restore memakai validasi hari/target sama.
- Stop berlaku sebelum reset sesi REROLL dan sebelum launch
  NEW sesudah swap. Outcome NEW asing tidak lagi dianggap
  selesai. Backup swap terakhir hanya dicatat sesudah hash
  terbukti. Nama file newline tidak menggeser pasangan URI
  scan. CSV database menetralkan formula spreadsheet.
- Ditunda butuh bukti HP/keputusan James: jurnal swap
  terputus penuh, frame basi, COST rubi, batas catch-up
  jadwal, retensi Review, template pack OTA eksternal
  (belum dimuat core, jangan anggap aktif), jam monotonic
  engine (state tersimpan masih jam dinding).

### Uji

Core 136 unit + 2 replay, bridge 5/5. Replay baru: dialog
keluar game CANCEL bukan OK, guest cooldown, antrean popup
tidak dipotong lobby, Congratulations ditutup, stamp
dihitung 3 dari cut pack, Catat 45 dtk + screenshot angka.
Tes HP: lihat docs/PANDUAN-TES-HP.md bagian 1.0.10.

## 1.0.9-rust (versionCode 14) — 2026-12-20

Integrasi cut UI master pack James (112 item, original
1560x720 + skala interpolasi 1,5x). Aplikasi lama tidak
diubah, tidak push/merge, package berdampingan, tanda tangan
permanen sama. BELUM teruji di HP. OTA lokal saja.

### Masuk terukur native

- `giftbox_counter_empty_0` threshold 0,93: terukur 0,989 di
  Gift Box 0/200 native, 0,870 di 1/200. Vonis kosong NEW +
  REROLL kini punya bukti penghitung; FREE iklan tidak mengubah
  vonis.
- `giftbox_free_ads` guard jangan tap: terukur 0,987 native.
  Tap ACCEPT yang mendarat di bbox FREE ditahan (NEW+REROLL).
  ITEM_FREE Stage 1 bukan iklan, tetap whitelist fase itu.
- `attendance_claimed_check` terukur 0,993 panel 7D native,
  terdaftar sebagai bukti pendukung; perilaku 7D tidak diubah.
- `error_retry` + `error_unstable_network` berpasangan
  threshold 0,85: belum positif native, absent maks
  0,576/0,313 di 7 frame native. NEW: screenshot/catat dulu,
  RETRY jaringan maks 3 backoff 5/15/30 dtk, sesudah itu
  ERROR_NEEDS_REVIEW; X dialog error tidak ditekan generik;
  state fase tidak di-reset sesudah RETRY.

### Aturan cut pack (modul cutpack_rules)

- Record reward popup sekali per identitas popup sebelum
  ditutup, sumber + hash + tanda kemungkinan duplikat; isi
  tidak dijumlah. Dedup murni teruji (Surprise vs Received);
  OCR teks reward belum ada, isi mentah belum terbaca.
- Verifikasi COST gacha murni teruji: mata uang/angka salah
  = CancelMismatch, tidak terbaca = Unverified, Amount owned
  event 0/kurang/tidak terbaca = pull tidak diizinkan.
  REROLL: dialog COST pull tiket tanpa bukti mata uang tiket
  ditekan CANCEL, bukan OK. Gacha tiket event belum diaktifkan
  sebagai jalur pull (keputusan pola pull James belum diambil).
- Vonis penghitung Gift Box murni: 0 = kosong terbukti,
  >0 tanpa ACCEPT = bukan kosong.

### Ditolak/ditunda dari pack

- Ditolak kalah template aktif native: error_close_x,
  lobby_btn_gacha, menu_giftbox, menu_shop, login_guest,
  guest_confirm; gacha_confirm_cost_roi adalah ROI OCR,
  bukan template.
- Ditunda menunggu screenshot native layarnya: DONE, FREE
  versi News, ikon/pull tiket event, pull tiket biru, judul
  rewards, locked_grey. Banner kata kunci/pola pull/batas
  scroll tetap keputusan James, konfirmasi manual tetap.

### Uji

Core 131 unit + 2 replay, bridge 5/5 (lihat laporan build).
Tes HP berikutnya: NEW 2-3 akun diawasi (respons klik,
Terms/don't-show sekali, tidak masuk toko, Gift Box 0/200 vs
1/200, FREE tidak di-tap, angka Level/Ruby/Tiket), lalu
REROLL 1 percobaan bila NEW bersih.

## 1.0.8-rust (versionCode 13) — 2026-12-20

Perbaikan audit 2026-12-20 atas 1.0.7 (detail di
`docs/AUDIT-2026-12-20.md`). Aplikasi lama tidak diubah, tidak
push/merge, package berdampingan `com.finals.lr.rustshell`,
tanda tangan permanen sama, fokus HP 2340x1080. BELUM teruji
di HP. OTA lokal saja, belum dipublish.

### Core

- Vision NCC bertingkat: top-16 puncak kasar dengan non-max
  suppression di-refine semua, dua grid kasar bergeser (4,4),
  sampling kasar maks 384 titik. Template kritis
  (stage_satu/tutup_popup/popup_ok/home_giftbox/home_7d/
  chk_dont_show) teruji ketemu di semua offset alignment 0..7.
  Host frame kosong (kasus terburuk template absen):
  stage_satu 26,7 ms, popup_ok 15,4 ms, tutup_popup 8,9 ms
  per find, jauh di bawah cara 1.0.6 (205/91/41 ms).
- Urutan pull REROLL: rubi multi/satuan sesuai setting dulu
  sampai batas pull rubi, baru tiket. Cek ulang 7D tidak lagi
  mereset hitungan pull rubi observer.
- Debounce vonis berbasis waktu stabil (StableGate >=900-1200
  ms + min poll), bukan N poll 120 ms: 7D sudah-claim, Gift
  Box kosong/abu/sisa/reward, Terms hilang, popup hilang,
  reveal selesai, layar nyasar. Fade-in tidak divonis cepat.
- Fase Popup NEW selalu mencari tutup_popup tiap poll, walau
  ikon Gift Box lobby terlihat.
- Penjaga don't-show tidak lepas hanya karena hash banner
  berubah; lepas sesudah popup hilang stabil >=900 ms. Batas
  tutup dikunci ke posisi (reset antrean hanya sesudah jeda
  >=1500 ms sejak tutup terakhir + hash beda, supaya antrean
  popup panjang tidak mati di popup ke-4).
- Back menuju TEAM maks 2x berjarak >=1500 ms, lalu tunggu
  bukti TEAM.
- Invariant anti-loss: ruby_pulls>0 / tiket ter-pull / fase
  sesudah gacha tanpa pull_recorded dan tanpa arsip terbukti
  ditolak deserialize dan tidak boleh reset. Hitungan pull
  observer diturunkan dari engine sesudah restore/poll.
  State 1.0.7 tetap terbaca (field baru opsional).

### Shell

- Teks versi in-app (eyebrow, Tentang) dinamis dari
  PackageManager; changelog in-app diperbarui. Versi satu
  sumber di AndroidManifest.xml: build-apk.sh membaca
  versionCode/versionName dari manifest, CORE_VERSION
  1.0.8-rust.
- README-server paket OTA: folder benar
  `server/rust-releases/` (sebelumnya salah
  `server/rust-rust-releases/`). README repo diperbarui ke
  keadaan 1.0.8.
- InventoryStore: kunci per attempt REROLL (folder arsip /
  attempt+timestamp), baris kosong tidak saling menimpa,
  baris sukses tidak diturunkan gagal/stop, baca riwayat
  gagal membatalkan tulis.
- Redaksi log fail-closed: redaksi gagal membatalkan
  salin/bagikan/zip, bukan mengirim teks tanpa sensor.
- RootShell: reader menangkap stream lokal sesi, timeout
  menandai sesi kotor dan menghancurkan proses+descendants
  sebisa Android API.
- OTA: manifest tanpa templates/ tidak menghapus pack lama;
  satu operasi OTA pada satu waktu (checkAndSync/installApk).
- Stop tidak terhapus thread bot: reset stopRequested hanya
  saat tryAcquireBot berhasil. Release bot sesudah
  ringkasan/overlay/log selesai, sebelum jadwal berikutnya.
- Impor cadangan: allowlist kunci SETTING + tipe per kunci,
  kunci asing/tipe salah/nilai tidak valid ditolak utuh
  sebelum prefs berubah.

### Ditunda (alasan di docs/AUDIT-2026-12-20.md)

Jurnal swap backup-proven, jadwal last_fired sesudah klaim
bot, frame basi mtime, review prune: tidak diubah di 1.0.8
karena butuh bukti HP/desain async yang aman, bukan tambalan
buta.

### Uji

- Core 126 unit + 2 replay, bridge 5/5 lulus
  (`cargo test --release`).
- APK 856.595 byte, versionCode 13 / 1.0.8-rust, package
  com.finals.lr.rustshell, apksigner verify v3 lulus.
  SHA-256 APK
  5902bc739ac49aef50f697e020b7342f3d20f44ef9924dc116dde617cea62cb4.
- Paket server lokal 1.319.049 byte, hash APK di dalam zip
  sama persis dengan deliverable, README-server folder
  server/rust-releases benar. Belum push, OTA lokal saja.
- BELUM teruji di HP: tes NEW 2-3 akun diawasi dulu
  (docs/PANDUAN-TES-HP.md bagian Tes ulang 1.0.8-rust).


## 1.0.7-rust (versionCode 12) — 2026-12-15

Laporan HP James sesudah 1.0.6: sudah bagus semua, cuma respons
klik lama dan kadang masuk ke toko dll. Aplikasi lama tidak
diubah, tidak push/merge, package berdampingan, tanda tangan
permanen sama. Belum teruji di HP.

### Kecepatan klik

Profil host frame lobby asli James 2340x1080, sebelum -> sesudah:
popup_ok 91 -> 5,8 ms, tutup_popup 41 -> 2,8 ms, stage_satu
205 -> 8,9 ms, tutorial_arrow 109 -> 5,5 ms, poll NEW lobby
191 -> 11 ms per poll, observe REROLL TutorialSkip 742 -> 58 ms,
GuestLogin 578 -> 44 ms. Di HP angka absolut lebih besar,
rasionya yang dijaga.

- Visi NCC bertingkat: kasar langkah 8 maks 256 titik, sedang
  dan halus hanya di lingkungan puncak. Skor akhir tingkat
  halus sama seperti lama; template hadir terukur tetap
  home_giftbox 1,000, home_7d 0,991, home_gacha 0,993,
  home_shop baru 1,000 di lobby dan 0,237 di menu gacha.
- Titik sampling template di-cache per template; gray frame
  integer tanpa float; urutan find murah dulu dan hanya fase
  yang memakai (lobby/stage/popup tidak lagi dicari di semua
  fase REROLL, popup ber-ROI raksasa dilewati bila lobby terbukti).
- Screencap raw RGBA menggantikan PNG: tanpa encode PNG,
  decode BitmapFactory, dan konversi 2,5 jt piksel di Java tiap
  poll. Fallback PNG bila format raw tidak dikenal. Screenshot
  error/stats dibuat dari frame raw hanya saat dibutuhkan.
- Poll 300 -> 120 ms, tunggu sesudah tap 350 -> 180 ms,
  loading terbukti poll 600 ms, Tap to Start 1500 -> 900 ms.
  Settle Terms dan don't-show tetap 900 ms klik sekali +
  verifikasi, tidak dikorbankan.
- Overlay hanya update saat stage/detail berubah; redraw UI
  dibatasi 4x/detik supaya log/overlay tidak memperlambat bot.

### Kadang masuk toko

- Akar: tombol SHOP lobby berpusat (1197,938). Tap tetap lama
  clear-bonus/level-up (1208,915/920) mendarat persis di SHOP
  bila layar sudah berpindah ke lobby. Template home_shop baru
  dari crop screenshot lobby James jadi penanda lobby dan
  gerbang: tap tetap itu ditahan bila deretan tombol lobby
  terbukti.
- Attendance 7D hanya ditekan bila panel terbukti (header/
  glow), bukan hanya ada X. Tap geometri gacha tahap Catat
  hanya bila SHOP + Gift Box/7D terbukti lobby.
- Layar nyasar dikenali dan dipulihkan: sesudah tap 7D/Gift
  Box/gacha/popup, 4 poll tanpa bukti tujuan atau lobby =
  Back aman maks 2x per fase + log layar-nyasar-kembali, lalu
  lanjut dari lobby. Bot tidak meneruskan tugas di layar salah.

### Uji

- Core 117 unit + 2 replay, bridge 5/5 lulus. APK 852.499
  byte tanda tangan v3 terverifikasi, paket server lokal
  diperbarui ke 1.0.7-rust.
  Replay baru: nyasar ke toko Back lalu lanjut, tap tetap dekat
  SHOP ditahan saat lobby terbukti, Terms/don't-show tetap
  sekali klik. Benchmark host di examples/bench_poll.rs.

## 1.0.6-rust (versionCode 11) — 2026-12-15

Audit senior QA keseluruhan 1.0.5 untuk run panjang banyak
akun dan REROLL pertama, tanpa menunggu tes HP 1.0.5. Belum
terbukti di HP. Aplikasi lama tidak diubah, tidak push/merge,
package berdampingan, tanda tangan permanen sama. HaruBot
tidak ditiru (keputusan James).

### Lubang parah diperbaiki

- Gate satu-bot atomik: flag jalan diklaim sebelum thread
  dibuat. Dua start beruntun (klik ganda, manual + jadwal)
  tidak lagi sama-sama lolos dan menukar profil.
- Gerbang pemulihan lintas mode: arsip pull tertunda atau
  swap terputus mengunci NEW manual + terjadwal, REROLL baru,
  swap manual, dan jadwal. Hanya Ulangi backup/arsip dan
  Pulihkan backup yang boleh lewat.
- State anti-loss REROLL, jurnal swap, done-today, awal run,
  dan last_fired jadwal disimpan commit() sinkron. FAIL tanpa
  STATE tidak lagi menghapus latch anti-loss; state tak
  konsisten ditolak deserialize. Stop di AwaitingArchive
  mengeluarkan aksi arsip, bukan Wait selamanya.
- Rollback swap hanya bila commit sudah dicoba. Gagal hash
  backup sebelum commit membatalkan tanpa menyentuh profil
  aktif yang sehat.
- Budget batch NEW 6 jam + circuit-breaker 3 akun gagal
  beruntun kode sama + screencap gagal 5x berhenti cepat.
  Ringkasan menyebut sisa claim manual dan akun tidak
  diproses. Stop tidak membuang outcome terminal dan tidak
  menginterupsi thread root di tengah swap/claim.
- Plafon absolut core per akun 12 menit: loading/portrait/
  Terms tidak bisa menunggu selamanya.
- Jadwal: last_fired dicatat commit hanya sesudah start
  diterima, swapping/recovery = BLOCKED retry, aktifkan/ubah
  jam tidak catch-up tak terduga, seleksi terjadwal dedupe.
- OTA dipisah ke server/rust-releases (tidak bertabrakan OTA
  aplikasi lama), manifest wajib cocok release, tanpa
  duplikat, APK wajib ada bila versi naik, total terbatas,
  install memverifikasi ulang ukuran/SHA/package/versionCode
  dan menolak saat bot jalan. Paket server lokal membaca
  versi dari manifest, pack 2, tidak basi lagi.
- Retensi: log rotasi 2 MB + init baca ekor, inventory
  upsert per tanggal+akun, backup swap privat simpan 3
  terbaru, screenshot REROLL simpan 50 terbaru, antrean
  Review fsync.

### Gerbang REROLL pertama

- Dialog Mulai REROLL jadi checklist: akun aktif disebut,
  review pending ditampilkan, target/maks/pull/folder/banner
  + umur konfirmasi, konsekuensi OCR TEAM manual dan Stop
  per tahap. Tombol mulai hanya aktif sesudah centang
  "akun aktif bukan kuning/berharga, boleh hilang atau sudah
  di-backup".
- Konfirmasi banner berlaku hari yang sama untuk daftar
  target yang sama; edit target membatalkannya. Reset sesi
  mati hanya maks 1 percobaan. Target <4 huruf dan folder
  backup di dalam data game ditolak core.

### Uji

- Core 114 unit + 2 replay, bridge 5/5 lulus. APK 832.019
  byte tanda tangan v3 terverifikasi, paket server lokal
  pack 2 / code 11 / 1.0.6-rust. Belum teruji di HP.

### Keputusan James yang tersisa

Push GitHub Rust, pindah package menimpa aplikasi lama,
OCR TEAM otomatis, dan daftar tugas MID belum diambil.

## 1.0.5-rust (versionCode 10) — 2026-12-15

Audit zip log tes HP James 10:36 WITA sesudah 1.0.4. Run baru
09:33 satu akun selesai Level 3 Ruby 6 Tiket 3 terbaca, lalu
09:55 enam akun: 2 selesai, 4 gagal. Aplikasi lama tidak
diubah, tidak push/merge, package berdampingan, tanda tangan
permanen sama.

### Yang terbukti bekerja di run baru

- Jangkar Gift Box tab FRIENDSHIP POINTS dan header 7D bekerja:
  7D semua akun terverifikasi sudah claim, Gift Box kosong,
  Accept All, dan ACCEPT satuan ditekan.
- Angka terbaca di akun pertama: Level 3, Ruby 6, Tiket 3 masuk
  log, hasil run, dan inventory CSV.
- Don't-show tidak muncul di log run ini: popup yang ada
  ditutup tanpa checkbox terbukti, tidak ada klik dobel.

### Kegagalan baru diperbaiki

- GAME_BOOT_TIMEOUT 2 akun: screenshot error menunjukkan layar
  GUEST Login, bukan loading. Template login_guest skor penuh
  0,802 pusat (1132,961), tapi ROI lama x=1000 memotong kiri
  template (969) sehingga tidak pernah usable; bot diam 300
  dtk. ROI diperlebar x=900 w=620, boot heartbeat 15 dtk
  mencatat skor login_guest/tap_to_start.
- POPUP_DISMISS_TIMEOUT: sesudah popup OK, layar kembali Tap
  to Start dan bot men-tap titik yang sama 0,999 sekitar 50x
  selama 2 menit. Sekarang maks 8 tap, titik bergantian pusat
  template dan tengah layar, tunggu 1,5 dtk, lalu gagal jelas
  TAP_TO_START_STUCK.
- GIFTBOX_CLAIM_TIMEOUT: ACCEPT satuan ditekan, yang tampil
  dialog reward/material box (Switch Material Box), tanpa
  ACCEPT/OK. Bot menunggu sampai timeout. Sekarang 3 poll
  dialog reward terbukti sesudah ACCEPT = claimed, tutup X,
  lanjut tahap Catat.
- Tahap Catat 2 akun stats-timeout tanpa jejak: heartbeat skor
  home_gacha/home_giftbox/tutup_popup tiap 15 dtk, popup OK
  ditutup terbatas, dan lobby terbukti dari ikon lain tapi
  home_gacha di bawah threshold kini tap titik geometri gacha
  (1573,306) terbatas 3x.
- Zip log keseluruhan hanya menyertakan screenshot error run
  terakhir (awal run dicatat saat NEW/REROLL mulai) plus
  catatan jumlah screenshot lama yang tidak disertakan.
  Screenshot lama tidak dihapus dari HP.

### Uji

- Core 111 unit + 2 replay, bridge 5/5 lulus, termasuk replay
  guest login ROI, tap-to-start tidak loop, material box.

## 1.0.4-rust (versionCode 9) — 2026-12-15

Audit bukti tes HP James 09:21 WITA: screenshot lobby LEVEL 3
badge emas ruby 6, menu gacha ruby 6 tiket 0, zip log run NEW
7 akun (2 selesai, 4 gagal, 1 dihentikan James) + 5 screenshot
error. Aplikasi lama tidak diubah, tidak push/merge, package
berdampingan, tanda tangan permanen sama.

### Angka terbaca di screenshot HP asli

- ROI ruby/tiket dipersempit: ROI lama ikut menangkap ikon dan
  tombol + sehingga ruby tidak terbaca dan tiket 0 terbaca 01.
  ROI baru terukur membaca ruby 6 (skor 0,80) dan tiket 0
  (skor 0,87) di menu gacha James.
- Level dibaca dengan mask warna cokelat digit di badge emas:
  terukur membaca 3 (skor 0,52) di lobby James. Otsu grayscale
  gagal karena bayangan badge menyambung ke digit.
- Level kini juga dibaca saat lobby pertama terdeteksi, tahap
  Catat menunggu menu gacha 8 dtk sebelum tap ulang dan
  budget-nya 120 dtk (log: tap gacha berulang lalu timeout).

### Kegagalan log diperbaiki

- GIFTBOX_POPUP_BLOCKED (2 akun): Gift Box sebenarnya terbuka
  (isi 0/200 dan 1/200), header tertutup overlay skor 0,35-0,37
  dan Accept All tidak ada. Jangkar baru tab FRIENDSHIP POINTS
  crop screenshot error, terukur 1,000 di dua Gift Box terbuka
  dan <=0,33 di layar lain. Kosong = selesai, ACCEPT satuan
  1/200 kini ditekan (btn_accept terukur 1,000).
- SEVEN_DAY_UNVERIFIED: panel NEW PLAYERS Day 7 semua
  attendance sudah centang, glow hanya 0,647. Jangkar header
  PLAYERS crop screenshot error terukur 1,000 di panel dan
  <=0,24 di layar lain; panel terbukti + tidak ada tiket biru/
  GET = sudah claim, lanjut Gift Box.
- POPUP_DISMISS_TIMEOUT: antrean popup akun baru kehabisan
  budget 120 dtk dan batas tutup per posisi X. Tiap popup yang
  benar-benar ditutup memperpanjang budget sampai total 300
  dtk, hitungan tutup mulai lagi per banner baru, don't-show
  boleh dicentang lagi pada popup antrean berikutnya.
- LOBBY_NOT_DETECTED: screenshot error menunjukkan loading
  74% "Loading home info", template loading_12th terukur 1,000
  di frame itu; budget loading terbukti 300 dtk + heartbeat
  dari 1.0.1 sudah menanganinya, replay loading lama lulus.

### Badge emas bukan bukti akun kuning

Badge LEVEL 3 James emas (rasio kuning ROI badge 0,739),
badge LEVEL 28 ELERGames biru gelap. Semua akun baru level 3
badge-nya emas termasuk hasil reroll, jadi warna badge lebih
mungkin tingkatan level daripada penanda akun kuning.
Detektor kuning TIDAK diaktifkan; ROI terukur disimpan sebagai
`YellowConfig::gold_badge_measured` calibrated=false. Gerbang
baru boleh aktif sesudah screenshot lobby akun yang James tahu
kuning vs bukan kuning pada level yang sama.

### Uji

- Core 108 unit + 2 replay, bridge 5/5 lulus, termasuk replay
  log HP: Gift Box kosong tab kanan, ACCEPT satuan, 7D header
  semua sudah claim, antrean popup 200 dtk.
- Belum teruji ulang di HP.

## 1.0.3-rust (versionCode 8) — 2026-12-15

James: cek bahan kalibrasi di ELERGames + bug HP don't-show
diklik 2x sampai centang mati lalu X, run tidak sampai menu
gacha. Aplikasi lama tidak diubah, tidak push/merge, package
berdampingan, tanda tangan permanen sama.

### Diperbaiki

- Don't-show today/again disiplin Terms: klik sekali, tunggu
  settle 900ms, verifikasi isi kotak centang berubah dari frame
  baru, baru X ditekan. Retry hanya sesudah dua observasi segar
  membuktikan belum tercentang, maks 2 klik, gagal =
  DONT_SHOW_NOT_VERIFIED. Akar bug lama: hash banner mencakup
  area checkbox sehingga identitas popup berubah sesudah klik
  pertama dan bot mengklik kedua; hitungan tutup tracker juga
  naik tiap observasi sampai batas 3 sehingga run gagal
  POPUP_CLOSE_FAILED sebelum lobby/menu gacha. Hash kini area
  tengah terkuantisasi tanpa strip checkbox, observasi tidak
  menghitung tutup, tutup hanya dari tekanan X/OK sungguhan.
- Alur NEW utuh sampai tahap Catat menu gacha lagi: popup
  selesai terverifikasi hilang, lobby, 7D, Gift Box, menu gacha
  catat ruby/tiket, hasil run. Log: centang-dont-show,
  dont-show-tercentang-terverifikasi, popup-terverifikasi-hilang.

### Ditambah dari ELERGames (commit 1f2d994, sama dengan GitHub)

- Pembaca digit terkalibrasi: template dari font resmi
  `game_resources/fonts/linebold.ttf`, ROI dari bbox PaddleOCR
  Lobby (level 28) dan Gacha Menu (ruby 130/140, tiket biru 9,
  M 1.040). Terukur di kartu compare ELERGames: 140 skor digit
  0,83/0,72/0,74, tiket 9 skor 0,66, F 0 skor 0,78. Level
  dibaca di lobby, ruby/tiket di menu gacha, masuk hasil run +
  CSV inventory. Bukti dari bahan kalibrasi yang sama, gerbang
  HP tetap; bacaan ditolak tetap kosong jujur.
- Skor NCC digit invarian polaritas: crop template ketat bisa
  membalik suara sudut Otsu (digit 2 linebold skor eksak -1,0).

### Belum ada di ELERGames

- Lobby akun kuning: semua 34 state Lobby satu akun level 28
  badge biru, tidak ada sisi kuning. Sprite
  `intro_super_levelbox.png` kuning ada tetapi tidak terbukti
  indikator akun kuning di lobby, detektor kuning TIDAK
  diaktifkan. Tetap butuh screenshot HP kuning vs bukan kuning.
- Layar TEAM nama Ranger: ada Team & Item Setup dan hasil
  gacha bernama (Balance Ball, Twins Cony, Mozart, dll), tetapi
  tidak ada layar TEAM sesudah pull multi dengan nama target;
  OCR TEAM tetap manual lewat Review.
- Keyframe PNG layar penuh tidak ada di clone (folder keyframes
  kosong, asset_available false); yang ada kartu compare
  1920x580 + metadata OCR bbox_2340 + sprite/font.
- Uji: core 103 unit + 2 replay, bridge 5/5. Belum teruji HP.

## 1.0.2-rust (versionCode 7) — 2026-12-15

James: "gas lagi" sesudah 1.0.1. Paket aman tanpa screenshot HP
baru, urut manfaat. Aplikasi lama tidak diubah, tidak push/merge,
package berdampingan, tanda tangan permanen sama.

### Ditambah

- Layar Review akun needs-review: antrean persisten
  `review-queue.tsv` (format sama core `review.rs`), screenshot
  TEAM tampil di aplikasi, verdict manual Target ketemu / Bukan
  target / Simpan untuk dicek masuk log rapi + baris inventory
  CSV. Tidak ada jalur reset dari layar ini; core `guard_reset`
  hanya mengizinkan reset sesudah verdict Bukan target.
- VPN mengunci REROLL: Mulai REROLL mengecek VPN dulu; belum
  terdeteksi/root tidak bisa cek = dialog langkah nyalakan
  1.1.1.1 + Cek lagi/Batal/jalan sadar Tetap lanjut tanpa VPN
  (tercatat log peringatan). NEW dan Ulangi backup/arsip tidak
  dikunci.
- Konfirmasi banner bertimestamp: Setting REROLL menampilkan
  keadaan + kapan dikonfirmasi + pengingat cek ulang bila banner
  berganti; tombol konfirmasi/batal langsung bekerja; pull tetap
  ditahan sebelum konfirmasi. Timestamp ikut cadangan terenkripsi.
- Pembaca digit siap kalibrasi (`digit_ocr.rs`): ROI config,
  template digit, segmentasi + NCC, tolak skor rendah/ambigu,
  test sintetis dua polaritas. Bawaan belum terkalibrasi, angka
  tetap kosong jujur sampai screenshot menu gacha/lobby James.
- Detektor akun kuning siap kalibrasi (`yellow.rs`):
  KUNING/BUKAN KUNING/TIDAK DIKENAL, tidak menebak, bawaan belum
  terkalibrasi = perilaku sekarang tidak berubah. Terkalibrasi:
  kuning hanya claim aman NEW, REROLL dilarang, tidak dikenal
  skip aman. Gerbangnya screenshot lobby kuning vs bukan kuning.
- Audit cepat: tidak ada kontrol pajangan baru di bagian yang
  disentuh, Stop tidak diubah, log rapi verdict/VPN/banner.
- Uji: core 102/102 (100 unit + 2 replay), bridge 5/5, APK
  791.059 byte tanda tangan v3 terverifikasi. Belum teruji HP.

## 1.0.1-rust (versionCode 6) — 2026-12-15

Hasil tes HP James 1.0.0: proses secara umum sudah bagus, dua
perbaikan dari laporan itu.

### Diperbaiki

- Loading lama masuk lobby tidak lagi membuat bot mati: budget
  boot/idle lobby NEW 90/75 dtk menjadi 300 dtk, loading terbukti
  (template loading_user/data/12th) memperpanjang budget +
  heartbeat log/overlay tiap 15 dtk "Loading masuk lobby, bot
  menunggu", batas akun shell 8 menjadi 15 menit. Loading tanpa
  akhir berhenti dengan kode jelas + screenshot error, akun
  berikutnya lanjut. REROLL GuestLogin/Lobby 90/75 menjadi 300 dtk.
- Catat level/ruby/tiket sesudah claim NEW: tahap Catat masuk
  menu gacha (saran James) untuk melihat ruby + keseluruhan
  tiket, screenshot layar angka terikat akun
  (`stats-<akun>-gacha.png`), keluar Back tanpa pull. Hasil
  tampil di log rapi, hasil run/kartu terakhir, dan CSV
  inventaris kolom Level/Ruby/Tiket. Gagal membaca tidak
  menggagalkan akun.
- Lubang jujur: ROI digit level/ruby/tiket belum terkalibrasi,
  angka masih kosong "belum terbaca" sampai ada screenshot HP
  lobby bersih + menu gacha dengan angka terlihat. Screenshot
  stats yang tersimpan itulah bahan kalibrasinya; tidak ada
  angka karangan, tanpa ML Kit/OpenCV.
- Uji: core 85/85 (83 unit + 2 replay), bridge 5/5, APK
  774.675 byte tanda tangan v3 terverifikasi.

## 1.0.0-rust (versionCode 5, pack template 1) — 2026-12-15

Integrasi akhir rebuild keseluruhan. Belum teruji di HP; gerbang
berikutnya tes HP urut aman di `docs/PANDUAN-TES-HP.md`.
Aplikasi lama v0.7.25 tidak diubah, tidak ada push/merge.
Package `com.finals.lr.rustshell` berdampingan, tanda tangan
permanen yang sama, fokus HP 2340x1080.

### Ditambah

- Template REROLL masuk registry core: 38 template khusus
  (.gray total 1.047.970 byte) + 14 template bersama NEW,
  ROI/threshold/titik tap persis `assets/templates/reroll/REGISTRY.md`.
  Konversi `.gray` lewat `tools/gen_reroll_templates.py`.
- Observer REROLL konteks-gated per fase (`reroll_observe.rs`):
  guest login, Terms, tutorial/nickname, stage 1, lobby, 7D,
  Gift Box, gacha, pull reveal, TEAM.
- REROLL penuh di shell menjalankan `reroll_engine.rs`: konfirmasi
  reset sesi, reset external_swap patokan lama, guest login, Terms
  disiplin satu tap/tunggu/verifikasi, tutorial, stage 1, lobby,
  7D dulu, Gift Box, gacha, pull multi/satuan, TEAM, backup target
  dengan game dihentikan + terbukti berhenti + verifikasi hash,
  arsip zonk/needs-review, anti-loss serialize disimpan sebelum
  tiap aksi, Stop overlay/notifikasi (sesudah pull = arsip dulu),
  hasil per attempt + notifikasi.
- Setting REROLL: target nama bisa diubah (kosong ditolak), maks
  percobaan, pull multi/satuan, folder backup, reset sesi,
  konfirmasi banner target, cek VPN.
- Jadwal NEW: AlarmManager + BootReceiver tahan reboot, selalu
  NEW, catch-up satu kali, jalan berikutnya tampil, notifikasi
  hasil. REROLL tidak pernah dijadwalkan.
- UI lengkap Dark-Slate Control Room: Kontrol hub dua kartu
  NEW/REROLL (status, hasil terakhir, Mulai/Stop), Setting NEW,
  Setting REROLL, Log rapi + filter + salin/bagikan + Download
  Log Keseluruhan zip tersensor + screenshot error bisa dibuka,
  Lainnya (izin root/overlay/notifikasi/baterai/alarm, OTA,
  inventaris, cadangan, tentang/changelog), MID/PROGRES terkunci
  jelas. Maks 2 ketuk dari Kontrol sampai bot jalan.
- OTA: URL bawaan GitHub raw FinalsLR, cek `release.json`,
  sinkron pack template dari `manifest.json`, verifikasi ukuran
  + SHA-256 tiap berkas, downgrade ditolak, error menyebut berkas.
  Paket server lokal disiapkan, tidak dipublish.
- Inventaris: hasil NEW/REROLL persisten, ekspor CSV kolom
  spreadsheet James lewat file picker/bagikan, kolom belum
  terbaca kosong.
- Cadangan aman: ekspor/impor profil + pengaturan terenkripsi
  berpassword (`backup_vault.rs`, salt/nonce SecureRandom),
  file picker, password salah ditolak jelas. Isi profil tidak
  pernah ditampilkan/dilog.
- Keamanan: satu bot jalan, Stop di semua keadaan kecuali swap,
  root allowlist core, log tanpa rahasia, peringatan folder
  backup terbuka, akun kuning tidak ditebak.

### Lubang jujur (belum terbukti)

- OCR TEAM: tidak ada jalur OCR ringan tanpa ML Kit/OpenCV di
  shell ini. Layar TEAM terbukti template, kandidat kosong,
  hasil selalu needs-review + terarsip + screenshot TEAM untuk
  dicek manual. Tidak ada vonis zonk dari bacaan kosong.
- Banner target gacha tidak punya template: pull hanya sesudah
  James mengonfirmasi banner di Setting REROLL dan layar gacha
  terbukti `gacha_header`. Belum terkonfirmasi = pull ditahan.
- Skor template REROLL belum terukur ulang di HP James; ROI/
  threshold dari pack lama v0.7.25.
- VPN hanya dicek/ditampilkan, tidak mengunci REROLL seperti
  aplikasi lama.

### Uji

- Core Rust: 81/81 test lulus (79 unit + 2 replay).
- Bridge JNI: 5/5 test lulus.
- APK final terverifikasi tanda tangan, isi tanpa OpenCV/ML Kit/
  keystore/profil, hash cocok paket server lokal.
- Tes HP: belum. Urutan aman di `docs/PANDUAN-TES-HP.md`.

## 0.3.0-new (versionCode 4)

NEW penuh Rust: checklist akun urutan centang, swap aman, Guest
Login, Terms, popup, lobby, 7D, Gift Box, Stop overlay/notifikasi,
hasil run, screenshot error. Tanpa OpenCV/ML Kit.

## 0.2.0-overlay-swap (versionCode 2)

Overlay Dark-Slate + Stop overlay/notifikasi, sembunyi selama
Terms, swap profil `.xml` bernama apa pun dengan backup, hash,
rollback, pulihkan backup terakhir.

## 0.1.0 shell

APK shell Rust pertama: core hidup di HP, uji state machine.
