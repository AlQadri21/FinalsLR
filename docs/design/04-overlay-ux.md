# 04 — Overlay UX

## 1. Postur produk

FinalsLR punya dua postur yang berbeda dan **tidak boleh** memakai kepadatan yang sama:

| | Layar setup (`MainActivity`) | Overlay (service) |
|---|---|---|
| Postur | Sovereign — perhatian penuh | Transient — perhatian terbagi dengan game |
| Durasi pakai | Sekali saat konfigurasi | Menit–jam, dilirik sekilas |
| Kepadatan | Longgar, boleh banyak teks | Rapat, minim teks |
| Ukuran target | 48 dp | 48 dp (sama — dipakai satu tangan sambil pegang HP) |
| Boleh gagal paham | Tidak | **Sangat tidak** |

Dokumen ini membahas overlay.

---

## 2. Tiga tingkat kepadatan

Satu panel besar berisi semua kontrol (seperti referensi A) salah untuk kasus ini:
pengguna yang buru-buru hanya butuh tiga informasi. Maka overlay punya tiga bentuk.

| Tingkat | Ukuran | Menjawab | Kontrol |
|---|---|---|---|
| **Bubble** | 56 dp | "jalan?" | tap → HUD, tekan lama → Stop |
| **HUD** | lebar − 20 dp × ±130 dp | "sampai mana?" | prev · restart · mulai/jeda · stop · next |
| **Panel** | lebar − 20 dp × ±330 dp | "kenapa & apa selanjutnya?" | + checklist tugas, hash, log |

Perpindahan: tap Bubble → HUD. Ikon tampilan di dock → memutar ketiganya.
Overlay **mengingat** tingkat terakhir dan posisinya antar sesi.

**Default saat run dimulai:** HUD. Bukan Panel — informasi yang tidak dibaca adalah
informasi yang menghalangi game.

---

## 3. Pemetaan 18 state → 7 fase

Ini inti perbaikan "kurang ramah untuk user yang butuh cepat". `AutomationState` adalah
kontrak mesin; pengguna tidak boleh diminta membacanya.

| Fase (tampil) | `AutomationState` | Warna | Teks pendamping |
|---|---|---|---|
| **Siap** | *(tidak ada run)* | idle | "Siap" |
| **Memeriksa** | `CHECK_ROOT`, `CHECK_PERMISSIONS` | running | "Memeriksa root & izin" |
| **Ganti akun** | `SELECT_PROFILE`, `BACKUP_ACTIVE_PROFILE`, `STOP_GAME`, `SWAP_PROFILE`, `VERIFY_PROFILE` | running | "Mengganti profil" |
| **Buka game** | `LAUNCH_GAME`, `WAIT_FOR_HOME` | running | "Membuka game" |
| **Kerja** | `LOGIN_DAILY`, `OPEN_EVENT`, `CLAIM_TASKS` | running | nama tugas aktif |
| **Simpan** | `VERIFY_RESULTS`, `SAVE_RUN`, `MARK_PROFILE_COMPLETE` | running | "Menyimpan hasil" |
| **Lanjut / Selesai** | `NEXT_PROFILE`, `FINISHED` | ok | "Selesai · n tugas" |
| **Gagal** | `FAILED` | fail | "Gagal · `ERROR_CODE`" |

Aturan tambahan:

- Fase **Ganti akun** adalah satu-satunya fase di mana rollback mungkin terjadi.
  Bila `RunEvent.Failed.rollbackRequired == true`, teks menjadi
  "Gagal · dikembalikan ke profil sebelumnya".
- `RunEvent.AlreadyComplete` **bukan** kegagalan. Fase "Dilewati", warna `warn`,
  tidak memicu dialog, tidak memicu tangkapan layar.
- Progres cincin/bar dihitung dari indeks fase (7 langkah), bukan dari indeks state (18).
  Progres yang melompat-lompat lebih buruk daripada progres kasar.

---

## 4. Gembok keselamatan — terlihat, bukan diam

Aturan dari `AGENTS.md` yang harus punya wujud visual:

