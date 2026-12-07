#!/usr/bin/env python3
"""G167：用同机位「名牌开 / 名牌关」两图差分，判定世界空间名牌的形状（胶囊 vs 矩形）。

用法：
    python tools/g167_plate_shape.py <名牌开.png> --off <名牌关.png> [--json]

判据（全部写在 docs/reports/nameplate-shape.md 与 GATES.md G167 一节）：

1. 掩膜：两图逐通道绝对差的最大值 > DIFF_THRESHOLD(12) 的像素。
   时间已冻结（/time set 6000 + doDaylightCycle false + 创造/旁观），所以差异只来自名牌。
2. 连通块：8 邻域，过滤面积 < MIN_AREA(400)。
3. 认牌：w∈[100,420]、h∈[28,130]、宽高比∈[2.0,6.0]；其余大块（右侧 HUD 信息面板等）不算牌。
4. 形状判据（主）：top_ratio = 掩膜首行宽度 / 该块最大行宽。
   - 胶囊（军队）两端半圆内收，首行只有直边段宽：理论 118/162 = 0.728，实测 0.757；
   - 矩形（城市）每行等宽：实测 1.000。
   <= CAPSULE_TOP_MAX(0.85) -> CAPSULE；>= RECT_TOP_MIN(0.98) -> RECTANGLE；否则 AMBIGUOUS。
5. 顶部两角覆盖率（辅）：corner patch 边长 = max(3, round(h*0.10))，内缩 1px。
   矩形四角落在牌身里 -> 覆盖率 1.00；胶囊四角是背景 -> 0.00。
6. 文字区像素：牌框内缩 3px 的 x∈[+0.14w,+0.80w]、y∈[+0.10h,+0.58h]，
   统计三通道都 >= TEXT_MIN(200) 的像素；必须 > 0（字没被形状裁掉）。

退出码：0 = 两块牌都判出形状且文字区非空；3 = 没找到牌；4 = 判不出/文字区为空。
"""

from __future__ import annotations

import argparse
import json
import sys

import numpy as np
from PIL import Image
from scipy import ndimage

DIFF_THRESHOLD = 12
MIN_AREA = 400
W_RANGE = (100, 420)
H_RANGE = (28, 130)
ASPECT_RANGE = (2.0, 6.0)
CAPSULE_TOP_MAX = 0.85
RECT_TOP_MIN = 0.98
TEXT_MIN = 200


def load(path: str) -> np.ndarray:
    return np.asarray(Image.open(path).convert("RGB")).astype(np.int16)


def coverage_mask(on: np.ndarray, off: np.ndarray) -> np.ndarray:
    if on.shape != off.shape:
        raise SystemExit(f"两张图尺寸不同：{on.shape} vs {off.shape}")
    return np.abs(on - off).max(axis=2) > DIFF_THRESHOLD


def components(mask: np.ndarray) -> list[dict]:
    labels, count = ndimage.label(mask, structure=np.ones((3, 3), dtype=int))
    out = []
    for index in range(1, count + 1):
        ys, xs = np.where(labels == index)
        if len(xs) < MIN_AREA:
            continue
        x0, x1, y0, y1 = int(xs.min()), int(xs.max()), int(ys.min()), int(ys.max())
        out.append(
            {
                "area": int(len(xs)),
                "x0": x0,
                "y0": y0,
                "x1": x1,
                "y1": y1,
                "w": x1 - x0 + 1,
                "h": y1 - y0 + 1,
            }
        )
    out.sort(key=lambda b: -b["area"])
    return out


def is_plate(blob: dict) -> bool:
    return (
        W_RANGE[0] <= blob["w"] <= W_RANGE[1]
        and H_RANGE[0] <= blob["h"] <= H_RANGE[1]
        and ASPECT_RANGE[0] <= blob["w"] / blob["h"] <= ASPECT_RANGE[1]
    )


def row_widths(mask: np.ndarray, blob: dict) -> list[int]:
    """每行掩膜的最左..最右跨度（掩膜内部允许有洞，跨度仍贴外轮廓）。"""
    widths = []
    for y in range(blob["y0"], blob["y1"] + 1):
        xs = np.where(mask[y, blob["x0"] : blob["x1"] + 1])[0]
        widths.append(int(xs.max() - xs.min() + 1) if len(xs) else 0)
    return widths


def corner_coverage(mask: np.ndarray, blob: dict) -> dict:
    """顶部两个角 patch 的掩膜覆盖率（底部一行常被弱对比吃掉，故只看顶角）。"""
    size = max(3, round(min(blob["w"], blob["h"]) * 0.10))
    x0, y0, x1, y1 = blob["x0"] + 1, blob["y0"] + 1, blob["x1"] - 1, blob["y1"] - 1
    tl = mask[y0 : y0 + size, x0 : x0 + size]
    tr = mask[y0 : y0 + size, x1 - size + 1 : x1 + 1]
    return {
        "patch": size,
        "top_left": round(float(tl.mean()), 3),
        "top_right": round(float(tr.mean()), 3),
    }


def text_pixels(on: np.ndarray, blob: dict) -> int:
    """牌面文字区（名字 + 兵力行）里的亮像素数。"""
    inset = 3
    x0 = blob["x0"] + inset + int(0.14 * blob["w"])
    x1 = blob["x0"] + inset + int(0.80 * blob["w"])
    y0 = blob["y0"] + inset + int(0.10 * blob["h"])
    y1 = blob["y0"] + inset + int(0.58 * blob["h"])
    patch = on[y0:y1, x0:x1]
    bright = (patch >= TEXT_MIN).all(axis=2)
    return int(bright.sum())


