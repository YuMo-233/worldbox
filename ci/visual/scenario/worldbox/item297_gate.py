#!/usr/bin/env python3
"""Item 297 判据：房人比例 / FAR 居民走像素管线 / 盘内盘外海断口。

读数来源：
  * ① 房人比例   = [scale] 读数（B 中远正交机位的世界锁死变体：房宽像素 / 人高像素 / 比；
                   A 近景机位的变体兜底）。断言：房宽(格)∈[5,9] 且 比≤5.0。
                   改前 tier4 房宽 15 格（8.3:1）→ 红；改后 5–9 格 → 绿。
  * ② FAR 居民   = [pixel-far] 读数（居民点 / 城点 / 画布）+ far-off/far-on 差分
                   （扣掉 far-on/far-on2 的动画背景）证明点真被画进了像素缓冲。
  * ③ 盘内盘外海 = C 最远机位 far-on.png：盘北缘 z=0 落在屏幕自顶 0.798H（自底 0.202H）
                   （相机 (512,700,300)、vhh≈504、fov=77）。边界上下两带按「蓝主导」
                   分出海水果素，量平均色与水平相邻抖动。断言：两带海水都够量、
                   平均色差≤18、盘内抖动≤1.6 且 ≤3×盘外。
                   改前盘内 bayer 抖动（抖动 ~2–6）、盘外平滑（~0.2）→ 红；改后都平滑 → 绿。
"""
import argparse, os, re, sys
from PIL import Image, ImageChops, ImageFilter

DIFF_CH = 10
# ① 房宽（格）与比例（房宽 / 人高 1.8）的合格区间。
HOUSE_W_MIN, HOUSE_W_MAX = 5, 9
RATIO_MAX = 5.0
# ② FAR 居民点 / 城点下限；off/on 差分残差下限；动画背景掩码外扩。
FAR_MIN_RESIDENT_DOTS = 50
FAR_MIN_CITY_DOTS = 1
# 残差下限保持 30：一度出现过 off/on 残差只有 18 px 的真实读数（一格只投影 0.475 屏幕像素，
# 1x1 格的居民点被双线性降采样稀释）。产品侧改按 footprint 覆盖块画点（PixelDotLayer），
# 同一机位实测残差 18 -> 72 px，30 这个下限不用动就满足了，留 2.4 倍余量。
FAR_MIN_DIFF_PX = 30
FAR_BG_DILATE = 4
# ③ 边界行：棋盘北缘 z=0 在屏幕上的行，**自画面顶部**量起占屏高的比例。
# 相机 (512,700,300) 正俯视、vhh≈505.6 -> 480 行覆盖 z∈[-204,804]，z=0 落在
# y=(804-0)/1008*480≈383 -> 383/480=0.798。场景脚本注释里的 0.202 是从**画面底部**量的
# UV，早先这里直接当"自顶"用，y_b 落到 96，上下两条带全落在棋盘内部（拿深水区比浅水区），
# 报出 48.1 的假色差 —— 是判据取错区域，不是产品有断口。
BOUNDARY_FRAC = 0.798
BAND_MARGIN = 4
BAND_SPAN = 40
SEA_MIN_PX = 200
SEA_COLOR_MAX_DIFF = 18
DITHER_IN_MAX = 1.6
DITHER_RATIO_MAX = 3.0
DITHER_FLOOR = 0.15
# 负对照：同状态两拍差分比例上限（背景动画）。
NEG_RATIO_MAX = 0.005


def load_struct(path):
    out = {}
    if not os.path.exists(path):
        return out
    for line in open(path, encoding="utf-8", errors="replace"):
        if "\t" not in line:
            continue
        k, v = line.split("\t", 1)
        out[k.strip()] = v.strip()
    return out


def open_shot(directory, name):
    path = os.path.join(directory, name)
    if not os.path.exists(path):
        raise AssertionError("缺图：" + name)
    return Image.open(path).convert("RGB"), path


def last_reading(text):
    """log_tail 把多条命中用 ‶ 连接：取最后一条。"""
    return text.split(" \u2016 ")[-1].strip()


def diff_mask_img(a, b, thr=None):
    thr = DIFF_CH if thr is None else thr
    r, g, b_ = ImageChops.difference(a, b).split()
    return ImageChops.lighter(ImageChops.lighter(r, g), b_).point(lambda v: 255 if v > thr else 0)


def dilate(img, radius):
    return img.filter(ImageFilter.MaxFilter(2 * radius + 1)) if radius > 0 else img


