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

# 监工 2026-12-08 msg_4f8e6aadca11 拍板的分档判据：
#   600 格起 = 整块不画（渲染器本帧画 0 且距离剔除 >=1），不接受「画了但小」；
#   50/120/300 格 = 还得画牌，且量出来的牌宽 >=160 设备像素、字高 >=16 设备像素。
FAR_FROM_DIST = 600          # >= 这格数就要求整块不画
NEAR_TO_DIST = 300           # <= 这格数还要求画牌且字可读（按牌种分别量）
PLATE_WIDTH_MIN_EXPECT = 160
GLYPH_MIN_EXPECT = 16


def expect(dist):
    """该距离应该发生什么：'far' 整块不画，'near' 画牌且可读。"""
    return "far" if dist >= FAR_FROM_DIST else "near"


def u_at(dist):
    """设备像素 / 牌面像素（与 NameplateLayout.worldPerPixel 同一算法）。

    透视段 distanceFactor = min(max(d,1)/32, 8)：d ≤ 256 格时分子分母里的 d 抵消，
    u 恒 = SCREEN_SCALE = 1.25（牌面随相机等比放大，屏幕上大小不变）；
    d > 256 格时 u = 320/d 线性缩小。表里写「u=320/d」会在近档骗人，统一走这个函数。
    """
    return 1.25 if dist <= 256 else 320.0 / dist


def is_plate_box(box, kind, dist, W, H):
    """差集里的这一块算不算「一整块能上的牌」。远档差集会吐 HUD 碎片/世界边缘（宽 7~65），
    贴边的块会被画面裁掉一半（量出来牌宽 141 <160 是假红）。三个条件全过才算：
    1) 长宽都落在版面预期尺寸的 0.5~1.8 倍；
    2) 面积不落在预期面积的三成以下；
    3) 不贴任一边界（贴边 = 被裁，牌宽读数不可信，单独记进 skipped）。
    """
    x, y, w, h = box[:4]
    u = u_at(dist)
    ew, eh = PLATE_W[kind] * u, PLATE_H[kind] * u
    if not (0.5 * ew <= w <= 1.8 * ew and 0.5 * eh <= h <= 1.8 * eh):
        return False
    if w * h < 0.3 * ew * eh:
        return False
    if x <= 2 or y <= 2 or x + w >= W - 2 or y + h >= H - 2:
        return False
    return True


def expect_by_kind(dist, kind):
    """按牌种判「这档该不该出现这块牌」：牌宽 = 牌面宽 × u。
    300 格 u=1.067 ⇒ 城牌 157.9 < 160（应被剔除）、军牌 172.8 ≥ 160（该画）。
    所以断言按牌种分开算，不能拿「最大那块牌」一刀切。
    """
    return "far" if PLATE_W[kind] * u_at(dist) < PLATE_WIDTH_MIN_EXPECT else "near"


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


def load_diag(path):
    """读扫描脚本落的 diag.tsv：每行 `<距离> TAB <模式> TAB <相机> TAB <牌子> TAB <候选> TAB <画> TAB <剔除> TAB <差集块数>`。

    这张表是「渲染器自己说画了几块、剔了几块」，与截图差集（画面证据）互相独立：
    600 格以上必须两边同时是 0 块 —— 只看差集会把「根本没画」和「画了但太小、差集粘成碎片」混为一谈。
    """
    out = {}
    if not path:
        return out
    p = Path(path)
    if not p.exists():
        return out
    for line in p.read_text(encoding="utf-8", errors="replace").splitlines():
        parts = [x.strip() for x in line.split("\t")]
        if len(parts) < 7 or not parts[0]:
            continue
        try:
            out[int(float(parts[0]))] = {
                "mode": parts[1], "camera": parts[2],
                "plates": int(parts[3]), "candidates": int(parts[4]),
                "drawn": int(parts[5]), "culled": int(parts[6]),
                "boxes": int(parts[7]) if len(parts) > 7 and parts[7].isdigit() else None,
            }
        except ValueError:
            continue
    return out


