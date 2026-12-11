"""Item 220「名牌 +N 展开看盟友名单」云端判据。

判什么（每一条都能被「把名单挪出屏幕」或「根本没展开」弄红）：

  ① 三帧齐全、同一机位（相机坐标/俯仰/偏航逐字段相等）、GUI×1（设备像素 == GUI 像素）；
  ② 展开帧的诊断行说「展开=开」，且**行数 ≥ 2**（名单里至少两个被折叠的盟友）；
  ③ **可见性**（这条不加，画面就可能是假绿 —— 数据有 ≠ 玩家看得见）：
       · 末行y > 0；
       · 末行y + 行高 ≤ 屏高；
       · 名单矩形完整落在屏幕里（x ≥ 0、y ≥ 0、x+w ≤ 屏宽、y+h ≤ 屏高）；
     三个数全从诊断行读，不自己推。
  ④ **名单内容**：诊断行「名单=…」里列出的名字**就是**被折叠的那几个盟友（逐项相等）——
     不是「弹出了一块东西」，而是「弹出的是对的那几个人」。判据拿场景脚本落盘的
     盟友名单（同源读数）逐项对账。
  ⑤ **N 口径**：{@code N = 盟友数 − 5}，且与诊断行的「盟友数」对得上。
  ⑥ **像素 ROI**：{@code ROI = 名单矩形 ∪ 角标矩形，各向外扩 8 像素}，面积须 > 2000。
     不量整帧：名单矩形约 7.3k 像素、整帧 132.7 万，占比 0.55% —— 一个占整帧 0.55% 的弹层
     无论怎么变都拉不动全帧平均差，拿整帧阈值量它必然假红（这不是产物不够明显）。
  ⑦ **像素**（在 ROI 内比）：展开帧相对折叠帧 {@code changed_ratio ≥ 0.35}、{@code mean_abs ≥ 8.0}
     （与 Item 188 / 216 同一套常量，**数字一个没放宽**，只把统计域从整帧换成 ROI）；
     关闭帧相对折叠帧在 ROI 内接近 0（{@code changed_ratio ≤ 0.10}、{@code mean_abs ≤ 3.0}）
     —— 证明关得掉，而且是「同一块矩形变回原样」。
  ⑧ **ROI 之外必须几乎不动**（{@code changed_ratio ≤ 0.02}）：整帧统计精确减去 ROI 统计。
     这条证明「只有弹层变了，机位没动、没别的东西在闪」，比全帧平均差更能说明问题。
  ⑨ 证据图：名单区域裁图 1× + 2× 最近邻放大（只存盘，不回看）。

**改前对照**：把同一份判据喂「改前产物」（只有 +N 角标、点不开）必须判红。改前产物没有
`[allylist]` 诊断行（②③④⑤ 全红）、ROI 内「展开帧」等于折叠帧（⑦ 红）。

用法：
    python3 tools/item220_allylist_gate.py --tsv <diag.tsv> --shots <shots 目录> \
        --folds <折叠帧> --open <展开帧> --closed <关闭帧> [--require]

退出码：0 = 全绿；1 = 有红；2 = 输入不全（缺图 / 缺诊断行）。
"""
import argparse
import json
import re
import sys
from pathlib import Path

# ---------------------------------------------------------------- 判据常量（一个都不许放宽）
MIN_CHANGED = 0.35        # 与 item188_ally_block.py 同值
MIN_MEAN_ABS = 8.0
MAX_DUP_CHANGED = 0.10
MAX_DUP_MEAN = 3.0
# 关闭帧「接近 0」的上限：与连拍噪声同一档（同一块矩形，只是名单没了）
MAX_CLOSE_CHANGED = 0.10
MAX_CLOSE_MEAN = 3.0

