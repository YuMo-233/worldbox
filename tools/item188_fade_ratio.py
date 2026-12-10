#!/usr/bin/env python
"""item 188：同机位三档「开 / 关」混合比例，证明距离淡出单调（并证沙盘正交段不衰减）。

**为什么不用「盒内平均绝对差分」**：那个量是 `alpha × |牌面色 − 背景色|`。背景亮度一帧一个样
（近景踩草地、远景踩雪或天空），数值会随场景翻，跟 alpha 不成正比——item 188 第二轮云跑就是这样
假红的：远景帧 75.43 反超近景 88.21 的一半。

**成品口径**：同一张「开」帧里，牌身像素满足 `on = a·C + (1 − a)·off`，`C` 是牌身不透明时的颜色。
`C` 用 `01-near`（近景，`a` 恒 1.00，`nameplateFadeNearBlocks = 60` 以内在 41 格）的牌身中位色标定，
之后每档算 `a = median((off − on) / (off − C))`。`a` 就是这个距离档牌面「还留几成」，与背景亮度无关。

只取牌身上半（`h/5 ~ h/2`，避开顶边王国色细条与下沿两条压暗黑带）且「把背景压暗」的像素，
亮像素（文字 / 皇冠 / 眼白）一律排掉；`C` 与各档用同一套掩码，前后可比。

判据（**只看趋势，不比绝对值**）：
  1. 单调：`near ≥ mid ≥ far`，且 `far` 至少比 `mid` 再低 0.02；
  2. 档位：`mid ≤ 0.75 × near`、`far ≤ 0.50 × near`（对应「60 格起淡、160 格最虚」）；
  3. 沙盘正交段（`05-ortho`）：`a = 1.00 ± 0.05`，俯瞰不衰减。

`--expect flat` 是**改前基线**的另一套期望值：三档齐平（mid 差 ≤ 0.10、far/沙盘差 ≤ 0.15），
并且 after 的判据在这份产物上必须不成立 —— 改前没有淡出代码，拿 after 判据跑它必然全红，
但那是「没有周边功能」，不是产品缺陷，所以 before 只证「没有衰减」这一条。

用法：
    python tools/item188_fade_ratio.py --shots <shots 目录> [--tsv item188-diag.tsv] [--expect fade|flat]
退出码：0 = 全部成立；1 = 有档对不上；2 = 缺图 / 缺牌框 / 牌身像素太少。
"""

from __future__ import annotations

import argparse
import os
import re
import sys

import numpy as np
from PIL import Image

# 本机 Git Bash 的 stdout 是 GBK：云端 UTF-8 无碍，本机直接 print 会撞 UnicodeEncodeError。
try:
    sys.stdout.reconfigure(errors="replace")
    sys.stderr.reconfigure(errors="replace")
except (AttributeError, ValueError):
    pass

PLATE_RE = re.compile(r"#(\d+) (城|军) (-?\d+)/(-?\d+) (\d+)x(\d+)( 首)?")
GUI_RE = re.compile(r"GUI×(\d+)")

NEAR, MID, FAR, ORTHO = "01-near", "03-mid", "04-far", "05-ortho"

MID_MAX_RATIO = 0.75
FAR_MAX_RATIO = 0.50
MONOTONE_MARGIN = 0.02
ORTHO_TOLERANCE = 0.05
NEAR_MIN = 0.90

# 改前对照（`--expect flat`）的容差：三档必须「差不多相等」，1.0 附近的浮点偏差给到
# 0.10~0.15（这块用 mid/far 基准的偏差在真实改前产物上量到 2%~12%，同一套掩码下稳定）。
MID_FLAT_TOL = 0.10
FAR_FLAT_TOL = 0.15
ORTHO_FLAT_TOL = 0.15


