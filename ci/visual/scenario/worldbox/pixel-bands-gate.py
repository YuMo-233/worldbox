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

try:
    import numpy as np
    from PIL import Image
except ImportError as exc:  # 云端 gate 外壳会先 pip 装 numpy/pillow；装不上要明说
    print(f"【判据缺依赖】{exc}")
    raise

SEA_LEVEL = 66.0
TAN_HALF = 0.7954  # spectator 实 fov 77° 的一半角正切（LiveFov 抓的活值）

HUI_X = HUI_Z = 512
OUTER_HALF = 32
INNER_HALF = 16
# 屏幕映射按世界格定义环区，几何跟着场景脚本的方框回字走：
#   外框 64×64 粗 8 → 环带 max(|dx|,|dz|) ∈ [24,32]；中缝 [16,24]；
#   内框 32×32 粗 8 → [8,16]；中心 16×16 留空（<8）。
# 第 1、2 节那 11 条判据的量法与阈值（CONTRAST_MIN 等）一字未动，只是几何常量对齐新回字。
OUTER_RING = (24.0, 32.0)
INNER_RING = (8.0, 16.0)
GAP = (16.0, 24.0)
CENTER = 8.0
CONTRAST_MIN = 25.0  # 环区与留空区平均 RGB 距离下限


def nonblack(path: Path) -> float:
    img = np.asarray(Image.open(path).convert("RGB"), dtype=np.float64)
    luma = 0.2126 * img[..., 0] + 0.7152 * img[..., 1] + 0.0722 * img[..., 2]
    return float((luma > 6.0).mean())


def parse_readings(path: Path) -> dict[str, str]:
    """读数文件一行一条：`标签<TAB>…日志原文…`；日志原文里可能夹换行，接到同一条上。"""
    rows: dict[str, str] = {}
    if not path.is_file():
        return rows
    current: str | None = None
    for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
        if "\t" in line:
            label, _, rest = line.partition("\t")
            current = label.strip()
            rows.setdefault(current, "")
            rows[current] += rest + "\n"
        elif current is not None:
            rows[current] += line + "\n"
    return rows


def parse_readout(text: str) -> dict:
    """从 `像素档位 中远段(MID) vhh=320.0 画布=1024x1024 一格投影=1.333px ...` 抠字段。"""
    out: dict = {}
    # 一条记录里可能夹着命令回显与多行日志：以最后一条「像素档位」为准
    hits = [m for m in re.finditer(r"像素档位[^\n]*", text)]
    if hits:
        text = hits[-1].group(0)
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


def world_grids(vhh: float, w: int, h: int):
    """屏幕像素 → 世界偏移（相对相机中心，单位：格）。相机 yaw 180 / 正交俯视。"""
    aspect = w / float(h)
    xs = np.arange(w, dtype=np.float64)
    ys = np.arange(h, dtype=np.float64)
    dx = ((xs + 0.5) / w * 2 - 1) * vhh * aspect  # 屏幕右 = +X
    dz = vhh * ((ys + 0.5) / h * 2 - 1)           # 屏幕上边 = -Z（ndc.y = 1 - 2*(py+0.5)/h，dz = -ndc.y*vhh）
    return np.meshgrid(dx, dz)


def region_counts(vhh: float, w: int, h: int) -> tuple[int, int]:
    dx_grid, dz_grid = world_grids(vhh, w, h)
    return int(ring_mask(dx_grid, dz_grid).sum()), int(gap_mask(dx_grid, dz_grid).sum())


def sample_region(path: Path, vhh: float, w: int, h: int, mask_fn) -> list[float]:
    """把世界格按相机 yaw180 / 正交映射到屏幕，返回 mask 内像素的平均 RGB。"""
    img = np.asarray(Image.open(path).convert("RGB"), dtype=np.float64)
    dx_grid, dz_grid = world_grids(vhh, w, h)
    mask = mask_fn(dx_grid, dz_grid)
    if not mask.any():
        return []
    sel = img[mask]
    return [float(sel[..., c].mean()) for c in range(3)]


