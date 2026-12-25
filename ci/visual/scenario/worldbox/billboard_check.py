#!/usr/bin/env python3
"""Item 548 billboard 专项判据：一对照（在 / 不在）+ 一张 emoji 源图，判三件事。

郁酱实测反馈：画面里出现紫色马赛克（紫黑棋盘）——Minecraft 缺贴图的经典症状。
所以第一判据专门把「贴图没加载」单独判出来，其余判据把「画出来的是不是那张 emoji」钉死。

第 2/3 判据必须抗场景污染：中央窗的差分掩膜里混着草地摇曳、云动、别的生物挪位
（第三轮 visual 实测：全窗均值被草地拉成偏绿，bbox 被噪声撑成全窗）。所以先在
差分掩膜里找「颜色贴着 emoji 源图的像素」，做 8x8 块密度过滤，取最大连通块（紧簇），
只在紧簇上量颜色和宽高比。sprite 本体是全亮渲染的 emoji，颜色必然贴近源图；
草地再绿也贴不上棕色蚱蜢的 RGB。紧簇比全窗小得多，但只要 sprite 在画面里，
它就是掩膜里最大的一块 emoji 色区域。

用法：billboard_check.py <on.png> <off.png> <ref.png> [--thr 25] [--mag-max 0.02]
                   [--color-max 45] [--aspect-max 0.30] [--color-near 100] [--min-px 128]
                    [--color-near 100] [--min-px 128] [--anchor u,v]
退出码 0 = 全绿；1 = 红（原因会打印出来）。

--anchor u,v：实体投影在屏幕上的归一化偏移（0 = 画面正中，口径与场景脚本的
creature_*_close_center 读数一致）。给了它，紧簇搜索窗就钉在实体投影附近
（横向 ±0.10 宽、纵向脚底向上 0.30 高到向下 0.05 高），把草地 / 泥土 / 游荡
生物的撞色干扰整个排除在外 —— 这是收紧，不是放宽。不给则退回 --window 全窗。
"""
import argparse
import sys

import numpy as np
from PIL import Image


def load_rgb(path):
    with Image.open(path) as im:
        return np.asarray(im.convert("RGB"), dtype=np.int16)


def load_rgba(path):
    with Image.open(path) as im:
        return np.asarray(im.convert("RGBA"), dtype=np.int16)


def is_purple(px):
    return (px[..., 0] > 200) & (px[..., 1] < 80) & (px[..., 2] > 200)


def glyph_stats(rgba):
    """源图不透明像素的均值 RGB 与字形 bbox 宽高比。"""
    opaque = rgba[..., 3] >= 128
    if not opaque.any():
        return None
    px = rgba[..., :3][opaque]
    ys, xs = np.nonzero(opaque)
    w = int(xs.max() - xs.min() + 1)
    h = int(ys.max() - ys.min() + 1)
    return {
        "mean": [float(v) for v in px.mean(axis=0)],
        "aspect": float(w) / float(h),
        "opaque_frac": float(opaque.mean()),
        "magenta_frac": float(is_purple(px).mean()),
        "w": w,
        "h": h,
    }


def largest_cluster(mask, block=8):
    """8x8 块密度过滤 + 最大连通块（4 邻接 BFS），返回同尺寸的紧簇掩膜。"""
    h, w = mask.shape
    gh, gw = h // block, w // block
    grid = mask[: gh * block, : gw * block].reshape(gh, block, gw, block).sum(axis=(1, 3)) >= 2
    seen = np.zeros_like(grid, dtype=bool)
    best = []
    for sy in range(gh):
        for sx in range(gw):
            if not grid[sy, sx] or seen[sy, sx]:
                continue
            stack = [(sy, sx)]
            seen[sy, sx] = True
            comp = []
            while stack:
                cy, cx = stack.pop()
                comp.append((cy, cx))
                for ny, nx in ((cy - 1, cx), (cy + 1, cx), (cy, cx - 1), (cy, cx + 1)):
                    if 0 <= ny < gh and 0 <= nx < gw and grid[ny, nx] and not seen[ny, nx]:
                        seen[ny, nx] = True
                        stack.append((ny, nx))
            if len(comp) > len(best):
                best = comp
    out = np.zeros_like(mask)
    if not best:
        return out
    keep = np.zeros((gh, gw), dtype=bool)
    for cy, cx in best:
        keep[cy, cx] = True
    ys, xs = np.nonzero(keep)
    y0, y1 = ys.min() * block, (ys.max() + 1) * block
    x0, x1 = xs.min() * block, (xs.max() + 1) * block
    out[y0:y1, x0:x1] = mask[y0:y1, x0:x1]
    return out


