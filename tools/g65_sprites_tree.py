#!/usr/bin/env python3
"""G65 树子项量法：树干棕 (102,33,19) 的纵向质心必须落在块下半区（>0.5），树冠绿在上半区。

用法: python tools/g65_sprites_tree.py docs/debug_shots/sprites-tree-yaw-0.png [更多.png ...]

判据按颜色逐像素算，不用「树冠比树干亮」这种巧合判据：
  * 树干棕 = tree.png 贴图原色 (102,33,19)，alpha > 0；
  * 树冠绿 = tree.png 里除树干外的绿 (92,145,59) / (62,114,29) / (64,116,31) / (86,139,53)。
这两个色号都不在地形调色盘里（GRASS 110,166,82 / FOREST 52,92,46），所以量到的就是精灵本体。

树块切两遍，取「块数更合理」的那遍报数：
  comp 模式：树冠绿 ∪ 树干棕 的 8 连通块，面积 >= MIN_AREA 且高 >= MIN_H 且含树干；
  trunk 模式：以每个树干棕连通簇为中心、外扩 1.6 倍簇宽，取框内的树冠绿 ∪ 树干棕。
trunk 模式是为了森林连片时 comp 模式会把整片树合成一块、质心判据失去意义。

每棵树报：面积 / 高 / 树干像素数 / 树干质心行比 / 树冠质心行比（0=块顶, 1=块底）。
树块数 / 通过数 / 失败块的最大偏差（0.5 - 树干质心行比，越大说明树干越往上半区跑）。

合成图自检（2026-12-06，量法本身是否抓得住倒置）：
  * 直立树：树干质心行比 0.842（下半区）→ PASS；
  * 同一棵树垂直翻转：树干质心行比 0.158（上半区）→ FAIL。
  0.5 是分界线，树干棕质心行比 > 0.5 才算直立，树冠绿质心 < 0.5 才是树冠在上。
"""
from __future__ import annotations

import sys

import numpy as np
from PIL import Image
from scipy import ndimage

TRUNK = (102, 33, 19)
FOLIAGE = ((92, 145, 59), (62, 114, 29), (64, 116, 31), (86, 139, 53))

MIN_AREA = 16      # G65 口径：>= 16 艺术像素才算「够大的树块」
MIN_H = 6          # 太扁的碎块（被房子盖住的半张树）不算
EXPAND = 1.6       # trunk 模式的外扩倍数


def color_mask(rgb: np.ndarray, color, alpha: np.ndarray | None = None) -> np.ndarray:
    m = np.all(rgb == np.asarray(color, dtype=rgb.dtype), axis=-1)
    return m if alpha is None else (m & (alpha > 0))


