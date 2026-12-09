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


def perimeter_ratio(mask: np.ndarray) -> float:
    """边界粗糙度：周长 / (2·√(π·面积))。圆盘≈1.0，方盘≈1.13，锯齿碎边显著更大。"""
    area = int(mask.sum())
    if area <= 0:
        return 0.0
    try:
        from scipy import ndimage

        inner = ndimage.binary_erosion(mask, structure=np.array([[0, 1, 0], [1, 1, 1], [0, 1, 0]]))
        perim = int((mask & ~inner).sum())
    except ImportError:
        perim = int((mask[:, 1:] != mask[:, :-1]).sum() + (mask[1:, :] != mask[:-1, :]).sum())
    return perim / (2.0 * float(np.sqrt(np.pi * area)))


def clean_mask(mask: np.ndarray, min_area: int = 64) -> np.ndarray:
    """洗掉差分/色相掩膜里的散点噪声：先 3×3 开运算，再丢掉面积 < ``min_area`` 的连通块。

    为什么必须洗：两张帧之间能变的**不止疆域**——行军小人、飘的粒子会让差分里掺进成百上千个
    1~3 像素的点；色相掩膜也会被像素调色板切碎（同一王国色压在草/沙/森林上落到不同槽位）。
    不洗的时候连通块数按百计，算出来的「洞」与「周长」全是噪声，不能当判据。
    """
    try:
        from scipy import ndimage

        opened = ndimage.binary_opening(mask, structure=np.ones((3, 3), dtype=bool))
        labels, n = ndimage.label(opened)
        if n == 0:
            return opened
        sizes = ndimage.sum(opened, labels, range(1, n + 1))
        keep = np.nonzero(sizes >= min_area)[0] + 1
        return np.isin(labels, keep)
    except ImportError:
        return mask


def grass_mask(rgb: np.ndarray) -> np.ndarray:
    """草地亮槽那一族（像素调色板 GRASS 高槽 #82b552 附近），用来当对比度的底色基准。"""
    h = hue_deg(rgb)
    sat = sat_of(rgb)
    lum = rgb @ LUM
    return (h >= 80.0) & (h <= 130.0) & (sat >= 0.35) & (sat <= 0.70) & (lum >= 120.0) & (lum <= 200.0)


def _srgb_to_linear(c: np.ndarray) -> np.ndarray:
    c = c / 255.0
    return np.where(c <= 0.04045, c / 12.92, ((c + 0.055) / 1.055) ** 2.4)


def _rgb_to_lab(rgb: np.ndarray) -> np.ndarray:
    """sRGB(D65) → CIE L*a*b*，D65 白点。"""
    lin = _srgb_to_linear(np.asarray(rgb, dtype=np.float64))
    m = np.array([[0.4124564, 0.3575761, 0.1804375],
                  [0.2126729, 0.7151522, 0.0721750],
                  [0.0193339, 0.1191920, 0.9503041]])
    xyz = m @ lin
    white = np.array([0.95047, 1.00000, 1.08883])
    t = xyz / white

    def f(v: np.ndarray) -> np.ndarray:
        return np.where(v > 0.008856, np.cbrt(v), 7.787 * v + 16.0 / 116.0)

    fx, fy, fz = f(t[0]), f(t[1]), f(t[2])
    return np.array([116.0 * fy - 16.0, 500.0 * (fx - fy), 200.0 * (fy - fz)])


def delta_e76(c1: np.ndarray, c2: np.ndarray) -> float:
    return float(np.linalg.norm(_rgb_to_lab(c1) - _rgb_to_lab(c2)))


def contrast_ratio(c1: np.ndarray, c2: np.ndarray) -> float:
    """WCAG 相对亮度对比度（1.0 = 完全一样）。"""
    def rel(c: np.ndarray) -> float:
        lin = _srgb_to_linear(np.asarray(c, dtype=np.float64))
        return float(0.2126 * lin[0] + 0.7152 * lin[1] + 0.0722 * lin[2])

    a, b = rel(c1), rel(c2)
    hi, lo = max(a, b), min(a, b)
    return (hi + 0.05) / (lo + 0.05)


