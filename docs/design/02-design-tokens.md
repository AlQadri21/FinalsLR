# 02 — Design Tokens

Tiga tingkat. Komponen **tidak boleh** memakai hex, px, atau durasi mentah — selalu
lewat token semantik.

```text
Tier 1 Reference   green-400 = #22D47F        ← nilai mentah, jarang berubah
Tier 2 Semantic    color-action-primary = {green-400}
Tier 3 Component   button-bg-primary = {color-action-primary}
```

Penamaan: `{kategori}-{properti}-{varian}-{state}`, kebab-case.

---

## 1. Tier 1 — Reference

### Hijau (aksen & merek)

| Token | Hex | Pakai untuk |
|---|---|---|
| `green-50` | `#E8FFF3` | — (cadangan untuk tema terang) |
| `green-100` | `#BFF5DA` | — |
| `green-200` | `#8DEBBE` | — |
| `green-300` | `#4FE09B` | Teks aksen, ikon aktif |
| `green-400` | `#22D47F` | **Aksen utama**, LED berjalan, awal gradien |
| `green-500` | `#12B76A` | Hover/pressed aksi utama |
| `green-600` | `#0B9455` | — |
| `green-700` | `#087042` | Border aksen tenang |
| `green-800` | `#064D2E` | — |
| `green-900` | `#04331F` | Isian tenang, chip |
| `teal-400` | `#2BD9C2` | **Pasangan gradien** |
| `lime-300` | `#A8F05A` | Sorotan langka (petir Brown) |

### Netral gelap (permukaan)

| Token | Hex | Pakai untuk |
|---|---|---|
| `ink-900` | `#04100A` | Kanvas |
| `ink-850` | `#06170F` | Latar kartu overlay |
| `ink-800` | `#081D13` | Permukaan terangkat |
| `ink-700` | `#0C271A` | Permukaan terangkat 2 |
| `ink-600` | `#113222` | Isian kontrol |
| `ink-500` | `#17402C` | Border kuat |

### Status

| Token | Hex | Arti |
|---|---|---|
| `amber-400` | `#FFC24B` | Perhatian / dilewati |
| `red-400` | `#FF5A5F` | Gagal / hentikan |
| `orange-400` | `#FF8A4B` | Akhir gradien bahaya |

---

## 2. Tier 2 — Semantic

### Warna

| Token | Nilai | Catatan |
|---|---|---|
| `color-canvas` | `{ink-900}` | |
| `color-surface-1` | `rgba(255,255,255,.035)` | di atas kartu |
| `color-surface-2` | `rgba(255,255,255,.06)` | hover |
| `color-surface-3` | `rgba(255,255,255,.10)` | pressed |
| `color-border-subtle` | `rgba(255,255,255,.08)` | |
| `color-border-strong` | `rgba(34,212,127,.35)` | fokus / terpilih |
| `color-text-primary` | `#EAF6EF` | |
| `color-text-secondary` | `rgba(234,246,239,.70)` | |
| `color-text-tertiary` | `rgba(234,246,239,.54)` | **minimum** — lihat §5 |
| `color-text-inverse` | `#04150C` | di atas aksen |
| `color-action-primary` | `{green-400}` | |
| `color-action-danger` | `{red-400}` | |
| `color-state-idle` | `rgba(234,246,239,.35)` | |
| `color-state-running` | `{green-400}` | |
| `color-state-ok` | `{green-300}` | |
| `color-state-warn` | `{amber-400}` | |
| `color-state-fail` | `{red-400}` | |

### Gradien

| Token | Definisi | Aturan pakai |
|---|---|---|
| `gradient-canvas` | `radial-gradient(120% 80% at 50% -10%, #0A2A1B, #061A10 45%, #04100A)` | Hanya latar layar penuh |
| `gradient-accent` | `linear-gradient(95deg, #22D47F, #2BD9C2)` | Tombol utama, bar progres, tab aksen |
| `gradient-surface` | `linear-gradient(160deg, rgba(255,255,255,.07), rgba(255,255,255,.02) 60%, rgba(34,212,127,.04))` | Kilau halus kartu |
| `gradient-hairline` | `linear-gradient(90deg, transparent, #22D47F 30%, #2BD9C2 70%, transparent)` | Pemisah 1 px di bawah judul |
| `gradient-danger` | `linear-gradient(95deg, #FF5A5F, #FF8A4B)` | Hanya konfirmasi destruktif |

> **Aturan keras:** `gradient-accent` tidak pernah dipakai sebagai latar area > 25 % layar.
> Gradien besar membuat teks di atasnya punya kontras yang berubah-ubah.

### Spasi — skala 4

`space-1` 4 · `space-2` 8 · `space-3` 12 · `space-4` 16 · `space-5` 20 · `space-6` 24 ·
`space-8` 32 · `space-10` 40

### Radius

`radius-sm` 8 · `radius-md` 12 · `radius-lg` 16 · `radius-xl` 20 · `radius-full` 999

### Tipografi

