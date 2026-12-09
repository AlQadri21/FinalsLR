# FinalsLR Update Server (Rust)

Server ringan berbasis Rust (`axum` + `tokio` + `sha2`) untuk mendistribusikan **Bot Pack** (hot-update tanpa install ulang APK) dan rilis **APK** FinalsLR ke perangkat Android lewat Wi-Fi lokal atau VPS.

## Endpoint
- `GET /health` → status server (`{"status":"ok"}`)
- `GET /manifest.json` → metadata versi & SHA-256 live untuk `bot-config.json`, template PNG, dan APK
- `GET /bot-config.json` → konfigurasi timing, confidence, jeda anti rate-limit, dan keyword OCR
- `GET /templates/{display_profile}/{file_name}` → asset PNG (`2340x1080/*.png`, `1080x2340/*.png`)
- `GET /apk/latest.apk` → streaming installer `releases/apk/FinalsLR.apk`

## Cara menjalankan di PC (Wi-Fi lokal)
```powershell
cd C:\Bots\FinalsLR\server
cargo run --release
```
Default listen di `0.0.0.0:8787`. Di aplikasi **FinalsLR** pada HP, masukkan URL `http://<IP_LAN_PC>:8787` (pastikan firewall Windows mengizinkan port `8787` untuk jaringan privat).

## Cara rilis update ke HP
1. **Hot-update Bot Pack (tanpa ganti APK):**
   - Edit `releases/bot-config.json` atau tambah PNG baru ke `releases/templates/2340x1080/`.
   - Naikkan `packVersion` di `releases/release.json`.
   - Ketuk **Cek & Sinkronkan Update → Sinkronkan Bot Pack** di FinalsLR.
2. **Update APK besar:**
   - Copy APK baru dengan `versionCode` lebih tinggi ke `releases/apk/FinalsLR.apk`.
   - Update `apkVersionCode` dan `apkVersionName` di `releases/release.json`.
   - Ketuk **Cek & Sinkronkan Update → Update Aplikasi** di FinalsLR.

## Hosting statis tanpa server (GitHub raw)

Folder `releases/` juga bisa disajikan apa adanya dari hosting statis.
Jalankan `python3 server/make-manifest.py` setiap merilis untuk membuat
`releases/manifest.json` (hash SHA-256 live), taruh APK di
`releases/apk/latest.apk`, lalu push. Di aplikasi, isi URL server dengan
alamat folder `releases/` tersebut, misalnya
`https://raw.githubusercontent.com/AlQadri21/FinalsLR/main/server/releases`.
Aplikasi mengambil `manifest.json`, `bot-config.json`, `templates/`, dan
`apk/latest.apk` dari sana; token dikosongkan.

## Deploy di VPS publik (HTTPS + Token)
Set environment variable sebelum menjalankan binary (wajib di balik reverse proxy HTTPS seperti Caddy/Nginx):
```bash
export FINALS_UPDATE_BIND="127.0.0.1:8787"
export FINALS_RELEASES_DIR="/opt/finalslr/releases"
export FINALS_UPDATE_TOKEN="token-rahasia-panjang"
./finalslr-update-server
```
