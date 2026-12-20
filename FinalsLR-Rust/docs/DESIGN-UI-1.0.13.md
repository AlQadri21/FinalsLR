# Desain UI 1.0.13 — "Sisa hari ini" + jurnal akun

Status: usulan, menunggu persetujuan James. Belum ada kode.
Dasar: skill `ux-strategy`, `ux-writing`, `ui-ux-pro-max`,
`mobile-android-design`, dan `DESIGN.md` (arah A, prinsip, R1–R10).
Logika engine Rust, swap, dan aturan keamanan profil tidak berubah.

## 1. Strategi (jalur yang dijaga)

**Tugas utama James:** setiap hari semua akun mendapat hadiah login harian
(NEW) dengan usaha sesedikit mungkin, dan James tahu akun mana yang belum,
kenapa, dan berapa angka (level, ruby, tiket) tiap akun.

**Ukuran utama:** akun selesai hari ini ÷ akun target → 100%.

| Ukuran pendukung | 1.0.12 | Target 1.0.13 |
|---|---|---|
| Tahu "berapa sisa" | baca 4 baris teks | 1 angka besar, < 2 detik |
| Jalankan bot di 1 akun gagal dari dalam game | ±6 ketukan | ≤ 3 ketukan (‹ › lalu Jalankan bot) |
| Tandai akun yang diklaim manual | tidak bisa | 1 ketukan + Urungkan |
| Tahu kenapa akun gagal | kode + log 300 baris yang cepat hilang | alasan biasa + 10 langkah terakhir, tersimpan |
| Tahu angka akun masih baru atau lama | tidak bisa | tanggal terbaca per angka |

**Peta tugas → layar:**

| Tahap | Kebutuhan | Jawaban desain |
|---|---|---|
| Siapkan | akun terbaca, izin beres | keadaan kosong/izin: 1 pesan + 1 tombol |
| Pastikan | berapa yang tersisa | "9 sisa dari 61 akun" |
| Jalankan | mulai semua sisa | "Jalankan 9 akun sisa" |
| Pantau | bot sampai mana | kartu progres 6 tahap, pil overlay |
| Perbaiki | kenapa gagal, lalu apa | detail akun: alasan, langkah terakhir, tombol |
| Selesaikan | yakin semua beres | "Semua akun selesai hari ini" |

**Peluang dari cerita James:**

- "Belum selesai tiba-tiba ganti akun" → *Saya tidak yakin bot menuntaskan
  akun.* → tiap akun punya hasil, tahap berhenti, dan alasan; overlay tidak
  pernah pindah akun sendiri.
- "Catat XML yang gagal biar saya eksekusi sendiri" → daftar Sisa jadi
  layar utama.
- "Overlay ganti XML lalu klik biar bot jalan" + "suka kiri-kanan" →
  switcher ‹ › yang default hanya melewati akun sisa.
- "Bagaimana bot mencatat ruby, tiket, level, kendala" → jurnal akun
  (bagian 8) dan panel detail akun.
- "UI berantakan" → overlay berbasis keadaan; tiap keadaan hanya menampilkan
  yang relevan.

**Di luar jalur versi ini:** fitur bot baru, grafik, Telegram, perubahan
REROLL, perubahan engine Rust.

**Hipotesis.** Daftar Sisa + alasan dalam kata biasa + switcher yang hanya
melewati akun sisa membuat James menuntaskan semua akun tiap hari tanpa
membuka log. Benar bila dalam 3 hari uji di HP:
1. James menjawab "berapa sisa dan kenapa" dalam ≤ 5 detik dari Hari ini.
2. Satu akun gagal bisa dijalankan ulang dari dalam game dengan ≤ 3 ketukan.
3. Tidak ada akun yang berganti tanpa hasil dan alasan tercatat.

**Asumsi paling berisiko:** pembacaan angka akurat di HP. Uji: 10 akun,
bandingkan angka tercatat dengan screenshot angka. Lulus bila 0 angka salah
dan ≥ 8 terbaca (kosong boleh, salah tidak).

