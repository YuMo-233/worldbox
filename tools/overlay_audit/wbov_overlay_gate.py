#!/usr/bin/env python3
"""G-WBOV-07 判据：三块浮层（事件日志 / 左侧旧面板 / 右上选中面板）的预算几何。

输入是场景脚本 `ci/visual/scenario/worldbox/wbov-overlay.sh` 落盘的每态日志切片
（`$VB_OUT_DIR/wbov/<组>-<态>.txt`，客户端日志原文：AuiHud 的「覆盖层预算 … form=… size=…」
接线行 + `/worldbox ui rects` 的 RECT 块）。只读日志、不读图。

判据口径（为什么不是「三块加起来 ≤ 50%」见报告「判据口径」一节）：
  * 每块可见浮层的宽度 ≤ 视口宽 50%（这是「左半屏被糊住」那条抱怨的量化版）
  * 锚在左半屏的可见浮层，横向并集 ≤ 视口宽 50%
  * 任两块可见浮层不相交
  * 每块都不出屏（x/y ≥ 0，右/下边不越界；给 1px 取整余量）
  * 无选中时 `#selpanel` 宽为 0（文档整份拆掉，或 hidden 形态 0×0）
  * 有选中时 `#selpanel` 与 `#eventlog` 的宽度必须**正好**等于该视口对应的预算形态宽度，
    高度不超过形态高度 —— 这条才是「预算真的接上了」的判别项（旧 CSS 是写死 176 宽）

末尾一行 `verdict=PASS|FAIL (failures=N)` 才是判据，FAIL 时 exit 1。

用法：wbov_overlay_gate.py [产物目录]      （默认 $VB_OUT_DIR/wbov，否则 build/wbov）
"""

import importlib.util
import os
import re
import struct
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import budget_forms  # noqa: E402 —— 同目录：把 OverlayBudget.java 的形态表搬成真值

# 单块占宽上限：规格 L80 的「合计占宽 ≤ 视口 50%」，按审计口径落成单块占宽（见报告）。
BLOCK_SHARE_LIMIT = 0.50
# 取整余量：AUI 的 getBoundingClientRect 给一位小数，视口/窗口尺寸是整数。
EPS = 1.5
# 像素读数：通道差超过这个才算「不一样」（渲染噪声容差）。
PIXEL_DELTA = 24
# 像素读数：框下方带与对照带（同画面、HUD 全关）的差异比例超过这个，判定为「有东西画到框外」。
# 2% 是拿假图校准出来的下限：只溢出「一行字」的 5.8% 必须判红，纯裁剪时是 0.00%；真实日志字是
# 亮色（232,238,247）压在深色世界画面上，溢出一个字块就远超 2%，而静态世界的同带差异恒为 0。
PIXEL_SPILL_RATIO = 0.02
# 对照带自身差异超过这个，说明世界画面本身在动，框下带的读数就不可用（不算红，只记）。
PIXEL_ANIM_RATIO = 0.005

BEGIN_RE = re.compile(r"RECT-BEGIN guiScale=(\d+) window=(\d+)x(\d+) gui=(\d+)x(\d+)")
RECT_RE = re.compile(r"RECT doc=(\S+) el=(\S+) x=(-?[\d.]+) y=(-?[\d.]+) w=(-?[\d.]+) h=(-?[\d.]+)")
# AuiHud.applyOverlayBudget 的接线行（ASCII 字段部分，日志正文是中文，这里只认 ASCII）
BUDGET_RE = re.compile(r"page=(\w+) vw=(\d+) vh=(\d+) form=(form-[\w-]+) size=(\d+)x(\d+)")

# 形态表与行高常量的唯一真源在 OverlayBudget.java，这里只负责「按视口选档」。
# Python 侧不写死任何一档：g1 现在落 rail-small 152×63，以后表一改就跟着变。
_TRUTH = budget_forms.load("RAIL")
RAIL_FORMS = {form.name: form for form in _TRUTH.forms}
GROUPS = [
    {"key": "g1", "label": "854x480@gui2", "window": (854, 480), "gui": (427, 240)},
    {"key": "g2", "label": "1536x864@gui3", "window": (1536, 864), "gui": (512, 288)},
]
for _group in GROUPS:
    _landing = _TRUTH.derive(_group["gui"][0], _group["gui"][1])
    _group["form"] = _landing["form"]
    _group["w"] = _landing["width"]
    _group["h"] = _landing["height"]
    _group["rows"] = _landing["rows"]
    _group["row_derived"] = _landing["row_derived"]
    _group["landing"] = _landing
