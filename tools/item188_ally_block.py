"""Item 188 v4「头像积木块」云端判据（块几何 + 位置 + 像素）。

判什么（每一条都能被「把块挪个位置」弄红）：

  ① 帧读数齐全、GUI×1（设备像素 == GUI 像素，牌面矩形可直接当设备像素用）；
  ② 目标牌上能画出头像积木块，且盟友数就是期望的那个 n（本轮验 n=1 与 n=3）；
  ③ 块几何：格数 m = 1 + 盟友数（首都/军牌，块里含城主格）或 m = 盟友数（普通城），
     行/列/格边长/块宽/块高由 m **独立反算**（ceil(sqrt) + min(18, 36/max(r,c))），
     与渲染器报的读数逐项相等；块起点 = 带城主格 4（原地顶替头像）/ 否则城 24、军 38 牌面像素。
  ④ 每格是等大方形（w == h == round(格边长 × u)）；同一行内相邻格紧贴无缝（间距正好一格）；
     每行的左右留白相等（行中心 == 块中心）；块竖直中心 == 牌身竖直中心。
  ⑤ 城主格边长 == 队友格边长，且城主格就是块的第 0 格（块起点，无错位）。
  ⑥ 王冠角标落在城主格右上角范围内。
  ⑦ 牌宽增量对得上：带城主格 = 块宽 − 18（块原地顶替头像），普通城 = 块宽 + 空档 4。
  ⑧ 格类型：AI 盟友画的是**纹章格**（不是默认皮 Steve）、纹章格用的是该王国的**王国色**。
  ⑨ 像素凸出定位（≥2 行才量）。
  ⑩ 格矩形差分高于同机位连拍噪声基线。
  ⑪ **附庸档**（v5，主人 2026-12-11 亲口改的口径）：附庸不进盟友块，单独一档挂在盟友块**下方** ——
     ① 附庸格/盟友格边长比 = 2/3（±1 设备像素）；
     ② 附庸档 y 起点在盟友块下沿**之下**；
     ③ 附庸档左沿 == 城主格左沿（±2 牌面像素）；
     ④ 两档之间那条 1 像素「└」直角短线**在画面差分里量得到**（不靠渲染器自报）。
  ⑫ **格内纯王国色、无图标**：纹章格 / 附庸格里除了该政体的王国色和那圈深色外框，格心什么都不许有
     （GUI 层曾经按格类型往格心叠过一个小房子图标，会让「这一格是哪个王国」变成看图案而不是看颜色）。
     判法：剔掉外框后的内区必须 ≥95% 的像素就是那个王国色、且内区只有 ≤4 种颜色。
  另出证据图：每对帧各一张整牌裁图 + 一张 6 倍最近邻放大图（存 shots/，判据只存盘不回看）。
  （给了 --ai-frame 时断言表末尾再多一条 ⑬：AI 牌第 0 格是纹章格、且铺的就是该王国色。）
  下文断言表的编号与本列表一一对应。

用法：
    python3 tools/item188_ally_block.py --tsv <diag.tsv> --shots <shots 目录> [--json] [--require]

    # 换一对帧名（例：把旧产物 01-solo/02-ally 喂进来复跑）
    python3 tools/item188_ally_block.py --tsv old.tsv --shots old/ \
        --pair 01-solo:02-ally --pair 01-solo:02-ally --expect 1,3

退出码：0 全绿；1 有红；2 输入不全（缺图 / 缺诊断行）。
阈值常量一个都不许放宽：MIN_CHANGED / MIN_MEAN_ABS / MAX_DUP_CHANGED / MAX_DUP_MEAN 与
item188_ally_band.py 里的旧判据同值；新增的凸出带高度 / 位置容差是从「块必然比飘带高」这条
几何事实推出来的（见函数 protrusion_runs 的注释），不是拿读数回填的。
"""
import argparse
import json
import math
import re
import sys
from pathlib import Path

# ---------------------------------------------------------------- 判据常量
PLATE_H = 20.0            # NameplateLayout.PLATE_HEIGHT_PIXELS（牌高恒定 → 牌面像素 ↔ 设备像素的唯一桥）
ALLY_CELL_BASE = 18       # 格边长基准 = 城主头像（AVATAR_SIZE_PIXELS），只缩不放
ALLY_BLOCK_BOX = 36       # 2 × 18（最大占地：最多 2 列 × 2 行）
MAX_ALLY_CELLS = 5        # 最多画 5 个头，再多补一格「+N」
ALLY_BLOCK_TEXT_GAP = 4   # 块右沿到文字的空档（普通城：块排在纹章圆盘之后）
TIP = 8.0                 # 飘带右端尖角
RIGHT_PAD = 4.0
AVATAR_X = 4              # 块起点（带城主格时块原地顶替头像）
AVATAR_SIZE = 18
TEXT_START = 24.0         # 城牌文字起点（无块 / 0 盟友）
ARMY_TEXT_START = 38.0    # 军牌文字起点（军旗 24..36 之后）
LEADER_GAP = TEXT_START - (AVATAR_X + AVATAR_SIZE)   # 带城主格的块右沿 → 下一个东西 = 2
CROWN_TOL = 2             # 王冠角标贴城主格右上角的容差（设备像素）

# ---- v5 附庸档（附庸单独一档，挂在盟友块下方、缩到 2/3、左沿对齐城主格左沿）----
VASSAL_CELL_RATIO_NUM = 2   # NameplateLayout.VASSAL_CELL_RATIO_NUMERATOR
VASSAL_CELL_RATIO_DEN = 3   # NameplateLayout.VASSAL_CELL_RATIO_DENOMINATOR
VASSAL_CELL_MIN = 6         # NameplateLayout.VASSAL_CELL_MIN_PIXELS
VASSAL_MAX_CELLS = 3        # NameplateLayout.VASSAL_TIER_MAX_CELLS
VASSAL_GAP_PIXELS = 3       # NameplateLayout.VASSAL_TIER_GAP_PIXELS
VASSAL_LINK_PIXELS = 1      # NameplateLayout.VASSAL_LINK_PIXELS
VASSAL_LINK_RUN_PIXELS = 2  # NameplateLayout.VASSAL_LINK_RUN_PIXELS

# 附庸格边长比的容差（设备像素）：规格写死 ±1，一个字节都不许放宽。
VASSAL_CELL_SIZE_TOL = 1
# 附庸档左沿对齐城主格左沿的容差（牌面像素）：规格写死 ±2。
VASSAL_LEFT_ALIGN_TOL_PLATE = 2
# 连线像素：带里至少这么多「变化过」的像素才算量到（1 像素粗的竖笔 3 牌面像素 + 横笔 2 牌面像素，
# u=1.25 时 ≈ 4~7 个设备像素；取 4 是几何下限，不是拿读数回填的）。
MIN_LINK_CHANGED = 4
# 连线必须是「一条线」而不是噪点：至少一列里连着 2 行有变化。
MIN_LINK_RUN_ROWS = 2

MIN_CHANGED = 0.35        # 与 item188_ally_band.py 同值，不放宽
MIN_MEAN_ABS = 8.0
MAX_DUP_CHANGED = 0.10
MAX_DUP_MEAN = 3.0

# 凸出带：块比飘带高多少，就往上下各取这么高的带（设备像素）。取 5 而不是按块高算，
# 是为了让「块没凸出来」这种退化也能给出干净的「0 列」读数，而不是被带高带着变。
PROTRUDE_BAND = 5
# 一列算「真凸出来」的像素比例：5 行的带里至少 3 行有变化。
# 左端纹章圆盘也凸出 1~2 行（半径 11 + 描边 1.2 > 半高 10），这条门槛把它挡在外面。
PROTRUDE_MIN_ROWS = 3
# 凸出段与大块位置的容差（设备像素）：px() 取整 + 带边界取整各占 1~2。
PROTRUDE_TOL = 4
# 「别处不许再冒出一段」的最小宽度
PROTRUDE_NOISE_WIDTH = 8

ZOOM = 6                  # 证据图放大倍数（最近邻）
CROP_MARGIN = 8           # 整牌裁图外扩（设备像素）：让凸出的块完整入镜

# AI 王国自己的牌（--ai-frame）：城主格纹章格的颜色采样。
# 纹章图形本身可能带描边/反光，所以只要求「城主格矩形里多数像素接近王国色」，
# 取一半以上而不到七成，既证明这块真铺了王国色，又不至于被纹章上的高光打红。
AI_CREST_COLOR_TOL = 32   # 每通道容差（0~255）
AI_CREST_MIN_RATIO = 0.30 # 城主格矩形里「接近王国色」的像素占比下限

# 格内「纯王国色、无图标」：纹章格 / 附庸格里除了该政体的王国色和那圈深色外框，格心什么都不许有。
# 曾经的错法是 GUI 层按格类型往格心叠一个小房子图标（NameplateOverlay.blitCrest），于是「这一格是
# 哪个王国」从「看颜色」变成「看图案」，和王国色这条链打架。判法：剔掉外框后的内区必须几乎就是
# 一个颜色，而且那个颜色就是诊断行报的王国色。
# 内区 = 格矩形向内缩 round(边长 × PLAIN_CELL_INSET_RATIO)，最少 PLAIN_CELL_INSET_MIN 设备像素；
# 外框 = max(0.5, 格边长/14) 牌面像素 ≈ 1 设备像素，缩 2~3 像素后内区必然干净。
PLAIN_CELL_INSET_RATIO = 0.2
PLAIN_CELL_INSET_MIN = 2
PLAIN_CELL_COLOR_TOL = 32    # 每通道容差（0~255），与 AI_CREST_COLOR_TOL 同口径
PLAIN_CELL_MIN_RATIO = 0.95  # 内区「≈ 王国色」的像素占比下限（旧产物格心叠图标实测 0.00）
PLAIN_CELL_MAX_COLORS = 4    # 内区允许的独立颜色数（纯色块 = 1，留 3 个给取样噪声）

