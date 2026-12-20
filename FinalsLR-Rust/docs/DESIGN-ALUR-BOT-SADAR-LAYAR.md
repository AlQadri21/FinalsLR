# Desain: Bot Sadar Layar + Tangga Pemulihan (mode NEW)

Status: **DRAF — menunggu persetujuan James**. Belum ada kode yang diubah.
Tanggal: 2026-12-20. Cakupan: `src/new_engine.rs`, `src/new_bot.rs`, `src/screen_map.rs`, log, tes replay.

## 1. Masalah

Laporan HP 2026-12-20: Gift Box tanpa tombol Accept All → bot menekan ACCEPT
satuan → muncul layar lain → bot menutup X dan mencatat "claimed" → tahap
Catat berjalan di layar yang salah → akun dianggap selesai dan bot ganti akun
padahal belum beres. Pernah juga bot nyasar ke Shop.

Akar masalah di kode sekarang:

| Lokasi | Perilaku | Kenapa berbahaya |
|---|---|---|
| `new_engine.rs` ~1736 | ACCEPT satuan ditekan bila `gift_open` | `gift_open` bisa benar hanya karena `btn_accept` sendiri terlihat — bukti melingkar |
| `new_engine.rs` ~1768 | Sesudah ACCEPT satuan, tanpa OK/Rewards → tap X, outcome `claimed` | Hasil tidak terbukti; dialog asing dianggap sukses |
| `tap_done` / `gift_done` | Fase langsung pindah ke Stats tanpa menunggu Lobby | Tap X yang salah sasaran (banner → Shop) tidak terdeteksi |
| Umum | Keputusan memakai hitungan tap (`gift_accept_taps > 0`) | Bot menilai dirinya dari apa yang ia lakukan, bukan apa yang tampil |

## 2. Prinsip

1. **Layar dulu, aksi kemudian.** Setiap poll bot menjawab "aku di layar apa" sebelum memutuskan apa pun.
2. **Setiap aksi punya harapan.** Tap selalu disertai layar yang diharapkan muncul sesudahnya dan batas waktunya.
3. **Hasil = bukti layar, bukan hitungan tap.**
4. **Tidak pernah tap buta.** Tidak ada template terbukti → tidak ada tap (sesuai AGENTS.md).
5. **Error naik tangga pemulihan**, tidak langsung maksa lanjut dan tidak langsung gagal total.
6. **"Selesai" hanya dengan bukti Lobby di akhir akun.**

## 3. Pengenal layar (`ScreenId`)

Fungsi murni baru: `classify(frame) -> Screen { id, confidence, evidence }`.

| ScreenId | Bukti minimal (≥2 tanda independen) |
|---|---|
| `Loading` | layar loading / tap to start |
| `Lobby` | 2 dari: ikon Gift Box, ikon Gacha, ikon 7D |
| `Popup` | tombol OK / X popup + bukan Gift Box |
| `Panel7D` | X + (header NEW PLAYERS atau glow) |
| `GiftBox` | tab FRIENDSHIP + (header GIFT BOX atau penghitung n/200) |
| `GiftBoxEmpty` | `GiftBox` + penghitung 0/200 |
| `RewardDialog` | judul You got rewards / Rewards obtained + OK |
| `ConfirmDialog` | OK konfirmasi Accept All |
| `Shop` | template header/ciri Shop (perlu dipotong dari screenshot HP) |
| `Unknown` | tidak ada yang cocok stabil |

Aturan:
- Tombol yang akan ditekan **tidak boleh** jadi satu-satunya bukti layarnya.
- Vonis layar butuh stabil ≥ 600 ms / 2 poll (gate yang sudah ada dipakai ulang).
- Beberapa kandidat cocok sekaligus → pilih yang paling spesifik (dialog > panel > lobby); kalau masih ambigu → `Unknown`.

## 4. Tabel aturan per tahap

Setiap tahap = daftar baris `(layar sekarang, kondisi) → aksi → layar harapan, batas waktu`.
Layar di luar tabel tahap itu = **layar tak terduga** → tangga pemulihan.

### Gift Box (contoh lengkap)

| Layar sekarang | Kondisi | Aksi | Harapan (timeout) |
|---|---|---|---|
| Lobby | belum dibuka | tap ikon Gift Box | GiftBox / GiftBoxEmpty (5 s) |
| GiftBox | Accept All aktif | tap Accept All | ConfirmDialog / RewardDialog (5 s) |
| ConfirmDialog | — | tap OK | RewardDialog / GiftBox (5 s) |
| RewardDialog | — | tap OK | GiftBox (5 s) |
| GiftBox | Accept All tidak ada, ada ACCEPT satuan di luar area FREE iklan | tap ACCEPT | RewardDialog, atau GiftBox dengan penghitung turun (5 s) |
| GiftBox | Accept All abu stabil / tidak ada item | tap X | Lobby (5 s) |
| GiftBoxEmpty | — | tap X | Lobby (5 s) |
| Lobby | Gift Box sudah diproses | — | tahap selesai |

