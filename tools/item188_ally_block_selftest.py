#!/usr/bin/env python3
"""v5 判据自检：造合成帧 + 诊断行，验判据全绿；再验旧产物必红。

纯源码、零云端，能重现即保留；跑法：python tools/item188_ally_block_selftest.py（要 pillow）。

三档（对应云端要出的两张图的形状）：
  A. 盟友块 m=2（城主 + 1 个 AI 盟友）+ 附庸档 1 格 → 必绿
  B. 盟友块 m=4（城主 + 3 个盟友，2×2）+ 附庸档 2 格 → 必绿
  C. 旧产物（v3 口径 27 / 起点 24 / 没有「附庸档」读数）→ 必红

合成帧按渲染器的口径画：盟友块等大紧贴、附庸档缩到 2/3 挂在下方、左沿对齐城主格、
两档之间一条 1 像素「└」连线 —— 判据量的就是这些像素，所以自检绿 = 判据在真图上量得对。
"""
import math
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import item188_ally_block as gate
from PIL import Image

OUT = Path("build/item188-synthetic")
SHOTS = OUT / "shots"
SHOTS.mkdir(parents=True, exist_ok=True)

W, H = 960, 540
OWN = 0xFF20C040          # 本牌（Dev）的王国色：绿
ALLY = 0xFFFF5030         # Alex 的王国色：橙红
ALLY2 = 0xFFFFFF40        # Cy 的王国色：黄
VASSAL = 0xFF4060FF       # Bo 的王国色：蓝
VASSAL2 = 0xFFB040FF      # 另一个附庸：紫
CAM = "相机 700/300/1000 俯仰10° 偏航90° 正交权重0.50 GUI×1 可读门槛40×10设备像素"
U = 1.25                  # 牌高 25 设备像素 / 牌面 20

LINK_RGB = (20, 20, 20)       # 连线：牌底近黑
SKIN_RGB = (200, 170, 130)    # 皮肤格：暖色（和背景、纹章色都拉得开）


def jround(value):
    """Java 的 Math.round（half up）：Python 的 round 是银行家舍入，22.5 会算成 22。"""
    return int(math.floor(value + 0.5))


