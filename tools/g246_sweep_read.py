#!/usr/bin/env python3
"""G246 读数：距离扫描表 —— 每档量牌高（设备像素）、字高、笔画众数，判「这段还读不读得清」。

背景：名牌的距离剔除原来是 #9 按世界层 0.8 倍小字推的 384 格；文字改到 GUI 层后
本分支把门槛对齐到版面层 `NameplateTextLayout.layout()` 的 null 线，等价放宽到 1280 格。
监工的质疑是「能排出字」不等于「看得清」，所以用截图实测：

    同一瞄准点，把相机往后拉到 50/120/300/600/900/1280 格，每档拍名牌开/关两张
    （tools/g246_sweep_shots.sh），差集出牌矩形（tools/g240_plate_boxes.py），
    再在牌面上的「城名带」里量墨迹 —— 牌宽 < 160、字高 < 16 或笔画众数 > 2，
    这一档就是「读不出内容」，剔除线不得比它更远。

判据（与 G240 同一套量法，参数见文件底部）：
  * 字高 = 城名带内墨迹的竖向跨度（`analyse()['ink_height']`），单位设备像素；
  * 笔画众数 = 横向/纵向墨水游程的众数（`stroke_mode`），能数出 >=1 说明笔画还在；
  * 可读 = 墨迹 >= MIN_INK 且 字高 >= MIN_GLYPH 且 牌宽 >= MIN_PLATE_WIDTH 且 笔画众数 <= MAX_STROKE_MODE
    （2026-12-08 监工拍板：牌宽 < 160 设备像素时 1 个字体像素摊不到 2 个设备像素，字必糊）。

用法：
    python tools/g246_sweep_read.py --dir docs/debug_shots/nameplate-hd/sweep
    python tools/g246_sweep_read.py --dir ... --json .tmp-hd/sweep/read.json
"""

import argparse
import importlib.util
import json
import math
import sys
from pathlib import Path

import numpy as np
from PIL import Image

try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass

HERE = Path(__file__).resolve().parent

MIN_INK = 20          # 城名带里至少这么多亮像素，否则等于没字
MIN_GLYPH = 16        # 字高下限（监工 2026-12-08 拍板，设备像素；提示行基准也是 16）
MIN_PLATE_WIDTH = 160  # 牌宽下限（设备像素）：少于它 1 个字体像素摊不到 2 个设备像素
MAX_STROKE_MODE = 2   # 笔画众数上限：>2 说明笔画已经糊成一片
DEFAULT_THR = 200     # 纯白字在深色牌底上；取 200 兼顾小尺寸抗锯齿后的边缘
# 牌面常数（NameplateTextLayout）：城牌 148x40、军牌 162x44；城名带 = x 26.., y 3, 行盒 9
PLATE_W = {"city": 148.0, "army": 162.0}
PLATE_H = {"city": 40.0, "army": 44.0}


def _load(name):
    spec = importlib.util.spec_from_file_location(name, HERE / (name + ".py"))
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


plate_boxes = _load("g240_plate_boxes")
density = _load("g240_text_density")


def read_boxes(on_path, off_path, min_area=120):
    return plate_boxes.boxes(str(on_path), str(off_path), min_area=min_area)


def plate_kind(w, h):
    """城牌 148x40、军牌 162x44，长宽比几乎相同（0.2703 / 0.2716），按高度反推更稳。"""
    return min(PLATE_W, key=lambda k: abs(h / PLATE_H[k] - w / PLATE_W[k]))


def name_band(box, kind, gui_scale=2):
    """城名带：按版面真实字号算行高，别让取样窗把字裁短。

    城名起点是牌面像素 (26, 3)，字号 = textDevicePixels(u, guiScale, 1.5)
    （NameplateTextLayout 同一套算法：max(guiScale, round(1.5*u))，封顶 16），
    一行占 9 个字体像素。早先写死 11 牌面像素高，u 稍大时窗比字还矮，
    量出来的「字高」其实是窗高（2026-12-08 50/120 格两档就这样假红）。
    """
    x, y, w, h = box
    u = w / PLATE_W[kind]
    font = min(16, max(max(1, gui_scale), int(round(1.5 * u))))
    x0 = x + 20.0 * u
    y0 = y + 2.0 * u
    bw = max(1, int(round(w - 24.0 * u)))
    bh = max(1, int(round(9.0 * font)))
    # 别越过牌底（小牌时行高会顶出去）
    bh = min(bh, max(1, int(round(y + h - y0))))
    return (int(round(x0)), int(round(y0)), bw, bh), u


