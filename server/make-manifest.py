#!/usr/bin/env python3
"""Buat manifest.json statis untuk hosting update tanpa server Rust.

Hasilnya bisa disajikan dari hosting statis mana pun (mis. GitHub raw):
base URL aplikasi diarahkan ke folder releases/, lalu aplikasi mengambil
manifest.json, bot-config.json, templates/, dan apk/latest.apk dari sana.

Jalankan setiap kali merilis: python3 server/make-manifest.py
"""
import hashlib
import json
from pathlib import Path

RELEASES = Path(__file__).resolve().parent / "releases"


def artifact(path: Path, url_path: str) -> dict:
    data = path.read_bytes()
    return {
        "path": url_path,
        "sha256": hashlib.sha256(data).hexdigest(),
        "sizeBytes": len(data),
    }


def main() -> None:
    meta = json.loads((RELEASES / "release.json").read_text(encoding="utf-8"))

    bot_config = None
    config_path = RELEASES / "bot-config.json"
    if config_path.is_file():
        bot_config = artifact(config_path, "/bot-config.json")

    templates = []
    templates_root = RELEASES / "templates"
    if templates_root.is_dir():
        for profile_dir in sorted(p for p in templates_root.iterdir() if p.is_dir()):
            for png in sorted(profile_dir.glob("*.png")):
                entry = artifact(png, f"/templates/{profile_dir.name}/{png.name}")
                entry = {
                    "id": png.stem,
                    "displayProfile": profile_dir.name,
                    **entry,
                }
                templates.append(entry)

    apk = None
    apk_path = RELEASES / "apk" / "latest.apk"
    if apk_path.is_file():
        apk = {
            "versionCode": meta["apkVersionCode"],
            "versionName": meta["apkVersionName"],
            **artifact(apk_path, "/apk/latest.apk"),
        }

    manifest = {
        "packVersion": meta["packVersion"],
        "releaseNotes": meta.get("releaseNotes", ""),
        "botConfig": bot_config,
        "templates": templates,
        "apk": apk,
    }
    out = RELEASES / "manifest.json"
    out.write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"{out} packVersion={manifest['packVersion']} templates={len(templates)} apk={bool(apk)}")


if __name__ == "__main__":
    main()
