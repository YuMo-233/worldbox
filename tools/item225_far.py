#!/usr/bin/env python3
"""Item 225 远景灾害判据：两张同机位 PNG 的读数（受灾区 / 对照区）。

只出数字，不画图：判红绿的是 `ci/visual/scenario/worldbox/item225-far-gate.sh`，
本脚本把「变了多少、变了多狠」算给它。

口径与 `tools/item217_disaster.py` 完全一致（同一套掩膜阈值 12、同一套 changed_ratio / mean_abs），
阈值也照工单**沿用 0.35 / 8.0，不许放宽**：
  changed_ratio  区域内逐像素逐通道相减，任一通道差 > 12 的像素占比（0~1）
  mean_abs       区域内逐通道绝对差的均值（0~255）
  box            像素框 `--box x,y,w,h`，或百分比框 `--frac x,y,w,h`（0~100，相对图宽高）

阈值（写死在下面的常量里，**不按实测结果事后放宽**）：
  受灾区  changed_ratio >= 0.35、mean_abs >= 8.0
  对照区  changed_ratio <= 0.10（未受灾区域，证明不是整屏在变）

用法：
  python3 tools/item225_far.py a.png b.png --label 火 --frac 30,30,40,40 --expect-affected
  python3 tools/item225_far.py a.png b.png --label 对照 --frac 2,35,10,30 --expect-control

退出码：0 = 这一格达标；1 = 不达标；2 = 读不到图 / 尺寸不对 / 参数错。
依赖 numpy + pillow（与 tools/ 下其它判据同一套）。
"""

from __future__ import annotations

import argparse
import sys

import numpy as np

try:
    from PIL import Image
except ImportError:  # pragma: no cover - 只在没装 pillow 的环境里走到
    print("缺 pillow：pip install pillow", file=sys.stderr)
    raise SystemExit(2)

# ---- 阈值：事先写死（沿用 217 的 0.35 / 8.0，工单要求不许放宽）----------------
GATE_CHANGED_RATIO = 0.35           # 受灾区：改动像素占比下限
GATE_MEAN_ABS = 8.0                 # 受灾区：逐通道绝对差均值下限
GATE_CONTROL_CHANGED_RATIO = 0.10   # 对照区：改动像素占比上限（未受灾区域读数必须低）
MASK_THRESHOLD = 12                 # 「这一像素变了」的通道差阈值


def parse_quad(spec: str) -> tuple[float, float, float, float]:
    parts = spec.split(",")
    if len(parts) != 4:
        raise ValueError("要四个数（x,y,w,h）：" + spec)
    values = tuple(float(p) for p in parts)
    if values[2] <= 0 or values[3] <= 0:
        raise ValueError("宽高必须为正：" + spec)
    return values  # type: ignore[return-value]


def to_pixel_box(spec: str, percent: bool, width: int, height: int) -> tuple[int, int, int, int]:
    x, y, w, h = parse_quad(spec)
    if percent:
        x, w = x * width / 100.0, w * width / 100.0
        y, h = y * height / 100.0, h * height / 100.0
    left = int(round(x))
    top = int(round(y))
    box_w = max(1, int(round(w)))
    box_h = max(1, int(round(h)))
    return (left, top, box_w, box_h)


def clip_box(image: Image.Image, box: tuple[int, int, int, int]) -> tuple[int, int, int, int]:
    width, height = image.size
    left = max(0, min(box[0], width - 1))
    top = max(0, min(box[1], height - 1))
    right = max(left + 1, min(box[0] + box[2], width))
    bottom = max(top + 1, min(box[1] + box[3], height))
    return (left, top, right - left, bottom - top)


def load_region(path: str, box: tuple[int, int, int, int]) -> list:
    image = Image.open(path).convert("RGB")
    left, top, width, height = clip_box(image, box)
    crop = image.crop((left, top, left + width, top + height))
    return [np.asarray(crop).astype(np.float64), (left, top, width, height)]


def compare(before: np.ndarray, after: np.ndarray) -> dict:
    if before.shape != after.shape:
        raise ValueError(f"两张图的区域尺寸不同：{before.shape} / {after.shape}")
    diff = np.abs(before - after)
    mask = diff.max(axis=2) > MASK_THRESHOLD
    total = before.shape[0] * before.shape[1]
    changed = int(mask.sum())
    return {
        "pixels": total,
        "changed_pixels": changed,
        "changed_ratio": changed / total,
        "mean_abs": float(diff.mean()),
        "max_abs": float(diff.max()),
    }


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description="Item 225 远景灾害判据读数")
    parser.add_argument("before", help="灾前 / 基准 PNG")
    parser.add_argument("after", help="灾后 PNG")
    parser.add_argument("--label", default="reading", help="这一格读数的名字")
    parser.add_argument("--box", default="", help="像素框 x,y,w,h（默认整图）")
    parser.add_argument("--frac", default="", help="百分比框 x,y,w,h（0~100，默认整图）")
    parser.add_argument("--expect-affected", action="store_true", help="按受灾区阈值判")
    parser.add_argument("--expect-control", action="store_true", help="按对照区阈值判")
    args = parser.parse_args(argv[1:])

    if args.box and args.frac:
        print("--box 与 --frac 只能给一个", file=sys.stderr)
        return 2

    try:
        base_image = Image.open(args.before)
        width, height = base_image.size
        if args.frac:
            box = to_pixel_box(args.frac, True, width, height)
        elif args.box:
            box = to_pixel_box(args.box, False, width, height)
        else:
            box = (0, 0, width, height)
    except (OSError, ValueError) as error:
        print(f"读不到图或框给错了：{error}", file=sys.stderr)
        return 2

    try:
        before, clipped = load_region(args.before, box)
        after, clipped_after = load_region(args.after, box)
        reading = compare(before, after)
    except (OSError, ValueError) as error:
        print(f"比较失败：{error}", file=sys.stderr)
        return 2

    problems: list[str] = []
    verdict = "UNSET"
    if args.expect_affected:
        if reading["changed_ratio"] < GATE_CHANGED_RATIO:
            problems.append(f"changed_ratio {reading['changed_ratio']:.4f} < {GATE_CHANGED_RATIO}")
        if reading["mean_abs"] < GATE_MEAN_ABS:
            problems.append(f"mean_abs {reading['mean_abs']:.2f} < {GATE_MEAN_ABS}")
        verdict = "PASS" if not problems else "FAIL"
    elif args.expect_control:
        if reading["changed_ratio"] > GATE_CONTROL_CHANGED_RATIO:
            problems.append(
                f"changed_ratio {reading['changed_ratio']:.4f} > {GATE_CONTROL_CHANGED_RATIO}（对照区不该动）"
            )
        verdict = "PASS" if not problems else "FAIL"

    note = ("；".join(problems)) if problems else ""
    print(
        f"label={reading_label(args.label)} region={clipped} pixels={reading['pixels']} "
        f"changed_pixels={reading['changed_pixels']} "
        f"changed_ratio={reading['changed_ratio']:.4f} "
        f"mean_abs={reading['mean_abs']:.2f} max_abs={reading['max_abs']:.0f} "
        f"verdict={verdict}" + (f" （{note}）" if note else "")
    )
    return 0 if verdict == "PASS" else 1


def reading_label(label: str) -> str:
    return label.replace(" ", "_")


if __name__ == "__main__":
    sys.exit(main(sys.argv))