def non_black(img):
    """非黑像素比例（0~1）。"""
    small = img.resize((img.size[0] // 4 + 1, img.size[1] // 4 + 1))
    px = list(small.getdata())
    hit = sum(1 for r, g, b in px if r + g + b > 30)
    return hit / float(len(px))


def is_sea(r, g, b):
    """蓝主导且够亮才算海水：排除沙地（红主导）、草地（绿主导）、石砖/白云（灰白），
    也排除盘外海环被远景抖动丢弃后露出的底色 (20,34,62) —— 它 b=62 同样满足
    b>r+10、b>g，亮度下限 45 挡不住，会被算进盘外均值把 228 的蓝拉到 166。"""
    return b > r + 10 and b > g and 100 <= b <= 245


def sea_band(img, y0, y1):
    """一条水平带里的海水统计：数量 / 平均色 / 水平相邻抖动（都只算海水像素）。"""
    w, h = img.size
    px = img.load()
    y0 = max(0, int(y0))
    y1 = min(h - 1, int(y1))
    count = sr = sg = sb = 0
    dsum = dn = 0
    for y in range(y0, y1 + 1):
        prev_sea = False
        pr = pg = pb = 0
        for x in range(w):
            r, g, b = px[x, y]
            sea = is_sea(r, g, b)
            if sea:
                count += 1
                sr += r
                sg += g
                sb += b
                if prev_sea:
                    dsum += abs(pr - r) + abs(pg - g) + abs(pb - b)
                    dn += 1
            prev_sea = sea
            pr, pg, pb = r, g, b
    if count == 0:
        return 0, (0.0, 0.0, 0.0), 0.0
    dither = (dsum / float(dn)) if dn else 0.0
    return count, (sr / float(count), sg / float(count), sb / float(count)), dither


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--struct", required=True)
    ap.add_argument("--repo-root", default=".")
    args = ap.parse_args()
    st = load_struct(args.struct)
    checks = []

    def check(name, ok, detail):
        checks.append((name, bool(ok), detail))

    # ---- ① 房人比例 ----
    scale_text = last_reading(st.get("SCALE-B", ""))
    scale_src = "SCALE-B"
    if not scale_text or "<MISSING>" in scale_text:
        scale_text = last_reading(st.get("SCALE-A", ""))
        scale_src = "SCALE-A"
    m = re.search(r"房宽=(\d+)格.*?比=([\d.]+)", scale_text)
    mt = re.search(r"tier=(\d+)", scale_text)
    check("①-1 比例读数可解析（%s）" % scale_src, m is not None,
          scale_text or "<空>")
    house_w = int(m.group(1)) if m else -1
    ratio = float(m.group(2)) if m else -1.0
    tier = int(mt.group(1)) if mt else -1
    check("①-2 房宽 ∈ [%d,%d] 格且比 ≤ %.1f" % (HOUSE_W_MIN, HOUSE_W_MAX, RATIO_MAX),
          m is not None and HOUSE_W_MIN <= house_w <= HOUSE_W_MAX and ratio <= RATIO_MAX,
          "tier=%s 房宽=%s格 比=%s（原读数：%s）" % (tier, house_w, ratio, scale_text))
    band_b = last_reading(st.get("BAND-B", ""))
    mb = re.search(r"像素档位 (\S+)\((\w+)\) vhh=([\d.]+) .*?世界锁死=(\S+)", band_b)
    check("①-3 B 机位是中远档且世界锁死",
          mb is not None and mb.group(2) == "MID" and mb.group(4) == "是", band_b)

    # ---- ② FAR 居民走像素管线 ----
    band_c = last_reading(st.get("BAND-C", ""))
    mc = re.search(r"像素档位 (\S+)\((\w+)\) vhh=([\d.]+) .*?世界锁死=(\S+)", band_c)
    check("②-1 C 机位是最远档且世界锁死",
          mc is not None and mc.group(2) == "FAR" and mc.group(4) == "是", band_c)
    far_text = last_reading(st.get("PIXELFAR-C", ""))
    mp = re.search(r"band=(\S+) 通道=像素缓冲 居民点=(\d+) 城点=(\d+) 画布=(\d+)x(\d+)", far_text)
    check("②-2 [pixel-far] 读数可解析", mp is not None, far_text or "<空>")
    resident_dots = int(mp.group(2)) if mp else -1
    city_dots = int(mp.group(3)) if mp else -1
    check("②-3 FAR 档居民点 ≥ %d 且城点 ≥ %d" % (FAR_MIN_RESIDENT_DOTS, FAR_MIN_CITY_DOTS),
          mp is not None and mp.group(1) == "FAR"
          and resident_dots >= FAR_MIN_RESIDENT_DOTS and city_dots >= FAR_MIN_CITY_DOTS,
          "居民点=%s 城点=%s（原读数：%s）" % (resident_dots, city_dots, far_text))
    far_off, p_off = open_shot(args.dir, "far-off.png")
    far_on, p_on = open_shot(args.dir, "far-on.png")
    far_on2, p_on2 = open_shot(args.dir, "far-on2.png")
    diff_on_off = diff_mask_img(far_on, far_off)
    bg = dilate(diff_mask_img(far_on, far_on2), FAR_BG_DILATE)
    resid = 0
    d = diff_on_off.getdata()
    b = bg.getdata()
    for v, w in zip(d, b):
        if v > 0 and w == 0:
            resid += 1
    check("②-4 居民点真被画出来（off/on 差分残差 ≥ %d px）" % FAR_MIN_DIFF_PX,
          resid >= FAR_MIN_DIFF_PX, "残差=%d px（off=%s on=%s）" % (resid, p_off, p_on))
    total = far_on.size[0] * far_on.size[1]
    changed = sum(1 for v in d if v > 0)
    bg_ratio = sum(1 for v in diff_mask_img(far_on, far_on2).getdata() if v > 0) / float(total)
    check("N1 负对照：同状态两拍差分比例 < %.3f" % NEG_RATIO_MAX,
          bg_ratio < NEG_RATIO_MAX, "on/on2 差分比例=%.5f" % bg_ratio)

    # ---- ③ 盘内盘外海 ----
    w, h = far_on.size
    y_b = int(BOUNDARY_FRAC * h)
    # 屏幕 y 向下增大、世界 z 向下减小：盘外（远景海环）在边界**下方**，盘内（棋盘）在上方。
    out_count, out_mean, out_dither = sea_band(far_on, y_b + BAND_MARGIN, y_b + BAND_SPAN)
    in_count, in_mean, in_dither = sea_band(far_on, y_b - BAND_SPAN, y_b - BAND_MARGIN)
    check("③-1 边界上下两带都有足量海水（各 ≥ %d px）" % SEA_MIN_PX,
          out_count >= SEA_MIN_PX and in_count >= SEA_MIN_PX,
          "盘外=%d px 盘内=%d px（边界行 y=%d/%d，带：盘外 y∈[%d,%d] 盘内 y∈[%d,%d]）"
          % (out_count, in_count, y_b, h, y_b + BAND_MARGIN, y_b + BAND_SPAN,
             y_b - BAND_SPAN, y_b - BAND_MARGIN))
    color_diff = max(abs(out_mean[i] - in_mean[i]) for i in range(3)) if out_count and in_count else 999.0
    check("③-2 盘内盘外海平均色一致（最大色差 ≤ %d）" % SEA_COLOR_MAX_DIFF,
          color_diff <= SEA_COLOR_MAX_DIFF,
          "盘外=%s 盘内=%s 色差=%.1f" % (tuple(round(v, 1) for v in out_mean),
                                          tuple(round(v, 1) for v in in_mean), color_diff))
    check("③-3 盘内海抖动收敛（≤ %.1f 且 ≤ %.1f×盘外）" % (DITHER_IN_MAX, DITHER_RATIO_MAX),
          in_dither <= DITHER_IN_MAX and in_dither <= DITHER_RATIO_MAX * max(out_dither, DITHER_FLOOR),
          "盘内抖动=%.2f 盘外抖动=%.2f（改前盘内 bayer ~2–6 → 红）" % (in_dither, out_dither))

    # ---- 结构判据：非黑帧 ----
    for name in ("near.png", "mid.png", "far-off.png", "far-on.png", "far-on2.png"):
        img, path = open_shot(args.dir, name)
        nb_ratio = non_black(img)
        check("G %s 非黑帧（≥0.05）" % name, nb_ratio >= 0.05,
              "非黑比例=%.3f（%s）" % (nb_ratio, path))

    fails = [c for c in checks if not c[1]]
    verdict = "PASS" if not fails else "FAIL"
    lines = ["%s %s —— %s" % ("PASS" if ok else "FAIL", n, d) for n, ok, d in checks]
    summary = [
        "# item297 判据汇总",
        "",
        "- ① 房人比例：tier=%s 房宽=%s格 比=%s（读数 %s）" % (tier, house_w, ratio, scale_src),
        "- ② FAR 居民点/城点：居民点=%s 城点=%s（读数 PIXELFAR-C）；off/on 差分残差 %s px" % (resident_dots, city_dots, resid),
        "- ③ 海：盘外 %s px 平均 %s 抖动 %.2f；盘内 %s px 平均 %s 抖动 %.2f；色差 %.1f" % (
            out_count, tuple(round(v, 1) for v in out_mean), out_dither,
            in_count, tuple(round(v, 1) for v in in_mean), in_dither, color_diff),
        "",
    ] + lines + ["", "verdict=" + verdict]
    os.makedirs(args.out, exist_ok=True)
    with open(os.path.join(args.out, "item297-summary.md"), "w", encoding="utf-8") as fh:
        fh.write("\n".join(summary) + "\n")
    print("\n".join(summary))
    return 0 if not fails else 1


if __name__ == "__main__":
    try:
        sys.exit(main())
    except AssertionError as exc:
        print("verdict=FAIL(%s)" % exc)
        sys.exit(1)
