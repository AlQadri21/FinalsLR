# 05 — Maskot Brown

## 1. Mengapa maskot, dan batasnya

FinalsLR adalah alat yang berjalan lama tanpa diawasi. Maskot memberi dua hal nyata:

1. **Sinyal hidup.** Brown bernapas → service masih jalan. Brown diam kaku → ada yang
   salah. Ini terbaca lebih cepat daripada membaca LED.
2. **Kehangatan.** Alat pribadi yang dipakai tiap hari layak terasa menyenangkan.

Batasnya tegas, dan ini bagian dari spesifikasi, bukan catatan kaki:

> Brown tidak pernah menutupi kontrol, tidak pernah menjadi satu-satunya pembawa
> informasi, tidak pernah menunda akses ke Stop, dan selalu bisa dimatikan.

---

## 2. Aset & rig

Sumber: `u32-brown-body.png` dari inventaris aset — ternyata **bukan** satu gambar utuh,
melainkan atlas 256×256 berisi bagian-bagian tubuh terpisah. Itu yang membuat Brown bisa
dianimasikan per bagian tanpa satu pun frame tambahan.

Delapan bagian aktif, offset ada di [`assets/mascot/rig.json`](assets/mascot/rig.json)
(kanvas rig 170 × 210, origin kiri-atas):

| Lapis (z) | Bagian | Berkas | Ukuran | Pivot |
|---|---|---|---|---|
| 0 | Bayangan | `brown_shadow.png` | 63×20 | tengah |
| 10 | Jubah | `brown_cape.png` | 80×62 | 50 % 10 % |
| 20 | Kaki kiri | `brown_leg_left.png` | 30×41 | 50 % 10 % |
| 20 | Kaki kanan | `brown_leg_right.png` | 29×37 | 50 % 10 % |
| 30 | Badan | `brown_torso.png` | 60×45 | 50 % 90 % |
| 40 | Lengan kiri | `brown_arm_left.png` | 33×37 | 72 % 14 % |
| 40 | Lengan kanan | `brown_arm_right.png` | 29×32 | 18 % 16 % |
| 50 | Kepala | `brown_head_idle.png` / `brown_head_annoyed.png` | 76×74 | 50 % 96 % |

Cadangan: `brown_hair_back.png` (lapis belakang kepala untuk reaksi berputar),
`brown_foot.png`, dan tiga efek — `brown_fx_spark.png` (bintang 11 px),
`brown_fx_swoosh.png` (busur ayun), `brown_fx_rocket.png` (roket, hanya easter egg).

Avatar ringkas untuk Bubble: `brown_avatar.png` (dari `u32-brown-thum-140.png`, 112×178).

**Skala render:** 0.56 → tinggi tampil 118 dp. Skalakan seluruh kanvas rig, **jangan**
menskalakan bagian satu per satu (offset akan rusak).

---

## 3. Mesin state reaksi

```text
                   ┌──────────┐
           ┌──────▶│   IDLE   │◀───────┐
           │       └────┬─────┘        │
   2.6 s   │            │ tap          │ lepas
   diam    │            ▼              │
           │       ┌──────────┐   ┌────┴─────┐
           └───────┤  POKED   │   │ DRAGGED  │
                   └────┬─────┘   └────▲─────┘
                        │ ≥7 tap        │ tekan+geser
                        ▼               │
                   ┌──────────┐         │
                   │   RAGE   │─────────┘
                   └──────────┘

   Dipicu run (menimpa semua kecuali DRAGGED):
   CHEER (selesai) · SAD (gagal) · WORK (fase Kerja)
```

### IDLE

| Bagian | Animasi | Durasi |
|---|---|---|
| Badan | `translateY -1.5px`, `scaleY 1.02` | 3.4 s |
| Kepala | bob + rotasi ±1.6° | 4.2 s |
| Jubah | rotasi −1.4° ↔ 2.2° | 3.0 s |
| Lengan | ayun berlawanan ±5° | 3.8 s |

Celoteh acak tiap ±9 s dengan peluang 18 %: "Zzz…", "Lanjut kapan?", "Siap kerja.", "…".

### POKED — eskalasi

Hitungan tap direset setelah 2.6 s tanpa sentuhan.

| Tap ke- | Tingkat | Kepala | Gerak | Percikan | Contoh ucapan |
|---|---|---|---|---|---|
| 1–2 | 0 | kesal | squash 420 ms | 3 | "Hei!" · "Apaan sih?" · "Eh—" |
| 3–4 | 1 | kesal | squash + geleng | 6 | "Jangan colek terus…" · "Geli tau!" |
| 5–6 | 2 | kesal | squash kuat | 9 | "Ih! Berhenti!" · "Cukup ya." |
| ≥7 | 3 (RAGE) | kesal | getar 2 × 480 ms | 14 | "AWAS YA!" · "GRRR!" |

