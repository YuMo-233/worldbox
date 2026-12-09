#!/usr/bin/env python3
"""Item 193 读数：TerritoryOverlayRenderer 的 shaderColor 泄漏把整层 GUI 乘上 0.78 透明度。

泄漏时（PR #58 起）读数：面板带底色 #0e1013 占比 0.0735（面板被世界画盖掉）、带内最大亮度 57.8
（底色叠在世界上变亮）、#place 白字峰值 214（白字被乘 0.78）。修好之后三根读数都会回到修前水平：
0.84 / 40.0 / 247。三条一起读才说明「面板底、面板亮度、确认框白字」都真的回来了。

纯标准库，PNG 解码复用本仓库的 ci/visual/png_stats.py（云端不装 numpy）。

用法：
    python3 tools/item193_gui_alpha_measure.py SHOT.png --rects rects.txt [--json out.json]

rects.txt 用场景脚本 `/worldbox ui rects` 的输出（RECT-BEGIN 块），本工具取最后一个同时含
#ya-hud-panel 与 #place 的块，把两个元素按 guiScale 换算成物理像素带再读数。
"""

from __future__ import annotations

import argparse
import importlib.util
import json
import re
import sys
from pathlib import Path

BG = (14, 16, 19)      # #0e1013
BG_TOLERANCE = 24

# 三条判据常量（不许为刷绿改动；依据见 docs/reports/item193-shadercolor-leak.md）：
#   修前基线：0.84 / 40.0 / 247 —— 坏帧：0.0735 / 57.8 / 214。
PANEL_BG_RATIO_MIN = 0.60        # 面板带里底色占比（坏帧 0.0735，面板根本没画出来）
PANEL_MAX_LUMA_MAX = 48.0        # 面板带最大亮度（坏帧 57.8，底色被 0.78 叠在世界上变亮）
PLACE_TEXT_MIN = 230            # #place 带白字峰值（坏帧 214，白字被乘 0.78）

REPO_ROOT = Path(__file__).resolve().parents[1]


def _load_png_decoder() -> object:
    stats = REPO_ROOT / "ci" / "visual" / "png_stats.py"
    if not stats.is_file():
        sys.exit(f"找不到 {stats}（PNG 解码依赖它）")
    spec = importlib.util.spec_from_file_location("worldbox_png_stats", stats)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def parse_rects(text: str) -> tuple[float, dict[str, tuple[float, float, float, float]]]:
    """返回 (guiScale, {元素名: (x,y,w,h)})，取最后一个同时含 #ya-hud-panel 与 #place 的块。

    块以 RECT-BEGIN 开头、块内每行形如
    ``RECT doc=worldbox/hud/chat-hud.html el=#ya-hud-panel x=10.0 y=192.0 w=176.0 h=22.0``。
    """
    begin = re.compile(r"RECT-BEGIN\b.*?guiScale=([0-9.]+)")
    elem = re.compile(r" el=(\S+) x=([-0-9.]+) y=([-0-9.]+) w=([-0-9.]+) h=([-0-9.]+)")
    best_scale = 1.0
    best: dict[str, tuple[float, float, float, float]] = {}
    current: dict[str, tuple[float, float, float, float]] = {}
    current_scale = 1.0
    for line in text.splitlines():
        if "RECT-BEGIN" in line:
            current = {}
            head = begin.search(line)
            if head:
                current_scale = float(head.group(1))
            continue
        if " el=" not in line or "RECT-PLATE" in line or "RECT-VIEW" in line:
            continue
        hit = elem.search(line)
        if hit:
            current[hit.group(1)] = tuple(float(hit.group(i)) for i in range(2, 6))
        if "#ya-hud-panel" in current and "#place" in current:
            best = dict(current)
            best_scale = current_scale
    return best_scale, best


