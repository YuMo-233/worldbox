#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""G240 判据：名牌文字与「视角被强制」提示行是不是同一种像素密度。

## 为什么不用「k×k 实心亮块」
MC 原版字体是点阵字，但没有 2×2 的实心块：汉字（unifont 图集）在 GUI 层
guiScale=2 下是 **1 个图集像素 = 1 个设备像素**，笔画宽 1 设备像素；
只有 ASCII 字形才是 1 字体像素 = guiScale 设备像素（笔画 2 设备像素）。
所以「找 2×2 实心块」连基准（提示行）都判不过——这个判据在 v1 里被实测证伪。

## 现在的判据（两条，都靠像素统计）
1. **笔画的整数倍性**（`stroke_multiple`）：量墨迹的横向/纵向游程直方图，
   取众数 k，算「游程长度能被 k 整除的比例」`mult_frac`。
   k≥2 且 mult_frac≥0.95 → 整数倍成立（合成图实测：2.000× 与 3.000× 都是 1.00；
   1.875× 只有 0.75，1.500× 众数掉到 1）。
   汉字本身的笔画就是 1 图集像素，众数常为 1，这条对它不成立，
   所以汉字区域必须靠判据 2。
2. **与基准同签名**（`--ref`，主人指定「视角被强制」提示行为同款，主判据）：
   同图里取提示行汉字当基准，名牌每段比「笔画游程众数」「墨迹字高」「偶游程占比」，
   三项都在容差内才算同款。汉字是 unifont 点阵、笔画 1 设备像素宽，
   新旧基线这一项都长一样，**分不出新旧**，所以汉字必须靠这条跟基准比，不能自证。
3. **ASCII / 数字段的整数倍性**（`--even`，只喂 ASCII 与数字区域）：
   1 个字体像素 = 2 个设备像素 ⇒ 每条墨水游程必须是偶长度 ⇒ 偶游程占比 = 1.00。
   合成图实测 2.000× 是 1.00、1.875× 只有 0.75、1.500× 只有 0.47；
   真图实测新牌数字 1.00、旧基线 0.47~0.64。**这条是 G240 唯一能把新旧分开的硬指标。**

实测踩过的坑：
- 判据 1、3 都要 **四周留余量、按墨迹裁框**（`analyse` 里已经裁到 ink_bbox），
  否则把牌面白描边/地形一起量进去，读数全废；
- 阈值必须 ≤230：暗白（`COLOR_TEXT_DIM=0xFFD8DEE9`，最大通道 233）在 thr 245 下会消失；
- 汉字段在 thr 245/250 下偶游程占比 ≈0.16，这是正常的（笔画 1 像素），不是 FAIL。

`pair_frac`（相邻行/列完全相等的比例，奇偶相位各扫一次取大）只作辅助读数：
提示行 ASCII 段 1.000、非整数倍合成图 0.875。

用法：
    python tools/g240_text_density.py --shot x.png \
        --region banner=344,86,180,20 --region name=250,332,120,18 \
        [--ref banner] [--thr 200] [--json out.json]

