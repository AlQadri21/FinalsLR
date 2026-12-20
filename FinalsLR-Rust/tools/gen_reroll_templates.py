#!/usr/bin/env python3
"""Buat template grayscale mentah REROLL dari PNG pack lama di
assets/templates/reroll/. Hasil .gray di-include_bytes core Rust
supaya APK tidak butuh decoder PNG/OpenCV untuk template.
ROI/threshold/titik tap ada di REGISTRY.md dan src/templates.rs."""
from PIL import Image
import glob
import os

HERE = os.path.dirname(os.path.abspath(__file__))
DIR = os.path.join(HERE, "..", "assets", "templates", "reroll")

total = 0
for png in sorted(glob.glob(os.path.join(DIR, "*.png"))):
    name = os.path.splitext(os.path.basename(png))[0]
    im = Image.open(png).convert("L")
    data = im.tobytes()
    assert len(data) == im.size[0] * im.size[1], name
    with open(os.path.join(DIR, name + ".gray"), "wb") as fh:
        fh.write(data)
    total += len(data)
    print(name, im.size, len(data))
print("total .gray byte:", total)
