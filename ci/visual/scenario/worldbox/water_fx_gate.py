#!/usr/bin/env python3
"""Item 384 Phase A 门禁：水体基础着色（波纹高光 / 深浅分档 / 岸线泡沫 / 边界衔接）。"""
from __future__ import annotations

import argparse
from pathlib import Path

import numpy as np
from PIL import Image

VHH = 320.0
CAM_X = CAM_Z = 512.0


def load_rgb(path: Path) -> np.ndarray:
    return np.asarray(Image.open(path).convert("RGB"), dtype=np.float64)


def luma(img: np.ndarray) -> np.ndarray:
    return 0.2126 * img[..., 0] + 0.7152 * img[..., 1] + 0.0722 * img[..., 2]


def screen_xy(wx: float, wz: float, w: int, h: int) -> tuple[float, float]:
    ppb = (h / 2.0) / VHH
    return (w / 2.0 + (wx - CAM_X) * ppb, h / 2.0 + (wz - CAM_Z) * ppb)


def disk_mask(w: int, h: int, cx: float, cy: float, radius: float) -> np.ndarray:
    xs = np.arange(w, dtype=np.float64) + 0.5
    ys = np.arange(h, dtype=np.float64) + 0.5
    X, Y = np.meshgrid(xs, ys)
    return ((X - cx) ** 2 + (Y - cy) ** 2) <= radius * radius


def nonblack(img: np.ndarray) -> float:
    return float((luma(img) > 6.0).mean())


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", default="build/cloud-water-fx/shots")
    ap.add_argument("--out", default="build/cloud-water-fx")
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

    names = ["water-off.png", "water-depth.png", "water-ripple.png", "water-foam.png", "water-on.png"]
    missing = [n for n in names if not (shot_dir / n).is_file()]
    if missing:
        check("图片齐全", False, "缺：%s（%s）" % (", ".join(missing), shot_dir))
        return finish(out_dir, checks, lines)

    imgs = {n: load_rgb(shot_dir / n) for n in names}
    off = imgs["water-off.png"]
    h, w, _ = off.shape
    check("五图尺寸一致", all(im.shape == off.shape for im in imgs.values()),
          "%dx%d" % (w, h))
    check("画面非黑", all(nonblack(im) >= 0.9 for im in imgs.values()),
          " ".join("%s=%.3f" % (n[:-4], nonblack(im)) for n, im in imgs.items()))

    readings_file = shot_dir / "fx-readings.txt"
    readings = readings_file.read_text(encoding="utf-8", errors="replace") if readings_file.is_file() else ""
    check("开关读数齐全",
          ("water ripple on" in readings or "ripple=1" in readings)
          and ("water depth on" in readings or "depth=1" in readings)
          and ("water foam on" in readings or "foam=1" in readings),
          "fx-readings.txt 记录了 ripple/depth/foam 状态")

    # 1) 波纹：盘外海环左侧条带（屏幕 x 18..41, y 150..330）亮度提升。
    strip = (slice(150, 330), slice(18, 42))
    l_off = luma(off[strip])
    l_rip = luma(imgs["water-ripple.png"][strip])
    delta = l_rip - l_off
    frac_bright = float((delta >= 8.0).mean())
    mean_delta = float(delta.mean())
    max_delta = float(delta.max())
    check("波纹高光可见", frac_bright >= 0.15 and mean_delta >= 2.0 and max_delta >= 20.0,
          "提亮≥8 像素占比=%.3f 平均提升=%.1f 最大提升=%.1f" % (frac_bright, mean_delta, max_delta))

    # 2) 深浅：浅水盆 (796,632,顶64) vs 深水盆 (236,392,底40)，读 depth 图。
    depth_img = imgs["water-depth.png"]
    shallow_cx, shallow_cy = screen_xy(796, 632, w, h)
    deep_cx, deep_cy = screen_xy(236, 392, w, h)
    shallow_mask = disk_mask(w, h, shallow_cx, shallow_cy, 10.0)
    deep_mask = disk_mask(w, h, deep_cx, deep_cy, 12.0)
    shallow_luma = float(np.median(luma(depth_img)[shallow_mask]))
    deep_luma = float(np.median(luma(depth_img)[deep_mask]))
    diff_luma = shallow_luma - deep_luma
    check("深浅分档亮度差 ∈ [8,30]", 8.0 <= diff_luma <= 30.0,
          "浅水亮度=%.1f 深水亮度=%.1f 差=%.1f" % (shallow_luma, deep_luma, diff_luma))

    # 3) 棋盘边界衔接：贴边浅水盆与盘外海环（同为浅档）取样均值应一致（depth 图，无泡沫干扰）。
    inside = depth_img[228:252, 46:58]
    outside = depth_img[228:252, 26:38]
    mean_in = inside.reshape(-1, 3).mean(axis=0)
    mean_out = outside.reshape(-1, 3).mean(axis=0)
    chan_diff = np.abs(mean_in - mean_out)
    check("棋盘边界水域无断口", float(chan_diff.max()) <= 4.0,
          "内=%s 外=%s 最大通道差=%.2f"
          % (np.round(mean_in, 1).tolist(), np.round(mean_out, 1).tolist(), float(chan_diff.max())))

    # 4) 岸线泡沫：浅水盆（岸线格）相对 depth 图的白色提亮像素。
    foam_cx, foam_cy = shallow_cx, shallow_cy
    foam_mask = disk_mask(w, h, foam_cx, foam_cy, 14.0)
    l_depth = luma(imgs["water-depth.png"])[foam_mask]
    l_foam = luma(imgs["water-foam.png"])[foam_mask]
    fdelta = l_foam - l_depth
    foam_frac = float((fdelta >= 20.0).mean())
    foam_max = float(fdelta.max()) if fdelta.size else 0.0
    check("岸线泡沫白边可见", foam_frac >= 0.05 and foam_max >= 40.0,
          "提亮≥20 像素占比=%.3f 最大提升=%.1f" % (foam_frac, foam_max))

    # 5) 全开图相对全关图有变化（任何一项生效）。
    all_delta = float(np.abs(imgs["water-on.png"] - off).mean())
    check("全开图有可见变化", all_delta >= 0.5, "平均绝对差=%.2f" % all_delta)

    return finish(out_dir, checks, lines)


def finish(out_dir: Path, checks, lines) -> int:
    ok = all(c[1] for c in checks)
    verdict = "PASS" if ok else "FAIL"
    txt = ["water_fx_gate verdict=%s" % verdict] + lines
    (out_dir / "water-fx-gate.txt").write_text("\n".join(txt) + "\n", encoding="utf-8")
    summary = ["## Item 384 Phase A 水体门禁：%s" % verdict, ""] + ["- " + l for l in lines]
    (out_dir / "water-fx-summary.md").write_text("\n".join(summary) + "\n", encoding="utf-8")
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(main())
