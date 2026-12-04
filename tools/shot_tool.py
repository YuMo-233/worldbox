#!/usr/bin/env python3
"""截图小工具：数颜色种数 + 裁一块按最近邻放大，给门禁 G20/G21/G22 用。

    python tools/shot_tool.py count <png> [--crop x,y,w,h] [--top N]
    python tools/shot_tool.py zoom  <png> --crop x,y,w,h --factor 6 --out out.png

`count` 只统计 alpha>=128 的像素，输出不同颜色种数与前 N 种颜色的占比。
`zoom` 用 PIL 的 NEAREST 放大，放大后一个原像素就是 factor×factor 的方块，方便数像素格。
"""
import argparse
import sys
from collections import Counter

from PIL import Image


def load(path, crop):
    img = Image.open(path).convert("RGBA")
    if crop:
        x, y, w, h = (int(v) for v in crop.split(","))
        img = img.crop((x, y, x + w, y + h))
    return img


def cmd_count(args):
    img = load(args.path, args.crop)
    pixels = [p for p in img.getdata() if p[3] >= 128]
    total = len(pixels)
    counter = Counter(p[:3] for p in pixels)
    print(f"file      : {args.path}")
    print(f"region    : {img.width}x{img.height}")
    print(f"pixels    : {total}")
    print(f"distinct  : {len(counter)}")
    for rgb, n in counter.most_common(args.top):
        print(f"  #{rgb[0]:02x}{rgb[1]:02x}{rgb[2]:02x} {n:8d}  {n * 100.0 / total:6.2f}%")
    return 0


def cmd_zoom(args):
    img = load(args.path, args.crop)
    out = img.resize((img.width * args.factor, img.height * args.factor), Image.NEAREST)
    out.save(args.out)
    print(f"wrote {args.out}  {img.width}x{img.height} -> {out.width}x{out.height} (NEAREST x{args.factor})")
    return 0


def main(argv):
    parser = argparse.ArgumentParser()
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_count = sub.add_parser("count")
    p_count.add_argument("path")
    p_count.add_argument("--crop")
    p_count.add_argument("--top", type=int, default=10)
    p_count.set_defaults(func=cmd_count)

    p_zoom = sub.add_parser("zoom")
    p_zoom.add_argument("path")
    p_zoom.add_argument("--crop", required=True)
    p_zoom.add_argument("--factor", type=int, default=6)
    p_zoom.add_argument("--out", required=True)
    p_zoom.set_defaults(func=cmd_zoom)

    args = parser.parse_args(argv)
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