def ring_mask(dx_grid, dz_grid):
    ax = np.abs(dx_grid)
    az = np.abs(dz_grid)
    outer = (((ax >= OUTER_RING[0]) & (ax <= OUTER_RING[1]))
             | ((az >= OUTER_RING[0]) & (az <= OUTER_RING[1])))
    inner = (((ax >= INNER_RING[0]) & (ax <= INNER_RING[1]))
             | ((az >= INNER_RING[0]) & (az <= INNER_RING[1])))
    return outer | inner


def gap_mask(dx_grid, dz_grid):
    ax = np.abs(dx_grid)
    az = np.abs(dz_grid)
    return ((ax > GAP[0]) & (ax < GAP[1])) & ((az > GAP[0]) & (az < GAP[1]))


def color_distance(a: list[float], b: list[float]) -> float:
    return float(sum((x - y) ** 2 for x, y in zip(a, b)) ** 0.5)


# ---- 第 3 节用：点采样 / 双线性 / 直线剖面 ----
# 回字几何（世界格，相机中心 = 回字中心）：
#   外框 64×64 粗 8 → 环带 max(|dx|,|dz|) ∈ [24,32]；中缝 [16,24]；
#   内框 32×32 粗 8 → [8,16]；中心 16×16 留空（<8）。
# 圆形笔刷沿环心线串出来的圆弧环，直边只跨 ±15.5 格（r=4 的包络），过不了「四边贯通到 |x|≥22」。
SQUARE_BAND_PTS = [(28, 0), (-28, 0), (0, 28), (0, -28),
                   (28, 28), (28, -28), (-28, 28), (-28, -28)]
SQUARE_GAP_PTS = [(20, 0), (-20, 0), (0, 20), (0, -20),
                  (20, 20), (20, -20), (-20, 20), (-20, -20)]
# 水色判据用固定阈值 25（B−G），不取环带/中缝的中点：近段的浅蓝水 B−G 只有 +44，
# 中点分界（实测 45.1）会把它误判成陆地。固定 25 落在「水 ≥ +44 / 陆 ≤ +3」的空档中间。
# 参考值：水 (55,55,220) +165、暗档 (34,34,136) +102、近段掺过雪的浅蓝 (197,204,248) +44、
# 雪 (223,240,196) −44、亮白 (231,241,243) +2、海床 (46,69,92) +23、草 −84、沙 −59。
WATER_LEVEL = 25.0
SQUARE_CONTRAST_MIN = 20.0  # 环带水色 - 中缝水色（水面 vs 雪面，实测上百）
SQUARE_MID_COVER = 0.85     # 直边 |x|≤20 段里水色像素占比下限
SQUARE_SPAN = 22.0          # 直边水带须跨到 |x| ≥ 22（圆环只到 15.5）

# 第 4 节：直接量真方块顶高（heightmap 与方块同源，见 SculptService.drain）。
# 抬底板抬到雪线 95；挖环下挖 32 → 63，都在海平面 66 以下 -> 水面色。
# 圆片互相重叠的列会被连挖两次（95-32-32=31 夹到 SculptPlan 下限 40），仍是水面，
# 只判「压到海平面以下」；判据不能钉死 63，否则重叠列一出现就假红。
RING_TOP_MIN = 40           # 环上顶高的下沿（SculptPlan.minSurfaceY()）
RING_TOP_MAX = 65           # 环上顶高上限：必须压到海平面 66 以下
GAP_TOP_MIN = 90            # 环内留空/中心的顶高下限（雪线 95，留一点余量）
HEIGHT_SPAN_MIN = 20       # 环内最低 - 环上最高