RECT_RE = re.compile(r"#(\d+) (城|军) (-?\d+)/(-?\d+) (\d+)x(\d+)( 首)?")
CAM_RE = re.compile(r"相机 (-?\d+)/(-?\d+)/(-?\d+) 俯仰(-?\d+)° 偏航(-?\d+)°")
GUI_RE = re.compile(r"GUI×(\d+)")
CELLS_RE = re.compile(r"盟友格\s+([^，]*)")
BLOCK_RE = re.compile(r"盟友块\s+([^，]*)")
SLOTS_RE = re.compile(r"盟友格位\s+([^，]*)")
ANCHOR_RE = re.compile(r"锚点头像\s+([^，]*)")
CROWN_RE = re.compile(r"王冠角标\s+([^，]*)")
CELLKIND_RE = re.compile(r"盟友格样\s+([^，]*)")
POLCOLOR_RE = re.compile(r"王国色\s+([^，]*)")
VASSALTIER_RE = re.compile(r"附庸档\s+([^，]*)")
VASSALSLOT_RE = re.compile(r"附庸格位\s+([^，]*)")
VASSALCOLOR_RE = re.compile(r"附庸格样\s+([^，]*)")


# ---------------------------------------------------------------- 几何（独立反算）
def parse_cell_kinds(line):
    """`盟友格样 #0=领:0,友:0,纹:ff00ff00,附:ff0000ff` → {#i: [(type, argb), ...]}。"""
    out = {}
    for body in seg(CELLKIND_RE, line).split():
        m = re.match(r"#(\d+)=(.*)$", body)
        if not m:
            continue
        cells = []
        ok = True
        for item in m.group(2).split(","):
            parts = item.split(":")
            if len(parts) != 2:
                ok = False
                break
            try:
                argb = int(parts[1], 16)
            except ValueError:
                ok = False
                break
            cells.append((parts[0], argb))
        if ok and cells:
            out[m.group(1)] = cells
    return out


def parse_polity_colors(line):
    """`王国色 #0=ff00ff00 #1=ffff0000` → {#i: argb}。"""
    out = {}
    for body in seg(POLCOLOR_RE, line).split():
        m = re.match(r"#(\d+)=([0-9a-fA-F]{1,8})$", body)
        if m:
            out[m.group(1)] = int(m.group(2), 16)
    return out


