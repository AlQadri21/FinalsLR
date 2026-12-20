# Registry template REROLL — FinalsLR Rust (2340x1080)

Sumber: pack lama v0.7.25 `FinalsLR-reroll-branch/app/src/main/assets/`
(`reroll/pack-manifest.json` 52 template, `reroll/rules.json` 54 rule,
`reroll/geometri.json`). ELERGames/ranger-kiwi: tidak ada aset baru yang
disalin dari sana — kandidat ELER yang sudah terukur (`btn_accept`,
`chk_dont_show_today`) sudah ada di `../new/`; ranger-kiwi tidak punya
pack banner gacha/Gift Box/attendance yang terbukti dan asetnya belum
terukur di 2340x1080, jadi tidak dipakai sebagai template.

## Cara integrasi ke `src/templates.rs` (agen lain)

- Format spec sama persis NEW: slug, width, height, file `.gray`,
  ROI `Rect{x,y,w,h}`, threshold, source_note.
- Macro `spec!` saat ini meng-hardcode `../assets/templates/new/`;
  perlu varian/makro kedua untuk `../assets/templates/reroll/`.
- PNG di folder ini adalah sumber; `.gray` dibuat persis seperti
  `tools/gen_new_templates.py`: `Image.open(png).convert("L").tobytes()`
  (panjang = width*height). PNG tidak perlu ikut ke APK.
- ROI di tabel format `x,y,w,h` pada kanvas landscape 2340x1080.
  Tap "pusat match" = center hasil match; tap tetap = koordinat mutlak,
  hanya boleh diketuk sesudah template-nya match >= threshold.
- Cari template hanya sesuai fase state machine (konteks-gated), bukan
  semua template tiap frame: threshold beberapa template rendah
  (0,72-0,80) dan ROI sebagian sangat lebar.

## A. Template khusus REROLL disalin ke folder ini (38 file, 779069 byte PNG; .gray total 1047970 byte bila semua di-include)

Semua byte-identik dengan pack lama (sha256 cocok `pack-manifest.json`).
Status "pack lama v0.7.25" = dipakai engine lama; skor match HP per
template tidak tercatat di pack, jadi belum terukur ulang di Rust.

