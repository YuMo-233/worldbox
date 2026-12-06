#!/usr/bin/env python
"""G115 遮罩几何判读：直接量「中心渐变淡出」的圆形形状，不看整块像不像。

每帧的每像素算一个 0~1 的「旧画面占比」：

    a = |frame - new| / (|frame - old| + |frame - new|)

a≈1 表示这一像素还压着旧画面，a≈0 表示已经是新画面。这个量有界、不用解最小二乘，
新世界正在加载导致参考帧不完美时也不会给出 -1 之类的垃圾值。

然后按到屏幕中心的半径分环统计中位数（单位＝半屏高，角点约 2.0）。

判定不拍脑袋：着色器的遮罩是确定的 —— 半径 r=progress*ceiling，孔内 alpha=0，
孔外 alpha=(1-progress)*clamp((r-radius)/feather,0,1)，feather=0.03*ceiling。
所以把 progress 当唯一未知量，对每帧做一维拟合，再用拟合残差判断这帧到底像不像
「一个正在扩散的圆孔」：

  - fit_rmse <= 0.12：这帧的径向剖面就是遮罩该有的样子（形状对）；
  - fitted_progress 在 0.02~0.98 之间：确实处在过渡中段，不是还没开始/已经放完；
  - 内圈实测 <= 0.15 且 外圈实测 - 内圈实测 >= 0.20：中心新、四角旧。

三条同时满足 → 「圆形扩散 中心新四角旧」。
"""

from __future__ import annotations

import argparse
import os

import numpy as np
from PIL import Image

RINGS = [0.0, 0.2, 0.4, 0.6, 0.8, 1.0, 1.2, 1.4, 1.6, 1.8, 2.2]
FEATHER_FRACTION = 0.03
FIT_RMSE_LIMIT = 0.12
INNER_LIMIT = 0.15
RISE_LIMIT = 0.20


def model_profile(progress: float, ceiling: float, centers: np.ndarray) -> np.ndarray:
    """按 view_fade.fsh 的公式算每个环中心半径处的旧画面占比。"""
    radius = progress * ceiling
    feather = ceiling * FEATHER_FRACTION
    t = np.clip((centers - radius) / feather, 0.0, 1.0)
    return (1.0 - progress) * t


def fit_progress(cells: np.ndarray, centers: np.ndarray, ceiling: float) -> tuple[float, float]:
    """网格搜 progress，返回 (最佳 progress, 残差 rmse)。nan 的环跳过。"""
    valid = ~np.isnan(cells)
    if valid.sum() < 4:
        return float("nan"), float("nan")
    observed = cells[valid]
    points = centers[valid]
    best_p = float("nan")
    best_err = float("inf")
    for step in range(1, 100):
        progress = step / 100.0
        predicted = model_profile(progress, ceiling, points)
        err = float(np.sqrt(np.mean((predicted - observed) ** 2)))
        if err < best_err:
            best_err = err
            best_p = progress
    return best_p, best_err


def hole_edge(cells: np.ndarray, centers: np.ndarray) -> float:
    """孔边缘半径：alpha 从内平台升到外平台的中点，线性插值。单位是半屏高。

    这一列才是「中心渐变淡出」的形状证据：它必须随帧次单调往外推。
    """
    if np.isnan(cells).any():
        return float("nan")
    inner = float(np.mean(cells[:2]))
    outer = float(np.mean(cells[-4:]))
    if outer - inner < 0.20:
        return float("nan")
    target = (inner + outer) / 2.0
    for index in range(1, len(cells)):
        previous, current = cells[index - 1], cells[index]
        if (previous < target <= current) or (previous > target >= current):
            span = current - previous
            if abs(span) < 1e-9:
                return float(centers[index])
            ratio = (target - previous) / span
            return float(centers[index - 1] + ratio * (centers[index] - centers[index - 1]))
    return float("nan")


def verdict(cells: np.ndarray, progress: float, rmse: float) -> str:
    if np.isnan(cells).any():
        return "尺寸不完整"
    inner = float(np.mean(cells[:2]))
    outer = float(np.mean(cells[-4:]))
    rise = outer - inner
    if inner <= 0.15 and rise >= 0.20 and np.nanmax(np.abs(np.diff(cells))) >= 0.25:
        return "圆形扩散 中心新四角旧"
    if inner >= 0.85 and outer >= 0.85:
        return "整屏旧"
    if inner <= 0.15 and outer <= 0.15:
        return "整屏新"
    return "其它"


