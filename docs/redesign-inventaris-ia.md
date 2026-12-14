# Redesign FinalsLR — inventaris, IA, token, komponen

Basis audit UI v0.7.16: `docs/audit-uiux-pro-max-0.7.17.md` (kontras AA
terhitung, target 48dp, jarak overlay diperbaiki 8dp, dialog target error
inline). Skill: ui-ux-pro-max, antislop during, interface-design,
frontend-design, better-interface/accessibility/layout/motion/writing,
mobile-app-designer, design-systems, create-design-md. Superpowers belum
terinstall global, tidak diklaim.

Status design: v0.7.17+split — NEW dan REROLL dipisah sebagai dua fitur
yang berdiri sendiri. Preview persetujuan — belum implementasi kode.
Preview: `~/workspace/your_files/finalslr-redesign-preview/finalslr-redesign-preview.html`

## Inventaris layar/state sekarang

| Area | Isi sekarang | Masalah |
|---|---|---|
| Kontrol (satu scroll panjang) | MODE BOT, TARGET REROLL, OVERLAY, AUTO BOT, JADWAL, KALIBRASI, LOG BOT | Semua tugas ditumpuk; status bot tidak jadi yang pertama terbaca |
| MODE BOT | NEW/REROLL pilih, MID/PROGRES belum siap | Alasan belum siap kurang menonjol |
| TARGET REROLL | daftar, tambah/ubah/hapus/reset | Sudah baik; perlu ringkasan di kartu status |
| OVERLAY | saklar, tampilkan, jalankan semua, hentikan background | Tiga konsep (overlay/bot/app) mudah tertukar |
| AUTO BOT | terms watcher, jeda swap, dry-run, riwayat | Pengaturan jarang dipakai menyaingi aksi utama |
| JADWAL | status, atur jam, nonaktifkan | NEW-only perlu tertulis di UI |
| KALIBRASI | template, definisi tugas, buka kalibrasi | Teknis, cocok tab Atur |
| LOG BOT | lihat/salin/download/hapus | Layak tab sendiri |
| Profil | profil aktif, daftar, brankas, impor | Status akun kuning belum ada detektor |
| Lainnya | status perangkat, OTA, diagnostik, keluar | Campuran izin, update, keluar |
| Overlay | pill mini, panel expanded, running/stopped/error, gated saat tugas jalan | Status tahap harus terbaca sekilas; parkir aman |

## IA baru

Bottom nav 4: **Kontrol · Akun · Atur · Log**.

- **Kontrol — hub dua fitur.** Kartu FITUR NEW (status, tahap
  Login→Popup→Lobby→7D→Gift→Klaim, akun aktif, 3/12 selesai, Start/Stop
  NEW sendiri, tombol Setting NEW) dan kartu FITUR REROLL (status, tahap
  Reset→Login→Stage→7D→Gacha→Kartu→Backup, percobaan 3/20, target
  izuku·katsuki·shoto, Start/Stop REROLL sendiri, tombol Setting REROLL).
  Satu kartu berjalan = kartu lain terkunci dengan alasan tertulis.
  MID/PROGRES tetap terkunci terpisah di bawah.
- **Setting NEW.** Daftar akun centang + urutan (grip + checkbox 48dp),
  klaim 7D on/off, Gift Box on/off, penanganan popup (tutup satu per
  satu, verifikasi hilang, maks 3x), jangan ulangi akun selesai hari itu,
  jadwal NEW sendiri (07.00 WITA, NEW saja). Config `new_config`, log dan
  hasil terpisah dari REROLL.
- **Setting REROLL.** TARGET REROLL (tambah/ubah/hapus/reset), maks
  percobaan 20, pull multi/satuan, backup folder `/sdcard/BackupLR`,
  reset sesi, jadwal REROLL: Mati, manual saja. Config `reroll_config`,
  progres dan hasil gacha terpisah dari NEW. Peringatan: akun kuning
  dilarang REROLL.
- **Akun.** Profil, brankas, impor, aktif/nonaktif.
- **Atur.** Tautan Setting NEW / Setting REROLL, jadwal NEW, jadwal
  REROLL (baris info, bukan opsi), izin overlay, kalibrasi, OTA,
  diagnostik, keluar aplikasi (paling bawah, terpisah visual dari Stop).
- **Log.** Lihat, salin, download keseluruhan, hapus, riwayat — log NEW
  terpisah dari log REROLL.
- **Overlay per fitur.** Pill collapsed + panel expanded milik fitur yang
  sedang aktif saja; overlay fitur lain menampilkan "Terkunci — [fitur]
  sedang berjalan".

## Tabel config: new_config vs reroll_config vs shared

| Kelompok | Isi | Catatan |
|---|---|---|
| `new_config` | akun dicentang + urutan; klaim 7D on/off; Gift Box on/off; penanganan popup; jangan ulangi akun selesai hari itu; jadwal NEW 07.00 WITA (aktif) | Hanya dibaca/ditulis fitur NEW |
| `reroll_config` | TARGET REROLL; maks percobaan 20; pull multi/satuan; backup folder `/sdcard/BackupLR`; reset sesi | Hanya dibaca/ditulis fitur REROLL |
| Shared | izin overlay; kalibrasi template; OTA / Bot Pack; unduh log keseluruhan; keluar aplikasi | Milik aplikasi, bukan fitur |

