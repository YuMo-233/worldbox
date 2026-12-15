#!/usr/bin/env python3
"""Item 294 判据：正交段贴地光圈 / 居民固定尺寸 / 近景远处还有人。

读数来源：
  * 正交段人的像素尺寸 = ortho on/off 差分连通域高度（设备像素，中位数）
  * 房子像素尺寸       = SpriteMath.MIN_HOUSE_SCREEN_PX = 24 设备像素（renderer 已按 pixelScale 除成艺术像素）
  * 近景远处人数       = 渲染器逐人档位计数（DIST-B「居民距离 纸片=N 远段=M 最近=a 最远=b」）
  * 近景真画出来没有   = DIST-B 同行的可见锚点「窗口=WxH 锚点=N: x,y …」+ 近景 off/on 差分
                          在锚点 ±14px 小窗内扣掉 on/on2 的动画背景后仍 ≥3 个变化像素，且命中的锚点要严格过半
  * 全盘俯瞰居民批量     = C 段 RES-C 的「纸片=N」、DIST-C 的「居民分布 城=N 各城=a/b/c 点=M」
  * 全盘俯瞰居民点分布   = C 段 board on/off 差分扣掉 on/on2 同状态动画背景（云/水面）后，
                          按 32px 粗格降采样数「彼此分开的簇」数
                          （A 段机位视野只有 ±100 格、看不到城，只负责量人的像素尺寸）
断言：跳过=0、正交纸片成批（≥20）且跨城分布、正交纸片尺寸每个样本都在 ±4px 内、人不比房子大、近景 30 格以外还有成批纸片人、
      且这些纸片人的屏幕锚点上真有像素变化（档位计数只当诊断，不单独当「画出来了」的证据）。
"""
import argparse, os, re, sys
from PIL import Image, ImageChops, ImageFilter

DIFF_CH = 10
# 正交段「居民点成批」的下限。名册上千人、俯瞰一屏覆盖整张盘，画面里只出现 1~2 个点是取数口径的
# bug（旧版只要求 纸片≥2，云端 run 49548298049 就是这么假过的），不是「这批人没画出来」。
ORTHO_MIN_PAPERS = 20      # RES-C「居民 活跃=… 纸片=N」：全盘俯瞰段画出来的纸片人数
ORTHO_MIN_CITIES = 3       # DIST-C「居民分布 城=N」：整盘绘制清单分属几座城
ORTHO_MIN_PER_CITY = 8     # DIST-C「各城=a/b/c」：至少 3 座城各自达到这么多个点
ORTHO_MIN_CLUSTERS = 2     # 全盘机位 board on/off 差分里彼此分开的居民点簇（32px 粗格）至少几处
                            # （机位摆在南边两城中间，城 (24,24) 与城 (1000,24) 都在画面里 → 两簇）
ORTHO_BG_DILATE = 4        # 动画背景掩码外扩像素：云/水面两拍之间有位移，扩一圈才不会留下边的残差
# 近景锚点小窗：半径（图像像素）与「窗内非背景变化像素」下限。
ANCHOR_R = 14
ANCHOR_SIG = 3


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


def diff_mask(a, b):
    assert a.size == b.size, "两图尺寸不一致：%s vs %s" % (a.size, b.size)
    w, h = a.size
    pa, pb = a.load(), b.load()
    mask = [[False] * w for _ in range(h)]
    changed = 0
    for y in range(h):
        for x in range(w):
            ra, ga, ba = pa[x, y]
            rb, gb, bb = pb[x, y]
            if abs(ra - rb) > DIFF_CH or abs(ga - gb) > DIFF_CH or abs(ba - bb) > DIFF_CH:
                mask[y][x] = True
                changed += 1
    return mask, changed / float(w * h)


def blobs(mask):
    h, w = len(mask), len(mask[0])
    seen = [[False] * w for _ in range(h)]
    out = []
    for y in range(h):
        for x in range(w):
            if not mask[y][x] or seen[y][x]:
                continue
            stack = [(x, y)]
            seen[y][x] = True
            minx = maxx = x
            miny = maxy = y
            area = 0
            while stack:
                cx, cy = stack.pop()
                area += 1
                minx, maxx = min(minx, cx), max(maxx, cx)
                miny, maxy = min(miny, cy), max(maxy, cy)
                for nx, ny in ((cx + 1, cy), (cx - 1, cy), (cx, cy + 1), (cx, cy - 1)):
                    if 0 <= nx < w and 0 <= ny < h and mask[ny][nx] and not seen[ny][nx]:
                        seen[ny][nx] = True
                        stack.append((nx, ny))
            out.append({"x": minx, "y": miny, "w": maxx - minx + 1, "h": maxy - miny + 1, "area": area})
    return out