def _line_pixels(on: np.ndarray, off: np.ndarray, threshold: float = 12.0):
    """开/关两帧的亮度差分：开帧更亮的像素 = 画上去的提亮边界线，关帧更亮的 = 旧压暗线。

    Item 166 近景 3D 的线色换成了提亮档（白混 55% ×1.35），饱和度只有 ~0.12，
    hue/sat 窗口（sat ≥ 0.30）抓不到它；用同机位两帧的亮度差最干净。
    """
    delta = (on @ LUM) - (off @ LUM)
    return delta > threshold, delta < -threshold


def _line_width(mask: np.ndarray) -> tuple[float, float]:
    """线宽估计：2*面积/周长（细长条 ≈ 宽度）+ 逐行连续 run 的中位数。"""
    area = float(mask.sum())
    if area == 0:
        return 0.0, 0.0
    pad = np.pad(mask, 1, constant_values=False)
    inner = pad[1:-1, 1:-1]
    edge = inner & (~pad[:-2, 1:-1] | ~pad[2:, 1:-1] | ~pad[1:-1, :-2] | ~pad[1:-1, 2:])
    by_area = 2.0 * area / max(float(edge.sum()), 1.0)
    widths: list[int] = []
    for row in range(mask.shape[0]):
        xs = np.flatnonzero(mask[row])
        if xs.size == 0:
            continue
        for run in np.split(xs, np.where(np.diff(xs) > 1)[0] + 1):
            if 2 <= len(run) <= 40:
                widths.append(len(run))
    widths.sort()
    median = float(widths[len(widths) // 2]) if widths else 0.0
    return by_area, median


# 近景 3D 线色判据（Item 166 回修：单层线改回各自王国色，不再统一提亮白）。
# 实机合成：屏幕像素 = lineOpacity × 线色 + (1 - lineOpacity) × 地形（y=110 时 lineOpacity=0.62）。
NEAR_ALPHA = 0.62
NEAR_DARKEN = 0.90
NEAR_DE76_MATCH = 18.0      # 像素与「按王国色算出来的期望合成色」的差上限
NEAR_MIN_KINGDOM_PIXELS = 600
NEAR_PAIR_DE76 = 25.0       # 两个王国线色两两至少要分得开
NEAR_WHITE_MAX = 0.10

KINGDOM_ARGB = {
    1: (255, 107, 74),   # AI_COLORS[0] 橙红
    2: (0, 166, 147),    # AI_COLORS[1] 青绿
    3: (176, 107, 255),  # AI_COLORS[2] 紫
}


def _near_line_color(polity_id: int) -> np.ndarray:
    """TerritoryClaim.borderColorNear 的口径：王国色整体 ×0.90。"""
    return np.array(KINGDOM_ARGB[polity_id], dtype=np.float64) * NEAR_DARKEN


def _lab_pixels(rgb: np.ndarray) -> np.ndarray:
    """一批 sRGB 像素 (N,3) → Lab (N,3)；{@link _rgb_to_lab} 只吃单像素。"""
    lin = _srgb_to_linear(np.asarray(rgb, dtype=np.float64))
    m = np.array([[0.4124564, 0.3575761, 0.1804375],
                  [0.2126729, 0.7151522, 0.0721750],
                  [0.0193339, 0.1191920, 0.9503041]])
    xyz = lin @ m.T
    t = xyz / np.array([0.95047, 1.00000, 1.08883])
    f = np.where(t > 0.008856, np.cbrt(t), 7.787 * t + 16.0 / 116.0)
    return np.stack([116.0 * f[:, 1] - 16.0,
                     500.0 * (f[:, 0] - f[:, 1]),
                     200.0 * (f[:, 1] - f[:, 2])], axis=1)


def _de_pixels(a: np.ndarray, b: np.ndarray) -> np.ndarray:
    """逐像素 CIE76 色差（两路都支持单像素与一批像素）。"""
    a = np.atleast_2d(np.asarray(a, dtype=np.float64))
    b = np.atleast_2d(np.asarray(b, dtype=np.float64))
    return np.linalg.norm(_lab_pixels(a) - _lab_pixels(b), axis=1)


def near_line_gate(on: np.ndarray, off: np.ndarray, polity_ids, tag: str,
                   before: bool, record, results: list):
    """近景单层边界线的门禁：看得见、是该王国色、不同王国分得开、不许回到全白。"""
    polity_ids = list(dict.fromkeys(pid for pid in polity_ids if pid in KINGDOM_ARGB))
    diff = np.abs(on - off).mean(axis=-1) > 8.0
    pixels = int(diff.sum())
    w_area, w_med = _line_width(diff)
    actual = on[diff]
    terrain = off[diff]

    # 每个候选王国的期望合成色（用同像素的关帧当地形底），取最接近的王国做归属。
    deltas = np.stack([_de_pixels(actual, NEAR_ALPHA * _near_line_color(pid) + (1.0 - NEAR_ALPHA) * terrain)
                       for pid in polity_ids], axis=0)
    best_index = deltas.argmin(axis=0)
    best_delta = deltas.min(axis=0)
    # 「近白」= 低饱和 + 够亮：旧的统一提亮线（白混 55% ×1.35）在雪/森林上量出来 sat≈0.07~0.12、
    # 亮度 165~171；王国色线即使压在雪上 sat 也 ≥0.25，不会被误伤。
    near_white = (sat_of(actual) <= 0.22) & ((actual @ LUM) >= 140.0)
    white_share = float(near_white.mean())

    record(pixels > 20000,
           f"{tag}开关差异像素 {pixels} > 20000（关了就不画疆域）",
           hard=False if before else None)
    record(w_area >= 1.5,
           f"{tag}线宽 2A/P {w_area:.1f} px / 逐行中位 {w_med:.1f} px ≥ 1.5",
           hard=False if before else None)
    record(white_share <= NEAR_WHITE_MAX,
           f"{tag}线像素近白占比 {white_share:.1%} ≤ {NEAR_WHITE_MAX:.0%}（不许回到统一白线）",
           hard=False if before else None)

    medians = {}
    for i, pid in enumerate(polity_ids):
        sel = (best_index == i) & (best_delta <= NEAR_DE76_MATCH)
        n = int(sel.sum())
        if n == 0:
            medians[pid] = None
            results.append(f"READ {tag} 王国#{pid} 线像素 0（期望 {NEAR_MIN_KINGDOM_PIXELS}）")
            record(False, f"{tag}王国#{pid} 的线没在画面里出现", hard=False if before else None)
            continue
        medians[pid] = np.median(actual[sel], axis=0)
        results.append(f"READ {tag} 王国#{pid} 线像素 {n} / 期望色ΔE 中位 {float(np.median(best_delta[sel])):.1f}"
                       f" / 线色 RGB(" + ",".join(f"{v:.0f}" for v in np.median(actual[sel], axis=0)) + ")")
        record(n >= NEAR_MIN_KINGDOM_PIXELS and float(np.median(best_delta[sel])) <= NEAR_DE76_MATCH,
               f"{tag}王国#{pid} 线像素 {n} ≥ {NEAR_MIN_KINGDOM_PIXELS} 且贴合王国色（ΔE 中位 "
               f"{float(np.median(best_delta[sel])):.1f} ≤ {NEAR_DE76_MATCH}）",
               hard=False if before else None)

    if len(polity_ids) >= 2:
        pairs = []
        for a in range(len(polity_ids)):
            for b in range(a + 1, len(polity_ids)):
                ma = medians.get(polity_ids[a])
                mb = medians.get(polity_ids[b])
                if ma is None or mb is None:
                    continue
                d = delta_e76(ma, mb)
                pairs.append((polity_ids[a], polity_ids[b], d))
                results.append(f"READ {tag} 王国#{polity_ids[a]}vs#{polity_ids[b]} 线色 ΔE76 {d:.1f}")
        if pairs:
            worst = min(pairs, key=lambda t: t[2])
            record(worst[2] >= NEAR_PAIR_DE76,
                   f"{tag}不同王国线色两两 ΔE76 最小 {worst[2]:.1f} ≥ {NEAR_PAIR_DE76}",
                   hard=False if before else None)
        else:
            results.append(f"READ {tag} 只识别出一种王国，跳过两两ΔE判据")
    results.append(f"READ {tag} 线像素 {pixels} / 近白占比 {white_share:.1%}"
                   f" / 线宽 2A/P {w_area:.2f}px 逐行中位 {w_med:.1f}px")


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

    def const_int(name: str, default: int = 1) -> int:
        value = consts.get(name)
        return int(round(value)) if value is not None else default

    wide = img("01-wide-ortho.png")
    wide_off = img("01b-wide-off.png")
    if wide is not None:
        record(nonblack_ratio(wide) >= 0.99, f"01 俯瞰非黑比例 {nonblack_ratio(wide):.4f} >= 0.99")
        # 「一整块」怎么量：同机位再拍一张把疆域关掉的对照帧（01b），两张图逐像素差分就是
        # 疆域掩膜。不按色相猜——像素视图把颜色吸附到调色板上，同一个王国色压在草/沙/森林上
        # 会变成好几种色相（实拍里橙在草上是 hue 31、在深绿上是 25），任何单一色相窗口都盖不全。
        # 差分里仍会混进行军单位/小人的位移（场景已把模拟速度压到 0，世界时间也已冻结），
        # 所以统计前先用 clean_mask 洗掉散点。
        if wide_off is None:
            record(False, "01 缺少对照帧 01b-wide-off.png，整块度量不了")
        else:
            diff = np.abs(wide - wide_off).mean(axis=-1) > 6.0
            mask = clean_mask(diff, 64)
            px = int(mask.sum())
            record(int(diff.sum()) > 5000,
                   f"01 关掉疆域前后差异像素 {int(diff.sum())} > 5000（疆域确实画在画面里）",
                   hard=True)
            # 整块度/孤洞只出读数，**不当硬门禁**：像素视图把颜色吸附到 5 档调色板上，
            # 同一个王国色压在草/沙/森林/水上会落到不同槽位，色相掩膜必然被切碎；差分帧里还
            # 混着行军单位与小人的位移。实测 02 青绿那块最干净的掩膜也是 132 个连通块、
            # 周长比 10.5——这是调色板与精灵的性质，不是疆域形状。整块度由几何层的
            # TerritoryQuantizeTest / TerritoryBuildCostTest（四边形数 −90.9%）负责。
            results.append(f"READ 01 差异掩膜 {px} 像素（洗掉散点后）/ 原始 {int(diff.sum())} 像素")
            results.append(f"READ 01 连通块 {component_count(mask)} 个 / 最大块占比 "
                           f"{largest_component_share(mask):.3f}（受调色板切碎影响，见脚本注释）")
            results.append(f"READ 01 内部空洞占比 {enclosed_hole_share(mask):.4f} / 边界粗糙度 "
                           f"{perimeter_ratio(mask):.2f}（1.0=光滑圆盘）")
            # 对照帧必须真的把疆域关掉，否则上面的差异全是噪声。拿 01b 的王国色像素比例当证据。
            off_kingdom = int(kingdom_mask(wide_off).sum())
            on_kingdom = int(kingdom_mask(wide).sum())
            record(off_kingdom < on_kingdom,
                   f"01b 对照帧王国色像素 {off_kingdom} < 01 的 {on_kingdom}（疆域确实关掉了）",
                   hard=True)
            results.append(f"READ 01 王国色像素 开 {on_kingdom} / 关 {off_kingdom}")

    teal = img("02-teal-topdown.png")
    if teal is not None:
        record(nonblack_ratio(teal) >= 0.99, f"02 青绿俯视非黑比例 {nonblack_ratio(teal):.4f} >= 0.99")
        tmask = band_mask(teal, TEAL_BAND, TEAL_EXTRA)
        teal_px = int(tmask.sum())
        # 改造前那张图里斜穿画面的青色疆域只有 590 个像素，所以门槛压到 2000：真拍到青色王国的
        # 整块疆域是 4 万像素量级（半径 40 的圆 ≈2500 格 × 16.7 像素/格）。
        record(teal_px > 2000, f"02 青绿色域像素 {teal_px} > 2000（#00A693 的疆域填充可见）")
        #
        # 对比度门槛（报告 §2.3）：青绿疆域 vs 草地底色，要求 dE76 >= 25 且 WCAG 对比度 >= 1.5。
        # 两边都从同一张实拍图里取色：疆域侧取青绿掩膜的均值（TerritoryArtLayer 用 alpha 140
        # 压在地形上，这里量到的就是玩家眼里的那个颜色），底色侧取草地亮槽那一族
        # （像素调色板 GRASS 高槽 #82b552 附近，hue 80~130 / sat 0.35~0.65 / 亮度 120~200）。
        grass = grass_mask(teal)
        if teal_px > 200 and int(grass.sum()) > 500:
            c_teal = np.array([teal[..., i][tmask].mean() for i in range(3)])
            c_grass = np.array([teal[..., i][grass].mean() for i in range(3)])
            de = delta_e76(c_teal, c_grass)
            cr = contrast_ratio(c_teal, c_grass)
            record(de >= 25.0, f"02 青绿 vs 草地 dE76 {de:.1f} >= 25", hard=False if before else None)
            # WCAG 对比度只出读数、不判红：报告 §4.2 那张表里，橙红 1.19 / 紫 1.28 / 黄 1.27，
            # 全部王国色对草地亮槽都到不了 1.5——青绿纯色 #00A693 的相对亮度 L=0.2934、草地亮槽
            # #82b552 是 0.3838，即使 alpha=1 上限也只有 1.26。这条门槛在「亮草地」这个底色上
            # 物理不可达，可辨认性靠 dE76（35.6，旧的 #59C36A 只有 10.9）+ 明暗双层边界保证。
            results.append(f"READ 02 青绿 vs 草地 WCAG 对比度 {cr:.2f}（亮草底上限 1.26，见报告 §4.2）")
            results.append("READ 02 实测色 青绿 RGB(" + ",".join(f"{v:.0f}" for v in c_teal)
                           + ") / 草地 RGB(" + ",".join(f"{v:.0f}" for v in c_grass) + ")")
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
        # 双层边界在浅底上的可辨度（报告 §4.2「浅色边界压在浅色地面上同样消失」）：台面底色取
        # 圆盘像素的中位色（= 疆域填充压在沙/雪槽上的结果），再取圆盘里最暗一层与最亮一层的
        # 均值色，两层里至少一层要和台面底色拉开 WCAG 1.5。台面是单一底色，这里量的就是
        # 「边界 vs 底色」本身，不受地形噪声干扰。
        if int(disc.sum()):
            base = np.median(shot[disc], axis=0)
            crs = []
            for tag, sel in (("dark", shot[disc][lum[disc] < 110.0]),
                             ("bright", shot[disc][lum[disc] > 205.0])):
                if len(sel) > 50:
                    crs.append((tag, contrast_ratio(sel.mean(axis=0), base)))
            if crs:
                tag, best = max(crs, key=lambda kv: kv[1])
                record(best >= 1.5,
                       f"{label}底色双层边界可辨：{tag} vs 台面底色 对比度 {best:.2f} >= 1.5",
                       hard=False if before else None)
                results.append(f"READ {label}台面底色 RGB(" + ",".join(f"{v:.0f}" for v in base)
                               + ") 双层 " + " / ".join(f"{t}={c:.2f}" for t, c in crs))
        results.append(f"READ {label}台面 亮度 {patch_lum:.0f} / 草地 {ring_lum:.0f}"
                       f" / 圆盘内暗像素 {dark} 亮像素 {bright}")
        if f"PATCH_{key}_X" in consts:
            results.append(f"READ {label}台面圆心=({consts.get('PATCH_' + key + '_X')},"
                           f"{consts.get('PATCH_' + key + '_Z')})"
                           f" 台面像素 {int(disc.sum())} / 环像素 {int(ring.sum())}")

    # 高度 A/B：两张同机位图必须有差异（证明切了口径确实重建了疆域）。
    # 拍摄期间 `sim speed 0`，小人不动 ⇒ 负对照是「开关不起作用」的基线：实测差异 0 像素、
    # A/B 可见疆域像素完全相等（10020 / 10020）。改造后同一口径差 3750 像素、A/B 视野内可见
    # 疆域 32298 vs 31614（B 少了 684 像素被地形挡住）。像素层差异只有 2%（沙盘地形基本是平的，
    # 两个口径只在块边缘差 1 格），所以硬判只要求「有差异」，A/B 具体数字交给主人拍板（spec D 档）。
    raw = img("05-height-raw.png")
    rendered = img("06-height-rendered.png")
    if raw is not None and rendered is not None:
        diff = (np.abs(raw - rendered).mean(axis=-1) > 8.0)
        record(int(diff.sum()) > 500,
               f"高度 A/B 差异像素 {int(diff.sum())} > 500（切换高度口径确实重建了疆域）",
               hard=False if before else None)
        km_raw = int(kingdom_mask(raw).sum())
        km_rendered = int(kingdom_mask(rendered).sum())
        denom = max(km_raw, km_rendered, 1)
        rel = abs(km_raw - km_rendered) / denom
        results.append(f"READ 高度口径 A(surfaceYAt) 可见疆域像素 {km_raw} / B(renderedTopYAt) "
                       f"{km_rendered} / 差 {km_raw - km_rendered}（相对变化 {rel:.1%}）")

    # 近景 3D：开/关两张同机位图。Item 166 回修门禁（Item 166 第 5 条）：
    # 线必须还是看得见（差异像素 / 线宽），但不再要求「开帧比关帧亮」——线色已从统一提亮白
    # 换回各自王国色，改判「线色贴合所属王国色、不同王国两两分得开、近白占比不回到白线」。
    near_polity_ids = {
        "近景 3D": [const_int("NEAR_POLITY")],
        "近景 3D 斜线": [const_int("DIAG_POLITY_A"), const_int("DIAG_POLITY_B")],
    }
    for on_name, off_name, tag in (
        ("07-near3d-on.png", "08-near3d-off.png", "近景 3D"),
        ("12-near3d-diagonal-on.png", "13-near3d-diagonal-off.png", "近景 3D 斜线"),
    ):
        paths = [os.path.join(args.dir, n) for n in (on_name, off_name)]
        if not all(os.path.exists(p) for p in paths):
            if tag == "近景 3D":
                record(False, f"缺少截图 {on_name} / {off_name}")
            continue
        on, off = load(paths[0]), load(paths[1])
        results.append(f"READ {tag} 开/关王国色像素 {int(kingdom_mask(on).sum())}"
                       f" / {int(kingdom_mask(off).sum())}")
        near_line_gate(on, off, near_polity_ids[tag], tag, bool(before), record, results)

    # 11：斜线边界局部放大（像素俯视，艺术层双层边界）。只验干净帧 + 出读数；
    # 断口是否消失由几何单测（TerritoryDiagonalBorderTest 的 4 连通分量）负责，像素层不猜色相。
    diag_path = os.path.join(args.dir, "11-diagonal-closeup.png")
    if os.path.exists(diag_path):
        diag = load(diag_path)
        record(nonblack_ratio(diag) >= 0.99,
               f"11 斜线局部非黑比例 {nonblack_ratio(diag):.4f} >= 0.99")
        results.append(f"READ 11 斜线局部王国色像素 {int(kingdom_mask(diag).sum())}"
                       f" / 机位=({consts.get('DIAG_M_X')},{consts.get('DIAG_M_Z')})")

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
