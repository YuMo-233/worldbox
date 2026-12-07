#!/usr/bin/env python3
"""Item 117：判 /worldbox ui rects 的探针输出（G176 / G177 / G180 的读数来源）。

用法：
    python tools/uiscale_check.py <rects-*.txt> [--expect-vw 512 --expect-vh 288]
    python tools/uiscale_check.py --selftest   # 合成矩形离线自测（item 137，不起实例）

判七件事：
  1. 每个 HUD 文档的 vw×vh 必须等于同一批 RECT-BEGIN 里的 gui=WxH（±2），
     给了 --expect-* 时还要等于期望的 GUI 视口。
  2. 可见元素不许越界：x ≥ -0.5、y ≥ -0.5、x+w ≤ vw+0.5、y+h ≤ vh+0.5。
  3. 四个浮层根（#status/#panel/#eventlog/#selpanel，跨文档一起算）两两不相交（重叠 ≤ 0.5px）。
     宽或高为 0 的元素是 wb-hidden，直接跳过。
  4. 事件日志给底部留给 yumoai 的 LLM 聊天面板（贴 left:10/bottom:10、宽 380、小视口高 ≤ 100）：
     - vh >= 400：日志整块必须在面板上方，即 y+h <= vh - 110（10px 边距 + 100 面板高）；
     - vh <  400：判据放宽成 y+h <= vh - 100（矮视口另有一套 5 行布局贴状态条，见 hud.css）。
  5. 水平居中（item 137，vh >= 400 主档硬判）：#eventlog 左右边距差 <= 2px。
     vh < 400 矮档豁免：矮档左右分列布局，居中会撞右侧 #selpanel（见 hud.css 文件头）。
  6. 准星区（屏幕中心 ±24px 方块，矩形相交判）内不得有日志面板，全档硬判。
     矮档 left:8 时日志右缘 184 < 准星方块左缘 vw/2-24（vw>=416），自动过；
     vw=320 地板档会相交，属 item 117 既有边界（无实测档）。
  7. 与「视角被强制」横幅不相交（SandboxHud.renderForcedBanner：GUI 坐标 y 34..46、
     水平居中，forced 调试态才画）。横幅与面板都居中，水平方向必相交，只判垂直。
     vh < 400 矮档豁免：横幅带 + 准星带 + 5 行面板 + LLM 预算在矮档排不开
     （12+48+100+22 = 182 > vh-73，240 档可用 167），AUI 层级在横幅之上，
     实机表现是横幅那 12px 文案被日志遮住，非交互故障。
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
# item 137：主档水平居中 + 不压准星 + 不压顶部「视角被强制」横幅。
LOG_CENTER_MAX_DELTA = 2      # 左右边距差 <= 2px
CROSSHAIR_HALF = 24           # 准星区 = 屏幕中心 ±24px 方块
FORCED_BANNER_TOP = 34        # SandboxHud: y = MARGIN(6) + LINE_HEIGHT(10)*3，底色块 y-2 起
FORCED_BANNER_BOTTOM = 46     # …到 y + LINE_HEIGHT(10)
CENTER_BANNER_MIN_VH = 400    # 居中/横幅判据的主档下限；矮档豁免原因见 docstring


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


def check_center(x, w, vw):
    """item 137 判据 5：左右边距差 <= 2px。返回 (ok, msg)。"""
    left_margin, right_margin = x, vw - (x + w)
    delta = abs(left_margin - right_margin)
    return (delta <= LOG_CENTER_MAX_DELTA + EPS,
            f"左边距={left_margin:.1f} 右边距={right_margin:.1f} 差={delta:.1f}")


def check_crosshair(x, y, w, h, vw, vh):
    """item 137 判据 6：面板与准星方块（屏幕中心 ±24px）不相交（重叠 <= EPS）。"""
    cx0, cx1 = vw / 2 - CROSSHAIR_HALF, vw / 2 + CROSSHAIR_HALF
    cy0, cy1 = vh / 2 - CROSSHAIR_HALF, vh / 2 + CROSSHAIR_HALF
    ox = min(x + w, cx1) - max(x, cx0)
    oy = min(y + h, cy1) - max(y, cy0)
    return (not (ox > EPS and oy > EPS),
            f"准星方块=[{cx0:.1f},{cy0:.1f}..{cx1:.1f},{cy1:.1f}] "
            f"面板=[{x:.1f},{y:.1f}..{x + w:.1f},{y + h:.1f}] 重叠 x={ox:.1f} y={oy:.1f}")


def check_banner(y, h):
    """item 137 判据 7：面板与横幅带 [34,46] 垂直不相交（两者都居中，水平必相交，不判）。"""
    oy = min(y + h, FORCED_BANNER_BOTTOM) - max(y, FORCED_BANNER_TOP)
    return (oy <= EPS, f"横幅带=[{FORCED_BANNER_TOP},{FORCED_BANNER_BOTTOM}] "
                       f"面板 y=[{y:.1f},{y + h:.1f}] 垂直重叠={oy:.1f}")


def run_selftest():
    """item 137：合成矩形自测三条新判据，每条都要能分别判 PASS 和 FAIL。"""
    cases = [
        ("居中 PASS（主档 769 档 left:50%+margin-left:-88）",
         check_center(296.5, 176, 769), True),
        ("居中 FAIL（旧左列 left:8）", check_center(8, 176, 769), False),
        ("准星 PASS（主档 432 档 top:calc(50%-140) 底 182 < 准星上缘 192）",
         check_crosshair(296.5, 76, 176, 106, 769, 432), True),
        ("准星 FAIL（主档顶降到 100，底 206 压准星带）",
         check_crosshair(296.5, 100, 176, 106, 769, 432), False),
        ("准星 PASS（矮档 left:8 与准星方块水平不重叠）",
         check_crosshair(8, 26, 176, 73, 427, 240), True),
        ("准星 FAIL（矮档若居中：x 重叠且底 99 压准星带 3px）",
         check_crosshair(125.5, 26, 176, 73, 427, 240), False),
        ("横幅 PASS（主档顶 76 > 横幅带底 46）", check_banner(76, 106), True),
        ("横幅 FAIL（面板顶 40 压横幅带）", check_banner(40, 106), False),
    ]
    bad = 0
    for name, (ok, msg), want in cases:
        status = "OK" if ok == want else "UNEXPECTED"
        if ok != want:
            bad += 1
        print(f"SELFTEST {name}\n  判{'过' if ok else '挂'}（期望{'过' if want else '挂'}）"
              f" {msg} -> {status}")
    if bad:
        print(f"SELFTEST FAIL：{bad}/{len(cases)} 个用例与预期不符")
        return 1
    print(f"SELFTEST PASS：{len(cases)} 个合成用例全部符合预期")
    return 0


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("path", nargs="?")
    ap.add_argument("--expect-vw", type=int, default=None)
    ap.add_argument("--expect-vh", type=int, default=None)
    ap.add_argument("--selftest", action="store_true",
                    help="合成矩形离线自测 item 137 三条新判据（不起实例、不读探针输出）")
    args = ap.parse_args()
    if args.selftest:
        return run_selftest()
    if not args.path:
        ap.error("缺少探针输出路径（离线自测请用 --selftest）")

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

    # 5. 水平居中（item 137，vh >= 400 主档硬判，矮档左右分列豁免）
    for doc, x, y, w, h in logs:
        vw, vh = viewport.get(doc, (gui_w, gui_h))
        if vh < CENTER_BANNER_MIN_VH:
            print(f"CENTER {doc} 豁免：vh={vh}<400 矮档左右分列，不判居中")
            continue
        ok, msg = check_center(x, w, vw)
        print(f"CENTER {doc} {msg} {'OK' if ok else 'OFF-CENTER'}")
        if not ok:
            fails.append(f"{doc} 事件日志不居中（{msg}）")

    # 6. 准星区（屏幕中心 ±24px 方块）无日志面板（全档硬判）
    for doc, x, y, w, h in logs:
        vw, vh = viewport.get(doc, (gui_w, gui_h))
        ok, msg = check_crosshair(x, y, w, h, vw, vh)
        print(f"CROSSHAIR {doc} {msg} {'OK' if ok else 'INTRUDE'}")
        if not ok:
            fails.append(f"{doc} 事件日志压准星区（{msg}）")

    # 7. 与「视角被强制」横幅不相交（主档硬判，矮档豁免见 docstring）
    for doc, x, y, w, h in logs:
        vw, vh = viewport.get(doc, (gui_w, gui_h))
        if vh < CENTER_BANNER_MIN_VH:
            print(f"BANNER {doc} 豁免：vh={vh}<400 矮档横幅带与准星带之间放不下 73px 面板")
            continue
        ok, msg = check_banner(y, h)
        print(f"BANNER {doc} {msg} {'OK' if ok else 'INTRUDE'}")
        if not ok:
            fails.append(f"{doc} 事件日志压顶部横幅（{msg}）")

    if fails:
        for f in fails:
            print("FAIL " + f)
        return 1
    print("PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())
