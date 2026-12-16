# Item 295 判据工具：上帝面板 5 条（近景回话 / 折叠 / 藏行阈值 / 状态条不挤 / HUD 字号档）。
#
# 只读产品自己打在客户端日志里的读数与场景脚本落盘的读数文件，不读像素。
# 读数来自三处：[god-tap]（命中哪个格、是不是近景 full=0）、[god-msg]/[god-fail]/[god-collapse]、
# [HUD-FONT]（视口、字号档、真实行数、折掉行数、写死 400 会折几行）。
# 结论口径：V1~V5 逐条 GREEN/RED，最终 verdict=GREEN 要 5 条全绿。
import argparse
import os
import re

TAGS = ["854x480", "640x360"]
TIER_C = "427x240"
FOLD_KEEP_CITY = 4
FOLD_KEEP_ARMY = 3


def parse(text):
    """把读数文件切成 {段落名: [行]}，段落以 '### <name>' 开头。"""
    sections = {}
    name = None
    for raw in text.splitlines():
        line = raw.rstrip()
        if line.startswith("### "):
            name = line[4:].strip()
            sections.setdefault(name, [])
            continue
        if name is not None:
            sections[name].append(line)
    return sections


def last(lines, pattern):
    for line in reversed(lines):
        if re.search(pattern, line):
            return line
    return None


def field(line, key):
    if not line:
        return None
    m = re.search(r"\b%s=([^ ]*)" % key, line)
    return m.group(1) if m else None


def rect_of(lines, doc_suffix, element):
    got = [l for l in lines if doc_suffix in l and (" el=%s " % element) in l]
    if not got:
        return None
    return {k: field(got[-1], k) for k in ("x", "y", "w", "h")}


# 负对照（撤掉任何一半就会判红，读数是产品自己打的，不靠场景补）：
#   · 撤掉失败回话 → after 段最后一条 [god-msg] 的 bad 不再是 1 / text 空 → bad 或 text 断言红；
#     回话行高度 h 也是 295 的 #god-msg 才有 → has_h 红。
#   · 撤掉闪红 → [god-fail] id=<hid> ticks=50 found=true 与 ticks=0 两行都不会出现 → fail 红。
#   · 现成对照：prev_fail 要求 before 段（点之前）没有同格 [god-fail]，防止拿旧的残留读数充数；
#     near 要求这条 [god-tap] 是近景打的（full=false），防止拿俯瞰的点击冒充。
def check_v1(sections, shots):
    rows = []
    ok = True
    for tag in TAGS:
        before = sections.get(tag + "-near-before", [])
        after = sections.get(tag + "-near-after", [])
        if not after:
            rows.append("  %s：缺 near-after 段 → RED" % tag)
            ok = False
            continue
        tap = last(after, r"\[god-tap\]")
        msg = last(after, r"\[god-msg\]")
        # 格号从这一下实际命中的地方取（近景点哪个格由场景按快捷栏顺序定，门禁不写死 0）。
        h = re.search(r"hit=(god-slot-[0-9]+)", tap or "")
        hid = h.group(1) if h else "-"
        # 闪红只在「挂上」与「摘掉」各打一行（ticks 先是 50，衰减到 0 才摘），[1-9] 永不出现。
        # Java 布尔打出来是 true/false，不是 1/0。
        fail_set = [l for l in after if re.search(r"\[god-fail\] id=%s ticks=50 found=true" % hid, l)]
        fail_done = [l for l in after if re.search(r"\[god-fail\] id=%s ticks=0" % hid, l)]
        fail = bool(fail_set) and bool(fail_done)
        prev_fail = any(re.search(r"\[god-fail\] id=%s " % hid, l) for l in before)
        msg_h = field(msg, "h")
        near = (re.search(r"full=(0|false)", tap or "") is not None) and hid != "-"
        bad = field(msg, "bad") == "1"
        has_h = msg_h is not None and float(msg_h) > 0
        text = (field(msg, "text") or "").strip()
        imgs = all(os.path.isfile(os.path.join(shots, p)) for p in ("v1-%s-before.png" % tag, "v1-%s-after.png" % tag))
        if near and bad and has_h and fail and not prev_fail and imgs and text not in ("", "-"):
            rows.append("  %s：近景点中 %s（full=false），失败回话行有字 h=%s，闪红挂上 ticks=50、ticks=0 摘掉，点前无该失败，两图在 → GREEN"
                % (tag, hid, msg_h))
        else:
            rows.append("  %s：RED 近景命中=%s 回话bad=%s h=%s 闪红=%s 点前已有失败=%s 出图=%s 文本=%r"
                % (tag, near, bad, msg_h, bool(fail), prev_fail, imgs, text))
            ok = False
    return rows, ok


