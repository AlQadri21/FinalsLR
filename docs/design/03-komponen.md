# 03 — Spesifikasi Komponen

Sembilan komponen. Dinamai berdasarkan **struktur**, bukan isi — `ControlButton`, bukan
`StopButton`; `OverlayCard`, bukan `TaskPanel`.

Hierarki:

```text
Atom       StateIndicator · ControlButton · ProgressRing · ProgressBar · SpeechBubble
Molekul    ProfileStrip · TaskRow · StatusLine
Organisme  OverlayBubble · OverlayHud · OverlayPanel · OverlayDock · BrownMascot
```

---

## A1 · StateIndicator

**Tujuan** — menjawab "apa yang sedang terjadi?" dalam satu pandangan, tanpa membaca.

**Anatomi** — titik LED 8 dp + (opsional) teks fase.

**Varian & state**

| State | Warna | Bentuk tambahan | Teks fase |
|---|---|---|---|
| `idle` | `color-state-idle` | — | "Siap" |
| `running` | `color-state-running` | denyut 2 s | nama fase |
| `ok` | `color-state-ok` | centang | "Selesai" |
| `skipped` | `color-state-warn` | garis miring | "Sudah hari ini" |
| `failed` | `color-state-fail` | segitiga | "Gagal · `ERROR_CODE`" |
| `blocked` | `color-state-warn` | gembok | "Root ditolak" |

**Aksesibilitas** — warna bukan satu-satunya pembawa makna; bentuk + teks selalu ada.
`contentDescription` memakai teks fase lengkap. Halo `box-shadow` 3 dp untuk memisahkan
LED dari latar game yang bisa berwarna apa saja.

**Token** — `color-state-*`, `led-size`, `dur-standard`.

---

## A2 · ControlButton

**Tujuan** — satu aksi overlay.

**Anatomi** — kotak 48×48 dp (varian `wide` = flex 1.6) · ikon stroke 20 dp,
stroke-width 1.9 · tooltip opsional.

**Varian** (maksimum 4 — lebih dari ini berarti polanya perlu dipecah)

| Varian | Latar | Border | Isi | Kapan |
|---|---|---|---|---|
| `default` | `button-bg-default` | subtle | `text-primary` | Prev, Next, Restart, Menu |
| `primary` | `gradient-accent` | — | `text-inverse` | Mulai / Lanjut — **satu per layar** |
| `danger` | `rgba(255,90,95,.14)` | `rgba(255,90,95,.32)` | `#FF9195` | Stop |
| `ghost` | transparan | — | `text-secondary` | Ikon dock |

**State** — `default` · `hover` (`surface-2`) · `pressed` (`scale .96`, 120 ms) ·
`focused` (ring `border-strong` 2 dp) · `disabled` (opasitas 30 %, tidak bisa difokus) ·
`loading` (ikon diganti spinner, tetap menempati ruang yang sama).

**Aturan `disabled`** — kontrol yang digembok karena keselamatan **selalu** ditampilkan
`disabled`, tidak pernah disembunyikan. Posisi tombol tidak boleh bergeser antar state;
jempol sudah hafal letaknya.

**Aksesibilitas** — `contentDescription` wajib (ikon tanpa label). Target 48 dp penuh
walau glif 20 dp. Jarak ke `danger` minimal 16 dp.

**Token** — `button-*`, `touch-min`, `touch-danger-spacing`, `dur-quick`.

---

## A3 · ProgressRing

**Tujuan** — progres run saat overlay sedang ringkas (Bubble).

**Anatomi** — cincin 62 dp, stroke 3 dp, mulai pukul 12, searah jarum jam, ujung bulat.

**Perilaku** — `strokeDashoffset` beranimasi `dur-emphatic`. Warna mengikuti
`StateIndicator`. Saat fase tidak bisa diukur (mis. `WAIT_FOR_HOME` dengan timeout),
cincin beralih ke mode indeterminate: busur 25 % berputar 1.4 s.

---

## A4 · ProgressBar

Tinggi 3 dp, radius penuh, trek `rgba(255,255,255,.08)`, isian `gradient-accent`.
Dipakai di HUD dan Panel. Tidak pernah > 1 per kartu.

---

## A5 · SpeechBubble

Milik maskot. Latar `#F3FFF8` (bukan hijau gelap — sengaja kontras, agar jelas ini
"suara Brown", bukan UI). Teks `#062314` 12 sp/650. Varian `mad` → `#FFE9E3` / `#4A1208`.
Radius 12 dp, ekor 6 dp. Maksimum 24 karakter, satu baris. Hilang otomatis ≤ 2.6 s.
Tidak pernah membawa informasi yang tidak ada di tempat lain. Lihat [05](05-maskot-brown.md).

