#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""在截图里定位「视角被强制」提示行，切出**汉字基准框**给 G240 当基准用。

## 为什么要这个工具
G240 的判据是「名牌汉字跟提示行汉字同签名」（笔画游程众数 + 字形墨迹高差）。
基准框必须**只含提示行的汉字**：

- 拿整块牌面当基准 = 名牌跟名牌自己比，循环论证（上一版就栽在这，`344,86,160,22`
  实际落在军牌内部）；
- 拿整行提示当基准 = 汉字笔画（1 设备像素）+ ASCII 笔画（guiScale 个设备像素）混在
  一起，笔画游程众数会被 ASCII 拉高，名牌汉字段就假红。

所以这里按「先找横幅带 → 再找文字 → 按字间距切出开头那段汉字」的次序切框。

## 几何（代码里钉死的，不是猜的）
`src/main/java/com/yumo233/worldbox/client/ui/SandboxHud.java:158-171`
`renderForcedBanner`：`y = MARGIN + LINE_HEIGHT * 3 = 6 + 30 = 36`（GUI 像素），
底色 `graphics.fill(x-4, y-2, x+width+4, y+LINE_HEIGHT, 0xC0000000)`
→ 底色带高 12 GUI 像素、水平居中；文字 `drawString(font, line, x, y, 0xFFFFFFFF, true)` 纯白。
guiScale=2 时底色带落在设备 y 68..92。找到带子后**只认带内 ≥200 的纯白墨迹**，
所以带子外面的牌面白描边、地形高光都进不来。

## 判定
- 带子高 ≈ 12×guiScale（±2×guiScale）、带内暗像素 ≥ 35% 屏宽（横幅底色比普通牌底实）；
- 文字外框水平居中（|中心 - 屏宽/2| ≤ 20 设备像素）、字高 12..28；
- 汉字段 ≥ 4 个字簇、后面的 ASCII 段 ≥ 8 个字簇（`视角被强制：` + `OVERVIEW`）；
- 给了 `--plates` 时，汉字框与任何牌矩形**不许相交**（这就是「基准里不许有名牌像素」）。

通过时把可直接粘进 `g240_text_density.py` 的 `名字=x,y,w,h@阈值` 打到 stdout（`--json` 里也有）。

用法：
    python tools/g240_banner.py --shot docs/debug_shots/nameplate-hd/02-ortho.png \
        --gui-scale 2 --plates .tmp-hd/o_boxes.txt --json .tmp-hd/banner.json
