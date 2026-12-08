# 06 — Manifes Aset Terkurasi

## 1. Prinsip kurasi

Folder sumber berisi **3.499 gambar** (2.327 di antaranya ikon perlengkapan dan skill).
Godaan untuk memakai banyak di antaranya harus ditolak: tepat itulah yang membuat UI
terasa "kurang rapih". Ikon perlengkapan game punya gaya, perspektif, dan palet yang
berbeda-beda; menempelkannya ke panel kendali menghasilkan kebisingan, bukan karakter.

Aturannya:

> **Chrome memakai ikon vektor; aset game hanya untuk kepribadian.**

Ikon kontrol (prev, next, restart, play, stop, menu, kamera, pengaturan) adalah stroke
vektor 20 dp yang bisa diwarnai mengikuti token. Aset game dipakai hanya pada maskot dan
efek perayaan. Totalnya **19 berkas, ±84 KB**.

---

## 2. Maskot — `docs/design/assets/mascot/`

Semuanya dipotong dari satu atlas: `templates_raw/character/u32-brown-body.png` (256×256).
Koordinat potong tercatat di [`rig.json`](assets/mascot/rig.json) agar bisa diulang.

| Berkas | Dimensi | Ukuran | Peran |
|---|---|---|---|
| `brown_head_idle.png` | 76×73 | 4 KB | Kepala netral |
| `brown_head_annoyed.png` | 76×74 | 4 KB | Kepala kesal — **kunci interaksi colek** |
| `brown_torso.png` | 60×45 | 2 KB | Badan (jaket petir + tengkorak) |
| `brown_cape.png` | 80×62 | 2 KB | Jubah merah |
| `brown_arm_left.png` | 33×37 | 1 KB | Lengan kiri |
| `brown_arm_right.png` | 29×32 | 1 KB | Lengan kanan |
| `brown_leg_left.png` | 30×41 | 1 KB | Kaki kiri |
| `brown_leg_right.png` | 29×37 | 1 KB | Kaki kanan |
| `brown_shadow.png` | 63×20 | 1 KB | Bayangan tanah |
| `brown_hair_back.png` | 65×35 | 1 KB | Lapis belakang kepala (cadangan) |
| `brown_foot.png` | 25×26 | 1 KB | Cadangan |
| `brown_fx_spark.png` | 11×11 | 1 KB | Bintang kecil — percikan colek |
| `brown_fx_swoosh.png` | 50×83 | 4 KB | Busur ayun — reaksi lempar |
| `brown_fx_rocket.png` | 85×168 | 9 KB | Roket — hanya easter egg RAGE |
| `brown_avatar.png` | 112×178 | 6 KB | Avatar Bubble (dari `u32-brown-thum-140.png`) |

---

## 3. Efek — `docs/design/assets/fx/`

| Berkas | Sumber | Dimensi | Peran | Perlakuan warna |
|---|---|---|---|---|
| `fx_sparkle_point.png` | `popup/particle_2.png` | 49×49 | Kilau 4 titik | Diwarnai `green-300`, blend `screen` |
| `fx_star_pair.png` | `button/fx02-backstar.png` | 256×128 | Bintang emas + putih | Dipakai apa adanya saat CHEER |
| `fx_energy_burst.png` | `button/icon_background.png` | 162×162 | Ledakan radial hijau-kuning | Blend `screen`, opasitas ≤ 35 %, hanya di balik Bubble saat run dimulai |
| `fx_arrow_buff.png` | `team/team_slot_buff.png` | 114×114 | Panah naik hijau | Opsional — penanda "profil berikutnya" |

`fx_energy_burst.png` adalah satu-satunya aset yang relatif besar (44 KB) dan **tanpa
alpha** — wajib dipakai dengan blend mode, tidak pernah ditempel langsung.

---

## 4. Yang sengaja ditolak

| Kandidat | Alasan |
|---|---|
| 2.327 ikon `eq_*`, `skill_icon_*` | Gaya tidak seragam, tidak ada makna di konteks alat ini |
| `ui/ml_home_*.png`, `ui/ml_upgrade_*.png` | Potongan UI game berbahasa tertentu; menirunya membingungkan pengguna soal mana app mana game |
| `popup/frame1.png`, `shop_popup_ui.16.png` | Bingkai bergaya game, bertabrakan dengan bahasa kartu gelap |
| Karakter lain (Cony, Sally, Moon, James) | Permintaan eksplisit: satu karakter saja. Lebih dari satu maskot = kebisingan |
| `u30-brown-body.png`, `u33-brown-body.png` | Varian Brown merah dan biru; `u32` dipilih karena jubah merah + jaket hitam paling kontras di atas kanvas hijau gelap |

---

## 5. Asal-usul & hak cipta

Semua aset pada folder ini berasal dari berkas game LINE Rangers yang diekstrak oleh
pemilik perangkat, melalui `line-rangers-assets-tool` miliknya sendiri. Karakter Brown
dan karya seninya adalah milik LINE Corporation.

- **Pemakaian saat ini** — alat pribadi di perangkat sendiri. Wajar.
- **Bila APK dibagikan** — aset ini harus diganti. `rig.json` memisahkan geometri dari
  gambar, jadi maskot pengganti dengan 8 bagian yang sama bisa dipasang tanpa menyentuh
  kode animasi.
- Aset tidak boleh diunggah ke mana pun, dan tidak termasuk kategori data sensitif
  profil — tetapi tetap tidak dikomit ke repo publik tanpa keputusan pemiliknya.

---

## 6. Jalur masuk ke build Android

Saat implementasi disetujui:

```text
docs/design/assets/mascot/*.png  →  app/src/main/res/drawable-nodpi/   (sudah disalin)
docs/design/assets/fx/*.png      →  app/src/main/res/drawable-nodpi/   (sudah disalin)
docs/design/assets/mascot/rig.json → dicerminkan sebagai konstanta Kotlin
                                     di app/src/main/kotlin/com/finalslr/ui/mascot/BrownRig.kt
```

`drawable-nodpi` dipilih karena rig ini punya ukuran unit tetap dan diskalakan oleh kode
(0.56); membiarkan Android menskalakan per-densitas akan merusak offset rig.

Geometri rig tidak diurai dari JSON saat runtime: `rig.json` tetap sumber kebenaran sisi
desain, sementara `BrownRig.kt` mencerminkannya sebagai `enum` sehingga tidak ada mode
gagal saat membaca berkas dan geometrinya bisa diuji di JVM
(`MascotReactionTest.everyPartFitsInsideTheRigCanvas`). Kalau salah satunya diubah,
ubah keduanya.
