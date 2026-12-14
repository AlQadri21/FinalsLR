# Audit rekomendasi arsitektur vs kode v0.7.13 -> v0.7.14

Dokumen rekomendasi James berbasis snapshot v0.7.12 dan belum audit source.
Audit ini memetakannya ke kode v0.7.13 nyata.

| Rekomendasi | Status v0.7.13 | Tindakan v0.7.14 |
|---|---|---|
| Loop observe-classify-decide-act-verify | Sebagian: checklist awareness, verifikasi popup/7D/claim, retry terbatas | Kontrak transisi tunggal `BotContract.transitionLog` dipakai Gift Box + vonis REROLL |
| NEW tahan layar awal berbeda | Sudah: guest/terms/popup/lobby diklasifikasi, login dilewati bila lobby | - |
| REROLL pisahkan jelek vs belum terbaca | Belum: fallback OCR tak konsisten -> NotTarget (dibuang/diarsip zonk), OCR kosong habis relog -> reset attempt berikutnya | `UNKNOWN_NEEDS_REVIEW`: quarantine arsip `needs-review` + berhenti `REROLL_NEEDS_REVIEW`, tidak reset |
| Kontrak RerollJudge PASS/FAIL/UNKNOWN/ABORTED | Sebagian: matchTarget fuzzy + konsisten kartu pertama | `RerollVerdictPolicy`: FAIL hanya kartu pertama konsisten non-target |
| Enam tanggung jawab mesin | Sebagian: engine/vision/judge/log/overlay terpisah, orchestrator masih di engine | Ditunda refactor besar (risiko regresi) |
| Kontrak data run/attempt/hasil, enum status | Belum: task_runs unik (profileId,localDate,taskType), succeeded boolean, REROLL tanpa attempt entity | Ditunda migrasi Room (perlu desain + migrasi aman); attempt kini teridentifikasi di log transisi |
| Deteksi konteks bukan skor tunggal | Sebagian: lobby bukti gabungan, threshold per rule pack, panel OCR+warna, occlusion-aware | - |
| Retry/timeout/Stop/pemulihan | Sudah sebagian besar: deadline per fase, heartbeat evidence, Stop total, recovery screenshot | UNKNOWN quarantine ditambah |
| State transition contract | Belum tunggal | `BotContract` + `GiftBoxState`/`RerollVerdict` |
| Quarantine UNKNOWN | Belum | Diterapkan REROLL; panel 7D UNKNOWN sudah tidak tap tebakan |
| Safe swap/reset verification | Sudah: hash vault/staged/active, journal, rollback; reset external_swap + VPN guard | - |
| Classifier panel 7D | Sudah v0.7.13 (OCR + scan warna + GET kuning) | - |
| Gift Box empty/pending/claimed | Sebagian: kosong dicatat tapi hasil terminal tidak dibedakan, OK+tutup tanpa evidence dianggap selesai | `GiftBoxState`/`GiftBoxOutcome` eksplisit; ambigu -> `GIFTBOX_NEEDS_REVIEW` |
| Evidence log | Sudah: StateLog key=value, heartbeat skor, Download Log zip | Transisi from->to+evidence ditambah |
| Kalibrasi vision + replay | Sebagian: simulasi replay log/screenshot di unit test, skor terukur | Test kontrak baru; dataset fixture formal ditunda |
| Overlay/UX/diagnostic | Sudah v0.7.13 anti-kedip + log export | - |
| Minimum test | Sebagian: 260 test | +BotContractTest; E2E HP tetap gerbang rilis |

Tidak cocok/berisiko bila diterapkan mentah: migrasi DB attempt dan refactor
enam modul dalam satu versi tanpa uji HP; keduanya ditunda, bukan ditolak.
