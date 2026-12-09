#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""bubble_fill.py —— 量聊天面板里「玩家照片气泡」到底被照片填满了多少（纯像素判据）。

为什么要这个：
  yumoai 1.1.6 的玩家消息走「消息流」布局 —— 气泡固定 78% 宽，照片 object-fit:contain
  缩成中间一条，剩下全是绿底（主人抱怨的「照片缩在宽气泡中间大片空白」）；
  1.1.7 换成对话式布局 —— 气泡 max-width:68% 自适应、图片铺满气泡宽，
  只剩底部一行说明文字（caption）是绿底。
  两者的「气泡框里绿底像素占比」差三倍以上（旧约 0.82 / 新约 0.15），
  所以用这一个数就能拍出新旧，不靠人眼看图（云端也不许回看图）。

怎么量（v2，适配「照片盖住气泡、只剩 caption 一条绿」的新布局）：
  1) 找玩家气泡底色（默认 #95EC69）的最大连通域 —— 新布局下它就是 caption 条，
     旧布局下就是整块气泡底；它的左右边界就是气泡左右边界（caption 是整宽块）。
  2) 从 caption 条往上逐行扩：同一列范围内，若该行「非面板底色」的像素占比 ≥ 30%
     就继续扩（照片本体、6% 暗化边都算非底色），碰到整行面板底色就停。
     —— 新布局靠这一步把被照片盖住的 img 区补进气泡框；旧布局上方就是面板底色，不扩。
  3) 气泡框 = caption ∪ 往上扩出来的照片带。
  4) non_photo_ratio = 气泡框里「#95EC69 容差内」的像素 / 气泡框面积。
     旧布局 0.82（大片绿底 + img 的 rgba(0,0,0,0.35) 底）；新布局 ≈ 0.15（只剩 caption）。

只依赖标准库 zlib（复用 png_stats.py 的 PNG 解码），云端 python3 直接跑。

用法：
  python3 bubble_fill.py <截图.png> [--target R,G,B] [--tol N] [--bg-tol N] [--row-min F]

