#!/usr/bin/env python3
"""Item 384 Phase D 无光影回归：两次产物逐像素比对（只写死容差，不改代码）。

用法：
  python3 tools/noshader_diff.py --feat <feat 的 shots 目录> --base <master 的 shots 目录>

判据（写死，不改）：
  MEAN_DIFF_MAX = 2.0         全图平均像素差（0-255 标度）
  PIXEL_FRAC_DIFF_MAX = 0.002 差异 > 8 的像素占比（抗 llvmpipe 抖动）
两张图（overview / near）都判绿才 PASS。差异超阈 = 改动碰了无光影画面，必须查。
"""
import argparse
import os
import sys

import numpy as np
from PIL import Image

MEAN_DIFF_MAX = 2.0
PIXEL_FRAC_DIFF_MAX = 0.002
DIFF_THRESHOLD = 8.0
SHOTS = ("iris-overview.png", "iris-near.png")


def load(path):
    with Image.open(path) as img:
        return np.asarray(img.convert("RGB"), dtype=np.float32)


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
    ok = mean_diff <= MEAN_DIFF_MAX and frac <= PIXEL_FRAC_DIFF_MAX
    lines.append(("PASS " if ok else "FAIL ") + "%s mean_diff=%.4f(<=%.1f) frac=%.5f(<=%.4f)"
                 % (name, mean_diff, MEAN_DIFF_MAX, frac, PIXEL_FRAC_DIFF_MAX))
    if not ok:
        fails.append("%s 超出容差 mean_diff=%.4f frac=%.5f" % (name, mean_diff, frac))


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