def rgb(argb):
    return ((argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF)


def frame_line(plate, counts, block, slots, anchor, crown, kinds, vassal_tier, vassal_slots,
               vassal_colors, own_color):
    """拼一行与 NameplateRenderer.announce() 同格式的诊断（v5：多出「附庸档 / 附庸格位 / 附庸格样」）。"""
    return ("worldbox 名牌诊断: 模式 透视，" + CAM + "，"
            "牌子 1 块 → 候选 1 块 → 本帧画 1 块（距离剔除 0 块）重叠避让：移动 0 块，丢弃 0 块"
            "；牌面 #0 城 %d/%d %dx%d 首；"
            "淡化 近5格 远10格 最低0.25，本帧最虚 1.00，本帧最近 30格 本帧最远 200格，"
            "首都牌面 #0 %d,%d %dx%d，盟友格 #0=%d，盟友块 #0=%s，盟友格位 #0=%s，"
            "锚点头像 #0=%d,%d,%d，王冠角标 #0=%d,%d,%d，盟友格样 #0=%s，王国色 #0=%08x，"
            "附庸档 #0=%s，附庸格位 #0=%s，附庸格样 #0=%s"
            % (plate[0], plate[1], plate[2], plate[3],
               plate[0], plate[1], plate[2], plate[3], counts,
               "%d,%d,%d,%d,%d,%d" % block,
               "|".join("%d,%d,%d" % s for s in slots),
               anchor[0], anchor[1], anchor[2], crown[0], crown[1], crown[2],
               ",".join("%s:%s" % (k, "0" if c == 0 else "%08x" % c) for k, c in kinds),
               own_color,
               (",".join("%d" % v for v in vassal_tier)) if vassal_tier else "无",
               ("|".join("%d,%d,%d" % s for s in vassal_slots)) if vassal_slots else "无",
               ("|".join("-" if c is None else "%08x" % c for c in vassal_colors))
               if vassal_colors else "无"))


def solo_line(plate):
    """对照帧（0 格）：只有牌面，没有盟友块和附庸档。"""
    return ("worldbox 名牌诊断: 模式 透视，" + CAM + "，"
            "牌子 1 块 → 候选 1 块 → 本帧画 1 块（距离剔除 0 块）重叠避让：移动 0 块，丢弃 0 块"
            "；牌面 #0 城 %d/%d %dx%d 首；"
            "淡化 近5格 远10格 最低0.25，本帧最虚 1.00，本帧最近 30格 本帧最远 200格，"
            "首都牌面 #0 %d,%d %dx%d，盟友格 #0=0，盟友块 #0=无，盟友格位 #0=无，"
            "锚点头像 #0=无，王冠角标 #0=无，盟友格样 #0=无，王国色 #0=%08x，"
            "附庸档 #0=无，附庸格位 #0=无，附庸格样 #0=无"
            % (plate[0], plate[1], plate[2], plate[3],
               plate[0], plate[1], plate[2], plate[3], OWN))


def render(plate, cells, vassal_slots, link):
    """按渲染器口径画：牌身渐变 → 盟友格（皮肤 / 纹章色）→ 附庸格 → 「└」连线。"""
    img = Image.new("RGB", (W, H), (90, 130, 70))
    x, y, w, h = plate
    for i in range(x, x + w):
        for j in range(y, y + h):
            t = (i - x) / float(w)
            img.putpixel((i, j), (int(40 + 30 * t), int(30 + 20 * t), int(60 + 40 * t)))
    for (sx, sy, sz), (kind, color) in cells:
        fill = SKIN_RGB if kind in ("领", "友") else rgb(color)
        for i in range(sx, sx + sz):
            for j in range(sy, sy + sz):
                img.putpixel((i, j), fill)
    for (sx, sy, sz), color in vassal_slots:
        for i in range(sx, sx + sz):
            for j in range(sy, sy + sz):
                img.putpixel((i, j), rgb(color))
    # 「└」：竖笔 + 横笔，各 1 个设备像素级别的细条（和判据带的几何完全一致）
    for (lx, ly, lw, lh) in link:
        for i in range(lx, lx + lw):
            for j in range(ly, ly + lh):
                if 0 <= i < W and 0 <= j < H:
                    img.putpixel((i, j), LINK_RGB)
    return img


def run(solo_name, ally_name, solo_line, ally_line, tsv_name, expect, tag):
    tsv = OUT / tsv_name
    tsv.write_text("%s\t%s\n%s\t%s\n" % (solo_name, solo_line, ally_name, ally_line), encoding="utf-8")
    sys.argv = ["item188_ally_block.py", "--tsv", str(tsv), "--shots", str(SHOTS),
                "--tag", tag, "--pair", "%s:%s" % (solo_name, ally_name),
                "--expect", expect, "--json", "--require"]
    return gate.main()


# ---------------------------------------------------------------- 场景 A：盟友块 m=2 + 1 附庸
CELL = 18
PLATE_A = (700, 300, 200, 25)
SOLO = (700, 300, 177, 25)          # 0 格：块原地顶替头像，牌面窄 18 牌面像素
START = gate.block_start("城", True)  # 4
CELLD = jround(CELL * U)             # 23 设备像素
BX = PLATE_A[0] + jround(START * U)  # 705


def build(plate, ally_rows, ally_cols, ally_kinds, ally_colors, vassal_colors, name, tag):
    """按口径拼一块牌：盟友块（rows×cols 等大）+ 附庸档（缩到 2/3）+ 连线。"""
    block_h = ally_rows * CELL
    by = plate[1] + jround((gate.PLATE_H - block_h) / 2.0 * U)
    slots = []
    for slot in range(ally_rows * ally_cols):
        from_bottom = slot // ally_cols
        index_in_row = slot - from_bottom * ally_cols
        count = min(ally_cols, ally_rows * ally_cols - from_bottom * ally_cols)
        ox = (ally_cols * CELL - count * CELL) // 2 + index_in_row * CELL
        oy = (ally_rows - 1 - from_bottom) * CELL
        slots.append((BX + jround(ox * U), by + jround(oy * U), CELLD))
    block = (ally_rows, ally_cols, CELL, ally_cols * CELL, ally_rows * CELL, START)
    anchor = slots[0]
    crown = (anchor[0] + anchor[2] - 8, anchor[1], 8)

    vassal_cell = gate.vassal_cell_size(CELL)
    vassal_cell_dev = jround(vassal_cell * U)
    v_top_plate = gate.vassal_tier_top(block_h)
    v_top = plate[1] + jround(v_top_plate * U)
    v_left = plate[0] + jround(START * U)
    vassal_slots = [(v_left + i * vassal_cell_dev, v_top, vassal_cell_dev)
                    for i in range(len(vassal_colors))]
    vassal_tier = (len(vassal_colors), 0, vassal_cell, START, int(v_top_plate))

    ally_bottom = max(s[1] + s[2] for s in slots)
    link_thick = max(1, jround(gate.VASSAL_LINK_PIXELS * U))
    link_run = max(link_thick, jround(gate.VASSAL_LINK_RUN_PIXELS * U))
    link = [(v_left, ally_bottom, link_thick, max(1, v_top - ally_bottom)),
            (v_left, v_top - link_thick, link_run, link_thick)]

    render(plate, list(zip(slots, zip(ally_kinds, ally_colors))),
           list(zip(vassal_slots, vassal_colors)), link).save(SHOTS / name)
    return frame_line(plate, len(ally_kinds), block, slots, anchor, crown,
                      list(zip(ally_kinds, ally_colors)), vassal_tier, vassal_slots,
                      vassal_colors, OWN)


# 对照帧：只有牌身（0 格），没有盟友块、没有附庸档
img_solo = Image.new("RGB", (W, H), (90, 130, 70))
x0, y0, w0, h0 = SOLO
for i in range(x0, x0 + w0):
    for j in range(y0, y0 + h0):
        t = (i - x0) / float(w0)
        img_solo.putpixel((i, j), (int(40 + 30 * t), int(30 + 20 * t), int(60 + 40 * t)))
img_solo.save(SHOTS / "01-solo-on.png")

# 城主格（有玩家皮肤）+ 1 个 AI 盟友纹章格 = 2 格 → 1 行
line_a = build(PLATE_A, 1, 2, ["领", "纹"], [0, ALLY], [VASSAL], "03-ally-on.png", "m2")
(SHOTS / "03-ally-dup.png").write_bytes((SHOTS / "03-ally-on.png").read_bytes())
rc_a = run("01-solo", "03-ally", solo_line(SOLO), line_a, "diagA.tsv", "2", "m2")
print("SELFTEST_A_M2_VASSAL1 rc=%d verdict=%s" % (rc_a, "GREEN" if rc_a == 0 else "RED"))
assert rc_a == 0, "m=2（城主 + AI 盟友）+ 1 附庸那块牌必须全绿"

# ---------------------------------------------------------------- 场景 B：盟友块 m=4 + 2 附庸
PLATE_B = (700, 300, 200, 25)
line_b = build(PLATE_B, 2, 2, ["领", "友", "纹", "纹"], [0, 0, ALLY, ALLY2],
               [VASSAL, VASSAL2], "04-ally-on.png", "m4")
(SHOTS / "04-ally-dup.png").write_bytes((SHOTS / "04-ally-on.png").read_bytes())
rc_b = run("01-solo", "04-ally", solo_line(SOLO), line_b, "diagB.tsv", "4", "m4")
print("SELFTEST_B_M4_VASSAL2 rc=%d verdict=%s" % (rc_b, "GREEN" if rc_b == 0 else "RED"))
assert rc_b == 0, "m=4（城主 + 3 盟友）+ 2 附庸那块牌必须全绿"

# ---------------------------------------------------------------- 场景 C：旧产物必须判红
old = ("worldbox 名牌诊断: 模式 透视，" + CAM + "，"
       "牌子 1 块 → 候选 1 块 → 本帧画 1 块（距离剔除 0 块）重叠避让：移动 0 块，丢弃 0 块"
       "；牌面 #0 城 700/300 200x25 首；"
       "淡化 近5格 远10格 最低0.25，本帧最虚 1.00，本帧最近 30格 本帧最远 200格，"
       "首都牌面 #0 700,300 200x25，盟友格 #0=1，盟友块 #0=1,1,27,27,27,24，"
       "盟友格位 #0=704,300,34，锚点头像 #0=704,300,23")
rc_c = run("01-solo", "03-ally", old.replace("盟友格 #0=1", "盟友格 #0=0"), old,
           "diag-old.tsv", "1", "old")
print("SELFTEST_C_OLD rc=%d verdict=%s" % (rc_c, "GREEN" if rc_c == 0 else "RED"))
assert rc_c != 0, "旧产物（v3 口径：没有「附庸档」读数 / 起点 24 / 边长 27）必须判红"
# ---------------------------------------------------------------- 场景 D：格心叠了图标必须判红
# 「格内纯王国色、无图标」这条必须真有牙齿：把场景 A 的帧复制一份，在纹章格和附庸格的格心
# 抹一块 5×5 杂色（就是当年那个小房子图标的占位），其余一个字不动 —— 必须判红。
def blot_center(img, color, patch=5):
    """在 color 铺满的那片格子里、格心抹一块 patch×patch 的杂色像素。"""
    pts = [(i, j) for j in range(img.height) for i in range(img.width)
           if img.getpixel((i, j)) == color]
    assert pts, "帧里没有 %s 铺的格子" % (color,)
    cx = (min(p[0] for p in pts) + max(p[0] for p in pts)) // 2
    cy = (min(p[1] for p in pts) + max(p[1] for p in pts)) // 2
    half = patch // 2
    for j in range(cy - half, cy - half + patch):
        for i in range(cx - half, cx - half + patch):
            img.putpixel((i, j), (255, 255, 255) if (i + j) % 2 else (10, 10, 10))


img_icon = Image.open(SHOTS / "03-ally-on.png").convert("RGB")
blot_center(img_icon, rgb(ALLY))    # AI 盟友的纹章格
blot_center(img_icon, rgb(VASSAL))  # 附庸格
img_icon.save(SHOTS / "03-ally-icon-on.png")
(SHOTS / "03-ally-icon-dup.png").write_bytes((SHOTS / "03-ally-icon-on.png").read_bytes())
rc_d = run("01-solo", "03-ally-icon", solo_line(SOLO), line_a, "diagD.tsv", "2", "m2-icon")
print("SELFTEST_D_ICON rc=%d verdict=%s" % (rc_d, "GREEN" if rc_d == 0 else "RED"))
assert rc_d != 0, "格心叠了图标（纹章格 / 附庸格里多了杂色像素）必须判红"



print("SELFTEST_V5_ALL OK")
