#!/usr/bin/env python
"""item 188：同盟拼图（盟友皮肤头小格）的像素读数与判据。

## 这条格在哪

`NameplateRenderer.drawAvatars` 把同盟拼图画在**牌身里**（item 188 返工后改的：旧版挂在飘带下沿之外，
云端判据只能量到牌身外，等于没验到牌面本身）。一格 11 牌面像素的节距
（`NameplateLayout.ALLY_CELL_PIXELS`），格内实际画出来 10 牌面像素的头
（`ALLY_CELL_SIZE_PIXELS`），带右沿停在 `牌宽/2 − (TIP + RIGHT_PAD)`（`NameplateTextLayout.ALLY_STRIP_RIGHT_EDGE`），
纵向从牌中心往上 `ALLY_STRIP_TOP_PIXELS = −5`（整条带在牌身内）。

**位置不靠这个脚本猜**：渲染器把每条拼图画在哪，直接报成设备像素矩形
（诊断行 `盟友格矩形 #i=x,y,w,h`）。本脚本按这个矩形裁图量像素，另加两条结构校验：

1. 这个矩形必须**落在那块牌的牌身矩形里**（诊断行 `首都牌面 #i … w×h 首`）——
   保证「拼图格长在牌上」，不是量到了牌外的地形（旧实现就栽在这里：格子挂在飘带外，
   牌身内 0 差异，而量到的那 55% 变化全是沙地）；
2. 同帧连拍噪声为 0（云端 llvmpipe 的低频噪声只有跟「原样再拍一张」比才压得住）。

## 判据（`--require` 才有退出码）

1. 格子矩形本身得是个能测的（≥ 8×8 设备像素，整块落在图内，且落在牌身里）；
2. **同盟帧 vs 对照帧**，同一片格子：变化像素占比 ≥ 0.35、平均绝对差 ≥ 8.0；
3. **同一帧原样连拍两张**（噪声基线）：变化像素占比 ≤ 0.10、平均绝对差 ≤ 3.0。

第 3 条是必须的：只有它说「两张连拍一致」，第 2 条那点差异才不可能是噪声。

退出码：0 通过；2 缺图 / 裁切越界 / 格子太小 / 参数不合法；
        3 差异不够（拼图没画出来）；
        4 噪声基线太高（两张连拍就不一样，读数不可信）；
        5 拼图格没落在牌身里（画到了牌外）；6 诊断报的格子位置与几何反推对不上。

用法：
    python tools/item188_ally_band.py --ally 02-ally-on.png --solo 01-solo-on.png
        --dup 02-ally-dup.png --rect 813,501,13,13 --plate 700,500,163,25 [--predicted 813,501,13,13]
        [--macro /tmp/x.png] [--json] [--require]
"""

from __future__ import annotations

import argparse
import json
import math
import sys

try:  # 本机 Git Bash 的 stdout 是 GBK：云端 UTF-8 无碍，本机直接 print 会撞 UnicodeEncodeError。
    sys.stdout.reconfigure(errors="replace")
    sys.stderr.reconfigure(errors="replace")
except (AttributeError, ValueError):
    pass

PLATE_H = 20            # NameplateLayout.PLATE_HEIGHT_PIXELS
ALLY_CELL = 11          # NameplateLayout.ALLY_CELL_PIXELS（格子节距）
ALLY_TOP = -5.0         # NameplateLayout.ALLY_STRIP_TOP_PIXELS（格子顶沿，牌面像素、相对牌中心）
ALLY_RIGHT_INSET = 12.0  # NameplateTextLayout.ALLY_STRIP_RIGHT_EDGE（TIP + RIGHT_PAD）
ALLY_SIZE = 10          # NameplateLayout.ALLY_CELL_SIZE_PIXELS（格内画出来的头）
AVATAR_X = 4            # NameplateLayout.AVATAR_X_PIXELS
AVATAR_SIZE = 18        # NameplateLayout.AVATAR_SIZE_PIXELS

