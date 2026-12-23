#!/usr/bin/env python3
"""Item 537 地形语义门禁：从近景透视帧的像素亮度结构判断「分级台地」是否存在。

判据（全部满足才 exit 0，不学 g167 的「只出数字」宽松约定）：
1. 天空掩膜（蓝通道显著主导）剔除后，地面像素占比足够（帧里确实有地形）；
2. 地面亮度直方图显著峰数 >= 3（每级台地一个受光台阶）；
3. 地面亮度标准差 >= 阈值（平操场单峰窄分布，台地明暗分层拉宽分布）；
4. 行均值（平滑后）自下而上出现 >= 2 次台阶跳变（分层结构）。
"""
import argparse
import json
import sys
import numpy as np
from PIL import Image

BIN_WIDTH = 8
MIN_PEAK_FRAC = 0.05
MIN_PEAKS = 3
MIN_GROUND_FRAC = 0.30
MIN_STD = 30.0
MIN_ROW_STEPS = 2
SKY_B_MARGIN_R = 10
SKY_B_MARGIN_G = 8
ROW_SMOOTH = 5
ROW_STEP_MIN = 6.0

def load(path):
    img = Image.open(path).convert("RGB")
    arr = np.asarray(img, dtype=np.int32)
    r = arr[..., 0]
    g = arr[..., 1]
    b = arr[..., 2]
    lum = 0.299 * r + 0.587 * g + 0.114 * b
    sky = (b > r + SKY_B_MARGIN_R) & (b > g + SKY_B_MARGIN_G)
    return lum, ~sky

def count_peaks(vals):
    if vals.size == 0:
        return 0, []
    hist, edges = np.histogram(vals, bins=np.arange(0, 256 + BIN_WIDTH, BIN_WIDTH))
    frac = hist / vals.size
    peaks = []
    for i in range(len(hist)):
        left = frac[i - 1] if i > 0 else 0.0
        right = frac[i + 1] if i < len(hist) - 1 else 0.0
        if frac[i] >= MIN_PEAK_FRAC and frac[i] >= left and frac[i] >= right:
            peaks.append([int(edges[i]), int(edges[i] + BIN_WIDTH), round(float(frac[i]), 3)])
    return len(peaks), peaks

def count_row_steps(lum, ground):
    n = lum.shape[0]
    row_mean = np.full(n, np.nan)
    for y in range(n):
        gy = lum[y][ground[y]]
        if gy.size:
            row_mean[y] = float(gy.mean())
    valid = ~np.isnan(row_mean)
    if valid.sum() < ROW_SMOOTH * 2:
        return 0
    prof = row_mean[valid]
    kernel = np.ones(ROW_SMOOTH) / ROW_SMOOTH
    sm = np.convolve(prof, kernel, mode='same')
    diff = np.diff(sm)
    steps = 0
    prev_sign = 0
    for d in diff:
        if abs(d) < ROW_STEP_MIN:
            continue
        sign = 1 if d > 0 else -1
        if prev_sign != 0 and sign != prev_sign:
            steps += 1
        prev_sign = sign
    return steps

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--png", required=True)
    ap.add_argument("--out", default="")
    args = ap.parse_args()
    lum, ground = load(args.png)
    h, w = lum.shape
    total = h * w
    gfrac = float(ground.sum()) / total
    gl = lum[ground]
    mean = float(gl.mean()) if gl.size else 0.0
    std = float(gl.std()) if gl.size else 0.0
    peaks, peak_list = count_peaks(gl)
    steps = count_row_steps(lum, ground)
    metrics = {
        "png": args.png,
        "size": [w, h],
        "ground_frac": round(gfrac, 4),
        "ground_mean": round(mean, 2),
        "ground_std": round(std, 2),
        "peaks_sig": peaks,
        "peaks": peak_list,
        "row_steps": steps,
    }
    checks = [
        ("ground_frac>=%.2f" % MIN_GROUND_FRAC, gfrac >= MIN_GROUND_FRAC),
        ("peaks_sig>=%d" % MIN_PEAKS, peaks >= MIN_PEAKS),
        ("ground_std>=%.1f" % MIN_STD, std >= MIN_STD),
        ("row_steps>=%d" % MIN_ROW_STEPS, steps >= MIN_ROW_STEPS),
    ]
    print(json.dumps(metrics, ensure_ascii=False))
    for name, ok in checks:
        print("%s: %s" % (name, "PASS" if ok else "FAIL"))
    ok_all = all(ok for _, ok in checks)
    print("TERRAIN_GATE=%s" % ("PASS" if ok_all else "FAIL"))
    if args.out:
        with open(args.out, 'w', encoding='utf-8') as f:
            json.dump(metrics, f, ensure_ascii=False, indent=2)
    return 0 if ok_all else 1

if __name__ == "__main__":
    sys.exit(main())