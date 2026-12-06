#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Item 104 战争可视化截图取证：数各类战争像素（G168–G172）。

用法：
    python tools/war_shot_stats.py <png> [--crop x,y,w,h] [--tol N]
                                  [--kingdom RRGGBB ...] [--json]

分类口径：
  frontline  战线红 0xD32F2F（含容差）。画进 art RT 时 alpha=1，合成后基本保真。
  blood      血迹红 0x8E1414：alpha 从 220 线性衰减到 0，叠在地形上颜色会变浅，
             所以用「红色占优且偏暗」判据：R>=80、R-G>=35、R-B>=35、G<=120。
  flame      破城火焰 0xFFA000 / 0xFFE082，同样按 RGB 容差判。
  kingdom    指定王国色（边线/填充），按容差判；用于证明非战线边界仍是王国色。

脚本只打印读数，不看图、不保存中间产物。
"""
from __future__ import annotations

import argparse
import json
import sys

import numpy as np
from PIL import Image

FRONTLINE = (0xD3, 0x2F, 0x2F)
FLAME = (0xFF, 0xA0, 0x00)
FLAME_HOT = (0xFF, 0xE0, 0x82)


def parse_crop(text: str, size: tuple[int, int]) -> tuple[int, int, int, int]:
    x, y, w, h = (int(p) for p in text.replace(" ", "").split(","))
    width, height = size
    if x < 0 or y < 0 or w <= 0 or h <= 0 or x + w > width or y + h > height:
        raise SystemExit(f"--crop {text} 超出图片范围 {width}x{height}")
    return x, y, w, h


def bbox(mask: np.ndarray) -> list[int] | None:
    rows = np.flatnonzero(mask.any(axis=1))
    cols = np.flatnonzero(mask.any(axis=0))
    if rows.size == 0 or cols.size == 0:
        return None
    return [int(cols[0]), int(rows[0]), int(cols[-1]), int(rows[-1])]


def near(rgb: np.ndarray, target: tuple[int, int, int], tol: int) -> np.ndarray:
    # 每段比较都要自己带括号：`&` 的优先级比 `<=` 高，漏了括号就会变成
    # `abs(...) <= (tol & abs(...) <= ...)`，报 "truth value of an array is ambiguous"。
    return ((np.abs(rgb[:, :, 0].astype(int) - target[0]) <= tol)
            & (np.abs(rgb[:, :, 1].astype(int) - target[1]) <= tol)
            & (np.abs(rgb[:, :, 2].astype(int) - target[2]) <= tol))


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("png")
    ap.add_argument("--crop", default=None, help="x,y,w,h")
    ap.add_argument("--tol", type=int, default=10)
    ap.add_argument("--kingdom", nargs="*", default=[], help="RRGGBB")
    ap.add_argument("--json", action="store_true")
    args = ap.parse_args(argv)

    img = Image.open(args.png).convert("RGB")
    if args.crop:
        img = img.crop(parse_crop(args.crop, img.size))
    rgb = np.asarray(img, dtype=np.uint8)
    hpix = rgb.shape[0] * rgb.shape[1]

    out: dict[str, object] = {
        "file": args.png,
        "size": [int(rgb.shape[1]), int(rgb.shape[0])],
        "pixels": int(hpix),
    }

    r = rgb[:, :, 0].astype(int)
    g = rgb[:, :, 1].astype(int)
    b = rgb[:, :, 2].astype(int)

    frontline = near(rgb, FRONTLINE, args.tol)
    # 血迹判据把战线红也算在内（它同样是高饱和红），统计时把战线像素扣掉。
    blood = ((r >= 80) & (r - g >= 35) & (r - b >= 35) & (g <= 120)) & ~frontline
    flame = near(rgb, FLAME, 30) | near(rgb, FLAME_HOT, 30)

    out["frontline"] = {"count": int(frontline.sum()), "bbox": bbox(frontline)}
    out["blood"] = {"count": int(blood.sum()), "bbox": bbox(blood)}
    out["flame"] = {"count": int(flame.sum()), "bbox": bbox(flame)}

    for spec in args.kingdom:
        spec = spec.lstrip("#")
        target = (int(spec[0:2], 16), int(spec[2:4], 16), int(spec[4:6], 16))
        mask = near(rgb, target, max(args.tol, 12))
        out[f"kingdom_{spec.upper()}"] = {"count": int(mask.sum()), "bbox": bbox(mask)}

    if args.json:
        print(json.dumps(out, ensure_ascii=False, indent=2))
    else:
        print(f"file={args.png} size={rgb.shape[1]}x{rgb.shape[0]} pixels={hpix}")
        for key in ("frontline", "blood", "flame"):
            v = out[key]
            print(f"{key:10s} count={v['count']:7d} bbox={v['bbox']}")
        for spec in args.kingdom:
            key = f"kingdom_{spec.lstrip('#').upper()}"
            v = out[key]
            print(f"{key:18s} count={v['count']:7d} bbox={v['bbox']}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