def main(argv):
    ap = argparse.ArgumentParser()
    ap.add_argument("on")
    ap.add_argument("off")
    ap.add_argument("ref")
    ap.add_argument("--thr", type=int, default=25)
    ap.add_argument("--window", type=str, default="0.15,0.80,0.15,0.85",
                    help="中央框 x0,x1,y0,y1（与 creatures-all-gate.sh 的 MASK_WIN 同口径）")
    ap.add_argument("--mag-max", type=float, default=0.02)
    ap.add_argument("--color-max", type=float, default=45.0)
    ap.add_argument("--aspect-max", type=float, default=0.30)
    ap.add_argument("--color-near", type=float, default=45.0,
                    help="像素 RGB 与 emoji 均值的欧氏距离上限，超出不算 sprite 本体")
    ap.add_argument("--min-px", type=int, default=150,
                    help="紧簇最少像素数，低于它判 sprite 没画出来")
    ap.add_argument("--anchor", type=str, default=None,
                     help="实体投影屏幕偏移 u,v（0=正中），用来把搜索窗钉在实体附近")
    args = ap.parse_args(argv)

    args.window = tuple(float(v) for v in args.window.split(","))
    if len(args.window) != 4:
        print("RED --window 要四个数：x0,x1,y0,y1")
        return 1

    ref = glyph_stats(load_rgba(args.ref))
    if ref is None:
        print("RED 源图全透明，判据无从谈起：" + args.ref)
        return 1
    ref_rgb = np.asarray(ref["mean"], dtype=np.float32)

    a = load_rgb(args.on)
    b = load_rgb(args.off)
    if a.shape != b.shape:
        print("RED 在 / 不在两张图尺寸不一致")
        return 1
    full = np.abs(a - b).max(axis=2) > args.thr
    # 只看中央框：与 creatures-all-gate.sh 的 MASK_WIN 同一口径。
    h_full, w_full = full.shape
    # 紧簇搜索窗：给了实体投影锚点就钉在它附近（收紧），否则退回中央全窗。
    if args.anchor is not None:
        au, av = (float(v) for v in args.anchor.split(","))
        ax = w_full / 2.0 + au * w_full
        ay = h_full / 2.0 + av * h_full
        x0 = int(max(0, ax - 0.10 * w_full)); x1 = int(min(w_full, ax + 0.10 * w_full))
        y0 = int(max(0, ay - 0.30 * h_full)); y1 = int(min(h_full, ay + 0.05 * h_full))
        win_desc = "anchor(%.0f,%.0f)->%d,%d,%d,%d" % (ax, ay, x0, x1, y0, y1)
    else:
        x0, x1 = int(w_full * args.window[0]), int(w_full * args.window[1])
        y0, y1 = int(h_full * args.window[2]), int(h_full * args.window[3])
        win_desc = "window"
    mask = np.zeros_like(full)
    mask[y0:y1, x0:x1] = full[y0:y1, x0:x1]
    total = int(mask.sum())
    if total < 64:
        print("RED 掩膜只有 %d 像素，量不出颜色" % total)
        return 1

    # 抗污染：只留「颜色贴着 emoji 源图」的像素，再做块过滤取最大紧簇。
    dist_px = np.linalg.norm(a.astype(np.float32) - ref_rgb, axis=2)
    near = dist_px < args.color_near
    tight = largest_cluster(mask & near)
    n = int(tight.sum())
    if n < args.min_px:
        print("RED emoji 色紧簇只有 %d 像素（需 >= %d），sprite 没画出来或被光照压黑"
              % (n, args.min_px))
        return 1

    px = a[tight]
    mean = px.mean(axis=0)
    mag = float(is_purple(px).mean())
    ys, xs = np.nonzero(tight)
    w = int(xs.max() - xs.min() + 1)
    h = int(ys.max() - ys.min() + 1)
    aspect = float(w) / float(h)
    dist = float(np.linalg.norm(mean.astype(np.float32) - ref_rgb))
    aspect_err = abs(aspect - ref["aspect"]) / max(ref["aspect"], 1e-6)

    print("tight=%d mask=%d mean=(%.1f,%.1f,%.1f) ref_mean=(%.1f,%.1f,%.1f) color_dist=%.1f(<=%.1f) "
          "magenta=%.4f(<=%.3f) bbox=%dx%d aspect=%.3f ref_aspect=%.3f aspect_err=%.3f(<=%.2f) win=%s"
          % (n, total, mean[0], mean[1], mean[2], ref["mean"][0], ref["mean"][1], ref["mean"][2],
             dist, args.color_max, mag, args.mag_max, w, h, aspect, ref["aspect"], aspect_err,
             args.aspect_max, win_desc))

    reasons = []
    if mag > args.mag_max:
        reasons.append("紫黑棋盘：紧簇里 %.1f%% 是紫黑，贴图没加载" % (100.0 * mag))
    if dist > args.color_max:
        reasons.append("颜色对不上那张 emoji：欧氏距离 %.1f > %.1f" % (dist, args.color_max))
    if aspect_err > args.aspect_max:
        reasons.append("形状对不上字形：宽高比 %.3f vs %.3f" % (aspect, ref["aspect"]))
    if reasons:
        print("RED " + "；".join(reasons))
        return 1
    print("GREEN billboard 三判据全过")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
