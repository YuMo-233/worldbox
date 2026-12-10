#!/usr/bin/env python
"""item 188：同盟拼图（盟友皮肤头小格）的像素读数与判据。

## 这条带子在哪

`NameplateRenderer.drawAvatars` 把同盟拼图画在**牌身下沿之外**：一格 11 牌面像素的
格子（`NameplateLayout.ALLY_CELL_PIXELS`），格内实际画出来 10 牌面像素的头
（`ALLY_CELL_SIZE_PIXELS`），右对齐到 `牌宽/2 - RIGHT_PAD(4)`，纵向从牌中心往下
`ALLY_STRIP_TOP_PIXELS = 牌高/2 + 1` 起。

已知诊断行给的是**牌面矩形（GUI 像素）**、截图是**设备像素**，两者差 `GUI×N`；而
「牌高 = 20 牌面像素」是唯一的换算桥（`tools/item188_plate_readings.py` 同一个口径）。
所以牌面像素 → 设备像素的倍数 `u = 牌高设备像素 / 20`，拼图带（n 格）在设备像素上是：

    x ∈ [左 + 宽/2 − (4 + 11·n)·u,  左 + 宽/2 − 4·u]
    y ∈ [上 + 高/2 + 11·u,          上 + 高/2 + 21·u]

这条带子里除了盟友头像**什么都没有**（牌身到 `高/2` 就结束了），所以
「开图里这条带子有手感像素 vs 关图里这条带子是原地形」就是拼图真的画出来的直接证据。

## 判据（`--require` 才有退出码）

1. 带子本身得是个能测的矩形（≥ 8×8 设备像素，且整块落在图内）；
2. **同盟帧 vs 对照帧**，同一片带子：变化像素占比 ≥ 0.35、平均绝对差 ≥ 8.0；
3. **同一帧原样连拍两张**（噪声基线）：变化像素占比 ≤ 0.10、平均绝对差 ≤ 3.0。

第 3 条是必须的：云端 llvmpipe 的噪声是低频的，只有跟「同一帧什么都不动再拍一张」
比，才能说第 2 条那点差异不是噪声。

退出码：0 通过；2 缺图 / 裁切越界 / 带子太小；3 差异不够（拼图没画出来）；
        4 噪声基线太高（两张连拍就不一样，读数不可信）。

用法：
    python tools/item188_ally_band.py --ally 02-ally-on.png --solo 01-solo-on.png
        --dup 02-ally-dup.png --box 583,412,120,25 --gui-scale 2 --count 1 [--json] [--require]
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
ALLY_TOP = 11.0         # NameplateLayout.ALLY_STRIP_TOP_PIXELS（= 牌高/2 + 1）
ALLY_SIZE = 10          # NameplateLayout.ALLY_CELL_SIZE_PIXELS（格内画出来的头）
RIGHT_PAD = 4.0         # NameplateTextLayout.RIGHT_PAD
AVATAR_X = 4            # NameplateLayout.AVATAR_X_PIXELS
AVATAR_SIZE = 18        # NameplateLayout.AVATAR_SIZE_PIXELS

# 判据常量（只在本文件出现一次，别的脚本不许改）
MIN_BAND_SIDE = 8           # 带子至少 8 设备像素见方才量得动
MIN_CHANGED = 0.35          # 同盟帧 vs 对照帧：变化像素占比下限
MIN_MEAN_ABS = 8.0          # 同盟帧 vs 对照帧：平均绝对差下限（0~255）
MAX_DUP_CHANGED = 0.10      # 连拍噪声：变化像素占比上限
MAX_DUP_MEAN = 3.0          # 连拍噪声：平均绝对差上限
DIFF_PIXEL_DELTA = 16       # 「变化像素」= 任一通道差 > 16（JPEG 类噪声够不着，色阶抖动够不着）


def band_rect(box, gui_scale, cells):
    """诊断行的牌面矩形（GUI 像素）+ GUI 倍率 + 拼图格数 → 设备像素矩形 (x0, y0, x1, y1)。"""
    left, top, width, height = box
    n = gui_scale
    u = height * n / float(PLATE_H)          # 1 牌面像素 = u 设备像素
    cx = left * n + width * n / 2.0
    cy = top * n + height * n / 2.0
    # 拼图贴牌身右端画：NameplateRenderer 里 rightEdge = hw - RIGHT_PAD（local 原点在牌中心、
    # 正 x 朝右），一格在 rightEdge 左侧 11 牌面像素处起画、宽 10。换到设备像素就是从牌的
    # **右边缘**往回减 4 牌面像素，不是在中心左右对称 —— 早期写成 cx - RIGHT_PAD*u 把带子
    # 整体裁到了中心左侧 75 px 外的空地上，云端首跑因此 255 像素里只变了 9 个（2026-12-10，
    # run 48464321511 的 item188-ally-band.json）。
    x1 = cx + width * n / 2.0 - RIGHT_PAD * u
    x0 = x1 - ALLY_CELL * cells * u
    y0 = cy + ALLY_TOP * u
    y1 = y0 + ALLY_SIZE * u
    return x0, y0, x1, y1


def avatar_rect(box, gui_scale):
    """头像区（牌身左端 4..22 牌面像素、纵向居中 18 格），只作读数用。"""
    left, top, width, height = box
    n = gui_scale
    u = height * n / float(PLATE_H)
    # 牌面局部原点在牌中心：头像贴左缘画（NameplateRenderer :764 `x0 = -hw + AVATAR_X`），
    # 换到设备像素就是「牌的左边缘 + 4u」（box 的 left 已经是牌左边缘，不能再减半个宽）。
    x0 = left * n + AVATAR_X * u
    y0 = top * n + height * n / 2.0 - AVATAR_SIZE * u / 2.0
    return x0, y0, x0 + AVATAR_SIZE * u, y0 + AVATAR_SIZE * u


def plate_body_rect(box, gui_scale):
    """牌身（诊断行给的那块矩形）的设备像素矩形。"""
    left, top, width, height = box
    n = gui_scale
    return left * n, top * n, (left + width) * n, (top + height) * n


def write_macro(src, box, gui_scale, cells, path, zoom=6):
    """把「牌身 + 拼图带」一起裁下来放大存盘（NEAREST，像素不糊），给人眼看。"""
    from PIL import Image
    bx0, by0, bx1, by1 = plate_body_rect(box, gui_scale)
    sx0, sy0, sx1, sy1 = band_rect(box, gui_scale, cells)
    pad = 3
    x0 = max(0, int(math.floor(min(bx0, sx0))) - pad)
    y0 = max(0, int(math.floor(min(by0, sy0))) - pad)
    x1 = min(src.size[0], int(math.ceil(max(bx1, sx1))) + pad)
    y1 = min(src.size[1], int(math.ceil(max(by1, sy1))) + pad)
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


def band_color_readings(img, rect):
    """带子里的颜色读数（只作旁证，不做判据）：量化色桶数 + 近白像素数。"""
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
    ap.add_argument("--box", required=True, help="诊断行里同盟城那块牌的矩形（GUI 像素）x,y,w,h")
    ap.add_argument("--gui-scale", type=int, default=1)
    ap.add_argument("--count", type=int, default=1, help="诊断行读到的盟友格数")
    ap.add_argument("--require", action="store_true", help="不达标就给非零退出码")
    ap.add_argument("--macro", help="把「牌身 + 拼图带」放大存到这个路径（给人和报告看）")
    ap.add_argument("--zoom", type=int, default=6, help="--macro 的放大倍数（NEAREST）")
    ap.add_argument("--json", action="store_true")
    args = ap.parse_args(argv)

    code = 0
    out = {"box": args.box, "gui_scale": args.gui_scale, "count": args.count}
    try:
        box = [int(v) for v in args.box.replace(" ", "").split(",")]
        if len(box) != 4:
            raise ValueError("--box 要 4 个数 x,y,w,h")
    except ValueError as exc:
        print("【红】%s" % exc)
        return 2
    out["band"] = [round(v, 2) for v in band_rect(box, args.gui_scale, args.count)]
    out["avatar"] = [round(v, 2) for v in avatar_rect(box, args.gui_scale)]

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
            out["band_vs_solo"] = crop_stats(ally, solo, band_rect(box, args.gui_scale, args.count), "拼图带")
            out["avatar_vs_solo"] = crop_stats(ally, solo, avatar_rect(box, args.gui_scale), "头像区")
        if args.dup:
            dup = load_rgb(args.dup)
            if dup.size != ally.size:
                raise ValueError("连拍帧尺寸 %s 与同盟帧 %s 不一致" % (dup.size, ally.size))
            out["band_vs_dup"] = crop_stats(ally, dup, band_rect(box, args.gui_scale, args.count), "拼图带")
        out["band_colors"] = band_color_readings(ally, band_rect(box, args.gui_scale, args.count))
        if args.macro:
            out["macro"] = write_macro(ally, box, args.gui_scale, args.count, args.macro, args.zoom)
    except ValueError as exc:
        print("【红】%s" % exc)
        return 2

    verdicts = []
    failed_diff = False
    failed_dup = False
    if args.require:
        if "band_vs_solo" not in out:
            verdicts.append(("band_vs_solo", False, "没给 --solo，量不了拼图带"))
        else:
            st = out["band_vs_solo"]
            ok_ratio = st["changed_ratio"] >= MIN_CHANGED
            ok_mean = st["mean_abs"] >= MIN_MEAN_ABS
            verdicts.append(("band_changed_ratio", ok_ratio,
                             "%s %s 下限" % (st["changed_ratio"], MIN_CHANGED)))
            verdicts.append(("band_mean_abs", ok_mean,
                             "%s %s 下限" % (st["mean_abs"], MIN_MEAN_ABS)))
        if "band_vs_dup" not in out:
            verdicts.append(("band_vs_dup", False, "没给 --dup，量不了噪声基线"))
        else:
            st = out["band_vs_dup"]
            verdicts.append(("dup_changed_ratio", st["changed_ratio"] <= MAX_DUP_CHANGED,
                             "%s 上限 %s" % (st["changed_ratio"], MAX_DUP_CHANGED)))
            verdicts.append(("dup_mean_abs", st["mean_abs"] <= MAX_DUP_MEAN,
                             "%s 上限 %s" % (st["mean_abs"], MAX_DUP_MEAN)))
        for name, ok, detail in verdicts:
            out["check_" + name] = ok
            if not ok:
                if name.startswith("dup_"):
                    failed_dup = True
                else:
                    failed_diff = True
        if failed_diff:
            code = 3       # 拼图没画出来 / 差异不够：先报这个
        elif failed_dup:
            code = 4       # 连拍就不一样：读数不可信

    if args.json:
        print(json.dumps(out, ensure_ascii=False, indent=2))
    else:
        print("拼图带（设备像素，含 1 像素余量）：%s" % (out.get("band_vs_solo", {}).get("rect") or out.get("band_vs_dup", {}).get("rect") or "—"))
        print("  头像区（旁证，不变才对）：%s" % out["avatar"])
        for key, label in (("band_vs_solo", "同盟帧 vs 对照帧"), ("band_vs_dup", "同盟帧 vs 同帧连拍")):
            st = out.get(key)
            if not st:
                continue
            print("  %s：%d 像素里 %d 个变了（%s，下限/上限见判据），平均绝对差 %s，最大 %d"
                  % (label, st["pixels"], st["changed_px"], st["changed_ratio"], st["mean_abs"], st["max_abs"]))
        av = out.get("avatar_vs_solo")
        if av:
            print("  头像区对照：变化占比 %s，平均绝对差 %s（只报读数，不做判据）"
                  % (av["changed_ratio"], av["mean_abs"]))
        col = out.get("band_colors") or {}
        if col:
            print("  带子颜色：%s 个色桶，近白像素 %s 个（皮肤头的眼白；只作旁证）"
                  % (col.get("buckets"), col.get("white_px")))
        mac = out.get("macro")
        if mac:
            print("  放大图：%s（裁 %s，×%d → %dx%d）"
                  % (mac["path"], mac["crop"], mac["zoom"], mac["size"][0], mac["size"][1]))
        for name, ok, detail in verdicts:
            print("  %s %s：%s" % ("✔" if ok else "✘", name, detail))
    return code


if __name__ == "__main__":
    sys.exit(main())