def diff_mask_img(a, b, thr=None):
    """和 diff_mask 同义，但走 Pillow：返回 255/0 的 L 图，任意像素通道差 > thr 记为变化。"""
    thr = DIFF_CH if thr is None else thr
    r, g, b_ = ImageChops.difference(a, b).split()
    return ImageChops.lighter(ImageChops.lighter(r, g), b_).point(lambda v: 255 if v > thr else 0)


def dilate(img, radius):
    """把掩码向外扩 radius 像素。云/水面在两拍之间会小位移，扩一圈才不会留一圈「边」冒充居民点。"""
    return img.filter(ImageFilter.MaxFilter(2 * radius + 1)) if radius > 0 else img


def coarse_components_img(img, cell=32, min_px=6):
    """coarse_components 的 Pillow 版：按 cell 格统计命中像素数，再数彼此分开的簇。"""
    w, h = img.size
    cols, rows = (w + cell - 1) // cell, (h + cell - 1) // cell
    grid = [[False] * cols for _ in range(rows)]
    for cy in range(rows):
        y0, y1 = cy * cell, min(h, (cy + 1) * cell)
        for cx in range(cols):
            box = (cx * cell, y0, min(w, (cx + 1) * cell), y1)
            if img.crop(box).histogram()[255] >= min_px:
                grid[cy][cx] = True
    return len([b for b in blobs(grid) if b["area"] >= 1])


def coarse_components(mask, cell=32, min_px=6):
    """按 32px 粗格把差分掩码降采样，再数「彼此分开」的簇有几处。

    俯瞰段每座城的居民挤在城中心 12 格内，逐个连通域会连成一大块或碎成几百点，都不好当判据；
    粗格降采样后，一座城 = 一处簇，正好回答「居民点是不是散在多处」。
    """
    h, w = len(mask), len(mask[0])
    cols, rows = (w + cell - 1) // cell, (h + cell - 1) // cell
    grid = [[False] * cols for _ in range(rows)]
    for cy in range(rows):
        for cx in range(cols):
            hit = 0
            for y in range(cy * cell, min(h, (cy + 1) * cell)):
                row = mask[y]
                for x in range(cx * cell, min(w, (cx + 1) * cell)):
                    if row[x]:
                        hit += 1
            grid[cy][cx] = hit >= min_px
    return len([b for b in blobs(grid) if b["area"] >= 1])


