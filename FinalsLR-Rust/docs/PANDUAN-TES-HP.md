# Panduan tes HP FinalsLR Rust

## Tes 1.0.26-rust (2026-12-21)

Kirim zip log sesudah tiap langkah yang hasilnya beda.

1. **2-3 akun diawasi**, termasuk Anya atau Cony-4 (yang ikon 7D-nya
   tidak terdeteksi). Ringkasan harus menulis hasil 7D per akun. Buka
   Lainnya > Log > `lobby-...-7d-tidak-ada.jpg`: ikon 7D memang tidak
   ada? Kalau ternyata ada, kirim screenshot itu (template meleset).
2. **Popup susulan**: kalau ada popup muncul saat 7D/Gift Box, log
   `popup-susulan-7d` / `popup-sesudah-lobby` harus maks 3x untuk popup
   OK yang sama. Bot menekan OK padahal tidak ada popup = Stop, kirim log.
3. **Game mati**: saat bot di 7D, tutup paksa game lewat Info aplikasi.
   Dalam ±10 dtk log menulis `GAME_CLOSED`, lalu game dibuka ulang sekali.
4. **Layar**: kunci layar Geser / tanpa kunci, jadwal 2 menit lagi,
   matikan layar. Layar harus menyala sendiri dan bot jalan.
5. **Jeda jaringan**: matikan WiFi dan data saat bot di lobby. Log
   menulis jeda 2 menit, layar tetap menyala (boleh redup), tombol Stop
   terlihat dan bekerja. Nyalakan lagi: akun yang sama diulang.
6. **Run terakhir**: begitu batch mulai, kartu NEW menulis "belum sampai
   selesai", lalu berganti ringkasan saat batch selesai.

## Tes 1.0.10-rust (2026-12-20)

1. Install APK menimpa shell, versi 1.0.10-rust. Buka tab
   Database: akun folder profil tampil, angka lama/belum
   terbaca jujur, cari nama jalan.
2. Overlay pemilih akun: tampilkan overlay di atas game,
   ketuk Akun, cari nama, ketuk akun bukan aktif, ketuk
   Login akun ini. Game harus berhenti, swap jalan, game
   terbuka lagi di akun pilihan; checklist NEW tidak berubah;
   tab Database mencatat Login manual overlay + Terakhir
   Login. Ulangi saat bot jalan: pilihan harus terkunci,
   Stop tetap bisa. Tutup akun kembali ke pill kecil.
3. NEW 2-3 akun diawasi: Guest Login tidak ditekan beruntun
   cepat; popup banyak diselesaikan sampai habis sebelum
   ganti akun; dialog keluar game bila muncul ditekan
   CANCEL bukan OK; Gift Box claim satuan Congratulations
   ditutup sendiri lalu lanjut; tahap Catat tidak menunggu
   menit-menitan, Level/Ruby/Tiket/Stamp terisi atau belum
   terbaca + screenshot angka tersimpan.
4. Sesudah NEW: tab Database terisi per akun, ekspor CSV
   bisa dibuka. Bila ada yang berhenti diam, kirim log zip
   keseluruhan.
5. NEW bersih baru REROLL 1 percobaan diawasi.

Urutan aman dari yang paling tidak berisiko. Berhenti di langkah
yang gagal, kirim log zip + screenshot error, jangan lanjut ke
langkah yang lebih berisiko. Bot FinalsLR lama jangan jalan
bersamaan. Fokus HP 2340x1080.

## 0. Pasang dan cek dasar (tanpa menyentuh game)

1. Install `FinalsLR-Rust-shell.apk` menimpa shell lama
   (tanda tangan sama, package berdampingan dengan aplikasi lama).
2. Buka aplikasi: Kontrol menampilkan kartu NEW dan REROLL,
   MID/PROGRES terkunci.
3. Lainnya: Cek root Magisk (harus uid=0), beri izin overlay,
   notifikasi, baterai tanpa batas, alarm tepat waktu.
4. Lainnya: Jalankan uji core Rust, semua harus LULUS.
5. Kontrol: Tampilkan overlay, pastikan overlay muncul dan bisa
   diseret, lalu Sembunyikan overlay.

## 1. NEW satu akun diawasi

1. Setting NEW: pilih folder profil, centang tepat 1 akun yang
   aman diuji. Claim 7D dan Gift Box menyala.
2. Kontrol: Mulai NEW. Awasi swap, login, Terms (overlay hilang
   selama Terms), popup, lobby, 7D, Gift Box. Di popup
   don't-show: bot klik sekali, tunggu, centang terbukti, baru
   X. Tidak boleh klik don't-show kedua yang mematikan centang.
3. Sesudah claim, bot masuk menu gacha untuk mencatat
   level/ruby/tiket lalu keluar Back tanpa pull. Perhatikan:
   tidak ada pull yang terjadi.
