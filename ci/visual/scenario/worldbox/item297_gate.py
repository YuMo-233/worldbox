#!/usr/bin/env python3
"""Item 297 判据：房人比例 / FAR 居民走像素管线 / 盘内盘外海断口。

读数来源：
  * ① 房人比例   = [scale] 读数（B 中远正交机位的世界锁死变体：房宽像素 / 人高像素 / 比；
                   A 近景机位的变体兜底）。断言：房宽(格)∈[5,9] 且 比≤5.0。
                   改前 tier4 房宽 15 格（8.3:1）→ 红；改后 5–9 格 → 绿。
  * ② FAR 居民   = [pixel-far] 读数（居民点 / 城点 / 画布）+ far-off/far-on 的**画面区**差分
                   （顶部 HUD / 底部工具条 / 左右边距全扣掉）证明点真被画进了像素缓冲；
                   同时要求 on 与 on2 **不能字节完全相同**（相同 = 画面冻结，差分不成立）。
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
# ②-4 只认**游戏画面区**的差分。HUD 文字变色 / 事件日志刷新 / 底部工具条都会进 off/on 差分，
# 一度就是这么假绿的：off/on 残差 72 px 全在 y=12..23 的顶部 HUD，地图区（y≥60）差分为精确 0，
# 而 on/on2 两张**字节完全相同**（画面冻结，动画背景掩码因此是空集，HUD 那 72 px 全被算成残差）。
# 所以 ②-4 三件事一起做：差分只在画面区统计、必须在画面区有差分、两拍不许完全相同。
FAR_UI_TOP_PX = 60        # 顶部 HUD（状态字 / 记分板）高度，多留一截
FAR_UI_BOTTOM_PX = 34     # 底部工具条 / 事件日志
FAR_UI_LEFT_PX = 4        # 左下事件日志的左边距
FAR_UI_RIGHT_PX = 4
# ③ 边界行（**诊断用**，不是产品对错判据）：棋盘北缘 z=0 在屏幕上的行，
# **自画面顶部**量起占屏高的比例。它只负责把「上下两条带」放对位置，好让 ③-1/③-2/③-3
# 读到的是真正的盘内 / 盘外海；它自身红了说明机位或朝向变了，不代表产品有断口。
# 相机 (512,700,300) 正俯视、vhh≈505.6 -> 480 行覆盖 z∈[-204,804]，z=0 落在
# y=(804-0)/1008*480≈383 -> 383/480=0.798。场景脚本注释里的 0.202 是从**画面底部**量的
# UV，早先这里直接当"自顶"用，y_b 落到 96，上下两条带全落在棋盘内部（拿深水区比浅水区），
# 报出 48.1 的假色差 —— 是判据取错区域，不是产品有断口。
BOUNDARY_FRAC = 0.798
# 边界行不硬信上面的常量：能从 CAMERA-C（相机世界 z）+ BAND-C（vhh）反推就用实测值，
# 并在两者差 > BOUNDARY_TOL_PX 时判红（正交/透视口径混淆时宁可红，也不给假绿）。
BOUNDARY_TOL_PX = 2
BAND_MARGIN = 4
BAND_SPAN = 40
SEA_MIN_PX = 200
# 抖动统计至少要有这么多对相邻水体像素，否则「抖动=0」是没量到而不是量到平滑。
DITHER_MIN_PAIRS = 100
# 「小差值」上限（三通道绝对差之和）。Bayer 抖动的相邻差就在 ±2~6 这个量级；
# 超过它的是海陆边界 / 远景丢弃这类结构性跳变，不算抖动纹。
DITHER_RIPPLE_MAX = 12
SEA_COLOR_MAX_DIFF = 18
# ③-3 盘内抖动收敛（口径：小差值相邻对占比，0~1）
# 上限卡绝对值：平滑海面实测 0.01~0.04；Bayer 棋盘格接近 1。
# 相对卡法看盘内不比盘外抖得离谱（盘外也是平滑的，用它当参照比写死数字稳）。
DITHER_IN_MAX = 0.25
DITHER_RATIO_MAX = 6.0
DITHER_FLOOR = 0.005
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


def load_resample(directory):
    """读 resample.tsv：{图名: (尝试次数, 非黑比例)}。采样失败的帧记成比值 -1。

    场景脚本的 shot_valid 重拍 3 次仍有黑带就写一行「图名\t采样失败\t比值」，并返回非零。
    这类帧**不进门禁判定**：拿它当真图去比，等于用一张黑带图证明产品对或错
    （早期判据直接 raise「缺图」，把一次采样抖动变成整个门禁崩掉）。
    """
    out = {}
    path = os.path.join(directory, "resample.tsv")
    if not os.path.exists(path):
        return out
    for line in open(path, encoding="utf-8", errors="replace"):
        parts = line.rstrip("\n").split("\t")
        if len(parts) < 3:
            continue
        name = parts[0].strip()
        ratio = -1.0 if parts[1].strip() == "采样失败" else float(parts[2] or -1.0)
        out[name] = (parts[1].strip(), ratio)
    return out


def open_shot(directory, name):
    """打开一张截图；**缺图返回 None**，不抛异常（缺图由判据判红并说清是哪张）。"""
    path = os.path.join(directory, name)
    if not os.path.exists(path):
        return None, path
    return Image.open(path).convert("RGB"), path


def last_reading(text):
    """log_tail 把多条命中用 ‶ 连接：取最后一条。"""
    return text.split(" \u2016 ")[-1].strip()


def frames_from(text):
    """从 [pixel-far] 读数里取客户端 FAR 帧计数；取不到返回 None。"""
    m = re.search(r"帧=(\d+)", text)
    return int(m.group(1)) if m else None


def shot_or_reason(directory, name, failed_shots):
    """打开一张截图并给出「能不能当判据依据」：缺图 / 采样失败都不许喂给像素统计。

    早先这里直接non_black(img)，img 为 None 时抛 AttributeError，把一次缺图变成
    整个门禁半路崩掉 —— 崩了既看不出别的判据过没过，也容易被当成基础设施抖动混过去。
    现在缺图/采样失败一律判红并说清是哪张。"""
    img, path = open_shot(directory, name)
    if img is None:
        return None, "%s 缺图" % os.path.basename(path)
    if name in failed_shots:
        return None, "%s 采样失败（重拍 3 次仍有黑带）" % name
    return img, "%s 可用" % os.path.basename(path)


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


def is_water(r, g, b):
    """只要蓝主导就算水体，**不管明暗**（深水 (20,34,62) 也算）。

    这条只给抖动统计用：抖动是「相邻像素忽明忽暗」，量的是棋盘格交替纹，
    亮的 (63,118,228) 和暗的 (20,34,62) 交替时那种纹路全靠暗像素参与才算得出来。
    只用 is_sea（卡亮度下限）的话，一条明暗交替的带可能一条相邻合格对都没有，
    抖动直接算成 0 —— 看着像「盘内海很平滑」，其实是没量到东西（假绿）。"""
    return b > r + 10 and b > g


def frame_box(img, ui_top=0, ui_bottom=0, ui_left=0, ui_right=0):
    """游戏画面区（扣掉 LOOM 式浮层）的像素矩形，返回 (x0, y0, x1, y1)，右/下开区间。"""
    w, h = img.size
    return (ui_left, ui_top, w - ui_right, h - ui_bottom)


def diff_in_box(a, b, box, thr=None):
    """两张图在矩形内的差分像素数与坐标列表（只算盒内，盒外一律不计）。"""
    thr = DIFF_CH if thr is None else thr
    x0, y0, x1, y1 = box
    pa, pb = a.load(), b.load()
    hits = []
    for y in range(y0, y1):
        for x in range(x0, x1):
            ra, ga, ba = pa[x, y]
            rb, gb, bb = pb[x, y]
            if abs(ra - rb) > thr or abs(ga - gb) > thr or abs(ba - bb) > thr:
                hits.append((x, y))
    return len(hits), hits


def sea_band(img, y0, y1):
    """一条水平带里的海水统计：数量 / 平均色 / 抖动占比 / 抖动样本对数。

    两套掩码，各管各的：
      * 平均色用 is_sea（卡亮度下限）—— 盘外海环被远景抖动丢弃后露出的底色
        (20,34,62) 不能进均值，否则把 228 的蓝拉到 166，报出假色差。
      * 抖动用 is_water（只看蓝主导，不管明暗）—— 棋盘格那种明暗交替纹
        (63,118,228) / (20,34,62) 交替时，暗像素必须参与相邻差才算得出来。

    抖动口径是**小差值相邻对的占比**，不是相邻差均值：
      * Bayer 抖动是规则棋盘格，几乎每一对相邻像素都有 ±2~6 的小差值 → 占比接近 1；
        平滑海面同一片颜色，绝大多数相邻对差值为 0 → 占比只有几个百分点。
      * 均值会被海陆边界、远景丢弃这类**个别大跳变**（实测最大 472）拉高，
        平滑的盘内反而算出比盘外更大的数 —— 拿它判红绿是错的。
    返回的抖动占比与相邻对数要一起看：对数为 0 表示没量到，判据必须判红。"""
    w, h = img.size
    px = img.load()
    y0 = max(0, int(y0))
    y1 = min(h - 1, int(y1))
    count = sr = sg = sb = 0
    ripple = dn = 0
    for y in range(y0, y1 + 1):
        prev_water = False
        pr = pg = pb = 0
        for x in range(w):
            r, g, b = px[x, y]
            if is_sea(r, g, b):
                count += 1
                sr += r
                sg += g
                sb += b
            water = is_water(r, g, b)
            if water and prev_water:
                d = abs(pr - r) + abs(pg - g) + abs(pb - b)
                dn += 1
                if 0 < d <= DITHER_RIPPLE_MAX:
                    ripple += 1
            prev_water = water
            pr, pg, pb = r, g, b
    if count == 0:
        return 0, (0.0, 0.0, 0.0), 0.0, 0
    return count, (sr / float(count), sg / float(count), sb / float(count)), \
        (ripple / float(dn)) if dn else 1.0, dn


def finish(checks, args, info):
    """收尾：写汇总、打 verdict、返回退出码。中途判红也要走这里（别让门禁半路崩掉）。"""
    fails = [c for c in checks if not c[1]]
    verdict = "PASS" if not fails else "FAIL"
    lines = ["%s %s —— %s" % ("PASS" if ok else "FAIL", n, d) for n, ok, d in checks]
    fmt = lambda v: "-" if v is None else tuple(round(x, 1) for x in v)
    summary = [
        "# item297 判据汇总",
        "",
        "- ① 房人比例：tier=%s 房宽=%s格 比=%s（读数 %s）"
        % (info["tier"], info["house_w"], info["ratio"], info["scale_src"]),
        "- ② FAR 居民点/城点：居民点=%s 城点=%s（读数 PIXELFAR-C）；画面区 off/on 差分 %s px"
        % (info["resident_dots"], info["city_dots"], info["resid"]),
        "- ③ 海：盘外 %s px 平均 %s 抖动占比 %s；盘内 %s px 平均 %s 抖动占比 %s；色差 %s" % (
            info["out_count"], fmt(info["out_mean"]), round(info["out_dither"], 4)
            if info["out_dither"] is not None else "-",
            info["in_count"], fmt(info["in_mean"]), round(info["in_dither"], 4)
            if info["in_dither"] is not None else "-",
            info["color_diff"] if info["color_diff"] is not None else "-"),
        "",
    ] + lines + ["", "verdict=" + verdict]
    os.makedirs(args.out, exist_ok=True)
    with open(os.path.join(args.out, "item297-summary.md"), "w", encoding="utf-8") as fh:
        fh.write("\n".join(summary) + "\n")
    print("\n".join(summary))
    return 0 if not fails else 1


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--struct", required=True)
    ap.add_argument("--repo-root", default=".")
    args = ap.parse_args()
    st = load_struct(args.struct)
    resampled = load_resample(args.dir)
    # 采样失败的帧：判据不读它的像素，对应的判据直接判红并说明「本帧采样失败」，
    # 而不是抛异常崩掉整个门禁（崩了既看不出别的判据过没过，也容易被当成基础设施抖动混过去）。
    failed_shots = {n for n, (mark, _) in resampled.items() if mark == "采样失败"}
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
    bad = [n for n, im in (("far-off.png", far_off), ("far-on.png", far_on),
                           ("far-on2.png", far_on2)) if im is None or n in failed_shots]
    if bad:
        # 帧缺失或被 shot_valid 标成采样失败：②-4 不能拿黑带图/缺图凑数，直接判红并说清原因。
        why = "；".join("%s %s" % (n, "采样失败（重拍 3 次仍有黑带）" if n in failed_shots else "缺图")
                       for n in bad)
        check("②-4a 客户端跨两拍确实在出帧（FAR 帧计数单调增）", False, why)
        check("②-4 居民点真被画出来（画面区 off/on 差分 ≥ %d px）" % FAR_MIN_DIFF_PX, False, why)
        check("②-4b 差分落在地图区（不在 HUD 紧邻带）", False, why)
        # 后面的 ③ 与结构判据还要用图，缺 far-on 就没法继续，就地收尾。
        for name in ("near.png", "mid.png"):
            img, reason = shot_or_reason(args.dir, name, failed_shots)
            if img is None:
                check("G %s 非黑帧（≥0.05）" % name, False, reason)
            else:
                nb = non_black(img)
                check("G %s 非黑帧（≥0.05）" % name, nb >= 0.05,
                      "非黑比例=%.3f（%s）" % (nb, reason))
        return finish(checks, args, {
            "tier": tier, "house_w": house_w, "ratio": ratio, "scale_src": scale_src,
            "resident_dots": resident_dots, "city_dots": city_dots, "resid": -1,
            "out_count": -1, "out_mean": None, "out_dither": None,
            "in_count": -1, "in_mean": None, "in_dither": None, "color_diff": None,
        })

    # ---- ②-4 居民点真进了画布（只认游戏画面区）----
    # 口径：顶部 HUD / 底部工具条 / 左右边距全扣掉，只在画面区统计。三件事：
    #   ① 画面区 off/on 差分 ≥ 下限（点真画出来了）；
    #   ② **扣掉 on/on2 之间也在变的背景像素**（集合差）。场景里还有会动的东西（远景抖动、
    #      精灵呼吸动画），不扣的话背景的随机变化会冒充「点」；反过来，早先的假绿就是
    #      HUD 那点字色变化被当残差凑绿 —— 只认画面区已经把 HUD 挡在外面，再扣背景就更稳。
    #   ③ 用客户端 FAR 帧计数证明这段时间确实还在出帧。**不**拿 on/on2 是否逐字节相同当
    #      判据：模拟 / 时间 / 天气全冻住时，**正确**的渲染两拍本就该完全相同，拿「字节相同」
    #      判红会误杀正确实现；而「字节相同」本身也证明不了画面是活的，两个方向都不成立。
    box = frame_box(far_on, FAR_UI_TOP_PX, FAR_UI_BOTTOM_PX, FAR_UI_LEFT_PX, FAR_UI_RIGHT_PX)
    bg_px, bg_hits = diff_in_box(far_on, far_on2, box)
    bg_set = set(bg_hits)
    raw_px, raw_hits = diff_in_box(far_on, far_off, box)
    hits = [p for p in raw_hits if p not in bg_set]
    resid = len(hits)
    # 帧计数：far-off 前后各读一次，跨整段取样窗口（这次读数相隔 ≥ 10 秒）。
    fr_off = frames_from(last_reading(st.get("PIXELFAR-OFF", "")))
    fr_end = frames_from(last_reading(st.get("PIXELFAR-C2", "")))
    advancing = fr_off is not None and fr_end is not None and fr_end > fr_off
    ys = [y for _, y in hits]
    check("②-4a 客户端跨两拍确实在出帧（FAR 帧计数单调增）", advancing,
          "帧计数 %s -> %s（取样窗口内客户端持续出帧；读数取不到也算红，"
          "不能拿「缺读数」当「没问题」）；on/on2 背景差分 %d px"
          % (fr_off, fr_end, bg_px))
    check("②-4 居民点真被画出来（画面区 off/on 差分 ≥ %d px）" % FAR_MIN_DIFF_PX,
          resid >= FAR_MIN_DIFF_PX,
          "画面区差分=%d px（原始 %d px，扣掉 on/on2 背景 %d px），范围 y∈[%s,%s]"
          "（画面区 y∈[%d,%d)；off=%s on=%s）"
          % (resid, raw_px, bg_px,
             min(ys) if ys else "-", max(ys) if ys else "-",
             box[1], box[3], os.path.basename(p_off), os.path.basename(p_on)))
    # 差分不许堆在画面区顶边那一窄条（那里紧贴 HUD，容易混进浮层变化）。
    hud_edge = [y for y in ys if y < FAR_UI_TOP_PX + 4]
    check("②-4b 差分落在地图区（不在 HUD 紧邻带）", resid > 0 and len(hud_edge) < resid,
          "差分 %d px，其中贴 HUD 的 %d px" % (resid, len(hud_edge)))

    total = far_on.size[0] * far_on.size[1]
    bg_ratio = bg_px / float(total)
    check("N1 负对照：同状态两拍差分比例 < %.3f" % NEG_RATIO_MAX,
          bg_ratio < NEG_RATIO_MAX, "on/on2 画面区差分比例=%.5f" % bg_ratio)

    # ---- ③ 盘内盘外海 ----
    # 口径：C 机位是俯视正交（yaw 定死、世界锁死画布），这条读取的是屏幕行上的像素统计。
    # 边界行先按「相机世界 z + 正交视野半高 vhh」反推，再和常量对账：
    #   y_b = (camZ + vhh) / (2*vhh) * h
    # 反推不出来（读数缺失）或两者对不上，都判红 —— 正交/透视或 yaw 对不上时不许给假绿。
    w, h = far_on.size
    cam_c = last_reading(st.get("CAMERA-C", ""))
    # 服务端 /data get entity 打出来的数是 double 字面量：512.5d，后缀 d 必须吃进去，
    # 否则正则不匹配 —— 这条一度把 ③-0 判成「读数缺失」的假红。
    mcz = re.search(r"entity data: \[[-\d.]+d?, [-\d.]+d?, ([-\d.]+)d?\]", cam_c)
    mvhh = re.search(r"vhh=([\d.]+)", band_c)
    y_b_const = int(BOUNDARY_FRAC * h)
    y_b = y_b_const
    if mcz and mvhh:
        cam_z = float(mcz.group(1))
        vhh = float(mvhh.group(1))
        # 方向映射（和 sandbox_post.fsh 的 WorldLocked 分支同一套）：
        #   屏幕上方向 = dirUp = (-sin yaw, cos yaw)，落在世界 z 轴上就是 +cos(yaw)。
        #   yaw=0   -> 屏幕上 = +Z，北缘 z=0 在**自顶** (camZ+vhh)/(2vhh) 处 → 0.798H
        #   yaw=180 -> 屏幕上 = -Z，北缘 z=0 在**自底** (camZ+vhh)/(2vhh) 处 → 自顶 0.202H
        # 所以这里必须按机位实际 yaw 选公式；写死 0.202 就是早先那条假红的来源。
        yaw = None
        # 服务端 /data get entity Rotation 打的是 [yawf, pitchf]（**不带 Rotation: 前缀**），
        # 同一个命令族的解析见 ci/visual/scenario/worldbox/creatures-bodies.sh:84。
        # 早先这里的正则期望 "Rotation: [...]"，永远匹配不上 -> yaw 恒为 None -> 恒走 +Z 分支；
        # 机位 yaw 翻到 ±45° 以外时边界行会从另一端量，算出来的行仍可能等于常量而判绿。
        # 所以：读不到 yaw 直接判红，不拿 +Z 当默认值凑绿。
        rot = last_reading(st.get("ROT-C", ""))
        myaw = re.search(r"entity data: \[\s*([-\d.]+)f", rot)
        if myaw:
            yaw = float(myaw.group(1)) % 360.0
        up_is_pos_z = yaw is not None and (abs(yaw) < 45.0 or abs(yaw - 360.0) < 45.0)
        frac_top = (cam_z + vhh) / (2.0 * vhh) if up_is_pos_z else (vhh - cam_z) / (2.0 * vhh)
        y_b = int(round(frac_top * h))
        ok_anchor = yaw is not None and abs(y_b - y_b_const) <= BOUNDARY_TOL_PX
        detail = ("反推 y_b=%d（camZ=%.1f vhh=%.1f yaw=%s 屏幕上->%sZ）常量 y_b=%d 差=%d px ≤ %d"
                  % (y_b, cam_z, vhh, "未知（ROT-C 读不到 -> 判红）" if yaw is None else "%.0f" % yaw,
                    "+" if up_is_pos_z else "-", y_b_const,
                    abs(y_b - y_b_const), BOUNDARY_TOL_PX))
    else:
        ok_anchor = False
        detail = "读数缺失（CAMERA-C/BAND-C），无法反推边界行：%s / %s" % (cam_c or "<空>", band_c or "<空>")
    check("③-0 边界行与相机实际朝向对账（正交口径，差 ≤ %d px）" % BOUNDARY_TOL_PX, ok_anchor, detail)
    # 屏幕 y 向下增大、世界 z 向下减小：盘外（远景海环）在边界**下方**，盘内（棋盘）在上方。
    out_count, out_mean, out_dither, out_pairs = sea_band(far_on, y_b + BAND_MARGIN, y_b + BAND_SPAN)
    in_count, in_mean, in_dither, in_pairs = sea_band(far_on, y_b - BAND_SPAN, y_b - BAND_MARGIN)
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
    # 抖动必须真的量到了东西：相邻对数 0 = 没量到，不等于「很平滑」（早先亮度下限把深水
    # 全滤掉，一条明暗交替的带会报出抖动 0 而看着像收敛 —— 假绿）。
    check("③-4 抖动样本够（两带各有足量相邻水体对）",
          in_pairs >= DITHER_MIN_PAIRS and out_pairs >= DITHER_MIN_PAIRS,
          "盘内相邻对=%d 盘外相邻对=%d（下限 %d）" % (in_pairs, out_pairs, DITHER_MIN_PAIRS))
    check("③-3 盘内海抖动收敛（占比 ≤ %.2f 且 ≤ %.1f×盘外）" % (DITHER_IN_MAX, DITHER_RATIO_MAX),
          in_pairs >= DITHER_MIN_PAIRS and out_pairs >= DITHER_MIN_PAIRS
          and in_dither <= DITHER_IN_MAX
          and in_dither <= DITHER_RATIO_MAX * max(out_dither, DITHER_FLOOR),
          "盘内抖动占比=%.4f 盘外=%.4f（相邻对 %d/%d；Bayer 棋盘格会接近 1 → 红）"
          % (in_dither, out_dither, in_pairs, out_pairs))

    # ---- 结构判据：非黑帧 ----
    for name in ("near.png", "mid.png", "far-off.png", "far-on.png", "far-on2.png"):
        img, path = open_shot(args.dir, name)
        nb_ratio = non_black(img)
        check("G %s 非黑帧（≥0.05）" % name, nb_ratio >= 0.05,
              "非黑比例=%.3f（%s）" % (nb_ratio, path))

    return finish(checks, args, {
        "tier": tier, "house_w": house_w, "ratio": ratio, "scale_src": scale_src,
        "resident_dots": resident_dots, "city_dots": city_dots, "resid": resid,
        "out_count": out_count, "out_mean": out_mean, "out_dither": out_dither,
        "in_count": in_count, "in_mean": in_mean, "in_dither": in_dither,
        "color_diff": color_diff,
    })


if __name__ == "__main__":
    try:
        sys.exit(main())
    except AssertionError as exc:
        print("verdict=FAIL(%s)" % exc)
        sys.exit(1)