def non_black(img):
    w, h = img.size
    px = img.load()
    lit = 0
    step = max(1, w // 64)
    for y in range(0, h, step):
        for x in range(0, w, step):
            r, g, b = px[x, y]
            if r + g + b > 24:
                lit += 1
    total = ((h + step - 1) // step) * ((w + step - 1) // step)
    return lit / float(max(total, 1))


def last_reading(value):
    return value.split(" \u2016 ")[-1] if value else ""


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--struct", required=True)
    ap.add_argument("--repo-root", default=".")
    args = ap.parse_args()
    st = load_struct(args.struct)
    lines, fails, info = [], [], {}

    def check(name, ok, detail):
        lines.append("%s %s — %s" % ("PASS" if ok else "FAIL", name, detail))
        if not ok:
            fails.append(name)

    proj_a = st.get("PROJ-A", "")
    check("S1 正交机位", "ORTHO" in proj_a, "视角=%r" % last_reading(proj_a))
    stat_re = re.compile(r"活跃=(\d+) 近景=(\d+) 纸片=(\d+) 跳过=(\d+)")
    ma = stat_re.search(st.get("RES-A", ""))
    check("S2 正交统计行", bool(ma), last_reading(st.get("RES-A", "")))
    if ma:
        info["ortho"] = [int(v) for v in ma.groups()]
        check("S3 正交量尺寸机位：跳过=0 且有纸片", ma.group(4) == "0" and int(ma.group(3)) > 0,
              "活跃=%s 近景=%s 纸片=%s 跳过=%s" % ma.groups())
    # 全盘俯瞰段（C 段）：只判「成批 + 跨城」，尺寸仍由 A 段量。
    # 档位计数（纸片=N）说不出「是不是只有中央那一两个人」——旧版纸片≥2 就过，云端就是这样假过的；
    # 这里同时读「居民分布 城=N 各城=a/b/c 点=M」（渲染器按城分组的真实绘制清单）与像素差分簇数。
    band_c = last_reading(st.get("BAND-C", ""))
    mband = re.search(r"像素档位 (\S+)\((\w+)\) vhh=([0-9.]+) .*?一格投影=[0-9.]+px "
                      r"平滑采样=\S+ 精灵=(\S+) 世界锁死=(\S+)", band_c)
    check("S5c 全盘俯瞰段档位读数可解析（BAND-C，/worldbox view pixel）", bool(mband),
          "读数=%r" % band_c)
    if mband:
        band_cn, band_id, vhh, sprites, locked = mband.groups()
        vhh_val = float(vhh)
        # 240 / 400 是 PixelBand 的默认切点（sandbox.pixelBandNearMax / MidMax）。
        check("S5d 全盘俯瞰段是「中远档 + 精灵照画 + 世界锁死」",
              band_id == "MID" and "中远" in band_cn and sprites == "画" and locked == "是"
              and 240.0 < vhh_val <= 400.0,
              "档位=%s(%s) vhh=%.2f 精灵=%s 世界锁死=%s（要求 中远档(MID)、240<vhh≤400、精灵=画、世界锁死=是）"
              % (band_cn, band_id, vhh_val, sprites, locked))
        # 和同一次跑的 PROJ-C halfHeight 对一下：两行必须描述同一帧，别拿别处的读数顶数。
        proj_c = last_reading(st.get("PROJ-C", ""))
        mhh = re.search(r"halfHeight=([0-9.]+)", proj_c)
        check("S5e 档位 vhh 与 PROJ-C halfHeight 一致（同一帧）",
              bool(mhh) and abs(float(mhh.group(1)) - vhh_val) <= 2.0,
              "PROJ-C halfHeight=%s，BAND-C vhh=%.2f" % (mhh.group(1) if mhh else "<MISSING>", vhh_val))
    mc = stat_re.search(st.get("RES-C", ""))
    check("S6 全盘俯瞰统计行（RES-C）", bool(mc), last_reading(st.get("RES-C", "")))
    if mc:
        active, near_n, paper_n, skipped = (int(v) for v in mc.groups())
        info["board_papers"] = paper_n
        check("S7 全盘俯瞰纸片成批（≥%d）" % ORTHO_MIN_PAPERS,
              skipped == 0 and paper_n >= ORTHO_MIN_PAPERS,
              "活跃=%d 近景=%d 纸片=%d（要求 ≥%d）跳过=%d"
              % (active, near_n, paper_n, ORTHO_MIN_PAPERS, skipped))
        check("S7b 三档对账（活跃=近景+纸片+跳过）", active == near_n + paper_n + skipped,
              "活跃=%d 近景=%d 纸片=%d 跳过=%d" % (active, near_n, paper_n, skipped))
    dist_c = last_reading(st.get("DIST-C", ""))
    mdist = re.search(r"居民分布 城=(\d+) 各城=([0-9/]+) 点=(\d+)", dist_c)
    check("S8 全盘俯瞰居民分布可解析（DIST-C）", bool(mdist), "读数=%r" % dist_c)
    if mdist:
        cities_n = int(mdist.group(1))
        per_city = [int(v) for v in mdist.group(2).split("/")]
        dots = int(mdist.group(3))
        info["board_cities"] = cities_n
        info["board_per_city"] = mdist.group(2)
        info["board_dots"] = dots
        # 「每城≥8 个点」按「至少 ORTHO_MIN_CITIES 座城达到」算，不要求最小的一座也够：
        # 场景里另有三只悬空隐身实体（量尺寸用的）不属于任何城，会出现「64/64/66/3」这种分布，
        # 那不是居民点不够，是取样口里混进了三只测试实体。
        big_cities = [n for n in per_city if n >= ORTHO_MIN_PER_CITY]
        check("S9 居民点跨多座城（至少 %d 座城各有 ≥%d 个点）" % (ORTHO_MIN_CITIES, ORTHO_MIN_PER_CITY),
              cities_n >= ORTHO_MIN_CITIES and len(big_cities) >= ORTHO_MIN_CITIES
              and dots >= ORTHO_MIN_PAPERS,
              "城=%d 各城=%s 点=%d（要求 至少 %d 座城各有 ≥%d 个点、点≥%d）"
              % (cities_n, mdist.group(2), dots, ORTHO_MIN_CITIES, ORTHO_MIN_PER_CITY,
                 ORTHO_MIN_PAPERS))
    mb = stat_re.search(st.get("RES-B", ""))
    check("S4 近景统计行", bool(mb), last_reading(st.get("RES-B", "")))
    if mb:
        info["near"] = [int(v) for v in mb.groups()]
        check("S5 近景：跳过=0 且活跃>0", mb.group(4) == "0" and int(mb.group(1)) > 0,
              "活跃=%s 近景=%s 纸片=%s 跳过=%s" % mb.groups())
    roster = st.get("ROSTER", "")
    m = re.search(r"名册 (\d+) 人", roster)
    info["roster"] = int(m.group(1)) if m else -1

    for name in ("ortho-off.png", "ortho-on.png", "ortho-on2.png", "near-off.png", "near-on.png", "near-on2.png"):
        img, _ = open_shot(args.dir, name)
        lit = non_black(img)
        check("G " + name + " 非黑", lit > 0.05, "亮点比例 %.3f 尺寸 %s" % (lit, img.size))

    off, _ = open_shot(args.dir, "ortho-off.png")
    on, _ = open_shot(args.dir, "ortho-on.png")
    mask, ratio = diff_mask(off, on)
    found = [b for b in blobs(mask) if b["area"] >= 6]
    heights = sorted(b["h"] for b in found)
    person_px = heights[len(heights) // 2] if heights else 0
    # 门槛取 ≥2：距相机 62 格的悬空实体离实体层 68 格回收线很近，偶尔只活下来两只；量尺寸 ≥2 个样本够用。
    # 这一条只管「量尺寸的样本够不够」，不负责证明「成批」——「成批」由 S3 / S7 的渲染器读数与
    # 下面 O1b 的像素簇数一起盯着。
    check("O1 正交段看得见人（量尺寸样本≥2）", len(found) >= 2, "连通域 %d 块，高度样本 %s" % (len(found), heights[:10]))

    if heights:
        # 逐个样本都必须在 ±4 px 内 —— 不许用百分比阈值放走一个超大样本（[16,16,16,64] 必须判红）。
        worst = max(abs(h - person_px) for h in heights)
        check("O2 尺寸固定（每个样本都在中位数 ±4px 内）", worst <= 4,
              "中位数 %d px，最大偏差 %d px，样本 %s" % (person_px, worst, heights))
    info["person_px"] = person_px
    info["blobs_ortho"] = len(found)

    on2, _ = open_shot(args.dir, "ortho-on2.png")
    _, ratio2 = diff_mask(on, on2)
    check("N1 阴性对照（同状态两拍）", ratio2 < 0.005, "变化像素比例 %.5f" % ratio2)

    sprite_a = last_reading(st.get("SPRITE-A", ""))
    mp = re.search(r"每格 ([0-9.]+) px", sprite_a)
    ppb = float(mp.group(1)) if mp else 0.0
    state_a = last_reading(st.get("STATE-A", ""))
    ms = re.search(r"像素 scale=([0-9.]+)", state_a)
    scale = float(ms.group(1)) if ms else 0.0
    person_art = (person_px / scale) if scale > 0 else 0.0
    # 房子下限是设备像素：FarSpriteRenderer 用 minHouseScreenPx()/pixelScale 换成艺术像素再画，
    # 门禁这里读的是设备像素，绝不能再乘 scale（旧版乘了，scale=4 时把 24 写成 96）。
    house_px = 24.0
    info["ppb"] = ppb
    info["person_art"] = round(person_art, 2)
    info["house_px"] = house_px
    check("O3 人的艺术像素在 3–5（OrthoPixelsPerBlock 固定口径）", bool(ms) and 3.0 <= person_art <= 5.0,
          "像素档 scale=%s，实测 %d 设备像素 = %.1f 艺术像素" % (ms.group(1) if ms else "?", person_px, person_art))
    check("O4 房子像素读数", bool(ms),
          "房子下限 24 设备像素（SpriteMath.MIN_HOUSE_SCREEN_PX；精灵诊断每格 %s px 仅参考）" % ppb)
    if scale > 0:
        check("O5 人不比房子大", person_px < house_px, "人 %d px < 房子下限 %.0f px" % (person_px, house_px))

    # 全盘俯瞰段（C）：正交 on/off 的像素差分必须散在好几处。
    # 一座城的居民挤在城中心 12 格内 = 一簇，三座城 = 三处分开的簇；只数连通域看不出
    # 「是不是全挤在画面中央那一小块」，所以按 32px 粗格降采样后再数簇。
    b_off, _ = open_shot(args.dir, "board-off.png")
    b_on, _ = open_shot(args.dir, "board-on.png")
    b_on2, _ = open_shot(args.dir, "board-on2.png")
    for bname, bimg in (("board-off.png", b_off), ("board-on.png", b_on), ("board-on2.png", b_on2)):
        check("G " + bname + " 非黑", non_black(bimg) > 0.05,
              "亮点比例 %.3f 尺寸 %s" % (non_black(bimg), bimg.size))
    bmask_img = diff_mask_img(b_off, b_on)
    bg_img = diff_mask_img(b_on, b_on2)
    bw, bh = b_off.size
    total_px = float(bw * bh)
    bratio = bmask_img.histogram()[255] / total_px
    bratio2 = bg_img.histogram()[255] / total_px
    info["board_changed"] = round(bratio, 5)
    check("N3 全盘俯瞰阴性对照（同状态两拍）", bratio2 < 0.005, "变化像素比例 %.5f" % bratio2)
    # 扣掉动画背景（照近景段 B6 的办法）：board-on vs board-on2 是同状态两拍，它们的差分就是
    # 云 / 水面这类自己会动的东西；从 off/on 差分里扣掉这些像素（再外扩一圈盖住小位移），
    # 剩下的才是「开居民开关才出现」的变化。不扣的话，云在两处相隔 32px 的粗格里变了色就能让 O6 假过。
    bg_dil = dilate(bg_img, ORTHO_BG_DILATE)
    residual_img = ImageChops.subtract(bmask_img, bg_dil)
    residual_ratio = residual_img.histogram()[255] / total_px
    clusters = coarse_components_img(residual_img)
    info["board_clusters"] = clusters
    info["board_residual"] = round(residual_ratio, 5)
    check("O6 全盘俯瞰居民点分散在多处（扣掉动画背景后粗格簇≥%d）" % ORTHO_MIN_CLUSTERS,
          clusters >= ORTHO_MIN_CLUSTERS and residual_ratio > 0.0,
          "粗格簇 %d 处，扣背景后变化像素比例 %.5f（原差分 %.5f，要求 簇≥%d）"
          % (clusters, residual_ratio, bratio, ORTHO_MIN_CLUSTERS))

    # 近景「远处还有人」用渲染器逐人档位计数，不用像素差分：
    # 透视段纸片是贴地四边形，低俯角下几乎成一条线，差分连通域只会数到会动的云/水面（旧版 60 块就是这么来的）。
    dist_line = last_reading(st.get("DIST-B", ""))
    md = re.search(r"纸片=(\d+) 远段=(\d+) 最近=(\d+|-) 最远=(\d+|-)", dist_line)
    check("B1 近景远处还有人（DIST-B 可解析）", bool(md), "读数=%r" % dist_line)
    if md:
        n_paper, n_far = int(md.group(1)), int(md.group(2))
        near_min = int(md.group(3)) if md.group(3).isdigit() else -1
        near_max = int(md.group(4)) if md.group(4).isdigit() else -1
        info["far_people"] = n_far
        check("B2 中档纸片成批存在", n_paper >= 10, "纸片=%d（≥10）" % n_paper)
        check("B3 30 格以外还有成批纸片人（旧 6px 阈值约 26 格）", n_far >= 10 and near_max >= 50,
              "远段(≥30 格)=%d，最远=%d 格（要求 远段≥10 且 最远≥50）" % (n_far, near_max))
        check("B4 纸片最近距离合法", near_min >= 0, "最近=%d 格" % near_min)
    # 近景「真画出来」的第二层证据：可见锚点 + 像素差分（档位计数只算诊断）。
    # 锚点是渲染器把每个纸片人（近景模型不算、dxz<NearCullRadius 被着色器剔的也不算、视锥外不算）
    # 投到屏幕上的坐标。近景 off/on 两张图在这些小窗里必须有变化，且扣掉 on/on2 同状态两拍
    # 的动画背景 —— 图完全一样（off==on）或只剩云/水面在动都会判红。
    near_off, _ = open_shot(args.dir, "near-off.png")
    near_on, _ = open_shot(args.dir, "near-on.png")
    near_on2, _ = open_shot(args.dir, "near-on2.png")
    mask_on, _ = diff_mask(near_off, near_on)
    mask_bg, nratio2 = diff_mask(near_on, near_on2)
    check("N2 近景阴性对照（同状态两拍只余动画背景）", nratio2 < 0.01, "变化像素比例 %.5f" % nratio2)
    mah = re.search(r"窗口=(\d+)x(\d+) 锚点=(\d+):([0-9, ]*)", dist_line)
    anchors = []
    if mah:
        for pair in mah.group(4).split():
            xs, ys = pair.split(",")
            anchors.append((int(xs), int(ys)))
    n_total = int(mah.group(3)) if mah else 0
    check("B5 可见纸片锚点可解析", bool(mah) and n_total >= 6 and len(anchors) >= 1,
          "可见锚点=%d，列出 %d 个（要求 ≥6 个）" % (n_total, len(anchors)))
    if mah and anchors:
        iw, ih = near_on.size
        ww, wh = int(mah.group(1)), int(mah.group(2))
        sx = iw / float(ww) if ww > 0 else 0.0
        sy = ih / float(wh) if wh > 0 else 0.0
        hits, detail = 0, []
        for (ax, ay) in anchors:
            cx, cy = int(round(ax * sx)), int(round(ay * sy))
            sig = 0
            for y in range(max(0, cy - ANCHOR_R), min(ih, cy + ANCHOR_R + 1)):
                mo, mb = mask_on[y], mask_bg[y]
                for x in range(max(0, cx - ANCHOR_R), min(iw, cx + ANCHOR_R + 1)):
                    if mo[x] and not mb[x]:
                        sig += 1
            if sig >= ANCHOR_SIG:
                hits += 1
            detail.append("%d,%d:%d" % (cx, cy, sig))
        # 严格过半（12/24 判红、13/24 放行）：一半命中就过会把「只有一半人真画出来」也算成功。
        need = max(3, len(anchors) // 2 + 1)
        info["anchor_total"] = n_total
        info["anchor_hits"] = hits
        check("B6 锚点小窗里真有居民像素（扣掉动画背景）", hits >= need,
              "命中 %d/%d（要求 ≥%d，每窗非背景变化像素 ≥%d，窗半径 %dpx）：%s"
              % (hits, len(anchors), need, ANCHOR_SIG, ANCHOR_R, " ".join(detail[:12])))

    verdict = "PASS" if not fails else "FAIL(%s)" % ",".join(fails)
    summary = [
        "# Item 294 读数",
        "- 正交段人的像素尺寸：%s 设备像素 = %s 艺术像素（连通域 %s 块，像素档 %s）" % (info.get("person_px"), info.get("person_art"), info.get("blobs_ortho"), info.get("scale")),
        "- 房子像素尺寸：%s 设备像素（SpriteMath.MIN_HOUSE_SCREEN_PX；每格 %s px 仅参考）" % (info.get("house_px"), info.get("ppb")),
        "- 全盘俯瞰纸片人数（RES-C 纸片）：%s；居民分布 城=%s 各城=%s 点=%s；差分粗格簇 %s 处（变化像素 %.5f）"
        % (info.get("board_papers"), info.get("board_cities"), info.get("board_per_city"),
           info.get("board_dots"), info.get("board_clusters"), info.get("board_changed") or 0.0),
        "- 近景 30 格以外纸片人数（DIST-B 远段）：%s" % info.get("far_people"),
        "- 近景可见纸片锚点（DIST-B 锚点）：共 %s 个，像素差分命中 %s 个" % (info.get("anchor_total"), info.get("anchor_hits")),
        "- 名册居民数：%s" % info.get("roster"),
        "",
    ] + lines + ["", "verdict=" + verdict]
    os.makedirs(args.out, exist_ok=True)
    with open(os.path.join(args.out, "item294-summary.md"), "w", encoding="utf-8") as fh:
        fh.write("\n".join(summary) + "\n")
    print("\n".join(summary))
    return 0 if not fails else 1


if __name__ == "__main__":
    try:
        sys.exit(main())
    except AssertionError as exc:
        print("verdict=FAIL(%s)" % exc)
        sys.exit(1)
