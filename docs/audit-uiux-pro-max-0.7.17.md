# Audit UI/UX FinalsLR v0.7.16 → v0.7.17

Koreksi: skill UI UX Pro Max ada (project-local `.agents/skills/ui-ux-pro-max`,
kini juga global) dan audit v0.7.15 tidak memakainya. Audit ulang ini memakainya
sesuai kontrak: query 2–5 istilah per maksud, domain eksplisit, hasil
diverifikasi sebelum diterapkan, `references/pro-rules.md` dibaca. Digabung
antislop mode `during` + mobile-app-designer/design-systems. Superpowers belum
terinstall global dan tidak diklaim dipakai.

## Query terverifikasi

- `"touch target accessibility" --domain ux` → Android 48dp, jarak antar
  target minimum 8dp. Cocok platform.
- `"error feedback form" --domain ux` → error jelas dekat masalah, ada jalur
  pemulihan. Cocok.
- `"safe area landscape" --domain web` → insets notch/gesture bar. Cocok.

## Temuan dan tindakan

| Area | Bukti | Status |
|---|---|---|
| Tombol header overlay 48dp tetapi jarak antar tombol 2dp | `FloatingOverlayService.headerActionButton` marginStart dp(2) | **Diperbaiki** → 8dp |
| Default `vectorIconButton` 34dp (pemakaian saat ini eksplisit 48dp) | `UiKit.vectorIconButton sizeDp=34` | **Diperbaiki** default → 48dp, mencegah regresi |
| Dialog target reroll: nama invalid/duplikat hanya toast dan dialog tertutup, input hilang | `SetupActivity.showRerollTargetDialog` | **Diperbaiki**: dialog tetap terbuka, `input.error` inline dekat field, fokus kembali |
| Target reroll row: tombol Ubah/Hapus 76×48dp, jarak 8dp, contentDescription per nama | `rerollTargetRow` | Lulus, tidak diubah |
| Kontras teks di ink_850: primer 15,12:1, sekunder 6,46:1, tersier 5,50:1, aksen 8,51:1, peringatan 10,31:1, bahaya 7,68:1 | dihitung dari `colors.xml` | Semua ≥4,5:1 WCAG AA |
| Safe area Kontrol: insets systemBars+cutout atas/bawah | `UiKit.applySafeInsets`, `applyTopBarInsets` | Lulus portrait; landscape memakai insets yang sama |
| Status tidak hanya warna: teks Aktif/Nonaktif, Kosong/N target, label Overlay/Stop | SetupActivity | Lulus |
| Overlay kedip: capture tanpa blackout, render hanya state berubah (v0.7.13) | FloatingOverlayService | Lulus, tidak diubah |
| Subtitle settingRow 11,5sp | UiKit | Roadmap: naikkan ke 12sp bila uji HP/font besar menunjukkan sempit |
| Disabled alpha 0,42 | UiKit.settingRow | Roadmap: disabled dikecualikan WCAG, tetapi uji keterbacaan di HP |

## Roadmap

- Uji font sistem terbesar dan TalkBack di HP untuk Kontrol + TARGET REROLL.
- Screenshot referensi overlay landscape untuk pengukuran visual bila James
  menyetujui antislop-pixel.
- Redesign besar tidak dilakukan; arah visual tetap desain James.

## Antislop Delivery Gate (scoped)

Tidak ada dekorasi baru, copy error spesifik dan dekat field, tidak ada kontrol
mati ditambahkan, hierarki Kontrol tidak berubah. PASS.

## Pelengkap skill UI baru (ui-skills.com)

Dipakai selektif: interface-design, better-interface, better-accessibility,
better-layout, better-motion, better-writing. Tidak ditumpuk semua, saran
npx/curl dari skill tidak dijalankan. Konsisten dengan temuan di atas: error
form dekat field (better-accessibility/writing), jarak target (better-layout),
motion overlay minimal tanpa kedip (better-motion), hierarki tools/settings
(interface-design). Tidak ada temuan tambahan yang mengubah kode.
