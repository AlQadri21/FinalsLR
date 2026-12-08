# FinalsLR Design System — "Verdant Overlay"

**Status:** Draft desain — menunggu persetujuan (AGENTS.md §Required workflow poin 3)
**Dibuat:** 2026-12-08
**Target:** Redmi Note 8 Pro · Android 13 · 1080×1920 · satu tangan · dipakai sambil game berjalan

---

## Masalah yang diselesaikan

Lapisan otomasi FinalsLR sudah matang (18 `AutomationState`, 3 `TaskType`, kegagalan
bertipe, ledger idempoten), tetapi **belum punya bahasa visual sama sekali**:
`MainActivity` masih satu `TextView`, tidak ada `res/`, tidak ada tema, tidak ada
overlay service. Jadi "UI-nya kurang rapih" bukan soal merapikan yang ada — belum ada
yang bisa dirapikan. Yang kurang adalah *sistem*.

Enam masalah yang ditangani dokumen-dokumen di folder ini:

| # | Masalah | Diselesaikan di |
|---|---------|-----------------|
| P1 | 18 state mesin tanpa pemetaan ke bahasa manusia | [04](04-overlay-ux.md) |
| P2 | Tidak ada jawaban sekilas untuk "jalan? sampai mana? kenapa berhenti?" | [04](04-overlay-ux.md) |
| P3 | Aksi berbahaya (ganti profil saat run) perlu digembok **terlihat**, bukan ditolak diam-diam | [03](03-komponen.md), [04](04-overlay-ux.md) |
| P4 | Overlay ikut terekam `screencap` root → mencemari template matching | [04](04-overlay-ux.md) §6 — sebagian sudah dijawab `OverlayVisibilityGate` di checkout utama, lihat [07](07-integrasi.md) §5.4 |
| P5 | Target sentuh tidak disiplin untuk pemakaian satu tangan | [02](02-design-tokens.md), [03](03-komponen.md) |
| P6 | Nol kepribadian; terasa seperti konsol debug | [05](05-maskot-brown.md) |

---

## Isi folder

| Berkas | Isi |
|--------|-----|
| [`01-audit-dan-referensi.md`](01-audit-dan-referensi.md) | Interface inventory, analisa dua foto referensi, apa yang diambil & ditinggalkan |
| [`02-design-tokens.md`](02-design-tokens.md) | Token 3 tingkat (reference → semantic → component), gradien, kontras WCAG, pemetaan ke Android |
| [`03-komponen.md`](03-komponen.md) | Spesifikasi komponen: anatomi, varian, state, aksesibilitas, token yang dipakai |
| [`04-overlay-ux.md`](04-overlay-ux.md) | Tiga tingkat kepadatan overlay, pemetaan 18 state → 7 fase, gembok keselamatan, kontrak blackout tangkapan layar |
| [`05-maskot-brown.md`](05-maskot-brown.md) | Rig Brown 8 bagian, mesin state reaksi, aturan "jangan menutupi kontrol", anggaran performa |
| [`06-aset.md`](06-aset.md) | Manifes aset terkurasi, asal-usul, aturan pakai, catatan hak cipta |
| [`07-integrasi.md`](07-integrasi.md) | **Rencana penggabungan** ke overlay yang sudah jalan di checkout utama: apa yang dibuang, apa yang dibawa, pemetaan token dan kelas |
| `assets/mascot/` | 14 bagian Brown hasil potong + `rig.json` (offset rig) |
| `assets/fx/` | 4 aset efek terkurasi |
| `preview/index.html` | **Prototipe interaktif, satu berkas, aset ter-embed** |

---

## Cara membuka prototipe

Klik dua kali berkas ini (tidak perlu server, tidak perlu internet):

```text
docs/design/preview/index.html
```

Yang bisa dicoba di dalamnya:

- **Dock kiri** (ikon panel) — memutar Bubble → HUD → Panel
- **Tombol ▶** — menjalankan simulasi run; perhatikan tombol ◀ ▶ profil terkunci otomatis
- **Tombol ■** — meminta konfirmasi sebelum membatalkan run
- **Ikon kamera di dock** — memperagakan kontrak *capture blackout* (overlay hilang sesaat)
- **Brown** — klik berulang untuk menaikkan level kesal; seret untuk memindahkannya
- **Ikon wajah di dock** — mematikan Brown sepenuhnya

---

## Keputusan desain inti

1. **Satu aksen saja.** Gradien hijau→teal dipakai untuk aksi utama, garis pemisah, dan
   progres. Tidak pernah untuk latar panel besar. Semua sisanya monokrom hijau-gelap.
2. **Tiga tingkat kepadatan, bukan satu panel besar.** Bubble (56 dp) → HUD (status + 5
   kontrol) → Panel (kendali penuh). Pengguna yang buru-buru berhenti di HUD.
3. **Fase, bukan state.** 18 `AutomationState` dipetakan ke 7 fase berbahasa manusia.
4. **Gembok terlihat.** Kontrol yang tidak boleh ditekan saat run tampil `disabled`,
   bukan diam-diam gagal.
5. **Maskot tunduk pada kontrol.** Brown otomatis menyingkir ketika kartu membesar, dan
   punya tombol mati.
6. **Overlay tidak boleh masuk tangkapan layar.** Ini kontrak teknis, bukan preferensi —
   lihat [04 §6](04-overlay-ux.md).

---

## Tingkat kematangan

Sistem ini menargetkan **Level 2 → 3** (Emerging → Managed): token terdefinisi, 9
komponen terdokumentasi, satu produk memakainya. Belum ada governance formal karena
timnya satu orang; yang penting adalah token tidak di-bypass dengan hex mentah.