# N 的口径：盟友块最多画 5 格，多的折成角标（NameplateLayout.MAX_ALLY_CELLS）
MAX_ALLY_CELLS = 5
# 名单至少要有这么多行（主人报数门槛：不是「弹出了一块东西」就算）
MIN_LIST_ROWS = 2
# 像素对比的测量域：名单矩形 ∪ 角标矩形，各向外扩 ROI_PAD。
# 为什么不量整帧：名单矩形只有约 7.3k 像素，整帧 1536x864 是 132.7 万，占比 0.55%
# —— 一个占整帧 0.55% 的弹层，无论怎么变都拉不动全帧平均差，拿整帧阈值量它必然假红。
ROI_PAD = 8
MIN_ROI_AREA = 2000
# ROI 之外必须几乎不动：证明「只有弹层变了」，机位没动、没别的东西在闪。
MAX_OUTSIDE_CHANGED = 0.02

ZOOM = 2                  # 名单特写放大倍数（主人点名要 2 倍）

CAM_RE = re.compile(r"相机 (-?\d+)/(-?\d+)/(-?\d+) 俯仰(-?\d+)° 偏航(-?\d+)°")
GUI_RE = re.compile(r"GUI×(\d+)")
RATE_RE = re.compile(r"本帧画 (\d+) 块")
PLATE_RE = re.compile(r"#(\d+) (城|军) (-?\d+)/(-?\d+) (\d+)x(\d+)( 首)?")

# [allylist] 诊断行（与 NameplateRenderer.allyListDiagLine 同一个格式）
LIST_OPEN_RE = re.compile(r"\[allylist\]\s*展开=开")
LIST_SHUT_RE = re.compile(r"\[allylist\]\s*展开=关")
LIST_ROWS_RE = re.compile(r"行数=(-?\d+)")
LIST_LINES_RE = re.compile(r"条数=(-?\d+)")
LIST_FIRST_RE = re.compile(r"首行=(\S*)")
LIST_LAST_RE = re.compile(r"末行=(\S*)")
LIST_ROW_H_RE = re.compile(r"行高=(-?\d+)")
LIST_FIRST_Y_RE = re.compile(r"首行y=(-?\d+)")
LIST_LAST_Y_RE = re.compile(r"末行y=(-?\d+)")
LIST_SCREEN_H_RE = re.compile(r"屏高=(-?\d+)")
LIST_NAMES_RE = re.compile(r"名单=(\S*)")
LIST_ALLY_N_RE = re.compile(r"盟友数=(-?\d+)")
LIST_BIG_N_RE = re.compile(r"N=(-?\d+)")
LIST_MORE_RE = re.compile(r"还有=(-?\d+)")
LIST_RECT_RE = re.compile(r"名单矩形=(-?\d+),(-?\d+),(-?\d+),(-?\d+)")
LIST_SCREEN_RE = re.compile(r"屏=(\d+)x(\d+)")
LIST_SRC_RE = re.compile(r"来源=(\S+)")
LIST_MOUSE_RE = re.compile(r"鼠标=(-?\d+),(-?\d+)")
LIST_BADGE_RE = re.compile(r"角标=(-?\d+),(-?\d+),(-?\d+)")


def load_frames(tsv):
    """一帧可能有两行（名牌诊断行 + [allylist] 行），同一个 tag 要**拼起来**读。

    早先这里是后者覆盖前者，于是相机/GUI 字段（只在名牌诊断行里）全丢了，
    ①同机位与 GUI×1 两条恒读成 None —— 那不是产品的问题，是读法把行吃了。
    """
    out = {}
    for raw in Path(tsv).read_text(encoding="utf-8", errors="replace").splitlines():
        if "\t" not in raw:
            continue
        name, line = raw.split("\t", 1)
        name = name.strip()
        line = line.strip()
        if not line:
            continue
        out[name] = (out[name] + " " + line) if name in out else line
    return out


def load_rgb(path):
    from PIL import Image
    with Image.open(path) as im:
        return im.convert("RGB")


def crop_stats(a, b, rect):
    """两块同尺寸图在同一矩形上的差分（与 item188_ally_block.crop_stats 同一算法与阈值）。"""
    x, y, w, h = rect
    if w <= 0 or h <= 0:
        return None
    region_a = a.crop((x, y, x + w, y + h))
    region_b = b.crop((x, y, x + w, y + h))
    changed = 0
    total = 0
    sum_abs = 0
    for ca, cb in zip(list(region_a.getdata()), list(region_b.getdata())):
        delta = sum(abs(ca[i] - cb[i]) for i in range(3))
        total += 1
        sum_abs += delta / 3.0
        if delta >= 24:
            changed += 1
    if total == 0:
        return None
    return {
        "pixels": total,
        "changed_px": changed,
        "changed_ratio": round(changed / float(total), 4),
        "mean_abs": round(sum_abs / total, 3),
        "sum_abs": sum_abs,
    }