def plate_box(tsv: str) -> dict[str, tuple[int, int, int, int]]:
    """诊断行 → 每帧首都牌的设备像素矩形。没有「首」标记的帧（改前分支）退回最大的一块城牌。"""
    boxes: dict[str, tuple[int, int, int, int]] = {}
    with open(tsv, encoding="utf-8", errors="replace") as handle:
        for line in handle:
            name, _, diag = line.rstrip("\n").partition("\t")
            matches = list(PLATE_RE.finditer(diag))
            cities = [m for m in matches if m.group(2) == "城"]
            if not cities:
                continue
            capitals = [m for m in cities if m.group(7)]
            pick = max(capitals or cities, key=lambda m: int(m.group(5)) * int(m.group(6)))
            gui = GUI_RE.search(diag)
            scale = int(gui.group(1)) if gui else 1
            boxes[name] = (int(pick.group(3)) * scale, int(pick.group(4)) * scale,
                           int(pick.group(5)) * scale, int(pick.group(6)) * scale)
    return boxes


def body_pixels(shots: str, frame: str, box: tuple[int, int, int, int]):
    """牌身上半的 (开, 关) 像素对；返回 None 表示缺图。"""
    on_path = os.path.join(shots, f"{frame}-on.png")
    off_path = os.path.join(shots, f"{frame}-off.png")
    if not (os.path.exists(on_path) and os.path.exists(off_path)):
        return None
    on = np.asarray(Image.open(on_path).convert("RGB"), dtype=np.float64)
    off = np.asarray(Image.open(off_path).convert("RGB"), dtype=np.float64)
    x, y, w, h = box
    top = y + max(1, h // 5)
    bottom = y + max(2, h // 2)
    if bottom <= top or w <= 2 or bottom > on.shape[0] or x + w > on.shape[1]:
        return None
    o = on[top:bottom, x:x + w].reshape(-1, 3)
    b = off[top:bottom, x:x + w].reshape(-1, 3)
    lum_o = o.mean(axis=1)
    lum_b = b.mean(axis=1)
    mask = ((lum_b - lum_o) > 6) & (lum_o < 200) & (lum_b > 30)
    if int(mask.sum()) < 40:
        return None
    return o[mask], b[mask]


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--shots", required=True, help="截图目录（含 <帧名>-on.png / -off.png）")
    parser.add_argument("--tsv", default=None, help="item188-diag.tsv（默认取截图目录下的）")
    parser.add_argument("--expect", choices=["fade", "flat"], default="fade",
                        help="fade = after 分支：越远越淡（默认）；flat = 改前基线：三档齐平（无衰减）")
    args = parser.parse_args()

    tsv = args.tsv or os.path.join(args.shots, "item188-diag.tsv")
    if not os.path.exists(tsv):
        print(f"【红】读不到诊断行 {tsv}", file=sys.stderr)
        return 2
    boxes = plate_box(tsv)

    frames = (NEAR, MID, FAR, ORTHO)
    missing = [frame for frame in frames if frame not in boxes]
    if missing:
        print(f"【红】诊断行里没有牌框：{'、'.join(missing)}", file=sys.stderr)
        return 2

    near_pixels = body_pixels(args.shots, NEAR, boxes[NEAR])
    if near_pixels is None:
        print(f"【红】{NEAR}：缺图或缺牌身像素（拿不到不透明基准 C）", file=sys.stderr)
        return 2
    near_on, near_off = near_pixels
    # 不透明基准：近景（a 恒 1.00）牌身的中位色。牌身颜色与距离、缩放无关，可以跨帧复用。
    base = np.median(near_on, axis=0)

    measurements: dict[str, tuple[float, int]] = {}
    for frame in frames:
        pixels = body_pixels(args.shots, frame, boxes[frame])
        if pixels is None:
            print(f"【红】{frame}：缺图或缺牌身像素", file=sys.stderr)
            return 2
        on, off = pixels
        numerator = (off - on).mean(axis=1)
        denominator = np.maximum(1.0, off.mean(axis=1) - base.mean())
        estimate = numerator / denominator
        estimate = estimate[(estimate > -1.0) & (estimate < 2.0)]
        if estimate.size < 40:
            print(f"【红】{frame}：可用牌身像素只有 {estimate.size} 个", file=sys.stderr)
            return 2
        measurements[frame] = (float(np.median(estimate)), int(estimate.size))

    near = measurements[NEAR][0]
    mid = measurements[MID][0]
    far = measurements[FAR][0]
    ortho = measurements[ORTHO][0]
    print(f"== item188 整块牌：同机位开/关混合比例（期望 {'齐平 / 无衰减' if args.expect == 'flat' else '越远越淡'}；"
          f"基准 C = 01-near 牌身 {np.round(base, 1).tolist()}）==")
    for frame in frames:
        value, count = measurements[frame]
        ratio = value / near if near > 0 else 0.0
        note = ""
        if frame == NEAR:
            note = "  ← 基准（应 1.00）"
        elif frame == ORTHO:
            note = "  ← 沙盘俯瞰，应 1.00（不衰减）"
        print(f"  {frame:<10} a={value:.3f}（近景的 {ratio * 100:.0f}%）牌身像素={count:>4}{note}")

    problems: list[str] = []
    if near < NEAR_MIN:
        problems.append(f"近景基准 a={near:.3f} < {NEAR_MIN:.2f}（01-near 应全实，机位没怼到城边？）")

    if args.expect == "flat":
        # 改前对照：**没有衰减**才是对的。三档（含沙盘）必须差不多相等，
        # 并且 after 的淡出判据在这份产物上必须不成立，否则这条对照没意义。
        if abs(mid - near) > MID_FLAT_TOL:
            problems.append(f"中途档和近景不一致：{mid:.3f} 与 {near:.3f} 差 {abs(mid - near):.3f} "
                            f"> {MID_FLAT_TOL}")
        if abs(far - near) > FAR_FLAT_TOL:
            problems.append(f"远景档和近景不一致：{far:.3f} 与 {near:.3f} 差 {abs(far - near):.3f} "
                            f"> {FAR_FLAT_TOL}")
        if abs(ortho - near) > ORTHO_FLAT_TOL:
            problems.append(f"沙盘正交帧和近景不一致：{ortho:.3f} 与 {near:.3f} 差 "
                            f"{abs(ortho - near):.3f} > {ORTHO_FLAT_TOL}")
        if far <= near * FAR_MAX_RATIO:
            problems.append(f"对照组竟然也淡了：远景 {far:.3f} 已低于近景的 {FAR_MAX_RATIO:.0%}"
                            f"（{near * FAR_MAX_RATIO:.3f}），改前基线不该有衰减")
        if problems:
            print("【红】改前基线不该有衰减，但读数对不上齐平：" + "；".join(problems))
            return 1
        print(f"【绿】改前基线没有衰减：{near:.3f} / {mid:.3f} / {far:.3f} / 沙盘 {ortho:.3f} 齐平"
              f"（after 判据在这份产物上不成立）")
        return 0

    if not (mid <= near * MID_MAX_RATIO):
        problems.append(f"中途档没变淡：{mid:.3f} 高于近景 {near:.3f} 的 {MID_MAX_RATIO:.0%}")
    if not (far <= near * FAR_MAX_RATIO):
        problems.append(f"远景档没明显变淡：{far:.3f} 高于近景 {near:.3f} 的 {FAR_MAX_RATIO:.0%}")
    if not (far <= mid - MONOTONE_MARGIN):
        problems.append(f"不单调：远景 {far:.3f} 没比中途 {mid:.3f} 再低 {MONOTONE_MARGIN}")
    if abs(ortho - 1.0) > ORTHO_TOLERANCE:
        problems.append(f"沙盘俯瞰该恒 1.00，实际 {ortho:.3f}")

    if problems:
        print("【红】整块牌淡出趋势不成立：" + "；".join(problems))
        return 1
    print(f"【绿】越远越淡：{near:.3f} → {mid:.3f} → {far:.3f}；沙盘俯瞰 {ortho:.3f}（不衰减）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
