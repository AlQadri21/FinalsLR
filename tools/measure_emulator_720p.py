#!/usr/bin/env python3
"""Ukur skor template 2340x1080 sesudah frame HP di-downscale ke
1280x720 (emulator James) lalu di-upscale balik ke kanvas kanonik
2340x1080 — persis normalisasi pendekatan A di DisplayProfiles.

Ini simulasi sintetis: layout diasumsikan sama persis (stretch
anisotropik). Layout asli game di aspek 16:9 bisa berbeda (UI menempel
tepi), jadi skor ini batas atas, bukan bukti jalan di emulator.

Pakai: python3 tools/measure_emulator_720p.py [screenshot...]
Default: screenshot LINE Rangers James di media library.
"""
import glob
import sys
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
TEMPLATE_DIR = ROOT / "app/src/main/assets/templates/2340x1080"
IMPORTANT = [
    "login_guest", "guest_confirm", "tap_to_start", "popup_ok",
    "tutup_popup", "home_giftbox", "home_7d", "home_gacha",
    "giftbox_header", "giftbox_accept_all", "rewards_obtained",
    "new_players_glow", "comeback_get_yellow",
]


def gray(img: Image.Image) -> np.ndarray:
    return np.asarray(img.convert("L"), dtype=np.float64)


def ncc_max(frame: np.ndarray, template: np.ndarray) -> float:
    """Skor TM_CCOEFF_NORMED maksimum (FFT + integral image)."""
    fh, fw = frame.shape
    th, tw = template.shape
    if th > fh or tw > fw or th == 0 or tw == 0:
        return float("nan")
    t = template - template.mean()
    t_norm = np.sqrt((t * t).sum())
    if t_norm == 0:
        return float("nan")
    # Korelasi silang frame dengan template terbalik via FFT.
    shape = (fh + th, fw + tw)
    corr = np.fft.irfft2(
        np.fft.rfft2(frame, shape) * np.fft.rfft2(t[::-1, ::-1], shape),
        shape,
    )[th - 1:fh, tw - 1:fw]
    # Jumlah lokal frame dan kuadratnya via integral image.
    integral = np.pad(frame, ((1, 0), (1, 0))).cumsum(0).cumsum(1)
    integral2 = np.pad(frame * frame, ((1, 0), (1, 0))).cumsum(0).cumsum(1)

    def window_sum(ii):
        return (ii[th:, tw:] - ii[:-th, tw:] - ii[th:, :-tw] + ii[:-th, :-tw])

    local_sum = window_sum(integral)
    local_sq = window_sum(integral2)
    n = th * tw
    local_var = np.maximum(local_sq - local_sum * local_sum / n, 0.0)
    denom = np.sqrt(local_var) * t_norm
    with np.errstate(divide="ignore", invalid="ignore"):
        scores = np.where(denom > 0, corr / np.maximum(denom, 1e-9), -1.0)
    return float(scores.max())


def roundtrip(img: Image.Image) -> Image.Image:
    """2340x1080 -> 1280x720 -> 2340x1080 (stretch anisotropik)."""
    small = img.resize((1280, 720), Image.LANCZOS)
    return small.resize((2340, 1080), Image.LANCZOS)


def main() -> int:
    shots = sys.argv[1:] or sorted(glob.glob(
        "/home/hatch/workspace/user/media_library/image/"
        "Screenshot_20261211-*_LINE_Rangers.png"))
    if not shots:
        print("Tidak ada screenshot.")
        return 1
    templates = {}
    for name in IMPORTANT:
        path = TEMPLATE_DIR / f"{name}.png"
        if path.is_file():
            templates[name] = gray(Image.open(path))
    best_orig = {name: -1.0 for name in templates}
    best_rt = {name: -1.0 for name in templates}
    for shot in shots:
        img = Image.open(shot)
        if img.size != (2340, 1080):
            print(f"lewati {Path(shot).name}: ukuran {img.size}")
            continue
        frame = gray(img)
        frame_rt = gray(roundtrip(img))
        for name, tpl in templates.items():
            best_orig[name] = max(best_orig[name], ncc_max(frame, tpl))
            best_rt[name] = max(best_rt[name], ncc_max(frame_rt, tpl))
        print(f"selesai {Path(shot).name}")
    print(f"\n{'template':<22} {'asli':>7} {'720p-rt':>8}")
    for name in IMPORTANT:
        if name in templates:
            print(f"{name:<22} {best_orig[name]:7.3f} {best_rt[name]:8.3f}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
