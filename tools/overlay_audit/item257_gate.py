#!/usr/bin/env python3
"""Item 257 判据：小视口（GUI 视口 427×240）下的城市面板 / 事件日志。

只读场景脚本落盘的 RECT 切片（$VB_OUT_DIR/wbov/<组>-<态>.txt：AuiHud 的预算接线行
`page=… vw=… vh=… form=… size=…` + `/worldbox ui rects` 的 RECT 块）和两张实拍 PNG，
不读像素内容，只查「是否整行」这件事在几何上的表现。

判据（组 g1 = 854×480 + guiScale 2 → 视口 427×240）：
  1. 预算落点必须是 form-rail-small 152x63 —— 小视口上限 0.38×427=162 / 0.30×240=72
     下，176 宽的 rail-full/rail-compact 都装不下，rail-narrow 140×44 只够 2 行。
  2. #eventlog 左锚点 x=6、顶边 = 30 + 63 = 93、宽 = 152。
  3. 日志只画装得下的整行：行数 ≤ floor((框高 − 19) / 11) = 4，且每行都在框内
     （y ≥ 框顶 − 1、y + h ≤ 框底 + 1）—— 半行会表现为行底越框。
  4. 选中城市时 #selpanel 也按同一档位定宽 152；无选中时 #selpanel 不占位。
  5. 实拍图两态都在（wbov-g1-a 有选中、wbov-g1-b 无选中）。

末尾一行 `verdict=PASS|FAIL (failures=N)` 才是判据，FAIL 时 exit 1。
用法：item257_gate.py [--rect-dir 目录] [--shots 目录]
"""
import argparse
import re
import sys
from pathlib import Path

BEGIN_RE = re.compile(r"RECT-BEGIN guiScale=(\d+) window=(\d+)x(\d+) gui=(\d+)x(\d+)")
RECT_RE = re.compile(r"RECT doc=(\S+) el=(\S+) x=(-?[\d.]+) y=(-?[\d.]+) w=([\d.]+) h=([\d.]+)")
BUDGET_RE = re.compile(r"page=(\w+) vw=(\d+) vh=(\d+) form=(form-[\w-]+) size=(\d+)x(\d+)")

# g1：854×480 + guiScale 2；OverlayBudget 的小视口上限 RAIL 0.38 / 0.30。
GUI = (427, 240)
FORM = "form-rail-small"
FORM_W, FORM_H = 152, 63
LOG_X = 6.0
LOG_TOP = 30.0 + FORM_H          # hud.css .wb-log: top: calc(30px + --wb-ov-h)
ROW_HEIGHT = 11
PANEL_CHROME = 19
MAX_ROWS = (FORM_H - PANEL_CHROME) // ROW_HEIGHT   # 4
TOL = 2.0


def load(path):
    """读一份切片，返回 (rects, budget)；rects 取最后一个 RECT-BEGIN 块里的同名元素。"""
    if not path.exists():
        return None, None
    text = path.read_text(encoding="utf-8", errors="replace")
    rects = {}
    in_block = False
    budget = None
    for line in text.splitlines():
        if BEGIN_RE.search(line):
            rects = {}
            in_block = True
            continue
        m = RECT_RE.search(line)
        if m and in_block:
            rects[m.group(2)] = {"x": float(m.group(3)), "y": float(m.group(4)),
                                 "w": float(m.group(5)), "h": float(m.group(6))}
            continue
        b = BUDGET_RE.search(line)
        if b:
            budget = {"page": b.group(1), "vw": int(b.group(2)), "vh": int(b.group(3)),
                      "form": b.group(4), "size": "%sx%s" % (b.group(5), b.group(6))}
    return rects, budget