---

## M1 · ProfileStrip

**Tujuan** — tahu profil mana yang aktif dan berpindah dengan aman.

**Anatomi**

```text
[◀ 44dp] [ nama profil            ] [▶ 44dp]
         [ sha256 4f9c…a21e · 7 dari 16 ]
```

**Konten** — nama ≤ 18 karakter lalu ellipsis di tengah. Hash **selalu** dipotong
`4+4`; isi berkas tidak pernah ditampilkan (AGENTS.md §Security).

**State kritis** — saat `running`, ◀ dan ▶ `disabled`. Ini menegakkan aturan
"Do not switch profiles while a task is running" secara visual, bukan hanya di logika.

**Token** — `card-*`, `button-*`, `font-body`, `font-caption`.

---

## M2 · TaskRow

**Anatomi** — tanda 16 dp · label · meta kanan.

| State | Tanda | Latar | Meta |
|---|---|---|---|
| `pending` | lingkaran kosong | `surface-1` | `—` |
| `active` | cincin berputar hijau | `rgba(34,212,127,.07)` + border aksen | elapsed |
| `done` | isi `green-400` + centang | `surface-1` | `ok` |
| `skipped` | lingkaran bergaris miring | `surface-1` | `sudah` |
| `failed` | silang merah | `rgba(255,90,95,.07)` | kode galat |

Tepat satu baris boleh `active`. Memetakan satu-satu ke `TaskType`.

---

## M3 · StatusLine

Dua baris dalam HUD:

```text
baris 1   ● profile-007   [7/16]
baris 2   Kerja · Klaim misi   ·   01:24
```

Baris 1 tidak pernah terpotong (nama diellipsis, chip antrean `flex: none`).
Baris 2 boleh terpotong. Timer `tnum`.

---

## O1 · OverlayBubble

56 dp lingkaran · avatar Brown 34 dp · `ProgressRing` · titik state 12 dp di kanan atas.
Draggable, menempel ke tepi terdekat (animasi `dur-emphatic`). Mengingat posisi.
Tap → HUD. **Tekan lama 600 ms → dialog Stop darurat.**
Mode "diam": setelah 10 s tanpa interaksi dan tidak ada run, opasitas turun ke 55 %;
sentuhan mengembalikannya.

---

## O2 · OverlayHud

Lebar layar − 20 dp, tinggi ±130 dp, `bottom: 76 dp` (di atas dock).
Isi: `StatusLine` → `ProgressBar` → baris 5 `ControlButton`:

```text
[ ◀ ]  [ ⟳ ]  [   ▶ / ⏸   ]  [ ■ ]  [ ▶| ]
 prev  restart   primary      stop    next
```

Tombol tengah berubah ▶ → ⏸ saat run; **tidak pernah** berubah menjadi ■.
Stop selalu tombol terpisah sehingga tidak pernah tertekan tidak sengaja.

---

## O3 · OverlayPanel

Kartu penuh. Kepala: tab aksen miring + merek. Lalu `card-rule` (hairline gradien).
Badan: tiga seksi dengan eyebrow label — Profil aktif (`ProfileStrip`),
Tugas harian (3 × `TaskRow`), Catatan terakhir (satu baris monospace 10 sp).

Catatan terakhir **tidak pernah** menampilkan isi `_LINE_COCOS_PREF_KEY.xml`; hanya
timestamp, fase, kode galat, dan nama berkas.

---

## O4 · OverlayDock

Pil 42 dp × 5 ikon, outline gradien 1 px, selalu `bottom: 14 dp`, center.
Urutan tetap: `tampilan · log · maskot · tangkap · pengaturan`.
Ikon aktif memakai isian `rgba(34,212,127,.16)` + `green-300`.
Dock tidak pernah pindah dan tidak pernah disembunyikan kecuali saat capture blackout.

---

## O5 · BrownMascot

Spesifikasi penuh di [05-maskot-brown.md](05-maskot-brown.md).
Ringkas: 170 × 210 unit rig, dirender pada 0.56 → 118 dp tinggi, `pointer-events` hanya
pada piksel badannya, otomatis menyingkir dari kartu aktif, punya tombol mati di dock.

---

## Checklist penerimaan komponen baru

- [ ] Nama struktural, bukan nama isi
- [ ] Tujuan bisa ditulis dalam satu kalimat
- [ ] ≤ 5 varian
- [ ] State `disabled`, `focused`, dan `loading` terdefinisi
- [ ] Target sentuh ≥ 48 dp
- [ ] Kontras teks ≥ 4.5:1 diukur, bukan ditebak
- [ ] Tidak memakai hex/px mentah
- [ ] Tidak pernah menampilkan isi berkas profil