def main(argv):
    ap = argparse.ArgumentParser(description="G246 距离扫描读数表")
    ap.add_argument("--dir", required=True, help="截图目录（<d>-on.png / <d>-off.png）")
    ap.add_argument("--dists", default="50,120,300,600,900,1280")
    ap.add_argument("--thr", type=int, default=DEFAULT_THR)
    ap.add_argument("--modes", default=None,
                    help="扫描脚本落的 modes.tsv（默认试 <dir>/modes.tsv 与 .tmp-hd/sweep/modes.tsv）")
    ap.add_argument("--diag", default=None,
                    help="扫描脚本落的 diag.tsv（画牌数/剔除数；默认试 .tmp-hd/sweep/diag.tsv）")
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
    diag_path = args.diag
    if not diag_path:
        for cand in (root / "diag.tsv", HERE.parent / ".tmp-hd" / "sweep" / "diag.tsv"):
            if cand.exists():
                diag_path = str(cand)
                break
    diag = load_diag(diag_path)
    rows = []
    for d in dists:
        on, off = root / ("%d-on.png" % d), root / ("%d-off.png" % d)
        mode, cam = modes.get(d, ("", ""))
        dg = diag.get(d) or {}
        if not mode and dg.get("mode"):
            mode, cam = dg["mode"], dg.get("camera", "")
        row = {"dist": d, "on": str(on), "plates": [], "note": "", "mode": mode, "camera": cam,
               "diag": dg}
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
        from PIL import Image as _Image
        with _Image.open(on) as im:
            IW, IH = im.size
        skipped = 0
        for b in boxes:
            x, y, w, h = b[:4]
            kind = plate_kind(w, h)
            if not is_plate_box((x, y, w, h), kind, d, IW, IH):
                skipped += 1  # 碎片或贴边被裁的块：读数不可信，不当作牌数
                continue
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
        row["skipped_boxes"] = skipped
        if not row["plates"]:
            row["note"] = "差集里%d块都不是整牌（碎片/贴边）" % skipped if skipped else "量不到城名带（牌太小或已剔）"
        rows.append(row)

    # ---------------- 表 ----------------
    print("| 距离(格) | 投影 | u | 渲染器 牌子/候选/画/剔 | 差集块 | 牌宽×高(设备px) | 字高 | 笔画众数 | 墨迹 | 判定 |")
    print("|---|---|---|---|---|---|---|---|---|---|")
    last_readable = None
    last_drawn = None
    invalid = []
    violations = []
    for row in rows:
        mode = row.get("mode") or "未记录"
        dg = row.get("diag") or {}
        diag_txt = ("%d/%d/%d/%d" % (dg["plates"], dg["candidates"], dg["drawn"], dg["culled"])
                    if dg else "—")
        boxes_txt = str(dg["boxes"]) if dg.get("boxes") is not None else "—"
        kinds = expect(row["dist"])
        # 远档以渲染器自己的诊断为准：本帧画 0 且距离剔除 ≥1 就是「整块不画」，
        # 差集里剩下的那几块是两张图之间世界的动画噪声（云、水、生物走动），不是牌，不算违例。
        if row["dist"] >= FAR_FROM_DIST and dg and dg["drawn"] == 0 and dg["culled"] >= 1:
            print("| %d | %s | %.3f | %s | %s | — | — | — | — | 整块不画（画 0 / 剔 %d）— 符合新门槛 |"
                  % (row["dist"], mode, u_at(row["dist"]), diag_txt, boxes_txt, dg["culled"]))
            if row.get("mode") and row["mode"] != "PERSPECTIVE":
                invalid.append(row["dist"])
            continue
        if not row["plates"]:
            note = row["note"] or "无牌"
            # 远档本来就该「整块不画」：差集空是预期结果，不是缺读数
            if kinds == "far" and dg:
                if dg["drawn"] == 0 and dg["culled"] >= 1:
                    note = "整块不画（画 0 / 剔 %d）— 符合新门槛" % dg["culled"]
                else:
                    note = "该整块不画，实测 画 %d / 剔 %d" % (dg["drawn"], dg["culled"])
                    violations.append(row["dist"])
            print("| %d | %s | %.3f | %s | %s | — | — | — | — | %s |"
                  % (row["dist"], mode, u_at(row["dist"]), diag_txt, boxes_txt, note))
            if row.get("mode") and row["mode"] != "PERSPECTIVE":
                invalid.append(row["dist"])
            continue
        last_drawn = row["dist"]
        p = max(row["plates"], key=lambda q: q["width_px"])  # 同档可能两块，取大的那块当主读数
        why = []
        if p["width_px"] < MIN_PLATE_WIDTH:
            why.append("牌宽%d<%d" % (p["width_px"], MIN_PLATE_WIDTH))
        if p["glyph_h"] < MIN_GLYPH:
            why.append("字高%d<%d" % (p["glyph_h"], MIN_GLYPH))
        if p["stroke_mode"] > MAX_STROKE_MODE:
            why.append("笔画%d>%d" % (p["stroke_mode"], MAX_STROKE_MODE))
        if p["ink"] < MIN_INK:
            why.append("墨迹%d<%d" % (p["ink"], MIN_INK))
        verdict = "可读" if p["readable"] else "读不出（" + "，".join(why) + "）"
        if row["dist"] >= FAR_FROM_DIST:
            # 远档压根不该有牌：差集里还量出牌 = 剔除线没生效（改造前 24×10 那版就是这种图）
            verdict += "；远档不该画牌（应整块不画）"
            violations.append(row["dist"])
        else:
            # 近档逐块按牌种判：城牌 148u、军牌 162u，300 格时城牌先触底（157.9<160），
            # 拿「最大那块牌」一刀切会把该剔的城牌漏掉。
            for q in row["plates"]:
                if expect_by_kind(row["dist"], q["kind"]) == "far":
                    verdict += "；%s 本级该整块剔掉却还画着" % q["kind"]
                    violations.append(row["dist"])
                elif q["width_px"] < PLATE_WIDTH_MIN_EXPECT or q["glyph_h"] < GLYPH_MIN_EXPECT:
                    verdict += "；%s 牌宽%d/字高%d 不足 %d/%d" % (
                        q["kind"], q["width_px"], q["glyph_h"],
                        PLATE_WIDTH_MIN_EXPECT, GLYPH_MIN_EXPECT)
                    violations.append(row["dist"])
        print("| %d | %s | %.3f | %s | %s | %d×%d | %d | %d | %d | %s |"
              % (row["dist"], mode, u_at(row["dist"]), diag_txt, boxes_txt,
                 p["width_px"], p["height_px"], p["glyph_h"], p["stroke_mode"], p["ink"], verdict))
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
    if violations:
        print("不符新门槛的档位：%s（>=%d 格该整块不画；<=%d 格该牌宽 >=%d 且字高 >=%d）"
              % ("、".join(str(v) for v in sorted(set(violations))), FAR_FROM_DIST, NEAR_TO_DIST,
                 PLATE_WIDTH_MIN_EXPECT, GLYPH_MIN_EXPECT))
    if last_readable is None:
        print("结论：没有可读档位，得往近处再扫（把 --dists 改成 20,35,50,80,120）。")
    else:
        print("结论：读到 %d 格还清楚；剔除线不得比 %d 格更远。" % (last_readable, last_readable))
    # 版面层给的候选线：牌宽 >= 160 设备像素才保证 2 设备像素/字体像素（G241 的已知边界），
    # 城牌牌宽 = 148u、军牌 = 162u，u 见 u_at()：d ≤ 256 格 u 恒 1.25（牌宽 185/203），
    # d > 256 格 u = 320/d ⇒ 城牌 ≈296 格、军牌 ≈324 格触底。
    print("参照：按版面边界（牌宽 ≥160 设备像素才有 2 设备像素/字体像素）折算，"
          "城牌 ≈ %d 格、军牌 ≈ %d 格；实测剔除线应与这两个数同量级（300 格这档城牌已触底、"
          "军牌还没，故近档断言按牌种分开算）。"
          % (round(320 * 148 / 160), round(320 * 162 / 160)))

    if args.json:
        payload = {"thr": args.thr, "min_glyph": MIN_GLYPH, "min_ink": MIN_INK,
                   "min_plate_width": MIN_PLATE_WIDTH, "max_stroke_mode": MAX_STROKE_MODE,
                   "far_from_dist": FAR_FROM_DIST, "near_to_dist": NEAR_TO_DIST,
                   "modes_file": modes_path, "diag_file": diag_path, "rows": rows,
                   "last_readable": last_readable, "last_drawn": last_drawn,
                   "invalid_modes": invalid, "violations": violations}
        Path(args.json).parent.mkdir(parents=True, exist_ok=True)
        with open(args.json, "w", encoding="utf-8") as f:
            json.dump(payload, f, ensure_ascii=False, indent=2)
        print("读数写入 %s" % args.json)
    return 1 if (invalid or violations) else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