def check_v5(sections):
    rows = []
    ok = True
    sizes, scales = {}, {}
    for tag in TAGS + [TIER_C]:
        got = hud_font(sections, tag)
        if got is None:
            rows.append("  %s：缺 HUD-FONT 读数 → RED" % tag)
            ok = False
            continue
        data = got[0]
        size, scale = data.get("size") or "", gui_scale(sections, tag)
        # Java 打的是 size=13 / size=12（数字），不带 px，统一去掉再判。
        num = size.rstrip("px")
        sizes[tag], scales[tag] = num, scale
        if num in ("13", "12"):
            rows.append("  %s：HUD 字号 %s（guiScale=%s）" % (tag, size, scale))
        else:
            rows.append("  %s：HUD 字号 %s 不是独立档（不许是 9px）→ RED" % (tag, size))
            ok = False
    same = scales.get("640x360") is not None and scales.get("640x360") == scales.get(TIER_C)
    differ = sizes.get("640x360") is not None and sizes.get("640x360") != sizes.get(TIER_C)
    if same and differ:
        rows.append("  640x360 与 %s 同为 guiScale=%s 但字号 %s≠%s：字号跟视口走，不按缩放写死 → GREEN"
            % (TIER_C, scales.get("640x360"), sizes.get("640x360"), sizes.get(TIER_C)))
    else:
        rows.append("  RED guiScale相同=%s 字号不同=%s（%s vs %s）"
            % (same, differ, sizes.get("640x360"), sizes.get(TIER_C)))
        ok = False
    return rows, ok


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--readings", required=True)
    ap.add_argument("--shots", required=True)
    a = ap.parse_args()
    if not os.path.isfile(a.readings):
        print("【红】读数文件不存在：%s" % a.readings)
        print("verdict=RED")
        return 1
    with open(a.readings, encoding="utf-8", errors="replace") as fh:
        sections = parse(fh.read())
    print("== Item 295 判据：上帝面板 5 条（V1~V5）==")
    code = 0
    checks = [("V1 近景失败点击有回话+闪红", lambda: check_v1(sections, a.shots)),
              ("V2 面板可折叠", lambda: check_v2(sections, a.shots)),
              ("V3 藏行数按真实高度（非写死400）", lambda: check_v3(sections)),
              ("V4 状态条 chip 不出界", lambda: check_v4(sections)),
              ("V5 HUD 字号独立档", lambda: check_v5(sections))]
    for title, fn in checks:
        rows, good = fn()
        print("%s：%s" % (title, "GREEN" if good else "RED"))
        for row in rows:
            print(row)
        if not good:
            code = 1
    print("")
    print("verdict=%s" % ("GREEN" if code == 0 else "RED"))
    return code





def check_v2(sections, shots):
    rows = []
    ok = True
    for tag in TAGS:
        base = sections.get(tag + "-base", [])
        collapsed = sections.get(tag + "-collapse", [])
        if not collapsed:
            rows.append("  %s：缺 collapse 段 → RED" % tag)
            ok = False
            continue
        on = last(collapsed, r"\[god-collapse\]")
        flag = re.search(r"on=1", on or "") is not None
        bg, cg = rect_of(base, "god.html", "#god"), rect_of(collapsed, "god.html", "#god")
        shrink = bool(bg and cg and bg.get("h") and cg.get("h") and float(cg["h"]) < float(bg["h"]))
        image = os.path.isfile(os.path.join(shots, "v2-%s-collapsed.png" % tag))
        if flag and shrink and image:
            rows.append("  %s：点折叠后 [god-collapse] on=1，面板高 %s→%s，折叠图在 → GREEN"
                % (tag, bg.get("h"), cg.get("h")))
        else:
            rows.append("  %s：RED on=1=%s 变矮=%s 出图=%s" % (tag, flag, shrink, image))
            ok = False
    return rows, ok


