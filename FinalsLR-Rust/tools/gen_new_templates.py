#!/usr/bin/env python3
"""Buat template grayscale mentah NEW dari pack terbukti aplikasi lama
dan kandidat ELERGames. Hasil .gray di-include_bytes core Rust supaya
APK tidak butuh decoder PNG/OpenCV untuk template."""
from PIL import Image
import os

OLD = os.path.expanduser(
    "~/workspace/FinalsLR-reroll-branch/app/src/main/assets/templates/2340x1080")
OUT = os.path.join(os.path.dirname(__file__), "..", "assets", "templates", "new")
NAMES = [
    "tap_to_start", "tutup_popup", "popup_ok", "home_giftbox",
    "giftbox_accept_all", "login_guest", "guest_confirm", "home_7d",
    "home_gacha", "new_players_glow", "rewards_obtained",
    "giftbox_header", "comeback_get_yellow",
]
EXTRA = {
    "chk_dont_show_today": os.path.expanduser(
        "~/workspace/ELERGames/cropped_templates/chk_dont_show_today.png"),
    "btn_accept": os.path.join(
        os.path.dirname(__file__), "..", "assets", "templates", "eler",
        "btn_accept.png"),
}

os.makedirs(OUT, exist_ok=True)
for name in NAMES:
    im = Image.open(os.path.join(OLD, name + ".png")).convert("L")
    with open(os.path.join(OUT, name + ".gray"), "wb") as fh:
        fh.write(im.tobytes())
    print(name, im.size)
for name, path in EXTRA.items():
    im = Image.open(path).convert("L")
    with open(os.path.join(OUT, name + ".gray"), "wb") as fh:
        fh.write(im.tobytes())
    print(name, im.size)