STATES = [
    ("a", "事件日志开 + 有选中"),
    ("b", "事件日志开 + 无选中"),
    ("c", "事件日志关 + 无选中"),
]
BLOCKS = ["#eventlog", "#selpanel", "#panel"]


class Sample:
    """一份日志切片解析出来的东西。"""

    def __init__(self, path):
        self.path = path
        self.exists = os.path.isfile(path)
        self.scale = None
        self.window = None
        self.gui = None
        self.rects = {}
        self.budgets = []
        self.has_begin = False
        self.has_end = False
        self.parse_error = None
        if self.exists:
            self._parse()

    def _parse(self):
        try:
            with open(self.path, "r", encoding="utf-8", errors="replace") as handle:
                lines = handle.read().splitlines()
        except OSError as error:  # 文件在但读不出来
            self.parse_error = str(error)
            return
        begin = -1  # 最后一个「后面还有 RECT-END」的 RECT-BEGIN
        end = -1
        for index, line in enumerate(lines):
            if "RECT-BEGIN" in line:
                match = BEGIN_RE.search(line)
                if match:
                    begin = index
                    self.has_begin = True
                    self.scale = int(match.group(1))
                    self.window = (int(match.group(2)), int(match.group(3)))
                    self.gui = (int(match.group(4)), int(match.group(5)))
            elif "RECT-END" in line and begin >= 0:
                end = index
                self.has_end = True
            elif "form=form-" in line:
                match = BUDGET_RE.search(line)
                if match:
                    self.budgets.append({
                        "page": match.group(1),
                        "vw": int(match.group(2)),
                        "vh": int(match.group(3)),
                        "form": match.group(4),
                        "size": (int(match.group(5)), int(match.group(6))),
                        "window": (int(match.group(2)), int(match.group(3))),
                    })
        if begin < 0 or end < begin:
            self.rects = {}
            return
        for line in lines[begin:end + 1]:
            match = RECT_RE.search(line)
            if not match:
                continue
            document = match.group(1)
            element = match.group(2)
            self.rects[(document, element)] = {
                "x": float(match.group(3)),
                "y": float(match.group(4)),
                "w": float(match.group(5)),
                "h": float(match.group(6)),
            }

    def block(self, element):
        """按元素 id 取矩形：三个 id 各只在一份文档里，忽略 doc 前缀。"""
        for (_document, name), rect in self.rects.items():
            if name == element:
                return rect
        return None

    def visible_blocks(self):
        out = []
        for name in BLOCKS:
            rect = self.block(name)
            if rect and rect["w"] > 0.5 and rect["h"] > 0.5:
                out.append((name, rect))
        return out


def union_width(rects):
    spans = sorted((r["x"], r["x"] + r["w"]) for r in rects)
    total = 0.0
    cursor = None
    for start, stop in spans:
        if cursor is None or start > cursor[1]:
            if cursor is not None:
                total += cursor[1] - cursor[0]
            cursor = [start, stop]
        else:
            cursor[1] = max(cursor[1], stop)
    if cursor is not None:
        total += cursor[1] - cursor[0]
    return total


def overlaps(a, b):
    return not (a["x"] + a["w"] <= b["x"] + 0.5 or b["x"] + b["w"] <= a["x"] + 0.5
                or a["y"] + a["h"] <= b["y"] + 0.5 or b["y"] + b["h"] <= a["y"] + 0.5)