def rows_of(rects):
    rows = [(n, r) for n, r in rects.items()
            if n.startswith("wb-log-row:") and r["w"] > 0.5 and r["h"] > 0.5]
    rows.sort(key=lambda item: item[1]["y"])
    return rows


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--rect-dir", default="build/wbov")
    ap.add_argument("--shots", default="")
    args = ap.parse_args()

    rect_dir = Path(args.rect_dir)
    shots = Path(args.shots) if args.shots else rect_dir / "shots"
    failures = []
    notes = []

    # 态 a：事件日志开 + 有选中（城市面板 + 日志同框）
    rects_a, budget = load(rect_dir / "g1-a.txt")
    if rects_a is None:
        failures.append("g1-a 切片不存在（%s）" % (rect_dir / "g1-a.txt"))
        rects_a = {}
    if budget is None:
        failures.append("g1-a 切片里没有预算接线行（AuiHud 没下发？）")
    else:
        notes.append("预算接线：%s vw=%d vh=%d form=%s size=%s"
                     % (budget["page"], budget["vw"], budget["vh"], budget["form"], budget["size"]))
        if (budget["vw"], budget["vh"]) != GUI:
            failures.append("g1 视口 %dx%d ≠ 427x240（窗口/缩放没落对）"
                            % (budget["vw"], budget["vh"]))
        if budget["form"] != FORM or budget["size"] != "%dx%d" % (FORM_W, FORM_H):
            failures.append("小视口落点 %s %s ≠ %s %dx%d"
                            % (budget["form"], budget["size"], FORM, FORM_W, FORM_H))

    log = rects_a.get("#eventlog")
    if not log:
        failures.append("态 a 读不到 #eventlog 矩形")
        log = None
    else:
        notes.append("#eventlog x=%.1f y=%.1f w=%.1f h=%.1f" % (log["x"], log["y"], log["w"], log["h"]))
        if abs(log["x"] - LOG_X) > TOL:
            failures.append("#eventlog 左锚点 x=%.1f ≠ %.1f" % (log["x"], LOG_X))
        if abs(log["y"] - LOG_TOP) > TOL:
            failures.append("#eventlog 顶边 y=%.1f ≠ %.1f" % (log["y"], LOG_TOP))
        if abs(log["w"] - FORM_W) > TOL:
            failures.append("#eventlog 宽 %.1f ≠ 预算 %d" % (log["w"], FORM_W))
        if log["h"] > FORM_H + TOL:
            failures.append("#eventlog 高 %.1f 超过预算 %d" % (log["h"], FORM_H))

    rows = rows_of(rects_a)
    notes.append("态 a 布局出来的行：%d 行（预算最多 %d 行）" % (len(rows), MAX_ROWS))
    if len(rows) > MAX_ROWS:
        failures.append("画了 %d 行，超过能装下的 %d 行" % (len(rows), MAX_ROWS))
    if len(rows) < 1:
        failures.append("一行都没画出来")
    if log and rows:
        top, bottom = log["y"], log["y"] + log["h"]
        for name, r in rows:
            if r["y"] < top - 1.0:
                failures.append("%s 从框外开始（y=%.1f < 框顶 %.1f）" % (name, r["y"], top))
            if r["y"] + r["h"] > bottom + 1.0:
                failures.append("%s 画到框底外（y+h=%.1f > 框底 %.1f）"
                                % (name, r["y"] + r["h"], bottom))

    sel = rects_a.get("#selpanel")
    if not sel or sel["w"] <= 0.5:
        failures.append("态 a 有选中城市，但 #selpanel 没有宽度")
    else:
        notes.append("#selpanel x=%.1f y=%.1f w=%.1f h=%.1f" % (sel["x"], sel["y"], sel["w"], sel["h"]))
        if abs(sel["w"] - FORM_W) > TOL:
            failures.append("#selpanel 宽 %.1f ≠ 预算 %d" % (sel["w"], FORM_W))
        if sel["h"] > FORM_H + TOL:
            failures.append("#selpanel 高 %.1f 超过预算 %d" % (sel["h"], FORM_H))

    # 态 b：事件日志开 + 无选中
    rects_b, _budget_b = load(rect_dir / "g1-b.txt")
    if rects_b is None:
        failures.append("g1-b 切片不存在")
        rects_b = {}
    sel_b = rects_b.get("#selpanel")
    if sel_b and sel_b["w"] > 0.5:
        failures.append("态 b 无选中，#selpanel 却还占 %.1f 宽" % (sel_b["w"]))
    log_b = rects_b.get("#eventlog")
    if not log_b or log_b["w"] <= 0.5:
        failures.append("态 b 读不到 #eventlog")
    else:
        notes.append("态 b #eventlog w=%.1f h=%.1f" % (log_b["w"], log_b["h"]))

    # 实拍图
    for name in ("wbov-g1-a.png", "wbov-g1-b.png"):
        png = shots / name
        size = png.stat().st_size if png.exists() else 0
        if size < 10000:
            failures.append("实拍图 %s 缺失或过小（%d 字节）" % (name, size))
        else:
            notes.append("实拍图 %s %d 字节" % (name, size))

    for n in notes:
        print("  " + n)
    if failures:
        print("== 判据：FAIL ==")
        for f in failures:
            print("FAIL " + f)
        print("verdict=FAIL (failures=%d)" % len(failures))
        return 1
    print("PASS 小视口（427×240）落点 %s %dx%d，事件日志只画整行（≤%d 行），城市面板同档定宽"
          % (FORM, FORM_W, FORM_H, MAX_ROWS))
    print("verdict=PASS (failures=0)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