输出：几行人读信息 + 最后一行 `RESULT {json}`，供判据脚本 sed 抠。
"""
from __future__ import annotations

import argparse
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from png_stats import _decode_png  # noqa: E402  （与 png_stats 同一套解码，保证口径一致）

DEFAULT_TARGET = (149, 236, 105)   # #95EC69，1.1.7 对话式布局的玩家气泡绿


def color_mask(w, h, px, target, tol):
    """返回 (mask, count)：mask 是 bytearray，1 = 该像素在 target 容差内。"""
    tr, tg, tb = target
    mask = bytearray(w * h)
    count = 0
    for i, c in enumerate(px):
        if abs(c[0] - tr) <= tol and abs(c[1] - tg) <= tol and abs(c[2] - tb) <= tol:
            mask[i] = 1
            count += 1
    return mask, count


def components(w, h, mask):
    """8 连通域标记（迭代栈，不递归）。返回 bbox 列表，按 bbox 面积降序。"""
    seen = bytearray(w * h)
    out = []
    for start in range(w * h):
        if not mask[start] or seen[start]:
            continue
        stack = [start]
        seen[start] = 1
        x0 = x1 = start % w
        y0 = y1 = start // w
        area = 0
        while stack:
            p = stack.pop()
            area += 1
            x = p % w
            y = p // w
            if x < x0:
                x0 = x
            if x > x1:
                x1 = x
            if y < y0:
                y0 = y
            if y > y1:
                y1 = y
            for dy in (-1, 0, 1):
                ny = y + dy
                if ny < 0 or ny >= h:
                    continue
                row = ny * w
                for dx in (-1, 0, 1):
                    nx = x + dx
                    if nx < 0 or nx >= w or (dx == 0 and dy == 0):
                        continue
                    q = row + nx
                    if mask[q] and not seen[q]:
                        seen[q] = 1
                        stack.append(q)
        out.append({"x": x0, "y": y0, "w": x1 - x0 + 1, "h": y1 - y0 + 1,
                    "area": area, "box_area": (x1 - x0 + 1) * (y1 - y0 + 1)})
    out.sort(key=lambda b: -b["box_area"])
    return out


def sample_bg(w, h, px, x, y):
    """取面板底色：caption 左外侧 / 右外侧各采一个点，取多数；采不到就返回 None。"""
    cands = []
    for dx in (-6, -10, 6, 10):
        nx = x + dx
        if 0 <= nx < w and 0 <= y < h:
            cands.append(px[y * w + nx])
    if not cands:
        return None
    # 取出现最多的颜色（四舍五入到 1）
    counts = {}
    for c in cands:
        counts[c] = counts.get(c, 0) + 1
    return max(counts.items(), key=lambda kv: kv[1])[0]


def row_nonbg_ratio(w, px, y, x0, x1, bg, bg_tol):
    n = 0
    total = 0
    for x in range(x0, x1 + 1):
        c = px[y * w + x]
        total += 1
        if (abs(c[0] - bg[0]) > bg_tol or abs(c[1] - bg[1]) > bg_tol
                or abs(c[2] - bg[2]) > bg_tol):
            n += 1
    return (n / total) if total else 0.0


def flat_pixels(w, px, box, flat_tol, flat_min):
    """bbox 内「平涂」像素数：容差 flat_tol 的同色 8 连通域，面积 ≥ flat_min 才算平涂。

    只在 bbox 内做（气泡本体就在这块），像素量级几万，纯 python 也够快。
    """
    x0, y0, x1, y1 = box
    bw = x1 - x0 + 1
    bh = y1 - y0 + 1
    seen = bytearray(bw * bh)
    flat = 0
    for sy in range(bh):
        for sx in range(bw):
            s = sy * bw + sx
            if seen[s]:
                continue
            c0 = px[(y0 + sy) * w + (x0 + sx)]
            stack = [s]
            seen[s] = 1
            n = 0
            while stack:
                p = stack.pop()
                n += 1
                py = p // bw
                pxs = p % bw
                for dy in (-1, 0, 1):
                    ny = py + dy
                    if ny < 0 or ny >= bh:
                        continue
                    base = ny * bw
                    for dx in (-1, 0, 1):
                        nx = pxs + dx
                        if nx < 0 or nx >= bw or (dx == 0 and dy == 0):
                            continue
                        q = base + nx
                        if seen[q]:
                            continue
                        cq = px[(y0 + ny) * w + (x0 + nx)]
                        if (abs(cq[0] - c0[0]) <= flat_tol
                                and abs(cq[1] - c0[1]) <= flat_tol
                                and abs(cq[2] - c0[2]) <= flat_tol):
                            seen[q] = 1
                            stack.append(q)
            if n >= flat_min:
                flat += n
    return flat


def measure(path, target, tol, bg_tol, row_min, flat_tol=6, flat_min=300):
    w, h, px = _decode_png(path)
    mask, green_total = color_mask(w, h, px, target, tol)
    comps = components(w, h, mask)
    res = {"file": path, "size": [w, h], "target": list(target), "tol": tol,
           "bg_tol": bg_tol, "row_min": row_min,
           "green_pixels": green_total, "components": comps[:5],
           "bubble": None, "bubble_area": 0, "green_in_bubble": 0,
           "non_photo_ratio": None, "photo_band": None}
    if not comps:
        return res
    seed = comps[0]
    x0, x1 = seed["x"], seed["x"] + seed["w"] - 1
    top = seed["y"]
    bg = sample_bg(w, h, px, x0, seed["y"] + seed["h"] // 2)
    if bg is None:
        return res
    # 从 caption 条往上扩照片带：行内非面板底色占比 ≥ row_min 才继续。
    grew = 0
    if seed["y"] > 0:
        for y in range(seed["y"] - 1, max(-1, seed["y"] - 1 - 1200), -1):
            if row_nonbg_ratio(w, px, y, x0, x1, bg, bg_tol) < row_min:
                break
            top = y
            grew += 1
    box = (x0, top, x1, seed["y"] + seed["h"] - 1)
    area = (box[2] - box[0] + 1) * (box[3] - box[1] + 1)
    # 照片本体在气泡框里的位置：逐行数「非气泡底色」像素占比。照片行几乎整行都是照片
    # （1.1.8 里图片可能比气泡窄一圈，左右各留十几 px 绿边，非底色仍 ≥0.8）；说明条行
    # 只有文字那几粒非底色。取最长的一段连续照片行，再取这些行的左右边界 = img 盒。
    # 这样即使绿底把照片整圈围住（seed 成了「相框」而不是说明条），也能量出照片带比例。
    photo_rows = []
    row_w = box[2] - box[0] + 1
    for y in range(box[1], box[3] + 1):
        base = y * w
        # 逐行找最长的「非气泡底色」连续段：照片本身就是一整段连续的非绿，而气泡圆角/
        # 边框在左右边缘只有 1~2 px 的零星非绿——用最长段而不是 min/max，才不会被边框撑宽。
        run_lo = run_hi = None
        best_lo = best_hi = None
        best_len = 0
        cur_lo = None
        for x in range(box[0], box[2] + 1):
            if not mask[base + x]:
                if cur_lo is None:
                    cur_lo = x
                run_hi = x
                if run_hi - cur_lo + 1 > best_len:
                    best_len = run_hi - cur_lo + 1
                    best_lo, best_hi = cur_lo, run_hi
            else:
                cur_lo = None
        if row_w and best_len / row_w >= 0.5:
            photo_rows.append((y, best_lo, best_hi, best_len))
    photo_region = None
    best = []
    cur = []
    prev = None
    for item in photo_rows:
        if prev is not None and item[0] != prev + 1:
            if len(cur) > len(best):
                best = cur
            cur = []
        cur.append(item)
        prev = item[0]
    if len(cur) > len(best):
        best = cur
    if best:
        pick = max(best, key=lambda r: r[3])
        photo_region = {"x": pick[1], "y": best[0][0], "w": pick[3],
                        "h": best[-1][0] - best[0][0] + 1}
    green = 0
    for y in range(box[1], box[3] + 1):
        base = y * w
        for x in range(box[0], box[2] + 1):
            if mask[base + x]:
                green += 1
    # 指标 B：气泡框四周 2px 环上「绿调」像素占比（G 明显大于 R/B）。旧布局照片缩在中间，
    # 整圈都是气泡绿 / 6% 暗化绿；新布局照片顶到边，环上是照片内容（天空、屋顶会拉低这个数）。
    ring = ring_total = 0
    for y in range(box[1], box[3] + 1):
        for x in range(box[0], box[2] + 1):
            if not (y < box[1] + 2 or y > box[3] - 2 or x < box[0] + 2 or x > box[2] - 2):
                continue
            c = px[y * w + x]
            ring_total += 1
            if c[1] - c[0] >= 25 and c[1] - c[2] >= 25:
                ring += 1
    # 指标 C：列平涂率 —— 整列只有 ≤2 种颜色的列占比（旧布局两侧大片纯绿边会把列铺平）。
    col_flat = 0
    cols = box[2] - box[0] + 1
    for x in range(box[0], box[2] + 1):
        seen_col = set()
        for y in range(box[1], box[3] + 1):
            seen_col.add(px[y * w + x])
            if len(seen_col) > 2:
                break
        if len(seen_col) <= 2:
            col_flat += 1
    flat = flat_pixels(w, px, box, flat_tol, flat_min)
    greenish = 0
    for y in range(box[1], box[3] + 1):
        base = y * w
        for x in range(box[0], box[2] + 1):
            c = px[base + x]
            if c[1] - c[0] >= 25 and c[1] - c[2] >= 25:
                greenish += 1
    band_h = seed["y"] - top
    res.update({
        "greenish_ratio": round(greenish / area, 4) if area else None,
        "flat_pixels": flat,
        "flat_ratio": round(flat / area, 4) if area else None,
        "green_ratio": round(green / area, 4) if area else None,
        "flat_tol": flat_tol,
        "flat_min": flat_min,
        "ring_green_ratio": round(ring / ring_total, 4) if ring_total else None,
        "col_flat_ratio": round(col_flat / cols, 4) if cols else None,
        "bubble": {"x": box[0], "y": box[1],
                   "w": box[2] - box[0] + 1, "h": box[3] - box[1] + 1},
        "bubble_area": area,
        "green_in_bubble": green,
        "caption_h": seed["h"],
        "photo_band": {"y": top, "h": band_h, "grew_rows": grew},
        "photo_region": photo_region,
        # 照片本体（img 盒）的宽高比。1.1.7 被压成宽扁条时是 5 左右；1.1.8 按 PNG 固有
        # 比例画，应约等于源图（1280x800 窗口 → 1024x640 → 1.6）。photo_region 量不到时为 null。
        "photo_aspect": round(photo_region["w"] / photo_region["h"], 3)
        if photo_region and photo_region["h"] else None,
        "bg": list(bg),
        "non_photo_ratio": round(green / area, 4) if area else None,
    })
    return res


def main():
    ap = argparse.ArgumentParser(description="量照片气泡被照片填满的比例（纯像素）",
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("png")
    ap.add_argument("--target", default="%d,%d,%d" % DEFAULT_TARGET,
                    help="气泡底色 R,G,B（默认 %d,%d,%d = #95EC69）" % DEFAULT_TARGET)
    ap.add_argument("--tol", type=int, default=14, help="气泡底色每通道容差（默认 14）")
    ap.add_argument("--bg-tol", type=int, default=10, help="判「非面板底色」的每通道容差（默认 10）")
    ap.add_argument("--row-min", type=float, default=0.30, help="往上扩照片带的行非底色占比阈值（默认 0.30）")
    ap.add_argument("--flat-tol", type=int, default=6, help="平涂同色容差（默认 6）")
    ap.add_argument("--flat-min", type=int, default=300, help="算平涂的最小连通域面积（默认 300 px）")
    args = ap.parse_args()

    try:
        target = tuple(int(v) for v in args.target.split(","))
    except ValueError:
        print("bad --target: %s" % args.target)
        return 2
    if len(target) != 3:
        print("bad --target: %s" % args.target)
        return 2
    if not os.path.isfile(args.png):
        print("no such png: %s" % args.png)
        return 2

    r = measure(args.png, target, args.tol, args.bg_tol, args.row_min, args.flat_tol, args.flat_min)
    print("file=%s size=%dx%d target=%s tol=%d bg_tol=%d row_min=%.2f" % (
        r["file"], r["size"][0], r["size"][1], args.target, args.tol,
        r["bg_tol"], r["row_min"]))
    print("green_pixels=%d" % r["green_pixels"])
    for i, c in enumerate(r["components"]):
        print("  comp[%d] x=%d y=%d w=%d h=%d area=%d" % (
            i, c["x"], c["y"], c["w"], c["h"], c["area"]))
    print("bubble=%s photo_band=%s photo_region=%s bg=%s" % (
        json.dumps(r["bubble"]), json.dumps(r["photo_band"]),
        json.dumps(r.get("photo_region")), json.dumps(r.get("bg"))))
    print("bubble_area=%d green_in_bubble=%d green_ratio=%s flat_pixels=%d flat_ratio=%s" % (
        r["bubble_area"], r["green_in_bubble"], r.get("green_ratio"),
        r.get("flat_pixels", 0), r.get("flat_ratio")))
    print("greenish_ratio=%s ring_green_ratio=%s col_flat_ratio=%s" % (
        r.get("greenish_ratio"), r.get("ring_green_ratio"), r.get("col_flat_ratio")))
    print("non_photo_ratio=%s photo_aspect=%s" % (r["non_photo_ratio"], r.get("photo_aspect")))
    print("RESULT " + json.dumps(r, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    sys.exit(main())
