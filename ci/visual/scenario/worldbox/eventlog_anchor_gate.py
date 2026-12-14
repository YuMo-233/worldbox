#!/usr/bin/env python3
"""G-EA 判据：事件日志（`#eventlog`）的锚点口径与它在三档视口里的落位。

**2026-12-09 改版**（主人看图拍板，覆盖 item 175 阶段二的「左侧正中 + 固定 176×106」）：
城市信息 `#panel` 贴左上（top 统一 26），事件日志顺延到它**下面**，顶边 =
26 + 本档位高 + 4（主档 136 / 紧凑 103 / 小视口档 93），宽高重新走 OverlayBudget 的 RAIL 形态。

本判据只读场景脚本 `ci/visual/scenario/worldbox/wbov-overlay.sh` 落盘的日志切片
（`$VB_OUT_DIR/wbov/<组>-<态>.txt`）与实拍 PNG，不读图内容以外的任何东西。

判据分两层，末尾只打一行 `verdict=PASS|FAIL (failures=N)`：
  1. **复跑生产判据**（`tools/overlay_audit/wbov_overlay_gate.py`，零改动，直接 import）：
     g1/g2 的预算几何、`#selpanel` 让位、HUD 全关不写预算、日志行不出框 —— 用来证明
     这次锚点改动**没有把 G-WBOV-07 的结论搞回退**；g3 用同一把尺子量（形态 rail-full）。
  2. **锚点判据**（本文件独有）：
       * `#eventlog` 左边缘 ∈ [0, 16]（贴左边，不居中）
       * `#eventlog` 宽高 = 本档位预算（rail-full 176×106 / rail-compact 176×73 /
         rail-small 152×63）—— 档位由 OverlayBudget 的形态表按视口算出来，这里跟着档位走，
         写死某一个档的尺寸会假红
       * `#eventlog` 顶边 = 26 + 本档位高 + 4（主档 136 / 紧凑 103 / 小视口档 93，±1.5）
       * `#eventlog` 底边 ≤ vh − 100（给底部 LLM 面板留预算，item 117）
       * `#eventlog` 与 `#selpanel` 不相交
       * `#panel` 顶边 = 26（所有档位统一）
       * `#eventlog` 顶边 ≥ `#panel` 底边 + 4（日志真的在信息面板**下面**；#panel 高度是
         内容驱动的，只有内容撑满档位高时才正好等于 26+档位高+4，所以这里查「不低于」，
         不查等式，否则城市信息短一点就假红）
     `#panel` 在 a/b 态被 AuiHud 整块 display:none（RECT 回来 0×0），所以这两条只在
     d 态（关掉右面板开关、让 #panel 上场）能读；a/b 态读不到就记一条 note，不判红。

用法：eventlog_anchor_gate.py [产物目录]   （默认 $VB_OUT_DIR/wbov，否则 build/wbov）
"""

import os
import sys
import importlib.util

# ---- 锚点口径（与 hud.css 的注释一一对应）----
# 贴左边：x = 8，取整 + 边框余量给到 16
ANCHOR_LEFT_MAX = 16.0
# 城市信息面板顶边：所有档位统一 26（状态条 [0,22) 之下）
PANEL_TOP = 26.0
# 日志顶边 = 面板顶 26 + 本档位高 + 缝 4 —— 与 hud.css 的 top:calc(30px + var(--wb-ov-h)) 同一个算法
TOP_BASE = 26.0
# 底边离视口底至少 100（item 117：左下角是 yumoai 的 LLM 聊天面板）
BOTTOM_RESERVE = 100.0
# #panel 底边与日志顶边的缝
PANEL_GAP = 4.0

EPS = 1.5

# 三组窗口与它们对应的预算落点（OverlayBudget.Kind.RAIL 的形态表 + 小视口上限）。
# 档名与宽高不写死：由 budget_forms 按视口从 Java 形态表算出来（与客户端同一个算法）。
#   g1 854×480@2 → 视口 427×240，小视口 → 本表选出的档（现在是 rail-small 152×63）
#   g2 1536×864@3 → 视口 512×288，小视口 → rail-compact 176×73
#   g3 1536×864@2 → 视口 768×432，非小视口 → rail-full 176×106（主档，vh ≥ 401）
_HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.abspath(os.path.join(_HERE, "..", "..", "..", "..", "tools", "overlay_audit")))
import budget_forms  # noqa: E402  （形态表真值：档名/宽高都从 OverlayBudget.java 算，不写死）