| Token | Ukuran | Berat | Pakai |
|---|---|---|---|
| `font-eyebrow` | 11 sp | 600 | uppercase, letter-spacing `.14em`, label seksi |
| `font-caption` | 11 sp | 500 | metadata, timer |
| `font-body-sm` | 12 sp | 500 | baris tugas, log |
| `font-body` | 13 sp | 600 | nama profil, fase |
| `font-title` | 15 sp | 650 | judul panel |
| `font-display` | 20 sp | 700 | judul layar setup |

Angka yang berubah (timer, antrean, hash) **wajib** `fontFeatureSettings = "tnum"`
agar tidak bergeser.

### Elevasi

| Token | Nilai |
|---|---|
| `elev-panel` | `0 18dp 44dp rgba(0,0,0,.62)` + border 1 px `color-border-subtle` |
| `elev-bubble` | `0 10dp 28dp rgba(0,0,0,.55)` + `0 0 22dp rgba(34,212,127,.22)` |
| `glow-accent` | ring 1 px `rgba(34,212,127,.40)` + `0 0 18dp rgba(34,212,127,.28)` |

### Gerak

| Token | Durasi | Easing | Pakai |
|---|---|---|---|
| `dur-quick` | 120 ms | `cubic-bezier(.2,.8,.2,1)` | hover, pressed |
| `dur-standard` | 200 ms | sama | ganti state, fade |
| `dur-emphatic` | 320 ms | sama | bar progres, buka/tutup panel |
| `dur-spring` | 420 ms | `cubic-bezier(.34,1.56,.64,1)` | reaksi maskot |

Hormati `Settings.Global.ANIMATOR_DURATION_SCALE == 0` → semua durasi jadi 0 dan
maskot berhenti beranimasi.

### Target sentuh

| Token | Nilai | Keterangan |
|---|---|---|
| `touch-min` | **48 dp** | Semua kontrol overlay. Tidak ada pengecualian |
| `touch-spacing` | 8 dp | Jarak minimum antar target |
| `touch-danger-spacing` | 16 dp | Antara Stop dan tetangganya |

---

## 3. Tier 3 — Component tokens (contoh)

| Token | Referensi |
|---|---|
| `button-bg-primary` | `{color-action-primary}` → `gradient-accent` |
| `button-bg-default` | `{color-surface-1}` |
| `button-bg-danger` | `rgba(255,90,95,.14)` |
| `button-fg-primary` | `{color-text-inverse}` |
| `button-height` | `{touch-min}` |
| `button-radius` | `{radius-md}` |
| `card-bg` | `{ink-850}` @ 92 % + `gradient-surface` |
| `card-radius` | `{radius-lg}` |
| `bubble-size` | 56 dp |
| `bubble-ring-width` | 3 dp |
| `led-size` | 8 dp |
| `mascot-height` | 118 dp (rig 210 unit × 0.56) |

---

## 4. Pemetaan ke Android

```text
app/src/main/res/
├── values/
│   ├── colors.xml        ← Tier 1 saja (nama persis: green_400, ink_850, …)
│   ├── themes.xml        ← Tier 2 sebagai atribut tema kustom
│   ├── dimens.xml        ← spasi, radius, touch-min, bubble-size
│   └── strings.xml       ← semua label, nol string di Kotlin
└── drawable/
    ├── grad_accent.xml   ← <gradient> 95°
    ├── grad_hairline.xml
    └── bg_card.xml       ← <shape> radius 16dp + solid + stroke
```

Jika nanti pindah ke Compose, Tier 2 menjadi `data class FinalsColors` yang disediakan
lewat `CompositionLocalProvider`. Nama token tidak berubah.

---

## 5. Kontras — hasil pengukuran

Diukur terhadap latar kartu efektif `#0A1F15` (ink-850 @ 92 % di atas game gelap).

| Pasangan | Rasio | AA (4.5:1) |
|---|---|---|
| `text-primary` `#EAF6EF` | **15.52:1** | ✅ |
| `text-secondary` @ .70 | **7.9:1** | ✅ |
| `text-tertiary` @ .54 | **5.34:1** | ✅ |
| ~~`text-tertiary` @ .40~~ | 3.53:1 | ❌ ditolak |
| `green-400` `#22D47F` | **8.85:1** | ✅ |
| `green-300` `#4FE09B` | **10.22:1** | ✅ |
| `teal-400` `#2BD9C2` | **9.68:1** | ✅ |
| `amber-400` `#FFC24B` | **10.72:1** | ✅ |
| `red-400` `#FF5A5F` | **5.64:1** | ✅ |
| `text-inverse` di atas `green-400` | **9.66:1** | ✅ |
| `text-inverse` di atas `teal-400` | **10.56:1** | ✅ |

Catatan penting: kartu overlay **semi-transparan di atas game yang isinya tidak
terkendali**. Agar angka di atas tetap berlaku, opasitas latar kartu tidak boleh turun
di bawah **92 %**, dan `backdrop-blur` bukan pengganti opasitas.

Warna tidak pernah menjadi satu-satunya pembawa makna: setiap state juga punya bentuk
ikon dan teks fase (lihat [03](03-komponen.md) `StateIndicator`).
