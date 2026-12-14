# DESIGN.md — FinalsLR (redesign total, tahap design)

Status: arah A Dark-Slate Control Room dipilih James 2026-12-11. Design
v0.7.18 split: NEW dan REROLL dipisah sebagai dua fitur yang berdiri
sendiri. Preview disetujui James; implementasi kode selesai di v0.7.18.
Preview: `~/workspace/your_files/finalslr-redesign-preview/finalslr-redesign-preview.html`
Inventaris/IA/token/komponen: `docs/redesign-inventaris-ia.md`

**Status: Terimplementasi di v0.7.18, disempurnakan v0.7.24 audit HP.** Hub dua kartu, config
terpisah, run gate per fitur, log dan overlay per fitur; setting tampil tepat
di bawah kartu pemiliknya, status hub/overlay dari state aktif nyata,
label tombol overlay menyebut mode, REROLL manual + konfirmasi reset,
jadwal memaksa NEW. Belum teruji HP untuk v0.7.24.

## Prinsip

1. Status bot terbaca dalam 2 detik: mode, tahap, akun, hasil terakhir.
2. Satu tugas utama per layar; aksi utama di thumb zone bawah.
3. Target sentuh ≥48dp, jarak antar target ≥8dp, kontras teks AA ≥4,5:1
   (dihitung, bukan dikira).
4. State lengkap: kosong, loading, error, disabled, aktif, selesai, gagal.
   Status tidak hanya warna: selalu ada teks/ikon.
5. Overlay tidak kedip, tidak menutupi area penting game, parkir aman,
   render hanya saat state berubah.
6. Aman portrait 1080×2340 dan landscape 2340×1080, safe area notch/gesture.
7. Semua fungsi lama tetap ada, tidak ada kontrol pajangan. Logika bot,
   vault, OTA tidak diubah; hanya sambungan UI.
8. Copy spesifik dan manusia: sebut akibatnya ("Hentikan NEW", bukan "OK").
9. Satu bot jalan dalam satu waktu; fitur yang tidak jalan terkunci dengan
   alasan tertulis, bukan mati diam.
10. Overlay hanya menampilkan fitur yang sedang aktif beserta setting
    turunannya — tanpa campuran fitur lain.

## Arah visual terpilih

- **A Konsol Operasi** — dark slate + hijau sinyal, evolusi identitas sekarang.
  Serius, padat informasi, cocok pemakaian lama.
- **B Editorial Terang** — kertas terang, tinta hitam, aksen merah. Kontras
  tinggi, terasa seperti alat kerja cetak, beda total dari sekarang.
- **C Neon Arcade** — navy gelap, cyan/magenta, energi game. Paling ekspresif,
  risiko lelah mata pemakaian lama.

Token per arah ada di preview dan dokumen IA. Arah terpilih menjadi token
final; dua lainnya dibuang, tidak dicampur.

## IA baru (ringkas)

Bottom nav 4: **Kontrol · Akun · Atur · Log**.

- **Kontrol** (hub dua fitur): kartu FITUR NEW dan kartu FITUR REROLL,
  masing-masing dengan status, tahap, Start/Stop sendiri, dan tombol
  Setting sendiri. Satu kartu berjalan = kartu lain terkunci dengan alasan
  tertulis. MID/PROGRES tetap terkunci terpisah di bawah, fail-closed
  dengan alasan dan syaratnya.
- **Setting NEW** (dari kartu NEW dan dari Atur): daftar akun centang +
  urutan (grip + checkbox 48dp), klaim 7D on/off, Gift Box on/off,
  penanganan popup, jangan ulangi akun selesai hari itu, jadwal NEW
  sendiri (07.00 WITA, NEW saja).
- **Setting REROLL** (dari kartu REROLL dan dari Atur): TARGET REROLL
  (tambah/ubah/hapus/reset), maks percobaan 20, pull multi/satuan, backup
  folder `/sdcard/BackupLR`, reset sesi, jadwal REROLL: Mati, manual saja.
- **Akun**: profil, brankas, impor, aktif/nonaktif.
- **Atur**: tautan Setting NEW / Setting REROLL, jadwal NEW, jadwal
  REROLL (baris info, bukan opsi), overlay, kalibrasi, izin/root, OTA.
- **Log**: lihat, salin, download keseluruhan, hapus, riwayat — log dan
  hasil NEW terpisah dari REROLL.
- **Overlay per fitur**: pill collapsed (status + tahap + akun/percobaan)
  dan panel expanded (tahap lengkap, setting turunan fitur aktif, satu
  tombol Stop fitur yang sedang jalan). Overlay fitur lain menampilkan
  "Terkunci — [fitur] sedang berjalan".

Tahap NEW: Login → Popup → Lobby → 7D → Gift → Klaim.
Tahap REROLL: Reset → Login → Stage → 7D → Gacha → Kartu → Backup.

## Config terpisah

