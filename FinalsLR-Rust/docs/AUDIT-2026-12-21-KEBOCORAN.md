# Audit kebocoran alur NEW + perbaikan 1.0.26

- Status: A1-A16 dan B1-B15 sudah diperbaiki di 1.0.26-rust. Belum
  dites di HP. Bagian D menunggu keputusan James.
- Dasar: 1.0.25-rust (commit 3d0993f). Disetujui James 2026-12-21: 7
  perbaikan awal ("Perbaiki bocor dulu") + audit kebocoran lain.
- Kebocoran = akun gagal, terlewat, atau tercatat "Sukses" padahal
  penyebabnya bisa ditangani bot.
- Bukti = skenario yang dijalankan di mesin asli (`NewEngine`) atau di
  `NewBot` asli dengan HP tiruan. Belum ada bukti dari HP.

## A. Mesin (`src/new_engine.rs`, tes di `tests/kebocoran.rs`)

| # | Kebocoran di 1.0.25 | Akibat | Perbaikan |
|---|---|---|---|
| A1 | Popup X susulan sebelum 7D dibuka membuat mesin mengira panel 7D sudah terbuka | Ikon 7D tidak pernah ditekan, `SEVEN_DAY_UNVERIFIED` 60 dtk | X tanpa bukti panel = popup susulan; ditutup dengan jeda 900 ms, maks 10 |
| A2 | Popup yang cuma punya OK di 7D / sebelum Gift Box terbuka tidak pernah ditekan | Gagal 60 / 30 dtk | OK ditekan bila stabil 900 ms, maks 3x, tidak pernah bila ada CANCEL. Lobby masih terlihat: ikon dicoba dulu, OK hanya bila ikon tidak merespons |
| A3 | Ikon 7D hilang sesudah ditekan | Diam sampai 60 dtk | Cek "7D tidak ada" (9 dtk) berlaku lagi |
| A4 | Panel 7D sempat terlihat lalu balik ke lobby (mis. error jaringan) | Diam sampai 60 dtk | Lobby stabil 2,4 dtk = buka ulang, maks 3 cek |
| A5 | Terlempar ke layar login / Tap to Start saat 7D, Gift Box, atau pulang | Back ditekan di layar login, gagal 60 dtk | `SESSION_DROPPED` sesudah 1,2 dtk, game dibuka ulang sekali |
| A6 | Loading atau dialog jaringan memakan jatah waktu tahap | Gagal walau game sudah pulih | Jam tahap berhenti selama itu, maks 150 dtk per akun |
| A7 | Ikon 7D baru muncul sesudah Gift Box | 7D terlewat tapi "Sukses" | Pulang dari Gift Box: cek ikon sekali lagi, 7D + Gift Box diulang maks 1x |
| A8 | Pulang ke lobby lebih dari ±7 dtk | `GIFTBOX_EXIT_LOST` padahal jatahnya 25 dtk | Tetap maks 3 Back, lalu menunggu sampai 25 dtk |
| A9 | Tap "buka ulang" Gift Box buta di koordinat tetap | Mengetuk popup yang menutupi | Hanya bila lobby terbukti, jeda 2,4 dtk antar tap |
| A10 | Accept All menyisakan 1 item ber-ACCEPT | "Sukses" palsu | ACCEPT satuan maks 2 ronde, lalu "sisa claim manual" |
| A11 | Layar kosong sesaat sesudah OK dianggap claim berhasil | "Sukses" palsu | Menunggu bukti panel/lobby 3 dtk |
| A12 | Layar Congratulations kedua yang lambat | `GIFTBOX_CONGRATULATIONS_STUCK` | Hitungan tap mulai ulang tiap layar baru |
| A13 | Tahap Catat bisa menggagalkan akun yang claim-nya beres | Akun diulang / jeda jaringan | Catat selalu berakhir selesai |
| A14 | Jatah RETRY jaringan dihitung per akun | Gangguan ke-4 yang pulih tetap gagal | Dialog tidak terlihat 30 dtk = gangguan baru |
| A15 | Dialog "end the game" yang macet ditekan 720x | 12 menit terbuang | Maks 8 CANCEL, lalu `END_GAME_STUCK` |
| A16 | Panel 7D / Gift Box yang X-nya tampil lebih dulu daripada isinya langsung ditutup | Dibuka-tutup sampai gagal | Tunggu isi panel 1,2 dtk dulu |

