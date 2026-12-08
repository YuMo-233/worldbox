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

import os
import re
import sys

# 单块占宽上限：规格 L80 的「合计占宽 ≤ 视口 50%」，按审计口径落成单块占宽（见报告）。
BLOCK_SHARE_LIMIT = 0.50
# 取整余量：AUI 的 getBoundingClientRect 给一位小数，视口/窗口尺寸是整数。
EPS = 1.5

BEGIN_RE = re.compile(r"RECT-BEGIN guiScale=(\d+) window=(\d+)x(\d+) gui=(\d+)x(\d+)")
RECT_RE = re.compile(r"RECT doc=(\S+) el=(\S+) x=(-?[\d.]+) y=(-?[\d.]+) w=(-?[\d.]+) h=(-?[\d.]+)")
# AuiHud.applyOverlayBudget 的接线行（ASCII 字段部分，日志正文是中文，这里只认 ASCII）
BUDGET_RE = re.compile(r"page=(\w+) vw=(\d+) vh=(\d+) form=(form-[\w-]+) size=(\d+)x(\d+)")

# 两组窗口与它们对应的预算落点（OverlayBudget.Kind.RAIL 的形态表 + 小视口上限）：
#   g1 854×480@2 → 视口 427×240，小视口（423<512 / 240<300）→ rail-narrow 140×44
#   g2 1536×864@3 → 视口 512×288，小视口（288<300）→ rail-compact 176×73
GROUPS = [
    {"key": "g1", "label": "854x480@gui2", "window": (854, 480), "gui": (427, 240),
     "form": "rail-narrow", "w": 140, "h": 44},
    {"key": "g2", "label": "1536x864@gui3", "window": (1536, 864), "gui": (512, 288),
     "form": "rail-compact", "w": 176, "h": 73},
]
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
        want_size = (group["w"], group["h"])
        want_form = "form-" + group["form"]
        forms = {(b["form"], b["size"]) for b in sample.budgets}
        if (want_form, want_size) not in forms:
            failures.append("%s：客户端没有按预算下发 %s %dx%d（日志里的接线行：%s）"
                            % (tag, want_form, want_size[0], want_size[1],
                               sorted(forms) if forms else "无"))
        else:
            notes.append("%s：预算接线行 %s size=%dx%d" % (tag, want_form, want_size[0], want_size[1]))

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

    # 有选中态：宽度必须正好是预算宽度（旧 CSS 写死 176，这一条能把它判出来）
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


def main(argv):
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
    print("== G-WBOV-07 预算几何判据 ==")
    print("   产物目录：%s" % directory)
    print("   判据：每块 ≤ %.0f%% 视口宽 / 左半屏并集 ≤ %.0f%% / 两两不相交 / 不出屏 /"
          " 无选中 #selpanel 宽 0 / 有选中宽度 = 预算形态宽"
          % (100 * BLOCK_SHARE_LIMIT, 100 * BLOCK_SHARE_LIMIT))
    print()

    failures = []
    for group in GROUPS:
        print("-- 组 %s（%s → GUI 视口 %dx%d，预算 %s %dx%d）"
              % (group["label"], " ".join(str(v) for v in group["window"]),
                 group["gui"][0], group["gui"][1], group["form"], group["w"], group["h"]))
        for state, label in STATES:
            path = os.path.join(directory, "%s-%s.txt" % (group["key"], state))
            sample = Sample(path)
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
        print()

    print("verdict=%s (failures=%d)" % ("PASS" if not failures else "FAIL", len(failures)))
    return 0 if not failures else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))