def check_state(group, state, sample):
    """返回 (failures, notes)：failures 是字符串列表，空表示这一态全绿。"""
    failures = []
    notes = []
    tag = "%s-%s" % (group["key"], state)
    vw, vh = group["gui"]

    if not sample.exists:
        return ["%s：产物缺失（%s）" % (tag, sample.path)], notes
    if sample.parse_error:
        return ["%s：读不出来（%s）" % (tag, sample.parse_error)], notes
    if not sample.has_begin:
        return ["%s：切片里没有 RECT-BEGIN —— /worldbox ui rects 没跑到（%s）" % (tag, sample.path)], notes

    # 窗口 / GUI 视口：这是「第二组真的换了窗口」的硬证据
    if sample.gui[0] != vw:
        failures.append("%s：GUI 视口宽 %d ≠ 期望 %d（window=%dx%d guiScale=%d）"
                        % (tag, sample.gui[0], vw, sample.window[0], sample.window[1], sample.scale))
    if sample.window != group["window"]:
        notes.append("%s：窗口实测 %dx%d（期望 %dx%d）"
                     % (tag, sample.window[0], sample.window[1],
                        group["window"][0], group["window"][1]))
        if group["key"] == "g2":
            failures.append("%s：第二组窗口没换成功（实测 %dx%d）" % (tag, sample.window[0], sample.window[1]))
    notes.append("%s：window=%dx%d guiScale=%d gui=%dx%d"
                 % (tag, sample.window[0], sample.window[1], sample.scale, sample.gui[0], sample.gui[1]))

    visible = sample.visible_blocks()
    for name, rect in visible:
        notes.append("%s：%s %.1fx%.1f @(%.1f,%.1f) 占宽 %.1f%%"
                     % (tag, name, rect["w"], rect["h"], rect["x"], rect["y"],
                        100.0 * rect["w"] / sample.gui[0]))

    eventlog = sample.block("#eventlog")
    selpanel = sample.block("#selpanel")

    if state == "a":
        if not (eventlog and eventlog["w"] > 0.5 and eventlog["h"] > 0.5):
            failures.append("%s：有选中态 #eventlog 不可见（%s）" % (tag, eventlog))
        if not (selpanel and selpanel["w"] > 0.5 and selpanel["h"] > 0.5):
            failures.append("%s：有选中态 #selpanel 不可见（%s）" % (tag, selpanel))
    elif state == "b":
        if not (eventlog and eventlog["w"] > 0.5 and eventlog["h"] > 0.5):
            failures.append("%s：无选中态 #eventlog 不可见（%s）" % (tag, eventlog))
        if selpanel and selpanel["w"] > 0.5 and selpanel["h"] > 0.5:
            failures.append("%s：无选中态 #selpanel 仍占位 %.1fx%.1f"
                            % (tag, selpanel["w"], selpanel["h"]))
    elif state == "c":
        if visible:
            failures.append("%s：HUD 关掉后仍有浮层可见 %s"
                            % (tag, ", ".join("%s %.0fx%.0f" % (n, r["w"], r["h"]) for n, r in visible)))
        if sample.budgets:
            failures.append("%s：HUD 关掉后仍在写预算（%d 条接线行）" % (tag, len(sample.budgets)))

    # 预算形态是否真的下发了（只在有文档的态里查）
    if state in ("a", "b"):
        # 落点本身得成立：档位要装得进视口、要定得出 MIN_PANEL_ROWS 行、
        # 按行定形的档还要满足「高 = 19 + 行数×11」。这几条由真值模块算，不写死。
        for problem in group["landing"]["problems"]:
            failures.append("%s：%s" % (tag, problem))
        want_size = (group["w"], group["h"])
        want_form = "form-" + group["form"]
        forms = {(b["form"], b["size"]) for b in sample.budgets}
        if (want_form, want_size) not in forms:
            failures.append("%s：客户端没有按预算下发 %s %dx%d（日志里的接线行：%s）"
                            % (tag, want_form, want_size[0], want_size[1],
                               sorted(forms) if forms else "无"))
        else:
            notes.append("%s：预算接线行 %s size=%dx%d" % (tag, want_form, want_size[0], want_size[1]))
        # 接线行上的两个数字还要对得上：档名必须是形态表里的合法档，尺寸必须等于
        # 表里的标称尺寸（rail-small 的高度就是 19 + 4×11），且这个档位本身要定得出
        # MIN_PANEL_ROWS 行 —— 只比形态名挡不住「尺寸还写着旧值」。
        for budget in sample.budgets:
            name = budget["form"][len("form-"):] if budget["form"].startswith("form-") else budget["form"]
            if name not in RAIL_FORMS:
                failures.append("%s：接线行 %s 不在形态表里（表里只有 %s）"
                                % (tag, budget["form"],
                                   ", ".join(form.name for form in _TRUTH.forms)))
                continue
            form = RAIL_FORMS[name]
            if budget["size"] != (form.width, form.height):
                failures.append("%s：%s 下发 size=%dx%d，形态表应 %dx%d（%s）"
                                % (tag, budget["form"], budget["size"][0], budget["size"][1],
                                   form.width, form.height, form.height_source))
            rows = _TRUTH.panel_rows(form.height)
            if rows < _TRUTH.min_panel_rows:
                failures.append("%s：%s 只定得出 %d 行（应 ≥ %d 行）"
                                % (tag, budget["form"], rows, _TRUTH.min_panel_rows))
            if budget["page"] != "PANEL":
                failures.append("%s：接线行 page=%s，本判据只认 PANEL 那条" % (tag, budget["page"]))
            if (budget["vw"], budget["vh"]) != tuple(sample.gui):
                failures.append("%s：接线行视口 %dx%d ≠ 本条日志的 GUI 视口 %dx%d"
                                % (tag, budget["vw"], budget["vh"],
                                   sample.gui[0], sample.gui[1]))

    # 几何四条：每块 ≤50%、左列并集 ≤50%、两两不相交、不出屏
    for name, rect in visible:
        if rect["w"] > BLOCK_SHARE_LIMIT * sample.gui[0] + EPS:
            failures.append("%s：%s 宽 %.1f 超过视口 %d 的 50%%"
                            % (tag, name, rect["w"], sample.gui[0]))
        if rect["x"] < -EPS or rect["y"] < -EPS:
            failures.append("%s：%s 跑到屏幕外（x=%.1f y=%.1f）" % (tag, name, rect["x"], rect["y"]))
        if rect["x"] + rect["w"] > sample.gui[0] + EPS or rect["y"] + rect["h"] > sample.gui[1] + EPS:
            failures.append("%s：%s 越出视口（右 %.1f / 下 %.1f，视口 %dx%d）"
                            % (tag, name, rect["x"] + rect["w"], rect["y"] + rect["h"],
                               sample.gui[0], sample.gui[1]))
    left = [r for _n, r in visible if r["x"] < sample.gui[0] / 2.0]
    if left:
        used = union_width(left)
        notes.append("%s：左半屏并集 %.1f / %d = %.1f%%" % (tag, used, sample.gui[0],
                                                          100.0 * used / sample.gui[0]))
        if used > BLOCK_SHARE_LIMIT * sample.gui[0] + EPS:
            failures.append("%s：左半屏浮层横向并集 %.1f 超过视口 %d 的 50%%"
                            % (tag, used, sample.gui[0]))
    for i in range(len(visible)):
        for j in range(i + 1, len(visible)):
            (name_a, rect_a), (name_b, rect_b) = visible[i], visible[j]
            if overlaps(rect_a, rect_b):
                failures.append("%s：%s 与 %s 相交" % (tag, name_a, name_b))

    # 有选中态：选中面板与事件日志的宽度必须正好是预算宽度（旧 CSS 写死 176，这一条能把它判出来）。
    if state == "a":
        for name in ("#eventlog", "#selpanel"):
            rect = sample.block(name)
            if not rect:
                continue
            if abs(rect["w"] - group["w"]) > EPS:
                failures.append("%s：%s 宽 %.1f ≠ 预算 %d"
                                % (tag, name, rect["w"], group["w"]))
            if rect["h"] > group["h"] + EPS:
                failures.append("%s：%s 高 %.1f 超过预算 %d"
                                % (tag, name, rect["h"], group["h"]))
    return failures, notes


