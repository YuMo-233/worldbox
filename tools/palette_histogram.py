#!/usr/bin/env python3
"""截图颜色直方图统计（G21 用）。

用法:
    python tools/palette_histogram.py <png> [--crop x,y,w,h] [--top N] [--ignore-alpha]

统计指定区域（默认整张图）里出现过的不同 RGB 颜色种数，并打印出现次数最多的前 N 种。
只统计不透明像素（alpha >= 128），避免把半透明云/粒子算成额外颜色。

--crop 用像素坐标，原点在左上角，宽高必须落在图内。
"""
from __future__ import annotations

import argparse
import collections
import sys

from PIL import Image


def parse_crop(text: str, size: tuple[int, int]) -> tuple[int, int, int, int]:
    parts = [int(p) for p in text.replace(" ", "").split(",")]
    if len(parts) != 4:
        raise SystemExit("--crop 需要 4 个数字: x,y,w,h")
    x, y, w, h = parts
    width, height = size
    if x < 0 or y < 0 or w <= 0 or h <= 0 or x + w > width or y + h > height:
        raise SystemExit(f"--crop {text} 超出图片范围 {width}x{height}")
    return x, y, w, h


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("png")
    ap.add_argument("--crop", default=None, help="x,y,w,h")
    ap.add_argument("--top", type=int, default=12)
    ap.add_argument("--ignore-alpha", action="store_true")
    args = ap.parse_args(argv)

    img = Image.open(args.png).convert("RGBA")
    if args.crop:
        box = parse_crop(args.crop, img.size)
        img = img.crop((box[0], box[1], box[0] + box[2], box[1] + box[3]))

    pixels = list(img.getdata())
    counter = collections.Counter()
    for r, g, b, a in pixels:
        if not args.ignore_alpha and a < 128:
            continue
        counter[(r, g, b)] += 1

    total = sum(counter.values())
    print(f"file      : {args.png}")
    print(f"region    : {img.size[0]}x{img.size[1]}")
    print(f"pixels    : {total}")
    print(f"distinct  : {len(counter)}")
    for rgb, count in counter.most_common(args.top):
        share = 100.0 * count / total if total else 0.0
        print(f"  #{rgb[0]:02x}{rgb[1]:02x}{rgb[2]:02x}  {count:8d}  {share:6.2f}%")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))