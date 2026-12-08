#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""按字行自动量文字：把一块区域里的墨迹切成「行」，逐行报字高、笔画游程、字距。

为什么要这个工具：手工框 region 总会带进牌面描边/头像/图标，读数没意义。
这里先按连通块剔除「贴满整块」的大连通块（牌面白描边、胶囊边），
再把剩下的字形块按 y 聚成文本行，逐行统计。G240/G241 都用它出数。

用法：
    python tools/g240_text_lines.py --shot x.png --region 名字=x,y,w,h [--thr 200] [--json f]

输出每行：y0..y1（设备像素）、字高、亮像素、笔画游程众数与直方图、
字形块左边界相邻间距（字距），以及「是否贴区域边界」（G241 截断判据）。
"""
import argparse
import json
import sys
from collections import Counter

import numpy as np
from PIL import Image
from scipy import ndimage

try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass


def load_lum(path):
    return np.asarray(Image.open(path).convert("RGB")).astype(np.int32).max(axis=2)


def runs(mask, axis):
    hist = Counter()
    seq = mask if axis == 1 else mask.T
    for line in seq:
        n = len(line)
        i = 0
        while i < n:
            if line[i]:
                j = i
                while j < n and line[j]:
                    j += 1
                hist[j - i] += 1
                i = j
            else:
                i += 1
    return hist


def text_lines(mask):
    """剔除大块（牌面描边），把字形按 y 聚行。"""
    h, w = mask.shape
    lab, n = ndimage.label(mask, structure=np.ones((3, 3), bool))
    keep = np.zeros_like(mask)
    dropped = 0
    for idx, sl in enumerate(ndimage.find_objects(lab), start=1):
        if sl is None:
            continue
        bh = sl[0].stop - sl[0].start
        bw = sl[1].stop - sl[1].start
        if bh >= 0.55 * h and bw >= 0.55 * w:      # 牌面描边整圈
            dropped += 1
            continue
        if bh >= 0.9 * h or bw >= 0.95 * w:        # 贯穿整块的长条（胶囊边/分隔线）
            dropped += 1
            continue
        comp = lab[sl] == idx
        keep[sl] |= comp
    rows = np.where(keep.any(axis=1))[0]
    lines = []
    if len(rows) == 0:
        return lines, dropped
    start = rows[0]
    prev = rows[0]
    for r in rows[1:]:
        if r - prev > 1:                            # 空行断开
            lines.append((start, prev))
            start = r
        prev = r
    lines.append((start, prev))
    out = []
    for y0, y1 in lines:
        band = keep[y0:y1 + 1]
        if band.sum() < 20:
            continue
        cols = np.where(band.any(axis=0))[0]
        colmask = band.any(axis=0)
        # 字形块：列方向连续段
        blocks = []
        i = 0
        while i < len(colmask):
            if colmask[i]:
                j = i
                while j < len(colmask) and colmask[j]:
                    j += 1
                blocks.append((i, j - i))
                i = j
            else:
                i += 1
        starts = [b[0] for b in blocks]
        pitch = [starts[i + 1] - starts[i] for i in range(len(starts) - 1)]
        rh, rv = runs(band, 1), runs(band, 0)
        hist = rh + rv
        out.append({
            "y0": int(y0), "y1": int(y1), "height": int(y1 - y0 + 1),
            "x0": int(cols[0]), "x1": int(cols[-1]),
            "ink": int(band.sum()),
            "stroke_mode": hist.most_common(1)[0][0] if hist else 0,
            "runs_h": dict(sorted(rh.items())),
            "runs_v": dict(sorted(rv.items())),
            "block_pitch": pitch,
        })
    return out, dropped


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--shot", required=True)
    ap.add_argument("--region", action="append", required=True)
    ap.add_argument("--thr", type=int, default=200)
    ap.add_argument("--json")
    args = ap.parse_args()

    lum = load_lum(args.shot)
    H, W = lum.shape
    report = {"shot": args.shot, "thr": args.thr, "regions": {}}
    for spec in args.region:
        name, _, box = spec.partition("=")
        x, y, w, h = (int(v) for v in box.split(","))
        x0, y0 = max(0, x), max(0, y)
        x1, y1 = min(W, x + w), min(H, y + h)
        mask = lum[y0:y1, x0:x1] >= args.thr
        lines, dropped = text_lines(mask)
        print("== %s 区域(%d,%d,%d,%d) 阈值%d 剔除大块%d" % (name, x0, y0, x1 - x0, y1 - y0, args.thr, dropped))
        entries = []
        for ln in lines:
            gy0, gy1 = y0 + ln["y0"], y0 + ln["y1"]
            gx0, gx1 = x0 + ln["x0"], x0 + ln["x1"]
            print("   行 y=%d..%d 高=%d x=%d..%d 亮像素=%d 笔画众数=%d"
                  % (gy0, gy1, ln["height"], gx0, gx1, ln["ink"], ln["stroke_mode"]))
            print("      横向游程=%s" % ln["runs_h"])
            print("      纵向游程=%s" % ln["runs_v"])
            print("      字形块间距=%s" % ln["block_pitch"][:12])
            ln["abs"] = {"y0": gy0, "y1": gy1, "x0": gx0, "x1": gx1}
            entries.append(ln)
        report["regions"][name] = entries

    if args.json:
        with open(args.json, "w", encoding="utf-8") as f:
            json.dump(report, f, ensure_ascii=False, indent=2)
        print("读数写入 %s" % args.json)


if __name__ == "__main__":
    main()