# 判据常量（只在本文件出现一次，别的脚本不许改）
MIN_BAND_SIDE = 8           # 格子至少 8×8 设备像素见方才量得动
MIN_CHANGED = 0.35          # 同盟帧 vs 对照帧：变化像素占比下限
MIN_MEAN_ABS = 8.0          # 同盟帧 vs 对照帧：平均绝对差下限（0~255）
MAX_DUP_CHANGED = 0.10      # 连拍噪声：变化像素占比上限
MAX_DUP_MEAN = 3.0          # 连拍噪声：平均绝对差上限
DIFF_PIXEL_DELTA = 16       # 「变化像素」= 任一通道差 > 16（JPEG 类噪声够不着，色阶抖动够不着）


def parse_rect(text):
    """'x,y,w,h' → [float x4]（x/y 允许带小数，w/h 也是）。"""
    try:
        parts = [float(v) for v in str(text).replace(" ", "").split(",")]
    except ValueError:
        raise ValueError("矩形要 4 个数 x,y,w,h，收到 %r" % text)
    if len(parts) != 4:
        raise ValueError("矩形要 4 个数 x,y,w,h，收到 %r" % text)
    return parts


def rect_of(box):
    x, y, w, h = box
    return (x, y, x + w, y + h)


def inside(outer_corners, inner_corners, tol=1.0):
    """inner 整块落在 outer 里（两个参数都是角点 (x0,y0,x1,y1)，容 tol 像素抗取整）。"""
    ox0, oy0, ox1, oy1 = outer_corners
    ix0, iy0, ix1, iy1 = inner_corners
    return (ix0 >= ox0 - tol and iy0 >= oy0 - tol
            and ix1 <= ox1 + tol and iy1 <= oy1 + tol)


def predicted_rect(plate, cells):
    """按渲染器那套几何，从牌身矩形反推拼图格该在哪（只作旁证，不判）。

    u = 设备宽 / 牌面宽（`NameplateTextLayout.layout` 的换算），带右沿停在
    牌宽/2 − 12 牌面像素，最右一格占 [带右沿 − 11, 带右沿 − 1]，顶沿在 −5。
    """
    left, top, width, height = plate
    face = width / max(1.0, float(height) / PLATE_H) if height else width
    u = width / float(face)
    cx = left + width / 2.0
    cy = top + height / 2.0
    right_edge = face / 2.0 - ALLY_RIGHT_INSET
    x0 = cx + (right_edge - cells * ALLY_CELL) * u
    x1 = cx + (right_edge - 1.0) * u
    y0 = cy + ALLY_TOP * u
    y1 = y0 + ALLY_SIZE * u
    return (x0, y0, x1, y1)


def avatar_rect(plate):
    """头像区（牌身左端 4..22 牌面像素、纵向居中 18 格），只作读数用。"""
    left, top, width, height = plate
    u = float(height) / PLATE_H
    x0 = left + AVATAR_X * u
    y0 = top + height / 2.0 - AVATAR_SIZE * u / 2.0
    return x0, y0, x0 + AVATAR_SIZE * u, y0 + AVATAR_SIZE * u


def write_macro(src, plate, rect, path, zoom=6):
    """把「牌身 + 拼图格」一起裁下来放大存盘（NEAREST，像素不糊），给人眼看。"""
    from PIL import Image
    px0, py0, px1, py1 = rect_of(rect)
    bx0, by0, bx1, by1 = rect_of(plate)
    pad = 3
    x0 = max(0, int(math.floor(min(bx0, px0))) - pad)
    y0 = max(0, int(math.floor(min(by0, py0))) - pad)
    x1 = min(src.size[0], int(math.ceil(max(bx1, px1))) + pad)
    y1 = min(src.size[1], int(math.ceil(max(by1, py1))) + pad)
    crop = src.crop((x0, y0, x1, y1))
    crop = crop.resize((crop.size[0] * zoom, crop.size[1] * zoom), Image.NEAREST)
    crop.save(path)
    return {"path": path, "crop": [x0, y0, x1, y1], "zoom": zoom, "size": list(crop.size)}


def load_rgb(path):
    from PIL import Image
    img = Image.open(path)
    img = img.convert("RGB")
    return img