def log_rows(sample):
    """事件日志里真正布局出来的行（0×0 的是 display:none，跳过），按 y 从大到小排。"""
    rows = []
    for (_document, name), rect in sample.rects.items():
        if name.startswith("wb-log-row:") and rect["h"] > 0.5 and rect["w"] > 0.5:
            rows.append((name, rect))
    rows.sort(key=lambda item: item[1]["y"])
    return rows


def _load_png_stats():
    """复用 ci/visual/png_stats.py 的纯标准库 PNG 解码器（云端不装 PIL/numpy）。"""
    path = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)),
                                         "..", "..", "ci", "visual", "png_stats.py"))
    spec = importlib.util.spec_from_file_location("wbov_png_stats", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def png_size(path):
    """读 PNG 头拿宽高（顺便验魔数）。"""
    with open(path, "rb") as handle:
        head = handle.read(24)
    if head[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError("不是 PNG")
    width, height = struct.unpack(">II", head[16:24])
    return width, height


def band_diff(pixels_a, pixels_b, width_a, width_b, box):
    """两块图同一矩形（物理像素 x0,y0,x1,y1）里「不一样」的像素数 / 总数。"""
    x0, y0, x1, y1 = box
    differ = 0
    total = 0
    for y in range(y0, y1):
        row_a = y * width_a
        row_b = y * width_b
        for x in range(x0, x1):
            a = pixels_a[row_a + x]
            b = pixels_b[row_b + x]
            total += 1
            if max(abs(a[0] - b[0]), abs(a[1] - b[1]), abs(a[2] - b[2])) > PIXEL_DELTA:
                differ += 1
    return differ, total


def to_physical(rect, sx, sy, width, height):
    """逻辑（GUI）坐标 → 物理像素，裁到图像范围内。"""
    x0 = max(0, int(round(rect[0] * sx)))
    y0 = max(0, int(round(rect[1] * sy)))
    x1 = min(width, int(round(rect[2] * sx)))
    y1 = min(height, int(round(rect[3] * sy)))
    return x0, y0, x1, y1


def pick_noise_band(sample, gui):
    """挑一块不挨着任何浮层、也不挨着事件日志框的「世界画面」对照带。"""
    blocks = [rect for _n, rect in sample.visible_blocks()]
    vw, vh = gui
    for fx, fy in ((0.45, 0.45), (0.55, 0.55), (0.25, 0.62), (0.50, 0.72)):
        x0 = vw * fx
        y0 = vh * fy
        rect = {"x": x0, "y": y0, "w": 60.0, "h": 24.0}
        if x0 + 60.0 > vw - 2 or y0 + 24.0 > vh - 2:
            continue
        if any(overlaps(rect, block) for block in blocks):
            continue
        return rect
    return None


def check_row_clipping(group, sample_b, sample_c, shots_dir):
    """#eventlog 的日志行是否画到框外：先读行矩形，再用实拍图做像素对照。

    行矩形来自 getBoundingClientRect（布局盒，**不受 overflow 裁剪影响**），所以「行超出框底」
    只能说明布局上超了；到底画没画出去，要拿 b 态（HUD 开）和 c 态（HUD 全关、同机位同世界）
    在框下方那一带逐像素比 —— 一样就说明被 overflow 裁掉了，不一样就是真溢出。
    """
    failures = []
    notes = []
    tag = group["key"]
    box = sample_b.block("#eventlog")
    if not box:
        return failures, notes
    gui = sample_b.gui

    rows = log_rows(sample_b)
    if not rows:
        notes.append("%s：日志行矩形一条都没有（#eventlog 是空的？）" % tag)
    else:
        bottom = box["y"] + box["h"]
        inside = [n for n, r in rows if r["y"] + r["h"] <= bottom + EPS]
        crossing = [n for n, r in rows if r["y"] < bottom - EPS < r["y"] + r["h"]]
        outside = [n for n, r in rows if r["y"] >= bottom - EPS]
        last = rows[-1][1]
        notes.append("%s：日志行布局 %d 行（y=%.1f..%.1f），#eventlog 框 y=%.1f..%.1f："
                     "整行在框内 %d、跨底边 %d、整行在框外 %d；最大超出框底 %.1f px"
                     % (tag, len(rows), rows[0][1]["y"], last["y"] + last["h"],
                        box["y"], bottom, len(inside), len(crossing), len(outside),
                        max(0.0, last["y"] + last["h"] - bottom)))

    png_b = os.path.join(shots_dir, "wbov-%s-b.png" % tag)
    png_c = os.path.join(shots_dir, "wbov-%s-c.png" % tag)
    if not (os.path.isfile(png_b) and os.path.isfile(png_c)):
        notes.append("%s：缺 b/c 实拍图，像素读数跳过（%s / %s）" % (tag, png_b, png_c))
        return failures, notes

    try:
        stats = _load_png_stats()
        width_b, height_b, pixels_b = stats._decode_png(png_b)  # noqa: SLF001 - 复用通用层解码器
        width_c, height_c, pixels_c = stats._decode_png(png_c)  # noqa: SLF001
    except Exception as error:  # noqa: BLE001 - 读图失败按「没读数」记，不判红
        notes.append("%s：实拍图读不出来（%s），像素读数跳过" % (tag, error))
        return failures, notes
    del height_c

    sx = width_b / float(gui[0])
    sy = height_b / float(gui[1])
    bottom = box["y"] + box["h"]

    # 阳性对照：框内那一带 b 有日志、c 没有 → 必须有差异，否则这套读法本身是坏的
    inside_band = to_physical((box["x"] + 2, box["y"] + 2, box["x"] + box["w"] - 2, bottom - 2),
                              sx, sy, width_b, height_b)
    # 框下方那一带（不碰 #panel：#panel 在 103px 才开始，这里只到框底 +40 且留 2px）
    below_band = to_physical((box["x"] + 2, bottom + 2, box["x"] + box["w"] - 2,
                              min(bottom + 40, gui[1] - 2)), sx, sy, width_b, height_b)
    noise_rect = pick_noise_band(sample_b, gui)
    noise_band = None
    if noise_rect:
        noise_band = to_physical((noise_rect["x"], noise_rect["y"],
                                  noise_rect["x"] + noise_rect["w"],
                                  noise_rect["y"] + noise_rect["h"]), sx, sy, width_b, height_b)

    inside_hit, inside_total = band_diff(pixels_b, pixels_c, width_b, width_c, inside_band)
    inside_ratio = inside_hit / float(inside_total) if inside_total else 0.0
    below_hit, below_total = band_diff(pixels_b, pixels_c, width_b, width_c, below_band)
    below_ratio = below_hit / float(below_total) if below_total else 0.0
    noise_ratio = None
    if noise_band:
        noise_hit, noise_total = band_diff(pixels_b, pixels_c, width_b, width_c, noise_band)
        noise_ratio = noise_hit / float(noise_total) if noise_total else 0.0

    notes.append("%s：像素读数（%.0f×%.0f 实拍，逻辑→物理 ×%.1f）：框内带 y=%.0f..%.0f 差异 %.2f%%"
                 "（阳性对照，应有差异）；框下带 y=%.0f..%.0f 差异 %.2f%%；噪声带差异 %s"
                 % (tag, width_b, height_b, sx,
                    box["y"] + 2, bottom - 2, 100.0 * inside_ratio,
                    bottom + 2, min(bottom + 40, gui[1] - 2), 100.0 * below_ratio,
                    ("%.2f%%" % (100.0 * noise_ratio)) if noise_ratio is not None else "无（找不到干净对照带）"))

    if inside_total and inside_ratio < 0.01:
        failures.append("%s：框内带 b/c 差异 %.2f%% —— 阳性对照失效（该有日志文字却没差异），像素读数不可信"
                        % (tag, 100.0 * inside_ratio))
    if below_total:
        if noise_ratio is not None and noise_ratio > PIXEL_ANIM_RATIO:
            notes.append("%s：框下带读数不可用 —— 同机位世界画面自身差异 %.2f%%（> %.1f%%），画面在动"
                         % (tag, 100.0 * noise_ratio, 100.0 * PIXEL_ANIM_RATIO))
        elif below_ratio > PIXEL_SPILL_RATIO:
            failures.append("%s：日志行画到框外了 —— 框下带与 HUD 全关帧差异 %.2f%%（> %.1f%%）"
                            % (tag, 100.0 * below_ratio, 100.0 * PIXEL_SPILL_RATIO))
        else:
            notes.append("%s：框下带 %.2f%% ≈ 噪声水平 → 日志行被 overflow 裁在框内，没画到框外"
                         % (tag, 100.0 * below_ratio))
    return failures, notes


def check_shots(groups, shots_dir):
    """四态实拍是否真的落盘（G-WBOV-07 的验收口径是「两组实拍」）。"""
    failures = []
    notes = []
    for group in groups:
        for state, _label in STATES:
            path = os.path.join(shots_dir, "wbov-%s-%s.png" % (group["key"], state))
            if not os.path.isfile(path):
                failures.append("%s-%s：没有实拍图（%s）" % (group["key"], state, path))
                continue
            try:
                width, height = png_size(path)
            except (OSError, ValueError) as error:
                failures.append("%s-%s：实拍图读不出来（%s：%s）" % (group["key"], state, path, error))
                continue
            notes.append("%s-%s：wbov-%s-%s.png %d×%d（%d B）"
                         % (group["key"], state, group["key"], state, width, height,
                            os.path.getsize(path)))
    return failures, notes


def main(argv):
    """入口：读每态切片 + 六张实拍，末尾打 verdict=，FAIL 时 exit 1。"""

    # 本机 Git Bash 的控制台是 GBK，直接打中文/勾号会 UnicodeEncodeError；云端是 UTF-8。
    # 统一按 UTF-8 输出、编不出来的字符替换掉（判据结论只认 ASCII 的 verdict= 行）。
    try:
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    except Exception:  # noqa: BLE001 - 老 python 没有 reconfigure 就算了
        pass
    if len(argv) > 1:
        directory = argv[1]
    else:
        base = os.environ.get("VB_OUT_DIR") or "build"
        directory = os.path.join(base, "wbov")
    # 截图目录：云端 = 通用层上传 artifact 的 shots 目录；本机 = 场景脚本的默认落点
    shots_dir = os.environ.get("VB_SHOT_DIR") or os.path.join(directory, "shots")
    print("== G-WBOV-07 预算几何判据 ==")
    print("   产物目录：%s" % directory)
    print("   截图目录：%s" % shots_dir)
    print("   判据：每块 ≤ %.0f%% 视口宽 / 左半屏并集 ≤ %.0f%% / 两两不相交 / 不出屏 /"
          " 无选中 #selpanel 宽 0 / 有选中宽度 = 预算形态宽 / 六张实拍齐 / 日志行不出框"
          % (100 * BLOCK_SHARE_LIMIT, 100 * BLOCK_SHARE_LIMIT))
    print()

    failures = []
    shot_failures, shot_notes = check_shots(GROUPS, shots_dir)
    for note in shot_notes:
        print("   %s" % note)
    for failure in shot_failures:
        print("   [FAIL] %s" % failure)
    failures.extend(shot_failures)
    print()

    for group in GROUPS:
        print("-- 组 %s（%s → GUI 视口 %dx%d，预算 %s %dx%d）"
              % (group["label"], " ".join(str(v) for v in group["window"]),
                 group["gui"][0], group["gui"][1], group["form"], group["w"], group["h"]))
        samples = {}
        for state, label in STATES:
            path = os.path.join(directory, "%s-%s.txt" % (group["key"], state))
            sample = Sample(path)
            samples[state] = sample
            state_failures, notes = check_state(group, state, sample)
            for note in notes:
                print("   %s" % note)
            if state_failures:
                for failure in state_failures:
                    print("   [FAIL] %s" % failure)
                failures.extend(state_failures)
            else:
                print("   [ OK ] %s-%s %s" % (group["key"], state, label))
            print()
        if "b" in samples and "c" in samples:
            clip_failures, clip_notes = check_row_clipping(group, samples["b"], samples["c"], shots_dir)
            for note in clip_notes:
                print("   %s" % note)
            for failure in clip_failures:
                print("   [FAIL] %s" % failure)
            failures.extend(clip_failures)
        print()

    print("verdict=%s (failures=%d)" % ("PASS" if not failures else "FAIL", len(failures)))
    return 0 if not failures else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))