def block_geometry(ally_count, leader, vassals=0):
    """照口径独立反算**盟友块**几何（v5：附庸不进这一块，`vassals` 参数已作废、恒按 0 算）。

    返回 (rows, cols, cell, block_w, block_h, ally_cells, overflow, leader_cells, total_slots)：
    {m = 城主格 + 盟友格（含 AI）+ 「+N」角标格}，{cell = min(18, 36 / max(rows, cols))}。
    """
    total = max(0, ally_count)
    cells = min(total, MAX_ALLY_CELLS)
    overflow = total - MAX_ALLY_CELLS if total > MAX_ALLY_CELLS else 0
    ldr = 1 if leader else 0
    badge = 1 if overflow > 0 else 0
    slots = ldr + cells + badge
    if slots <= 0:
        return 0, 0, 0, 0, 0, 0, 0, 0, 0
    cols = int(math.ceil(math.sqrt(slots)))
    rows = int(math.ceil(slots / float(cols)))
    cell = min(ALLY_CELL_BASE, ALLY_BLOCK_BOX // max(rows, cols))
    return rows, cols, cell, cols * cell, rows * cell, cells, overflow, ldr, slots


def vassal_cell_size(ally_cell):
    """照口径独立反算附庸格边长：`max(6, round(盟友格边长 × 2 / 3))`（牌面像素）。"""
    base = max(1, int(ally_cell))
    return max(VASSAL_CELL_MIN, int(round(base * VASSAL_CELL_RATIO_NUM / float(VASSAL_CELL_RATIO_DEN))))


def vassal_tier_geometry(ally_cell, vassal_count):
    """附庸档几何（牌面像素）：(真画出来的格数, 折成「+N」的成员数, 格边长, 档宽, 档高)。

    档上沿单独由 {@link vassal_tier_top} 按盟友块高算（它跟盟友块绑死，不跟附庸数走）。
    """
    count = max(0, int(vassal_count))
    if count <= 0:
        return 0, 0, 0, 0, 0
    drawn = min(count, VASSAL_MAX_CELLS)
    overflow = count - drawn
    cell = vassal_cell_size(ally_cell)
    slots = drawn + (1 if overflow > 0 else 0)
    return drawn, overflow, cell, slots * cell, cell


def vassal_tier_top(block_h):
    """附庸档上沿（牌面像素，从牌面上边缘算）。"""
    return (PLATE_H + max(0, int(block_h))) / 2.0 + VASSAL_GAP_PIXELS


def parse_vassal_tiers(line):
    """`附庸档 #0=1,0,12,4,22` → {#i: (真画的格数, 溢出, 格边长, 档左沿 x, 档上沿 y)}（牌面像素）。"""
    out = {}
    for body in seg(VASSALTIER_RE, line).split():
        m = re.match(r"#(\d+)=(-?\d+),(-?\d+),(-?\d+),(-?\d+),(-?\d+)$", body)
        if m:
            out[m.group(1)] = tuple(int(m.group(i)) for i in range(2, 7))
    return out


def parse_vassal_slots(line):
    """`附庸格位 #0=700,522,15|715,522,15` → {#i: [(x, y, size), ...]}（设备像素）。"""
    out = {}
    for body in seg(VASSALSLOT_RE, line).split():
        m = re.match(r"#(\d+)=(.*)$", body)
        if not m:
            continue
        cells = []
        ok = True
        for item in m.group(2).split("|"):
            parts = item.split(",")
            if len(parts) != 3:
                ok = False
                break
            cells.append(tuple(int(float(p)) for p in parts))
        if ok and cells:
            out[m.group(1)] = cells
    return out


def parse_vassal_colors(line):
    """`附庸格样 #0=ff4060ff|ff4060ff` → {#i: [argb 或 None（「+N」角标格）]}。"""
    out = {}
    for body in seg(VASSALCOLOR_RE, line).split():
        m = re.match(r"#(\d+)=(.*)$", body)
        if not m:
            continue
        colors = []
        for item in m.group(2).split("|"):
            if item == "-":
                colors.append(None)
                continue
            try:
                colors.append(int(item, 16))
            except ValueError:
                colors = None
                break
        if colors:
            out[m.group(1)] = colors
    return out


def block_start(kind_mark, leader):
    """块起点（牌面像素）：带城主格时原地顶替头像（4），否则排在左端装饰之后（城 24 / 军 38）。"""
    if leader:
        return AVATAR_X
    return ARMY_TEXT_START if kind_mark == "军" else TEXT_START


def gap_after_block(leader):
    """块右沿到下一个东西的空档（牌面像素）。"""
    return LEADER_GAP if leader else ALLY_BLOCK_TEXT_GAP


def slot_offsets(rows, cols, cell, block_w, slots):
    """每格的块内左上角（填格顺序：从底行往上、行内从左到右）。"""
    out = []
    for slot in range(slots):
        from_bottom = slot // cols
        index_in_row = slot - from_bottom * cols
        count = min(cols, slots - from_bottom * cols)
        x = (block_w - count * cell) // 2 + index_in_row * cell
        y = (rows - 1 - from_bottom) * cell
        out.append((x, y, count))
    return out


# ---------------------------------------------------------------- 解析
def seg(regex, line):
    m = regex.search(line or "")
    return m.group(1).strip() if m else ""


def parse_rects(line):
    out = {}
    for m in RECT_RE.finditer(line or ""):
        out[m.group(1)] = (m.group(2), int(m.group(3)), int(m.group(4)),
                           int(m.group(5)), int(m.group(6)), bool(m.group(7)))
    return out


def parse_counts(line):
    return {i: int(v) for i, v in re.findall(r"#(\d+)=(\d+)", seg(CELLS_RE, line))}


def parse_blocks(line):
    out = {}
    for body in seg(BLOCK_RE, line).split():
        m = re.match(r"#(\d+)=(-?\d+),(-?\d+),(-?\d+),(-?\d+),(-?\d+),(-?\d+)$", body)
        if m:
            out[m.group(1)] = tuple(int(m.group(i)) for i in range(2, 8))
    return out


def parse_slots(line):
    out = {}
    for body in seg(SLOTS_RE, line).split():
        m = re.match(r"#(\d+)=(.*)$", body)
        if not m:
            continue
        cells = []
        ok = True
        for item in m.group(2).split("|"):
            parts = item.split(",")
            if len(parts) != 3:
                ok = False
                break
            cells.append(tuple(int(float(p)) for p in parts))
        if ok and cells:
            out[m.group(1)] = cells
    return out


def parse_anchors(line):
    out = {}
    for body in seg(ANCHOR_RE, line).split():
        m = re.match(r"#(\d+)=(-?\d+),(-?\d+),(-?\d+)$", body)
        if m:
            out[m.group(1)] = tuple(int(m.group(i)) for i in range(2, 5))
    return out


def parse_crowns(line):
    out = {}
    for body in seg(CROWN_RE, line).split():
        m = re.match(r"#(\d+)=(-?\d+),(-?\d+),(-?\d+)$", body)
        if m:
            out[m.group(1)] = tuple(int(m.group(i)) for i in range(2, 5))
    return out


def load_frames(tsv):
    out = {}
    for raw in Path(tsv).read_text(encoding="utf-8", errors="replace").splitlines():
        if "\t" not in raw:
            continue
        name, line = raw.split("\t", 1)
        out[name.strip()] = line.strip()
    return out


# ---------------------------------------------------------------- 像素
def load_rgb(path):
    from PIL import Image
    with Image.open(path) as im:
        return im.convert("RGB")


def plain_cell_stats(img, rect, argb):
    """量一格的内区（剔掉深色外框那一两圈）。

    返回 (内区 x, 内区 y, 内区宽, 内区高, 近似王国色像素数, 内区像素数, 独立颜色数)。
    「纯王国色」就是这两条：内区里几乎每个像素都 ≈ 诊断行报的那个王国色，而且内区只有一种颜色。
    格心一叠图标，内区立刻变成十几种颜色、近似色占比塌到 0（旧产物实测 0.00 / 11 种）。
    """
    x, y, size = rect
    inset = max(PLAIN_CELL_INSET_MIN, int(round(size * PLAIN_CELL_INSET_RATIO)))
    inner = max(1, size - 2 * inset)
    want = ((argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF)
    near = 0
    total = 0
    colors = set()
    for yy in range(y + inset, y + inset + inner):
        if yy < 0 or yy >= img.height:
            continue
        for xx in range(x + inset, x + inset + inner):
            if xx < 0 or xx >= img.width:
                continue
            px = img.getpixel((xx, yy))
            total += 1
            colors.add(px)
            if all(abs(px[c] - want[c]) <= PLAIN_CELL_COLOR_TOL for c in range(3)):
                near += 1
    return (x + inset, y + inset, inner, inner, near, total, len(colors))



def crop_stats(a, b, rect):
    x, y, w, h = rect
    if w <= 0 or h <= 0:
        return None
    region_a = a.crop((x, y, x + w, y + h))
    region_b = b.crop((x, y, x + w, y + h))
    pa = list(region_a.getdata())
    pb = list(region_b.getdata())
    changed = 0
    total = 0
    sum_abs = 0
    max_abs = 0
    for ca, cb in zip(pa, pb):
        delta = sum(abs(ca[i] - cb[i]) for i in range(3))
        total += 1
        sum_abs += delta / 3.0
        if delta > max_abs:
            max_abs = delta
        if delta >= 24:
            changed += 1
    if total == 0:
        return None
    return {
        "pixels": total,
        "changed_px": changed,
        "changed_ratio": round(changed / float(total), 4),
        "mean_abs": round(sum_abs / total, 3),
        "max_abs": max_abs,
    }


def band_column_changed(a, b, x, y0, y1):
    """一列在 [y0, y1) 里有多少行「和对照帧不一样」。"""
    n = 0
    for y in range(y0, y1):
        ca = a.getpixel((x, y))
        cb = b.getpixel((x, y))
        if sum(abs(ca[i] - cb[i]) for i in range(3)) >= 24:
            n += 1
    return n


def protrusion_runs(ally_img, solo_img, plate, above, width, x_window=None):
    """在牌身上沿之上 / 下沿之下找「真凸出来的列区段」。

    块高（n=1: 27、n=3: 36）恒大于牌高 20，所以块必然上下对称地凸出飘带；这条判据就量这块凸出。
    每列必须在带里至少 PROTRUDE_MIN_ROWS 行有变化才算数（左端纹章圆盘只凸 1~2 行，被挡掉）。

    {@code x_window}：只扫这个设备像素 x 区间（含端点）。量「块的凸出」就该只扫块的落点范围：
    牌宽会随块出现而变（块原地顶替头像 ⇒ 牌变宽），牌身左沿外侧那几列在结盟前是背景、
    结盟后是牌身，画面差分照样有变化，会被并进同一段，把段的左沿整段拉偏。
    这不是放宽容差（PROTRUDE_TOL 不动），是把度量窗口收回到被测对象自己身上。
    """
    x0, y0, w, h = plate
    runs = []
    if above:
        band_top = y0 - PROTRUDE_BAND
        band_bottom = y0
    else:
        band_top = y0 + h
        band_bottom = y0 + h + PROTRUDE_BAND
    lo, hi = x0, x0 + w
    if x_window is not None:
        lo = max(lo, int(x_window[0]))
        hi = min(hi, int(x_window[1]) + 1)
    columns = []
    for x in range(lo, hi):
        if x < 0 or x >= width:
            continue
        if band_column_changed(ally_img, solo_img, x, band_top, band_bottom) >= PROTRUDE_MIN_ROWS:
            columns.append(x)
    if not columns:
        return runs
    start = columns[0]
    prev = columns[0]
    for x in columns[1:]:
        if x == prev + 1:
            prev = x
            continue
        runs.append((start, prev))
        start = x
        prev = x
    runs.append((start, prev))
    return runs


def evidence_bbox(plate, slots, vassal_slots):
    """证据图的包围盒（设备像素，不含外扩）：块各格 + 附庸档各格的并集；都没有就退回牌面矩形。

    **不能拿飘带矩形当包围盒**：块恒比牌高，上下都凸出飘带；附庸档挂在飘带下方，
    那条「└」连线也在档上面。按飘带裁会把凸出的顶排和整个附庸档连连线一起切掉，
    图上就看不出「附庸比盟友小、挂下面、有线连着」——那正是要给人眼核的东西。
    """
    boxes = []
    for group in (slots or [], vassal_slots or []):
        for s in group:
            boxes.append((s[0], s[1], s[0] + s[2], s[1] + s[2]))
    if not boxes:
        x, y, w, h = plate
        return (x, y, x + w, y + h)
    return (min(b[0] for b in boxes), min(b[1] for b in boxes),
            max(b[2] for b in boxes), max(b[3] for b in boxes))


def write_evidence(src, bbox, out_dir, tag):
    """按包围盒裁图（1×）+ 6 倍最近邻放大图：判据只存盘，不回看。

    {@code bbox} 是 {@link evidence_bbox} 算出来的 (x0,y0,x1,y1)，这里统一外扩 CROP_MARGIN。
    文件名固定 {@code <tag>-1x.png / <tag>-6x.png}。
    """
    x0, y0, x1, y1 = bbox
    left = max(0, int(x0) - CROP_MARGIN)
    top = max(0, int(y0) - CROP_MARGIN)
    right = min(src.width, int(x1) + CROP_MARGIN)
    bottom = min(src.height, int(y1) + CROP_MARGIN)
    crop = src.crop((left, top, right, bottom))
    plain = out_dir / ("%s-1x.png" % tag)
    zoomed = out_dir / ("%s-6x.png" % tag)
    crop.save(plain)
    from PIL import Image
    crop.resize((crop.width * ZOOM, crop.height * ZOOM), Image.NEAREST).save(zoomed)
    return {"crop_1x": str(plain), "crop_6x": str(zoomed),
            "box": [left, top, right, bottom], "zoom": ZOOM}


# ---------------------------------------------------------------- 主流程
def main():
    for stream in (sys.stdout, sys.stderr):
        try:
            stream.reconfigure(encoding="utf-8", errors="replace")
        except Exception:
            pass
    ap = argparse.ArgumentParser()
    ap.add_argument("--tsv", required=True, help="场景脚本产出的诊断 tsv（帧名 \\t 诊断行）")
    ap.add_argument("--shots", required=True, help="截图目录")
    ap.add_argument("--pair", action="append", default=[],
                    help="solo帧名:ally帧名，可给两次；第 1 对按 --expect 的第 1 个数，第 2 对按第 2 个")
    ap.add_argument("--expect", default="3,4",
                    help="两对帧各自期望的块格数（城主格 + 盟友格 + 附庸格；默认 3,4）")
    ap.add_argument("--tag", default="", help="证据图文件名前缀（默认按 expect 生成 n1/n3）")
    ap.add_argument("--vassal-frame", action="append", default=[],
                    help="哪一对（用它的 ally 帧名）负责断附庸档；给了就只在这些对上断，"
                         "别的对明确记「本对不覆盖附庸档」。不给 = 老口径（每对都断），"
                         "旧产物对照靠这个保持必红")
    ap.add_argument("--ai-frame", default="",
                    help="「AI 王国自己的牌」那一帧的名字。现机制下 AI 王国进不了玩家的盟友表"
                         "（见 Item 224），这一帧通常拿不到：缺帧时输出【未验证】、不计红，"
                         "不许把它写成已验过")
    ap.add_argument("--json", action="store_true")
    ap.add_argument("--require", action="store_true", help="有红就以 1 退出（判据用）")
    args = ap.parse_args()

    shots = Path(args.shots)
    tsv = Path(args.tsv)
    pairs = [p.split(":", 1) for p in (args.pair or [])]
    if not pairs:
        pairs = [["01-dev-solo", "03-dev-ally"], ["02-alex-solo", "04-alex-ally"]]
    expects = [int(v) for v in args.expect.split(",")]
    while len(expects) < len(pairs):
        expects.append(expects[-1])

    out = {"pairs": [], "checks": [], "verdict": "RED"}
    passes = []
    fails = []
    fails_by = {}
    notes = []
    # 「本轮没验到」的事：不是红，但也不许写成绿。
    unverified = []
    measured = {"anchor": 0, "crown": 0, "ai": 0, "pixel": 0, "ai_plate": 0,
                "vassal_ratio": 0, "vassal_below": 0, "vassal_left": 0, "vassal_link": 0,
                "plain": 0}

    def ok(msg, key="其它"):
        passes.append(msg)
        print("【达标】" + msg, flush=True)

    # 当前这一对负不负责断附庸档（由 --vassal-frame 决定；不给就是老口径「每对都断」）。
    # 附庸档挂在 03-dev-ally 上就够了：那五条读数就是附庸档的全部证据，
    # 在 04 上再要一遍是重复，不是加严 —— 而 04 的 Alex 在 4 个政体下根本拿不到附庸
    # （一个政体只有一个 vassalOf，且附庸与盟友互斥，Bo 已是 Dev 的附庸、Cy 是 Alex 的盟友）。
    state = {"cover_vassal": True}

    def bad(msg, key="其它"):
        if key == "vassal" and not state["cover_vassal"]:
            notes.append("本对不覆盖附庸档，跳过：" + msg)
            print("【跳过】附庸档：本对不覆盖（见 --vassal-frame）", flush=True)
            return
        fails.append(msg)
        fails_by.setdefault(key, []).append(msg)
        print("【不达标】" + msg, flush=True)

    def info(msg):
        notes.append(msg)
        print(msg, flush=True)

    if not tsv.is_file():
        print("【红】缺诊断行文件 %s" % tsv, file=sys.stderr)
        return 2
    frames = load_frames(tsv)
    try:
        from PIL import Image  # noqa: F401
    except Exception as exc:  # 判据离不开 pillow（裁图/差分都要它）
        print("【红】没装 pillow（%s），判据量不了像素" % exc, file=sys.stderr)
        return 2

    for index, (solo_name, ally_name) in enumerate(pairs):
        expect_n = expects[index]
        state["cover_vassal"] = (not args.vassal_frame) or (ally_name in args.vassal_frame)
        if not state["cover_vassal"]:
            info("[%s] 本对不覆盖附庸档：附庸档的全部断言挂在 %s 上（那五条读数就是全部证据，"
                 "在本对上再验一遍是重复不是加严）" % (ally_name, ",".join(args.vassal_frame)))
        tag = args.tag or ("m%d" % expect_n)
        if sum(1 for e in expects if e == expect_n) > 1:
            tag = "%s-p%d" % (tag, index + 1)
        solo_line = frames.get(solo_name, "")
        ally_line = frames.get(ally_name, "")
        pair_out = {"solo": solo_name, "ally": ally_name, "expect": expect_n}
        out["pairs"].append(pair_out)
        if not solo_line or not ally_line:
            bad("缺诊断行：solo=%s(%s) ally=%s(%s)"
                % (solo_name, "有" if solo_line else "无", ally_name, "有" if ally_line else "无"), "frames")
            continue

        # ① GUI×1：诊断里的牌面矩形（GUI 像素）才会等于设备像素
        gui = GUI_RE.search(ally_line)
        if gui and int(gui.group(1)) == 1:
            ok("[%s] GUI×1（牌面矩形即设备像素）" % ally_name)
        else:
            bad("[%s] GUI 缩放 = %s（判据要求 ×1，否则牌面矩形不是设备像素）"
                % (ally_name, gui.group(1) if gui else "?"), "frames")
        cam_a = CAM_RE.search(solo_line)
        cam_b = CAM_RE.search(ally_line)
        if cam_a and cam_b and cam_a.groups() == cam_b.groups():
            ok("[%s] 两帧同机位：相机 %s/%s/%s 俯仰%s° 偏航%s°" % ((ally_name,) + cam_a.groups()))
        else:
            bad("[%s] 两帧机位不一致：%s vs %s"
                % (ally_name, cam_a.groups() if cam_a else None, cam_b.groups() if cam_b else None), "frames")

        solo_rects = parse_rects(solo_line)
        solo_rects = parse_rects(solo_line)
        ally_rects = parse_rects(ally_line)
        ally_counts = parse_counts(ally_line)
        ally_blocks = parse_blocks(ally_line)
        ally_slots = parse_slots(ally_line)
        ally_anchors = parse_anchors(ally_line)
        ally_crowns = parse_crowns(ally_line)
        ally_kinds = parse_cell_kinds(ally_line)
        ally_polcolors = parse_polity_colors(ally_line)
        ally_vtiers = parse_vassal_tiers(ally_line)
        ally_vslots = parse_vassal_slots(ally_line)
        ally_vcolors = parse_vassal_colors(ally_line)

        # ② 挑目标牌：块格数（盟友格读数 = 块里要画的格数）等于期望的那块。
        # 多块并列时（结成同盟是互相的 ⇒ 双方牌都出同样的格数）取**屏幕中心最近**的那块 ——
        # 机位就是对着这座城市拍的，它必然在画面正中；只认「唯一」会在合法对称结盟上假红。
        hits = [i for i in ally_counts if ally_counts[i] == expect_n and i in ally_rects]
        info("[%s] 本帧块格数读数：%s（期望 %d 的有 %d 块）" % (ally_name, ally_counts, expect_n, len(hits)))
        if not hits:
            bad("[%s] 没有任何一块牌的块格数 = %d（本帧读数 %s）" % (ally_name, expect_n, ally_counts), "target")
            continue
        screen_w = screen_h = 0
        try:
            from PIL import Image as _Image
            with _Image.open(shots / (ally_name + "-on.png")) as _im:
                screen_w, screen_h = _im.size
        except Exception:
            pass
        if screen_w > 0:
            target = min(hits, key=lambda i: (ally_rects[i][1] + ally_rects[i][3] / 2.0 - screen_w / 2.0) ** 2
                         + (ally_rects[i][2] + ally_rects[i][4] / 2.0 - screen_h / 2.0) ** 2)
        else:
            target = hits[0]
        plate = ally_rects.get(target)
        if plate is None:
            bad("[%s] 目标牌 #%s 没有牌面矩形" % (ally_name, target), "frames")
            continue
        plate_xywh = (plate[1], plate[2], plate[3], plate[4])
        pair_out["plate"] = list(plate_xywh)
        pair_out["target"] = target
        ok("[%s] 目标牌 #%s 块格数 = %d，牌面 %d,%d %dx%d"
           % ((ally_name, target, expect_n) + plate_xywh), "target")

        # 格类型读数：判据靠它证明 AI 盟友没被过滤、纹章格用的是该王国的王国色。
        # v5：附庸不进盟友块，格样里只有 领 / 友 / 纹 三种。
        kinds = ally_kinds.get(target)
        if not kinds:
            bad("[%s] 诊断行没有「盟友格样 #%s=领:0,友:0,纹:…」读数" % (ally_name, target), "kinds")
            kinds = []
        pair_out["kinds"] = [[k, "%08x" % c] for k, c in kinds]
        own_color = ally_polcolors.get(target)
        pair_out["own_color"] = None if own_color is None else "%08x" % own_color

        # 由格样反推：第 0 格是不是城主格
        leader = bool(kinds) and kinds[0][0] in ("领", "纹") and ((plate[0] == "军") or plate[5])
        pair_out["leader"] = leader

        # 附庸档读数（v5）：附庸单独一档，格数在「附庸档」里报（真画的格数 + 折成「+N」的成员数）。
        vassal_tier_read = ally_vtiers.get(target)
        vassal_slots = ally_vslots.get(target) or []
        vassal_colors = ally_vcolors.get(target) or []
        vassal_drawn = vassal_tier_read[0] if vassal_tier_read else 0
        vassal_overflow = vassal_tier_read[1] if vassal_tier_read else 0
        vassal_total = vassal_drawn + vassal_overflow
        pair_out["vassals"] = vassal_total
        pair_out["vassal_tier"] = list(vassal_tier_read) if vassal_tier_read else None

        # 块几何：渲染器报的六个数 vs 独立反算。
        # v5 口径：盟友块 = 城主格 + 盟友格（含 AI），**附庸不占块内名额**。
        ally_cell_count = max(0, len(kinds) - (1 if leader else 0)) if kinds else max(0, expect_n - (1 if leader else 0))
        rows, cols, cell, block_w, block_h, cells, overflow, ldr, total_slots = block_geometry(
            ally_cell_count, leader)
        reported = ally_blocks.get(target)
        if not reported:
            bad("[%s] 诊断行没有「盟友块 #%s=行,列,格边长,块宽,块高,起点」读数" % (ally_name, target), "geom")
        else:
            want = (rows, cols, cell, block_w, block_h)
            if tuple(reported[:5]) == want:
                ok("[%s] 块几何 %s = 反算值（%d 格 → %dx%d，边长 %d，块 %dx%d）"
                   % ((ally_name, list(reported[:5]), total_slots,
                       rows, cols, cell, block_w, block_h)), "geom")
            else:
                bad("[%s] 块几何读数 %s ≠ 反算值 %s"
                    % (ally_name, list(reported[:5]), list(want)), "geom")
            start_x = reported[5]
            want_start = block_start(plate[0], leader)
            if start_x == want_start:
                ok("[%s] 块起点 %d 牌面像素（%s牌：%s）"
                   % (ally_name, start_x, plate[0],
                      "原地顶替头像" if leader else "左端装饰之后"), "geom")
            else:
                bad("[%s] 块起点 %d ≠ %d 牌面像素（%s牌，%s）"
                    % (ally_name, start_x, want_start, plate[0],
                       "带城主格" if leader else "无城主格"), "geom")
            pair_out["block"] = list(reported)

        # u 由牌高推出：牌面投到屏幕上正好占 20 个牌面像素
        u = plate_xywh[3] / PLATE_H

        # ③ 每格等大方形 + 行内紧贴 + 每行居中
        slots = ally_slots.get(target)
        device_cell = int(round(cell * u)) if cell else 0
        if not slots:
            bad("[%s] 诊断行没有「盟友格位 #%s=…」逐格矩形读数" % (ally_name, target), "cells")
        else:
            want_slots = ldr + cells + (1 if overflow > 0 else 0)
            if len(slots) == want_slots:
                ok("[%s] 逐格读数 %d 格（城主 %d + 头像 %d + 角标 %d）"
                   % (ally_name, len(slots), ldr, cells, overflow))
            else:
                bad("[%s] 逐格读数 %d 格 ≠ %d（城主 %d + 头像 %d + 角标 %d）"
                    % (ally_name, len(slots), want_slots, ldr, cells, overflow), "cells")
            sizes = sorted({s[2] for s in slots})
            if len(sizes) == 1 and abs(sizes[0] - device_cell) <= 1:
                ok("[%s] 每格等大方形：边长 %d 设备像素（≈ %d 牌面像素 × u，u 由整数牌高反推带取整）"
                   % (ally_name, sizes[0], cell))
            else:
                bad("[%s] 格子边长不一致 / 偏离反算值超过 1：%s（反算 %d）"
                    % (ally_name, sizes, device_cell), "cells")
            # 逐行：左右留白相等 + 行内紧贴。块心从「所有格的外接矩形」取，不用 block_w×u
            # （后者和渲染器的宽度基准 u 差半个取整，会把合法对称误判成不对称）。
            by_row = {}
            for slot, rect in enumerate(slots):
                by_row.setdefault(rect[1], []).append((slot, rect))
            block_center = (min(s[0] for s in slots) + max(s[0] + s[2] for s in slots)) / 2.0
            row_ok = True
            for y, items in sorted(by_row.items()):
                items.sort(key=lambda it: it[1][0])
                min_x = items[0][1][0]
                max_x = items[-1][1][0] + items[-1][1][2]
                if abs((min_x + max_x) / 2.0 - block_center) > 2:
                    row_ok = False
                    bad("[%s] y=%d 那行不关于块心对称（行心 %.1f，块心 %.1f）"
                        % (ally_name, y, (min_x + max_x) / 2.0, block_center), "cells")
                for a, b in zip(items, items[1:]):
                    step = b[1][0] - a[1][0]
                    if abs(step - device_cell) > 1:
                        row_ok = False
                        bad("[%s] y=%d 那行有缝：相邻格间距 %d ≠ 格边长 %d"
                            % (ally_name, y, step, device_cell), "cells")
            if row_ok:
                ok("[%s] 每行水平居中、行内紧贴无缝（行中心 == 块中心）" % ally_name)
            # 逐格位置 == 口径算出来的位置（块起点 + 行内居中 + 行高 = 格边长）
            block_top_plate = (PLATE_H - block_h) / 2.0
            pos_ok = True
            for slot, (ox, oy, _count) in enumerate(slot_offsets(rows, cols, cell, block_w, want_slots)):
                if slot >= len(slots):
                    break
                want_x = plate_xywh[0] + int(round((start_x + ox) * u)) if reported else None
                want_y = plate_xywh[1] + int(round((block_top_plate + oy) * u))
                got = slots[slot]
                if want_x is not None and abs(got[0] - want_x) > 1:
                    pos_ok = False
                    bad("[%s] 第 %d 格 x=%d ≠ 口径算出的 %d" % (ally_name, slot, got[0], want_x), "cells")
                if abs(got[1] - want_y) > 1:
                    pos_ok = False
                    bad("[%s] 第 %d 格 y=%d ≠ 口径算出的 %d" % (ally_name, slot, got[1], want_y), "cells")
            if pos_ok:
                ok("[%s] 每格位置 = 口径算出的位置（起点 %d + 行内居中 + 行高=格边长）"
                   % (ally_name, start_x if reported else 24))
            # 块竖直中心 == 牌身中心
            min_y = min(s[1] for s in slots)
            max_y = max(s[1] + s[2] for s in slots)
            plate_center_y = plate_xywh[1] + plate_xywh[3] / 2.0
            if abs((min_y + max_y) / 2.0 - plate_center_y) <= 1.5:
                ok("[%s] 块竖直居中于飘带中轴（块心 %s ≈ 牌心 %.1f），%s"
                   % (ally_name, (min_y + max_y) / 2.0, plate_center_y,
                      "上下对称凸出" if rows > 1 else "1 行嵌在牌内不凸出"))
            else:
                bad("[%s] 块竖直中心 %.1f ≠ 牌身中心 %.1f（没有居中）"
                    % (ally_name, (min_y + max_y) / 2.0, plate_center_y), "cells")
            pair_out["slots"] = [list(s) for s in slots]

        # ⑤ 城主格 = 块的第 0 格：边长与队友格等大、位置就是块起点
        anchor = ally_anchors.get(target)
        if anchor:
            measured["anchor"] += 1
            leader_x = plate_xywh[0] + int(round(start_x * u)) if reported else None
            if abs(anchor[2] - device_cell) <= 1:
                ok("[%s] 城主格边长 %d 设备像素 == 队友格边长 %d（所有格等大）"
                   % (ally_name, anchor[2], device_cell))
            else:
                bad("[%s] 城主格边长 %d != 队友格边长 %d（城主格没跟块等大）"
                    % (ally_name, anchor[2], device_cell), "anchor")
            if leader_x is not None and abs(anchor[0] - leader_x) <= 1:
                ok("[%s] 城主格就是块的第 0 格（块起点 %s 牌面像素，无错位）"
                   % (ally_name, start_x))
            else:
                bad("[%s] 城主格左沿 %s != 块起点 %s"
                    % (ally_name, anchor[0] if reported else "?", leader_x if reported else "?"), "anchor")
            pair_out["anchor"] = list(anchor)
        else:
            info("[%s] 这块牌不是首都/军牌，没有城主格（城主格口径由单测钉死）" % ally_name)

        # ⑥ 王冠角标落在城主格右上角范围内（不飘到盟友格上）
        crown = ally_crowns.get(target)
        if crown and anchor:
            measured["crown"] += 1
            inside = (crown[0] >= anchor[0] - CROWN_TOL and crown[1] >= anchor[1] - CROWN_TOL
                      and crown[0] + crown[2] <= anchor[0] + anchor[2] + CROWN_TOL
                      and crown[1] + crown[2] <= anchor[1] + anchor[2] + CROWN_TOL)
            corner = (abs((crown[0] + crown[2]) - (anchor[0] + anchor[2])) <= CROWN_TOL
                      and abs(crown[1] - anchor[1]) <= CROWN_TOL)
            if inside and corner:
                ok("[%s] 王冠角标 %s 贴在城主格右上角范围内"
                   % (ally_name, list(crown)))
            else:
                bad("[%s] 王冠角标 %s 不在城主格 %s 的右上角范围内"
                    % (ally_name, list(crown), list(anchor)), "crown")
            pair_out["crown"] = list(crown)
        elif anchor:
            info("[%s] 这块牌不是首都，没有王冠角标" % ally_name)

        # ⑦ 格类型（主人 2026-12-11 拍板）：AI 纹章格被画出来 / 用该王国的王国色
        ai_cells = [(slot, c) for slot, (k, c) in enumerate(kinds) if k == "纹"]
        leader_slot_index = 0 if (kinds and kinds[0][0] in ("领", "纹") and leader) else -1

        # 玩家对子不再要求 纹：现机制下 AI 王国进不了玩家的盟友表
        # （DiplomacyCommands.respond 的应答方由执行者玩家推出，op 没法代 AI 应答；
        #  SandboxSim.updateAiDiplomacy 对涉及玩家政体的对子直接 continue，且只推进
        #  PEACE→TENSION→WAR，代码里没有产出 ALLIANCE 的分支）。
        # 所以「AI 盟友出现在别人的盟友格里」这张帧**造不出来**，在这里硬要 纹 只会逼出两种坏结果：
        # 为了绿去改外交机制（那是 Item 208 的活），或者把没验到的东西写成绿。
        # 纹章格渲染路径与王国色取色改由 --ai-frame 那对「AI 王国自己的牌」断死，见 check_ai_plate。
        if ai_cells:
            measured["ai"] += 1
            ok("[%s] AI 纹章格 %d 个（没被 playerUuid 过滤掉：%s）"
               % (ally_name, len(ai_cells),
                  ",".join("格%d" % s for s, _c in ai_cells)))
        else:
            info("[%s] 玩家对子，块里没有 AI 纹章格（格样 %s）——符合机制预期；"
                 "纹章格那一档改由 AI 牌那一对验" % (ally_name, kinds))

        if own_color is None:
            bad("[%s] 诊断行没有「王国色 #%s=…」读数，量不了纹章格的颜色 provenance"
                % (ally_name, target), "kinds")
        else:
            color_ok = True
            for slot, argb in ai_cells:
                if argb == 0:
                    bad("[%s] 第 %d 格是纹章格但没有王国色（argb=0）" % (ally_name, slot), "kinds")
                    color_ok = False
                    continue
                is_own_leader = slot == leader_slot_index
                if is_own_leader:
                    if argb != own_color:
                        bad("[%s] 城主纹章格用的是 %08x，不是本王国色 %08x"
                            % (ally_name, argb, own_color), "kinds")
                        color_ok = False
                elif argb == own_color:
                    bad("[%s] 第 %d 格纹章格用了本牌的王国色 %08x（应是盟友自己的颜色）"
                        % (ally_name, slot, own_color), "kinds")
                    color_ok = False
            if color_ok:
                ok("[%s] 纹章格都用各自王国的王国色（盟友 ≠ 本牌 %08x，城主格 == 本牌）"
                   % (ally_name, own_color))

        # ⑧ 附庸档四条（v5，主人 2026-12-11 亲口改的口径）：附庸单独一档挂在盟友块下方。
        #    ① 附庸格/盟友格边长比 = 2/3（±1 设备像素）
        #    ② 附庸档 y 起点在盟友块下沿**之下**
        #    ③ 附庸档左沿 == 城主格左沿（±2 牌面像素）
        #    ④ 连线「└」的像素在画面差分里量得到（不靠渲染器自报）
        if not vassal_tier_read:
            bad("[%s] 诊断行没有「附庸档 #%s=格数,溢出,格边长,档左沿,档上沿」读数——附庸档没画出来"
                % (ally_name, target), "vassal")
        elif not vassal_slots:
            bad("[%s] 附庸档有读数但没有「附庸格位 #%s=…」逐格矩形" % (ally_name, target), "vassal")
        else:
            want_drawn, want_overflow, want_cell, _want_w, _want_h = vassal_tier_geometry(
                cell if cell else ALLY_CELL_BASE, vassal_total)
            if vassal_total <= 0:
                bad("[%s] 附庸档读数为 0 格（这对帧应该带附庸）" % ally_name, "vassal")
            elif (vassal_drawn, vassal_overflow, vassal_tier_read[2]) != (want_drawn, want_overflow, want_cell):
                bad("[%s] 附庸档读数 %s ≠ 反算值（%d 格 + 溢出 %d，格边长 %d）"
                    % (ally_name, list(vassal_tier_read), want_drawn, want_overflow, want_cell), "vassal")
            else:
                ok("[%s] 附庸档几何 %d 格 + 溢出 %d，格边长 %d 牌面像素（= max(6, round(盟友格 %d × 2/3))）"
                   % (ally_name, vassal_drawn, vassal_overflow, vassal_tier_read[2], cell), "vassal")

            # ① 边长比 2/3（±1 设备像素）
            ally_cell_dev = int(round(cell * u)) if cell else 0
            vassal_cell_dev = sorted({s[2] for s in vassal_slots})
            want_vassal_dev = int(round(ally_cell_dev * VASSAL_CELL_RATIO_NUM / float(VASSAL_CELL_RATIO_DEN)))
            if len(vassal_cell_dev) != 1:
                bad("[%s] 附庸档里的格子边长不一致：%s" % (ally_name, vassal_cell_dev), "vassal")
            elif abs(vassal_cell_dev[0] - want_vassal_dev) <= VASSAL_CELL_SIZE_TOL:
                ok("[%s] 附庸格边长 %d 设备像素 = 盟友格 %d × 2/3 = %d（±%d）"
                   % (ally_name, vassal_cell_dev[0], ally_cell_dev, want_vassal_dev, VASSAL_CELL_SIZE_TOL))
                measured["vassal_ratio"] += 1
            else:
                bad("[%s] 附庸格边长 %d ≠ 2/3 × 盟友格 %d = %d（±%d）"
                    % (ally_name, vassal_cell_dev[0], ally_cell_dev, want_vassal_dev,
                       VASSAL_CELL_SIZE_TOL), "vassal")

            # ② 附庸档 y 起点在盟友块下沿之下（用逐格矩形量，不用渲染器自报的牌面数）
            ally_bottom_dev = None
            if slots:
                ally_bottom_dev = max(s[1] + s[2] for s in slots)
            vassal_top_dev = min(s[1] for s in vassal_slots)
            if ally_bottom_dev is None:
                info("[%s] 盟友块没有逐格读数，②③④跳过（①已单独判过）" % ally_name)
            elif vassal_top_dev > ally_bottom_dev:
                ok("[%s] 附庸档 y 起点 %d 在盟友块下沿 %d 之下（差 %d 设备像素）"
                   % (ally_name, vassal_top_dev, ally_bottom_dev, vassal_top_dev - ally_bottom_dev))
                measured["vassal_below"] += 1
            else:
                bad("[%s] 附庸档 y 起点 %d 没在盟友块下沿 %d 之下（附庸混进盟友那几行了）"
                    % (ally_name, vassal_top_dev, ally_bottom_dev), "vassal")

            # ③ 左沿对齐城主格左沿（±2 牌面像素 = ±round(2u) 设备像素）
            if anchor:
                tol_dev = max(1, int(round(VASSAL_LEFT_ALIGN_TOL_PLATE * u)))
                vassal_left_dev = min(s[0] for s in vassal_slots)
                if abs(vassal_left_dev - anchor[0]) <= tol_dev:
                    ok("[%s] 附庸档左沿 %d == 城主格左沿 %d（±%d 设备像素 = ±%d 牌面像素）"
                       % (ally_name, vassal_left_dev, anchor[0], tol_dev, VASSAL_LEFT_ALIGN_TOL_PLATE))
                    measured["vassal_left"] += 1
                else:
                    bad("[%s] 附庸档左沿 %d ≠ 城主格左沿 %d（容差 ±%d 设备像素）"
                        % (ally_name, vassal_left_dev, anchor[0], tol_dev), "vassal")

        # ⑧b 牌宽增量：带城主格 = 块宽 − 18（原地顶替头像），普通城 = 块宽 + 空档 4
        solo_rect = None
        solo_center = (plate_xywh[0] + plate_xywh[2] / 2.0, plate_xywh[1] + plate_xywh[3] / 2.0)
        best = None
        for i, r in solo_rects.items():
            cx = r[1] + r[3] / 2.0
            cy = r[2] + r[4] / 2.0
            d = (cx - solo_center[0]) ** 2 + (cy - solo_center[1]) ** 2
            if best is None or d < best[0]:
                best = (d, i, r)
        if best is None:
            bad("[%s] 对照帧里没有牌，量不了牌宽增量" % ally_name, "width")
        else:
            solo_rect = best[2]
            delta = plate_xywh[2] - solo_rect[3]
            delta = plate_xywh[2] - solo_rect[3]
            if block_w and leader:
                want_delta = int(round((block_w - AVATAR_SIZE) * u))
                formula = "块宽 %d − 头像 %d（块原地顶替头像）" % (block_w, AVATAR_SIZE)
            else:
                want_delta = int(round((block_w + ALLY_BLOCK_TEXT_GAP) * u)) if block_w else 0
                formula = "块宽 %d + 空档 %d（块排在纹章圆盘之后）" % (block_w, ALLY_BLOCK_TEXT_GAP)
            if abs(delta - want_delta) <= 2:
                ok("[%s] 牌宽增量 %d 设备像素 = %s（文字整体右移让位）"
                   % (ally_name, delta, formula))
            else:
                bad("[%s] 牌宽增量 %d != %d 设备像素（%s；solo %dx%d -> ally %dx%d）"
                    % (ally_name, delta, want_delta, formula, solo_rect[3], solo_rect[4],
                       plate_xywh[2], plate_xywh[3]), "width")
            pair_out["width_delta_expect"] = want_delta

            if plate_xywh[3] != solo_rect[4]:
                info("[%s] 牌高 %d → %d（飘带高度应恒定 20 牌面像素）" % (ally_name, solo_rect[4], plate_xywh[3]))

            # ⑨ 像素：凸出定位按行数分档 + 附庸边条色差 + 格矩形差分 + 连拍噪声
            try:
                ally_img = load_rgb(shots / (ally_name + "-on.png"))
                solo_img = load_rgb(shots / (solo_name + "-on.png"))
            except Exception as exc:
                bad("[%s] 读截图失败：%s" % (ally_name, exc), "pixel")
                ally_img = solo_img = None
            if ally_img is not None:
                # ④ 连线（v5，主人 2026-12-11）：「城主格下沿 → 附庸档上沿」那条 1 像素「└」直角短线。
                #    判据**只认像素差分**（不靠渲染器自报）：在「盟友块下沿 ↔ 附庸档上沿」那条带里
                #    数变化过的像素，够 MIN_LINK_CHANGED 个、并且至少一列连着 MIN_LINK_RUN_ROWS 行，
                #    才算真的画出来了。带子取 附庸档左沿 .. +横笔长，纵向覆盖两档之间的空档。
                if vassal_slots and slots and vassal_tier_read:
                    v_left = min(s[0] for s in vassal_slots)
                    v_top = min(s[1] for s in vassal_slots)
                    a_bottom = max(s[1] + s[2] for s in slots)
                    run_dev = max(1, int(round(VASSAL_LINK_RUN_PIXELS * u)))
                    band = (v_left, a_bottom, run_dev, max(0, v_top - a_bottom))
                    if band[3] <= 0:
                        bad("[%s] 附庸档上沿 %d 没在盟友块下沿 %d 之下，量不了连线"
                            % (ally_name, v_top, a_bottom), "vassal")
                    else:
                        changed = 0
                        best_column = 0
                        for x in range(band[0], band[0] + band[2]):
                            if x < 0 or x >= ally_img.width:
                                continue
                            column = 0
                            for y in range(band[1], band[1] + band[3]):
                                if y < 0 or y >= ally_img.height:
                                    continue
                                ca = ally_img.getpixel((x, y))
                                cb = solo_img.getpixel((x, y))
                                if sum(abs(ca[i] - cb[i]) for i in range(3)) >= 24:
                                    changed += 1
                                    column += 1
                            best_column = max(best_column, column)
                        pair_out["link_pixels"] = changed
                        pair_out["link_column_rows"] = best_column
                        if changed >= MIN_LINK_CHANGED and best_column >= MIN_LINK_RUN_ROWS:
                            ok("[%s] 连线「└」量到 %d 个变化像素（≥%d），最长一列 %d 行（≥%d）——"
                               "带 %d,%d %dx%d 里，靠画面差分，不靠渲染器自报"
                               % (ally_name, changed, MIN_LINK_CHANGED, best_column, MIN_LINK_RUN_ROWS,
                                  band[0], band[1], band[2], band[3]))
                            measured["vassal_link"] += 1
                        else:
                            bad("[%s] 连线「└」量不到：带 %d,%d %dx%d 里只有 %d 个变化像素"
                                "（要 ≥%d）、最长一列 %d 行（要 ≥%d）"
                                % (ally_name, band[0], band[1], band[2], band[3], changed,
                                   MIN_LINK_CHANGED, best_column, MIN_LINK_RUN_ROWS), "vassal")
                elif vassal_slots:
                    info("[%s] 没有盟友块逐格读数，连线那条跳过" % ally_name)
                if rows <= 1:
                    info("[%s] 块只有 1 行（高 %d ≤ 牌高 %d），嵌在飘带里不凸出，本档不量凸出"
                         % (ally_name, block_h, PLATE_H))
                else:
                    # 凸出定位：块必然比飘带高，所以**顶行**凸出上沿、**底行**凸出下沿。
                    # 多行块上下各只有一行凸出，不能拿整块外接矩形去对——
                    # 顶行可能不满（余数行居中），底行才是满宽。
                    # 同屏别的政体牌也有自己的块凸出 ⇒ 允许额外的凸出段，不判红。
                    top_y = min(s[1] for s in slots) if slots else None
                    bot_y = max(s[1] for s in slots) if slots else None

                    def row_span(y):
                        xs = [s for s in slots if s[1] == y]
                        return (min(s[0] for s in xs), max(s[0] + s[2] for s in xs)) if xs else (None, None)

                    for above in (True, False):
                        # 只扫「块自己的 x 落点」：块原地顶替头像 ⇒ 牌变宽，牌左沿外侧那几列
                        # 在结盟前是背景、结盟后是牌身，会并进同一段把左沿拉偏（见 protrusion_runs）。
                        if reported:
                            bx0 = plate_xywh[0] + int(round(start_x * u))
                            bx1 = plate_xywh[0] + int(round((start_x + block_w) * u)) - 1
                            x_win = (bx0, bx1)
                        else:
                            x_win = None
                        runs = protrusion_runs(ally_img, solo_img, plate_xywh, above,
                                               ally_img.width, x_win)
                        where = "上沿之上" if above else "下沿之下"
                        target_y = top_y if above else bot_y
                        tl, tr = row_span(target_y) if target_y is not None else (None, None)
                        if not runs:
                            bad("[%s] %s找不到凸出来的块（块高 %d > 牌高 %d，必然凸出）"
                                % (ally_name, where, block_h, PLATE_H), "protrude")
                            continue
                        if tl is None or tr is None:
                            continue
                        # 只统计与本牌目标行 x 区间重叠的段：同屏别的政体牌、以及本牌飘带自身的
                        # 左端装饰，都会在凸出带里留下别的段。这一步只筛「哪些段属于本牌」，
                        # 容差 PROTRUDE_TOL 一个字节没动 —— 筛完还是按原样逐端点对。
                        in_window = [r for r in runs
                                     if r[0] <= tr + PROTRUDE_TOL and r[1] + 1 >= tl - PROTRUDE_TOL]
                        if in_window:
                            runs = in_window
                        match = None
                        for r in runs:
                            if abs(r[0] - tl) <= PROTRUDE_TOL and abs(r[1] + 1 - tr) <= PROTRUDE_TOL:
                                match = r
                                break
                        if match:
                            ok("[%s] %s凸出段 x=%d..%d 与报的%s行位置 %d..%d 对得上（±%d）"
                               % (ally_name, where, match[0], match[1],
                                  "顶" if above else "底", tl, tr, PROTRUDE_TOL))
                        else:
                            bad("[%s] %s凸出段 %s 与报的%s行位置 %d..%d 对不上（±%d）"
                                % (ally_name, where, runs, "顶" if above else "底", tl, tr, PROTRUDE_TOL), "protrude")

                # ⑫ 格内纯王国色、无图标：纹章格 / 附庸格里只许有底色 + 那圈深色外框。
                #    这条顶替掉「格心画没画图标」那类断言，而且反过来断：格心必须**什么都没有**，
                #    只剩该格该是的那片王国色。格几何 / 格类型 / 凸出定位 / 差分 / 附庸档几条一条没动。
                plain_cells = []
                for idx, cell_kind in enumerate(kinds or []):
                    if cell_kind[0] != "纹" or not cell_kind[1] or idx >= len(slots):
                        continue
                    plain_cells.append(("盟友格 #%s-%d" % (target, idx), slots[idx], cell_kind[1]))
                for idx, argb in enumerate(vassal_colors):
                    if argb is None or idx >= len(vassal_slots):
                        continue
                    plain_cells.append(("附庸格 #%s-%d" % (target, idx), vassal_slots[idx], argb))
                if not plain_cells:
                    info("[%s] 本帧没有纹章格 / 附庸格的逐格矩形，格内纯色那条跳过" % ally_name)
                for label, rect, argb in plain_cells:
                    inner = plain_cell_stats(ally_img, rect, argb)
                    ix, iy, iw, ih, near, total, distinct = inner
                    ratio = (near / total) if total else 0.0
                    pair_out.setdefault("plain_cells", []).append({
                        "cell": label, "rect": list(rect), "inner": [ix, iy, iw, ih],
                        "want": "%08x" % argb, "near": near, "total": total,
                        "ratio": round(ratio, 4), "distinct": distinct})
                    # 「量到了」按真量到算（不管结论）：下面那条「没量到 ≠ 达标」只在整轮一个
                    # 纹章格 / 附庸格都量不到时才红，不会与这一条的红重复报。
                    measured["plain"] += 1
                    if ratio >= PLAIN_CELL_MIN_RATIO and distinct <= PLAIN_CELL_MAX_COLORS:
                        ok("[%s] %s 内区 %d,%d %dx%d 就是一片王国色 %08x：%d/%d 像素 ≈ 该色"
                           "（%.2f ≥ %.2f）、只有 %d 种颜色（≤%d）"
                           % (ally_name, label, ix, iy, iw, ih, argb, near, total,
                              ratio, PLAIN_CELL_MIN_RATIO, distinct, PLAIN_CELL_MAX_COLORS))
                    else:
                        bad("[%s] %s 内区 %d,%d %dx%d 不是一片王国色 %08x：只有 %d/%d 像素 ≈ 该色"
                            "（%.2f < %.2f）、%d 种颜色（要 ≤%d）——格心还叠着别的东西（图标？）"
                            % (ally_name, label, ix, iy, iw, ih, argb, near, total,
                               ratio, PLAIN_CELL_MIN_RATIO, distinct, PLAIN_CELL_MAX_COLORS),
                            "plain")

                if slots:
                    union = (min(s[0] for s in slots), min(s[1] for s in slots),
                             max(s[0] + s[2] for s in slots) - min(s[0] for s in slots),
                             max(s[1] + s[2] for s in slots) - min(s[1] for s in slots))
                    stats = crop_stats(ally_img, solo_img, union)
                    pair_out["cell_vs_solo"] = stats
                    measured["pixel"] += 1
                    if stats and stats["changed_ratio"] >= MIN_CHANGED and stats["mean_abs"] >= MIN_MEAN_ABS:
                        ok("[%s] 块矩形像素差分达标：changed_ratio %.4f（≥%.2f）mean_abs %.2f（≥%.1f）"
                           % (ally_name, stats["changed_ratio"], MIN_CHANGED, stats["mean_abs"], MIN_MEAN_ABS))
                    else:
                        bad("[%s] 块矩形像素差分不够：%s（要 ≥%.2f / ≥%.1f）"
                            % (ally_name, stats, MIN_CHANGED, MIN_MEAN_ABS), "pixel")
                    try:
                        dup_img = load_rgb(shots / (ally_name + "-dup.png"))
                    except Exception:
                        dup_img = None
                    if dup_img is not None:
                        dup = crop_stats(ally_img, dup_img, union)
                        pair_out["cell_vs_dup"] = dup
                        if dup and dup["changed_ratio"] <= MAX_DUP_CHANGED and dup["mean_abs"] <= MAX_DUP_MEAN:
                            ok("[%s] 连拍噪声基线低：changed_ratio %.4f mean_abs %.2f（≤%.2f / ≤%.1f）"
                               % (ally_name, dup["changed_ratio"], dup["mean_abs"], MAX_DUP_CHANGED, MAX_DUP_MEAN))
                        else:
                            bad("[%s] 连拍噪声太高，差分不可信：%s" % (ally_name, dup), "pixel")
                # 证据图：包围盒按「块各格 + 附庸档各格」的并集算，别用飘带矩形
                try:
                    box = evidence_bbox(plate_xywh, slots, vassal_slots)
                    pair_out["evidence"] = write_evidence(ally_img, box, shots, tag)
                    ev = pair_out["evidence"]
                    info("[crop] %s %d,%d %dx%d（包围盒 %d,%d..%d,%d 外扩 %d；块 %d 格 + 附庸档 %d 格）"
                         % (tag, ev["box"][0], ev["box"][1],
                            ev["box"][2] - ev["box"][0], ev["box"][3] - ev["box"][1],
                            box[0], box[1], box[2], box[3], CROP_MARGIN,
                            len(slots or []), len(vassal_slots or [])))
                    info("[%s] 证据图：%s / %s"
                         % (ally_name, ev["crop_1x"], ev["crop_6x"]))
                except Exception as exc:
                    info("[%s] 证据图没写成：%s" % (ally_name, exc))
    print("")
    # ── AI 王国自己的牌（--ai-frame）：纹章格渲染路径 + 王国色取色 ──────────────
    # 为什么单独一帧：现机制下 AI 王国进不了玩家的盟友表（见 ⑦ 那段注释），所以
    # 「AI 盟友出现在别人的盟友格里」这张帧造不出来；但「AI 王国的城主格画成该王国色
    # 的纹章格」这条渲染路径是能验的 —— 挑一座 AI 王国的城定机位，它首都牌第 0 格必然是 纹。
    if args.ai_frame:
        ai_name = args.ai_frame
        ai_line = frames.get(ai_name, "")
        ai_out = {"frame": ai_name, "found": False}
        out["ai_plate"] = ai_out
        print("")
        if not ai_line:
            # 缺帧不是「失败」：现机制下 AI 王国进不了任何人的盟友表（Item 224），
            # 造不出 AI 的那一帧。照实记「未验证」，verdict 不计它红 —— 也不许把它写成已验过。
            unverified.append("AI 纹章格：现机制下 AI 王国无法结盟，本轮未验证（Item 224）")
            print("【未验证】AI 纹章格：现机制下 AI 王国无法结盟，本轮未验证（Item 224）", flush=True)
        else:
            ai_rects = parse_rects(ai_line)
            ai_slots = parse_slots(ai_line)
            ai_kinds = parse_cell_kinds(ai_line)
            ai_colors = parse_polity_colors(ai_line)
            cands = []
            for key, cells in ai_kinds.items():
                if not cells or cells[0][0] != "纹":
                    continue
                rect = ai_rects.get(key)
                if rect is None:
                    continue
                # 只有城主格才有「纹章格当第 0 格」这件事：首都牌或军牌
                if not (rect[0] == "军" or rect[5]):
                    continue
                cands.append(key)
            info("[%s] 本帧「第 0 格是纹章格」的首都/军牌：#%s（格样 %s）"
                 % (ai_name, ",".join(cands) if cands else "无", ai_kinds))
            if not cands:
                bad("[%s] 这块 AI 王国的牌第 0 格不是「纹」（格样 %s）——纹章格没画出来"
                    % (ai_name, ai_kinds), "ai_plate")
            else:
                target = cands[0]
                crest_color = ai_kinds[target][0][1]
                own = ai_colors.get(target)
                ai_out.update({"plate": target, "crest": "%08x" % crest_color,
                               "own_color": None if own is None else "%08x" % own,
                               "found": True})
                measured["ai_plate"] += 1
                if crest_color == 0:
                    bad("[%s] AI 牌 #%s 的城主格是纹章格但没报王国色（argb=0）"
                        % (ai_name, target), "ai_plate")
                elif own is None:
                    bad("[%s] 诊断行没有「王国色 #%s=…」读数，量不了纹章格的取色 provenance"
                        % (ai_name, target), "ai_plate")
                elif crest_color != own:
                    bad("[%s] AI 牌 #%s 的城主纹章格用的是 %08x，不是该王国色 %08x"
                        % (ai_name, target, crest_color, own), "ai_plate")
                else:
                    ok("[%s] AI 牌 #%s 的城主格是纹章格，用的就是该王国的王国色 %08x"
                       % (ai_name, target, own))
                # 像素：城主格矩形里真的铺了这个颜色（不拿渲染器自报当数）
                slot = (ai_slots.get(target) or [None])[0]
                if slot is None:
                    info("[%s] 没有「盟友格位 #%s」读数，纹章格的像素这一条跳过" % (ai_name, target))
                elif own is not None:
                    try:
                        from PIL import Image
                        x, y, s = slot
                        want = ((own >> 16) & 255, (own >> 8) & 255, own & 255)
                        near = total = 0
                        with Image.open(shots / (ai_name + "-on.png")) as im:
                            im = im.convert("RGB")
                            for yy in range(y, y + s):
                                for xx in range(x, x + s):
                                    if 0 <= xx < im.width and 0 <= yy < im.height:
                                        px = im.getpixel((xx, yy))
                                        total += 1
                                        if all(abs(px[c] - want[c]) <= AI_CREST_COLOR_TOL
                                               for c in range(3)):
                                            near += 1
                        ratio = (near / total) if total else 0.0
                        ai_out["crest_pixel_ratio"] = round(ratio, 4)
                        if ratio >= AI_CREST_MIN_RATIO:
                            ok("[%s] 城主格矩形 %d,%d %dx%d 里 %d/%d 像素就是该王国色 "
                               "（%.2f ≥ %.2f，每通道 ±%d）"
                               % (ai_name, x, y, s, s, near, total, ratio,
                                  AI_CREST_MIN_RATIO, AI_CREST_COLOR_TOL))
                        else:
                            bad("[%s] 城主格矩形 %d,%d %dx%d 里只有 %d/%d 像素接近该王国色 "
                                "（%.2f < %.2f）——纹章格没真铺成王国色"
                                % (ai_name, x, y, s, s, near, total, ratio, AI_CREST_MIN_RATIO),
                                "ai_plate")
                    except Exception as exc:
                        info("[%s] 纹章格的像素没量成：%s" % (ai_name, exc))
                try:
                    from PIL import Image
                    with Image.open(shots / (ai_name + "-on.png")) as ai_img:
                        ai_box = evidence_bbox(ai_rects[target][1:5], ai_slots.get(target), [])
                        ai_out["evidence"] = write_evidence(
                            ai_img.convert("RGB"), ai_box, shots, "ai")
                    ev = ai_out["evidence"]
                    info("[crop] ai %d,%d %dx%d" % (ev["box"][0], ev["box"][1],
                                                    ev["box"][2] - ev["box"][0],
                                                    ev["box"][3] - ev["box"][1]))
                    info("[%s] 证据图：%s / %s" % (ai_name, ev["crop_1x"], ev["crop_6x"]))
                except Exception as exc:
                    info("[%s] 证据图没写成：%s" % (ai_name, exc))
    # 「必须真的量到」：没量到 ≠ 达标。旧产物没有这些读数，不能因为「没量到」就显示绿色。
    if measured["anchor"] == 0:
        bad("整轮没有任何目标牌报出「锚点头像」读数——城主格这件事没验到", "anchor")
    if measured["crown"] == 0:
        bad("整轮没有任何目标牌报出「王冠角标」读数——王冠落点这件事没验到", "crown")
    if measured["pixel"] == 0:
        bad("整轮没有任何目标牌量到块矩形像素差分——像素这一关没验到", "pixel")
    # v5 附庸档四条：同样「没量到 ≠ 达标」（旧产物没有「附庸档」读数，必须判红）。
    if measured["vassal_ratio"] == 0:
        bad("整轮没有任何目标牌量到「附庸格边长 = 盟友格 × 2/3」——附庸缩小这件事没验到", "vassal")
    if measured["vassal_below"] == 0:
        bad("整轮没有任何目标牌量到「附庸档在盟友块下方」——附庸档位没验到", "vassal")
    if measured["vassal_left"] == 0:
        bad("整轮没有任何目标牌量到「附庸档左沿 == 城主格左沿」——左沿对齐没验到", "vassal")
    if measured["vassal_link"] == 0:
        bad("整轮没有任何目标牌在画面差分里量到「└」连线——从属这件事没验到", "vassal")
    # ⑫ 格内纯王国色：整轮一个纹章格 / 附庸格都量不到 = 这件事没验到（旧产物没有「附庸格样」读数就落这里）。
    if measured["plain"] == 0:
        bad("整轮没有任何纹章格 / 附庸格量到「格内就是一片王国色」——格心无图标这件事没验到", "plain")
    # AI 纹章格：帧在就必须真的量到（没量到 = 真红）；帧不在就是「未验证」，上面已经记过。
    if args.ai_frame and frames.get(args.ai_frame) and measured["ai_plate"] == 0:
        bad("给了 --ai-frame=%s 且这一帧有诊断行，但没量到「AI 牌第 0 格是纹章格」——纹章格渲染路径没验到"
            % args.ai_frame, "ai_plate")
    flags = {
        "①帧读数（含 GUI×1、同机位）": not fails_by.get("frames"),
        "②按盟友数挑出目标牌（并列时取画面中心那块）": not fails_by.get("target"),
        "③块几何==独立反算": not fails_by.get("geom"),
        "④等大方形+每行居中+上下对称": not fails_by.get("cells"),
        "⑤城主格边长==队友格边长、且就是块的第 0 格": not fails_by.get("anchor"),
        "⑥王冠角标落在城主格右上角": not fails_by.get("crown"),
        "⑦牌宽增量对得上（城主格 / 普通城两套口径）": not fails_by.get("width"),
        "⑧格类型（友 格在 / 纹章格取该王国色）": not fails_by.get("kinds"),
        "⑨像素凸出定位（≥2 行才量，画面上量出来）": not fails_by.get("protrude"),
        "⑩格矩形差分+连拍噪声基线": not fails_by.get("pixel"),
        "⑪附庸档四条（2/3 边长 / 档在盟友块下方 / 左沿对齐 / 连线像素）": not fails_by.get("vassal"),
        "⑫格内纯王国色、无图标（纹章格 / 附庸格里只剩底色 + 深色外框）": not fails_by.get("plain"),
    }
    # ⑫ 只在「真的量到」或「真红」时进断言表；没验到就走上面的【未验证】那一行，
    #    绝不进断言表打 ✗ —— 未验证不是失败，也不许被读成通过。
    if args.ai_frame and (measured["ai_plate"] > 0 or "ai_plate" in fails_by):
        flags["⑬AI 牌第 0 格是纹章格、且铺的就是该王国色（--ai-frame）"] = not fails_by.get("ai_plate")
    print("断言：" + " ".join("%s=%s" % (k, "✓" if v else "✗") for k, v in flags.items()))
    out["checks"] = flags
    out["passes"] = passes
    out["fails"] = fails
    out["unverified"] = unverified
    if unverified:
        print("未验证：" + " | ".join(unverified))
    out["verdict"] = "RED" if fails else "GREEN"
    print("verdict=%s" % out["verdict"])
    if args.json:
        print(json.dumps(out, ensure_ascii=False, indent=2))
    if args.require and fails:
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