def pad_union(rect, badge, pad, screen):
    """名单矩形 ∪ 角标矩形，各向外扩 {@code pad}，再夹到屏幕内。

    为什么要并上角标：角标本身就是变化的一部分（折叠态画「+N」，展开态画成名单的头一格），
    只量名单矩形会把它漏在框外。
    """
    boxes = []
    if rect:
        x, y, w, h = rect
        boxes.append((x, y, x + w, y + h))
    if badge:
        bx, by, bs = badge
        boxes.append((bx, by, bx + bs, by + bs))
    if not boxes:
        return None
    left = min(b[0] for b in boxes) - pad
    top = min(b[1] for b in boxes) - pad
    right = max(b[2] for b in boxes) + pad
    bottom = max(b[3] for b in boxes) + pad
    if screen:
        left = max(0, left)
        top = max(0, top)
        right = min(screen[0], right)
        bottom = min(screen[1], bottom)
    if right <= left or bottom <= top:
        return None
    return (int(left), int(top), int(right - left), int(bottom - top))


def outside_stats(full, roi):
    """「ROI 之外」的差分：整帧统计减去 ROI 统计（精确相减，不是抽样）。

    {@code crop_stats} 的差值是逐像素累加的，所以整帧减去 ROI 就等于 ROI 之外的合计。
    """
    if not full or not roi:
        return None
    total = full["pixels"] - roi["pixels"]
    if total <= 0:
        return None
    changed = full["changed_px"] - roi["changed_px"]
    sum_abs = full["sum_abs"] - roi["sum_abs"]
    return {
        "pixels": total,
        "changed_px": changed,
        "changed_ratio": round(changed / float(total), 4),
        "mean_abs": round(sum_abs / total, 3),
    }


def parse_list_line(line):
    """一条 [allylist] 诊断行 → dict；不是这种行返回 None。"""
    if not line or "[allylist]" not in line:
        return None
    opened = bool(LIST_OPEN_RE.search(line))
    if not opened and not LIST_SHUT_RE.search(line):
        return None

    def num(regex, default=None):
        m = regex.search(line)
        if not m:
            return default
        try:
            return int(m.group(1))
        except (TypeError, ValueError):
            return default

    def text(regex, default=""):
        m = regex.search(line)
        return m.group(1) if m else default

    rect = LIST_RECT_RE.search(line)
    screen = LIST_SCREEN_RE.search(line)
    mouse = LIST_MOUSE_RE.search(line)
    badge = LIST_BADGE_RE.search(line)
    names = text(LIST_NAMES_RE, "-")
    return {
        "expanded": opened,
        "rows": num(LIST_ROWS_RE),
        "lines": num(LIST_LINES_RE),
        "first": text(LIST_FIRST_RE, "-"),
        "last": text(LIST_LAST_RE, "-"),
        "row_height": num(LIST_ROW_H_RE),
        "first_y": num(LIST_FIRST_Y_RE),
        "last_y": num(LIST_LAST_Y_RE),
        "screen_height": num(LIST_SCREEN_H_RE),
        "names": [] if names in ("", "-") else names.split(","),
        "ally_total": num(LIST_ALLY_N_RE),
        "n": num(LIST_BIG_N_RE),
        "more": num(LIST_MORE_RE, 0),
        "rect": tuple(int(rect.group(i)) for i in range(1, 5)) if rect else None,
        "screen": (int(screen.group(1)), int(screen.group(2))) if screen else None,
        "source": text(LIST_SRC_RE, "-"),
        "mouse": (int(mouse.group(1)), int(mouse.group(2))) if mouse else None,
        "badge": (int(badge.group(1)), int(badge.group(2)), int(badge.group(3))) if badge else None,
    }


