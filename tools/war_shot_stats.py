#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Item 104 战争可视化截图取证：战斗前后两帧做差，数差异里的战争像素（G168–G172）。

用法：
    python tools/war_shot_stats.py --before A.png --after B.png
                                  [--diff N] [--crop x,y,w,h]
                                  [--color NAME=RRGGBB ...] [--json]

为什么改成差分量法：
  1) 血迹 / 火焰的 alpha 起手只有 220（WarArtGeometry.blood 里 220 * life），
     永远跟地形混合，屏幕上根本不存在裸的 0x8E1414 / 0xFFA000，
     以前按精确色值数必然为 0，量出来的「有没有画」全是假的。
  2) 静态 HUD 元素会被当成线索：实测 x=48..51, y=228..239 那块 (160,4,30) 红
     四张图一模一样，单图计数分不清「画上去的」和「本来就在那儿的」。
  所以先在两张同机位截图之间求逐像素差，只把「真的变了」的像素拿出来，
  再在差异像素里按混合后的色带分类：色带为 0 才叫没画。

分类口径（只看差异像素）：
  diff        任一通道差 > --diff（默认 12）的像素总数；这是分母。
  blood       血迹：R-G>55 & R>90 & B<75 & G<85。
  flame       破城火焰：R>=150 & R-B>=95 & B<120 & G>=95。
  flame_hot   火焰黄心：R>=185 & G>=130 & R-B>=80 & B<130。
  --color     额外色带 NAME=RRGGBB：在差异像素里按 RGB 容差数（战线红这类
              alpha=1 的实色用它；不传就不算）。

脚本只打印读数，不看图、不保存中间产物。
"""
from __future__ import annotations

import argparse
import json
import sys

import numpy as np
from PIL import Image

# 三个混合色带（都在 uint8 转出来的 int 数组上判，避免无符号减法下溢）
# 火焰两档按实测混色定：FLAME_COLOR_ARGB=0xFFFFA000 经 alpha=220×life 与地形混合后，
# 屏幕上的火焰竖条实测 [196,151,90]、横条 [176,134,19] —— b 通道被地形抬到 90 上下，
# 旧口径 b<80 一片都数不到（G170 曾因此假绿为 0）。hot 档同理会掉到 g≈130~151。
BANDS = {
    "blood": lambda r, g, b: (r - g > 55) & (r > 90) & (b < 75) & (g < 85),
    "flame": lambda r, g, b: (r >= 150) & ((r - b) >= 95) & (b < 120) & (g >= 95),
    "flame_hot": lambda r, g, b: (r >= 185) & (g >= 130) & ((r - b) >= 80) & (b < 130),
}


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


def load(path: str) -> np.ndarray:
    return np.asarray(Image.open(path).convert("RGB"), dtype=np.uint8)


def near(rgb: np.ndarray, target: tuple[int, int, int], tol: int) -> np.ndarray:
    # 每段比较都要自己带括号：`&` 的优先级比 `<=` 高，漏了括号就会变成
    # `abs(...) <= (tol & abs(...) <= ...)`，报 "truth value of an array is ambiguous"。
    return ((np.abs(rgb[:, :, 0].astype(int) - target[0]) <= tol)
            & (np.abs(rgb[:, :, 1].astype(int) - target[1]) <= tol)
            & (np.abs(rgb[:, :, 2].astype(int) - target[2]) <= tol))


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser(description="战斗前后两帧差分，数差异里的血迹 / 火焰像素")
    ap.add_argument("--before", required=True, help="战斗前同机位截图")
    ap.add_argument("--after", required=True, help="战斗后同机位截图")
    ap.add_argument("--diff", type=int, default=12, help="任一通道差超过它才算差异像素（默认 12）")
    ap.add_argument("--crop", default=None, help="x,y,w,h，两张图同时裁同一块")
    ap.add_argument("--color", nargs="*", default=[], help="额外色带 NAME=RRGGBB，只数差异像素里的")
    ap.add_argument("--json", action="store_true")
    args = ap.parse_args(argv)

    before = load(args.before)
    after = load(args.after)
    if before.shape != after.shape:
        raise SystemExit(f"两张图尺寸不一致：{args.before} {before.shape[1]}x{before.shape[0]}"
                         f" vs {args.after} {after.shape[1]}x{after.shape[0]}；同机位重拍")
    if args.crop:
        x, y, w, h = parse_crop(args.crop, (after.shape[1], after.shape[0]))
        before = before[y:y + h, x:x + w]
        after = after[y:y + h, x:x + w]

    b = before.astype(int)
    a = after.astype(int)
    delta = np.abs(a - b)
    diff = (delta[:, :, 0] > args.diff) | (delta[:, :, 1] > args.diff) | (delta[:, :, 2] > args.diff)

    hpix = int(after.shape[0] * after.shape[1])
    diff_count = int(diff.sum())

    r = a[:, :, 0]
    g = a[:, :, 1]
    bl = a[:, :, 2]

    out: dict[str, object] = {
        "before": args.before,
        "after": args.after,
        "size": [int(after.shape[1]), int(after.shape[0])],
        "pixels": hpix,
        "diffThreshold": args.diff,
        "diff": {"count": diff_count, "bbox": bbox(diff)},
    }
    for name, band in BANDS.items():
        mask = band(r, g, bl) & diff
        out[name] = {"count": int(mask.sum()), "bbox": bbox(mask)}

    for spec in args.color:
        if "=" not in spec:
            raise SystemExit(f"--color {spec} 要写成 NAME=RRGGBB")
        name, hex_text = spec.split("=", 1)
        hex_text = hex_text.lstrip("#")
        target = (int(hex_text[0:2], 16), int(hex_text[2:4], 16), int(hex_text[4:6], 16))
        mask = near(after, target, 12) & diff
        out[f"color_{name}"] = {"count": int(mask.sum()), "bbox": bbox(mask)}

    if args.json:
        print(json.dumps(out, ensure_ascii=False, indent=2))
        return 0

    print(f"before={args.before}")
    print(f"after ={args.after}")
    print(f"size={after.shape[1]}x{after.shape[0]} pixels={hpix} diff_threshold={args.diff}")
    print(f"{'diff':10s} count={diff_count:7d} bbox={bbox(diff)}   <- 差异像素总数（分母）")
    for name in BANDS:
        v = out[name]
        print(f"{name:10s} count={v['count']:7d} bbox={v['bbox']}")
    for spec in args.color:
        key = f"color_{spec.split('=', 1)[0]}"
        v = out[key]
        print(f"{key:10s} count={v['count']:7d} bbox={v['bbox']}   (差异像素里的实色)")
    if diff_count == 0:
        print("判读：两帧完全一致 —— 要么同机位什么都没画（这一类没画上去），要么根本没触发")
        return 0
    empty = [name for name in BANDS if out[name]["count"] == 0]
    if not empty:
        print("判读：三种色带在差异里都有像素，血迹 / 火焰都画上去了")
    else:
        print(f"判读：差异里 {' / '.join(empty)} 为 0 —— 这几类没有画进画面")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