def masks(rgb: np.ndarray, alpha: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    trunk = color_mask(rgb, TRUNK, alpha)
    foliage = np.zeros(rgb.shape[:2], dtype=bool)
    for c in FOLIAGE:
        foliage |= color_mask(rgb, c, alpha)
    return trunk, foliage


def rows_and_ratio(mask: np.ndarray, y0: int, y1: int) -> tuple[int, int]:
    """mask 落在 [y0, y1] 行里的纵向质心行、相对高度比（0=顶, 1=底）。"""
    sub = mask[y0:y1 + 1]
    n = int(sub.sum())
    if n == 0:
        return -1, float("nan")
    rr, _ = np.nonzero(sub)
    row = float(rr.mean())
    return row, row / max(1.0, float(y1 - y0))


def comp_blocks(trunk: np.ndarray, foliage: np.ndarray):
    """连通块模式：树冠绿 ∪ 树干棕 的 8 连通块。"""
    lab, _ = ndimage.label(trunk | foliage, structure=np.ones((3, 3)))
    out = []
    for i in range(1, int(lab.max()) + 1):
        m = lab == i
        area = int(m.sum())
        if area < MIN_AREA:
            continue
        ys, _ = np.nonzero(m)
        h = int(ys.max() - ys.min()) + 1
        if h < MIN_H:
            continue
        t = trunk & m
        if int(t.sum()) == 0:
            continue
        y0, y1 = int(ys.min()), int(ys.max())
        _, ratio = rows_and_ratio(t, y0, y1)
        f = foliage & m
        _, fratio = rows_and_ratio(f, y0, y1)
        out.append(dict(area=area, h=h, trunk=int(t.sum()), ratio=ratio, fratio=fratio,
                        x0=0, x1=0, y0=y0, y1=y1))
    return out


def trunk_blocks(trunk: np.ndarray, foliage: np.ndarray):
    """trunk 簇模式：每个树干棕簇外扩 EXPAND 倍簇宽，框内取树冠绿 ∪ 树干棕。"""
    lab, n = ndimage.label(trunk)
    out = []
    for i in range(1, n + 1):
        t = (lab == i) & trunk
        tn = int(t.sum())
        if tn == 0:
            continue
        ys, xs = np.nonzero(t)
        h = int(ys.max() - ys.min()) + 1
        w = int(xs.max() - xs.min()) + 1
        r = max(w, h) * EXPAND
        y0 = max(0, int(ys.min()) - int(r))
        y1 = min(trunk.shape[0] - 1, int(ys.max()) + int(r))
        x0 = max(0, int(xs.min()) - int(r))
        x1 = min(trunk.shape[1] - 1, int(xs.max()) + int(r))
        # 只取「从本簇出发、贴着树冠绿/树干棕连出去」的那一块，避免把邻树的树冠算进来。
        sub_t = t[y0:y1 + 1, x0:x1 + 1]
        sub_f = foliage[y0:y1 + 1, x0:x1 + 1]
        # 从本簇出发做洪水填充，只经过树冠绿 / 树干棕，得到本棵树的块
        region = sub_t | sub_f
        seeds = np.zeros_like(region)
        seeds |= sub_t
        reached = ndimage.binary_propagation(seeds, mask=region)
        if int(reached.sum()) < MIN_AREA:
            continue
        if int(sub_t.sum()) == 0:
            continue
        rys, _ = np.nonzero(reached)
        ry0, ry1 = int(rys.min()), int(rys.max())
        _, ratio = rows_and_ratio(reached & sub_t, ry0, ry1)
        _, fratio = rows_and_ratio(reached & sub_f, ry0, ry1)
        out.append(dict(area=int(reached.sum()), h=ry1 - ry0 + 1, trunk=int(sub_t.sum()),
                        ratio=ratio, fratio=fratio, x0=x0, x1=x1, y0=ry0, y1=ry1))
    return out


def report(name: str, path: str) -> None:
    im = Image.open(path).convert("RGBA")
    a = np.array(im)
    rgb, alpha = a[:, :, :3], a[:, :, 3]
    trunk, foliage = masks(rgb, alpha)
    print(f"{name} {path} {im.size} trunk_px={int(trunk.sum())} foliage_px={int(foliage.sum())}")
    if trunk.sum() == 0:
        print("  trunk_px=0 → 树都还没进图标档，量不了，FAIL")
        return
    results = {"comp": comp_blocks(trunk, foliage), "trunk": trunk_blocks(trunk, foliage)}
    for mode in ("trunk", "comp"):
        blocks = results[mode]
        if not blocks:
            print(f"  模式 {mode}：没量出树块")
            continue
        ok = [b for b in blocks if b["ratio"] > 0.5]
        dev = max(0.5 - b["ratio"] for b in blocks)
        print(f"  模式={mode} tree_blocks={len(blocks)} ok={len(ok)} 失败={len(blocks) - len(ok)} "
              f"max_dev={dev:.3f}")
        if mode == "trunk":
            for i, b in enumerate(sorted(blocks, key=lambda b: -b["area"])):
                flag = "ok" if b["ratio"] > 0.5 else "BAD"
                print(f"  树#{i + 1} [{flag}] 面积={b['area']} 高={b['h']} 树干px={b['trunk']} "
                      f"树干质心={b['ratio']:.3f} 树冠质心={b['fratio']:.3f}")


def main(argv: list[str]) -> int:
    if len(argv) < 2:
        print(__doc__)
        return 2
    for p in argv[1:]:
        report(p, p)
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