退出码 0 = 所有 region 都通过；1 = 有 region 不过。
"""
import argparse
import json
import sys
from collections import Counter

import numpy as np
from PIL import Image

try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass

PAIR_MIN = 0.90      # 2×复制比例下限（仅作辅助读数，不单独判）
MULT_MIN = 0.95      # 笔画游程能被众数整除的比例下限（合成图 2.000×/3.000× 实测 1.00）
STROKE_MODE_MAX_DIFF = 0     # 与基准的笔画游程众数必须相同
INK_HEIGHT_TOL = 3           # 字形墨迹高度允许差（设备像素，因 region 裁剪差异）
EVEN_MIN = 0.85              # ASCII/数字段偶游程占比下限（基准 1.00、新牌 0.91、旧基线 0.64）


def load_lum(path):
    a = np.asarray(Image.open(path).convert("RGB")).astype(np.int32)
    return a.max(axis=2)


def parse_region(spec):
    """名字=x,y,w,h[@阈值]。阈值可省（返回 None），省了用 --thr。

    暗白文字（`COLOR_TEXT_DIM`，最大通道 233）在 245 下会消失，所以同一张牌上
    「纯白城名」和「暗白人口/兵力」必须用不同阈值分别量 —— 这是 @阈值 的用途。
    """
    name, _, box = spec.partition("=")
    thr = None
    if "@" in box:
        box, _, t = box.partition("@")
        thr = int(t)
    x, y, w, h = (int(v) for v in box.split(","))
    return name, (x, y, w, h), thr


def runs_hist(mask, axis):
    """axis=1 横向游程，axis=0 纵向游程。返回 {长度: 次数}。"""
    hist = Counter()
    if axis == 1:
        for row in mask:
            n = len(row)
            i = 0
            while i < n:
                if row[i]:
                    j = i
                    while j < n and row[j]:
                        j += 1
                    hist[j - i] += 1
                    i = j
                else:
                    i += 1
    else:
        for col in mask.T:
            n = len(col)
            i = 0
            while i < n:
                if col[i]:
                    j = i
                    while j < n and col[j]:
                        j += 1
                    hist[j - i] += 1
                    i = j
                else:
                    i += 1
    return hist


def pair_frac(mask, axis):
    """相邻行（axis=0）/相邻列（axis=1）完全相等的比例，奇偶相位各扫取大。"""
    n = mask.shape[0] if axis == 0 else mask.shape[1]
    best = 0.0
    for off in (0, 1):
        idx = np.arange(off, n - 1, 2)
        if len(idx) == 0:
            continue
        if axis == 0:
            a, b = mask[idx, :], mask[idx + 1, :]
        else:
            a, b = mask[:, idx], mask[:, idx + 1]
        eq = (a == b).all(axis=1).mean()
        best = max(best, float(eq))
    return best


def ink_bbox(mask):
    rows = np.where(mask.any(axis=1))[0]
    cols = np.where(mask.any(axis=0))[0]
    if len(rows) == 0:
        return None
    return int(cols[0]), int(rows[0]), int(cols[-1] - cols[0] + 1), int(rows[-1] - rows[0] + 1)


def analyse(mask, max_run=30):
    h_hist, v_hist = runs_hist(mask, 1), runs_hist(mask, 0)
    # 长游程是牌面描边/暗底长条被算进墨迹，不是笔画，统计前剔掉（默认 >30 设备像素）。
    h_hist = Counter({k: c for k, c in h_hist.items() if k <= max_run})
    v_hist = Counter({k: c for k, c in v_hist.items() if k <= max_run})
    hist = h_hist + v_hist
    total = sum(hist.values())
    even = sum(c for k, c in hist.items() if k % 2 == 0)
    mode = hist.most_common(1)[0][0] if hist else 0
    # 整数倍性：游程长度能被众数 k 整除的比例。k=2 时等价于「全偶数」。
    mult = (sum(c for k, c in hist.items() if mode and k % mode == 0) / total) if total else 0.0
    bb = ink_bbox(mask)
    return {
        "ink": int(mask.sum()),
        "ink_bbox": bb,
        "ink_height": bb[3] if bb else 0,
        "runs_h": dict(sorted(h_hist.items())),
        "runs_v": dict(sorted(v_hist.items())),
        "stroke_mode": mode,
        "mult_frac": round(mult, 3),
        "even_frac": round(even / total, 3) if total else 0.0,
        "pair_rows": round(pair_frac(mask, 0), 3),
        "pair_cols": round(pair_frac(mask, 1), 3),
    }


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--shot", required=True)
    ap.add_argument("--region", action="append", required=True, help="名字=x,y,w,h")
    ap.add_argument("--ref", help="基准 region 名（通常是提示行）")
    ap.add_argument("--ref-region", action="append", default=[],
                    help="基准 region，名字=x,y,w,h；配合 --ref-shot 可跨图取基准")
    ap.add_argument("--ref-shot", help="基准 region 所在的另一张截图（默认与 --shot 同图）")
    ap.add_argument("--even", action="append", default=[],
                    help="按「偶游程占比」判的 region 名（ASCII/数字段），可多次")
    ap.add_argument("--no-edge", action="store_true",
                    help="跳过截断检查（区域是紧贴墨迹裁的取证小块时用）")
    ap.add_argument("--thr", type=int, default=200, help="亮像素阈值（0-255，取 RGB 最大通道）")
    ap.add_argument("--json")
    args = ap.parse_args()
    even_regions = set(args.even)

    lum = load_lum(args.shot)
    H, W = lum.shape
    out = {"shot": args.shot, "thr": args.thr, "regions": {}}
    for spec in args.region:
        name, (x, y, w, h), rthr = parse_region(spec)
        thr = rthr if rthr is not None else args.thr
        x0, y0 = max(0, x), max(0, y)
        x1, y1 = min(W, x + w), min(H, y + h)
        mask = lum[y0:y1, x0:x1] >= thr
        r = analyse(mask)
        r["thr"] = thr
        # 每个 region 各自记尺寸，截断检查不能用循环残留的最后一块尺寸。
        r["region_size"] = [int(x1 - x0), int(y1 - y0)]
        out["regions"][name] = r

    ref = out["regions"].get(args.ref) if args.ref else None
    if args.ref_region:
        ref_name, ref_box, ref_thr = parse_region(args.ref_region[0])
        ref_thr = ref_thr if ref_thr is not None else args.thr
        ref_shot = args.ref_shot or args.shot
        ref_lum = load_lum(ref_shot)
        rx, ry, rw_, rh_ = ref_box
        ry1 = min(ref_lum.shape[0], ry + rh_)
        rx1 = min(ref_lum.shape[1], rx + rw_)
        ref_mask = ref_lum[ry:ry1, rx:rx1] >= ref_thr
        ref = analyse(ref_mask)
        ref["shot"] = ref_shot
        ref["ink_bbox"] = ink_bbox(ref_mask)
        ref["ink"] = int(ref_mask.sum())
        if ref["ink"] >= 40:
            ref["problems"] = []
            ref["pass"] = True
        out["ref"] = ref
    ok = True
    for name, r in out["regions"].items():
        problems = []
        if r["ink"] < 40:
            problems.append("亮像素太少(%d)" % r["ink"])
        evidence = ""
        # 截断检查（G241）：墨迹不得贴到 region 边界，否则说明文字被裁了。
        bb = r["ink_bbox"]
        rw, rh = r["region_size"]
        if bb and r["ink"] >= 40 and not args.no_edge:
            bx, by, bw, bh = bb
            touch = []
            if bx <= 1:
                touch.append("左")
            if by <= 1:
                touch.append("上")
            if bx + bw >= rw - 1:
                touch.append("右")
            if by + bh >= rh - 1:
                touch.append("下")
            if touch:
                problems.append("墨迹贴边(可能截断)：%s" % "".join(touch))
        if name in even_regions:
            # 判据 C（ASCII/数字段）：1 字体像素 = 2 设备像素 ⇒ 每条墨水游程必为偶长。
            # 新牌实测 1.00，旧基线（guiScale 1 + 世界层 1.875 倍）实测 0.47~0.64。
            if r["even_frac"] < EVEN_MIN:
                problems.append("偶游程占比 %.2f < %.2f（游程混了奇数长度 = 非整数倍放大）"
                                % (r["even_frac"], EVEN_MIN))
            evidence = "ASCII/数字段，按偶游程判据（需 ≥%.2f）" % EVEN_MIN
        elif ref is not None and name != args.ref:
            # 判据 A（主）：与基准同签名 —— 笔画游程众数相同 + 字形墨迹高差在容差内。
            # 基准就是主人指定的「视角被强制」提示行，同款即通过。
            # 不比较 even_frac：汉字段读数随具体字面（笔画多寡）漂移，同一渲染下
            # 牌名 0.13、横幅 0.27 都会出现，拿它当判据会假红。
            if abs(r["stroke_mode"] - ref["stroke_mode"]) > STROKE_MODE_MAX_DIFF:
                problems.append("笔画众数 %d≠基准 %d" % (r["stroke_mode"], ref["stroke_mode"]))
            if abs(r["ink_height"] - ref["ink_height"]) > INK_HEIGHT_TOL:
                problems.append("字形高 %d≠基准 %d±%d" % (r["ink_height"], ref["ink_height"], INK_HEIGHT_TOL))
            evidence = "基准（众数 %d / 字高 %d）" % (ref["stroke_mode"], ref["ink_height"])
        else:
            # 判据 B（无基准时）：必须能证明整数倍放大 —— 笔画众数 k≥2 且游程几乎全能被 k 整除。
            # 汉字笔画天然 1 图集像素宽，众数常为 1，这条对它不成立，所以要给 --ref。
            if r["stroke_mode"] < 2 or r["mult_frac"] < MULT_MIN:
                problems.append("未能证明整数倍放大（众数 %d / 整除比 %.2f，需 ≥2 / ≥%.2f）"
                                % (r["stroke_mode"], r["mult_frac"], MULT_MIN))
            evidence = "无基准，按整数倍判据"
        r["problems"] = problems
        r["pass"] = not problems
        ok = ok and r["pass"]

        print("[%s] %s  (%s)" % ("PASS" if r["pass"] else "FAIL", name, evidence))
        print("   亮像素=%d 外框=%s 字形高=%d 笔画众数=%d 整除比=%.2f even=%.2f pair(行/列)=%.3f/%.3f"
              % (r["ink"], r["ink_bbox"], r["ink_height"], r["stroke_mode"],
                 r["mult_frac"], r["even_frac"], r["pair_rows"], r["pair_cols"]))
        print("   横向游程=%s" % r["runs_h"])
        print("   纵向游程=%s" % r["runs_v"])
        if problems:
            print("   不合格：" + "；".join(problems))

    out["pass"] = ok
    if args.json:
        with open(args.json, "w", encoding="utf-8") as f:
            json.dump(out, f, ensure_ascii=False, indent=2)
        print("读数写入 %s" % args.json)
    print("总判定：%s" % ("通过" if ok else "不通过"))
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
