#!/usr/bin/env python3
"""Ukur skor NCC template kandidat ELERGames di screenshot HP 2340x1080.

Rumus NCC grayscale sama dengan src/vision.rs (TM_CCOEFF_NORMED).
Dipakai 2026-12-15 untuk memilih template yang masuk
assets/templates/eler/. Screenshot James sebagian berasal dari
keyframe ELERGames yang sama, jadi skor 1,000 bukan bukti independen
penuh; gerbang bukti HP tetap wajib sebelum template dipercaya.

Butuh: Pillow, numpy. Contoh:
  python3 tools/measure_eler_templates.py ~/workspace/ELERGames/cropped_templates \
      ~/workspace/user/media_library/image/Screenshot_*_LINE_Rangers.png
"""
import sys

import numpy as np
from PIL import Image


def gray(path):
    return np.asarray(Image.open(path).convert("L"), dtype=np.float64)


def ncc_best(frame, tpl):
    fh, fw = frame.shape
    th, tw = tpl.shape
    if th > fh or tw > fw:
        return -1.0, (0, 0)
    t = tpl - tpl.mean()
    tvar = (t * t).sum()
    shape = (fh + th, fw + tw)
    corr = np.fft.irfft2(
        np.fft.rfft2(frame, shape) * np.fft.rfft2(t[::-1, ::-1], shape), shape
    )[th - 1:fh, tw - 1:fw]
    ii = np.zeros((fh + 1, fw + 1))
    ii[1:, 1:] = np.cumsum(np.cumsum(frame, 0), 1)
    ii2 = np.zeros((fh + 1, fw + 1))
    ii2[1:, 1:] = np.cumsum(np.cumsum(frame * frame, 0), 1)

    def box(m):
        return m[th:, tw:] - m[:-th, tw:] - m[th:, :-tw] + m[:-th, :-tw]

    s, s2, n = box(ii), box(ii2), th * tw
    denom = np.sqrt(np.maximum(s2 - s * s / n, 0) * tvar)
    score = np.where(denom > 0, corr / np.maximum(denom, 1e-9), 0)
    idx = np.unravel_index(np.argmax(score), score.shape)
    return float(score[idx]), (int(idx[1] + tw // 2), int(idx[0] + th // 2))


CANDIDATES = [
    "chk_dont_show_today", "nav_giftbox", "nav_mission", "nav_my_team",
    "nav_upgrade", "btn_accept_all", "btn_accept", "btn_ok", "btn_cancel",
    "btn_get", "btn_go", "btn_once_more", "btn_go_to_team", "btn_skip",
    "tab_rangers", "tab_gear",
]


def main():
    tpl_dir, shots = sys.argv[1], sys.argv[2:]
    frames = {s: gray(s) for s in shots}
    for name in CANDIDATES:
        tpl = gray(f"{tpl_dir}/{name}.png")
        (score, at), shot = max(
            ((ncc_best(f, tpl), s) for s, f in frames.items()),
            key=lambda r: r[0][0],
        )
        print(f"{name:22s} best={score:.3f} at={at} shot={shot}")


if __name__ == "__main__":
    main()
