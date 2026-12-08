# 07 — Rencana Integrasi ke Overlay yang Sudah Jalan

**Status:** menunggu WIP di checkout utama di-commit
**Ditulis:** 2026-12-08

## 1. Keadaan

Dua implementasi hidup berdampingan:

| | Branch ini (`claude/ui-ux-dark-gradient-redesign-add9b3`) | Checkout utama (belum di-commit, terpasang sebagai v0.2.2) |
|---|---|---|
| Overlay | `OverlayController` (jendela/tampilan) + `OverlayService` | `OverlayController` (orkestrasi run, StateFlow) + `FloatingOverlayService` (761 baris tampilan) |
| State | `OverlayUiState` + `OverlayStateReducer` + `OverlayBus` | `OverlayState` + `OverlayAction` + `ProfileQueue` |
| Blackout tangkapan layar | `CaptureGate` | `OverlayVisibilityGate` (sudah jalan, settle 45 ms, depth counting) |
| Composition root | tidak ada | `AppContainer.kt` |
| Scheduler / bot | tidak ada | `scheduler/`, `automation/bot/`, `TaskRunner`, `SafeDryRunSimulator` |
| Layar setup | `MainActivity` | `SetupActivity`, `CalibrationActivity`, `SetupViewModel` |
| Resource | `res/` lengkap (token, layout, drawable, ikon, 19 PNG) | praktis kosong (`network_security_config.xml` saja) |
| Warna | token XML, dark **gradient green** | konstanta di `UiKit.kt`, **slate/teal** |

Nama `com.finals.lr.ui.overlay.OverlayController` dipakai keduanya, tetapi **perannya
berbeda**: milik utama adalah orkestrator run, milik branch ini adalah pengatur jendela.
Yang bentrok hanya namanya.

Koreksi atas catatan sebelumnya: `04-overlay-ux.md` §6 menandai kontrak capture-blackout
sebagai pertanyaan terbuka. Di checkout utama kontrak itu **sudah ada** sebagai
`OverlayVisibilityGate`. Yang belum ada di sana adalah perhitungan luas oklusi.

## 2. Keputusan

Pekerjaan di checkout utama menjadi dasar. Branch ini menyumbang lapisan visual,
pemetaan fase, dan maskot. Tidak ada kode fungsional milik utama yang dibuang.

## 3. Yang dibuang dari branch ini

| Berkas | Alasan |
|---|---|
| `ui/overlay/OverlayController.kt` | bentrok nama; perannya diambil alih `FloatingOverlayService` |
| `ui/overlay/OverlayService.kt` | duplikat `FloatingOverlayService` |
| `ui/overlay/OverlayBus.kt` | `OverlayController.state: StateFlow<OverlayState>` sudah jadi sumbernya |
| `ui/overlay/OverlayUiState.kt`, `OverlayStateReducer.kt` | digantikan `OverlayState`; gating dipindah jadi extension (§5) |
| `ui/overlay/CaptureGate.kt` | duplikat `OverlayVisibilityGate` |
| `MainActivity.kt` (versi baru) + `activity_main.xml`, `view_setup_check.xml` | `SetupActivity` sudah ada dan dibangun lewat `UiKit` |
| `OverlayStateReducerTest`, `CaptureGateTest` | ikut berkas yang dibuang |

## 4. Yang dibawa masuk

| Berkas | Peran setelah integrasi |
|---|---|
| `res/values/colors.xml`, `dimens.xml`, `strings.xml`, `themes.xml` | sumber token tunggal |
| `res/drawable/*` (24 shape/gradient, 14 ikon vektor) | mengganti glif teks `↻ — ✕` di header |
| `res/drawable-nodpi/*` (19 PNG) | maskot dan efek |
| `res/layout/overlay_{bubble,hud,panel,dock,confirm}.xml`, `view_task_row.xml` | tiga tingkat kepadatan |
| `ui/overlay/RunPhase.kt` | 18 `AutomationState` → 7 fase |
| `ui/overlay/OcclusionPolicy.kt` | memberi `OverlayVisibilityGate` perhitungan luas |
| `ui/overlay/ProgressRingView.kt`, `DragHandler.kt` | cincin progres, seret + tekan lama |
| `ui/mascot/*` (`BrownRig`, `MascotReaction`, `BrownMascotView`) | maskot |
| `RunPhaseTest`, `MascotReactionTest`, `OcclusionPolicyTest` | ikut berkas yang dibawa |

## 5. Pemetaan konkret

### 5.1 Token: tukar konstanta `UiKit`

Ini perubahan paling murah dengan dampak paling luas — seluruh aplikasi berganti warna
dari satu berkas. `UiKit` membaca dari `res/values/colors.xml`, bukan `Color.rgb(...)`.