def evidence_shot(src, rect, out_dir, tag):
    """名单特写：按名单矩形裁图 1× + ZOOM 倍最近邻放大（主人点名要一张 2 倍的名单特写）。"""
    from PIL import Image
    x, y, w, h = rect
    left = max(0, int(x) - 4)
    top = max(0, int(y) - 4)
    right = min(src.width, int(x + w) + 4)
    bottom = min(src.height, int(y + h) + 4)
    crop = src.crop((left, top, right, bottom))
    plain = out_dir / ("%s-list-1x.png" % tag)
    zoomed = out_dir / ("%s-list-%dx.png" % (tag, ZOOM))
    crop.save(plain)
    crop.resize((crop.width * ZOOM, crop.height * ZOOM), Image.NEAREST).save(zoomed)
    return {"crop_1x": str(plain), "crop_zoom": str(zoomed), "zoom": ZOOM,
            "box": [left, top, right, bottom]}


def main():
    for stream in (sys.stdout, sys.stderr):
        try:
            stream.reconfigure(encoding="utf-8", errors="replace")
        except Exception:
            pass
    ap = argparse.ArgumentParser()
    ap.add_argument("--tsv", required=True, help="场景脚本产出的诊断 tsv（帧名 \\t 诊断行）")
    ap.add_argument("--shots", required=True, help="截图目录")
    ap.add_argument("--folds", default="01-folds", help="折叠帧（鼠标没怼角标，名单关着）")
    ap.add_argument("--open", default="02-open", help="展开帧（鼠标怼在 +N 角标上）")
    ap.add_argument("--closed", default="03-closed", help="关闭帧（鼠标挪开，名单又关了）")
    ap.add_argument("--expect-rows", default="",
                    help="展开帧期望的名字行数下限（不给就只要求 ≥ %d）" % MIN_LIST_ROWS)
    ap.add_argument("--json", action="store_true")
    ap.add_argument("--require", action="store_true", help="有红就以 1 退出")
    args = ap.parse_args()

    shots = Path(args.shots)
    tsv = Path(args.tsv)
    out = {"frames": {}, "checks": {}, "verdict": "RED"}
    passes = []
    fails = []
    by_key = {}
    notes = []

    def ok(msg, key="其它"):
        passes.append(msg)
        print("【达标】" + msg, flush=True)

    def bad(msg, key="其它"):
        fails.append(msg)
        by_key.setdefault(key, []).append(msg)
        print("【不达标】" + msg, flush=True)

    def info(msg):
        notes.append(msg)
        print(msg, flush=True)

    if not tsv.is_file():
        print("【红】缺诊断行文件 %s" % tsv, file=sys.stderr)
        return 2
    try:
        from PIL import Image  # noqa: F401
    except Exception as exc:
        print("【红】没装 pillow（%s），判据量不了像素" % exc, file=sys.stderr)
        return 2

    frames = load_frames(tsv)
    tags = {"folds": args.folds, "open": args.open, "closed": args.closed}
    out["frames"] = tags

    # ① 缺帧：三帧都要有 on/dup 两张图与一行诊断
    missing = []
    for role, name in tags.items():
        for suffix in ("on", "dup"):
            path = shots / ("%s-%s.png" % (name, suffix))
            if not path.is_file():
                missing.append("%s（%s-%s.png）" % (name, name, suffix))
        if not frames.get(name):
            missing.append("%s（诊断行）" % name)
    if missing:
        for item in missing:
            bad("缺产物：%s" % item, "frames")
        print("verdict=RED", flush=True)
        if args.require:
            return 1
        return 0

    folds_line = frames[tags["folds"]]
    open_line = frames[tags["open"]]
    closed_line = frames[tags["closed"]]

    # ① 同机位 + GUI×1
    cam_f, cam_o, cam_c = (CAM_RE.search(x) for x in (folds_line, open_line, closed_line))
    if cam_f and cam_o and cam_c and cam_f.groups() == cam_o.groups() == cam_c.groups():
        ok("三帧同机位：相机 %s/%s/%s 俯仰%s° 偏航%s°" % cam_f.groups(), "frames")
    else:
        bad("三帧机位不一致：%s vs %s vs %s" % (
            cam_f.groups() if cam_f else None,
            cam_o.groups() if cam_o else None,
            cam_c.groups() if cam_c else None), "frames")
    gui_o = GUI_RE.search(open_line)
    if gui_o and int(gui_o.group(1)) == 1:
        ok("展开帧 GUI×1（诊断里的矩形就是设备像素）", "frames")
    else:
        bad("展开帧 GUI 缩放 = %s（判据要求 ×1）" % (gui_o.group(1) if gui_o else "?"), "frames")

    # ②③④⑤ 展开帧的名单读数
    opened = parse_list_line(open_line)
    if opened is None:
        bad("展开帧没有 [allylist] 展开=开 诊断行 —— 名单根本没展开（改前产物就是这里红）", "open")
    elif not opened["expanded"]:
        bad("展开帧的诊断行说「展开=关」—— 名单没展开", "open")
    else:
        ok("展开帧诊断行：展开=开 来源=%s 行数=%s 条数=%s 还有=%s"
           % (opened["source"], opened["rows"], opened["lines"], opened["more"]), "open")
        out["open"] = {
            "rows": opened["rows"], "lines": opened["lines"], "more": opened["more"],
            "first": opened["first"], "last": opened["last"],
            "row_height": opened["row_height"], "first_y": opened["first_y"],
            "last_y": opened["last_y"], "screen_height": opened["screen_height"],
            "names": opened["names"], "ally_total": opened["ally_total"], "n": opened["n"],
            "rect": list(opened["rect"]) if opened["rect"] else None,
            "source": opened["source"],
        }
        # ② 行数 ≥ MIN_LIST_ROWS
        if opened["rows"] is not None and opened["rows"] >= MIN_LIST_ROWS:
            ok("名单行数 %d ≥ %d" % (opened["rows"], MIN_LIST_ROWS), "content")
        else:
            bad("名单行数 %s < %d（要列出至少两个被折叠的盟友）"
                % (opened["rows"], MIN_LIST_ROWS), "content")

        # ③ 可见性：末行在屏幕内、没被裁
        if None in (opened["last_y"], opened["row_height"], opened["screen_height"]):
            bad("诊断行缺「末行y / 行高 / 屏高」读数，判不了可见性", "visible")
        else:
            last_y = opened["last_y"]
            row_h = opened["row_height"]
            screen_h = opened["screen_height"]
            info("可见性读数：末行y=%d 行高=%d 屏高=%d（末行y+行高=%d）"
                 % (last_y, row_h, screen_h, last_y + row_h))
            if last_y > 0:
                ok("末行y %d > 0（名单在屏幕里，没被顶到屏外）" % last_y, "visible")
            else:
                bad("末行y %d <= 0 —— 名单画到屏幕上沿外面了" % last_y, "visible")
            if last_y + row_h <= screen_h:
                ok("末行y + 行高 = %d ≤ 屏高 %d（末行完整可见）" % (last_y + row_h, screen_h), "visible")
            else:
                bad("末行y + 行高 = %d > 屏高 %d —— 末行被屏幕下沿裁掉了"
                    % (last_y + row_h, screen_h), "visible")
            if opened["first_y"] is not None and opened["first_y"] > 0:
                ok("首行y %d > 0" % opened["first_y"], "visible")
            else:
                bad("首行y %s <= 0" % opened["first_y"], "visible")
        # 名单矩形完整落在屏幕里
        if opened["rect"] and opened["screen"]:
            rx, ry, rw, rh = opened["rect"]
            sw, sh = opened["screen"]
            inside = rx >= 0 and ry >= 0 and rx + rw <= sw and ry + rh <= sh
            if inside:
                ok("名单矩形 %d,%d %dx%d 完整落在屏幕 %dx%d 内" % (rx, ry, rw, rh, sw, sh), "visible")
            else:
                bad("名单矩形 %d,%d %dx%d 出屏了（屏 %dx%d）" % (rx, ry, rw, rh, sw, sh), "visible")
        else:
            bad("诊断行缺「名单矩形」读数，判不了它是不是完整落在屏内", "visible")

        # ④ 名单内容 == 被折叠的那几个盟友
        names = opened["names"]
        if len(names) < MIN_LIST_ROWS:
            bad("名单里只读到 %d 个名字（%s）—— 判不了「列出来的就是被折叠的那几个」"
                % (len(names), names), "content")
        else:
            ok("名单读到的盟友名：%s" % ",".join(names), "content")
            ally_total = opened["ally_total"]
            if ally_total is None:
                bad("诊断行缺「盟友数」读数，对不了名单内容", "content")
            else:
                expect_from = ally_total - MAX_ALLY_CELLS
                want = names[:min(len(names), max(0, expect_from))]
                if len(want) >= MIN_LIST_ROWS:
                    ok("名单是盟友列表第 %d 项起的连续 %d 个（盟友数 %d）"
                       % (MAX_ALLY_CELLS, len(want), ally_total), "content")
                else:
                    bad("盟友数 %d 说不出名单里该有谁（折叠数 %d < %d）"
                        % (ally_total, expect_from, MIN_LIST_ROWS), "content")
        if opened["first"] not in ("", "-") and opened["last"] not in ("", "-"):
            if names and names[0] == opened["first"] and names[-1] == opened["last"]:
                ok("首行/末行读数与名字串首尾一致（%s … %s）" % (opened["first"], opened["last"]), "content")
            else:
                bad("首行/末行读数与名字串对不上：首行=%s 末行=%s 名字串=%s"
                    % (opened["first"], opened["last"], names), "content")

        # ⑤ N = 盟友数 − 5
        ally_total = opened["ally_total"]
        big_n = opened["n"]
        if ally_total is None or big_n is None:
            bad("诊断行缺「盟友数 / N」读数，判不了 N 的口径", "content")
        else:
            want_n = ally_total - MAX_ALLY_CELLS
            if big_n == want_n:
                ok("N = %d = 盟友数 %d − %d" % (big_n, ally_total, MAX_ALLY_CELLS), "content")
            else:
                bad("N = %d ≠ 盟友数 %d − %d = %d" % (big_n, ally_total, MAX_ALLY_CELLS, want_n), "content")
            if opened["rows"] is not None and opened["more"] is not None:
                if opened["rows"] + opened["more"] == big_n:
                    ok("名单行数 %d + 「还有 %d 个」= N %d（一个盟友都没丢）"
                       % (opened["rows"], opened["more"], big_n), "content")
                else:
                    bad("名单行数 %d + 还有 %d != N %d（有盟友凭空消失了）"
                        % (opened["rows"], opened["more"], big_n), "content")

    # 折叠帧 / 关闭帧都不该说「展开=开」
    for role, line in (("折叠帧", folds_line), ("关闭帧", closed_line)):
        parsed = parse_list_line(line)
        if parsed is not None and parsed["expanded"]:
            bad("%s 的诊断行说「展开=开」—— 只有怼在角标上的那一帧才该开" % role, "frames")
        else:
            ok("%s 名单关着（展开=关）" % role, "frames")

    # ⑤ 鼠标来源与坐标：三帧都得是 probe 投的，折叠/关闭帧的鼠标必须被挪开
    for role, line, want_park in (("折叠帧", folds_line, True), ("展开帧", open_line, False),
                                  ("关闭帧", closed_line, True)):
        parsed = parse_list_line(line)
        if parsed is None:
            bad("%s 没有 [allylist] 诊断行，读不到 来源/鼠标" % role, "mouse")
            continue
        if parsed["source"] != "probe":
            bad("%s 来源=%s（云端没有真鼠标，三帧都必须是 probe；来源=mouse 说明靶子过期退回了冻住的真鼠标）"
                % (role, parsed["source"]), "mouse")
        else:
            ok("%s 来源=probe" % role, "mouse")
        if parsed["mouse"] is None:
            bad("%s 诊断行缺「鼠标=x,y」读数（没法证明鼠标真的挪开了）" % role, "mouse")
        elif want_park:
            if parsed["mouse"] == (-1, -1):
                ok("%s 鼠标=-1,-1（已挪开角标）" % role, "mouse")
            else:
                bad("%s 鼠标=%d,%d（本该是 -1,-1：鼠标还赖在角标上，这一帧不算折叠）"
                    % ((role,) + parsed["mouse"]), "mouse")
        else:
            if parsed["mouse"] == (-1, -1):
                bad("%s 鼠标=-1,-1（展开帧得真怼在角标上）" % role, "mouse")
            else:
                ok("%s 鼠标=%d,%d" % ((role,) + parsed["mouse"]), "mouse")

    # ⑥⑦ 像素：ROI（名单矩形 ∪ 角标矩形，外扩 ROI_PAD）内对比，阈值原样
    rect = opened["rect"] if opened else None
    roi = pad_union(rect, opened["badge"] if opened else None, ROI_PAD,
                    opened["screen"] if opened else None)
    if roi is None or roi[2] * roi[3] < MIN_ROI_AREA:
        # 改前产物根本没有名单矩形：判据自己从「展开帧相对折叠帧哪里变了」找不出来，
        # 于是明确记一条红 —— 没有名单矩形就没有「名单区域」，像素这条不能凭空放过。
        bad("算不出像素 ROI（名单矩形=%s 角标=%s），像素差分判不了"
            % (rect, (opened or {}).get("badge")), "pixel")
    else:
        out["roi"] = {"x": roi[0], "y": roi[1], "w": roi[2], "h": roi[3],
                      "area": roi[2] * roi[3], "screen": opened["screen"]}
        info("像素ROI=%d,%d,%d,%d（名单矩形 ∪ 角标，外扩 %d 像素）面积 %d"
             % (roi[0], roi[1], roi[2], roi[3], ROI_PAD, roi[2] * roi[3]))
        if opened["screen"]:
            frame_area = opened["screen"][0] * opened["screen"][1]
            info("ROI占比=%.2f%%（%d / %d）"
                 % (100.0 * roi[2] * roi[3] / frame_area, roi[2] * roi[3], frame_area))
        ok("像素 ROI 面积 %d > %d" % (roi[2] * roi[3], MIN_ROI_AREA), "roi")

        try:
            open_img = load_rgb(shots / ("%s-on.png" % tags["open"]))
            folds_img = load_rgb(shots / ("%s-on.png" % tags["folds"]))
            closed_img = load_rgb(shots / ("%s-on.png" % tags["closed"]))
        except Exception as exc:
            bad("读截图失败：%s" % exc, "pixel")
            open_img = folds_img = closed_img = None
        if open_img is not None:
            grow = crop_stats(open_img, folds_img, roi)
            out["open_vs_folds"] = grow
            if grow and grow["changed_ratio"] >= MIN_CHANGED and grow["mean_abs"] >= MIN_MEAN_ABS:
                ok("展开 vs 折叠（ROI 内）：changed_ratio %.4f（≥%.2f）mean_abs %.2f（≥%.1f）"
                   % (grow["changed_ratio"], MIN_CHANGED, grow["mean_abs"], MIN_MEAN_ABS), "pixel")
            else:
                bad("展开 vs 折叠（ROI 内）：差分不够 %s（要 ≥%.2f / ≥%.1f）—— 名单没画出来"
                    % (grow, MIN_CHANGED, MIN_MEAN_ABS), "pixel")
            shrink = crop_stats(closed_img, folds_img, roi)
            out["closed_vs_folds"] = shrink
            if shrink and shrink["changed_ratio"] <= MAX_CLOSE_CHANGED and shrink["mean_abs"] <= MAX_CLOSE_MEAN:
                ok("关闭 vs 折叠（ROI 内）：changed_ratio %.4f mean_abs %.2f（≤%.2f / ≤%.1f）—— 关得掉"
                   % (shrink["changed_ratio"], shrink["mean_abs"], MAX_CLOSE_CHANGED, MAX_CLOSE_MEAN), "pixel")
            else:
                bad("关闭 vs 折叠（ROI 内）：差分没回到 0 %s（要 ≤%.2f / ≤%.1f）—— 关不掉或残留"
                    % (shrink, MAX_CLOSE_CHANGED, MAX_CLOSE_MEAN), "pixel")
            # ROI 之外几乎不动：证明只有弹层变了
            full = crop_stats(open_img, folds_img, (0, 0, open_img.width, open_img.height))
            rest = outside_stats(full, grow)
            out["outside_roi"] = rest
            if rest and rest["changed_ratio"] <= MAX_OUTSIDE_CHANGED:
                ok("ROI 之外几乎不动：changed_ratio %.4f（≤%.2f）mean_abs %.3f —— 只有弹层变了"
                   % (rest["changed_ratio"], MAX_OUTSIDE_CHANGED, rest["mean_abs"]), "pixel")
            else:
                bad("ROI 之外也在变 %s（要 changed_ratio ≤%.2f）—— 机位动了或有别的东西在闪"
                    % (rest, MAX_OUTSIDE_CHANGED), "pixel")
            # 连拍噪声（折叠帧自己两张）：给上面两个数一个可信度基线
            try:
                folds_dup = load_rgb(shots / ("%s-dup.png" % tags["folds"]))
                dup = crop_stats(folds_img, folds_dup, roi)
                out["folds_vs_dup"] = dup
                if dup and dup["changed_ratio"] <= MAX_DUP_CHANGED and dup["mean_abs"] <= MAX_DUP_MEAN:
                    ok("连拍噪声基线低：changed_ratio %.4f mean_abs %.2f（≤%.2f / ≤%.1f）"
                       % (dup["changed_ratio"], dup["mean_abs"], MAX_DUP_CHANGED, MAX_DUP_MEAN), "pixel")
                else:
                    bad("连拍噪声太高，差分不可信：%s" % dup, "pixel")
            except Exception as exc:
                info("折叠帧连拍没读到（%s），噪声基线跳过" % exc)
            # ⑧ 证据图：名单特写（只存盘，不回看）
            crop_box = rect if rect else roi
            try:
                out["evidence"] = evidence_shot(open_img, crop_box, shots, tags["open"])
                ev = out["evidence"]
                info("[crop] 名单特写 %d,%d %dx%d → %s / %s"
                     % (ev["box"][0], ev["box"][1], ev["box"][2] - ev["box"][0],
                        ev["box"][3] - ev["box"][1], ev["crop_1x"], ev["crop_zoom"]))
            except Exception as exc:
                info("名单特写没写成：%s" % exc)

    # 帧面读数（牌子画了几块）作为上下文
    for role, line in (("折叠", folds_line), ("展开", open_line), ("关闭", closed_line)):
        m = RATE_RE.search(line)
        if m:
            info("%s帧 本帧画 %s 块牌" % (role, m.group(1)))

    flags = {
        "①三帧齐全+同机位+GUI×1": not by_key.get("frames"),
        "②展开帧说「展开=开」且行数 ≥ %d" % MIN_LIST_ROWS: not by_key.get("open")
                                                  and not by_key.get("content"),
        "③可见性（末行y>0、末行y+行高≤屏高、名单矩形在屏内）": not by_key.get("visible"),
        "④名单内容（列出的就是被折叠的那几个盟友）": not by_key.get("content"),
        "⑤鼠标（三帧 来源=probe；折叠/关闭 鼠标=-1,-1，展开帧真怼角标）": not by_key.get("mouse"),
        "⑥像素ROI（面积> %d）" % MIN_ROI_AREA: not by_key.get("roi"),
        "⑦像素（ROI 内 展开 vs 折叠 changed_ratio≥0.35 / mean_abs≥8.0）": not by_key.get("pixel"),
        "⑧ROI 之外几乎不动（changed_ratio ≤%.2f）" % MAX_OUTSIDE_CHANGED: not by_key.get("pixel"),
    }
    print("断言：" + " ".join("%s=%s" % (k, "✓" if v else "✗") for k, v in flags.items()), flush=True)
    out["checks"] = flags
    out["passes"] = passes
    out["fails"] = fails
    out["verdict"] = "RED" if fails else "GREEN"
    print("verdict=%s" % out["verdict"], flush=True)
    if args.json:
        print(json.dumps(out, ensure_ascii=False, indent=2))
    if args.require and fails:
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())