#!/usr/bin/env python3
"""Item 384 Phase A 门禁：俯瞰高度视差（同一机位关 / 开两张图）。"""
from __future__ import annotations

import argparse
import math
from pathlib import Path

import numpy as np
from PIL import Image

SEA_LEVEL = 66.0
VHH = 320.0
CAM_X = CAM_Z = 512.0
PPB = (480.0 / 2.0) / VHH  # 0.75 像素/格；实际用 h/2 重算，见 screen_xy
PARALLAX = 0.00088

# 标签, 世界 x, 世界 z, Δh（顶点 y - 海平面）, 屏幕半径备注
MARKERS = [
    ("M8", 112, 512, 8),
    ("M16", 912, 512, 16),
    ("M24", 845, 733, 24),
    ("C0", 512, 512, 24),
]


def load_rgb(path: Path) -> np.ndarray:
    return np.asarray(Image.open(path).convert("RGB"), dtype=np.float64)


def grid(w: int, h: int):
    xs = np.arange(w, dtype=np.float64) + 0.5
    ys = np.arange(h, dtype=np.float64) + 0.5
    return np.meshgrid(xs, ys)


def screen_xy(wx: float, wz: float, w: int, h: int) -> tuple[float, float]:
    ppb = (h / 2.0) / VHH
    return (w / 2.0 + (wx - CAM_X) * ppb, h / 2.0 + (wz - CAM_Z) * ppb)


def water_mask(img: np.ndarray) -> np.ndarray:
    r, g, b = img[..., 0], img[..., 1], img[..., 2]
    return ((b - r) > 35.0) & (b > 110.0)


def marker_mask(img: np.ndarray, cx: float, cy: float, radius: float = 17.0) -> np.ndarray:
    h, w, _ = img.shape
    X, Y = grid(w, h)
    roi = ((X - cx) ** 2 + (Y - cy) ** 2) <= radius * radius
    return roi & (~water_mask(img))


def top_mask(img: np.ndarray, cx: float, cy: float, seed: np.ndarray,
             radius: float = 17.0) -> np.ndarray:
    """只取平台顶面：颜色贴近关图中心点；排除视差拉出来的平台侧面和相邻地形。"""
    h, w, _ = img.shape
    X, Y = grid(w, h)
    roi = ((X - cx) ** 2 + (Y - cy) ** 2) <= radius * radius
    near = np.abs(img - seed).max(axis=2) <= 10.0
    return roi & (~water_mask(img)) & near

def centroid(mask: np.ndarray, w: int, h: int):
    n = int(mask.sum())
    if n == 0:
        return None, 0
    X, Y = grid(w, h)
    return (float(X[mask].mean()), float(Y[mask].mean())), n