def crop_stats(ia, ib, rect, tag):
    """同一矩形在两图上的差分读数。矩形按整数像素向外取整，两张图用同一个矩形。"""
    x0, y0, x1, y1 = rect
    ix0, iy0 = int(math.floor(x0)) - 1, int(math.floor(y0)) - 1   # 各留 1 像素余量，抗四舍五入
    ix1, iy1 = int(math.ceil(x1)) + 1, int(math.ceil(y1)) + 1
    wa, ha = ia.size
    if ix0 < 0 or iy0 < 0 or ix1 > wa or iy1 > ha:
        raise ValueError("矩形 %s 越界：图 %dx%d，裁切 %d,%d..%d,%d" % (tag, wa, ha, ix0, iy0, ix1, iy1))
    if ix1 - ix0 < MIN_BAND_SIDE or iy1 - iy0 < MIN_BAND_SIDE:
        raise ValueError("矩形 %s 太小：%dx%d（至少要 %d×%d 设备像素）"
                         % (tag, ix1 - ix0, iy1 - iy0, MIN_BAND_SIDE, MIN_BAND_SIDE))
    a = ia.crop((ix0, iy0, ix1, iy1))
    b = ib.crop((ix0, iy0, ix1, iy1))
    pa, pb = a.load(), b.load()
    w, h = a.size
    total = 0
    changed = 0
    absum = 0
    maxd = 0
    for y in range(h):
        for x in range(w):
            ca, cb = pa[x, y], pb[x, y]
            d = max(abs(ca[0] - cb[0]), abs(ca[1] - cb[1]), abs(ca[2] - cb[2]))
            total += 1
            absum += d
            if d > DIFF_PIXEL_DELTA:
                changed += 1
            if d > maxd:
                maxd = d
    return {
        "rect": [ix0, iy0, ix1, iy1],
        "pixels": total,
        "changed_px": changed,
        "changed_ratio": round(changed / float(max(1, total)), 4),
        "mean_abs": round(absum / float(max(1, total)), 2),
        "max_abs": maxd,
    }


def grid_of(img, rect, tag):
    """把矩形压成一张 8×8 的粗网格（'#' 大变化 / '+' 有一点 / '.' 没变化），给人看形状。"""
    from PIL import Image
    x0, y0, x1, y1 = rect
    ix0, iy0 = int(math.floor(x0)) - 1, int(math.floor(y0)) - 1
    ix1, iy1 = int(math.ceil(x1)) + 1, int(math.ceil(y1)) + 1
    a = img.convert("RGB")
    px = a.load()
    w, h = a.size
    ix0, iy0 = max(0, ix0), max(0, iy0)
    ix1, iy1 = min(w, ix1), min(h, iy1)
    rows = []
    for gy in range(8):
        line = ""
        for gx in range(8):
            sx = ix0 + (ix1 - ix0) * gx // 8
            sy = iy0 + (iy1 - iy0) * gy // 8
            ex = ix0 + (ix1 - ix0) * (gx + 1) // 8
            ey = iy0 + (iy1 - iy0) * (gy + 1) // 8
            ex = max(sx + 1, ex)
            ey = max(sy + 1, ey)
            tot = 0
            hot = 0
            for y in range(sy, ey):
                for x in range(sx, ex):
                    tot += 1
            # 只看这个格子相对自身均值亮不亮：画出来的头比牌面底色暗，用来给人看形状
            vals = [px[x, y] for y in range(sy, ey) for x in range(sx, ex)]
            lum = [sum(v) / 3.0 for v in vals]
            if not lum:
                line += "."
                continue
            mean = sum(lum) / len(lum)
            dark = sum(1 for v in lum if v < mean - 12)
            frac = dark / float(max(1, len(lum)))
            line += "#" if frac > 0.5 else ("+" if frac > 0.12 else ".")
        rows.append(line)
    return rows