_TRUTH = budget_forms.load("RAIL")
GROUPS = [
    {"key": "g1", "label": "854x480@gui2", "window": (854, 480), "gui": (427, 240)},
    {"key": "g2", "label": "1536x864@gui3", "window": (1536, 864), "gui": (512, 288)},
    {"key": "g3", "label": "1536x864@gui2", "window": (1536, 864), "gui": (768, 432)},
]
for _group in GROUPS:
    _landing = _TRUTH.derive(_group["gui"][0], _group["gui"][1])
    _group["form"] = _landing["form"]
    _group["w"] = _landing["width"]
    _group["h"] = _landing["height"]
    if _landing["problems"]:
        raise SystemExit("%s 档位真值不成立：%s" % (_group["key"], "；".join(_landing["problems"])))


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
    """锚点判据：日志框位置 + 宽高随档位 + 与 #selpanel 不相交 + #panel 顶边 26、日志在它下面。"""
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
    want_top = TOP_BASE + group["h"] + PANEL_GAP
    bottom = log["y"] + log["h"]
    notes.append("%s：单块浮层锚点：#eventlog %s %.1fx%.1f @(%.1f,%.1f)，底边 %.1f，vh=%d，"
                 "顶边应 %.0f（= 26 + 档位高 %d + 4）"
                 % (tag, group["form"], log["w"], log["h"], log["x"], log["y"], bottom, vh,
                    want_top, group["h"]))

    if log["x"] < -EPS or log["x"] > ANCHOR_LEFT_MAX:
        failures.append("%s：#eventlog 左边 %.1f 不在 [0, %.0f]（锚点应为 left:6px，居中锚点会缩到 %.0f 以上）"
                        % (tag, log["x"], ANCHOR_LEFT_MAX, vw / 2.0 - group["w"]))
    if abs(log["y"] - want_top) > EPS:
        failures.append("%s：#eventlog 顶边 %.1f ≠ 26 + 档位高 %d + 4 = %.0f（城市信息下面的顺延位置）"
                        % (tag, log["y"], group["h"], want_top))
    if abs(log["w"] - group["w"]) > EPS:
        failures.append("%s：#eventlog 宽 %.1f ≠ 本档位 %s 的 %d（日志重新吃预算后宽要跟档位走）"
                        % (tag, log["w"], group["form"], group["w"]))
    if abs(log["h"] - group["h"]) > EPS:
        failures.append("%s：#eventlog 高 %.1f ≠ 本档位 %s 的 %d（日志重新吃预算后高要跟档位走）"
                        % (tag, log["h"], group["form"], group["h"]))
    if bottom > vh - BOTTOM_RESERVE + EPS:
        failures.append("%s：#eventlog 底边 %.1f 越过 vh-%d=%d（会挡底部 LLM 面板）"
                        % (tag, bottom, BOTTOM_RESERVE, vh - BOTTOM_RESERVE))

    sel = sample.block("#selpanel")
    if sel and sel["w"] > 0.5 and sel["h"] > 0.5:
        if wbov.overlaps(log, sel):
            failures.append("%s：#eventlog 与 #selpanel 相交（日志 %s / 选中面板 %s）"
                            % (tag, _fmt(log), _fmt(sel)))
        else:
            notes.append("%s：#eventlog 与 #selpanel 不相交（%s / %s）" % (tag, _fmt(log), _fmt(sel)))

    panel = sample.block("#panel")
    if panel and panel["h"] > 0.5:
        if abs(panel["y"] - PANEL_TOP) > EPS:
            failures.append("%s：#panel 顶边 %.1f ≠ %.0f（城市信息贴左上，所有档位统一）"
                            % (tag, panel["y"], PANEL_TOP))
        want = panel["y"] + panel["h"] + PANEL_GAP
        if log["y"] < want - EPS:
            failures.append("%s：#eventlog 顶边 %.1f < #panel 底边 %.1f + %.0f = %.1f（日志要压在信息面板下面）"
                            % (tag, log["y"], panel["y"] + panel["h"], PANEL_GAP, want))
        else:
            notes.append("%s：#panel 顶边 %.1f（= 26）%.1fx%.1f，日志顶边 %.1f ≥ 面板底 %.1f + %.0f"
                         % (tag, panel["y"], panel["w"], panel["h"], log["y"],
                            panel["y"] + panel["h"], PANEL_GAP))
    elif require_panel:
        failures.append("%s：d 态 #panel 没上场（%s）—— 信息面板在场才读得到「贴左上 + 日志在它下面」"
                        % (tag, _fmt(panel) if panel else "RECT 里没有 #panel"))
    else:
        notes.append("%s：#panel 被 AuiHud 隐藏（0x0，a/b 态恒隐藏），面板顶边与顺延判据只在 d 态读"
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
    print("   第二层：锚点 left∈[0,%.0f] / 顶边=26+档位高+4（主档 136 / 紧凑 103 / 窄档 74）/ "
          "宽高=档位 / 底边≤vh-%d / 与 #selpanel 不相交 / #panel 顶边=%.0f 且日志在它下面 +%.0f"
          % (ANCHOR_LEFT_MAX, BOTTOM_RESERVE, PANEL_TOP, PANEL_GAP))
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