| `UiKit` sekarang | Nilai lama (slate/teal) | Token baru |
|---|---|---|
| `BG_CANVAS` | `#020617` | `ink_900` `#04100A` |
| `BG_SURFACE` | `#0F172A` | `ink_850` `#06170F` |
| `BG_SURFACE_ELEVATED` | `#1E293B` | `ink_700` `#0C271A` |
| `OVERLAY_BG` | `#F40F172A` | `card_bg` `#EB06170F` |
| `BORDER_SUBTLE` | `#334155` | `border_subtle` `#14FFFFFF` |
| `ACCENT_PRIMARY` | `#2EE6C5` | `green_400` `#22D47F` |
| `ACCENT_ON_PRIMARY` | `#042F2E` | `text_inverse` `#04150C` |
| `ACCENT_MUTED` | `#113836` | `accent_fill_soft` `#1F22D47F` |
| `WARNING_TEXT` | `#FDD365` | `amber_400` `#FFC24B` |
| `DANGER_TEXT` | `#FDA4AF` | `red_300` `#FF9195` |
| `TEXT_PRIMARY` | `#F8FAFC` | `text_primary` `#EAF6EF` |
| `TEXT_SECONDARY` | `#CBD5E1` | `text_secondary` 70 % |

Tambahan: `UiKit.gradientAccent()` memakai `grad_accent.xml`, dan `UiKit.hairline()`
memakai `grad_hairline.xml`. Gradien belum ada sama sekali di `UiKit`.

Kontras tiap pasangan baru sudah diukur di [02](02-design-tokens.md) §5.

### 5.2 Fase: `OverlayState` → teks yang dibaca manusia

`FloatingOverlayService` sekarang menampilkan `AutomationState` apa adanya. Diganti:

```kotlin
val OverlayState.phase: RunPhase get() = RunPhase.of(state)
val OverlayState.canSwitchProfile: Boolean get() = !isRunning
val OverlayState.progressPercent: Int get() = phase.progressPercent
```

`stateBadgeView` memakai `phase` + warna `state_*`, bukan nama enum.
`OverlayController.navigate()` sudah menolak perpindahan saat `isRunning` dengan
`TASK_RUNNING_ERROR`; yang kurang adalah **wujud visualnya** — tombol ◀ ▶ harus tampil
`disabled`, bukan menolak diam-diam setelah ditekan.

### 5.3 Kepadatan: dua → tiga

`FloatingOverlayService` punya `miniPillView` ↔ `expandedCardView` (`isCollapsed`).
Tingkat tengah ditambahkan:

| Sekarang | Setelah integrasi |
|---|---|
| `miniPillView` | `overlay_bubble.xml` — 56 dp, cincin progres, tekan lama = Stop |
| — | `overlay_hud.xml` — **baru**, default saat run dimulai |
| `expandedCardView` | `overlay_panel.xml` — checklist tugas, hash, catatan |

`isCollapsed: Boolean` menjadi `density: OverlayDensity`.

### 5.4 Oklusi: beri `OverlayVisibilityGate` perhitungan luas

`OverlayVisibilityGate.register()` sudah menerima `isObstructing: () -> Boolean`.
Sekarang defaultnya `{ true }` — artinya overlay selalu disembunyikan, termasuk saat
hanya kapsul mini yang tampil. Diganti dengan perhitungan nyata:

```kotlin
OverlayVisibilityGate.register(
    isObstructing = {
        OcclusionPolicy.shouldCollapseBeforeCapture(occludedRegions(), screenW, screenH)
    },
    callback = ::setOverlayVisible,
)
```

dan `OcclusionPolicy.rejectsMatch()` dipasang di `TemplateMatcher` supaya kecocokan yang
jatuh di bawah piksel kita ditolak, bukan hanya disembunyikan.

### 5.5 Maskot: jendela kedua

Brown tidak boleh ikut `rootPanel`, karena dia bergerak sendiri dan harus bisa diseret
terpisah. Jendela sendiri, `WRAP_CONTENT`, ukuran tetap 184×156 dp
(lihat [05](05-maskot-brown.md) dan catatan di `overlay_mascot.xml`).
`FloatingOverlayService` menambahkannya saat `attachPanel()` dan ikut menyembunyikannya
pada `setOverlayVisible(false)` — aturan R5.

## 6. Urutan kerja

1. WIP di checkout utama di-commit (prasyarat: tanpa ini tidak ada yang bisa di-rebase).
2. Branch ini di-rebase ke atas commit tersebut.
3. Buang berkas pada §3; konflik hanya di `AndroidManifest.xml` dan `MainActivity.kt`.
4. Tukar token `UiKit` (§5.1) — di titik ini seluruh aplikasi sudah hijau gelap.
5. Pasang `RunPhase` dan gating visual (§5.2).
6. Tambahkan tingkat HUD (§5.3).
7. Sambungkan oklusi (§5.4).
8. Pasang maskot (§5.5).
9. `test assembleDebug`, lalu install ke `begonia`.

Langkah 4 sudah memberi hasil yang terlihat, jadi tiap langkah berikutnya bisa diperiksa
di perangkat satu per satu, bukan sekali di akhir.