def classify(widths: list[int]) -> tuple[str, float]:
    present = [w for w in widths if w > 0]
    if not present:
        return "AMBIGUOUS", 0.0
    widest = max(present)
    # 抗锯齿/弱对比会留下 1~2 px 的假首行（正交机位实测到过），跳过只取第一条真实行
    while present and present[0] < 0.2 * widest:
        present.pop(0)
    if not present:
        return "AMBIGUOUS", 0.0
    top = present[0] / widest
    if top <= CAPSULE_TOP_MAX:
        return "CAPSULE", round(top, 3)
    if top >= RECT_TOP_MIN:
        return "RECTANGLE", round(top, 3)
    return "AMBIGUOUS", round(top, 3)


def describe(path_on: str, path_off: str) -> dict:
    on, off = load(path_on), load(path_off)
    mask = coverage_mask(on, off)
    blobs = [b for b in components(mask) if is_plate(b)]
    report = {
        "image": path_on,
        "off": path_off,
        "size": [int(on.shape[1]), int(on.shape[0])],
        "diff_pixels": int(mask.sum()),
        "plates": [],
    }
    for blob in blobs:
        widths = row_widths(mask, blob)
        shape, top_ratio = classify(widths)
        corners = corner_coverage(mask, blob)
        report["plates"].append(
            {
                "bbox": [blob["x0"], blob["y0"], blob["x1"], blob["y1"]],
                "size": [blob["w"], blob["h"]],
                "area": blob["area"],
                "shape": shape,
                "top_ratio": top_ratio,
                "max_row_width": max(widths),
                "first_row_width": next((w for w in widths if w), 0),
                "corners": corners,
                "text_pixels": text_pixels(on, blob),
            }
        )
    return report


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("on")
    parser.add_argument("--off", required=True)
    parser.add_argument("--json", action="store_true")
    parser.add_argument(
        "--expect",
        help="期望的形状数量，如 CAPSULE:1,RECTANGLE:2；给了就按它判，"
        "否则默认要求恰好 1 块胶囊 + 至少 1 块矩形（旧机位的老规矩）",
    )
    parser.add_argument(
        "--min",
        help="最少形状数量，如 CAPSULE:1,RECTANGLE:2（只要求不少于，多出来的牌不算错）；"
        "沙盘世界会自己演进，可见牌数会变，拍前断言的脚本用这个而不是 --expect",
    )
    args = parser.parse_args()
    # --json 时给人看的结论一律走 stderr，stdout 只留纯 JSON（取证脚本要 json.loads 它）
    emit = (lambda *a, **k: print(*a, file=sys.stderr, **k)) if args.json else print

    report = describe(args.on, args.off)
    plates = report["plates"]
    if args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        print(f"图: {report['size'][0]}x{report['size'][1]}，覆盖像素 {report['diff_pixels']}")
        for plate in plates:
            c = plate["corners"]
            print(
                f"  bbox=({plate['bbox'][0]},{plate['bbox'][1]})-({plate['bbox'][2]},{plate['bbox'][3]})"
                f" {plate['size'][0]}x{plate['size'][1]} 面积={plate['area']}"
                f" 形状={plate['shape']} 顶行宽比={plate['top_ratio']}"
                f" (首行 {plate['first_row_width']} / 最大 {plate['max_row_width']})"
                f" 顶角=({c['top_left']},{c['top_right']}) 文字亮像素={plate['text_pixels']}"
            )
        if not plates:
            print("没找到任何牌形状的连通块（阈值、机位或画面是否变动？）")

    if not plates:
        return 3
    ok = all(p["shape"] != "AMBIGUOUS" and p["text_pixels"] > 0 for p in plates)
    if args.expect:
        want = {}
        for item in args.expect.split(","):
            name, _, count = item.partition(":")
            want[name.strip()] = int(count)
        got = {}
        for plate in plates:
            got[plate["shape"]] = got.get(plate["shape"], 0) + 1
        if ok and got == want:
            emit(f"结论：PASS，形状计数 {got} 与期望一致")
            return 0
        emit(f"结论：FAIL，形状计数 {got}，期望 {want}")
        return 4
    if args.min:
        want_min = {}
        for item in args.min.split(","):
            name, _, count = item.partition(":")
            want_min[name.strip()] = int(count)
        got = {}
        for plate in plates:
            got[plate["shape"]] = got.get(plate["shape"], 0) + 1
        short = {k: v for k, v in want_min.items() if got.get(k, 0) < v}
        if ok and not short:
            emit(f"结论：PASS，形状计数 {got} 不少于 {want_min}")
            return 0
        emit(f"结论：FAIL，形状计数 {got}，至少要 {want_min}")
        return 4
    shapes = sorted(p["shape"] for p in plates)
    capsules = shapes.count("CAPSULE")
    if ok and capsules == 1 and "RECTANGLE" in shapes:
        emit(f"结论：PASS，胶囊 {capsules} 块 + 矩形 {shapes.count('RECTANGLE')} 块")
        return 0
    emit(f"结论：FAIL，读数 = {[ (p['shape'], p['text_pixels']) for p in plates ]}")
    return 4


if __name__ == "__main__":
    sys.exit(main())
