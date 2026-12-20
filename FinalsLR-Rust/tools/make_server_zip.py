#!/usr/bin/env python3
"""Paket server OTA lokal FinalsLR Rust (tidak dipublish).

Isi zip siap diupload James ke server/rust-releases/ repo GitHub:
  rust-releases/release.json
  rust-releases/manifest.json
  rust-releases/apk/latest.apk
  rust-releases/templates/new/*.gray
  rust-releases/templates/reroll/*.gray
Manifest mencatat ukuran + SHA-256 tiap berkas; klien OTA shell
memverifikasi semuanya dan menolak downgrade."""
import hashlib
import json
import os
import zipfile

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
APK = os.path.expanduser("~/workspace/your_files/FinalsLR-Rust-shell.apk")
OUT = os.path.expanduser("~/workspace/your_files/FinalsLR-Rust-server.zip")
PACK_VERSION = 3
# Versi dibaca dari AndroidManifest supaya label paket tidak
# pernah basi terhadap APK yang dibungkus (audit 1.0.6).
import re
_manifest = open(os.path.join(
    ROOT, "android-shell/app/AndroidManifest.xml")).read()
APK_VERSION_CODE = int(re.search(r'android:versionCode="(\d+)"', _manifest).group(1))
APK_VERSION_NAME = re.search(r'android:versionName="([^"]+)"', _manifest).group(1)


def entry(path, data):
    return {
        "path": path,
        "size": len(data),
        "sha256": hashlib.sha256(data).hexdigest(),
    }


files = []
blobs = {}

with open(APK, "rb") as fh:
    apk_bytes = fh.read()
blobs["apk/latest.apk"] = apk_bytes
files.append(entry("apk/latest.apk", apk_bytes))

for group in ("new", "reroll"):
    folder = os.path.join(ROOT, "assets", "templates", group)
    for name in sorted(os.listdir(folder)):
        if not name.endswith(".gray"):
            continue
        with open(os.path.join(folder, name), "rb") as fh:
            data = fh.read()
        path = f"templates/{group}/{name}"
        blobs[path] = data
        files.append(entry(path, data))

release = {
    "packVersion": PACK_VERSION,
    "apkVersionCode": APK_VERSION_CODE,
    "apkVersionName": APK_VERSION_NAME,
}
manifest = {
    "packVersion": PACK_VERSION,
    "apkVersionCode": APK_VERSION_CODE,
    "apkVersionName": APK_VERSION_NAME,
    "files": files,
}
readme = (
    f"Paket server OTA FinalsLR Rust {APK_VERSION_NAME} (lokal, belum dipublish).\n"
    "Upload isi folder rust-releases/ ke server/rust-releases/ repo GitHub FinalsLR\n"
    "bila James menyetujui. Klien OTA memverifikasi SHA-256 tiap berkas\n"
    "dan menolak downgrade. APK di apk/latest.apk harus sama persis\n"
    "dengan FinalsLR-Rust-shell.apk yang dikirim.\n"
)

with zipfile.ZipFile(OUT + ".tmp", "w", zipfile.ZIP_DEFLATED) as zf:
    zf.writestr("rust-releases/release.json", json.dumps(release, indent=2) + "\n")
    zf.writestr("rust-releases/manifest.json", json.dumps(manifest, indent=2) + "\n")
    for path, data in sorted(blobs.items()):
        zf.writestr("rust-releases/" + path, data)
    zf.writestr("README-server.txt", readme)

os.replace(OUT + ".tmp", OUT)
print("server zip:", OUT, os.path.getsize(OUT), "byte")
print("files in manifest:", len(files))
print("apk:", len(apk_bytes), "byte sha256",
      hashlib.sha256(apk_bytes).hexdigest())