4. Hasil harus tampil di kartu NEW dan notifikasi, termasuk
   baris Level/Ruby/Tiket terbaca angka (1.0.4 terukur membaca
   level 3, ruby 6, tiket 0 di screenshot HP; bandingkan dengan
   angka di game, kirim screenshot stats-<akun>-gacha.png bila
   angkanya beda/kosong). Cek Log:
   dont-show-tercentang-terverifikasi, popup-terverifikasi-
   hilang, tahap Catat tercapai, heartbeat loading bila lama.
   Gift Box isi 0/200 harus selesai kosong dan isi 1/200
   ACCEPT satuannya ditekan; panel 7D Day 7 semua centang
   harus lanjut Gift Box, bukan SEVEN_DAY_UNVERIFIED.
5. Loading lama masuk lobby: overlay harus menampilkan
   "Loading masuk lobby, bot menunggu", bot tidak mati.
6. Ulangi dengan Stop dari overlay di tengah jalan pada akun
   berikutnya; bot harus berhenti dan hasil tercatat dihentikan.

## 2. Jadwal NEW

1. Setting NEW: aktifkan jadwal 2 menit dari sekarang, simpan.
   Jalan berikutnya harus tampil benar.
2. Tunggu alarm: NEW harus jalan sendiri untuk akun dicentang
   yang belum selesai hari ini, hasil masuk notifikasi.
3. Reboot HP, buka aplikasi: jalan berikutnya tetap tampil.
   Jadwal tidak boleh pernah menjalankan REROLL.

## 3. Log, inventaris, cadangan (tanpa bot)

1. Log: Download Log Keseluruhan, buka zip, pastikan log rapi
   tersensor + screenshot error (bila ada) + inventory.csv.
2. Lainnya: Ekspor inventaris CSV, cek kolomnya persis
   spreadsheet dan kolom belum terbaca kosong.
3. Lainnya: Ekspor cadangan berpassword, lalu Impor cadangan itu
   dengan password salah dulu (harus ditolak jelas), baru password
   benar ke folder tujuan uji. Pengaturan harus kembali.

## 4. OTA (cek saja dulu)

1. Lainnya: URL bawaan GitHub, Cek & Sinkronkan Update.
2. Selama paket server lokal belum diupload James ke GitHub,
   hasil yang benar adalah error menyebut berkas/HTTP, bukan
   sukses palsu. Versi lama tetap jalan.
3. Sesudah James upload isi folder `rust-releases/` dari `FinalsLR-Rust-server.zip` ke
   `server/rust-releases/` repo: cek lagi, semua berkas harus
   terverifikasi hash. Downgrade harus ditolak.

## 5. REROLL satu percobaan diawasi (paling berisiko, terakhir)

Prasyarat: akun aktif di game sudah di-backup manual atau memang
boleh hilang. VPN menyala (REROLL sekarang terkunci bila VPN
belum terdeteksi; ada jalan sadar Tetap lanjut tanpa VPN).
Banner gacha target dicek manual di game, lalu konfirmasi di
Setting REROLL dan perhatikan timestamp konfirmasinya tampil.

1. Setting REROLL: target izuku/katsuki/shoto, maks percobaan 1,
   pull multi, folder backup `/sdcard/BackupLR`, reset sesi
   menyala, konfirmasi banner target aktif, Simpan.
2. Cek VPN sekarang, catat hasilnya.
3. Kontrol: Mulai REROLL, baca dialog konfirmasi reset, mulai.
4. Awasi urutan: reset sesi, guest login, Terms (overlay hilang),
   tutorial/nickname, stage 1, lobby, 7D, Gift Box, banner gacha,
   pull, TEAM.
5. Hasil yang diharapkan versi ini: sesudah pull, akun terarsip
   needs-review ke folder zonk (OCR TEAM belum tersedia), bot
   berhenti, screenshot TEAM tersimpan, inventaris bertambah
   satu baris Needs Review. Itu perilaku aman yang benar, bukan
   kegagalan.
6. Buka Review akun dari Kontrol/Setting REROLL: akun pending
   tampil dengan screenshot TEAM. Tandai Target ketemu / Bukan
   target / Simpan untuk dicek; cek log rapi dan CSV inventaris
   bertambah baris verdict manual. Tidak ada tombol reset di
   layar Review.
7. Uji kunci VPN sekali dengan VPN mati: Mulai REROLL harus
   menampilkan dialog VPN dan bot tidak jalan; nyalakan VPN lalu
   Cek lagi. NEW tetap jalan tanpa VPN.
8. Cek folder arsip berisi profil dan hash-nya ada di log.
   Jangan reset manual sebelum arsip terbukti.
9. Uji Stop sesudah pull pada percobaan berikutnya hanya bila
   langkah 5 bersih: Stop harus mengarsip dulu, bukan langsung
   berhenti/reset.

## Bila gagal di tengah

- Jangan buka game dulu bila swap/backup belum terbukti.
- Kontrol menampilkan Arsip tertunda bila pull belum terarsip:
  pakai Ulangi backup/arsip.
