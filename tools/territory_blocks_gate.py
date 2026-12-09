#!/usr/bin/env python3
"""Item 166 疆域改造的云端画面判据（只出数字，退出码给 workflow 判红绿）。

判据全部针对干净帧（hud/panel/labels 已关），不读 UI 层。用法：
    python3 territory_blocks_gate.py --dir VB_SHOT_DIR --out VB_OUT_DIR [--run after|before]

退出码 0 = 全部硬判据通过；非 0 = 有硬判据不过。所有数字同时写进 step summary。

色相阈值是拿改造前实拍图标定的（`docs/reports/item166-territory-blocks.md` 有读数）：
旧图里 (28,54,38) 这类深森林绿也落在青绿色相窗口里，所以青绿判据额外要求
「蓝 > 红 + 6」且亮度 ≥ 85，把地形绿全部剔掉。
"""

from __future__ import annotations

import argparse
import io
import os
import sys

import numpy as np
from PIL import Image

SEA_LEVEL = 66
FOV_Y = 70.0
YAW = 135.0

LUM = np.array([0.299, 0.587, 0.114])

# 王国基色（TerritoryArtLayer 以 alpha 140 叠在地形上，这里只看色相/饱和度/亮度下限）。
KINGDOM_BANDS = {
    # name: (hue_lo, hue_hi, sat_min, lum_min)
    "orange": (-14.0, 26.0, 0.30, 90.0),
    "teal": (110.0, 205.0, 0.22, 85.0),
    "purple": (258.0, 300.0, 0.22, 60.0),
}
# 青色是这一轮换上的王国基色（#00A693），02 专门验它。
TEAL_BAND = KINGDOM_BANDS["teal"]
TEAL_EXTRA = ("blue_over_red", 6.0)


def load(path: str) -> np.ndarray:
    with Image.open(path) as im:
        return np.asarray(im.convert("RGB"), dtype=np.float64)


def hue_deg(rgb: np.ndarray) -> np.ndarray:
    r, g, b = rgb[..., 0], rgb[..., 1], rgb[..., 2]
    mx = rgb.max(axis=-1)
    mn = rgb.min(axis=-1)
    d = np.maximum(mx - mn, 1e-9)
    h = np.zeros_like(mx)
    idx = mx == r
    h[idx] = ((g - b) / d)[idx] % 6
    idx = mx == g
    h[idx] = ((b - r) / d)[idx] + 2
    idx = mx == b
    h[idx] = ((r - g) / d)[idx] + 4
    return h * 60.0


def sat_of(rgb: np.ndarray) -> np.ndarray:
    mx = rgb.max(axis=-1)
    mn = rgb.min(axis=-1)
    return np.where(mx > 0, (mx - mn) / np.maximum(mx, 1e-6), 0.0)


def band_mask(rgb: np.ndarray, band, extra=None) -> np.ndarray:
    lo, hi, sat_min, lum_min = band
    h = hue_deg(rgb)
    sat = sat_of(rgb)
    lum = rgb @ LUM
    if lo < 0:
        m = ((h >= lo + 360.0) | (h <= hi))
    else:
        m = (h >= lo) & (h <= hi)
    m &= sat >= sat_min
    m &= lum >= lum_min
    if extra and extra[0] == "blue_over_red":
        m &= (rgb[..., 2] - rgb[..., 0]) >= extra[1]
    return m


def kingdom_mask(rgb: np.ndarray) -> np.ndarray:
    m = np.zeros(rgb.shape[:2], dtype=bool)
    for name, band in KINGDOM_BANDS.items():
        m |= band_mask(rgb, band, TEAL_EXTRA if name == "teal" else None)
    return m


def nonblack_ratio(rgb: np.ndarray) -> float:
    return float(((rgb @ LUM) > 8.0).mean())