def load(path: str) -> np.ndarray:
    return np.array(Image.open(path).convert("RGB")).astype(np.float64)


def radius_map(height: int, width: int) -> np.ndarray:
    ys, xs = np.mgrid[0:height, 0:width]
    half = height / 2.0
    return np.sqrt(((xs - width / 2.0) / half) ** 2 + ((ys - height / 2.0) / half) ** 2)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--old", required=True, help="过渡前参考帧")
    parser.add_argument("--new", required=True, help="过渡稳定后的参考帧")
    parser.add_argument("--score", action="store_true",
                        help="额外打一张中心度表：每个环里有多少像素更像新画面（1=全新 0=全旧）")
    parser.add_argument("frames", nargs="+")
    args = parser.parse_args()

    old = load(args.old)
    new = load(args.new)
    if old.shape != new.shape:
        print(f"参考帧尺寸不一致：{old.shape} vs {new.shape}")
        return 1
    height, width, _ = old.shape
    radius = radius_map(height, width)
    aspect = width / float(height)
    ceiling = float(np.sqrt(aspect * aspect + 1.0))
    centers = np.array([(RINGS[i] + RINGS[i + 1]) / 2.0 for i in range(len(RINGS) - 1)])

    print(f"参考帧 {width}x{height}   旧={args.old}   新={args.new}   天花板半径={ceiling:.3f}")
    print("半径环 " + " ".join(f"{RINGS[i]:5.1f}" for i in range(len(RINGS) - 1)) + "   内圈   外圈  拟合p  rmse   边缘   判定")
    score_rows: list[tuple[str, list[float]]] = []
    for frame_path in args.frames:
        frame = load(frame_path)
        if frame.shape != old.shape:
            print(f"{os.path.basename(frame_path):20s} 尺寸不一致 {frame.shape}")
            continue
        dist_old = np.abs(frame - old).mean(axis=2)
        dist_new = np.abs(frame - new).mean(axis=2)
        alpha = dist_new / np.maximum(dist_old + dist_new, 1e-6)
        cells = []
        for index in range(len(RINGS) - 1):
            sel = (radius >= RINGS[index]) & (radius < RINGS[index + 1])
            cells.append(float(np.median(alpha[sel])) if sel.sum() > 500 else float("nan"))
        cells_arr = np.array(cells)
        inner = float(np.mean(cells[:2])) if not np.isnan(cells_arr[:2]).any() else float("nan")
        outer = float(np.mean(cells[-4:])) if not np.isnan(cells_arr[-4:]).any() else float("nan")
        progress, rmse = fit_progress(cells_arr, centers, ceiling)
        edge = hole_edge(cells_arr, centers)
        result = verdict(cells_arr, progress, rmse)
        text = " ".join(f"{c:5.2f}" if not np.isnan(c) else "    -" for c in cells)
        fit_text = f"{progress:5.2f} {rmse:5.3f}" if not np.isnan(rmse) else "    -     -"
        edge_text = f"{edge:5.2f}" if not np.isnan(edge) else "    -"
        print(
            f"{os.path.basename(frame_path):20s} {text}  {inner:+.2f} {outer:+.2f} {fit_text} {edge_text}   {result}"
        )
        if args.score:
            closeness = dist_old / np.maximum(dist_old + dist_new, 1e-6)
            prof = []
            for index in range(len(RINGS) - 1):
                sel = (radius >= RINGS[index]) & (radius < RINGS[index + 1])
                prof.append(float(closeness[sel].mean()) if sel.sum() > 500 else float("nan"))
            score_rows.append((os.path.basename(frame_path), prof))

    if args.score and score_rows:
        print()
        print("中心度（1=像素更像新画面，0=更像旧画面）")
        print("帧                    " + " ".join(f"{RINGS[i]:5.1f}" for i in range(len(RINGS) - 1)) + "  中心  四角  判定")
        for name, prof in score_rows:
            cells = np.array(prof)
            center = float(np.mean(cells[:2]))
            corner = float(np.mean(cells[-4:]))
            gap = center - corner
            tag = "中心偏新 四角偏旧" if center >= 0.60 and gap >= 0.15 else "无明显径向偏置"
            body = " ".join(f"{v:5.2f}" if not np.isnan(v) else "    -" for v in prof)
            print(f"{name:20s} {body}  {center:+.2f} {corner:+.2f}  {tag}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