| nama | file | ukuran px | ROI x,y,w,h | titik tap | threshold | sumber | status terukur | fase |
|---|---|---|---|---|---|---|---|---|
| arrow_up | arrow_up.png | 117x126 | 128,135,2160,390 | pusat match | 0.80 | pack lama | pack lama v0.7.25 | tutorial |
| battle_hud | battle_hud.png | 57x57 | 2130,20,137,137 | pusat match | 0.90 | pack lama | pack lama v0.7.25 | stage 1 |
| battle_skip | battle_skip.png | 114x48 | 1819,0,194,118 | pusat match | 0.85 | pack lama | pack lama v0.7.25 | stage 1 |
| beginner_bonus | beginner_bonus.png | 570x90 | 883,395,650,170 | (1208,810) tetap | 0.85 | pack lama | pack lama v0.7.25 | lobby |
| clear_bonus | clear_bonus.png | 420x75 | 942,140,532,180 | (1208,920) tetap | 0.85 | pack lama | pack lama v0.7.25 | stage 1 |
| gacha_confirm | gacha_confirm.png | 450x72 | 923,265,570,100 | (1356,812) tetap | 0.85 | pack lama | pack lama v0.7.25 | gacha |
| gacha_header | gacha_header.png | 210x69 | 193,24,272,97 | pusat match | 0.85 | pack lama | pack lama v0.7.25 | gacha |
| gacha_skip | gacha_skip.png | 200x78 | 1985,910,280,158 | pusat match | 0.78 | pack lama | pack lama v0.7.25 | gacha |
| gacha_ticket_cost | gacha_ticket_cost.png | 74x65 | 549,388,102,91 | — deteksi saja | 0.92 | pack lama | pack lama v0.7.25; tanpa rule (deteksi/geometri) | gacha |
| go_to_team | go_to_team.png | 300x66 | 1349,820,384,195 | pusat match | 0.85 | pack lama | pack lama v0.7.25 | TEAM |
| home_level_3 | home_level_3.png | 98x98 | 134,27,178,178 | — deteksi saja | 0.94 | pack lama | pack lama v0.7.25; tanpa rule (deteksi/geometri) | lobby |
| home_myteam | home_myteam.png | 180x87 | 504,878,234,119 | (621,938) geometri HOME_MYTEAM terukur | 0.85 | pack lama | pack lama v0.7.25; tanpa rule (deteksi/geometri) | lobby/TEAM |
| home_quest_2_3 | home_quest_2_3.png | 75x42 | 1979,275,155,122 | — deteksi saja | 0.95 | pack lama | pack lama v0.7.25; tanpa rule (deteksi/geometri) | lobby/quest |
| item_free | item_free.png | 174x66 | 451,722,254,146 | pusat match | 0.85 | pack lama | pack lama v0.7.25 | stage 1 |
| izin_notifikasi | izin_notifikasi.png | 766x74 | 560,260,1280,420 | (1207,772) tetap | 0.85 | pack lama | pack lama v0.7.25; opsional di manifest | login |
| level_up | level_up.png | 480x105 | 905,55,606,141 | (1208,915) tetap | 0.85 | pack lama | pack lama v0.7.25 | stage 1 |
| loading_12th | loading_12th.png | 180x176 | 1091,0,234,230 | pusat match | 0.85 | pack lama | pack lama v0.7.25 | download |
| loading_data | loading_data.png | 312x56 | 1000,880,450,100 | pusat match | 0.85 | pack lama | pack lama v0.7.25 | download |
| loading_line_game | loading_line_game.png | 975x172 | 681,215,1055,252 | pusat match | 0.85 | pack lama | pack lama v0.7.25 | download |
| loading_user | loading_user.png | 495x66 | 920,853,575,146 | pusat match | 0.85 | pack lama | pack lama v0.7.25 | download |
| nickname_input | nickname_input.png | 510x66 | 913,332,590,146 | (1210,816) tetap | 0.85 | pack lama | pack lama v0.7.25 | nickname |
| quest_1_3 | quest_1_3.png | 72x42 | 1994,170,152,122 | — deteksi saja | 0.95 | pack lama | pack lama v0.7.25; tanpa rule (deteksi/geometri) | stage 1/quest |
| quest_2_3 | quest_2_3.png | 72x42 | 1994,170,152,122 | — deteksi saja | 0.95 | pack lama | pack lama v0.7.25; tanpa rule (deteksi/geometri) | quest |
| restart_check | restart_check.png | 510x105 | 881,339,644,141 | (1204,722) tetap | 0.85 | pack lama | pack lama v0.7.25 | login |
| select_language | select_language.png | 495x72 | 891,171,625,100 | (1397,429) tetap | 0.85 | pack lama | pack lama v0.7.25 | login |
| set_nickname | set_nickname.png | 390x69 | 960,190,494,97 | (1356,812) tetap | 0.85 | pack lama | pack lama v0.7.25 | nickname |
| setup_complete | setup_complete.png | 510x75 | 886,324,644,105 | (1208,723) tetap | 0.85 | pack lama | pack lama v0.7.25 | nickname |
| skip_tutorial | skip_tutorial.png | 510x96 | 886,371,644,130 | (1356,722) tetap | 0.85 | pack lama | pack lama v0.7.25 | tutorial |
| stage_satu | stage_satu.png | 66x66 | 128,105,2160,855 | pusat match | 0.78 | pack lama | pack lama v0.7.25 | stage 1 |
| stage_start | stage_start.png | 285x84 | 1025,869,365,164 | pusat match | 0.85 | pack lama | pack lama v0.7.25 | stage 1 |
| team_add_hint | team_add_hint.png | 698x63 | 1108,53,778,143 | pusat match | 0.85 | pack lama | pack lama v0.7.25 | TEAM |
| team_drag_hint | team_drag_hint.png | 390x69 | 1498,29,470,149 | pusat match | 0.85 | pack lama | pack lama v0.7.25 | TEAM |
| team_header | team_header.png | 165x66 | 231,14,215,92 | pusat match | 0.85 | pack lama | pack lama v0.7.25 | TEAM |
| team_leonard | team_leonard.png | 210x150 | 427,0,290,228 | (1208,600) tetap | 0.88 | pack lama | pack lama v0.7.25 | TEAM |
| terms_page | terms_page.png | 278x60 | 0,230,420,130 | pusat match | 0.85 | pack lama | pack lama v0.7.25 | terms |
| touch_screen | touch_screen.png | 345x57 | 996,900,425,137 | (1208,600) tetap | 0.85 | pack lama | pack lama v0.7.25 | tutorial |
| touch_screen_bawah | touch_screen_bawah.png | 412x45 | 958,972,492,108 | (1208,1035) tetap | 0.72 | pack lama | pack lama v0.7.25 | tutorial |
| tutorial_arrow | tutorial_arrow.png | 138x135 | 128,460,2160,430 | pusat match | 0.80 | pack lama | pack lama v0.7.25 | tutorial |