| Kelompok | Isi | Pemilik |
|---|---|---|
| `new_config` | akun dicentang + urutan, klaim 7D on/off, Gift Box on/off, penanganan popup, jangan ulangi akun selesai hari itu, jadwal NEW (07.00 WITA, aktif) | Fitur NEW |
| `reroll_config` | TARGET REROLL, maks percobaan 20, pull multi/satuan, backup folder `/sdcard/BackupLR`, reset sesi | Fitur REROLL |
| Shared (bukan milik fitur) | izin overlay, kalibrasi template, OTA / Bot Pack, unduh log keseluruhan, keluar aplikasi | Aplikasi |

- `new_config` dan `reroll_config` tersimpan lokal di HP, tidak ditimpa
  update APK/Bot Pack, dan tidak pernah saling membaca atau menimpa.
- Log, progres, dan hasil tiap fitur tersimpan terpisah
  (`new_log`/`new_result` vs `reroll_log`/`reroll_result`).
- Akun kuning dilarang REROLL: detektor akun kuning wajib lolos dulu;
  REROLL tidak pernah jalan pada akun kuning (KUNING / BUKAN KUNING /
  TIDAK DIKENAL — tidak pernah menebak bila tidak terbaca).

## Keputusan jadwal REROLL (final, James 2026-12-11)

REROLL default manual saja, tanpa jadwal otomatis. Jadwal REROLL tidak
ditampilkan sebagai opsi aktif: tampil baris "Jadwal REROLL: Mati, manual
saja" + catatan "Bila nanti diminta, ditambah terpisah." Tidak ada switch
jadwal REROLL di Setting REROLL maupun di Atur.

## Kontrak isolasi (R1–R10)

- **R1** Status terbaca 2 detik — kata status selalu teks paling besar,
  warna hanya menguatkan.
- **R2** Satu aksen hijau #22D47F; amber/merah hanya untuk status.
- **R3** Sentuh 48dp, jarak 8dp.
- **R4** Belum siap = ditolak dengan alasan (MID, PROGRES).
- **R5** Overlay tidak berkedip — render hanya saat state berubah.
- **R6** Stop tidak mematikan aplikasi.
- **R7** Ragu = perlu dicek, bukan selesai.
- **R8** Satu bot jalan — kartu fitur lain terkunci dengan alasan;
  Start-nya mati, Setting-nya tetap bisa dibuka.
- **R9** Jadwal tidak bocor antar fitur — jadwal NEW tidak pernah memicu
  REROLL; REROLL manual saja.
- **R10** Stop satu fitur tidak mematikan setting, progres, log, atau
  hasil fitur lain; overlay hanya fitur aktif.

## OverlayState (kontrak data overlay)

`OverlayState` membawa `mode` (NONE / NEW / REROLL) plus state per fitur —
tidak pernah satu blob campuran:

- NEW: `stage` (Login/Popup/Lobby/7D/Gift/Klaim), `activeAccount`,
  `doneToday` (x/12), `claim7d` on/off, `claimGiftBox` on/off.
- REROLL: `stage` (Reset/Login/Stage/7D/Gacha/Kartu/Backup), `attempt`
  (x dari `maxAttempts` 20), `targets` aktif, `lastCard`,
  `pullMode` (multi/satuan), `backupFolder`.

Aturan render:

- Sumber gate `BotActivity` dibedakan: `overlay-new` vs `overlay-reroll`.
  Gate hanya mengizinkan overlay milik fitur yang sedang jalan.
- Render overlay hanya dari state fitur aktif (`mode` yang sedang jalan).
  Bila `mode` = NEW, panel tidak membaca field REROLL sama sekali — dan
  sebaliknya. Tidak ada tombol atau info fitur lain kecuali Stop fitur
  yang sedang jalan.
- Bila fitur lain diminta saat satu fitur jalan, overlay menampilkan state
  terkunci: "Terkunci — [fitur] sedang berjalan" + nama fitur yang jalan
  dan tahapnya, tanpa tahap/info fitur yang terkunci.

## Rencana implementasi (test-first, sesudah design disetujui)

1. **Komponen** — kartu fitur, stepper tahap per fitur, baris akun
   centang+grip, chip target, banner terkunci; test UI per komponen.
2. **ViewModel per fitur** — `NewViewModel` (baca/tulis `new_config`,
   progres NEW) dan `RerollViewModel` (baca/tulis `reroll_config`,
   progres gacha); test unit: config tidak bocor antar fitur.
3. **Runner gate** — satu bot jalan; Start fitur lain ditolak saat satu
   fitur jalan; test: Start REROLL saat NEW jalan → ditolak + alasan.
4. **Jadwal terpisah** — jadwal NEW hanya memicu NEW; tidak ada pemicu
   jadwal REROLL (manual saja); test: trigger jadwal NEW tidak pernah
   memanggil runner REROLL.
5. **Overlay** — `OverlayState` + gate `overlay-new`/`overlay-reroll`;
   test: render NEW tidak mengandung field REROLL, render terkunci saat
   fitur lain jalan.
6. **Uji HP** — alur lengkap NEW lalu REROLL di HP James, verifikasi
   overlay di atas game asli; CHANGELOG v0.7.18 sudah ditulis sebelum
   build/OTA.
