#!/usr/bin/env python
"""item 184：读一张「名牌开 / 名牌关」同机位差分图，量出飘带名牌的结构读数。

判据（工单 §验收③）：

1. 掩膜：两图逐通道绝对差的最大值 > DIFF_THRESHOLD 的像素（时间已冻结，差异只来自名牌）。
2. 认牌：8 连通块里面积 >= MIN_AREA、外接框 w∈W_RANGE、h∈H_RANGE、宽高比 >= ASPECT_MIN。
   飘带牌高度固定 20 牌面像素（参考距离处 ≈25 设备像素），宽度随文字长度自适应，
   所以尺寸区间比 g167_plate_shape.py 里矩形/胶囊那套窄、矮。
3. **单行**：牌框内「饱和像素」（max-min >= SAT，王国色文字 + 王国色纹章盘面）
   逐行统计，行段数量 == 1。城牌原来有两行（城名 / 兵力），现在必须只有一行。
4. **文字色 = 王国色**：饱和像素里占比最高的量化颜色，要求不是近白近灰
   （max-min >= 50）；打印它的 RGB。
5. **牌高**：外接框 h（设备像素）与牌框内饱和像素的垂直跨度。
6. **飘带形状**：首行宽 / 最大行宽（左端圆 + 右端尖角，应 <= 0.9）；
   左端内收量、右端收尖量（诊断用，不判红）。

用法：
    python tools/item184_plate_readings.py <名牌开.png> --off <名牌关.png> [--json] [--require]
退出码：0 = 读数算出来（不加 --require 时永远 0）；加 --require 时
        1 = 缺图/尺寸不一致，3 = 没认到牌，4 = 不是单行，5 = 文字不是王国色。
"""

from __future__ import annotations

import argparse
import json
import sys

import numpy as np
from PIL import Image

DIFF_THRESHOLD = 12
MIN_AREA = 1200
W_RANGE = (40, 400)
H_RANGE = (14, 80)
ASPECT_MIN = 1.5
SAT = 40                      # 饱和下限：王国色文字 / 纹章盘 vs 近黑的牌身
INK_MIN = 100                 # 文字笔画亮度下限：牌身是王国色 ×0.25（各通道 <= 63），100 以上只可能是文字/图标
ROW_GAP = 1                   # 行段之间允许的空行数
QUANT = 32                    # 颜色量化格子
KINGDOM_MIN_SPREAD = 50       # 王国色判据：max(RGB) - min(RGB)


def load(path: str):
    with Image.open(path) as image:
        return np.asarray(image.convert("RGB"), dtype=np.int16)


def components(mask: np.ndarray):
    """8 连通标号。有 scipy 就用（快），没有就用纯 numpy 的栈式漫水。"""
    try:
        from scipy import ndimage
        labels, count = ndimage.label(mask, structure=np.ones((3, 3)))
        return labels, int(count)
    except ImportError:
        pass
    labels = np.zeros(mask.shape, dtype=np.int32)
    height, width = mask.shape
    count = 0
    ys, xs = np.nonzero(mask)
    for start_y, start_x in zip(ys.tolist(), xs.tolist()):
        if labels[start_y, start_x]:
            continue
        count += 1
        stack = [(start_y, start_x)]
        labels[start_y, start_x] = count
        while stack:
            y, x = stack.pop()
            for dy in (-1, 0, 1):
                ny = y + dy
                if ny < 0 or ny >= height:
                    continue
                for dx in (-1, 0, 1):
                    nx = x + dx
                    if nx < 0 or nx >= width:
                        continue
                    if mask[ny, nx] and not labels[ny, nx]:
                        labels[ny, nx] = count
                        stack.append((ny, nx))
    return labels, count


def row_bands(row_counts: np.ndarray, gap: int = ROW_GAP) -> int:
    """把「有内容的行」合并成段数（段间空行 <= gap 视为同一段）。"""
    bands = 0
    empty_run = 0
    in_band = False
    for count in row_counts:
        if count > 0:
            empty_run = 0
            if not in_band:
                bands += 1
                in_band = True
        else:
            if in_band:
                empty_run += 1
                if empty_run > gap:
                    in_band = False
    return bands