| Aturan | Wujud di UI |
|---|---|
| "Do not switch profiles while a task is running" | ◀ ▶ (HUD **dan** Panel) `disabled`, tooltip "Selesaikan atau hentikan run dulu" |
| "Confirmation before manually abandoning a running task" | Stop membuka dialog: fase saat ini, tugas yang sudah selesai, dan peringatan rollback. Tombol konfirmasi memakai `gradient-danger` |
| "Stop the game before swapping a profile" | Fase "Ganti akun" tidak bisa dibatalkan di tengah langkah swap; Stop berubah menjadi "Batalkan setelah langkah ini" |
| "Fail closed when validation fails" | Hash mismatch → Panel terbuka otomatis, fase `Gagal`, kode galat terlihat, run tidak lanjut ke profil berikutnya |
| "Keep manual floating controls available" | Dock tidak pernah hilang; tekan lama Bubble selalu bisa Stop walau HUD tertutup |

Dialog konfirmasi tidak pernah memakai tombol default "OK/Cancel". Label menyebut
tindakannya: "Hentikan run" / "Lanjutkan".

---

## 5. Penempatan & gerak

- Bubble dan maskot **draggable**, menempel ke tepi terdekat, menyimpan posisi.
- HUD dan Panel berlabuh di bawah (`bottom: 76 dp`) — zona jempol pada layar 6.5".
  Opsi "labuh atas" untuk pengguna kidal/tangan kecil.
- Dock selalu `bottom: 14 dp`, center. Tidak pernah bergerak.
- Overlay tidak pernah menutup area tengah layar (tempat dialog reward game muncul).
- Saat `DeviceDisplayProfile` bukan `1080x1920`: pita peringatan kuning di atas HUD,
  dan tombol Mulai `disabled`.

---

## 6. ⚠ Kontrak *capture blackout* — wajib

**Temuan dari kode, bukan preferensi desain.**
`RootScreenCapture` (`app/src/main/kotlin/com/finalslr/platform/game/ScreenCapture.kt`)
memanggil `screencap` lewat root. Perintah itu merekam **seluruh framebuffer**, termasuk
jendela overlay milik aplikasi ini. Artinya kartu overlay, dock, dan Brown akan muncul di
bitmap yang kemudian diumpankan ke `OpenCvTemplateMatcher` dan ML Kit OCR.

Konsekuensi bila diabaikan:

1. Template di bawah overlay tidak akan pernah cocok → `TEMPLATE_NOT_FOUND` palsu.
2. Piksel maskot bisa secara kebetulan menaikkan skor kecocokan → tap buta, yang
   dilarang `AGENTS.md` ("Never perform blind taps after a template match failure").
3. Tangkapan layar kegagalan yang disimpan ikut memuat UI kita, mengaburkan diagnosis.

**Kontrak yang harus dipenuhi sebelum overlay dirilis:**

```text
Utama (tanpa kedip)
  OverlayController.occludedRegions(): List<Rect>
  → diteruskan ke TemplateMatcher sebagai mask; kecocokan yang beririsan ditolak.

Cadangan (untuk Template Recorder dan tangkapan layar kegagalan)
  OverlayController.withOverlayHidden { screenCapture.capture() }
  → sembunyikan semua jendela overlay, tunggu 2 frame (±32 ms), capture, tampilkan lagi.
```

Aturan turunan:

- Maskot **wajib** ikut disembunyikan; dia bergerak, jadi tidak bisa dijadikan region statis.
- Saat Panel terbuka, area tertutup besar. Sebelum capture, overlay otomatis menciut ke
  Bubble bila `occludedRegions` menutup > 15 % layar.
- Ikon kamera di dock memperagakan perilaku ini di prototipe.

Ini harus menjadi butir implementasi tersendiri sebelum Task "Floating overlay
foundation" dinyatakan selesai.

---

## 7. Notifikasi foreground service

Diperlukan karena service berjalan lama. Isi: ikon state · "FinalsLR · <fase>" ·
"profil n/16" · dua aksi: **Jeda** dan **Stop**. Tidak pernah memuat nama profil
lengkap pada layar terkunci (`setVisibility(VISIBILITY_SECRET)` untuk baris itu).

---

## 8. Yang sengaja tidak dibuat

| Tidak dibuat | Alasan |
|---|---|
| Tema terang | Overlay selalu di atas game; gelap satu-satunya yang konsisten |
| Grid toggle ala referensi A | Tidak ada 12 pengaturan yang setara di produk ini |
| Animasi transisi panel yang panjang | Menunda akses ke Stop |
| Tooltip pada Bubble | Bubble harus bisa ditekan tanpa membaca |
| Suara | Dipakai sambil main game bersuara |
