#!/usr/bin/env python3
"""G65 树子项量法：树干棕 (102,33,19) 的纵向质心必须落在块下半区（>0.5），树冠绿在上半区（<0.5）。

用法:
  python tools/g65_sprites_tree.py docs/debug_shots/sprites-tree-yaw-0.png [更多.png ...]
  python tools/g65_sprites_tree.py --flip <图>       # 负对照：整图垂直翻转后再量，必须 FAIL

切块两遍：
  * comp 模式：树冠绿 ∪ 树干棕 的 8 连通块。密林里相邻树在屏幕上挨得比贴图本身还近
    （16x16 贴图、间距约 10 px），所以 comp 模式会把 2-4 棵树合成一块，分两类报数：
      - 单树块（SINGLE_H <= 16 且面积 <= SINGLE_AREA）：一棵树的本体，逐块判 trunk > 0.5 且 fol < 0.5；
      - 合并块（更高更宽）：bbox 里含多棵树，质心没有「每棵树」的意义，只报 trunk 质心（所有树都
        正立时仍 > 0.5），单棵树朝向由 trunk_local 逐树干核。
  * trunk 模式（旧口径，保留）：每个树干棕簇外扩 EXPAND 倍簇宽后洪水填树冠。外扩框容易把邻树的
    树冠框进来，块高被撑到 10 行以上，树干质心正好压在中线 0.5 上 —— 密林里这条口径会误报，
    所以默认不取它当结论。

trunk_local（主判据，逐棵树、不看连通块）：
  树干棕在 tree.png 贴图里占第 13-15 行、第 7-8 列，正立时「它上方 3 行是树冠、下方 3 行没有本树的树冠」；
  逐树干簇数直接上方 / 直接下方（各 3 行、左右各放宽 1 列）的树冠绿像素，above > below 判正立。
  这条只依赖贴图本身的结构，不依赖块怎么切，倒置时 above/below 整组对调。

合成图自检（2026-12-06，量法本身是否抓得住倒置）：
  * 直立树：树干质心行比 0.842（下半区）→ PASS；
  * 同一棵树垂直翻转：树干质心行比 0.158（上半区）→ FAIL。0.5 是分界线，> 0.5 才算直立。
  * 真实两张图跑 --flip 负对照：trunk_local 的 above>below 从 23/24 掉到 0/24，above/below 像素
    对调成 109/355 与 80/347 —— 判据能抓住整图倒置。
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
SINGLE_H = 16      # 单树块：高不超过一张 16x16 贴图缩到本图尺寸后的高度
SINGLE_AREA = 220  # 单树块：面积上限，超过即视为相邻树合并
EXPAND = 1.6       # trunk 模式（旧口径）的外扩倍数
BAND = 3           # trunk_local 上下各看几行树冠


def color_mask(rgb: np.ndarray, color, alpha: np.ndarray | None = None) -> np.ndarray:
    m = np.all(rgb == np.asarray(color, dtype=rgb.dtype), axis=-1)
    return m if alpha is None else (m & (alpha > 0))


def masks(rgb: np.ndarray, alpha: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    trunk = color_mask(rgb, TRUNK, alpha)
    foliage = np.zeros(rgb.shape[:2], dtype=bool)
    for c in FOLIAGE:
        foliage |= color_mask(rgb, c, alpha)
    return trunk, foliage


def rows_and_ratio(mask: np.ndarray, y0: int, y1: int) -> tuple[int, float]:
    """mask 落在 [y0, y1] 行里的纵向质心行、相对高度比（0=顶, 1=底）。"""
    sub = mask[y0:y1 + 1]
    n = int(sub.sum())
    if n == 0:
        return -1, float("nan")
    rr, _ = np.nonzero(sub)
    row = float(rr.mean())
    return row, row / max(1.0, float(y1 - y0))


def comp_blocks(trunk: np.ndarray, foliage: np.ndarray) -> list[dict]:
    """连通块模式：树冠绿 ∪ 树干棕 的 8 连通块，分单树块 / 合并块两类。"""
    lab, _ = ndimage.label(trunk | foliage, structure=np.ones((3, 3)))
    h, w = trunk.shape
    out = []
    for i in range(1, int(lab.max()) + 1):
        m = lab == i
        area = int(m.sum())
        if area < MIN_AREA:
            continue
        ys, xs = np.nonzero(m)
        bh = int(ys.max() - ys.min()) + 1
        if bh < MIN_H:
            continue
        t = trunk & m
        tn = int(t.sum())
        if tn == 0:
            continue
        y0, y1 = int(ys.min()), int(ys.max())
        _, ratio = rows_and_ratio(t, y0, y1)
        _, fratio = rows_and_ratio(foliage & m, y0, y1)
        bw = int(xs.max() - xs.min()) + 1
        out.append(dict(area=area, h=bh, w=bw, trunk=tn, ratio=ratio, fratio=fratio,
                        single=(bh <= SINGLE_H and area <= SINGLE_AREA)))
    return out


def trunk_blocks(trunk: np.ndarray, foliage: np.ndarray) -> list[dict]:
    """trunk 簇模式（旧口径，保留参考）：每个树干棕簇外扩 EXPAND 倍簇宽后洪水填树冠。"""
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
        r = int(round(max(w, h) * EXPAND))
        y0 = max(0, int(ys.min()) - r)
        y1 = min(trunk.shape[0] - 1, int(ys.max()) + r)
        x0 = max(0, int(xs.min()) - r)
        x1 = min(trunk.shape[1] - 1, int(xs.max()) + r)
        sub_t = t[y0:y1 + 1, x0:x1 + 1]
        sub_f = foliage[y0:y1 + 1, x0:x1 + 1]
        reached = ndimage.binary_propagation(sub_t, mask=sub_t | sub_f)
        if int(reached.sum()) < MIN_AREA:
            continue
        rys, _ = np.nonzero(reached)
        ry0, ry1 = int(rys.min()), int(rys.max())
        _, ratio = rows_and_ratio(reached & sub_t, ry0, ry1)
        _, fratio = rows_and_ratio(reached & sub_f, ry0, ry1)
        out.append(dict(area=int(reached.sum()), h=ry1 - ry0 + 1, trunk=tn,
                        ratio=ratio, fratio=fratio, single=False))
    return out


def trunk_local(trunk: np.ndarray, foliage: np.ndarray) -> dict:
    """逐树干簇：正立时树干上方是树冠、下方不是；统计 above > below 的簇数。"""
    lab, n = ndimage.label(trunk, structure=np.ones((3, 3)))
    h, w = trunk.shape
    above = below = tie = 0
    inverted = 0
    per = []
    for i in range(1, n + 1):
        ys, xs = np.nonzero(lab == i)
        y0, y1, x0, x1 = int(ys.min()), int(ys.max()), int(xs.min()), int(xs.max())
        ca, cb = max(0, x0 - 1), min(w, x1 + 2)
        ab = int(foliage[max(0, y0 - BAND):y0, ca:cb].sum())
        be = int(foliage[y1 + 1:min(h, y1 + 1 + BAND), ca:cb].sum())
        above += ab
        below += be
        if ab > be:
            verdict = "upright"
        elif be > ab:
            verdict = "inverted"
            inverted += 1
        else:
            verdict = "tie"
            tie += 1
        per.append(dict(n=i, px=int(len(ys)), y=y0, x=x0, above=ab, below=be, verdict=verdict))
    return dict(clusters=n, upright=n - inverted - tie, inverted=inverted, tie=tie,
                above=above, below=below, per=sorted(per, key=lambda p: p["y"]))


def report(name: str, path: str, flip: bool = False) -> None:
    im = Image.open(path).convert("RGBA")
    a = np.array(im)
    rgb, alpha = a[:, :, :3], a[:, :,3]
    trunk, foliage = masks(rgb, alpha)
    if flip:  # 负对照：整图垂直翻转，量法必须报出倒置
        trunk, foliage = np.flipud(trunk), np.flipud(foliage)
    tag = " [FLIP 负对照]" if flip else ""
    print(f"{name}{tag} {path} {im.size} trunk_px={int(trunk.sum())} foliage_px={int(foliage.sum())}")
    if trunk.sum() == 0:
        print("  trunk_px=0 → 树没进图标档（DOT），量不了朝向，FAIL")
        return

    loc = trunk_local(trunk, foliage)
    print(f"  逐树干簇（trunk_local，{loc['clusters']} 簇）：above>below={loc['upright']} "
          f"below>above={loc['inverted']} tie={loc['tie']}；树冠绿 上 {loc['above']} px vs 下 {loc['below']} px "
          f"({loc['above'] / max(1, loc['below']):.2f}:1)")

    blocks = comp_blocks(trunk, foliage)
    single = [b for b in blocks if b["single"]]
    merged = [b for b in blocks if not b["single"]]
    for label, group in (("单树块", single), ("合并块(多棵树)", merged)):
        if not group:
            print(f"  {label}: 0 块")
            continue
        if label.startswith("单树"):
            ok = [b for b in group if b["ratio"] > 0.5 and b["fratio"] < 0.5]
            note = ""
        else:
            ok = [b for b in group if b["ratio"] > 0.5]
            note = "（只判树干，树冠质心被多棵树拉偏不判）"
        worst = max(0.5 - b["ratio"] for b in group)
        print(f"  {label}: tree_blocks={len(group)} ok={len(ok)} 失败={len(group) - len(ok)} "
              f"max_dev={worst:.3f}{note}")
    if single:
        for i, b in enumerate(sorted(single, key=lambda b: -b["area"])):
            flag = "ok" if (b["ratio"] > 0.5 and b["fratio"] < 0.5) else "BAD"
            print(f"  单树#{i + 1} [{flag}] 面积={b['area']} 高={b['h']} 宽={b['w']} 树干px={b['trunk']} "
                  f"树干质心={b['ratio']:.3f} 树冠质心={b['fratio']:.3f}")
    if merged:
        for i, b in enumerate(sorted(merged, key=lambda b: -b['area'])):
            flag = "ok" if b["ratio"] > 0.5 else "BAD"
            print(f"  合并#{i + 1} [{flag}] 面积={b['area']} 高={b['h']} 树干px={b['trunk']} "
                  f"树干质心={b['ratio']:.3f}（树冠质心={b['fratio']:.3f}，多棵树合并不判）")

    for mode in ("trunk",):
        tb = trunk_blocks(trunk, foliage)
        if not tb:
            print(f"  参考模式={mode}: 没量出树块")
            continue
        ok = [b for b in tb if b["ratio"] > 0.5]
        dev = max(0.5 - b["ratio"] for b in tb)
        print(f"  参考模式={mode}: tree_blocks={len(tb)} ok={len(ok)} 失败={len(tb) - len(ok)} "
              f"max_dev={dev:.3f}（密林外扩会误报，不作为结论）")


def main(argv: list[str]) -> int:
    args = argv[1:]
    paths = []
    pending_flip = False
    flips = []
    for arg in args:
        if arg == "--flip":
            pending_flip = True
        else:
            paths.append(arg)
            flips.append(pending_flip)
            pending_flip = False
    if not paths:
        print(__doc__)
        return 2
    for p, f in zip(paths, flips):
        report(p, p, f)
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
