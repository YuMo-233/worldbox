#!/usr/bin/env python3
"""Item 117：判 /worldbox ui rects 的探针输出（G176 / G177 / G180 的读数来源）。

用法：
    python tools/uiscale_check.py <rects-*.txt> [--expect-vw 512 --expect-vh 288]

判三件事：
  1. 每个 HUD 文档的 vw×vh 必须等于同一批 RECT-BEGIN 里的 gui=WxH（±2），
     给了 --expect-* 时还要等于期望的 GUI 视口。
  2. 可见元素不许越界：x ≥ -0.5、y ≥ -0.5、x+w ≤ vw+0.5、y+h ≤ vh+0.5。
  3. 四个浮层根（#status/#panel/#eventlog/#selpanel，跨文档一起算）两两不相交（重叠 ≤ 0.5px）。
     宽或高为 0 的元素是 wb-hidden，直接跳过。
  4. 事件日志给底部留给 yumoai 的 LLM 聊天面板（贴 left:10/bottom:10、宽 380、小视口高 ≤ 100）：
     - vh >= 400：日志整块必须在面板上方，即 y+h <= vh - 110（10px 边距 + 100 面板高）；
     - vh <  400：判据放宽成 y+h <= vh - 100（矮视口另有一套 5 行布局贴状态条，见 hud.css）。
"""
import argparse
import re
import sys

BEGIN = re.compile(r"RECT-BEGIN guiScale=(\d+) window=(\d+)x(\d+) gui=(\d+)x(\d+)")
VIEW = re.compile(r"RECT-VIEW doc=(\S+) vw=(\d+) vh=(\d+)")
RECT = re.compile(r"RECT doc=(\S+) el=(\S+) x=(-?[\d.]+) y=(-?[\d.]+) w=([\d.]+) h=([\d.]+)")
ROOTS = ("#status", "#panel", "#eventlog", "#selpanel")
LOG_ROOT = "#eventlog"
# yumoai 的 LLM 聊天 HUD：贴 left:10 / bottom:10，小视口高度收到 <= 100 CSS px（协调者 2026-12-07 定）。
LLM_PANEL_BOTTOM_MARGIN = 10
LLM_PANEL_HEIGHT = 100
EPS = 0.5


def parse(path):
    """把一份探针输出解析成 (begin, views, rects)，供 uiscale_summary 复用。"""
    begin = None
    views = []
    rects = []
    for line in open(path, encoding="utf-8", errors="replace"):
        m = BEGIN.search(line)
        if m:
            begin = tuple(int(x) for x in m.groups())
            continue
        m = VIEW.search(line)
        if m:
            views.append((m.group(1), int(m.group(2)), int(m.group(3))))
            continue
        m = RECT.search(line)
        if m:
            rects.append((m.group(1), m.group(2), *(float(x) for x in m.groups()[2:])))
    return begin, views, rects


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("path")
    ap.add_argument("--expect-vw", type=int, default=None)
    ap.add_argument("--expect-vh", type=int, default=None)
    args = ap.parse_args()

    begin, views, rects = parse(args.path)
    if begin is None:
        print("FAIL 没有 RECT-BEGIN：探针没跑？")
        return 1

    gui_scale, win_w, win_h, gui_w, gui_h = begin
    print(f"BEGIN guiScale={gui_scale} window={win_w}x{win_h} gui={gui_w}x{gui_h}")

    fails = []
    if not views:
        fails.append("没有 RECT-VIEW：一个 HUD 文档都没打开")

    # 1. 视口
    for doc, vw, vh in views:
        ok_gui = abs(vw - gui_w) <= 2 and abs(vh - gui_h) <= 2
        line = f"VIEW {doc} vw={vw} vh={vh} vs gui={gui_w}x{gui_h} {'OK' if ok_gui else 'MISMATCH'}"
        if not ok_gui:
            fails.append(f"{doc} 视口 {vw}x{vh} != {gui_w}x{gui_h}")
        if args.expect_vw is not None:
            ok_exp = abs(vw - args.expect_vw) <= 1 and abs(vh - args.expect_vh) <= 1
            line += f" | expect {args.expect_vw}x{args.expect_vh} {'OK' if ok_exp else 'MISMATCH'}"
            if not ok_exp:
                fails.append(f"{doc} 视口 {vw}x{vh} != 期望 {args.expect_vw}x{args.expect_vh}")
        print(line)

    # 2. 越界
    viewport = {}
    for doc, vw, vh in views:
        viewport[doc] = (vw, vh)
    checked = 0
    for doc, label, x, y, w, h in rects:
        if w <= 0 or h <= 0:
            continue
        vw, vh = viewport.get(doc, (gui_w, gui_h))
        checked += 1
        bad = []
        if x < -EPS:
            bad.append(f"x={x}")
        if y < -EPS:
            bad.append(f"y={y}")
        if x + w > vw + EPS:
            bad.append(f"right={x + w:.1f}>{vw}")
        if y + h > vh + EPS:
            bad.append(f"bottom={y + h:.1f}>{vh}")
        if bad:
            fails.append(f"{doc} {label} 越界 {' '.join(bad)} (w={w} h={h}, 视口 {vw}x{vh})")
    print(f"BOUNDS 检查了 {checked} 个可见元素，越界 {sum(1 for f in fails if '越界' in f)} 个")

    # 3. 浮层根两两不相交
    roots = [(doc, label, x, y, w, h) for doc, label, x, y, w, h in rects
             if label in ROOTS and w > EPS and h > EPS]
    overlaps = 0
    for i in range(len(roots)):
        for j in range(i + 1, len(roots)):
            d1, l1, x1, y1, w1, h1 = roots[i]
            d2, l2, x2, y2, w2, h2 = roots[j]
            ox = min(x1 + w1, x2 + w2) - max(x1, x2)
            oy = min(y1 + h1, y2 + h2) - max(y1, y2)
            if ox > EPS and oy > EPS:
                overlaps += 1
                fails.append(f"{l1}({d1}) 与 {l2}({d2}) 相交 {ox:.1f}x{oy:.1f}px")
    print("ROOTS " + ", ".join(f"{l}[{d1.split('/')[-1]}]={x:.0f},{y:.0f},{w:.0f},{h:.0f}"
                               for d1, l, x, y, w, h in roots))
    print(f"OVERLAP 可见根 {len(roots)} 个，相交 {overlaps} 对")

    # 4. 底部留给 LLM 聊天面板
    logs = [(doc, x, y, w, h) for doc, label, x, y, w, h in rects
            if label == LOG_ROOT and w > EPS and h > EPS]
    if not logs:
        fails.append("找不到可见的 #eventlog：事件日志没开？")
    for doc, x, y, w, h in logs:
        vw, vh = viewport.get(doc, (gui_w, gui_h))
        budget = LLM_PANEL_BOTTOM_MARGIN + LLM_PANEL_HEIGHT if vh >= 400 else LLM_PANEL_HEIGHT
        limit = vh - budget
        ok = y + h <= limit + EPS
        print(f"LLM-ROOM {doc} 日志底边={y + h:.1f} 允许<={limit} (vh={vh}, 预留 {budget}) "
              f"{'OK' if ok else 'INTRUDE'}")
        if not ok:
            fails.append(f"{doc} 事件日志底边 {y + h:.1f} 压进 LLM 面板保留区（上限 {limit}，vh={vh}）")

    if fails:
        for f in fails:
            print("FAIL " + f)
        return 1
    print("PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())