Easter egg: tap ke-25 → "Kamu beneran gabut ya 😑".

Kurva squash: `scale(1,1) → scale(1.16,.84) translateY(6) → scale(.94,1.08) translateY(-5) → scale(1,1)`
dengan easing pegas `cubic-bezier(.34,1.56,.64,1)`.

### DRAGGED

Seret dari piksel badan mana pun. Kanvas berotasi mengikuti kecepatan horizontal,
dibatasi ±16°. Ucapan "Woo—" saat mulai bergerak, "Hmph." saat dilepas, lalu kepala
kembali normal setelah 900 ms. Posisi dijepit agar tetap di layar dan tidak menutupi dock.

### Reaksi run

| Pemicu | State | Wujud |
|---|---|---|
| `RunEvent.Completed` | CHEER | lompat 26 px, 10 percikan, "Beres!" |
| `RunEvent.Failed` | SAD | merosot `translateY(5) rotate(-4°) scaleY(.94)`, bayangan meredup, "Aduh… gagal." |
| Fase **Buka game** | — | "Gas!" |
| Fase **Kerja** | WORK | ayun lengan dipercepat 2× |
| `AlreadyComplete` | — | "Udah kelar kok." |

---

## 4. Aturan yang tidak bisa dilanggar

| # | Aturan | Penegakan |
|---|---|---|
| R1 | Tidak pernah menutupi kontrol | `overlapsCard()` dihitung tiap ganti tingkat overlay; bila tumpang tindih > 10 % luas Brown, dia pindah ke atas kartu dan berkata "Minggir dulu…" |
| R2 | Sentuhan hanya pada pikselnya | Kontainer `pointer-events: none`; hanya `<img>` bagian tubuh yang menerima input. Bayangan, jubah, dan kaki `nohit` agar tidak mencuri tap di tepi kartu |
| R3 | Tidak pernah menunda Stop | Brown tidak punya animasi yang memblokir input, dan tidak pernah berada di atas tombol Stop (R1) |
| R4 | Bisa dimatikan | Ikon wajah di dock → hilang sepenuhnya, preferensi tersimpan |
| R5 | Ikut disembunyikan saat capture | Lihat [04 §6](04-overlay-ux.md). Dia bergerak, jadi tidak bisa dijadikan region statis |
| R6 | Bukan satu-satunya pembawa informasi | Setiap reaksi run punya padanan di `StateIndicator` dan notifikasi |
| R7 | Berhenti saat sistem meminta | `ANIMATOR_DURATION_SCALE == 0` → statis; layar mati → animasi dihentikan; mode hemat daya → hanya napas |

---

## 5. Anggaran performa

Overlay berbagi CPU dengan OpenCV template matching dan ML Kit OCR. Maskot tidak boleh
mengganggu itu.

| Batas | Nilai |
|---|---|
| Lapis yang dianimasikan | ≤ 8 `ImageView` |
| Properti yang dianimasikan | **hanya** `translate`, `rotate`, `scale`, `alpha` — tidak pernah layout |
| Frame rate | 60 fps saat berinteraksi, **turun ke 0 fps** saat IDLE > 20 s |
| Partikel maksimum | 14 bersamaan, hidup ≤ 1 s, dibuang setelah itu |
| Memori aset | 15 PNG, total ±140 KB |
| Saat `TemplateMatcher` berjalan | **semua animasi maskot dijeda** — ini wajib, bukan optimasi |

Implementasi Android: gunakan `View.animate()` / `SpringAnimation` pada `ImageView`
berlapis di dalam satu `FrameLayout` overlay. Hindari `Canvas.drawBitmap` manual — tidak
ada keuntungannya pada 8 bagian, dan `View` memberi hit-testing per-bagian secara gratis.

---

## 6. Aksesibilitas

- Kontainer maskot `importantForAccessibility = noHideDescendants` secara default —
  TalkBack tidak boleh berhenti di 8 bagian tubuh.
- Satu `contentDescription` pada kontainer: "Maskot Brown, ketuk untuk berinteraksi".
- Teks gelembung ucapan **tidak** diumumkan; informasinya selalu ada di `StateIndicator`.
- Mode "kurangi gerak" sistem → hanya napas, tanpa percikan, tanpa getar.

---

## 7. Catatan aset

`u32-brown-body.png` dan `u32-brown-thum-140.png` adalah aset karya LINE Rangers yang
diekstrak dari berkas game. Memakainya di alat pribadi di perangkat sendiri adalah satu
hal; mendistribusikan APK yang memuatnya adalah hal lain. Bila nanti build ini dibagikan
ke orang lain, Brown perlu diganti dengan maskot orisinal yang memakai rig yang sama —
`rig.json` sengaja dipisah dari gambarnya supaya penggantian itu murah.