def nonblack(img: np.ndarray) -> float:
    luma = 0.2126 * img[..., 0] + 0.7152 * img[..., 1] + 0.0722 * img[..., 2]
    return float((luma > 6.0).mean())


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", default="build/cloud-parallax/shots")
    ap.add_argument("--out", default="build/cloud-parallax")
    args = ap.parse_args()
    shot_dir = Path(args.dir)
    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)

    checks: list[tuple[str, bool, str]] = []
    lines: list[str] = []

    def check(name: str, ok: bool, detail: str) -> None:
        ok = bool(ok)
        checks.append((name, ok, detail))
        lines.append(("%s %s: %s" % ("PASS" if ok else "FAIL", name, detail)))
        print(lines[-1], flush=True)

    off_path = shot_dir / "parallax-off.png"
    on_path = shot_dir / "parallax-on.png"
    if not off_path.is_file() or not on_path.is_file():
        check("图片齐全", False, "缺 parallax-off.png 或 parallax-on.png（%s）" % shot_dir)
        return finish(out_dir, checks, lines)

    off = load_rgb(off_path)
    on = load_rgb(on_path)
    h, w, _ = off.shape
    check("两图尺寸一致", off.shape == on.shape, "%dx%d vs %dx%d" % (w, h, on.shape[1], on.shape[0]))
    check("画面非黑", nonblack(off) >= 0.9 and nonblack(on) >= 0.9,
          "off=%.3f on=%.3f" % (nonblack(off), nonblack(on)))

    readings_file = shot_dir / "fx-readings.txt"
    readings = readings_file.read_text(encoding="utf-8", errors="replace") if readings_file.is_file() else ""
    check("视差开关读数", ("parallax=0.00000" in readings) and ("parallax=0.00088" in readings),
          "fx-readings.txt 同时含关 0.00000 与开 0.00088")

    results: dict[str, dict] = {}
    for tag, wx, wz, dh in MARKERS:
        cx, cy = screen_xy(wx, wz, w, h)
        seed = off[int(round(cy)), int(round(cx))]
        c_off, n_off = centroid(top_mask(off, cx, cy, seed), w, h)
        c_on, n_on = centroid(top_mask(on, cx, cy, seed), w, h)
        if c_off is None or c_on is None:
            check(tag + " 平台可识别", False, "n_off=%d n_on=%d" % (n_off, n_on))
            continue
        dx = c_on[0] - c_off[0]
        dy = c_on[1] - c_off[1]
        dist = math.hypot(dx, dy)
        rx = cx - w / 2.0
        ry = cy - h / 2.0
        r_px = math.hypot(rx, ry)
        expected = PARALLAX * dh * r_px
        dot = ((dx * rx + dy * ry) / r_px) if r_px > 1e-6 else 0.0
        results[tag] = dict(dh=dh, r_px=r_px, expected=expected, dist=dist,
                            dx=dx, dy=dy, dot=dot, n_off=n_off, n_on=n_on)
        check(tag + " 平台可识别", n_off >= 40 and n_on >= 40,
              "px off=%d on=%d 期望位移=%.2fpx 实测=%.2fpx（dx=%.2f dy=%.2f）"
              % (n_off, n_on, expected, dist, dx, dy))
        if r_px > 1.0:
            check(tag + " 位移沿径向外推", dot > 0.0, "径向分量=%.2fpx" % dot)
            check(tag + " 位移符合公式", abs(dist - expected) <= 1.5,
                  "实测=%.2fpx 期望=%.2fpx 误差=%.2fpx" % (dist, expected, dist - expected))

    if all(k in results for k in ("M8", "M16", "M24", "C0")):
        d8 = results["M8"]["dist"]
        d16 = results["M16"]["dist"]
        d24 = results["M24"]["dist"]
        dc = results["C0"]["dist"]
        check("Δh=24 屏边位移 ∈ [4,7]px", 4.0 <= d24 <= 7.0, "%.2fpx" % d24)
        check("中心标记 ≤ 1px", dc <= 1.0, "%.2fpx" % dc)
        check("三高度单调", (d16 > d8 + 0.5) and (d24 > d16 + 0.5),
              "Δh8=%.2f Δh16=%.2f Δh24=%.2f" % (d8, d16, d24))
    else:
        check("视差三断言", False, "平台识别不全")

    # 海面：取 M8 水盆的纯水环带（半径 10~13px，避开平台侧面和盆边），视差关/开应逐像素不变。
    cx, cy = screen_xy(112, 512, w, h)
    X, Y = grid(w, h)
    ring = ((X - cx) ** 2 + (Y - cy) ** 2 >= 10.0 ** 2) & ((X - cx) ** 2 + (Y - cy) ** 2 <= 13.0 ** 2)
    sea_mask = ring & water_mask(off)
    n_sea = int(sea_mask.sum())
    if n_sea >= 100:
        diff = np.abs(on[sea_mask] - off[sea_mask])
        mean_diff = float(diff.mean())
        max_diff = float(diff.max())
        check("海面像素位移 0px", mean_diff <= 0.5 and max_diff <= 3.0,
              "水环 %d px，关/开平均差=%.3f 最大差=%.1f（位移 0px）" % (n_sea, mean_diff, max_diff))
    else:
        check("海面像素位移 0px", False, "纯水环取样不足：%d px" % n_sea)

    return finish(out_dir, checks, lines)


def finish(out_dir: Path, checks, lines) -> int:
    ok = all(c[1] for c in checks)
    verdict = "PASS" if ok else "FAIL"
    txt = ["parallax_gate verdict=%s" % verdict] + lines
    (out_dir / "parallax-gate.txt").write_text("\n".join(txt) + "\n", encoding="utf-8")
    summary = ["## Item 384 Phase A 视差门禁：%s" % verdict, ""] + ["- " + l for l in lines]
    (out_dir / "parallax-summary.md").write_text("\n".join(summary) + "\n", encoding="utf-8")
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(main())