def water_of(path: Path):
    """判据用的标量场：蓝比绿高多少（水面 → 正，雪面 → 负）。

    第 2 节要的是「环带和留空区颜色拉开」，用颜色距离；第 3 节要的是「环带是水、中缝
    是雪」，用**水色**比用亮度稳：
      - 近段画布 = 屏幕÷4，一格艺术像素 ≈ 2.5 世界格，8 格宽的环只有 3 格艺术像素，
        放大后环带会被雪面掺成浅蓝（实测 (197,204,248)），按亮度就时暗时亮；
      - 掺过的浅蓝 B−G 仍有 +44，雪面是 −44，白色雪 (231,241,243) 是 +2 —— 水/陆分得开。
    雪块 (223,240,196) → -44；水 (55,55,220) → +165；海面暗档 (34,34,136) → +102。
    """
    img = np.asarray(Image.open(path).convert("RGB"), dtype=np.float64)
    return img[..., 2] - img[..., 1]


def world_px(dx, dz, vhh: float, w: int, h: int):
    """世界格偏移 → 屏幕像素坐标（与 world_grids 同一个 yaw180 / 正交映射，连续值）。"""
    aspect = w / float(h)
    px = (np.asarray(dx, dtype=np.float64) / (vhh * aspect) + 1.0) * 0.5 * w - 0.5
    py = (np.asarray(dz, dtype=np.float64) / vhh + 1.0) * 0.5 * h - 0.5
    return px, py


def bilinear(field, dx, dz, vhh: float, w: int, h: int):
    px, py = world_px(dx, dz, vhh, w, h)
    x0 = np.floor(px).astype(np.int64)
    y0 = np.floor(py).astype(np.int64)
    fx = px - x0
    fy = py - y0
    ok = (x0 >= 0) & (x0 < w - 1) & (y0 >= 0) & (y0 < h - 1)
    xc = np.clip(x0, 0, w - 2)
    yc = np.clip(y0, 0, h - 2)
    v = (field[yc, xc] * (1 - fx) * (1 - fy)
         + field[yc, xc + 1] * fx * (1 - fy)
         + field[yc + 1, xc] * (1 - fx) * fy
         + field[yc + 1, xc + 1] * fx * fy)
    return v, ok


def patch_water(field, vhh: float, w: int, h: int, cx: float, cz: float,
                half: float = 3.0, step: float = 0.5):
    """以 (cx,cz) 为中心一块 2·half 见方的平均水色（世界格采样，逐点双线性）。"""
    s = np.arange(-half, half + 1e-9, step)
    dx, dz = np.meshgrid(s + cx, s + cz)
    v, ok = bilinear(field, dx, dz, vhh, w, h)
    if not ok.any():
        return None
    return float(v[ok].mean())


def line_profile(field, vhh: float, w: int, h: int, fixed: float, horizontal: bool):
    """沿世界直线取水色剖面：horizontal=True 是固定 z、扫 x；否则固定 x、扫 z。"""
    s = np.arange(-36.0, 36.0 + 1e-9, 0.5)
    if horizontal:
        dx, dz = s, np.full(s.shape, float(fixed))
    else:
        dx, dz = np.full(s.shape, float(fixed)), s
    v, ok = bilinear(field, dx, dz, vhh, w, h)
    return s, v, ok


def wet_runs(dark) -> int:
    runs = 0
    streak = 0
    for d in dark:
        if d:
            streak += 1
        else:
            if streak >= 3:
                runs += 1
            streak = 0
    if streak >= 3:
        runs += 1
    return runs