def band_stats(pixels: list[tuple[int, int, int]], width: int, band: tuple[int, int, int, int],
               bg: tuple[int, int, int]) -> dict:
    """带内底色占比 / 最大亮度 / 最大通道值。"""
    x, y, w, h = band
    x0 = max(0, x)
    y0 = max(0, y)
    x1 = min(width, x + w)
    y1 = min(len(pixels) // width, y + h)
    if x1 <= x0 or y1 <= y0:
        raise ValueError(f"带为空：{band}（图片 {width} 宽）")
    total = close = 0
    max_luma = 0.0
    max_channel = 0
    for row in range(y0, y1):
        base = row * width
        for col in range(x0, x1):
            r, g, b = pixels[base + col]
            total += 1
            if abs(r - bg[0]) + abs(g - bg[1]) + abs(b - bg[2]) <= BG_TOLERANCE:
                close += 1
            luma = 0.2126 * r + 0.7152 * g + 0.0722 * b
            if luma > max_luma:
                max_luma = luma
            peak = max(r, g, b)
            if peak > max_channel:
                max_channel = peak
    return {
        "band": [x, y, w, h],
        "pixels": total,
        "bg_ratio": round(close / total, 4),
        "max_luma": round(max_luma, 1),
        "max_channel": max_channel,
    }


def measure(png: Path, rects: Path) -> dict:
    module = _load_png_decoder()
    width, height, pixels = module._decode_png(str(png))
    scale, rect = parse_rects(rects.read_text(encoding="utf-8", errors="replace"))
    missing = [key for key in ("#ya-hud-panel", "#place") if key not in rect]
    if missing:
        raise SystemExit(f"rects 里读不到 {missing}，没法定带（RECT_FILE 是否是同一次快照？）")

    out = {"png": str(png), "width": width, "height": height, "gui_scale": scale}
    for name, key in (("panel", "#ya-hud-panel"), ("place", "#place")):
        gx, gy, gw, gh = rect[key]
        band = (int(round(gx * scale)), int(round(gy * scale)), int(round(gw * scale)), int(round(gh * scale)))
        stats = band_stats(pixels, width, band, BG)
        stats["gui_rect"] = [gx, gy, gw, gh]
        out[name] = stats
    return out


def report(reading: dict) -> tuple[list[str], bool]:
    panel, place = reading["panel"], reading["place"]
    lines = [
        f"读数：面板带（物理像素）={panel['band']} 像素={panel['pixels']} "
        f"底色 #0e1013 占比={panel['bg_ratio']} 最大亮度={panel['max_luma']}",
        f"读数：#place 带（物理像素）={place['band']} 像素={place['pixels']} "
        f"白字峰值（最大通道值）={place['max_channel']}",
    ]
    checks = [
        (f"面板带内底色 #0e1013 占比 ≥ {PANEL_BG_RATIO_MIN}", panel["bg_ratio"], PANEL_BG_RATIO_MIN, ">="),
        (f"面板带最大亮度 ≤ {PANEL_MAX_LUMA_MAX}（泄漏时会被 0.78 抬亮）", panel["max_luma"], PANEL_MAX_LUMA_MAX, "<="),
        (f"#place 带白字峰值 ≥ {PLACE_TEXT_MIN}", place["max_channel"], PLACE_TEXT_MIN, ">="),
    ]
    ok = True
    for what, got, want, how in checks:
        passed = (got >= want) if how == ">=" else (got <= want)
        ok = ok and passed
        lines.append(f"{'PASS' if passed else 'FAIL'} {what} 实得={got} {how} {want}")
    return lines, ok


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description="Item 193 GUI 透明度读数（面板底色 / 面板亮度 / 白字峰值）")
    parser.add_argument("png")
    parser.add_argument("--rects", required=True)
    parser.add_argument("--json", dest="json_out")
    args = parser.parse_args(argv)

    reading = measure(Path(args.png), Path(args.rects))
    lines, ok = report(reading)
    print("\n".join(lines))
    if args.json_out:
        Path(args.json_out).write_text(json.dumps(reading, ensure_ascii=False, indent=2), encoding="utf-8")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