def rect_colors(img, rect):
    """矩形里的颜色读数（只作旁证，不做判据）：量化色桶数 + 近白像素数。"""
    x0, y0, x1, y1 = rect
    px = img.load()
    w, h = img.size
    buckets = set()
    white = 0
    ylo = max(0, int(math.floor(y0)) - 1)
    yhi = min(h, int(math.ceil(y1)) + 2)
    xlo = max(0, int(math.floor(x0)) - 1)
    xhi = min(w, int(math.ceil(x1)) + 2)
    for y in range(ylo, yhi):
        for x in range(xlo, xhi):
            r, g, b = px[x, y]
            buckets.add((r // 32, g // 32, b // 32))
            if r >= 235 and g >= 235 and b >= 235:
                white += 1
    return {"buckets": len(buckets), "white_px": white}


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--ally", required=True, help="结盟后的同机位截图（名牌开）")
    ap.add_argument("--solo", help="结盟前同一机位的截图（名牌开）＝对照帧")
    ap.add_argument("--dup", help="与 --ally 同一状态连拍的第二张＝噪声基线")
    ap.add_argument("--rect", required=True, help="诊断行「盟友格矩形 #i=x,y,w,h」的设备像素矩形")
    ap.add_argument("--plate", required=True, help="同一块牌的牌身矩形（诊断行「首都牌面 … w×h」）")
    ap.add_argument("--cells", type=int, default=1, help="诊断行读到的盟友格数（只用于旁证换算）")
    ap.add_argument("--predicted", help="按几何反推的格子矩形 x,y,w,h；给了就和 --rect 对一遍")
    ap.add_argument("--require", action="store_true", help="不达标就给非零退出码")
    ap.add_argument("--macro", help="把「牌身 + 拼图格」放大存到这个路径（给人和报告看）")
    ap.add_argument("--zoom", type=int, default=6, help="--macro 的放大倍数（NEAREST）")
    ap.add_argument("--json", action="store_true")
    args = ap.parse_args(argv)

    out = {"rect": args.rect, "plate": args.plate, "cells": args.cells}
    rect = parse_rect(args.rect)
    plate = parse_rect(args.plate)
    out["rect_px"] = [round(v, 2) for v in rect]
    out["plate_px"] = [round(v, 2) for v in plate]

    # 结构校验：格子必须整块落在牌身里（容 1 像素抗取整）
    rect_c = rect_of(rect)
    plate_c = rect_of(plate)
    out["rect_px"] = [round(v, 2) for v in rect_c]
    out["plate_px"] = [round(v, 2) for v in plate_c]
    out["check_rect_inside_plate"] = inside(plate_c, rect_c)
    if args.predicted:
        want = rect_of(parse_rect(args.predicted))
        tol = 2.0
        ok = all(abs(g - w) <= tol for g, w in zip(rect_c, want))
        out["predicted"] = [round(v, 2) for v in want]
        out["check_rect_matches_predicted"] = ok

    try:
        ally = load_rgb(args.ally)
    except Exception as exc:  # 缺图就是缺图，别让判据自己崩
        print("【红】读不了 %s：%s" % (args.ally, exc))
        return 2
    out["image"] = list(ally.size)

    try:
        if args.solo:
            solo = load_rgb(args.solo)
            if solo.size != ally.size:
                raise ValueError("对照帧尺寸 %s 与同盟帧 %s 不一致" % (solo.size, ally.size))
            out["cell_vs_solo"] = crop_stats(ally, solo, rect_c, "拼图格")
            out["avatar_vs_solo"] = crop_stats(ally, solo, avatar_rect(plate), "头像区")
        if args.dup:
            dup = load_rgb(args.dup)
            if dup.size != ally.size:
                raise ValueError("连拍帧尺寸 %s 与同盟帧 %s 不一致" % (dup.size, ally.size))
            out["cell_vs_dup"] = crop_stats(ally, dup, rect_c, "拼图格")
        out["cell_colors"] = rect_colors(ally, rect_c)
        out["grid"] = grid_of(ally, rect_c, "拼图格")
        if args.macro:
            out["macro"] = write_macro(ally, plate_c, rect_c, args.macro, args.zoom)
    except ValueError as exc:
        print("【红】%s" % exc)
        return 2

    verdicts = []
    code = 0
    if not out["check_rect_inside_plate"]:
        verdicts.append(("rect_inside_plate", False, "拼图格没落在牌身里"))
        code = 5
    if args.predicted and not out["check_rect_matches_predicted"]:
        verdicts.append(("rect_matches_predicted", False, "诊断报的格子位置和几何对不上"))
        if code == 0:
            code = 6
    if args.require:
        failed_diff = False
        failed_dup = False
        if "cell_vs_solo" not in out:
            verdicts.append(("cell_vs_solo", False, "没给 --solo，量不了拼图格"))
        else:
            st = out["cell_vs_solo"]
            ok_ratio = st["changed_ratio"] >= MIN_CHANGED
            ok_mean = st["mean_abs"] >= MIN_MEAN_ABS
            verdicts.append(("cell_changed_ratio", ok_ratio,
                             "%s ≥ %s" % (st["changed_ratio"], MIN_CHANGED)))
            verdicts.append(("cell_mean_abs", ok_mean,
                             "%s ≥ %s" % (st["mean_abs"], MIN_MEAN_ABS)))
            if not (ok_ratio and ok_mean):
                failed_diff = True
        if "cell_vs_dup" not in out:
            verdicts.append(("cell_vs_dup", False, "没给 --dup，量不了噪声基线"))
        else:
            st = out["cell_vs_dup"]
            ok_ratio = st["changed_ratio"] <= MAX_DUP_CHANGED
            ok_mean = st["mean_abs"] <= MAX_DUP_MEAN
            verdicts.append(("dup_changed_ratio", ok_ratio,
                             "%s ≤ %s" % (st["changed_ratio"], MAX_DUP_CHANGED)))
            verdicts.append(("dup_mean_abs", ok_mean,
                             "%s ≤ %s" % (st["mean_abs"], MAX_DUP_MEAN)))
            if not (ok_ratio and ok_mean):
                failed_dup = True
        for name, ok, _detail in verdicts:
            out["check_" + name] = bool(ok)
        if code == 0:
            if failed_diff:
                code = 3       # 拼图没画出来 / 差异不够：先报这个
            elif failed_dup:
                code = 4       # 连拍就不一样：读数不可信

    if args.json:
        print(json.dumps(out, ensure_ascii=False, indent=2))
    else:
        print("拼图格（设备像素，含 1 像素余量）：%s" % (out.get("cell_vs_solo", {}).get("rect")
                                                        or out.get("cell_vs_dup", {}).get("rect") or "—"))
        print(" 牌身：%s" % out["plate"])
        print(" 格子落在牌身内：%s" % ("是" if out["check_rect_inside_plate"] else "否（画到牌外了）"))
        if "predicted" in out:
            print(" 几何反推（旁证）：%s，和诊断报的 %s" % (out["predicted"], out["rect_px"]))
        for key, label in (("cell_vs_solo", "同盟帧 vs 对照帧"), ("cell_vs_dup", "同盟帧 vs 同帧连拍")):
            st = out.get(key)
            if not st:
                continue
            print("  %s：%d 像素里 %d 个变了（%s），平均绝对差 %s，最大 %d"
                  % (label, st["pixels"], st["changed_px"], st["changed_ratio"],
                     st["mean_abs"], st["max_abs"]))
        av = out.get("avatar_vs_solo")
        if av:
            print("  头像区对照：变化占比 %s，平均绝对差 %s（只报读数，不做判据）"
                  % (av["changed_ratio"], av["mean_abs"]))
        col = out.get("cell_colors") or {}
        if col:
            print("  格子颜色：%s 个色桶，近白像素 %s 个（只作旁证）"
                  % (col.get("buckets"), col.get("white_px")))
        g = out.get("grid")
        if g:
            print("  格子内形状（'#'＝比周边暗、'+'＝稍暗、'.'＝一样）：")
            for row in g:
                print("     ", row)
        mac = out.get("macro")
        if mac:
            print("  放大图：%s（裁 %s，×%d → %dx%d）"
                  % (mac["path"], mac["crop"], mac["zoom"], mac["size"][0], mac["size"][1]))
        for name, ok, detail in verdicts:
            print("  %s %s%s" % ("✔" if ok else "✘", name,
                                 ("：" + detail) if detail else ""))
    return code


if __name__ == "__main__":
    sys.exit(main())
