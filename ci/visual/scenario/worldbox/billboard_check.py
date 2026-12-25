#!/usr/bin/env python3
"""Item 548 billboard 专项判据：一对照（在 / 不在）+ 一张 emoji 源图，判三件事。

郁酱实测反馈：画面里出现紫色马赛克（紫黑棋盘）——Minecraft 缺贴图的经典症状。
所以前两判据专门把「贴图没加载」单独判出来，其余判据把「画出来的是不是那张 emoji」钉死。

1. 紫黑棋盘：掩膜区里「高 R 高 B 低 G」像素占比。贴图没随 jar 打包 / ResourceLocation
   指错时，MC 渲染成紫黑棋盘，这个占比接近 1；三张源图实测都 <= 0.001。
2. 画出来的就是那张 emoji：掩膜区均值 RGB 与源图不透明像素均值 RGB 的欧氏距离。
   用欧氏距离而不是色相 / 饱和度，是因为鼠的灰蓝饱和度很低，色相判据会误杀。
3. 形状就是那个字形：掩膜 bbox 宽高比与源图不透明像素 bbox 宽高比的相对差。
   billboard 永远正对相机、投影等比，宽高比必须跟字形对得上（3D 模型侧看必然变）。

用法：billboard_check.py <on.png> <off.png> <ref.png> [--thr 25] [--mag-max 0.02]
                      [--color-max 45] [--aspect-max 0.30]
退出码 0 = 全绿；1 = 红（原因会打印出来）。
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
    args = ap.parse_args(argv)

    args.window = tuple(float(v) for v in args.window.split(","))
    if len(args.window) != 4:
        print("RED --window 要四个数：x0,x1,y0,y1")
        return 1

    ref = glyph_stats(load_rgba(args.ref))
    if ref is None:
        print("RED 源图全透明，判据无从谈起：" + args.ref)
        return 1

    a = load_rgb(args.on)
    b = load_rgb(args.off)
    if a.shape != b.shape:
        print("RED 在 / 不在两张图尺寸不一致")
        return 1
    full = np.abs(a - b).max(axis=2) > args.thr
    # 只看中央框：与 creatures-all-gate.sh 的 MASK_WIN 同一口径。全画面差分里混着别的
    # 生物挪位与云动，噪声会把均值、宽高比、紫黑占比全带歪（旧门禁实测信噪比只有 1.4 倍）。
    h_full, w_full = full.shape
    x0, x1 = int(w_full * args.window[0]), int(w_full * args.window[1])
    y0, y1 = int(h_full * args.window[2]), int(h_full * args.window[3])
    mask = np.zeros_like(full)
    mask[y0:y1, x0:x1] = full[y0:y1, x0:x1]
    total = int(mask.sum())
    if total < 64:
        print("RED 掩膜只有 %d 像素，量不出颜色" % total)
        return 1
    px = a[mask]
    mean = px.mean(axis=0)
    mag = float(is_purple(px).mean())
    ys, xs = np.nonzero(mask)
    w = int(xs.max() - xs.min() + 1)
    h = int(ys.max() - ys.min() + 1)
    aspect = float(w) / float(h)
    dist = float(np.linalg.norm(mean - np.asarray(ref["mean"])))
    aspect_err = abs(aspect - ref["aspect"]) / max(ref["aspect"], 1e-6)

    print("mask=%d mean=(%.1f,%.1f,%.1f) ref_mean=(%.1f,%.1f,%.1f) color_dist=%.1f(<=%.1f) "
          "magenta=%.4f(<=%.3f) bbox=%dx%d aspect=%.3f ref_aspect=%.3f aspect_err=%.3f(<=%.2f)"
          % (total, mean[0], mean[1], mean[2], ref["mean"][0], ref["mean"][1], ref["mean"][2],
             dist, args.color_max, mag, args.mag_max, w, h, aspect, ref["aspect"], aspect_err,
             args.aspect_max))

    reasons = []
    if mag > args.mag_max:
        reasons.append("紫黑棋盘：掩膜区 %.1f%% 是紫黑，贴图没加载" % (100.0 * mag))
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