## 2. Prinsip

1. **Sisa dulu.** Aplikasi disusun di sekitar "sisa hari ini".
2. **Satu aksi utama per keadaan,** di bawah, dekat jempol.
3. **Tidak ada fungsi tersembunyi.** Tanpa tahan-lama; seret hanya untuk
   memindah overlay, semua aksi punya tombol.
4. **Status = teks + ikon + warna,** tidak pernah warna saja.
5. **Tidak ada perpindahan akun tanpa tombol yang menyebutnya.**
6. **Angka lama tidak boleh terlihat seperti angka baru.**
7. **Aksi yang bisa dibatalkan langsung jalan + Urungkan;** konfirmasi
   hanya untuk yang tidak bisa dibatalkan.
8. Sentuh ≥ 48dp, jarak ≥ 8dp, kontras dihitung; hirarki, grid, huruf,
   jarak, dan warna mengikuti bagian 6.

## 3. Struktur aplikasi

Navigasi bawah 3 tab: **Hari ini · REROLL · Pengaturan**.

- **Hari ini:** angka sisa, bilah progres + rincian, satu baris "Kendala"
  (muncul bila ada), tab **Sisa · Selesai · Semua** dengan "Atur akun" rata
  kanan, daftar akun, lalu bilah aksi tetap di bawah (di atas navigasi).
  Baris Sisa diurutkan Gagal → Klaim manual → Belum dan menampilkan alasan;
  baris Selesai menampilkan Lv/Ruby/Tiket. Ketuk baris → detail akun.
  "Atur akun" membuka mode centang (urutan centang = urutan proses).
- **REROLL:** isi sekarang, dirapikan, fungsi tidak diubah.
- **Pengaturan:** NEW (7 Hari, Gift Box, lewati yang selesai), Jadwal,
  Folder akun, Izin, Update, Cadangan, Log dan screenshot.

| Keadaan Hari ini | Isi |
|---|---|
| Belum ada akun | "Belum ada akun. Pilih folder berisi file XML akun." + **Pilih folder** |
| Siap | sisa, progres, kendala, **Jalankan N akun sisa**, "Jadwal otomatis 07.00 WITA" (dari pengaturan) |
| Bot jalan | angka sisa tetap di tempatnya; kartu SEKARANG (akun ke-x dari N, nama, 6 garis tahap, aksi sekarang, perkiraan); daftar "Baru saja"; **Stop** di tempat tombol Jalankan |
| Semua selesai | ikon centang, "Semua akun selesai hari ini", jam selesai, jadwal besok |

Tahap di kartu = label tahap engine: **Login** (termasuk Terms) · **Popup** ·
**Lobby** · **7 Hari** · **Gift Box** · **Catat**.

Perkiraan waktu hanya tampil bila ada data: rata-rata durasi akun dari jurnal
7 hari × sisa akun. Tanpa data, baris itu tidak tampil.

**Detail akun** (bottom sheet, bisa digulir), urutan:
1. Kepala: ikon status, nama, "Gagal · hari ini 04.31" (sama dengan baris
   yang diketuk).
2. Masalah: judul alasan, penjelasan, "Berhenti di tahap … · berjalan n menit".
3. ANGKA AKUN: Level, Ruby, Tiket, Stamp + tanggal terbaca ("hari ini" atau
   "17 Des"). Angka lama redup.
4. 7 HARI TERAKHIR: 7 kotak ✓/✕ dengan huruf hari + ringkasan.
5. BUKTI: "10 langkah terakhir" (dengan kode teknis), "Screenshot saat
   gagal", "Screenshot angka".
6. Bilah tombol tetap di bawah: **Jalankan bot** (lebar penuh), lalu
   Pakai manual · Tandai selesai.

## 4. Overlay berbasis keadaan