- Kedua config tersimpan lokal di HP, tidak ditimpa update APK/Bot Pack.
- Tidak ada field yang dibaca silang: NEW tidak membaca
  `reroll_config`, REROLL tidak membaca `new_config`.
- Log/progres/hasil tiap fitur terpisah (`new_*` vs `reroll_*`).

## Keputusan jadwal REROLL (final, James 2026-12-11)

REROLL default manual saja, tanpa jadwal otomatis. Jadwal REROLL tidak
ditampilkan sebagai opsi aktif: baris "Jadwal REROLL: Mati, manual saja"
+ catatan "Bila nanti diminta, ditambah terpisah." Tidak ada switch
jadwal REROLL di Setting REROLL maupun di Atur, dan tidak ada pemicu
jadwal REROLL di implementasi.

## Kontrak isolasi

- **R8 — Satu bot jalan.** Start fitur kedua ditolak selama satu fitur
  jalan; kartu terkunci menulis "Terkunci — [fitur] sedang berjalan".
  Setting fitur terkunci tetap bisa dibuka.
- **R9 — Jadwal tidak bocor antar fitur.** Jadwal NEW (07.00 WITA)
  hanya memicu NEW, tidak pernah memicu REROLL. REROLL manual saja.
- **R10 — Stop satu fitur tidak menyentuh fitur lain.** Stop NEW tidak
  mematikan setting, progres, log, atau hasil REROLL — dan sebaliknya.
- **R1–R7 tetap berlaku** (status 2 detik, satu aksen, 48dp/8dp,
  fail-closed MID/PROGRES, overlay tidak kedip, Stop tidak mematikan
  aplikasi, ragu = perlu dicek). Lihat DESIGN.md dan preview.

## OverlayState (kontrak data overlay)

`OverlayState` membawa `mode` (NONE / NEW / REROLL) plus state per fitur:

- NEW: `stage` (Login/Popup/Lobby/7D/Gift/Klaim), `activeAccount`,
  `doneToday` (x/12), `claim7d` on/off, `claimGiftBox` on/off.
- REROLL: `stage` (Reset/Login/Stage/7D/Gacha/Kartu/Backup), `attempt`
  (x dari `maxAttempts` 20), `targets` aktif, `lastCard`,
  `pullMode` (multi/satuan), `backupFolder`.

- Sumber gate `BotActivity` dibedakan: `overlay-new` vs `overlay-reroll`.
  Gate hanya mengizinkan overlay milik fitur yang sedang jalan.
- Render overlay hanya dari state fitur aktif. Bila `mode` = NEW, panel
  tidak membaca field REROLL sama sekali — dan sebaliknya. Tidak ada
  tombol atau info fitur lain kecuali Stop fitur yang sedang jalan.
- State terkunci: bila fitur lain diminta saat satu fitur jalan, overlay
  menampilkan "Terkunci — [fitur] sedang berjalan" + fitur yang jalan dan
  tahapnya, tanpa tahap/info fitur yang terkunci.

## Token (per arah, nilai di preview)

Skala spacing 4/8/16/24/32, radius 12/16/999, target 48dp, jarak 8dp,
teks 12/14/16/20/28sp, status selalu teks+warna. Kontras tiap arah dihitung
di preview; teks normal ≥4,5:1. Tombol bahaya #C22626 (teks putih 5,8:1,
lolos AA) — bukan #F45D5D sebagai latar tombol.

## Komponen

Kartu fitur (NEW/REROLL) dengan status + stepper tahap + Start/Stop +
Setting sendiri, banner terkunci beralasan, pemilih mode terkunci
MID/PROGRES, baris akun centang + grip 48dp, chip target reroll, baris
pengaturan, chip status berteks, dialog form error inline, banner error +
aksi pemulihan, empty state beraksi, pill overlay per fitur, panel overlay
per fitur, panel overlay terkunci, progress tahap NEW
(login→popup→lobby→7D→gift→claim) dan REROLL
(reset→login→stage→7D→gacha→kartu→backup).

## Rencana implementasi sesudah design disetujui (test-first)

1. **Komponen** — kartu fitur, stepper per fitur, baris akun centang+grip,
   chip target, banner terkunci; test UI per komponen.
2. **ViewModel per fitur** — `NewViewModel` (`new_config`, progres NEW)
   dan `RerollViewModel` (`reroll_config`, progres gacha); test unit:
   config tidak bocor antar fitur.
3. **Runner gate** — satu bot jalan; test Start fitur kedua saat satu
   fitur jalan → ditolak + alasan tertulis.
4. **Jadwal terpisah** — jadwal NEW hanya memicu NEW; tidak ada pemicu
   jadwal REROLL; test trigger jadwal NEW tidak pernah memanggil runner
   REROLL.
5. **Overlay** — `OverlayState` + gate `overlay-new`/`overlay-reroll`;
   test render NEW tanpa field REROLL, render terkunci saat fitur lain
   jalan.
6. **Uji HP** — alur lengkap NEW lalu REROLL di HP James, overlay di atas
   game asli; CHANGELOG v0.7.17+split wajib sebelum build/OTA.

Sambungan ke ViewModel/engine yang sama; tidak ubah logika bot/vault/OTA.
Versi baru + CHANGELOG wajib, test Debug/Release+lint+build, uji HP.
