# Format Log State Bot

Satu baris per keputusan/perubahan state/heartbeat/ringkasan — bukan tiap
frame. `BotLog` menambahkan timestamp dan tag di depan.

```
2026-12-11 01:20:00.123 I/NEW: evt=decision mode=NEW goal=login screen=LOGIN_GUEST pending=[login,popup,lobby,gift-box,claim,ganti-akun] action=tekan-guest-login evidence=login_guest:0.91
2026-12-11 01:20:04.500 I/REROLL: evt=decision mode=REROLL goal=7D screen=EVENT_7D pending=[7D,tiket,gift-box,gacha,cek-team,backup] action=new_players_glow/tap_match_center evidence=new_players_glow:0.93 transition=HOME_LOBBY->EVENT_7D
2026-12-11 01:20:10.000 I/NEW: evt=heartbeat mode=NEW goal=popup screen=POPUP pending=[popup,lobby,gift-box,claim,ganti-akun] action=idle-popup result=idlePolls=25
2026-12-11 01:21:00.000 I/NEW: evt=summary mode=NEW done=[login,popup,lobby,gift-box,claim,ganti-akun] failed=- reason=selesai
```

Kolom: `evt` (decision/heartbeat/summary/mode-rejected), `mode`, `goal`
(tahap aktif), `screen` (state layar terklasifikasi), `pending` (checklist
belum terverifikasi), `action`, opsional `result`, `evidence`
(template:score / OCR), `transition` (dari->ke).

Mode MID/PROGRES fail-closed mencatat `evt=mode-rejected`.
Isi profil, kredensial, dan token tidak pernah dicatat.