Catatan hemat: `loading_line_game` (975x172, .gray 167700 byte) dan
`loading_12th` hanya penanda tunggu; bila ukuran APK jadi masalah,
keduanya kandidat pertama dibuang dan diganti timeout + template lain.

## B. Template bersama — pakai ulang dari `../new/`, TIDAK disalin

Sudah terdaftar di `src/templates.rs` sebagai `.gray`. ROI/threshold NEW
sebagian sudah dituning dari skor HP dan berbeda dari rules REROLL lama;
rekomendasi: pakai spec NEW apa adanya (terbukti HP), dengan catatan
threshold NEW lebih rendah pada beberapa template sehingga wajib
konteks-gated per fase. Kolom REROLL lama dicatat untuk perbandingan.

| nama | file | ukuran px | ROI NEW | thr NEW | ROI REROLL lama | thr lama | titik tap | status |
|---|---|---|---|---|---|---|---|---|
| tap_to_start | ../new/tap_to_start.gray | 375x75 | 512,520,1316,540 | 0.78 | 980,927,455,153 | 0.85 | pusat match | pack lama |
| tutup_popup | ../new/tutup_popup.gray | 81x81 | 1219,0,1121,520 | 0.80 | 1700,0,587,220 | 0.85 | pusat match | HP 0,967-0,987 |
| popup_ok | ../new/popup_ok.gray | 140x104 | 415,340,1511,710 | 0.84 | 1000,600,620,330 | 0.85 | pusat match | HP 0,889-0,908 |
| home_giftbox | ../new/home_giftbox.gray | 150x135 | 1560,800,609,280 | 0.80 | 1679,833,198,179 | 0.85 | pusat match | bisa 0,7417 saat badge NEW menutupi |
| giftbox_accept_all | ../new/giftbox_accept_all.gray | 308x87 | 1316,740,829,320 | 0.80 | 1444,876,392,119 | 0.85 | pusat match | HP 0,9848 |
| login_guest | ../new/login_guest.gray | 326x84 | 1000,902,416,116 | 0.75 | sama | 0.75 | pusat match | HP 0,816 |
| guest_confirm | ../new/guest_confirm.gray | 495x78 | 921,575,575,158 | 0.85 | sama | 0.85 | (1356,812) tetap | HP 0,9696 |
| home_7d | ../new/home_7d.gray | 84x70 | 2080,180,207,560 | 0.85 | sama | 0.85 | pusat match | HP 0,955-0,980 |
| home_gacha | ../new/home_gacha.gray | 180x69 | 1456,258,234,97 | 0.85 | sama | 0.85 | pusat match | HP 0,984 |
| new_players_glow | ../new/new_players_glow.gray | 108x108 | 780,760,1200,230 | 0.85 | 700,760,500,230 | 0.85 | pusat match | warna slot yang menentukan glow/abu |
| rewards_obtained | ../new/rewards_obtained.gray | 630x142 | 853,298,710,222 | 0.85 | sama | 0.85 | (1208,810) tetap lama; NEW mencatat OK (1210,814) | pack lama |
| giftbox_header | ../new/giftbox_header.gray | 338x82 | 400,40,700,220 | 0.80 | 517,83,430,112 | 0.85 | — deteksi (tutup via GIFTBOX_CLOSE) | HP 0,976-0,987 |
| chk_dont_show_today | ../new/chk_dont_show_today.gray | 517x79 | 300,820,900,260 | 0.80 | — | — | kotak centang kiri match | ELERGames, belum terukur popup HP asli |
| btn_accept | ../new/btn_accept.gray | 218x76 | 1400,380,700,300 | 0.85 | — | — | pusat match | ELERGames terukur 1,000 keyframe sama |

## C. Geometri tanpa template (dari geometri.json lama)

