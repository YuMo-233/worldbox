#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""G210-7：居民三档截图的像素量尺（只看数字，不肉眼看图）。

near / mid 在同一机位对比 `/worldbox view residents off` 与 `on`，
对差分掩码做连通域标号，按连通域的包围盒高度判断：

  near：至少一个连通域高 ≥ 24 px（人物高 ≥ 24 px）
  mid ：连通域高度落在 6..24 px，且至少 3 个
  far ：最后一组居民计数满足 近景=0、纸片=0、跳过=活跃，且
        off/on 差分占比 ≤ 同机位 off/off2 噪声基线 × 1.15

far 的三张图必须按 off → on → off2 背靠背拍摄，相机保持不动。
缺噪声基线图或计数日志会直接失败，不退回旧的固定阈值。

用法：
  python tools/g210_residents_measure.py near docs/debug_shots/residents/res-near-off.png docs/debug_shots/residents/res-near-on.png
  python tools/g210_residents_measure.py mid  <off> <on>
  python tools/g210_residents_measure.py far  <off> <on> [--noise <off2>] [--log <latest.log>]
不给位置参数时把 docs/debug_shots/residents/ 下三对全量一遍；
可用 --shots 指定截图目录，--log 指定居民计数日志。
"""
import argparse
import os
import re
import sys

import numpy as np
from PIL import Image
from scipy import ndimage

SHOTS = os.path.join("docs", "debug_shots", "residents")
LOG = os.path.join("run", "logs", "latest.log")
PAIRS = [("near", 24.0), ("mid", 6.0), ("far", 0.0)]
DIFF_THRESHOLD = 8      # 单通道差 > 8 才算「有人」
MIN_AREA = 6            # 噪点过滤：小于 6 像素的连通域当抖动
FAR_NOISE_TOLERANCE = 1.15
RESIDENT_RE = re.compile(r"居民\s+活跃=(\d+)\s+近景=(\d+)\s+纸片=(\d+)\s+跳过=(\d+)")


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
        raise ValueError("far 档必须同时提供噪声基线与居民计数")
    return ok, rule


def resident_counts(log_path):
    if not os.path.exists(log_path):
        raise SystemExit("缺居民计数日志 %s，无法按新口径判定 far 档" % log_path)
    with open(log_path, "rb") as handle:
        raw = handle.read()
    for encoding in ("utf-8", "gb18030"):
        text = raw.decode(encoding, errors="replace")
        matches = RESIDENT_RE.findall(text)
        if matches:
            return tuple(int(value) for value in matches[-1])
    raise SystemExit(
        "居民计数日志 %s 里没有「居民 活跃=A 近景=B 纸片=C 跳过=D」，无法按新口径判定 far 档"
        % log_path
    )


def print_measurement(result):
    print("  尺寸=%dx%d 差分像素=%d(%.4f%%) 连通域=%d（≥%d px）"
          % (result["size"][0], result["size"][1], result["diff_pixels"],
             result["diff_ratio"] * 100.0, len(result["blobs"]), MIN_AREA))
    for blob in result["blobs"][:8]:
        print("    blob h=%d w=%d area=%d at (%d,%d)"
              % (blob["h"], blob["w"], blob["area"], blob["x"], blob["y"]))


def report_far(off_path, on_path, noise_path, log_path):
    if not os.path.exists(noise_path):
        raise SystemExit("缺噪声基线图 %s，无法按新口径判定 far 档" % noise_path)
    active, near, paper, skipped = resident_counts(log_path)
    signal = measure(off_path, on_path)
    noise = measure(off_path, noise_path)

    counts_ok = near == 0 and paper == 0 and skipped == active
    limit = noise["diff_ratio"] * FAR_NOISE_TOLERANCE
    diff_ok = signal["diff_ratio"] <= limit
    ok = counts_ok and diff_ok

    print("== far ==")
    print("  off=%s" % off_path)
    print("  on =%s" % on_path)
    print("  off2=%s" % noise_path)
    print("  log =%s" % log_path)
    print_measurement(signal)
    print("  计数：活跃=%d 近景=%d 纸片=%d 跳过=%d（要求 近景=0、纸片=0、跳过=活跃）→ %s"
          % (active, near, paper, skipped, "PASS" if counts_ok else "FAIL"))
    print("  噪声基线：差分像素=%d(%.4f%%)"
          % (noise["diff_pixels"], noise["diff_ratio"] * 100.0))
    print("  差分：信号=%.4f%% 噪声基线=%.4f%% 上限=%.4f%%（噪声×1.15）→ %s"
          % (signal["diff_ratio"] * 100.0, noise["diff_ratio"] * 100.0,
             limit * 100.0, "PASS" if diff_ok else "FAIL"))
    print("  判定：计数 %s，差分 %s → %s"
          % ("PASS" if counts_ok else "FAIL", "PASS" if diff_ok else "FAIL",
             "PASS" if ok else "FAIL"))
    return ok


def report(kind, off_path, on_path, noise_path=None, log_path=LOG):
    if kind == "far":
        if noise_path is None:
            noise_path = os.path.join(os.path.dirname(off_path), "res-far-off2.png")
        return report_far(off_path, on_path, noise_path, log_path)

    result = measure(off_path, on_path)
    ok, rule = verdict(kind, result)
    print("== %s ==" % kind)
    print("  off=%s" % off_path)
    print("  on =%s" % on_path)
    print_measurement(result)
    print("  判定：%s → %s" % (rule, "PASS" if ok else "FAIL"))
    return ok


def parse_args(argv):
    parser = argparse.ArgumentParser(
        description="G210-7 居民三档截图量尺；far 档另需噪声基线与居民计数日志。")
    parser.add_argument("--shots", default=SHOTS, help="默认模式的截图目录")
    parser.add_argument("--noise", help="far 档噪声基线图（默认取 off 同目录的 res-far-off2.png）")
    parser.add_argument("--log", default=LOG, help="居民计数日志（默认 run/logs/latest.log）")
    parser.add_argument("paths", nargs="*", help="可选：near|mid|far <off.png> <on.png>")
    args = parser.parse_args(argv)
    if args.paths:
        if len(args.paths) != 3 or args.paths[0] not in ("near", "mid", "far"):
            parser.error("位置参数必须是 near|mid|far <off.png> <on.png>")
    return args


def main(argv):
    args = parse_args(argv)
    if args.paths:
        kind, off_path, on_path = args.paths
        return 0 if report(kind, off_path, on_path, args.noise, args.log) else 1

    failed = []
    for kind, _ in PAIRS:
        off_path = os.path.join(args.shots, "res-%s-off.png" % kind)
        on_path = os.path.join(args.shots, "res-%s-on.png" % kind)
        if not (os.path.exists(off_path) and os.path.exists(on_path)):
            print("跳过 %s：缺 %s 或 %s" % (kind, off_path, on_path))
            failed.append(kind)
            continue
        if not report(kind, off_path, on_path, args.noise, args.log):
            failed.append(kind)
    print("总结：%s" % ("全部 PASS" if not failed else "FAIL -> " + ",".join(failed)))
    return 0 if not failed else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
