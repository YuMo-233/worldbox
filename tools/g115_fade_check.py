#!/usr/bin/env python3
"""G115 中心渐变门禁的像素判读：给一串过渡期间的连拍帧，量「中间/四角」分别更像旧画面还是新画面。

    python tools/g115_fade_check.py --old pre.png --new post.png frame-2.png frame-3.png ...

口径：
- 参考帧 `--old` = 过渡开始前的旧画面，`--new` = 过渡结束、画面稳定后的新画面。
- 区域：中心块（默认宽 32%、高 28%）与四角块（默认 18% × 18%）。
- 指标：区域内每像素 RGB 三通道绝对差的平均值（0~255）。数值越小越像该参考帧。

判定（中心先揭、四角后揭 = ADR 0017 的中心渐变）：
- `中间态`：中心已经更像新画面，同时四角还更像旧画面；
- `全旧` / `全新`：整块都贴着一头；
- `其它`：两不像（比如加载画面），需要人看截图。

只做算术，不生成图片，也不改任何输入文件。
"""
import argparse

import numpy as np
from PIL import Image

CENTER_W = 0.32
CENTER_H = 0.28
CORNER_W = 0.18
CORNER_H = 0.18


def load(path):
    img = Image.open(path).convert("RGB")
    return np.asarray(img, dtype=np.int16)


def region_masks(h, w):
    """返回 (中心块, 四角块) 两个布尔掩码。"""
    center = np.zeros((h, w), dtype=bool)
    cw = int(w * CENTER_W) // 2
    ch = int(h * CENTER_H) // 2
    center[h // 2 - ch:h // 2 + ch, w // 2 - cw:w // 2 + cw] = True

    corners = np.zeros((h, w), dtype=bool)
    kw = int(w * CORNER_W)
    kh = int(h * CORNER_H)
    for ys in (slice(0, kh), slice(h - kh, h)):
        for xs in (slice(0, kw), slice(w - kw, w)):
            corners[ys, xs] = True
    return center, corners


def mean_abs_diff(a, b, mask):
    d = np.abs(a - b).mean(axis=2)  # (h, w)
    return float(d[mask].mean())


def verdict(center_old, center_new, corner_old, corner_new, center_scale, corner_scale):
    """中心已经贴住新画面、同时四角还明显不是新画面 = 中间态。

    用 old/new 两帧在该区域自身的差（scale）做归一，避免阈值跟场景差多少挂钩：
    - 中心：`|frame-new| < 0.25×scale` 视为「已经是新画面」；
    - 四角：`|frame-new| >= 0.35×scale` 视为「还不是新画面」（四角旧帧以 alpha=(1-p) 淡出，
      进度 p 越大越淡；p 超过约 0.65 之后四角已经淡到看不出来，就不再算中间态）。
    """
    center_is_new = center_scale > 4.0 and center_new < 0.25 * center_scale
    corner_not_new = corner_scale > 4.0 and corner_new >= 0.35 * corner_scale
    if center_is_new and corner_not_new:
        return "中间态"
    if center_old < 12.0 and corner_old < 12.0:
        return "全旧"
    if center_new < 12.0 and corner_new < 12.0:
        return "全新"
    return "其它"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--old", required=True, help="过渡前那一帧")
    ap.add_argument("--new", required=True, help="过渡结束后稳定那一帧")
    ap.add_argument("frames", nargs="+", help="待判读的连拍帧")
    args = ap.parse_args()

    old = load(args.old)
    new = load(args.new)
    h, w = old.shape[:2]
    if new.shape[:2] != (h, w):
        print(f"!! 参考帧尺寸不一致 old={w}x{h} new={new.shape[1]}x{new.shape[0]}，按左上角裁剪")
        h = min(h, new.shape[0])
        w = min(w, new.shape[1])
        old = old[:h, :w]
        new = new[:h, :w]
    center, corners = region_masks(h, w)
    everything = np.ones((h, w), dtype=bool)
    center_scale = mean_abs_diff(old, new, center)
    corner_scale = mean_abs_diff(old, new, corners)
    print(f"参考帧 {w}x{h}  中心块={int(center.sum())}px  四角块={int(corners.sum())}px")
    print(f"整图 |old-new| 平均 {mean_abs_diff(old, new, everything):.1f}"
          f"  （中心块 {center_scale:.1f} / 四角块 {corner_scale:.1f}）")
    print("frame                                  中心@旧  中心@新   四角@旧  四角@新  判定")
    for path in args.frames:
        frame = load(path)
        if frame.shape[:2] != (h, w):
            print(f"  {path:36s} 尺寸不符 {frame.shape[1]}x{frame.shape[0]}，跳过")
            continue
        co = mean_abs_diff(frame, old, center)
        cn = mean_abs_diff(frame, new, center)
        ko = mean_abs_diff(frame, old, corners)
        kn = mean_abs_diff(frame, new, corners)
        print(f"  {path:36s} {co:7.1f} {cn:8.1f} {ko:8.1f} {kn:8.1f}"
              f"  {verdict(co, cn, ko, kn, center_scale, corner_scale)}")


if __name__ == "__main__":
    main()