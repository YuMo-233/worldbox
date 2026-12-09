#!/usr/bin/env python3
"""G-EA 判据：事件日志（`#eventlog`）的锚点口径与它在三档视口里的落位。

病根：`.wb-log` 基类原来是 `left:50% + margin-left:-88px + top:calc(50% - 140px)`，只在
GUI 视口高 ≥ 401 的档位生效；矮档 `@media (max-height:400px)` 早就写死 left:8 / top:26。
两套锚点并存，主档还会随视口高把日志往上/往下挪 0.5vh，于是「某些尺寸里日志跑到画面中间」。

本判据只读场景脚本 `ci/visual/scenario/worldbox/wbov-overlay.sh` 落盘的日志切片
（`$VB_OUT_DIR/wbov/<组>-<态>.txt`）与实拍 PNG，不读图内容以外的任何东西。

判据分两层，末尾只打一行 `verdict=PASS|FAIL (failures=N)`：
  1. **复跑生产判据**（`tools/overlay_audit/wbov_overlay_gate.py`，零改动，直接 import）：
     g1/g2 的预算几何、`#selpanel` 让位、HUD 全关不写预算、日志行不出框 —— 用来证明
     这次锚点改动**没有把 G-WBOV-07 的结论搞回退**；g3 用同一把尺子量（形态 rail-full）。
  2. **锚点判据**（本文件独有）：
       * `#eventlog` 左边缘 ∈ [0, 16]（贴左边，不再居中）
       * `#eventlog` 顶边 ∈ [24, 40]（状态条 22 之下，不再 calc(50% - 140)）
       * `#eventlog` 底边 ≤ vh − 100（给底部 LLM 面板留预算，item 117）
       * `#eventlog` 宽 ≤ 176（锚点改动不许把宽度放大）
       * `#eventlog` 与 `#selpanel` 不相交
       * `#panel`（旧左信息面板）顶边 ≥ 日志底边 + 4（主档 136 = 26+106+4，矮档 103 = 26+73+4）
     `#panel` 在 a/b 态被 AuiHud 整块 display:none（RECT 回来 0×0），所以「顶边」这条只在
     d 态（关掉右面板开关、让 #panel 上场）能读；a/b 态读不到就记一条 note，不判红。

用法：eventlog_anchor_gate.py [产物目录]   （默认 $VB_OUT_DIR/wbov，否则 build/wbov）
"""

import os
import sys
import importlib.util

# ---- 锚点口径（与 hud.css 的注释一一对应）----
# 贴左边：x = 8，取整 + 边框余量给到 16
ANCHOR_LEFT_MAX = 16.0
# 顶边：状态条 [0,22) 之下，锚点 26；给 24..40 的抖动余量（字体/DPI 取整）
ANCHOR_TOP_MIN = 24.0
ANCHOR_TOP_MAX = 40.0
# 底边离视口底至少 100（item 117：左下角是 yumoai 的 LLM 聊天面板）
BOTTOM_RESERVE = 100.0
# 宽度上限：原版背包 176，锚点改动不许放大
MAX_LOG_WIDTH = 176.0
# #panel 顶边与日志底边的缝
PANEL_GAP = 4.0

EPS = 1.5

# 三组窗口与它们对应的预算落点（OverlayBudget.Kind.RAIL 的形态表 + 小视口上限）：
#   g1 854×480@2 → 视口 427×240，小视口 → rail-narrow 140×44
#   g2 1536×864@3 → 视口 512×288，小视口 → rail-compact 176×73
#   g3 1536×864@2 → 视口 768×432，非小视口 → rail-full 176×106（主档，vh ≥ 401）
GROUPS = [
    {"key": "g1", "label": "854x480@gui2", "window": (854, 480), "gui": (427, 240),
     "form": "rail-narrow", "w": 140, "h": 44},
    {"key": "g2", "label": "1536x864@gui3", "window": (1536, 864), "gui": (512, 288),
     "form": "rail-compact", "w": 176, "h": 73},
    {"key": "g3", "label": "1536x864@gui2", "window": (1536, 864), "gui": (768, 432),
     "form": "rail-full", "w": 176, "h": 106},
]


def _repo_root():
    """ci/visual/scenario/worldbox/eventlog_anchor_gate.py → 仓库根。"""
    here = os.path.dirname(os.path.abspath(__file__))
    return os.path.abspath(os.path.join(here, "..", "..", "..", ".."))