| nama | nilai | status | guna |
|---|---|---|---|
| PULL_MULTI | tap (1073,900) | dihitung | tombol pull multi 5+1/6+1; hanya sesudah gacha_header match |
| PULL_SINGLE | tap (713,900) | dihitung | tombol pull satuan 1x; hanya sesudah gacha_header match |
| GACHA_REVEAL | tap (1210,1035) | dihitung | lewati animasi kapsul |
| TICKET_BTN_ICON_ROI | 766,862,120,82; min 338 px biru | dihitung | cek ikon tiket di tombol pull kiri |
| RUBI_ROI / TIKET_ROI | 1110,18,135,72 / 1388,15,165,75 | dihitung | OCR angka mata uang bar atas |
| ROI_KARTU1 | 443,802,322,90 | dihitung | pita nama kartu pertama TEAM, dibaca OCR judge |
| TEAM_CARD_FROM -> TEAM_SLOT_TO | (1028,870) -> (1212,435) | dihitung | seret kartu masuk tim |
| TEAM_ROW_Y / TEAM_DROP_Y | 360 / 840 | dihitung | seret kartu keluar tim |
| RANGER_SLOTS | (804,952)(1010,952)(1208,952)(1420,952)(1610,952)(1868,952) | dihitung | kartu battle stage 1 |
| CARD_ROW_Y | 952 | dihitung | baris kartu battle |
| ARROW_OFFSET_Y | 338 | dihitung | jarak tengah panah tutorial ke sasaran |
| GIFTBOX_CLOSE | tap (1846,108) | dihitung | X panel Gift Box |
| BACK_BUTTON | tap (196,57) | terukur | keluar layar SHOP |
| LANG_ENGLISH / LANG_OK | (1397,429) / (1209,849) | terukur | dialog SELECT LANGUAGE |
| HOME_MYTEAM | tap (621,938) | terukur | pusat home_myteam |
| TUTUP_ROI | 1700,0,587,220 | terukur | area cari X (ROI tutup_popup lama) |
| terms fallback portrait | (996,445)(996,917)(996,1127)(404,1334) | terukur | Terms portrait 1080x2340; disiplin satu tap/tunggu/verifikasi tetap berlaku |

## D. Lubang: belum ada template — bot wajib gagal aman

Rule lama tanpa template (`hasTemplate:false` di rules.json /
`missingTemplates` manifest). Tap tetap lama hanya boleh dipakai bila
layar dibuktikan template/OCR lain; bila tidak terbukti: berhenti di
fase itu, catat needs-review, jangan tap buta, jangan reset sesi,
jangan lanjut pull/backup.

| lubang | data lama | gagal aman |
|---|---|---|
| download_data | rule tap tetap (1356,771), thr 0,85 tanpa template | tunggu loading_* hilang + layar berikutnya terbukti; timeout -> needs-review, bukan tap (1356,771) buta |
| banner target gacha | tidak ada template banner/pull button; hanya gacha_header + geometri pull | pull hanya bila gacha_header match DAN banner target dibuktikan cara lain (OCR/screenshot James); belum terbukti -> berhenti sebelum pull, tiket/ruby tidak disentuh |
| accept_all_confirm | tap tetap (1356,724) | hanya sesudah giftbox_accept_all match dan dialog terbukti (popup_ok/rewards); selain itu tutup Gift Box, lanjut tanpa claim |
| all_gifts_accepted | tap tetap (1206,724) | Gift Box kosong = sudah di-claim; tutup sekali via GIFTBOX_CLOSE, jangan buka-tutup berulang |
| save_team | tap tetap (1358,722) | hanya sesudah team_header match; vonis TEAM tidak terbaca -> needs-review, akun jangan dibuang/di-reset |
| shop_header | BACK_BUTTON (196,57) | keluar hanya bila layar SHOP terbukti OCR/template lain; ragu -> berhenti |
| network_retry | thr 0,88, repeatable | tidak ada bukti layar -> tunggu berbatas lalu needs-review; jangan tap retry buta |
| apple_account | tutup webview OAuth | jangan tap webview tanpa bukti; berhenti needs-review |
| play_button | — | pakai tap_to_start/stage_start; tidak match -> tunggu/berhenti |
| loading_collabo | penanda tunggu | perlakukan UNKNOWN berbatas waktu, bukan tap |
| tutup_popup_sorot | thr 0,95 | pakai tutup_popup; tidak match -> jangan tap X tebakan |
| kartu target TEAM (Izuku/Katsuki/Shoto) | bukan template; OCR ROI_KARTU1 + semua kandidat kartu | OCR tidak yakin -> needs-review, jangan vonis zonk, jangan reset/backup sebagai target |
| backup akun | bukan visual; stop game + salin profil + verifikasi hash | hash gagal/game belum berhenti -> batalkan, sesi jangan di-reset |

## E. Tidak disalin

- `comeback_get_yellow.png`: akun comeback jalur NEW, bukan guest baru
  REROLL; sudah ada di `../new/comeback_get_yellow.gray`.
- `team_sortby.png` (195x57, ROI 1531,596,275,137, thr 0,85): tidak
  dipakai engine lama (hanya kata henti OCR judge), tanpa rule.
- Pack 1920x1080 dan aset mentah besar: fokus HP 2340x1080 saja.
- Tidak ada file profil .xml / rahasia di folder ini; hanya PNG template
  UI + file ini.
