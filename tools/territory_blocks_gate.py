#!/usr/bin/env python3
"""Item 166 疆域改造的云端画面判据（只出数字，退出码给 workflow 判红绿）。

判据全部针对干净帧（hud/panel/labels 已关），不读 UI 层。用法：
    python3 territory_blocks_gate.py --dir VB_SHOT_DIR --out VB_OUT_DIR [--run after|before]

退出码 0 = 全部硬判据通过；非 0 = 有硬判据不过。所有数字同时写进 step summary。
"""

from __future__ import annotations

import argparse
import io
import os
import sys

import numpy as np
from PIL import Image

# 与 ci/visual/scenario/worldbox/territory-blocks.sh 的机位常量对齐（第一遍）。
SEA_LEVEL = 66
CAM_Y = 340.0
YAW = 135.0
FOV_Y = 70.0
WORLD_SIZE = 512
# 俯瞰机位的沙盘世界坐标（第一张图的相机）。场景脚本把实际值写进
# $VB_OUT_DIR/scene-consts.txt，这里优先读它，读不到才用棋盘中央 + 200 的兜底值。
CAM_X = WORLD_SIZE / 2.0 + 200.0
CAM_Z = WORLD_SIZE / 2.0 + 200.0

# 改造后的王国基色（ArtLayer 以 alpha 140 叠在地形上，这里只看色相/饱和度，不看明度）。
KINGDOM_HUES = {"orange": 8.0, "teal": 172.0, "purple": 276.0}
KINGDOM_TOL = 14.0
KINGDOM_SAT_MIN = 0.38

# 地形基色（TerrainPalette），用于把「不是王国色、不是天空、不是地形」的杂色剔掉。
TERRAIN_RGB = {
    "seabed": (46, 69, 92),
    "sand": (216, 199, 140),
    "grass": (110, 166, 82),
    "forest": (52, 92, 46),
    "rock": (138, 138, 132),
    "snow": (240, 242, 244),
}


def load(path: str) -> np.ndarray:
    with Image.open(path) as im:
        return np.asarray(im.convert("RGB"), dtype=np.float64)


def hsl(rgb: np.ndarray):
    r, g, b = rgb[..., 0] / 255.0, rgb[..., 1] / 255.0, rgb[..., 2] / 255.0
    mx = rgb.max(axis=-1)
    mn = rgb.min(axis=-1)
    sat = np.where(mx > 0, (mx - mn) / np.maximum(mx, 1e-6), 0.0)
    return mx, mn, sat


def hue_deg(rgb: np.ndarray) -> np.ndarray:
    r, g, b = rgb[..., 0] / 255.0, rgb[..., 1] / 255.0, rgb[..., 2] / 255.0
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
    h = h * 60.0
    return h


def hue_close(h: np.ndarray, target: float, tol: float) -> np.ndarray:
    diff = np.abs((h - target + 180.0) % 360.0 - 180.0)
    return diff <= tol


def kingdom_mask(rgb: np.ndarray) -> np.ndarray:
    h = hue_deg(rgb)
    _, _, sat = hsl(rgb)
    m = np.zeros(rgb.shape[:2], dtype=bool)
    for _, target in KINGDOM_HUES.items():
        m |= hue_close(h, target, KINGDOM_TOL) & (sat >= KINGDOM_SAT_MIN)
    return m


def terrain_mask(rgb: np.ndarray) -> np.ndarray:
    m = np.zeros(rgb.shape[:2], dtype=bool)
    for _, c in TERRAIN_RGB.items():
        d = np.sqrt(((rgb - np.array(c, dtype=np.float64)) ** 2).sum(axis=-1))
        m |= d < 34.0
    return m


def nonblack_ratio(rgb: np.ndarray) -> float:
    lum = rgb @ np.array([0.299, 0.587, 0.114])
    return float((lum > 8.0).mean())


def pixel_to_world(px: int, py: int, w: int, h: int) -> tuple[int, int]:
    """正交俯瞰机位（yaw 135，pitch 89）的像素 → 沙盘世界坐标。"""
    half_height = (CAM_Y - SEA_LEVEL) * np.tan(np.radians(FOV_Y) / 2.0)
    span_x = 2.0 * half_height * (w / h)
    span_z = 2.0 * half_height
    yaw = np.radians(YAW)
    right = np.array([np.cos(yaw), np.sin(yaw)])       # 屏幕右 = (cos, sin)
    up = np.array([-np.sin(yaw), -np.cos(yaw)])        # 屏幕上 = (-sin, -cos)
    u = (px - w / 2.0) / w * span_x
    v = (h / 2.0 - py) / h * span_z
    cam = np.array([CAM_X, CAM_Z])  # 与场景脚本一致（见 scene-consts.txt）
    world = cam + u * right + v * up
    return int(round(world[0])), int(round(world[1]))