def line_water_stats(v, ok, s, thr: float) -> dict:
    good = ok & np.isfinite(v)
    dark = good & (v > thr)
    idx = np.where(dark)[0]
    if idx.size == 0:
        return {"left": None, "right": None, "midcov": 0.0, "runs": 0}
    mid = np.abs(s) <= 20.0
    mid_cov = float(dark[mid].mean()) if mid.any() else 0.0
    return {"left": float(s[idx.min()]), "right": float(s[idx.max()]),
            "midcov": mid_cov, "runs": wet_runs(dark)}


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
    if all(sizes.get(k) for k in ("near", "mid", "far")):
        vhhs = {"near": 150.0, "mid": 320.0, "far": 600.0}
        for key in ("near", "mid", "far"):
            name = shots[key]
            path = shot_dir / name
            w, h = sizes[key]
            vhh = vhhs[key]
            # 用实际读数里的 vhh 更准（tp 后 fov 换算可能有偏差）
            actual = parse_readout(readings.get(key, "")).get("vhh")
            if actual:
                vhh = actual
            ring = sample_region(path, vhh, w, h, ring_mask)
            gap = sample_region(path, vhh, w, h, gap_mask)
            covered = sample_region(path, vhh, w, h,
                                    lambda dx, dz: (dx ** 2 + dz ** 2) <= OUTER_RING[1] ** 2)
            counts = region_counts(vhh, w, h)
            say(f"  {key} vhh={vhh:.1f} 覆盖格数 环区={counts[0]} 留空区={counts[1]}")
            if not ring or not gap:
                fails.append(f"{key}: 屏幕投影范围内没有可采样的环区/留空区（图太小或机位不对）")
                say(f"  [FAIL] {key} 采样不到环区/留空区")
                continue
            dist = color_distance(ring, gap)
            say(f"  {key} 环区 RGB={['%.1f' % v for v in ring]} 留空 RGB={['%.1f' % v for v in gap]} 整盘 RGB={['%.1f' % v for v in covered]} 距离={dist:.1f}")
            if dist < CONTRAST_MIN:
                fails.append(f"{key}: 环区与留空区颜色距离 {dist:.1f} < {CONTRAST_MIN}，看不出回字")
            else:
                passes.append(f"{key} 回字环/留空色差 {dist:.1f}")

    say("== 3. 回字是方框（直边直角，不是圆环） ==")
    if all(sizes.get(k) for k in ("near", "mid", "far")):
        vhhs = {"near": 150.0, "mid": 320.0, "far": 600.0}
        for key in ("near", "mid", "far"):
            path = shot_dir / shots[key]
            w, h = sizes[key]
            vhh = vhhs[key]
            actual = parse_readout(readings.get(key, "")).get("vhh")
            if actual:
                vhh = actual
            water = water_of(path)
            band_vals = [patch_water(water, vhh, w, h, dx, dz) for dx, dz in SQUARE_BAND_PTS]
            gap_vals = [patch_water(water, vhh, w, h, dx, dz) for dx, dz in SQUARE_GAP_PTS]
            if any(v is None for v in band_vals + gap_vals):
                fails.append(f"{key}: 方框回字采样不到（图太小或机位不对）")
                say(f"  [FAIL] {key} 方框回字采样为空")
                continue
            band = float(np.mean(band_vals))
            gap = float(np.mean(gap_vals))
            thr = WATER_LEVEL
            say(f"  {key} vhh={vhh:.1f} 环带水色={band:.1f} 中缝水色={gap:.1f} "
                f"差={band - gap:.1f} 水色线={thr:.1f}")
            problems: list[str] = []
            if band - gap < SQUARE_CONTRAST_MIN:
                problems.append(f"环带/中缝水色差 {band - gap:.1f} < {SQUARE_CONTRAST_MIN}")
            corner_vals = band_vals[4:]
            if not all(v < thr for v in gap_vals):
                problems.append("中缝有点是水（%d/%d 个点在水色线以上）"
                                % (sum(1 for v in gap_vals if v >= thr), len(gap_vals)))
            if not all(v > thr for v in corner_vals):
                problems.append("四角不够水（角上没挖穿，直角不成立）")
            span_ok = True
            reports: list[str] = []
            for fixed, horizontal, label in ((28.0, True, "z=+28"), (-28.0, True, "z=-28"),
                                             (28.0, False, "x=+28"), (-28.0, False, "x=-28")):
                s, v, ok = line_profile(water, vhh, w, h, fixed, horizontal)
                st = line_water_stats(v, ok, s, thr)
                one_ok = (st["left"] is not None and st["left"] <= -SQUARE_SPAN
                          and st["right"] >= SQUARE_SPAN and st["midcov"] >= SQUARE_MID_COVER)
                span_ok = span_ok and one_ok
                if st["left"] is None:
                    reports.append(f"{label} 没有水带 X")
                else:
                    reports.append(f"{label} 水带 {st['left']:.1f}..{st['right']:.1f} "
                                   f"段数={st['runs']} 中段覆盖={st['midcov']:.2f}"
                                   f"{'' if one_ok else ' X'}")
            say(f"  {key} 直边剖面：" + "；".join(reports))
            if not span_ok:
                problems.append("直边水带没贯通到 |x|≥22（圆弧环只跨 ±15.5，这是圆环的典型特征）")
            s0, v0, ok0 = line_profile(water, vhh, w, h, 0.0, True)
            st0 = line_water_stats(v0, ok0, s0, thr)
            say(f"  {key} 中心行（附加证据，不判）：水段数={st0['runs']}（方框应 4 段：外·内·内·外）")
            if problems:
                fails.append(f"{key}: 回字不是方框 —— " + "；".join(problems))
                say(f"  [FAIL] {key} 回字不是方框：" + "；".join(problems))
            else:
                passes.append(f"{key} 方框回字（环带水/中缝雪差 {band - gap:.1f}，四角水，四边贯通）")
                say(f"  [ OK ] {key} 方框回字成立（环带是水、中缝是雪、四角是水、四边贯通）")

    say("== 4. 回字在高度里成立（真方块顶高，不是截图色差） ==")
    heights_path = shot_dir / "pixel-heights.txt"
    if not heights_path.is_file():
        fails.append("pixel-heights.txt 缺失（场景脚本没量方块顶高）")
        say("  [FAIL] 没有 pixel-heights.txt")
    else:
        ring_tops: list[int] = []
        gap_tops: list[int] = []
        outside_tops: list[int] = []
        for row in heights_path.read_text(encoding="utf-8").splitlines():
            parts = row.split("\t")
            if len(parts) != 4:
                continue
            kind, dx, dz, top_raw = parts
            try:
                top = int(top_raw)
            except ValueError:
                fails.append(f"pixel-heights.txt 有坏行：{row}")
                continue
            if kind == "ring":
                ring_tops.append(top)
            elif kind == "gap":
                gap_tops.append(top)
            elif kind == "outside":
                outside_tops.append(top)
        say(f"  环上顶高 {ring_tops}")
        say(f"  环内留空顶高 {gap_tops}")
        say(f"  盘外自然顶高 {outside_tops}（只记录，不判）")
        if len(ring_tops) < 8:
            fails.append(f"环上顶高只量到 {len(ring_tops)} 列，至少要 8")
        if len(gap_tops) < 13:
            fails.append(f"环内顶高只量到 {len(gap_tops)} 列，至少要 13")
        if ring_tops and min(ring_tops) < RING_TOP_MIN:
            fails.append(f"环上最低 {min(ring_tops)} < {RING_TOP_MIN}（挖过头，底板被挖漏了）")
        else:
            if ring_tops:
                passes.append(f"环上 8 点都在 [{RING_TOP_MIN},{RING_TOP_MAX}]")
        if ring_tops and max(ring_tops) > RING_TOP_MAX:
            fails.append(f"环上最高 {max(ring_tops)} > {RING_TOP_MAX}（该挖穿到海面下，没挖穿）")
            say(f"  [FAIL] 环上最高 {max(ring_tops)} > {RING_TOP_MAX}")
        else:
            passes.append(f"环上 8 点全部 ≤{RING_TOP_MAX}")
        if gap_tops and min(gap_tops) < GAP_TOP_MIN:
            fails.append(f"环内留空最低 {min(gap_tops)} < {GAP_TOP_MIN}（该留白，被挖到了）")
            say(f"  [FAIL] 环内最低 {min(gap_tops)} < {GAP_TOP_MIN}")
        else:
            passes.append(f"环内留空 {len(gap_tops)} 点全部 ≥{GAP_TOP_MIN}")
        if ring_tops and gap_tops:
            span = min(gap_tops) - max(ring_tops)
            say(f"  高度落差 = {span}（环内最低 - 环上最高）")
            if span < HEIGHT_SPAN_MIN:
                fails.append(f"环/留空高度落差 {span} < {HEIGHT_SPAN_MIN}（高度图里没真环）")
            else:
                passes.append(f"环与留空高度落差 {span} ≥{HEIGHT_SPAN_MIN}")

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