退出码 0 = 找到横幅汉字基准框且与牌框无交。
"""
import argparse
import json
import sys

import numpy as np
from PIL import Image

try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass

FILL_ALPHA_DARK = 80     # 0xC0000000 叠在场景上 → 场景亮度 × 0.25，实测 ≤64
TEXT_THR = 200           # 横幅文字是纯白 0xFFFFFFFF
BAND_HEIGHT_GUI = 12     # fill 从 y-2 到 y+LINE_HEIGHT(10)
BAND_HEIGHT_TOL_GUI = 2  # 带高容差（渲染取整）
DARK_ROW_FRAC = 0.35     # 带内暗像素占屏宽的下限（横幅很长，实测 ~0.8）
CENTER_TOL = 20          # 文字外框水平居中的容差（设备像素）
MIN_CJK_DEV = 40         # 汉字段最少宽度（设备像素）：4 个汉字 ≈ 60+，单个字 ≈ 16
MIN_ASCII_CLUSTERS = 8   # 汉字段后面期望有「OVERVIEW」8 个字簇（不够只作软告警）
CJK_GAP_MAX = 4          # 汉字之间的列间隙上限（设备像素）；再大就算换段
# 同一「块 UI 文字」内部列间隙上限。实测 02-ortho.png：横幅内部词间隙最大 11
# （"OVERVIEW (/worldbox view force auto)" 的空格），AUI HUD 面板的白字离横幅 130。
# 取 24 落在两者中间：既能把横幅当成一整块，又能把面板切出去。
UI_GAP = 24


def load_lum(path):
    a = np.asarray(Image.open(path).convert("RGB")).astype(np.int32)
    return a.max(axis=2)


def fill_columns(lum, y0, y1, dark_frac_min=0.5, gap_max=6):
    """横幅底色的横向范围 (x0, x1)（带内暗像素占比 ≥ dark_frac_min 的最外两列之间）。

    为什么要先切这一刀：底色是 0xC0000000，带外的场景保持原亮度。
    远机位（600/900/1280 格）天空本来就亮，带外亮像素与带内白字被 `text_groups`
    的 UI_GAP 合并成一整块（实测 x0..854 全算成文字），切出来的「汉字段」变成
    166 像素的宽亮块、笔画众数 24 → 判「横幅在场」必假红。
    底色范围就是横幅的水平外延（fill 从 x-4 到 x+width+4），先把带内白字裁到里面。
    底色被白字打断时会裂成小段，用 gap_max 把小缝并回去（实测缝 ≤2 列）。
    """
    band = lum[y0:y1, :] <= FILL_ALPHA_DARK
    frac = band.mean(axis=0)
    hot = frac >= dark_frac_min
    runs = []
    x = 0
    n = len(hot)
    while x < n:
        if hot[x]:
            x0 = x
            while x < n and hot[x]:
                x += 1
            if runs and x0 - runs[-1][1] <= gap_max:
                runs[-1] = (runs[-1][0], x)
            else:
                runs.append((x0, x))
        else:
            x += 1
    if not runs:
        return None
    return max(runs, key=lambda r: r[1] - r[0])


def find_bands(lum, gui_scale):
    """返回所有「一整行里暗像素够多」的连续行段 [(y0,y1), ...]。"""
    H, W = lum.shape
    dark = lum <= FILL_ALPHA_DARK
    counts = dark.sum(axis=1)
    hot = counts >= DARK_ROW_FRAC * W
    bands = []
    y = 0
    while y < H:
        if hot[y]:
            y0 = y
            while y < H and hot[y]:
                y += 1
            bands.append((y0, y))
        else:
            y += 1
    return bands, counts


def column_clusters(mask, gap_max):
    """按列有没有墨迹切字簇。返回 [(x0, x1_exclusive), ...]（相对 region）。"""
    cols = mask.any(axis=0)
    clusters = []
    x = 0
    n = len(cols)
    while x < n:
        if cols[x]:
            x0 = x
            while x < n and cols[x]:
                x += 1
            clusters.append([x0, x])
        else:
            x += 1
    # 合并间隙 ≤ gap_max 的相邻簇（汉字笔画之间常隔 1~2 列）
    merged = []
    for c in clusters:
        if merged and c[0] - merged[-1][1] <= gap_max:
            merged[-1][1] = c[1]
        else:
            merged.append(c)
    return [tuple(c) for c in merged]


def text_groups(mask, gap=UI_GAP):
    """把带内纯白墨迹按列切成「几块 UI 文字」，块之间空列 > gap 就算断开。

    为什么需要：AUI HUD 的面板白色文字和「视角被强制」横幅常落在同一带高度上，
    直接对整带取 ink_bbox 会把面板算进来 —— 宽度虚高、中心偏移，居中判据必红。
    返回 [(x0, x1_exclusive), ...]（全图列坐标）。
    """
    cols = mask.any(axis=0)
    groups = []
    x = 0
    n = len(cols)
    while x < n:
        if cols[x]:
            x0 = x
            while x < n and cols[x]:
                x += 1
            groups.append([x0, x])
        else:
            x += 1
    merged = []
    for g in groups:
        if merged and g[0] - merged[-1][1] <= gap:
            merged[-1][1] = g[1]
        else:
            merged.append(g)
    return [tuple(g) for g in merged]


def ink_bbox(mask):
    rows = np.where(mask.any(axis=1))[0]
    cols = np.where(mask.any(axis=0))[0]
    if len(rows) == 0:
        return None
    return int(cols[0]), int(rows[0]), int(cols[-1] - cols[0] + 1), int(rows[-1] - rows[0] + 1)


def runs_hist(mask, axis):
    """axis=1 横向游程，axis=0 纵向游程。返回 {长度: 次数}（与 g240_text_density.py 同口径）。"""
    from collections import Counter
    hist = Counter()
    lines = mask if axis == 1 else mask.T
    for line in lines:
        n = len(line)
        i = 0
        while i < n:
            if line[i]:
                j = i
                while j < n and line[j]:
                    j += 1
                hist[j - i] += 1
                i = j
            else:
                i += 1
    return hist


def stroke_mode_of(mask, max_run=30):
    """笔画宽众数。汉字（unifont）笔画 1 设备像素，ASCII 是 guiScale 个设备像素。"""
    hist = runs_hist(mask, 1) + runs_hist(mask, 0)
    hist = {k: c for k, c in hist.items() if k <= max_run}
    if not hist:
        return 0
    return max(hist.items(), key=lambda kv: kv[1])[0]


def cluster_ink(band_mask, cluster):
    """单个字簇的 (墨迹高, 笔画众数)。"""
    sub = band_mask[:, cluster[0]:cluster[1]]
    rows = np.where(sub.any(axis=1))[0]
    h = int(rows.max() - rows.min() + 1) if len(rows) else 0
    return h, stroke_mode_of(sub)


def pick_cjk_run(clusters, band_mask):
    """切出「从行首到第一个非汉字处」的字簇数。返回 (k, 用的哪条规则)。"""
    if not clusters:
        return 0, "没有字簇"
    if len(clusters) == 1:
        return 1, "只有一个字簇"
    w0 = clusters[0][1] - clusters[0][0]
    rest = [c[1] - c[0] for c in clusters[1:]]
    med = float(np.median(rest))
    # 规则 1：汉字满格、相邻字常连成一片；ASCII 字母逐字分开 → 首簇特别宽
    if w0 >= 2.5 * med:
        return 1, "首簇 %d 像素 ≥2.5×其后字宽中位数 %d（汉字连片）" % (w0, int(med))
    # 规则 2：汉字之间的列间隙随字号变（guiScale=2 时 3~5 像素，字与标点之间更大），
    # 所以阈值按字宽缩放；只有「空隙够大 **且** 后面那个簇不像汉字」才算换段，
    # 免得把「被」这种字距偏大的汉字切掉半句。
    glyph_w = max(w0, 6)
    gap_max = max(CJK_GAP_MAX, int(round(0.45 * glyph_w)))
    for i in range(1, len(clusters)):
        gap = clusters[i][0] - clusters[i - 1][1]
        if gap <= gap_max:
            continue
        h, stroke = cluster_ink(band_mask, clusters[i])
        if h >= 12 and (clusters[i][1] - clusters[i][0]) >= 5 and stroke == 1:
            continue   # 还是汉字（字距偏大而已）
        return i, "第 %d 簇前有 %d 像素空隙且不像汉字（字高 %d 笔画 %d）" % (i, gap, h, stroke)
    # 规则 3：笔画众数（ASCII 笔画 2 设备像素，汉字 1）
    for i in range(3, len(clusters)):
        c = clusters[i]
        if stroke_mode_of(band_mask[:, c[0]:c[1]]) >= 2:
            return i, "第 %d 簇笔画众数 ≥2（ASCII 起头）" % i
    return len(clusters), "三条规则都没找到断点"


def parse_plates(path):
    """读牌矩形，认三种写法（前两种直接吃 tools/g240_plate_boxes.py 的输出）：

    * `x=218 y=328 w=202 h=55 area=10476`（g240_plate_boxes.py 现行格式）
    * `(10476, 218, 328, 202, 55)`（老格式：面积在最前）
    * `名字=x,y,w,h` / `x,y,w,h`

    牌矩形是「labels on/off 差集」连通块，抓到什么就都当候选 —— 只要基准框不跟任何候选
    相交就够严了。
    """
    import re, os
    if not os.path.exists(path):
        raise SystemExit(
            "牌矩形文件不存在：%s\n"
            "先用 labels on/off 差集生成它：\n"
            "  python tools/g240_plate_boxes.py docs/debug_shots/nameplate-hd/_o-off.png "
            "docs/debug_shots/nameplate-hd/_o-on.png > .tmp-hd/o_boxes.txt" % path)
    with open(path, encoding="utf-8", errors="replace") as f:
        text = f.read()
    boxes = []
    for m in re.finditer(r"x\s*=\s*(-?\d+)\s+y\s*=\s*(-?\d+)\s+w\s*=\s*(-?\d+)\s+h\s*=\s*(-?\d+)", text):
        box = tuple(int(g) for g in m.groups())
        if box[2] > 8 and box[3] > 8 and box not in boxes:
            boxes.append(box)
    for m in re.finditer(r"\(\s*-?\d+\s*,\s*(-?\d+)\s*,\s*(-?\d+)\s*,\s*(-?\d+)\s*,\s*(-?\d+)\s*\)", text):
        box = tuple(int(g) for g in m.groups())
        if box[2] > 8 and box[3] > 8 and box not in boxes:
            boxes.append(box)
    for m in re.finditer(r"(-?\d+)\s*,\s*(-?\d+)\s*,\s*(-?\d+)\s*,\s*(-?\d+)", text):
        box = tuple(int(g) for g in m.groups())
        if box[2] > 8 and box[3] > 8 and box not in boxes and 0 <= box[0] < 4096 and 0 <= box[1] < 2160:
            boxes.append(box)
    return boxes


def intersects(a, b):
    ax, ay, aw, ah = a
    bx, by, bw, bh = b
    return not (ax + aw <= bx or bx + bw <= ax or ay + ah <= by or by + bh <= ay)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--shot", required=True)
    ap.add_argument("--gui-scale", type=int, default=2)
    ap.add_argument("--plates", help="牌矩形文件（每行 x,y,w,h 或 名字=x,y,w,h）")
    ap.add_argument("--json")
    ap.add_argument("--crop-out", help="把汉字基准框裁出来另存一张 PNG（只存盘，不用回看）")
    ap.add_argument("--banner-only", action="store_true",
                    help="只证明横幅在场（拍前断言用）：不要求 --plates；退出的判定仍要求汉字段切得出来")
    args = ap.parse_args()

    lum = load_lum(args.shot)
    H, W = lum.shape
    expect_h = BAND_HEIGHT_GUI * args.gui_scale
    tol = BAND_HEIGHT_TOL_GUI * args.gui_scale
    bands, counts = find_bands(lum, args.gui_scale)

    problems = []
    candidates = [(b, h) for b, h in ((b, b[1] - b[0]) for b in bands)
                  if abs(h - expect_h) <= tol]
    out = {
        "shot": args.shot,
        "gui_scale": args.gui_scale,
        "screen": [W, H],
        "expect_band_height": expect_h,
        "bands": [{"y0": b[0], "y1": b[1], "height": b[1] - b[0],
                   "dark_ratio": round(float(counts[b[0]:b[1]].mean()) / W, 3)} for b in bands],
    }
    if not candidates:
        problems.append("没找到高度≈%d 设备像素的横幅带（找到的带子：%s）"
                        % (expect_h, [(b[0], b[1] - b[0]) for b in bands]))
        out["problems"] = problems
        out["pass"] = False
        print(json.dumps(out, ensure_ascii=False, indent=2))
        if args.json:
            with open(args.json, "w", encoding="utf-8") as f:
                json.dump(out, f, ensure_ascii=False, indent=2)
        return 1

        # 候选带可能不止一条（屏幕底部暗边也会像一条带）。逐条打分，只认「文字居中 +
    # 字高像一行提示 + 够宽」三项全过的；全不过就明确报「没找到横幅」，绝不退而求其次。
    scored = []
    for (c0, c1) in [bh[0] for bh in candidates]:
        bm = lum[c0:c1, :] >= TEXT_THR
        # 先按底色范围把白字裁进横幅里：远机位带外天空是亮的，不裁会把带外亮像素
        # 当文字切进来（见 fill_columns 的注释）。
        fill = fill_columns(lum, c0, c1)
        if fill and (fill[1] - fill[0]) >= int(0.2 * W):
            keep = np.zeros_like(bm)
            keep[:, fill[0]:fill[1]] = bm[:, fill[0]:fill[1]]
            bm = keep
        groups = text_groups(bm)
        if not groups:
            scored.append({"y0": c0, "y1": c1, "score": 0, "why": "带内没有纯白文字",
                           "text_groups": []})
            continue
        # 只认「含屏幕中心」的那块文字：横幅是居中画的，AUI HUD 面板在左边
        # （实测面板字 x14..22、横幅字 x152..690，中间空 130 列）。找不到就退到最宽那块。
        cx = W // 2
        pick = next((g for g in groups if g[0] <= cx < g[1]), None)
        why_pick = "含屏中心"
        if pick is None:
            pick = max(groups, key=lambda g: g[1] - g[0])
            why_pick = "最宽块"
        gmask = np.zeros_like(bm)
        gmask[:, pick[0]:pick[1]] = bm[:, pick[0]:pick[1]]
        cbb = ink_bbox(gmask)
        s_tx, s_ty, s_tw, s_th = cbb
        offset = abs(round(s_tx + s_tw / 2.0 - W / 2.0, 1))
        ok_center = offset <= CENTER_TOL
        ok_height = 12 <= s_th <= 28
        ok_width = s_tw >= int(0.25 * W)
        score = int(ok_center) + int(ok_height) + int(ok_width)
        scored.append({
            "y0": c0, "y1": c1, "score": score,
            "text_box": [s_tx, c0 + s_ty, s_tw, s_th],
            "group": [pick[0], pick[1]],
            "group_pick": why_pick,
            "group_count": len(groups),
            "center_offset": round(s_tx + s_tw / 2.0 - W / 2.0, 1),
            "why": "居中%s 字高%d%s 宽%d%s（带内 %d 块文字，取%s）" % (
                "✓" if ok_center else "✗", s_th,
                "✓" if ok_height else "✗", s_tw, "✓" if ok_width else "✗",
                len(groups), why_pick),
        })
    scored.sort(key=lambda s: (-s["score"], s["y0"]))
    out["candidates"] = scored
    best = scored[0] if scored else None
    if not best or best["score"] < 3:
        problems.append("没找到「视角被强制」横幅（候选带 %d 条，最佳 %s）" %
                        (len(scored), best["why"] if best else "无"))
        out["problems"] = problems
        out["pass"] = False
        print(json.dumps(out, ensure_ascii=False, indent=2))
        if args.json:
            with open(args.json, "w", encoding="utf-8") as f:
                json.dump(out, f, ensure_ascii=False, indent=2)
        return 1

    y0, y1 = best["y0"], best["y1"]
    band_mask = lum[y0:y1, :] >= TEXT_THR
    fill = fill_columns(lum, y0, y1)
    if fill and (fill[1] - fill[0]) >= int(0.2 * W):
        keep = np.zeros_like(band_mask)
        keep[:, fill[0]:fill[1]] = band_mask[:, fill[0]:fill[1]]
        band_mask = keep
        out["fill_columns"] = [fill[0], fill[1]]
    # 把带内墨迹裁到「横幅那一块文字」的列范围：AUI HUD 面板的字跟横幅同处一带，
    # 不裁掉的话后面的 ink_bbox / 字簇切分 / 汉字段判定全会把面板算进去。
    gx0, gx1 = best["group"]
    if gx1 - gx0 < W:
        keep = np.zeros_like(band_mask)
        keep[:, gx0:gx1] = band_mask[:, gx0:gx1]
        band_mask = keep
    bb = ink_bbox(band_mask)
    tx, ty, tw, th = bb
    text_box = [tx, y0 + ty, tw, th]
    center = tx + tw / 2.0
    out.update({
        "band": {"y0": y0, "y1": y1, "height": y1 - y0},
        "text_box": text_box,
        "text_center_offset": round(center - W / 2.0, 1),
    })

    # 切字簇：先把笔画间隙 ≤1 的并起来（同一字内的笔画）。
    clusters = column_clusters(band_mask, gap_max=1)
    widths = [c[1] - c[0] for c in clusters]
    cjk_end, how = pick_cjk_run(clusters, band_mask)
    cjk_clusters = clusters[:cjk_end]
    ascii_clusters = clusters[cjk_end:]
    # 汉字段左右各留 1 像素余量（墨迹贴边会让 g240_text_density 报截断）
    cx0 = max(0, clusters[0][0] - 1)
    cx1 = min(W, clusters[cjk_end - 1][1] + 1)
    cjk_box = [cx0, y0, cx1 - cx0, y1 - y0]
    # 名牌可能正好压在横幅带下沿（世界状态随手一变就会出现）：先把基准框按牌矩形横向裁一刀，
    # 宁可少几个汉字，也不能让基准里混进名牌像素——G240 量的就是这段的笔画签名。
    plates_now = parse_plates(args.plates) if args.plates else []
    clipped_by = []
    if plates_now:
        bx0, bx1 = cjk_box[0], cjk_box[0] + cjk_box[2]
        by0, by1 = y0, y1
        for _ in range(16):
            hit = None
            for p in plates_now:
                px0, py0, pw, ph = p
                if intersects([bx0, by0, bx1 - bx0, by1 - by0], p):
                    hit = p
                    break
            if hit is None:
                break
            px0, py0, pw, ph = hit
            mid = (bx0 + bx1) / 2.0
            if (px0 + px0 + pw) / 2.0 >= mid:   # 牌在基准右半边 → 右边界退到牌左边
                new_bx1 = px0
                if new_bx1 <= bx0 or new_bx1 >= bx1:
                    break
                clipped_by.append(hit)
                bx1 = new_bx1
            else:                                # 牌在左半边 → 左边界进到牌右边
                new_bx0 = px0 + pw
                if new_bx0 >= bx1 or new_bx0 <= bx0:
                    break
                clipped_by.append(hit)
                bx0 = new_bx0
        if [bx0, by0, bx1 - bx0, by1 - by0] != cjk_box:
            cjk_box = [bx0, by0, bx1 - bx0, by1 - by0]
    out["cjk_clipped_by_plates"] = clipped_by
    crop_mask = band_mask[:, cjk_box[0]:cjk_box[0] + cjk_box[2]]
    crop_mode = stroke_mode_of(crop_mask)
    crop_bb = ink_bbox(crop_mask)
    out.update({
        "clusters": [{"x0": c[0], "x1": c[1], "w": c[1] - c[0]} for c in clusters],
        "cjk_clusters": len(cjk_clusters),
        "ascii_clusters": len(ascii_clusters),
        "cjk_box": cjk_box,
        "cjk_region": "横幅汉字=%d,%d,%d,%d@245" % tuple(cjk_box),
        "split_rule": how,
        "crop_stroke_mode": crop_mode,
        "crop_ink_height": crop_bb[3] if crop_bb else 0,
    })
    cjk_w = cjk_box[2]
    ascii_w = [c[1] - c[0] for c in ascii_clusters]
    ascii_median = float(np.median(ascii_w)) if ascii_w else 0.0
    out["cjk_width"] = cjk_w
    out["ascii_median_width"] = ascii_median
    # 汉字字形是满格连成一片的（实测相邻字间隙 0~1 像素），所以不数字簇个数，
    # 改数「宽 + 笔画签名」：一段汉字 ≥40 设备像素、笔画众数必须是 1。
    # 笔画众数 1 就是「汉字 1 设备像素笔画」这件事实本身；混进 ASCII（笔画 2 设备像素）
    # 众数会跳到 2 —— 这条同时证明了「基准里没有 ASCII」。
    if cjk_w < MIN_CJK_DEV:
        problems.append("汉字段只有 %d 设备像素宽（< %d）→ 切出来的不是一段汉字" %
                        (cjk_w, MIN_CJK_DEV))
    if crop_mode != 1:
        problems.append("基准框笔画众数 %d（期望 1）→ 混进了非汉字的笔画（ASCII 是 2 设备像素）"
                        % crop_mode)
    if not 12 <= out["crop_ink_height"] <= 28:
        problems.append("基准框字形高 %d 不在 12..28（与横幅文字外框 %d 不符）" %
                        (out["crop_ink_height"], th))
    if ascii_median and cjk_w < 3.0 * ascii_median:
        problems.append("汉字段宽 %d 不到 ASCII 字宽中位数 %d 的 3 倍 → 切段失败" %
                        (cjk_w, int(ascii_median)))
    if len(ascii_clusters) < MIN_ASCII_CLUSTERS:
        problems.append("汉字段后面只有 %d 个字簇（< %d，期望 OVERVIEW 8 个字母）→ 切段失败" %
                        (len(ascii_clusters), MIN_ASCII_CLUSTERS))

    if args.banner_only:
        # 拍前断言用：只要证明「横幅这一帧就在场」，牌矩形由 labels off 的试片保证没有。
        out["plates"] = None
    elif args.plates:
        plates = parse_plates(args.plates)
        out["plates"] = plates
        hits = [p for p in plates if intersects(cjk_box, p)]
        out["plate_hits"] = hits
        if hits:
            problems.append("汉字基准框 %s 与牌矩形 %s 相交（基准里混进了名牌像素）" %
                            (cjk_box, hits))
        elif not plates:
            problems.append("--plates 给了但一个矩形都没读到")
    else:
        out["plates"] = None
        problems.append("没给 --plates：无法证明基准里没有名牌像素")

    out["problems"] = problems
    out["pass"] = not problems
    if args.json:
        with open(args.json, "w", encoding="utf-8") as f:
            json.dump(out, f, ensure_ascii=False, indent=2)
    if args.crop_out:
        Image.open(args.shot).convert("RGB").crop(
            (cjk_box[0], cjk_box[1], cjk_box[0] + cjk_box[2], cjk_box[1] + cjk_box[3])
        ).save(args.crop_out)

    print("截图：%s（%dx%d，guiScale=%d）" % (args.shot, W, H, args.gui_scale))
    print("横幅带：y=%d..%d 高=%d（期望 ≈%d），带内纯白文字外框=%s 居中偏移=%+.1f"
          % (y0, y1, y1 - y0, expect_h, text_box, center - W / 2.0))
    print("字簇：共 %d 个（汉字段 %d 个 / ASCII 段 %d 个），断点规则：%s"
          % (len(clusters), len(cjk_clusters), len(ascii_clusters), how))
    print("字簇明细：" + " ".join("[%d..%d]" % (c[0], c[1]) for c in clusters))
    print("汉字基准框：%s（字高 %d 设备像素，笔画众数 %d）"
          % (out["cjk_region"], out.get("crop_ink_height", 0), out.get("crop_stroke_mode", 0)))
    if out.get("plates") is not None:
        print("牌矩形 %d 个，与基准相交 %d 个" % (len(out["plates"]), len(out.get("plate_hits") or [])))
    print("总判定：%s" % ("通过" if out["pass"] else "不通过"))
    for p in problems:
        print("  不合格：" + p)
    return 0 if out["pass"] else 1


if __name__ == "__main__":
    sys.exit(main())