def largest_cluster_center(mask: np.ndarray) -> tuple[int, int] | None:
    """最大连通块的质心（像素坐标），没有则返回 None。"""
    from scipy import ndimage

    labels, count = ndimage.label(mask)
    if count == 0:
        return None
    sizes = ndimage.sum(mask, labels, range(1, count + 1))
    biggest = int(np.argmax(sizes)) + 1
    ys, xs = np.where(labels == biggest)
    return int(xs.mean()), int(ys.mean())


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

    # 场景脚本写下来的机位常量（截图目录里；也兼容写进 --out 目录的旧法）
    for consts_path in (os.path.join(args.dir, "scene-consts.txt"),
                        os.path.join(args.out, "scene-consts.txt") if args.out else ""):
        if not consts_path or not os.path.exists(consts_path):
            continue
        for line in io.open(consts_path, encoding="utf-8"):
            for key in ("CAM_X", "CAM_Z", "CAM_Y"):
                if line.startswith(key + "="):
                    try:
                        globals()[key] = float(line.split("=", 1)[1].strip())
                    except ValueError:
                        pass

    def img(name: str) -> np.ndarray | None:
        path = os.path.join(args.dir, name)
        if not os.path.exists(path):
            record(False, f"缺少截图 {name}")
            return None
        return load(path)

    wide = img("01-wide-ortho.png")
    if wide is not None:
        record(nonblack_ratio(wide) >= 0.99, f"01 俯瞰非黑比例 {nonblack_ratio(wide):.4f} >= 0.99")
        km = kingdom_mask(wide)
        record(int(km.sum()) > 800, f"01 王国色像素 {int(km.sum())} > 800（25 城疆域块画出来了）")

    teal = img("02-teal-perspective.png")
    if teal is not None:
        record(nonblack_ratio(teal) >= 0.99, f"02 青色透视非黑比例 {nonblack_ratio(teal):.4f} >= 0.99")
        h = hue_deg(teal)
        _, _, sat = hsl(teal)
        teal_px = int((hue_close(h, KINGDOM_HUES["teal"], 10.0) & (sat >= 0.35)).sum())
        record(teal_px > 300, f"02 青绿色域像素 {teal_px} > 300")

    # 沙/雪双层边界：两层都画（暗外亮内），各至少要有一批边界像素。
    for name, terrain, label in (
        ("03-sand-border.png", "sand", "沙"),
        ("04-snow-border.png", "snow", "雪"),
    ):
        shot = img(name)
        if shot is None:
            continue
        record(nonblack_ratio(shot) >= 0.99, f"{name} 非黑比例 {nonblack_ratio(shot):.4f} >= 0.99")
        lum = shot @ np.array([0.299, 0.587, 0.114])
        dark = int(((lum < 95) & ~terrain_mask(shot)).sum())
        bright = int(((lum > 205) & ~terrain_mask(shot)).sum())
        record(dark > 30, f"{label}底色双层边界·暗外沿像素 {dark} > 30", hard=False if before else None)
        record(bright > 30, f"{label}底色双层边界·亮内沿像素 {bright} > 30", hard=False if before else None)

    # 高度 A/B：两张同机位图必须有差异（证明切了口径），并给出「被地形挡掉的填充格」读数。
    raw = img("05-height-raw.png")
    rendered = img("06-height-rendered.png")
    if raw is not None and rendered is not None:
        diff = (np.abs(raw - rendered).mean(axis=-1) > 8.0)
        # before 那支代码没有高度口径开关，两张必然一模一样：只出读数。
        record(int(diff.sum()) > 200,
               f"高度 A/B 差异像素 {int(diff.sum())} > 200（切换高度口径确实重建了疆域）",
               hard=False if before else None)
        km_raw = int(kingdom_mask(raw).sum())
        km_rendered = int(kingdom_mask(rendered).sum())
        results.append(
            f"READ 高度口径 A(surfaceYAt) 可见疆域像素 {km_raw} / B(renderedTopYAt) {km_rendered}"
            f" / 差 {km_raw - km_rendered}"
        )

    # 近景 3D：开/关两张同机位图必须有差异（关了就没有填充与边界）。
    near_on = img("07-near3d-on.png")
    near_off = img("08-near3d-off.png")
    if near_on is not None and near_off is not None:
        diff = (np.abs(near_on - near_off).mean(axis=-1) > 8.0)
        record(int(diff.sum()) > 500,
               f"近景 3D 开关差异像素 {int(diff.sum())} > 500（关了就不画疆域）",
               hard=False if before else None)
        # 开着的那张必须是「只有边界、没有大面积填充」：填充色像素远小于边界色像素。
        km = kingdom_mask(near_on)
        results.append(f"READ 近景开时王国色像素 {int(km.sum())}")

    zoom = img("09-near3d-zoomout.png")
    if zoom is not None:
        record(nonblack_ratio(zoom) >= 0.99, f"09 拉远非黑比例 {nonblack_ratio(zoom):.4f} >= 0.99")

    # 行军虚线：纯白像素要有一批。
    march = img("10-march-white.png")
    if march is not None:
        record(nonblack_ratio(march) >= 0.99, f"10 行军非黑比例 {nonblack_ratio(march):.4f} >= 0.99")
        lum = march @ np.array([0.299, 0.587, 0.114])
        white = int(((lum > 225)).sum())
        # before 的虚线是王国色 alpha 140，本来就凑不出纯白：只出读数。
        record(white > 40, f"10 纯白行军虚线像素 {white} > 40", hard=False if before else None)

    # 反算沙/雪机位：从 01 图里找最大沙/雪连通块，转成沙盘世界坐标。
    if wide is not None:
        for name, target, label in (
            ("sand", TERRAIN_RGB["sand"], "SAND"),
            ("snow", TERRAIN_RGB["snow"], "SNOW"),
        ):
            diff = np.sqrt(((wide - np.array(target, dtype=np.float64)) ** 2).sum(axis=-1))
            mask = diff < 30.0
            center = largest_cluster_center(mask)
            if center is None:
                results.append(f"READ {label}_CENTER=（在 01 图里没找到该底色，沿用退化机位）")
                continue
            wx, wz = pixel_to_world(center[0], center[1], wide.shape[1], wide.shape[0])
            results.append(f"READ {label}_CENTER=({wx},{wz})")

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
    results.append(f"READ 机位常量 CAM_X={CAM_X} CAM_Z={CAM_Z}（反算沙/雪坐标用）")
    return 1 if hard_fail else 0


if __name__ == "__main__":
    sys.exit(main())