def _label(mask: np.ndarray):
    """连通块标记：有 scipy 就用 scipy，没有就用自己写的栈式泛洪（一次快照就够了）。"""
    try:
        from scipy import ndimage

        labels, n = ndimage.label(mask)
        return labels, n, True
    except ImportError:
        labels = np.zeros(mask.shape, dtype=np.int32)
        n = 0
        h, w = mask.shape
        ys, xs = np.where(mask)
        for sy, sx in zip(ys.tolist(), xs.tolist()):
            if labels[sy, sx]:
                continue
            n += 1
            stack = [(sy, sx)]
            labels[sy, sx] = n
            while stack:
                cy, cx = stack.pop()
                for dy in (-1, 0, 1):
                    for dx in (-1, 0, 1):
                        if (dy or dx) == 0:
                            continue
                        ny, nx = cy + dy, cx + dx
                        if 0 <= ny < h and 0 <= nx < w and mask[ny, nx] and not labels[ny, nx]:
                            labels[ny, nx] = n
                            stack.append((ny, nx))
        return labels, n, False


def component_count(mask: np.ndarray) -> int:
    return int(_label(mask)[1])


def largest_component_share(mask: np.ndarray) -> float:
    total = int(mask.sum())
    if total <= 0:
        return 0.0
    labels, n, scipy = _label(mask)
    if n <= 1:
        return 1.0
    if scipy:
        from scipy import ndimage

        return float(ndimage.sum(mask, labels, range(1, n + 1)).max()) / total
    counts = np.bincount(labels.ravel())
    counts[0] = 0
    return float(counts.max()) / total