Panel selalu **320 × 200dp**: kepala 40dp, tengah 72dp, tombol 48dp,
padding 12dp, jarak 8dp. Isi berganti, ukuran tidak (tidak melompat).
Pegangan seret selalu di kiri kepala, tombol kecilkan selalu di kanan.

| Keadaan | Kapan | Kepala | Tengah | Tombol |
|---|---|---|---|---|
| Pilih akun | bot diam | "NEW · 7 akun sisa" | ‹ nama, status, "1 dari 7 sisa ▾" › | Pakai manual · **Jalankan bot** |
| Main manual | sesudah Pakai manual | "Main manual" | nama, "Klaim hadiahnya sendiri, lalu tekan Selesai." | Lewati · **Selesai, lanjut ›** |
| Bot jalan | NEW berjalan | ● "NEW berjalan · akun 4 dari 9" | nama, "Gift Box · tahap 5 dari 6", 6 garis tahap | **Stop** lebar penuh |
| Kecil | bawaan saat main | — | pil 56dp: ‹ · nama ⌃ · › · ▶; saat jalan: ● 4/9 · tahap ⌃ · Stop | — |

Aturan:
- ‹ › melewati akun **Sisa** (gagal, klaim manual, belum). Ketuk
  "1 dari 7 sisa ▾" → daftar dengan tab Sisa/Semua dan cari; memilih Semua
  membuat ‹ › melewati semua akun.
- Saat bot jalan, panah tidak ada (tidak boleh ganti akun saat tugas jalan).
- **Sesudah Jalankan bot selesai:** teks kepala berganti 4 detik menjadi
  "✓ akun_02 selesai · Ruby 340" (atau alasan gagal), dan akun sisa
  berikutnya *dipilih saja*. Game tidak berganti sampai James menekan tombol.
  Tidak ada hitung mundur dan tidak ada perpindahan otomatis.
- "Selesai, lanjut" menandai selesai hari ini (status "Selesai manual") dan
  memilih akun sisa berikutnya; muncul "akun_12 ditandai selesai · Urungkan"
  5 detik.
- Bawaan saat game terbuka: bentuk **Kecil**. Layar landscape ±851 × 393dp:
  panel ±19% layar, pil ±5%.

## 5. Teks (ux-writing)

Suara: **Jelas** (sebut yang terjadi dan akibatnya), **Tenang** (gagal itu
biasa, selalu ada langkah berikutnya, tidak menyalahkan), **Singkat** (tombol
≤ 4 kata, pesan ≤ 14 kata). Sapaan "kamu", huruf kalimat biasa.

Kosakata tetap (satu istilah, satu arti):

| Istilah | Arti |
|---|---|
| Jalankan N akun sisa | bot memproses semua akun sisa |
| Jalankan bot | bot memproses satu akun yang dipilih |
| Pakai manual | ganti ke akun itu dan buka game, tanpa bot |
| Tandai selesai / Selesai, lanjut | James menyatakan akun itu beres hari ini |
| Stop | hentikan bot; aplikasi tetap hidup |

Status akun: **Selesai**, **Selesai manual**, **Gagal**, **Klaim manual**,
**Belum**.

Alasan gagal: `[yang terjadi]` sebagai judul, lalu `[kenapa]. [apa yang bisa
dilakukan].` Tombol Jalankan bot selalu ada, jadi teks tidak mengulangnya.