## B. Batch dan app (`NewBot.java`, tes: `android-shell/tests/batch/run.sh`)

| # | Kebocoran di 1.0.25 | Perbaikan |
|---|---|---|
| B1 | 3 akun beruntun gagal kode sama = batch mati, akun "dijadwalkan ulang" tidak pernah diulang | Jeda 10 lalu 20 menit dan lanjut; ketiga kali baru berhenti. Kode kerusakan HP/app tetap langsung berhenti. Tombol Stop tetap terlihat selama jeda |
| B2 | Login ditolak diulang terlalu cepat pada batch kecil | Jarak minimal 10 menit sebelum putaran ulang (log HP: ulangan 10-25 menit kemudian yang berhasil) |
| B3 | `ERROR_NETWORK` sesudah restart di tempat tidak dapat jeda | Masuk jeda jaringan yang sama |
| B4 | Jatah jeda jaringan dihitung per batch | Mulai ulang sesudah ada akun yang selesai (berlaku juga untuk jeda B1) |
| B5 | "Tidak diproses" menyebut nama akun yang salah | Nama dari antrean yang benar-benar dijalankan |
| B6 | Swap gagal tidak pernah diulang | 1x di putaran ulang, kecuali keadaan profil tidak aman |
| B7 | Akun macet bisa makan 4 x 12 menit | Kode batas waktu tidak restart di tempat, langsung putaran ulang |
| B8 | Game crash ditunggu 300 dtk | Portrait 8 dtk + proses game mati = `GAME_CLOSED`, dibuka ulang |
| B9 | Layar HP mati saat jeda / jadwal 07:00 | Wakelock selama batch + layar dinyalakan sebelum game dibuka. PIN tidak pernah dilewati |
| B10 | Jam sistem berubah menggeser timeout | Jam monotonic |
| B11 | App ditutup Android di tengah batch tidak berjejak | "Run terakhir" ditulis saat mulai |
| B12 | Hasil 7D tidak terlihat | Hasil 7D per akun, jumlah "7D tidak ada", 1 screenshot lobby per batch |
| B13 | Kode gagal tanpa penjelasan; log Back selalu "Keluar menu gacha" | Penjelasan ditambah, log dari mesin saja |
| B14 | Satu error Java di tengah akun menutup aplikasi, sisa batch hilang | Hanya akun itu yang gagal (`BOT_ERROR`), batch lanjut |
| B15 | Ringkasan: "Anya" menghapus baris "Anya 2"; batch kena batas 6 jam ditulis "NEW selesai" | Baris per nama persis; "NEW selesai sebagian" bila ada yang tidak diproses |

## C. Tidak diubah

- Perilaku claim 7D; GO tidak pernah ditekan.
- Gift Box hanya sesudah status 7D terbukti (atau "7D tidak ada" 9 dtk).
- Dialog keluar game hanya CANCEL. Profil `.xml` tidak dibaca/dilog.
- Akun tidak pernah ditandai permanen "tidak punya 7D".
- REROLL tidak disentuh dan tidak diaudit di sini.

## D. Usulan, menunggu keputusan James

1. Claim sudah terbukti tapi pulang ke lobby gagal: catat "Selesai"
   dengan catatan, atau tetap diulang (sekarang diulang).
2. 7D macet 2x: tetap buka Gift Box, atau tetap gagal (sekarang gagal).
3. Batch berhenti sebelum semua akun selesai: jalan lagi otomatis nanti.
4. Level akun turun dari catatan terakhir: beri peringatan (tanda
   profil salah / akun ter-reset).

## E. Bukti

- Mesin: 27 tes `tests/kebocoran.rs`; 23 di antaranya gagal di mesin
  1.0.25, 4 lainnya penjaga supaya perbaikan tidak kebablasan.
- Batch: 31 skenario memakai `NewBot.java` asli, HP tiruan, dan jam
  virtual. Tiap perbaikan dirusak satu per satu untuk memastikan
  tesnya menangkap.
- Sisa: tes HP oleh James, urutannya di `docs/PANDUAN-TES-HP.md`.
