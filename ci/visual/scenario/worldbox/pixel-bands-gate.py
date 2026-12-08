#!/usr/bin/env python3
"""Item 167 像素三档云端判据（只判红绿，读数原样写出来）。

输入（由 pixel-bands-gate.sh 透传）：
  --dir   场景输出目录（含 6 张 -clean.png 与 pixel-readings.txt）
  --out   判据输出目录（写 pixel-bands-gate.txt / summary）
  --repo-root 仓库根（读 ci/visual/lib 里的尺寸常量不用，纯图像分析）

判据：
  1. 六张图都在，非黑比例 ≥ 0.9；
  2. /worldbox view pixel 读数：近段画布 = 屏幕÷4（≠1024）、vhh≈150；中远段画布 1024×1024、
     vhh≈320；最远段画布 1024×1024、vhh≈600 且一格投影 < 1；
  3. 回字：三张回字图按相机投影把世界 64×64 的「外框方环 / 内框方环」映射到屏幕，
     环区与中段留空区的平均色必须拉开（三档都还能认出是回字，不是一坨方块）。
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
from pathlib import Path

SEA_LEVEL = 66.0
TAN_HALF = 0.7954  # spectator 实 fov 77° 的一半角正切（LiveFov 抓的活值）

HUI_X = HUI_Z = 150
OUTER_HALF = 28
INNER_HALF = 12
# 屏幕映射按世界格定义环区：外框环 |dx| 或 |dz| 在 [20,32]；内框环在 [4,12]；
# 中段留空是两条环之间 [12,20]；环心是 |dx|,|dz| < 4。
OUTER_RING = (20.0, 32.0)
INNER_RING = (4.0, 12.0)
GAP = (12.0, 20.0)
CENTER = 4.0
CONTRAST_MIN = 25.0  # 环区与留空区平均 RGB 距离下限


def nonblack(path: Path) -> float:
    from PIL import Image
    import numpy as np
    img = np.asarray(Image.open(path).convert("RGB"), dtype=np.float64)
    luma = 0.2126 * img[..., 0] + 0.7152 * img[..., 1] + 0.0722 * img[..., 2]
    return float((luma > 6.0).mean())


def parse_readings(path: Path) -> dict[str, str]:
    rows: dict[str, str] = {}
    if not path.is_file():
        return rows
    for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
        if "\t" in line:
            k, v = line.split("\t", 1)
            rows[k.strip()] = v.strip()
    return rows


def parse_readout(text: str) -> dict:
    """从 `像素档位 中远段(MID) vhh=320.0 画布=1024x1024 一格投影=1.333px ...` 抠字段。"""
    out: dict = {}
    m = re.search(r"(近段|中远段|最远段)\((NEAR|MID|FAR)\)", text)
    if m:
        out["band_cn"], out["band_id"] = m.group(1), m.group(2)
    m = re.search(r"vhh=(-?\d+(?:\.\d+)?)", text)
    if m:
        out["vhh"] = float(m.group(1))
    m = re.search(r"画布=(\d+)x(\d+)", text)
    if m:
        out["canvas_w"], out["canvas_h"] = int(m.group(1)), int(m.group(2))
    m = re.search(r"一格投影=(-?\d+(?:\.\d+)?)", text)
    if m:
        out["ppc"] = float(m.group(1))
    return out


def sample_region(path: Path, cam_x: float, cam_z: float, vhh: float, w: int, h: int,
                  mask_fn) -> list[list[float]]:
    """把世界格按相机 yaw180 / 正交映射到屏幕，返回 mask 内像素的平均 RGB。"""
    from PIL import Image
    import numpy as np
    img = np.asarray(Image.open(path).convert("RGB"), dtype=np.float64)
    aspect = w / float(h)
    # 屏幕像素 → 世界偏移
    xs = np.arange(w, dtype=np.float64)
    ys = np.arange(h, dtype=np.float64)
    dx = ((xs + 0.5) / w * 2 - 1) * vhh * aspect
    # ndc y = (camZ - z)/vhh → 屏幕 y = (1 - ndc)/2*h → dz = camZ - z 在屏幕上方为正
    dz = vhh * (1.0 - (ys + 0.5) / h * 2)
    # 组合成 (h, w) 的世界偏移网格（numpy 广播：dz 是行、dx 是列）
    dx_grid, dz_grid = np.meshgrid(dx, dz)
    mask = mask_fn(dx_grid, dz_grid)
    if not mask.any():
        return []
    sel = img[mask]
    return [float(sel[..., c].mean()) for c in range(3)]


def ring_mask(dx_grid, dz_grid):
    ax = np.abs(dx_grid)
    az = np.abs(dz_grid)
    outer = ((ax >= OUTER_RING[0] & ax <= OUTER_RING[1]) | (az >= OUTER_RING[0] & az <= OUTER_RING[1]))
    inner = ((ax >= INNER_RING[0] & ax <= INNER_RING[1]) | (az >= INNER_RING[0] & az <= INNER_RING[1]))
    return outer | inner


def gap_mask(dx_grid, dz_grid):
    ax = np.abs(dx_grid)
    az = np.abs(dz_grid)
    return (ax > GAP[0] & ax < GAP[1]) & (az > GAP[0] & az < GAP[1])


def color_distance(a: list[float], b: list[float]) -> float:
    return float(sum((x - y) ** 2 for x, y in zip(a, b)) ** 0.5)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--repo-root", default=".")
    args = ap.parse_args()

    shot_dir = Path(args.dir)
    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)
    lines: list[str] = []
    fails: list[str] = []
    passes: list[str] = []

    def say(text: str) -> None:
        lines.append(text)
        print(text)

    shots = {
        "near": "near-vhh150-huizi-clean.png",
        "mid": "mid-vhh320-huizi-clean.png",
        "far": "far-vhh600-huizi-clean.png",
        "near-city": "near-vhh150-city-clean.png",
        "mid-city": "mid-vhh320-city-clean.png",
        "far-city": "far-vhh600-city-clean.png",
    }
    say("== 0. 图片存在与非黑比例 ==")
    sizes: dict[str, tuple[int, int]] = {}
    for key, name in shots.items():
        path = shot_dir / name
        if not path.is_file():
            fails.append(f"{key}: 缺图 {name}")
            say(f"  [FAIL] {key} 缺图 {name}")
            continue
        from PIL import Image
        w, h = Image.open(path).size
        sizes[key] = (w, h)
        ratio = nonblack(path)
        if ratio < 0.9:
            fails.append(f"{key}: 非黑比例 {ratio:.4f} < 0.9")
            say(f"  [FAIL] {key} {name} 非黑比例 {ratio:.4f} < 0.9")
        else:
            passes.append(f"{key} 非黑比例 {ratio:.4f}")
            say(f"  [ OK ] {key} {name} {w}x{h} 非黑比例 {ratio:.4f}")

    say("== 1. /worldbox view pixel 读数 ==")
    readings = parse_readings(shot_dir / "pixel-readings.txt")
    if not readings:
        fails.append("pixel-readings.txt 缺失或没有读数行")
        say("  [FAIL] 没有 pixel-readings.txt（场景脚本没写读数）")
    expect = {
        "near-vhh150-huizi": {"band": "近段", "vhh": (145.0, 155.0), "canvas": "screen"},
        "mid-vhh320-huizi": {"band": "中远段", "vhh": (315.0, 325.0), "canvas": "1024"},
        "far-vhh600-huizi": {"band": "最远段", "vhh": (595.0, 605.0), "canvas": "1024"},
    }
    for key, want in expect.items():
        text = readings.get(key)
        if not text:
            fails.append(f"{key}: 没有读数行")
            say(f"  [FAIL] {key} 没有读数行")
            continue
        info = parse_readout(text)
        say(f"  {key}：{text}")
        if info.get("band_cn") != want["band"]:
            fails.append(f"{key}: 档位是 {info.get('band_cn')}，期望 {want['band']}")
        vhh = info.get("vhh")
        if vhh is None or not (want["vhh"][0] <= vhh <= want["vhh"][1]):
            fails.append(f"{key}: vhh={vhh} 不在 {want['vhh']}")
        cw, ch = info.get("canvas_w"), info.get("canvas_h")
        if cw is None or ch is None:
            fails.append(f"{key}: 读数里没有画布尺寸")
            continue
        if want["canvas"] == "1024":
            if (cw, ch) != (1024, 1024):
                fails.append(f"{key}: 画布 {cw}x{ch}，期望 1024x1024（世界锁死）")
        else:
            if (cw, ch) == (1024, 1024):
                fails.append(f"{key}: 近段画布成了 1024x1024，应为屏幕÷4")
            else:
                passes.append(f"{key} 画布 {cw}x{ch}（屏幕÷4，非世界锁死）")
        if key.startswith("far"):
            ppc = info.get("ppc")
            if ppc is None or ppc >= 1.0:
                fails.append(f"{key}: 一格投影 {ppc} 没 < 1")
            else:
                passes.append(f"{key} 一格投影 {ppc} < 1")
        if key.startswith("mid"):
            ppc = info.get("ppc")
            if ppc is None:
                fails.append(f"{key}: 读数里没有一格投影")

    say("== 2. 回字三档留存（环区与留空区平均色必须拉开） ==")
    if sizes.get("near") and sizes.get("mid") and sizes.get("far"):
        vhhs = {"near": 150.0, "mid": 320.0, "far": 600.0}
        for key, name in shots.items():
            if not key.endswith("huizi"):
                continue
            path = shot_dir / name
            w, h = sizes[key]
            vhh = vhhs[key.split("-")[0]]
            # 用实际读数里的 vhh 更准（tp 后 fov 换算可能有偏差）
            actual = parse_readout(readings.get(key, "")).get("vhh")
            if actual:
                vhh = actual
            ring = sample_region(path, HUI_X, HUI_Z, vhh, w, h, ring_mask)
            gap = sample_region(path, HUI_X, HUI_Z, vhh, w, h, gap_mask)
            if not ring or not gap:
                fails.append(f"{key}: 屏幕投影范围内没有可采样的环区/留空区（图太小或机位不对）")
                say(f"  [FAIL] {key} 采样不到环区/留空区")
                continue
            dist = color_distance(ring, gap)
            say(f"  {key} vhh={vhh:.1f} 环区 RGB={['%.1f' % v for v in ring]} 留空 RGB={['%.1f' % v for v in gap]} 距离={dist:.1f}")
            if dist < CONTRAST_MIN:
                fails.append(f"{key}: 环区与留空区颜色距离 {dist:.1f} < {CONTRAST_MIN}，看不出回字")
            else:
                passes.append(f"{key} 回字环/留空色差 {dist:.1f}")

    say("")
    say(f"== 判据汇总：通过 {len(passes)} 项，未过 {len(fails)} 项 ==")
    for f in fails:
        say(f"  FAIL: {f}")
    (out_dir / "pixel-bands-gate.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
    if fails:
        (out_dir / "pixel-bands-summary.md").write_text(
            "# Item 167 像素三档门禁\n\n未过：\n" + "\n".join(f"- {f}" for f in fails) + "\n",
            encoding="utf-8")
        return 1
    (out_dir / "pixel-bands-summary.md").write_text(
        "# Item 167 像素三档门禁\n\n全绿。\n" + "\n".join(f"- {p}" for p in passes) + "\n",
        encoding="utf-8")
    return 0


if __name__ == "__main__":
    sys.exit(main())
