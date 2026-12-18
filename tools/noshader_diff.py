#!/usr/bin/env python3
"""Item 384 Phase D 无光影回归：两次产物逐像素比对（只写死容差，不改代码）。

用法：
  python3 tools/noshader_diff.py --feat <feat 的 shots 目录> --base <master 的 shots 目录>

判据（写死，不改）：
  MEAN_DIFF_MAX = 3.0         全图平均像素差（0-255 标度）
  PIXEL_FRAC_DIFF_MAX = 0.04  差异 > 8 的像素占比
  SHIFT_RADIUS = 2            ±2px 位移容忍半径
  SHIFT_FRAC_MAX = 0.002      ±2px 对齐后差异 > 8 的像素占比
  DIFF_THRESHOLD = 8.0
两张图（overview / near）都判绿才 PASS。差异超阈 = 改动碰了无光影画面，必须查。

容差来源（实测噪声底，不是拍的）：
  同一提交 59794287（YuMo-233/snook-base384）同场景跑两次
  run 50388901159 vs run 50400677909：
    iris-overview mean_diff=2.0609 frac=0.02260
    iris-near     mean_diff=0.1477 frac=0.00276
  feat(c9b1a512) vs base(59794287)：
    iris-overview mean_diff=1.9497 frac=0.02171
    iris-near     mean_diff=0.3319 frac=0.00473
  → 同码重跑自身的差已到 2.06 / 0.0226，故取噪声底约 1.5 倍向上取整写死：3.0 / 0.04。
  位移容忍判据（SHIFT_FRAC_MAX=0.002）不看绝对位移、只看对齐后内容：
    feat vs base 实测 overview 0.00023 / near 0.00192，均 <= 0.002。
"""
import argparse
import os
import sys

import numpy as np
from PIL import Image

MEAN_DIFF_MAX = 3.0
PIXEL_FRAC_DIFF_MAX = 0.04
SHIFT_RADIUS = 2
SHIFT_FRAC_MAX = 0.002
DIFF_THRESHOLD = 8.0
SHOTS = ("iris-overview.png", "iris-near.png")


def load(path):
    with Image.open(path) as img:
        return np.asarray(img.convert("RGB"), dtype=np.float32)


def shift_frac(feat, base, radius, threshold):
    best = None
    for dy in range(-radius, radius + 1):
        for dx in range(-radius, radius + 1):
            shifted = np.roll(np.roll(base, dy, axis=0), dx, axis=1)
            d = np.abs(feat - shifted).max(axis=2)
            best = d if best is None else np.minimum(best, d)
    inner = best[radius:-radius, radius:-radius] if radius else best
    return float((inner > threshold).mean())


def compare(name, feat_dir, base_dir, lines, fails):
    fpath = os.path.join(feat_dir, name)
    bpath = os.path.join(base_dir, name)
    for p in (fpath, bpath):
        if not (os.path.exists(p) and os.path.getsize(p) > 1000):
            fails.append("缺图：%s" % p)
            lines.append("FAIL 缺图：%s" % p)
            return
    feat = load(fpath)
    base = load(bpath)
    if feat.shape != base.shape:
        fails.append("%s 尺寸不一致 feat=%s base=%s" % (name, feat.shape, base.shape))
        lines.append("FAIL %s 尺寸不一致" % name)
        return
    diff = np.abs(feat - base).max(axis=2)
    mean_diff = float(diff.mean())
    frac = float((diff > DIFF_THRESHOLD).mean())
    sfrac = shift_frac(feat, base, SHIFT_RADIUS, DIFF_THRESHOLD)
    ok_mean = mean_diff <= MEAN_DIFF_MAX
    ok_frac = frac <= PIXEL_FRAC_DIFF_MAX
    ok_shift = sfrac <= SHIFT_FRAC_MAX
    ok = ok_mean and ok_frac and ok_shift
    lines.append(("PASS " if ok else "FAIL ") + "%s mean_diff=%.4f(<=%.1f) frac=%.5f(<=%.4f) shift%d_frac=%.5f(<=%.4f)"
                 % (name, mean_diff, MEAN_DIFF_MAX, frac, PIXEL_FRAC_DIFF_MAX,
                    SHIFT_RADIUS, sfrac, SHIFT_FRAC_MAX))
    if not ok:
        fails.append("%s 超出容差 mean_diff=%.4f frac=%.5f shift_frac=%.5f" % (name, mean_diff, frac, sfrac))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--feat", required=True)
    parser.add_argument("--base", required=True)
    args = parser.parse_args()
    lines = []
    fails = []
    for name in SHOTS:
        compare(name, args.feat, args.base, lines, fails)
    verdict = "PASS" if not fails else "FAIL"
    out = "\n".join(lines) + "\nverdict=%s\n" % verdict
    print(out)
    sys.exit(0 if not fails else 1)


if __name__ == "__main__":
    main()