| Kode | Judul | Penjelasan |
|---|---|---|
| GUEST_LOGIN_STUCK | Login macet di tombol Guest | Server sering lambat. Biasanya berhasil kalau dicoba lagi nanti. |
| TERMS_STUCK | Halaman Terms tidak bisa dilewati | Buka sekali dengan Pakai manual, setujui, lalu jalankan bot. |
| TAP_TO_START_STUCK | Layar "Tap to start" macet | Biasanya berhasil kalau dicoba lagi. |
| GAME_BOOT_TIMEOUT | Game terlalu lama terbuka | Cek koneksi, lalu coba lagi. |
| GAME_LAUNCH_FAILED | Game tidak bisa dibuka | Pastikan LINE Rangers masih terpasang. |
| POPUP_CLOSE_FAILED | Ada popup yang tidak mau tertutup | Tutup dengan Pakai manual, lalu jalankan bot. |
| POPUP_TOO_MANY | Popup terlalu banyak | Biasanya karena event baru. Coba lagi. |
| POPUP_DISMISS_TIMEOUT | Popup terlalu lama | Biasanya berhasil kalau dicoba lagi. |
| POPUP_LOADING_TIMEOUT | Loading sesudah popup terlalu lama | Cek koneksi, lalu coba lagi. |
| DONT_SHOW_NOT_VERIFIED | Centang "jangan tampilkan lagi" tidak terbukti | Biasanya berhasil kalau dicoba lagi. |
| LOBBY_NOT_DETECTED | Lobby tidak muncul | Lihat screenshot; mungkin ada layar baru. |
| SEVEN_DAY_NOT_FOUND | Tombol 7 Hari tidak ketemu | Event mungkin sudah habis. Cek dengan Pakai manual. |
| SEVEN_DAY_OPEN_FAILED | Panel 7 Hari tidak terbuka | Biasanya berhasil kalau dicoba lagi. |
| SEVEN_DAY_UNVERIFIED | Panel 7 Hari tidak terbaca | Cek dengan Pakai manual, klaim bila ada. |
| SEVEN_DAY_RETURN_TIMEOUT | Tidak bisa kembali dari panel 7 Hari | Biasanya berhasil kalau dicoba lagi. |
| GIFTBOX_OPEN_TIMEOUT | Gift Box tidak terbuka | Biasanya berhasil kalau dicoba lagi. |
| GIFTBOX_CLAIM_TIMEOUT | Gift Box terlalu lama diklaim | Biasanya koneksi lambat dan berhasil kalau dicoba lagi. |
| GIFTBOX_CONGRATULATIONS_STUCK | Layar hadiah Gift Box macet | Tekan OK dengan Pakai manual, lalu jalankan bot. |
| GIFTBOX_POPUP_BLOCKED | Popup menutupi Gift Box | Tutup dengan Pakai manual, lalu jalankan bot. |
| ACCOUNT_TIMEOUT, NEW_ACCOUNT_TIMEOUT | Akun melewati batas waktu | Lihat 10 langkah terakhir untuk tahu macet di mana. |
| SCREENSHOT_GAGAL | Bot tidak bisa melihat layar | Cek izin root FinalsLR di Magisk. |
| TAP_GAGAL | Bot tidak bisa mengetuk layar | Cek izin root FinalsLR di Magisk. |
| ENGINE_TIDAK_TERBACA, RUST_PANIC | Bot mengalami error internal | Bagikan log untuk diperiksa. |
| Gagal swap | Ganti akun gagal | Profil lama aman. Lihat Pengaturan > Cadangan. |
| (lainnya) | Bot berhenti aman | Lihat screenshot, lalu coba lagi. |