Hasil Gift Box dicatat dari bukti: `kosong` (0/200 terbukti), `diklaim` (RewardDialog terbukti atau penghitung turun), `sisa-manual` (item masih ada sesudah jatah habis).
Penghitung n/200 dibaca sebelum dan sesudah (template angka / OCR) — kalau belum bisa dibaca, `diklaim` hanya dari RewardDialog.

Tahap Login, Popup, 7D, dan Catat ditulis ulang dengan pola tabel yang sama; logika deteksi yang sudah teruji (attendance biru, gate 1,2 s, dsb.) dipertahankan, hanya dibungkus aturan layar/harapan.

## 5. Tangga pemulihan

Dipicu oleh: harapan tidak muncul sebelum timeout, layar tak terduga stabil, atau layar `Unknown`.

| Anak tangga | Kapan | Aksi | Jatah |
|---|---|---|---|
| 1. Tunggu | layar belum stabil / loading | tunggu 1–3 s, baca lagi | 3× per langkah |
| 2. Ulangi langkah | harapan tak muncul, tombol masih terbukti ada | tap ulang tombol yang sama | 2× per langkah |
| 3. Kembali ke Lobby, ulangi tahap | Shop, dialog asing, tahap kacau | Back / X terbukti sampai Lobby terbukti, lalu tahap dimulai dari awal | 2× per tahap |
| 4. Restart game, lanjut | `Unknown` lama, Back tidak mempan | stop + buka game **akun yang sama** (tanpa swap), lanjut dari tahap pertama yang belum terbukti | 1× per akun |
| 5. Perlu manual | semua jatah habis | screenshot + alasan, pindah akun | — |

Aturan tambahan:
- Back maksimal 3× beruntun; setiap Back harus diikuti baca layar.
- Tahap **inti** (Login, 7D/tiket) tidak boleh dilewati → gagal di anak tangga 5 = akun `Perlu manual`.
- Tahap **bonus** (Gift Box, event) boleh dilewati dengan catatan → akun tetap `Selesai` dengan keterangan, mis. "Gift Box sisa 1 (manual)".
- Total waktu per akun tetap dibatasi (usul 6 menit); lewat → anak tangga 5.
- Pemulihan **tidak pernah** menyentuh file pref atau swap akun.

## 6. Syarat ganti akun

Akun boleh ditutup dan bot pindah akun hanya bila:
1. Layar terakhir terbukti `Lobby` (stabil), **dan**
2. Setiap tahap punya hasil berbukti (`ok`, `dilewati-dengan-catatan`, atau `gagal`), **dan**
3. Tahap Catat sudah jalan (angka boleh kosong bila OCR gagal, tapi tercatat sebagai "tidak terbaca").

Status akhir akun: `Selesai`, `Selesai dengan catatan`, `Perlu manual`, `Gagal`.

## 7. Log

Satu baris per keputusan:

```
[Gift Box] layar=GiftBox(0,93) → tap ACCEPT satuan → harap RewardDialog ≤5s
[Gift Box] dapat=Shop(0,88) ✗ tak terduga → pemulihan#3 Back (1/3)
[Gift Box] layar=Lobby ✓ → ulangi tahap (1/2)
```

Isi pref tidak pernah dicatat; screenshot hanya untuk layar game.

## 8. Rencana pengerjaan (sesudah disetujui)

1. `classify()` + tes dengan screenshot fixture yang ada (tanpa data akun).
2. Template baru: Shop, penghitung n/200 (butuh screenshot dari HP James).
3. Kerangka tahap + harapan + tangga pemulihan di `new_engine.rs`, tes unit untuk tiap anak tangga.
4. Pindahkan Gift Box ke kerangka baru → tes replay kasus 2026-12-20 (Accept All tidak ada → layar asing).
5. Pindahkan 7D, Popup, Login, Catat.
6. Status akhir akun + teks alasan di UI (`FailReason.java`).
7. Rilis 1.0.14 + CHANGELOG, tes di HP.

## 9. Yang perlu dari James

- Log NEW kejadian Gift Box tadi (tanpa file pref).
- Screenshot layar: Shop, Gift Box isi 1 item tanpa Accept All, dialog yang muncul sesudah ACCEPT satuan.
- Setuju/ubah: batas waktu per akun 6 menit, Gift Box = tahap bonus.
