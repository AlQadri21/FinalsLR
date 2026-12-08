# 01 — Interface Inventory & Analisa Referensi

## 1. Inventory UI yang ada

Audit dilakukan dengan menelusuri seluruh `app/src/main` pada commit `a268b1e`.

| Kategori pola | Temuan | Catatan |
|---|---|---|
| Tema aplikasi | `@android:style/Theme.Material.Light.NoActionBar` | Tema bawaan Android, **terang**, bukan milik produk |
| Folder `res/` | **Tidak ada** | Tidak ada warna, dimensi, string, atau drawable terdefinisi |
| Layar | 1 — `MainActivity` dengan satu `TextView` berisi `"FinalsLR setup foundation"`, padding `32px` mentah | Bukan dp, bukan token |
| Overlay service | **Tidak ada** | `SYSTEM_ALERT_WINDOW` belum diminta di manifest |
| Notifikasi | **Tidak ada** | Foreground service belum dibuat |
| Tombol / kontrol | 0 | — |
| Ikon | 0 | — |
| String | 1, hardcoded di Kotlin | Tidak ada `strings.xml`, tidak ada lokalisasi |
| Umpan balik state | 0 | 18 `AutomationState` tanpa representasi visual apa pun |

**Kesimpulan audit:** ini bukan kasus "15 gaya tombol yang perlu dikonsolidasi". Ini
kasus sebaliknya — mesin otomasi sudah kaya (state bertipe, kegagalan bertipe, ledger
idempoten, recovery) sementara lapisan presentasi nol. Risikonya jelas: tanpa sistem
yang ditetapkan sekarang, UI akan tumbuh ad-hoc mengikuti urutan fitur, dan baru
kemudian butuh audit konsolidasi yang mahal.

### Yang sudah ada dan wajib diekspos UI

Kontrak ini datang dari kode, bukan dari asumsi desain:

| Sumber | Yang harus terlihat di UI |
|---|---|
| `AutomationState` (18 nilai) | Posisi run saat ini |
| `TaskType` (`DAILY_LOGIN`, `EVENTS`, `MISSIONS`) | Checklist 3 baris |
| `RunEvent.Failed(errorCode, rollbackRequired)` | Kode galat + apakah rollback terjadi |
| `RunEvent.AlreadyComplete` | Profil dilewati, bukan gagal — harus beda visual |
| `ProfileVault` + `Sha256Hasher` | Hash profil terverifikasi (dipotong, bukan isi) |
| `SwapJournal` | Indikator "swap sedang berjalan / belum bersih" |
| `DeviceDisplayProfile` | Peringatan bila resolusi bukan `1080x1920` |

---

## 2. Analisa referensi A — overlay "Luconia Client"

![struktur] Panel gelap melayang di atas game, dengan dock pil di bawah.

### Yang diambil

| Pola | Alasan |
|---|---|
| Kartu near-black (±`#111`) dengan radius besar di atas konten terang | Kontras tinggi tanpa menutup game sepenuhnya; sudut membulat membedakan "milik app" vs "milik game" |
| **Tab aksen miring** di sudut kiri atas judul | Satu-satunya elemen berwarna penuh di panel — menjadi jangkar merek sekaligus penanda "ini panel apa" dengan biaya ruang nyaris nol |
| **Garis rambut gradien** di bawah judul | Pemisah setebal 1 px yang membawa warna merek tanpa menambah kebisingan |
| **Dock pil dengan outline gradien** | Navigasi persisten yang selalu di tempat yang sama; jempol hafal posisinya |
| Kontrol hanya-glif, tanpa label, di dock | Hemat ruang untuk aksi yang sering dipakai |
| Panel terpisah per tugas (Crosshair Editor, Boss Bar) | Progressive disclosure — tidak semua sekaligus |

### Yang ditinggalkan

| Pola | Alasan ditolak |
|---|---|
| Grid 3 kolom berisi 12 toggle berbobot sama | Tidak ada hierarki. Mata tidak tahu mulai dari mana. Untuk FinalsLR, "Stop" dan "Toggle Watermark" **tidak boleh** terlihat setara |
| Toggle tanpa indikator on/off yang jelas | State adalah inti produk ini; tidak boleh ambigu |
| Aksen magenta→biru | Diganti hijau→teal sesuai permintaan, dan hijau kebetulan tepat secara semantik untuk "berjalan / berhasil" |
| Dock glif tanpa label sama sekali | FinalsLR dipakai sesekali (harian), bukan tiap detik. Glif murni butuh pembelajaran yang tidak terbayar → dock kami memakai tooltip + label di Panel |
| Panel statis tanpa umpan balik progres | Run bisa berjalan menit-menit; diam = pengguna menebak |

---

## 3. Analisa referensi B — situs "Scale AI"

### Yang diambil

| Pola | Penerapan di FinalsLR |
|---|---|
| Kanvas near-black dengan **gradien radial halus** dari atas | `--gradient-canvas` di layar setup |
| **Eyebrow label**: 10–11 px, uppercase, letter-spacing lebar, kontras rendah | Label seksi di Panel ("PROFIL AKTIF", "TUGAS HARIAN") |
| Kartu dengan border `rgba(255,255,255,.08)` dan permukaan sedikit lebih terang | `--color-surface-1` + `--color-border-subtle` |
| Satu aksen dipakai hemat, hanya pada CTA dan kata kunci | Gradien hijau hanya pada tombol utama, progres, dan hairline |
| Ritme vertikal longgar | Spasi 4-based, seksi dipisah `--space-4`/`--space-5` |
| Satu objek gradien "hero" sebagai titik fokus | Di FinalsLR peran itu diambil **Brown**, bukan blob abstrak — lebih relevan dengan produknya |

### Yang ditinggalkan

Kepadatan rendah ala situs pemasaran tidak cocok untuk overlay 56–280 dp di atas game.
Ritme longgar dipakai di layar setup (sovereign posture), tidak di overlay
(transient posture).

---

## 4. Sintesis — arah "Verdant Overlay"

> Struktur dan kedisiplinan dari referensi A, ketenangan dan hierarki tipografi dari
> referensi B, dengan satu aksen gradien hijau gelap dan satu maskot hidup sebagai
> titik fokus.

Tiga prinsip turunan:

1. **Satu pertanyaan per tingkat.** Bubble menjawab "jalan?". HUD menjawab "sampai
   mana?". Panel menjawab "kenapa & apa selanjutnya?".
2. **Warna adalah state, bukan dekorasi.** Hijau = berjalan/berhasil, kuning = perhatian,
   merah = gagal, abu = diam. Tidak ada warna yang dipakai hanya karena bagus.
3. **Kepribadian tidak boleh membebani tugas.** Brown menambah kehangatan, tetapi
   menyingkir dari kontrol, bisa dimatikan, dan berhenti beranimasi saat beban CPU
   dibutuhkan OpenCV.