def _load_wbov():
    """import 生产判据（G-WBOV-07）：不复制、不改写，保证 g1/g2 用的是同一把尺子。"""
    path = os.path.join(_repo_root(), "tools", "overlay_audit", "wbov_overlay_gate.py")
    spec = importlib.util.spec_from_file_location("wbov_overlay_gate", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def check_anchor(wbov, group, state, sample, require_panel):
    """锚点判据：日志框位置 + 与 #selpanel 不相交 + #panel 顶边顺延。"""
    failures = []
    notes = []
    tag = "%s-%s" % (group["key"], state)
    log = sample.block("#eventlog")
    if not log or log["w"] <= 0.5 or log["h"] <= 0.5:
        # a/b/d 态日志都是开的：框不可见就说明 CSS 或接线把日志弄没了，不能静默跳过。
        failures.append("%s：#eventlog 不可见（%s）—— 该态日志应当是开的"
                        % (tag, _fmt(log) if log else "RECT 里没有 #eventlog"))
        return failures, notes

    vw, vh = sample.gui
    bottom = log["y"] + log["h"]
    notes.append("%s：单块浮层锚点：#eventlog %.1fx%.1f @(%.1f,%.1f)，底边 %.1f，vh=%d"
                 % (tag, log["w"], log["h"], log["x"], log["y"], bottom, vh))

    if log["x"] < -EPS or log["x"] > ANCHOR_LEFT_MAX:
        failures.append("%s：#eventlog 左边 %.1f 不在 [0, %.0f]（锚点应为 left:8px，居中锚点会缩到 %.0f 以上）"
                        % (tag, log["x"], ANCHOR_LEFT_MAX, vw / 2.0 - MAX_LOG_WIDTH))
    if log["y"] < ANCHOR_TOP_MIN - EPS or log["y"] > ANCHOR_TOP_MAX + EPS:
        failures.append("%s：#eventlog 顶边 %.1f 不在 [%.0f, %.0f]（锚点应为 top:26px，calc(50%%-140px) 会随 vh 漂移）"
                        % (tag, log["y"], ANCHOR_TOP_MIN, ANCHOR_TOP_MAX))
    if bottom > vh - BOTTOM_RESERVE + EPS:
        failures.append("%s：#eventlog 底边 %.1f 越过 vh-%d=%d（会挡底部 LLM 面板）"
                        % (tag, bottom, BOTTOM_RESERVE, vh - BOTTOM_RESERVE))
    if log["w"] > MAX_LOG_WIDTH + EPS:
        failures.append("%s：#eventlog 宽 %.1f 超过 %d（锚点改动不许放大宽度）"
                        % (tag, log["w"], MAX_LOG_WIDTH))

    sel = sample.block("#selpanel")
    if sel and sel["w"] > 0.5 and sel["h"] > 0.5:
        if wbov.overlaps(log, sel):
            failures.append("%s：#eventlog 与 #selpanel 相交（日志 %s / 选中面板 %s）"
                            % (tag, _fmt(log), _fmt(sel)))
        else:
            notes.append("%s：#eventlog 与 #selpanel 不相交（%s / %s）" % (tag, _fmt(log), _fmt(sel)))

    panel = sample.block("#panel")
    if panel and panel["h"] > 0.5:
        want = bottom + PANEL_GAP
        if panel["y"] < want - EPS:
            failures.append("%s：#panel 顶边 %.1f < 日志底边 %.1f + %.0f = %.1f"
                            % (tag, panel["y"], bottom, PANEL_GAP, want))
        else:
            notes.append("%s：#panel 顶边 %.1f ≥ 日志底边 %.1f + %.0f（顺延成立）"
                         % (tag, panel["y"], bottom, PANEL_GAP))
    elif require_panel:
        failures.append("%s：d 态 #panel 没上场（%s）—— 旧左信息面板在场才读得到顶边"
                        % (tag, _fmt(panel) if panel else "RECT 里没有 #panel"))
    else:
        notes.append("%s：#panel 被 AuiHud 隐藏（0x0，a/b 态恒隐藏），顶边判据只在 d 态读"
                     % tag)
    return failures, notes


def _fmt(rect):
    if not rect:
        return "无"
    return "%.1fx%.1f@(%.1f,%.1f)" % (rect["w"], rect["h"], rect["x"], rect["y"])


def main(argv):
    """"读三组 × 四态切片 + 实拍，先跑生产判据再跑锚点判据，末尾打 verdict=。"""
    try:
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    except Exception:  # noqa: BLE001 - 老 python 没有 reconfigure 就算了
        pass
    if len(argv) > 1:
        directory = argv[1]
    else:
        base = os.environ.get("VB_OUT_DIR") or "build"
        directory = os.path.join(base, "wbov")
    shots_dir = os.environ.get("VB_SHOT_DIR") or os.path.join(directory, "shots")
    # 云端把产物放在 <场景>/wbov、截图放在 <场景>/shots（VB_SHOT_DIR 会指对）；
    # 本地拿下载回来的目录重跑时没有 VB_SHOT_DIR，按 `<产物>/../shots` 兜一次。
    if not os.environ.get("VB_SHOT_DIR") and not os.path.isdir(shots_dir):
        sibling = os.path.join(os.path.dirname(os.path.abspath(directory)), "shots")
        if os.path.isdir(sibling):
            shots_dir = sibling

    wbov = _load_wbov()
    print("== G-EA 事件日志锚点判据 ==")
    print("   产物目录：%s" % directory)
    print("   截图目录：%s" % shots_dir)
    print("   第一层：复用 G-WBOV-07 生产判据（g1/g2 不回退 + g3 同尺子）")
    print("   第二层：锚点 left∈[0,%.0f] / top∈[%.0f,%.0f] / 底边≤vh-%d / 宽≤%d /"
          " 与 #selpanel 不相交 / #panel 顶边≥日志底边+%.0f"
          % (ANCHOR_LEFT_MAX, ANCHOR_TOP_MIN, ANCHOR_TOP_MAX, BOTTOM_RESERVE,
             MAX_LOG_WIDTH, PANEL_GAP))
    print()

    failures = []

    # ---- 第一层：生产判据（原样复用，零改动）----
    shot_failures, shot_notes = wbov.check_shots(GROUPS, shots_dir)
    for note in shot_notes:
        print("   %s" % note)
    for failure in shot_failures:
        print("   [FAIL] %s" % failure)
    failures.extend(shot_failures)
    print()

    samples = {}
    for group in GROUPS:
        print("-- 组 %s（%s → GUI 视口 %dx%d，预算 %s %dx%d）"
              % (group["label"], " ".join(str(v) for v in group["window"]),
                 group["gui"][0], group["gui"][1], group["form"], group["w"], group["h"]))
        per_group = {}
        for state, label in (("a", "事件日志开 + 有选中"),
                             ("b", "事件日志开 + 无选中"),
                             ("c", "事件日志关 + 无选中"),
                             ("d", "事件日志开 + 有选中 + 旧左信息面板在场")):
            path = os.path.join(directory, "%s-%s.txt" % (group["key"], state))
            sample = wbov.Sample(path)
            per_group[state] = sample
            state_failures = []
            state_notes = []

            # 切片根本没落盘：记一条失败并跳过这一态（check_state 对 a/b/c 也会记同样的，故不重复跑）
            if not sample.exists or not sample.has_begin:
                state_failures.append("%s-%s：产物缺失（%s）" % (group["key"], state, path))
            else:
                if state in ("a", "b", "c"):
                    # 生产判据（几何 + 预算接线 + 让位 + 不写预算）
                    f, n = wbov.check_state(group, state, sample)
                    state_failures.extend(f)
                    state_notes.extend(n)
                    # g3 的窗口必须真的是 1536×864：生产判据只对 g2 硬判，这里补一条
                    if group["key"] == "g3" and sample.window != group["window"]:
                        state_failures.append(
                            "%s-%s：第三组窗口没换成功（实测 %s，期望 %dx%d）"
                            % (group["key"], state, sample.window,
                               group["window"][0], group["window"][1]))
                # 锚点判据：a/b/d 都读日志框（c 态日志关着，日志框不存在 → 跳过）
                if state in ("a", "b", "d"):
                    f, n = check_anchor(wbov, group, state, sample,
                                        require_panel=(state == "d"))
                    state_failures.extend(f)
                    state_notes.extend(n)

            for note in state_notes:
                print("   %s" % note)
            if state_failures:
                for failure in state_failures:
                    print("   [FAIL] %s" % failure)
                failures.extend(state_failures)
            else:
                print("   [ OK ] %s-%s %s" % (group["key"], state, label))
            print()

        # 行裁剪只在 b/c 两组切片都可用时跑（缺产物会让像素统计读不到干净的 b 态帧）
        if (per_group["b"].exists and per_group["b"].has_begin
                and per_group["c"].exists and per_group["c"].has_begin):
            clip_failures, clip_notes = wbov.check_row_clipping(
                group, per_group["b"], per_group["c"], shots_dir)
            for note in clip_notes:
                print("   %s" % note)
            for failure in clip_failures:
                print("   [FAIL] %s" % failure)
            failures.extend(clip_failures)
        else:
            print("   %s：行裁剪判据跳过（b/c 产物缺失）" % group["key"])
        print()

    print("verdict=%s (failures=%d)" % ("PASS" if not failures else "FAIL", len(failures)))
    return 0 if not failures else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))