- Kirim zip log keseluruhan + sebutkan langkah terakhir yang
  terlihat di overlay.

## Tes ulang 1.0.8-rust (lakukan paling dulu)

1. Install menimpa shell lama. Eyebrow harus menampilkan
   1.0.8 dan Lainnya > Tentang harus 1.0.8-rust
   (versionCode 13). Bila masih 1.0.6/1.0.7, APK yang
   terpasang bukan deliverable 1.0.8, berhenti dan lapor.
2. NEW 2-3 akun diawasi (menggantikan tes 1.0.7 yang belum
   sempat jalan): klik responsif, Terms/don't-show tetap
   sekali klik + verifikasi, overlay hilang selama Terms,
   bot tidak masuk toko. Popup yang menutupi lobby sebagian
   harus tetap ditutup X-nya walau ikon Gift Box terlihat.
   Panel 7D/Gift Box yang fade-in tidak boleh divonis
   sudah-claim/kosong sebelum stabil; bot boleh menunggu
   sekitar 1 detik di panel, itu debounce baru, bukan macet.
3. Antrean popup panjang: popup berikutnya di posisi X sama
   ditutup tanpa centang don't-show kedua. Bila run berhenti
   POPUP_CLOSE_FAILED di antrean, kirim log zip (batas tutup
   sekarang dikunci ke posisi).
4. Sesudah NEW bersih: REROLL 1 percobaan diawasi. Urutan
   pull harus rubi dulu (multi/satuan sesuai setting), tiket
   terakhir. Back menuju TEAM maks 2x lalu bot menunggu
   bukti, tidak Back berulang keluar game. Hasil tetap
   needs-review terarsip (OCR TEAM belum ada).
5. Log: Download Log Keseluruhan, zip harus jadi dan log
   tersensor. Inventaris: attempt REROLL menambah baris
   baru, tidak menimpa baris attempt sebelumnya hari sama.
6. Cadangan: ekspor lalu impor password benar harus jalan;
   jangan uji impor cadangan hasil edit manual di HP utama.
7. OTA cek terakhir saja. Paket server lokal belum
   dipublish; hasil benar sebelum upload James adalah error
   berkas/HTTP, bukan sukses palsu.

## Tes ulang 1.0.7-rust

1. Install menimpa shell lama, versi harus 1.0.7-rust.
2. NEW 2-3 akun diawasi: klik terasa lebih responsif, don't-show
   dan Terms tetap sekali klik, bot tidak masuk toko/menu lain.
   Bila sempat nyasar, log harus mencatat layar-nyasar-kembali
   dan bot kembali sendiri lalu lanjut.
3. Perhatikan screenshot error/stats tetap tersimpan bila ada
   yang berhenti (jalur screencap raw baru).
4. REROLL 1 percobaan diawasi bila NEW bersih: tutorial/stage
   klik lebih cepat dan tidak masuk toko dari lobby.

## Tes ulang 1.0.6-rust

1. Install menimpa shell lama. Eyebrow/Tentang harus 1.0.6.
2. Bila Kontrol menyebut arsip tertunda/swap terputus, NEW,
   REROLL, swap, dan jadwal harus ditolak sampai pemulihan
   selesai. Selesaikan pemulihan itu dulu.
3. NEW 2-3 akun diawasi (tes 1.0.5 di bawah tetap berlaku).
   Hasil run menyebut sisa claim manual dan akun tidak
   diproses bila ada.
4. Uji kunci VPN REROLL dengan VPN mati SEBELUM REROLL
   sungguhan: dialog VPN muncul, bot tidak jalan.
5. REROLL pertama maks 1 percobaan: checklist pra-run harus
   menyebut akun aktif dan tombol mulai mati sebelum centang
   bukan kuning/boleh hilang dicentang.
6. Sesudah tes jadwal, matikan jadwal lagi bila tidak mau
   jalan tanpa pengawasan. OTA cek terakhir; paket Rust
   sekarang di server/rust-releases, terpisah dari OTA lama.

## Tes ulang 1.0.5-rust

1. Install menimpa shell lama, NEW 2-3 akun diawasi.
2. Akun yang berhenti di layar GUEST Login harus ditekan Guest
   Login-nya, bukan diam sampai timeout. Log boot-heartbeat
   muncul bila menunggu lama.
3. Tap to Start maksimal 8 tap lalu berhenti jelas
   TAP_TO_START_STUCK, tidak loop menit-menitan.
4. Gift Box ACCEPT satuan yang memunculkan kotak reward harus
   ditutup dan lanjut masuk menu gacha Catat.
5. Hasil run menampilkan Level/Ruby/Tiket; tahap Catat yang
   menunggu mencatat stats-heartbeat berskor.
6. Download zip log: screenshot error hanya dari run terakhir,
   ada catatan jumlah screenshot lama yang tidak disertakan.
