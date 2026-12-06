#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""G210-7：居民三档截图的像素量尺（只看数字，不肉眼看图）。

做法：同一机位拍两张 —— `/worldbox view residents off` 与 `on`。
两张的差分像素就是「人画出来的那些像素」，与地形/精灵/云完全无关。
对差分掩码做连通域标号，按连通域的包围盒高度判断：

  near：至少一个连通域高 ≥ 24 px（人物高 ≥ 24 px）
  mid ：连通域高度落在 6..24 px，且至少 3 个
  far ：差分像素占比 < 0.01%（普通居民在俯瞰段不画）

用法：
  python tools/g210_residents_measure.py near docs/debug_shots/residents/res-near-off.png docs/debug_shots/residents/res-near-on.png
  python tools/g210_residents_measure.py mid  <off> <on>
  python tools/g210_residents_measure.py far  <off> <on>
不给参数时把 docs/debug_shots/residents/ 下三对全量一遍。
"""
import os
import sys

import numpy as np
from PIL import Image
from scipy import ndimage

SHOTS = os.path.join("docs", "debug_shots", "residents")
PAIRS = [("near", 24.0), ("mid", 6.0), ("far", 0.0)]
DIFF_THRESHOLD = 8      # 单通道差 > 8 才算「有人」
MIN_AREA = 6            # 噪点过滤：小于 6 像素的连通域当抖动


def load(path):
    im = Image.open(path).convert("RGB")
    return np.asarray(im, dtype=np.int16), im.size


def measure(off_path, on_path):
    a, size = load(off_path)
    b, size_b = load(on_path)
    if size != size_b:
        raise SystemExit("尺寸不一致: %s %s vs %s %s" % (off_path, size, on_path, size_b))
    diff = np.abs(a - b).max(axis=2)
    mask = diff > DIFF_THRESHOLD
    total = mask.size
    labeled, count = ndimage.label(mask, structure=np.ones((3, 3), dtype=int))
    blobs = []
    for index in range(1, count + 1):
        rows, cols = np.where(labeled == index)
        area = rows.size
        if area < MIN_AREA:
            continue
        height = int(rows.max() - rows.min() + 1)
        width = int(cols.max() - cols.min() + 1)
        blobs.append({
            "area": int(area),
            "h": height,
            "w": width,
            "x": int(cols.min()),
            "y": int(rows.min()),
        })
    blobs.sort(key=lambda blob: (-blob["h"], -blob["area"]))
    return {
        "size": size,
        "diff_pixels": int(mask.sum()),
        "diff_ratio": float(mask.sum()) / float(total),
        "blobs": blobs,
    }


def verdict(kind, result):
    blobs = result["blobs"]
    tallest = blobs[0]["h"] if blobs else 0
    if kind == "near":
        ok = tallest >= 24
        rule = "最高连通域 %d px ≥ 24 px" % tallest
    elif kind == "mid":
        mids = [blob for blob in blobs if 6 <= blob["h"] < 24]
        ok = len(mids) >= 3
        rule = "6..24 px 的连通域 %d 个（要求 ≥3）" % len(mids)
    else:
        ok = result["diff_ratio"] < 0.0001
        rule = "差分占比 %.5f%%（要求 <0.01%%）" % (result["diff_ratio"] * 100.0)
    return ok, rule


def report(kind, off_path, on_path):
    result = measure(off_path, on_path)
    ok, rule = verdict(kind, result)
    print("== %s ==" % kind)
    print("  off=%s" % off_path)
    print("  on =%s" % on_path)
    print("  尺寸=%dx%d 差分像素=%d(%.4f%%) 连通域=%d（≥%d px）"
          % (result["size"][0], result["size"][1], result["diff_pixels"],
             result["diff_ratio"] * 100.0, len(result["blobs"]), MIN_AREA))
    for blob in result["blobs"][:8]:
        print("    blob h=%d w=%d area=%d at (%d,%d)"
              % (blob["h"], blob["w"], blob["area"], blob["x"], blob["y"]))
    print("  判定：%s → %s" % (rule, "PASS" if ok else "FAIL"))
    return ok


def main(argv):
    if len(argv) == 3:
        kind, off_path, on_path = argv
        return 0 if report(kind, off_path, on_path) else 1
    if len(argv) != 1:
        raise SystemExit(__doc__)
    failed = []
    for kind, _ in PAIRS:
        off_path = os.path.join(SHOTS, "res-%s-off.png" % kind)
        on_path = os.path.join(SHOTS, "res-%s-on.png" % kind)
        if not (os.path.exists(off_path) and os.path.exists(on_path)):
            print("跳过 %s：缺 %s 或 %s" % (kind, off_path, on_path))
            failed.append(kind)
            continue
        if not report(kind, off_path, on_path):
            failed.append(kind)
    print("总结：%s" % ("全部 PASS" if not failed else "FAIL -> " + ",".join(failed)))
    return 0 if not failed else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
