# QAC Fitur NEW — v0.7.7

Tanggal: 2026-12-11. Lingkup: mode NEW (login harian + claim Gift Box).
Audit statis kode + unit test; belum uji HP asli untuk rilis ini.

## Temuan kritis (diperbaiki)

1. **Guest Login/Log In tidak pernah ditekan.** Template `login_guest` dan
   `guest_confirm` ada di pack, tetapi jalur NEW hanya memuat 5 template
   (tap_to_start, tutup_popup, popup_ok, home_giftbox, giftbox_accept_all)
   dan tidak pernah mencari tombol login. Layar login = idle sampai timeout.
   Perbaikan: kedua template dimuat wajib, dicari dengan ROI+threshold pack
   (0.75/0.85) di fase boot dan fase popup, ditekan otomatis
   (`guest_confirm` di titik tetap pack 1356,812), maks 6x lalu
   `GUEST_LOGIN_STUCK` — tidak lanjut Gift Box.
2. **Claim Gift Box bisa dianggap sukses tanpa konfirmasi.** Sesudah Accept
   All, timeout diam-diam return dan ledger ditandai selesai.
   Perbaikan: timeout sesudah Accept All = `GIFTBOX_CLAIM_TIMEOUT`,
   ledger tidak ditandai.

## Temuan tinggi (diperbaiki)

3. **Tidak ada kesadaran tahap.** Perbaikan: checklist NEW
   login → popup → lobby → gift-box → claim → ganti-akun
   (`NewAwareness`), gerbang anti-terlewat, keputusan di bot.log
   (`SadarNEW: tujuan=… state=… belum=[…] aksi=…`).
4. **Lambat.** Poll 180ms, post-tap 500ms, OCR don't-show diulang tiap poll
   bila checkbox tidak ada, bot-config OTA lama menimpa default.
   Perbaikan: poll 80ms, post-tap 200ms, terms 150ms, post-swap 600ms,
   network retry 1200ms, OCR don't-show sekali per popup, nilai OTA lama
   di-cap di kode.

## Ditunda

- **Detektor akun kuning** belum terhubung; indikator tidak ditebak.
  Butuh screenshot indikator kuning/bukan dari HP.
- **Kalibrasi template guest di HP asli**: ROI/threshold dari pack reroll;
  perlu bot.log + screenshot layar login bila match gagal.
- Lobby dikenali dari ikon Gift Box; popup tanpa tombol OK/X yang dikenal
  tetap berakhir `POPUP_STUCK_TIMEOUT` (fail-closed, tercatat di log).