Setiap kode juga punya **label pendek** untuk baris Kendala (mis. "Gift Box
lambat", "Login macet", "Popup terlalu banyak").

Pesan lain:

| Tempat | Teks |
|---|---|
| Kosong: belum ada folder | Belum ada akun. Pilih folder berisi file XML akun. → Pilih folder |
| Kosong: segmen Sisa | Tidak ada sisa. Semua akun selesai hari ini. |
| Cari: tidak ketemu | Tidak ada akun "xyz". Cek ejaan atau buka Semua. |
| Izin overlay | Izinkan tampil di atas game supaya tombol Stop selalu terlihat. → Beri izin overlay |
| Root | Ganti akun butuh root. Izinkan FinalsLR di Magisk. |
| Angka belum terbaca | Belum terbaca. Lihat screenshot angka. |
| Notifikasi selesai | NEW selesai: 58 dari 61. 3 gagal, ketuk untuk lihat. |
| Konfirmasi ulang semua | Jalankan ulang 61 akun yang sudah selesai? Butuh sekitar 5 jam. → Jalankan ulang · Batal |
| Konfirmasi pulihkan | Pulihkan profil sebelum swap terakhir? Game akan ditutup. → Pulihkan profil · Batal |
| Tandai selesai | akun_12 ditandai selesai. → Urungkan |

## 6. Dasar desain dan token visual

### Hirarki per layar

| Layar | Dilihat pertama | Kedua | Ketiga | Aksi (selalu di bawah) |
|---|---|---|---|---|
| Hari ini, siap | angka sisa 40sp | bilah + rincian | daftar Sisa | Jalankan N akun sisa |
| Hari ini, bot jalan | angka sisa (tempat sama) | kartu SEKARANG | Baru saja | Stop (tempat sama) |
| Detail akun | nama + status | alasan | angka, riwayat, bukti | Jalankan bot |
| Overlay | nama akun | status + urutan | kepala (kecil, redup) | Jalankan bot / Stop |

Satu titik fokus per layar. Satu tombol utama per layar.

### Grid dan perataan
- Margin layar 16dp. Hanya dua garis rata kiri: **16dp** (judul, angka, blok
  teks) dan **60dp** (teks baris sesudah ikon status 32dp + jarak 12dp).
  Tepi kanan rata 16dp (chevron, "Atur akun").
- Rata tengah hanya untuk label tombol penuh dan teks bantu di bawahnya.
- Kartu punya padding 16dp; isinya rata di dalam kartu.

### Jarak (kelipatan 4/8dp)
4 di dalam komponen · 8 antar baris satu kelompok · 12 di dalam kartu ·
16 margin dan padding · 24 antar kelompok. Jarak antar kelompok selalu lebih
besar dari jarak di dalam kelompok (hukum kedekatan).

### Skala huruf
5 ukuran, 2 ketebalan (400 dan 500), angka tabular, tidak ada di bawah 12sp.

| Peran | sp / tinggi baris | Dipakai untuk |
|---|---|---|
| Angka utama | 40 / 44, 500 | hanya angka sisa |
| Judul | 20 / 28, 500 | judul layar, nama akun di kartu dan detail |
| Utama | 16 / 24 | nama di daftar (500), judul alasan, tombol |
| Kedua | 14 / 20 | alasan, penjelasan, tab |
| Kecil | 12 / 16 | rincian, teks bantu, LABEL BAGIAN (500, jarak huruf 0,06em) |

Overlay memakai skala yang sama; label tombol overlay 14sp.

### Warna (60-30-10, kontras dihitung)
60% latar, 30% permukaan, 10% warna. Hijau hanya tombol utama, Selesai, dan
bilah selesai. Merah hanya Gagal dan Stop. Kuning hanya Klaim manual. Tanpa
biru. Kartu dibedakan dengan nada permukaan, bukan garis.

| Token | Nilai | Kontras |
|---|---|---|
| Latar / navigasi | #0B0F17 / #0E131D | — |
| Permukaan / permukaan 2 | #121826 / #1A2233 | — |
| Garis pembatas / garis tombol | #1F2737 / #2A3447 | — |
| Teks / teks redup | #F1F5F9 / #94A3B8 | 17,5 / 6,2–7,5 : 1 |
| Tombol utama | #22C55E, teks #052E16 | 6,5 : 1 |
| Tombol bahaya (Stop) | #DC2626, teks putih | 4,8 : 1 (#EF4444 lama 3,8 : 1) |
| Status Gagal | lingkaran #2C1319, ikon #F87171, kata #FCA5A5 | 6,3 · 10,1 : 1 |
| Status Klaim manual | lingkaran #302615, ikon #FBBF24, kata #FCD34D | 8,9 · 13,3 : 1 |
| Status Selesai | lingkaran #0F2C22, ikon #4ADE80, kata #86EFAC | 8,6 · 13,7 : 1 |
| Status Belum | lingkaran #1A2233, ikon #94A3B8 | 6,2 : 1 |
| Bilah belum, chevron | #64748B | 4,0 : 1 |

### Komponen (sama fungsi = sama tampilan)
- **Tombol** 48dp, sudut 12: utama (isi hijau), kedua (garis tepi), bahaya
  (isi merah).
- **Baris akun** 64dp: ikon status 32dp, nama, "Status · alasan", chevron.
  Dipakai di daftar, Baru saja, dan kepala detail.
- **Ikon status:** ✓ Selesai, ✕ Gagal, ✋ Klaim manual, ◷ Belum (ikon + kata).
- **Label bagian:** HURUF BESAR 12sp, 24dp di atas, 8dp di bawah.
- **Bilah aksi bawah:** garis atas 1dp, padding 12/16dp, di atas navigasi.
- **Ikon:** satu keluarga, garis 2dp, 20dp di baris, 24dp di navigasi.
- Sudut: kartu 16, tombol dan panah 12, pil dan lingkaran penuh.

### Hasil kritik draf (`design-critique`)

| Masalah di draf | Prinsip | Perbaikan |
|---|---|---|
| Bagian atas Hari ini punya 7 elemen yang bersaing | Hirarki visual, satu titik fokus | Hanya angka sisa yang besar; rincian 1 baris kecil |
| Tombol Jalankan di tengah dan ikut tergulir | Hukum Fitts, zona jempol | Bilah aksi tetap di bawah; Stop di tempat yang sama |
| Chip status beda lebar, tepi kanan bergerigi | Perataan, kesamaan | Kolom ikon 32dp di kiri; kata status di awal baris kedua |
| Teks bantu rata tengah, "Atur akun" melayang | Perataan | Dua garis rata kiri; "Atur akun" rata kanan di baris tab |
| 11 ukuran huruf, label tahap 10px | Skala huruf, keterbacaan | 5 ukuran, minimal 12sp; "Gift Box · tahap 5 dari 6" |
| Angka di tab mengulang rincian | Desain minimalis (H8) | Tab tanpa angka |
| Detail akun: tombol di tengah, pola campur | Kedekatan, kesamaan, pengungkapan bertahap | Masalah → angka → riwayat → bukti; tombol tetap di bawah |
| Overlay: segmen Sisa/Semua ±22dp, pita hasil menambah tinggi | Fitts (48dp), overlay tidak melompat (R5) | Filter lewat "1 dari 7 sisa ▾"; hasil di teks kepala; panel tetap |
| 5 warna termasuk biru tautan | 60-30-10, warna = makna | Warna hanya untuk status dan tombol utama |

### Pemeriksaan pra-kerja (`ui-ux-pro-max` pro-rules)
- Semua tombol ≥ 48dp; panah overlay 48 × 72dp; pil 56dp.
- Ripple di semua tombol; teks aksesibilitas untuk ‹ › ▶ − ⌃ ▾ dan pegangan
  seret.
- Skala huruf 1,3: nama 1 baris + elipsis, baris tumbuh ke bawah.
- Tema gelap saja (keputusan DESIGN.md arah A).
- Scrim bottom sheet hitam 60%.

## 7. Pencatatan sekarang (hasil baca kode 1.0.12)

**Level:** dibaca dari badge LEVEL kiri atas lobby (`stats::read_lobby_level`),
mask warna cokelat + template digit font game `linebold`, skor ≥ 0,50 dan
selisih ≥ 0,03. Dikalibrasi dari satu screenshot HP James (LEVEL 3, skor 0,52).

**Ruby + tiket:** sesudah Gift Box, tahap **Catat** membuka menu gacha (≤ 3
tap), menunggu header gacha terbukti, membaca ROI ruby (1230,35 100×40) dan
tiket (1505,38 105×36), maksimal 5 digit, menyimpan `stats-<akun>-gacha.png`,
lalu Back tanpa pull. Batas 45 detik. Gagal membaca tidak menggagalkan akun.

**Stamp:** jumlah stempel REWARD EARNED di popup Attendance Event, bila popup
itu muncul.

**Disimpan ke:**
- `account-database.tsv`: satu baris per akun (Level, Ruby, Tiket, Stamp,
  Terakhir Login, Status). Angka kosong tidak menimpa angka lama.
- `inventory-rows.csv`: satu baris per akun per hari (riwayat harian).
- `shell-log.txt`: maksimal 300 baris untuk seluruh aplikasi.
- `error-<akun>-<kode>.png` saat gagal.

**Kendala yang ditemukan:**
1. Angka lama tampak baru: bila hari ini gagal dibaca, angka kemarin tetap
   tampil tanpa tanda, dan "Terakhir Login" tetap diisi jam sekarang.
2. "Terakhir Login" juga diisi saat swap gagal atau bot dihentikan, jadi
   bukan bukti login.
3. Log 300 baris untuk 61 akun: rincian akun awal batch sudah hilang saat
   batch selesai. Yang tersisa hanya kode dan screenshot.
4. Tahap berhenti dan durasi tidak disimpan di data akun.
5. Akun yang gagal sebelum tahap Catat tidak punya ruby/tiket hari itu.
6. Pembacaan baru terbukti di HP untuk angka kecil (satu akun: Level 3,
   Ruby 6, Tiket 3). Angka ribuan belum terbukti; ruby ≥ 100.000 (6 digit)
   pasti ditolak.

## 8. Usulan: jurnal akun

1. **`new-journal.tsv`**, satu baris per percobaan akun, disimpan 30 hari:
   `tanggal, mulai, selesai, durasi_dtk, akun, hasil, kode, tahap_terakhir,
   aksi_terakhir, level, ruby, tiket, stamp, screenshot`.
   Hasil: selesai, selesai-manual, klaim-manual, gagal, swap-gagal, dihentikan.
2. **10 langkah terakhir per akun** disimpan di
   `error-<akun>-<kode>.txt` di samping png, jadi tidak ikut hilang dari log.
3. **Tanggal terbaca per angka** di `account-database.tsv` (4 kolom baru di
   akhir, aman untuk baris lama). UI menampilkan "hari ini" atau tanggalnya.
4. **"Terakhir Login" hanya diisi bila lobby tercapai.** Jam proses terakhir
   pindah ke kolom baru "Terakhir dijalankan".
5. **Status Hari ini dihitung dari jurnal,** bukan dari kolom teks status.
6. **Ringkasan kendala hari ini** dikelompokkan per alasan dari jurnal.
7. **Uji kalibrasi** di HP sesuai asumsi berisiko di bagian 1.

Ruby/tiket tetap dibaca sesudah Gift Box (angka sesudah klaim yang berguna);
akun gagal mendapat angka saat dijalankan ulang.

## 9. Yang dikerjakan di kode (sesudah disetujui, test-first)

- `FailReason.java`: peta kode → judul, label pendek, penjelasan (tabel bagian 5), dengan tes.
- `JournalStore.java`: tulis/baca/pangkas jurnal, ringkasan kendala, durasi
  rata-rata, status hari ini; tes dengan berkas palsu.
- `AccountDatabaseStore`: kolom tanggal terbaca + "Terakhir dijalankan";
  baris lama tetap terbaca; tes.
- `NewBot`: catat mulai/selesai/tahap terakhir/10 langkah per akun, indeks
  dan total ke `ShellState`.
- `ProfileStore.unmarkDoneToday()` untuk Urungkan.
- Komponen UI: kartu, chip, baris akun, segmen, bilah progres, 6 tahap,
  bottom sheet, snackbar Urungkan, ikon Path.
- `OverlayService`: keadaan Pilih / Manual / Jalan / Kecil.
- CHANGELOG 1.0.13 (versionCode 18) sebelum APK diserahkan.