def measure(shot, box, kind, thr):
    (bx, by, bw, bh), u = name_band(box, kind)
    lum = density.load_lum(shot)
    H, W = lum.shape
    x0, y0 = max(0, bx), max(0, by)
    x1, y1 = min(W, bx + bw), min(H, by + bh)
    if x1 <= x0 or y1 <= y0:
        return None
    mask = lum[y0:y1, x0:x1] >= thr
    r = density.analyse(mask)
    r["band"] = [x0, y0, x1 - x0, y1 - y0]
    r["u"] = u
    r["readable"] = bool(r["ink"] >= MIN_INK and r["ink_height"] >= MIN_GLYPH
                         and box[2] >= MIN_PLATE_WIDTH and r["stroke_mode"] <= MAX_STROKE_MODE)
    return r


def load_modes(path):
    """读扫描脚本落的 modes.tsv：每行 `<距离>\t<模式>\t<相机>`。

    auto 模式会随相机距离/高度自己切正交（2026-12-07 23:07 实测 600 格落在 ORTHO），
    那一档的「读不出」测的是出框，不是剔除线，必须整行作废。
    """
    modes = {}
    if not path:
        return modes
    p = Path(path)
    if not p.exists():
        return modes
    for line in p.read_text(encoding="utf-8", errors="replace").splitlines():
        parts = line.split("\t")
        if len(parts) >= 2 and parts[0].strip():
            try:
                modes[int(float(parts[0]))] = (parts[1].strip(), parts[2].strip() if len(parts) > 2 else "")
            except ValueError:
                continue
    return modes