def gui_scale(sections, tag):
    for line in sections.get(tag + "-base", []):
        m = re.search(r"guiScale=([0-9]+)", line)
        if m:
            return int(m.group(1))
    return None


def hud_font(sections, tag):
    # 每个页面每档都打一行 HUD-FONT，折行行数只在 panel.html 那块有意义
    # （其它页面 rows_city/rows_army 恒 0）；取最后一行会拿到 place.html 的 0。
    lines = sections.get(tag + "-base", [])
    line = None
    for cand in reversed(lines):
        if "HUD-FONT" in cand and "doc=worldbox/hud/panel.html" in cand:
            line = cand
            break
    if line is None:
        line = last(lines, r"HUD-FONT")
    if line is None:
        return None
    keys = ("vw", "vh", "tier", "size", "small", "fold_threshold", "threshold_source",
            "rows_city", "rows_army", "folded_city", "folded_army", "hardcoded_400_would_fold")
    return {k: field(line, k) for k in keys}, line


def check_v3(sections):
    rows = []
    ok = True
    for tag in TAGS + [TIER_C]:
        got = hud_font(sections, tag)
        if got is None:
            rows.append("  %s：缺 HUD-FONT 读数 → RED" % tag)
            ok = False
            continue
        data, line = got
        try:
            vw, vh = int(data["vw"]), int(data["vh"])
            rc, ra = int(data["rows_city"]), int(data["rows_army"])
            fc, fa = int(data["folded_city"]), int(data["folded_army"])
            hard = int(data["hardcoded_400_would_fold"])
            expect_small = 1 if (vh < 300 or vw < 512) else 0
        except (TypeError, ValueError):
            rows.append("  %s：HUD-FONT 缺字段 → RED（%s）" % (tag, line))
            ok = False
            continue
        ec = max(0, rc - FOLD_KEEP_CITY) if expect_small else 0
        ea = max(0, ra - FOLD_KEEP_ARMY) if expect_small else 0
        good = (int(data["fold_threshold"]) == 300
                and str(data["threshold_source"]).endswith("OverlayBudget.SMALL_VIEWPORT_HEIGHT")
                and int(data["small"]) == expect_small
                and fc == ec and fa == ea and rc > 0 and ra > 0)
        if good:
            rows.append("  %s：阈值=300（OverlayBudget.SMALL_VIEWPORT_HEIGHT），真实行 city=%d/army=%d，折 city=%d/army=%d，写死400会折%d → GREEN"
                % (tag, rc, ra, fc, fa, hard))
        else:
            rows.append("  %s：RED small=%s(应%s) 折city=%d(应%d) 折army=%d(应%d) 阈值=%s 来源=%s"
                % (tag, data["small"], expect_small, fc, ec, fa, ea, data["fold_threshold"], data["threshold_source"]))
            ok = False
    return rows, ok


def check_v4(sections):
    rows = []
    ok = True
    for tag in TAGS + [TIER_C]:
        lines = sections.get(tag + "-base", [])
        chips = [l for l in lines if "worldbox/hud/status.html" in l and " el=wb-chip:" in l]
        view = [l for l in lines if "RECT-VIEW" in l and "status.html" in l]
        vw = int(field(view[-1], "vw") or 0) if view else 0
        if len(chips) < 6:
            rows.append("  %s：状态条只读到 %d 个 chip（要 >=6）→ RED" % (tag, len(chips)))
            ok = False
            continue
        bad = []
        for line in chips:
            x, w = field(line, "x"), field(line, "w")
            if x is None or w is None:
                continue
            if float(x) + float(w) > vw + 1 or float(x) < -0.001:
                bad.append(line)
        if bad:
            rows.append("  %s：%d 个 chip 出界（视口宽 %d）→ RED %s" % (tag, len(bad), vw, bad[0][:110]))
            ok = False
        else:
            rows.append("  %s：状态条 %d 个 chip 全在视口内（视口宽 %d）→ GREEN" % (tag, len(chips), vw))
    return rows, ok


if __name__ == "__main__":
    raise SystemExit(main())