def measure_plate(mask: np.ndarray, x0: int, y0: int, x1: int, y1: int, area: int,
                  colored: np.ndarray, rgb: np.ndarray):
    h = y1 - y0
    w = x1 - x0
    # 飘带轮廓的行宽（差分掩膜，含深色牌身与描边）：量左端半圆 / 右端尖角 / 首行宽比。
    widths = []
    lefts = []
    rights = []
    for y in range(h):
        xs = np.nonzero(mask[y0 + y, x0:x1])[0]
        if xs.size:
            widths.append(int(xs.size))
            lefts.append(int(xs[0]))
            rights.append(int(xs[-1]))
        else:
            widths.append(0)
            lefts.append(0)
            rights.append(0)
    nz = [i for i, value in enumerate(widths) if value > 0]
    max_row_w = max(widths) if widths else 0
    middle = nz[len(nz) // 2] if nz else 0
    # 左端是半圆 → 首/末行往里收、最左列出现在中段；右端是尖角 → 中间最外、上下收进来
    left_inset = int(lefts[0] - lefts[middle]) if nz else 0
    right_inset = int(rights[middle] - rights[0]) if nz else 0

    # 文字区：横向 30%～97%（避开左侧纹章盘）、纵向 18%～85%（避开顶边 2px 王国色亮条）。
    # 只统计落在差分掩膜里的亮像素 —— 不然牌外的天空/草地也会被当成文字。
    # 牌身是王国色 ×0.25（各通道 <= 63），亮像素即文字笔画（含旧版白字）。
    tx0 = x0 + int(round(w * 0.30))
    tx1 = x0 + max(tx0 - x0 + 1, int(round(w * 0.97)))
    ty0 = y0 + int(round(h * 0.18))
    ty1 = y0 + max(ty0 - y0 + 1, int(round(h * 0.85)))
    text_region = rgb[ty0:ty1, tx0:tx1]
    ink_mask = (text_region.max(axis=2) >= INK_MIN) & mask[ty0:ty1, tx0:tx1]
    ink_rows = ink_mask.sum(axis=1)
    line_bands = row_bands(ink_rows)
    ink_rows_nz = np.nonzero(ink_rows > 0)[0]
    ink_span = int(ink_rows_nz[-1] - ink_rows_nz[0] + 1) if ink_rows_nz.size else 0
    colors = text_region[ink_mask]
    if colors.shape[0]:
        bucket = colors // QUANT                       # 0..(steps-1)
        steps = 256 // QUANT
        flat = bucket[:, 0] * steps * steps + bucket[:, 1] * steps + bucket[:, 2]
        counts = np.bincount(flat.astype(np.int64), minlength=steps ** 3)
        top_colors = []
        for index in np.argsort(counts)[::-1][:3]:
            if counts[index] == 0:
                continue
            # flat 的编码顺序是 r*steps² + g*steps + b，解码必须同序
            r = int(index) // (steps * steps)
            rem = int(index) % (steps * steps)
            g = rem // steps
            b = rem % steps
            top_colors.append([int(r * QUANT + QUANT // 2), int(g * QUANT + QUANT // 2),
                               int(b * QUANT + QUANT // 2), int(counts[index])])
        dominant = top_colors[0][:3] if top_colors else None
        kingdom = (dominant is not None
                   and max(dominant) - min(dominant) >= KINGDOM_MIN_SPREAD)
        ink = int(colors.shape[0])
    else:
        top_colors = []
        dominant = None
        kingdom = False
        ink = 0
    crest_ink = int(colored[y0:y1, x0:x0 + max(1, int(w * 0.3))].sum())
    return {
        "x": int(x0), "y": int(y0), "w": int(w), "h": int(h), "area": int(area),
        "top_ratio": round(widths[0] / max_row_w, 3) if max_row_w else None,
        "max_row_w": int(max_row_w),
        "left_inset_px": left_inset,
        "right_taper_px": right_inset,
        "line_bands": int(line_bands),
        "one_line": bool(line_bands == 1),
        "ink_px": ink,
        "ink_span_px": ink_span,
        "dominant_rgb": list(dominant) if dominant else None,
        "text_is_kingdom_color": bool(kingdom),
        "crest_ink_px": crest_ink,
        "top_colors": top_colors,
        "rows_with_ink": int(ink_rows_nz.size),
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("on")
    parser.add_argument("--off", required=True)
    parser.add_argument("--json", action="store_true")
    parser.add_argument("--require", action="store_true",
                        help="判红绿：不满足单行 / 王国色就退非零")
    args = parser.parse_args()

    try:
        on = load(args.on)
        off = load(args.off)
    except OSError as error:
        print(f"读图失败：{error}", file=sys.stderr)
        if args.require:
            print(json.dumps({"verdict": False, "reason": "missing image"}, ensure_ascii=False))
        return 1
    if on.shape != off.shape:
        print(f"两图尺寸不一致：{on.shape} vs {off.shape}", file=sys.stderr)
        return 1
    diff = np.abs(on - off).max(axis=2)
    mask = diff > DIFF_THRESHOLD
    labels, count = components(mask)
    saturation = (on.max(axis=2) - on.min(axis=2)) >= SAT
    plates = []
    for index in range(1, count + 1):
        blob = labels == index
        area = int(blob.sum())
        if area < MIN_AREA:
            continue
        ys, xs = np.nonzero(blob)
        x0, x1 = int(xs.min()), int(xs.max()) + 1
        y0, y1 = int(ys.min()), int(ys.max()) + 1
        h = y1 - y0
        w = x1 - x0
        if not (W_RANGE[0] <= w <= W_RANGE[1]):
            continue
        if not (H_RANGE[0] <= h <= H_RANGE[1]):
            continue
        if w / max(1, h) < ASPECT_MIN:
            continue
        plates.append(measure_plate(blob, x0, y0, x1, y1, area, saturation, on))
    plates.sort(key=lambda plate: (-plate["area"], plate["y"], plate["x"]))
    one_line = all(plate["one_line"] for plate in plates) if plates else False
    kingdom = all(plate["text_is_kingdom_color"] for plate in plates) if plates else False
    verdict = bool(plates and one_line and kingdom)
    report = {
        "on": args.on,
        "off": args.off,
        "plates": plates,
        "plate_count": len(plates),
        "one_line": one_line,
        "kingdom_colored_text": kingdom,
        "verdict": verdict,
    }
    if args.json:
        print(json.dumps(report, ensure_ascii=False))
    else:
        print(f"== item184 名牌读数：{len(plates)} 块牌，单行={one_line}，王国色文字={kingdom}，"
              f"verdict={verdict} ==")
        for plate in plates:
            print(f"  x={plate['x']} y={plate['y']} w={plate['w']} h={plate['h']} "
                  f"面积={plate['area']} 行段={plate['line_bands']} "
                  f"文字色RGB={plate['dominant_rgb']} 字高={plate['ink_span_px']} "
                  f"首行/最大行宽={plate['top_ratio']} 左端内收={plate['left_inset_px']}px "
                  f"右端收尖={plate['right_taper_px']}px 纹章像素={plate['crest_ink_px']}")
    if not args.require:
        return 0
    if not plates:
        print("【红】没认到名牌（尺寸区间 40~400 × 14~80 设备像素）")
        return 3
    if not one_line:
        print("【红】有牌不是单行（饱和像素的行段数 > 1）")
        return 4
    if not kingdom:
        print("【红】有牌的文字不是王国色（最高占比颜色 max-min < 50）")
        return 5
    print("【绿】所有牌单行 + 王国色文字")
    return 0


if __name__ == "__main__":
    sys.exit(main())