def enclosed_hole_share(mask: np.ndarray) -> float:
    """被疆域色完全包住的空洞像素 / 疆域色像素。

    「洞」= 掩膜的补集里、与画面边缘不连通的那部分背景（scipy 的 binary_holes 就是这层意思）。
    改造前山脊断崖会在疆域内部留孤立未填区域，改造后（3×3 众数滤波 + 泛洪填洞）应当没有。
    """
    total = int(mask.sum())
    if total <= 0:
        return 0.0
    try:
        from scipy import ndimage

        holes = ndimage.binary_fill_holes(mask) & ~mask
        return float(holes.sum()) / total
    except ImportError:
        # 兜底：补集里不与边框连通的连通块就是洞（栈式泛洪）。
        border = np.zeros(mask.shape, dtype=bool)
        border[0, :] = border[-1, :] = border[:, 0] = border[:, -1] = True
        bg = (~mask) | border
        labels, n, _ = _label(bg)
        hole = 0
        for i in range(1, n + 1):
            ys, xs = np.where(labels == i)
            if len(ys) and not border[ys[0], xs[0]]:
                hole += int(len(ys))
        return hole / total


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", required=True, help="截图目录")
    ap.add_argument("--out", default="", help="读数输出目录（写 tsv 文本）")
    ap.add_argument("--run", default="after", choices=("after", "before"),
                    help="before=改造前那支代码，只出读数不硬判（虚线不是纯白、高度 A/B 无差异都正常）")
    args = ap.parse_args()

    before = args.run == "before"
    results: list[str] = []
    hard_fail = False

    def record(ok: bool, text: str, hard: bool | None = None) -> None:
        """hard=None 表示「这条对 before 也该过」；before 上放宽的判据显式传 False。"""
        enforce = (not before) if hard is None else (hard and not before)
        if enforce and not ok:
            nonlocal_hard_fail()
        results.append(("PASS " if ok else "FAIL ") + text)

    def nonlocal_hard_fail() -> None:
        nonlocal hard_fail
        hard_fail = True

    def img(name: str) -> np.ndarray | None:
        path = os.path.join(args.dir, name)
        if not os.path.exists(path):
            record(False, f"缺少截图 {name}")
            return None
        return load(path)

    # 场景脚本写下来的机位/台面常量
    consts = {}
    consts_path = os.path.join(args.dir, "scene-consts.txt")
    if os.path.exists(consts_path):
        for row in io.open(consts_path, encoding="utf-8"):
            if "=" in row:
                k, v = row.strip().split("=", 1)
                try:
                    consts[k] = float(v)
                except ValueError:
                    pass

    wide = img("01-wide-ortho.png")
    if wide is not None:
        record(nonblack_ratio(wide) >= 0.99, f"01 俯瞰非黑比例 {nonblack_ratio(wide):.4f} >= 0.99")
        bands = {name: int(band_mask(wide, band, TEAL_EXTRA if name == "teal" else None).sum())
                 for name, band in KINGDOM_BANDS.items()}
        total = int(kingdom_mask(wide).sum())
        record(total > 800, f"01 王国色像素 {total} > 800（疆域块画出来了）")
        results.append("READ 01 三色像素 " + " / ".join(f"{k}={v}" for k, v in bands.items()))
        # 「一整块」的证据：全体王国色像素里，被包在内部的空洞占比（改造前山脊处留孤立洞、
        # 波浪边会让填充被切成碎块，改造后 4 方块众数 + 3×3 滤波 + 泛洪填洞应当没有内部空洞）。
        # 连通块数也读出来做对照（本图是多个王国拼成的一片，不判红，只写读数）。
        holes = enclosed_hole_share(kingdom_mask(wide))
        record(holes < 0.02, f"01 疆域色内部空洞占比 {holes:.4f} < 0.02（整块、无孤洞）")
        results.append(f"READ 01 连通块 {component_count(kingdom_mask(wide))} 个 / "
                       f"最大块占比 {largest_component_share(kingdom_mask(wide)):.3f}")

    teal = img("02-teal-topdown.png")
    if teal is not None:
        record(nonblack_ratio(teal) >= 0.99, f"02 青绿俯视非黑比例 {nonblack_ratio(teal):.4f} >= 0.99")
        teal_px = int(band_mask(teal, TEAL_BAND, TEAL_EXTRA).sum())
        # 改造前那张图里斜穿画面的青色疆域只有 590 个像素，所以门槛压到 2000：真拍到青色王国的
        # 整块疆域是 4 万像素量级（半径 40 的圆 ≈2500 格 × 16.7 像素/格）。
        record(teal_px > 2000, f"02 青绿色域像素 {teal_px} > 2000（#00A693 的疆域填充可见）")
        results.append(f"READ 02 机位=({consts.get('TEAL_X')},{consts.get('TEAL_Z')})")

    # 沙/雪台面是场景脚本用 /worldbox sculpt 捏的圆盘（半径 30，圆心在 scene-consts.txt），
    # 相机正压在台面上方，所以画面正中就是台面底色。
    # 像素调色板里 SAND 与 SNOW 都落最亮那档（Moss #dff0c4，亮度 ≈228），草地只有 #82b552（≈152）。
    for name, label, key in (
        ("03-sand-border.png", "沙", "SAND"),
        ("04-snow-border.png", "雪", "SNOW"),
    ):
        shot = img(name)
        if shot is None:
            continue
        record(nonblack_ratio(shot) >= 0.99, f"{name} 非黑比例 {nonblack_ratio(shot):.4f} >= 0.99")
        h, w = shot.shape[:2]
        # 像素视图里 1 格 ≈ 2×(camY-海平面)×tan35×宽高比/画宽：本机位 y=170 → 3.3 像素/格，
        # 半径 30 格的台面圆盘在画面里 ≈99 像素；取 95 像素的圆当台面，110~170 像素的环当「周围草地」。
        yy, xx = np.mgrid[0:h, 0:w]
        r2 = (yy - h / 2.0) ** 2 + (xx - w / 2.0) ** 2
        disc = r2 <= 95.0 ** 2
        ring = (r2 > 110.0 ** 2) & (r2 <= 170.0 ** 2)
        lum = shot @ LUM
        patch_lum = float(lum[disc].mean())
        ring_lum = float(lum[ring].mean())
        # 沙/雪在像素调色板里都锁死最亮档（Moss #dff0c4），草地只有 #82b552。疆域填充会把
        # 底色按 alpha 140 混一次，绝对亮度随王国色变，所以拿「台面 vs 周围草地」的差值判，
        # 自带归一化：同一个王国色压两种底色，亮的那块就是沙/雪台面。
        record(patch_lum > ring_lum + 20.0,
               f"{label}台面亮度 {patch_lum:.0f} 比周围草地 {ring_lum:.0f} 亮 20+（沙/雪是最亮档）",
               hard=False if before else None)
        dark = int(((lum < 110) & disc).sum())
        bright = int(((lum > 205) & disc).sum())
        km_disc = int((kingdom_mask(shot) & disc).sum())
        # 硬判据：台面圆盘里真的画上了疆域色（沙/雪底色上看得见疆域与边界）。
        # 「双层」由 TerritoryBorderColorTest（双层 quad 数 = 一层×2、边界色对比）与代码常量保证，
        # 像素侧只验「在沙/雪底色上确实画出来了」，两层各自的读数放在 READ 行。
        record(km_disc > 200,
               f"{label}底色台面上的疆域色像素 {km_disc} > 200（圆盘 {int(disc.sum())} 像素）",
               hard=False if before else None)
        results.append(f"READ {label}台面 亮度 {patch_lum:.0f} / 草地 {ring_lum:.0f}"
                       f" / 圆盘内暗像素 {dark} 亮像素 {bright}")
        if f"PATCH_{key}_X" in consts:
            results.append(f"READ {label}台面圆心=({consts.get('PATCH_' + key + '_X')},"
                           f"{consts.get('PATCH_' + key + '_Z')}) 中心亮度 {bg_lum:.0f}")

    # 高度 A/B：两张同机位图必须有差异（证明切了口径确实重建了疆域）。
    raw = img("05-height-raw.png")
    rendered = img("06-height-rendered.png")
    if raw is not None and rendered is not None:
        diff = (np.abs(raw - rendered).mean(axis=-1) > 8.0)
        record(int(diff.sum()) > 200,
               f"高度 A/B 差异像素 {int(diff.sum())} > 200（切换高度口径确实重建了疆域）",
               hard=False if before else None)
        km_raw = int(kingdom_mask(raw).sum())
        km_rendered = int(kingdom_mask(rendered).sum())
        results.append(f"READ 高度口径 A(surfaceYAt) 可见疆域像素 {km_raw} / B(renderedTopYAt) "
                       f"{km_rendered} / 差 {km_raw - km_rendered}")

    # 近景 3D：开/关两张同机位图必须有差异（关了就不画疆域）。
    near_on = img("07-near3d-on.png")
    near_off = img("08-near3d-off.png")
    if near_on is not None and near_off is not None:
        diff = (np.abs(near_on - near_off).mean(axis=-1) > 8.0)
        record(int(diff.sum()) > 500,
               f"近景 3D 开关差异像素 {int(diff.sum())} > 500（关了就不画疆域）",
               hard=False if before else None)
        # 「只画边界、不填色」由代码与单测保证；像素侧只给读数（3D 视图里地形块本身
        # 就有橙色/褐色，色相阈值会误计，所以不当硬判据）。
        results.append(f"READ 近景开时王国色像素 {int(kingdom_mask(near_on).sum())}"
                       f" / 关 {int(kingdom_mask(near_off).sum())}")

    zoom = img("09-near3d-zoomout.png")
    if zoom is not None:
        record(nonblack_ratio(zoom) >= 0.99, f"09 拉远非黑比例 {nonblack_ratio(zoom):.4f} >= 0.99")
        results.append(f"READ 09 拉远王国色像素 {int(kingdom_mask(zoom).sum())}")

    # 行军虚线：纯白像素要有一批。
    march = img("10-march-white.png")
    if march is not None:
        record(nonblack_ratio(march) >= 0.99, f"10 行军非黑比例 {nonblack_ratio(march):.4f} >= 0.99")
        white = int(((march @ LUM) > 225).sum())
        record(white > 40, f"10 纯白行军虚线像素 {white} > 40", hard=False if before else None)

    summary = "\n".join(results)
    print(summary)
    if args.out:
        os.makedirs(args.out, exist_ok=True)
        tag = "after" if args.run == "after" else "before"
        with open(os.path.join(args.out, f"territory-gate-{tag}.txt"), "w", encoding="utf-8") as fh:
            fh.write(summary + "\n")
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as fh:
            fh.write("### Item 166 疆域改造画面判据\n```\n" + summary + "\n```\n")
    return 1 if hard_fail else 0


if __name__ == "__main__":
    sys.exit(main())