def main(argv):
    ap = argparse.ArgumentParser(description="G246 距离扫描读数表")
    ap.add_argument("--dir", required=True, help="截图目录（<d>-on.png / <d>-off.png）")
    ap.add_argument("--dists", default="50,120,300,600,900,1280")
    ap.add_argument("--thr", type=int, default=DEFAULT_THR)
    ap.add_argument("--modes", default=None,
                    help="扫描脚本落的 modes.tsv（默认试 <dir>/modes.tsv 与 .tmp-hd/sweep/modes.tsv）")
    ap.add_argument("--json", default=None)
    args = ap.parse_args(argv)

    dists = [int(s) for s in str(args.dists).replace(" ", ",").split(",") if s]
    root = Path(args.dir)
    modes_path = args.modes
    if not modes_path:
        for cand in (root / "modes.tsv", HERE.parent / ".tmp-hd" / "sweep" / "modes.tsv"):
            if cand.exists():
                modes_path = str(cand)
                break
    modes = load_modes(modes_path)
    rows = []
    for d in dists:
        on, off = root / ("%d-on.png" % d), root / ("%d-off.png" % d)
        mode, cam = modes.get(d, ("", ""))
        row = {"dist": d, "on": str(on), "plates": [], "note": "", "mode": mode, "camera": cam}
        if mode and mode != "PERSPECTIVE":
            # 投影不是透视段：牌宽/字高都量不出「距离感」，整档作废
            row["note"] = "投影 %s（相机 %s）⇒ 本档作废" % (mode, cam or "?")
            rows.append(row)
            continue
        if not on.exists() or not off.exists():
            row["note"] = "缺图"
            rows.append(row)
            continue
        try:
            boxes = read_boxes(on, off)
        except Exception as exc:  # 图坏了也照样进表，写明原因
            row["note"] = "差集失败：%s" % exc
            rows.append(row)
            continue
        if not boxes:
            row["note"] = "差集里没有牌"
            rows.append(row)
            continue
        for b in boxes:
            x, y, w, h = b[:4]
            kind = plate_kind(w, h)
            m = measure(str(on), (x, y, w, h), kind, args.thr)
            if m is None:
                continue
            row["plates"].append({
                "kind": kind, "box": [x, y, w, h],
                "height_px": h, "width_px": w,
                "u": round(m["u"], 4),
                "ink": m["ink"], "glyph_h": m["ink_height"],
                "stroke_mode": m["stroke_mode"], "even_frac": round(m["even_frac"], 3),
                "band": m["band"], "readable": m["readable"],
            })
        if not row["plates"]:
            row["note"] = "量不到城名带（牌太小或已剔）"
        rows.append(row)

    # ---------------- 表 ----------------
    print("| 距离(格) | 投影 | 牌宽×高(设备px) | u=320/d | 字高(px) | 笔画众数 | 墨迹 | 判定 |")
    print("|---|---|---|---|---|---|---|---|")
    last_readable = None
    last_drawn = None
    invalid = []
    for row in rows:
        mode = row.get("mode") or "未记录"
        if not row["plates"]:
            print("| %d | %s | — | %.3f | — | — | — | %s |"
                  % (row["dist"], mode, 320.0 / row["dist"], row["note"] or "无牌"))
            if row.get("mode") and row["mode"] != "PERSPECTIVE":
                invalid.append(row["dist"])
            continue
        last_drawn = row["dist"]
        p = max(row["plates"], key=lambda q: q["width_px"])  # 同档可能两块，取大的那块当主读数
        why = []
        if p["width_px"] < MIN_PLATE_WIDTH:
            why.append("牌宽%d<160" % p["width_px"])
        if p["glyph_h"] < MIN_GLYPH:
            why.append("字高%d<16" % p["glyph_h"])
        if p["stroke_mode"] > MAX_STROKE_MODE:
            why.append("笔画%d>2" % p["stroke_mode"])
        if p["ink"] < MIN_INK:
            why.append("墨迹%d<20" % p["ink"])
        verdict = "可读" if p["readable"] else "读不出（" + "，".join(why) + "）"
        print("| %d | %s | %d×%d | %.3f | %d | %d | %d | %s |"
              % (row["dist"], mode, p["width_px"], p["height_px"], 320.0 / row["dist"],
                 p["glyph_h"], p["stroke_mode"], p["ink"], verdict))
        if p["readable"]:
            last_readable = row["dist"]

    # ---------------- 结论 ----------------
    print()
    print("最后一个还画牌的距离 = %s 格；最后一个还能读出字的距离 = %s 格（两列分开看："
          "牌子被剔除与字看不清是两条线）。"
          % (last_drawn if last_drawn is not None else "无", last_readable if last_readable is not None else "无"))
    if invalid:
        print("作废档位：%s（投影不是 PERSPECTIVE，量的是出框不是剔除）"
              % "、".join(str(v) for v in invalid))
    if last_readable is None:
        print("结论：没有可读档位，得往近处再扫（把 --dists 改成 20,35,50,80,120）。")
    else:
        print("结论：读到 %d 格还清楚；剔除线不得比 %d 格更远。" % (last_readable, last_readable))
    # 版面层给的候选线：牌宽 >= 160 设备像素才保证 2 设备像素/字体像素（G241 的已知边界），
    # 城牌 u = 320/d、牌宽 = 148u ⇒ d = 320*148/160 ≈ 296；军牌 320*162/160 = 324。
    print("参照：按版面边界（牌宽 ≥160 设备像素才有 2 设备像素/字体像素）折算，"
          "城牌 ≈ %d 格、军牌 ≈ %d 格；实测剔除线应与这两个数同量级。"
          % (round(320 * 148 / 160), round(320 * 162 / 160)))

    if args.json:
        payload = {"thr": args.thr, "min_glyph": MIN_GLYPH, "min_ink": MIN_INK,
                   "min_plate_width": MIN_PLATE_WIDTH, "max_stroke_mode": MAX_STROKE_MODE,
                   "modes_file": modes_path, "rows": rows,
                   "last_readable": last_readable, "last_drawn": last_drawn,
                   "invalid_modes": invalid}
        Path(args.json).parent.mkdir(parents=True, exist_ok=True)
        with open(args.json, "w", encoding="utf-8") as f:
            json.dump(payload, f, ensure_ascii=False, indent=2)
        print("读数写入 %s" % args.json)
    return 1 if invalid else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
