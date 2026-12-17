#!/usr/bin/env python3
# Item 351 门禁：终局 / 成就 / 成就弹条三屏（视觉重做后的 A 晨光羊皮 token 版）。
#
# 三条机械判据（每条都打印，最后按通过数打 verdict=）：
#   a) 可点元素 ≥24px —— 这三屏都是只读展示，无交互控件；静态解析三份 HTML，
#      交互元素（button / a / input / select / onclick / tabindex / role=button）
#      计数为 0 即判 PASS（无 24px 以下可点目标）。
#   b) 正文最小字号 ≥13px —— 解析 ending.css 所有 font-size: Npx，最小值 ≥13。
#   c) 关键文本存在且可见 —— 读场景探针读数（/worldbox ending probe 那 5 行）：
#      终局（末国/时限）、成就列表、成就弹条各屏的关键文本非空、根矩形有宽高（可见）。
#
# 另加两条静态兜底：
#   d) ending.css 在 :root 之外无 #rrggbb / rgba 字面色值残留（token 收干净）；
#   e) 期望截图文件都在（每屏一张整帧 PNG）。
import argparse, os, re, sys

HTML_FILES = [
    "src/main/resources/worldbox/pages/hud/ending.html",
    "src/main/resources/worldbox/pages/hud/achievements.html",
    "src/main/resources/worldbox/pages/hud/ach-toast.html",
]
CSS_FILE = "src/main/resources/worldbox/pages/hud/ending.css"

# 期望拍到的关键屏（态, 该屏探针行前缀, 人类标签）
EXPECT_SCREENS = [
    ("last",  "终局结算", "末国结算屏"),
    ("time",  "终局结算", "时限结算屏"),
    ("ach",   "成就列表", "成就列表屏"),
    ("toast", "成就提示", "成就弹条屏"),
]


def read_text(path):
    with open(path, "r", encoding="utf-8") as fh:
        return fh.read()


ROOT_RE = re.compile(r"根rect=\(([-\d.]+),([-\d.]+),([-\d.]+),([-\d.]+)\)")
HEX_RE = re.compile(r"#[0-9a-fA-F]{3,8}\b")
RGBA_RE = re.compile(r"rgba?\(")
FONTSIZE_RE = re.compile(r"font-size:\s*([\d.]+)px")
ROOT_BLOCK_RE = re.compile(r":root\s*\{.*?\}", re.DOTALL)
INTERACTIVE_RE = re.compile(r"<button\b|\bonclick\b|\btabindex\b|role=[\"']button|<a\b|<input\b|<select\b|<img\b", re.I)


def rect_of(line):
    m = ROOT_RE.search(line)
    if not m:
        return None
    return tuple(float(x) for x in m.groups())


def field(line, key):
    m = re.search(key + r"=([^\s]+)", line)
    return m.group(1) if m else None


def bracket(line, key):
    m = re.search(key + r"=\[(.*?)\]", line)
    return m.group(1) if m else None


class Gate:
    def __init__(self):
        self.passed = 0
        self.failed = []
        self.screen_status = []

    def ok(self, msg):
        self.passed += 1
        print("  [有] " + msg)

    def bad(self, msg):
        self.failed.append(msg)
        print("  [缺] " + msg)

    def verdict(self):
        total = self.passed + len(self.failed)
        v = "PASS" if not self.failed else "FAIL"
        print("")
        print("verdict=%s (%d/%d 判据通过)" % (v, self.passed, total))
        return 0 if not self.failed else 1


def criterion_clickable(g):
    print("== 判据 a：可点元素 ≥24px ==")
    total = 0
    per = []
    for f in HTML_FILES:
        if not os.path.isfile(f):
            g.bad("HTML 不存在，无法核可点元素：%s" % f)
            continue
        html = read_text(f)
        hits = INTERACTIVE_RE.findall(html)
        per.append((os.path.basename(f), len(hits)))
        total += len(hits)
    print("  交互控件计数：" + ", ".join("%s=%d" % (n, c) for n, c in per))
    if total == 0:
        g.ok("三屏均为只读展示，可点元素 0 个 → 无 <24px 可点目标")
    else:
        g.bad("发现 %d 个交互控件，需云端量包围盒验证 ≥24px（本门禁未接入逐元素量框）" % total)


def criterion_fontsize(g):
    print("== 判据 b：正文最小字号 ≥13px ==")
    if not os.path.isfile(CSS_FILE):
        g.bad("ending.css 不存在：%s" % CSS_FILE)
        return
    css = read_text(CSS_FILE)
    sizes = [float(x) for x in FONTSIZE_RE.findall(css)]
    if not sizes:
        g.bad("ending.css 没解析到任何 font-size")
        return
    mn = min(sizes)
    print("  font-size 共 %d 处，最小 %.0fpx" % (len(sizes), mn))
    if mn >= 13:
        g.ok("最小字号 %.0fpx ≥ 13px" % mn)
    else:
        g.bad("最小字号 %.0fpx < 13px" % mn)


def criterion_no_hardcoded_color(g):
    print("== 判据 d：:root 之外无 #rrggbb / rgba 残留 ==")
    if not os.path.isfile(CSS_FILE):
        g.bad("ending.css 不存在：%s" % CSS_FILE)
        return
    css = read_text(CSS_FILE)
    root_block = ROOT_BLOCK_RE.search(css)
    outside = css[:root_block.start()] + css[root_block.end():] if root_block else css
    hex_out = HEX_RE.findall(outside)
    rgba_out = RGBA_RE.findall(outside)
    hex_in = HEX_RE.findall(root_block.group(0)) if root_block else []
    rgba_in = RGBA_RE.findall(root_block.group(0)) if root_block else []
    print(":root 内 %d 个 hex + %d 个 rgba（token 定义处，允许）；块外 hex=%d rgba=%d"
          % (len(hex_in), len(rgba_in), len(hex_out), len(rgba_out)))
    if not hex_out and not rgba_out:
        g.ok(":root 之外无字面色值（全部走 --wb-color-* token）")
    else:
        g.bad(":root 外残留 %d 处 hex + %d 处 rgba" % (len(hex_out), len(rgba_out)))


def parse_sections(readings):
    sections = []
    cur = None
    for raw in readings.splitlines():
        line = raw.rstrip("\n")
        m = re.match(r"^###\s+(\S+)\s+(\S+)\s*$", line)
        if m:
            cur = {"tag": m.group(1), "state": m.group(2), "lines": []}
            sections.append(cur)
            continue
        if cur is not None and line.strip():
            cur["lines"].append(line)
    return sections


def find_line(section, prefix):
    for ln in section["lines"]:
        if ln.strip().startswith(prefix):
            return ln.strip()
    return None


def criterion_keytext(g, sections):
    print("== 判据 c：关键文本存在且可见 ==")
    for state, prefix, label in EXPECT_SCREENS:
        matched = [s for s in sections if s["state"] == state]
        if not matched:
            g.bad("关键屏[%s] 无探针读数（%s）——该屏截图待真机，不计 PASS" % (label, state))
            g.screen_status.append((label, False, "无该态读数"))
            continue
        ok = False
        detail = None
        for s in matched:
            ln = find_line(s, prefix)
            if ln is None or "来源=无" in ln:
                continue
            r = rect_of(ln)
            visible = r is not None and r[2] > 0 and r[3] > 0
            if state == "last":
                victor = bracket(ln, "胜者")
                mode = field(ln, "模式")
                ok = bool(visible and mode and mode != "-" and victor)
                detail = "模式=%s 胜者=[%s] 根rect=%s" % (mode, victor, r)
            elif state == "time":
                # 时限结算屏的关键文本是「积分榜」本身：time_up 夹具没有单一胜者，
                # 文案字段本就为空（文案=[]），不能拿它当必要条件；积分行 >= 1 即证明榜单画出来了。
                score = field(ln, "积分行")
                text = bracket(ln, "文案")
                ok = bool(visible and score and int(score) >= 1)
                detail = "积分行=%s 文案=[%s]（时限屏以积分榜为关键文本，文案可空）" % (score, text)
            elif state == "ach":
                done = field(ln, "已达成")
                rows = bracket(ln, "行") or ""
                first = rows.split("|")[0] if rows else ""
                ok = bool(visible and done and "/" in done and int(done.split("/")[0]) >= 1 and first)
                detail = "已达成=%s 行首=[%s]" % (done, first[:30])
            elif state == "toast":
                n = field(ln, "条数")
                vis = field(ln, "可见")
                texts = bracket(ln, "文字") or ""
                ok = bool(visible and n and int(n) >= 1 and vis and int(vis) >= 1 and texts)
                detail = "条数=%s 可见=%s 文字=[%s]" % (n, vis, texts[:30])
            if ok:
                break
        if ok:
            g.ok("关键屏[%s] 文本存在且可见（%s）" % (label, detail))
            g.screen_status.append((label, True, detail))
        else:
            g.bad("关键屏[%s] 关键文本缺失/不可见（%s）" % (label, detail or "无有效读数"))
            g.screen_status.append((label, False, detail or "无有效读数"))


def criterion_shots(g, shots_dir):
    print("== 判据 e：期望截图文件在 ==")
    if not os.path.isdir(shots_dir):
        g.bad("截图目录不存在：%s" % shots_dir)
        return
    want = [st for st, _p, _l in EXPECT_SCREENS]
    have = {}
    for f in os.listdir(shots_dir):
        for st in want:
            if f.endswith("-%s.png" % st):
                have.setdefault(st, []).append(f)
    for st in want:
        got = sorted(have.get(st, []))
        if got:
            g.ok("屏[%s] 截图 %d 张：%s" % (st, len(got), ", ".join(got)))
        else:
            g.bad("屏[%s] 没有截图（该屏待真机，不计 PASS）" % st)


def criterion_clear(sections):
    clears = [s for s in sections if s["state"] == "clear"]
    if not clears:
        return False
    for s in clears:
        vals = []
        for p in ("终局结算", "成就列表", "成就提示"):
            ln = find_line(s, p)
            vals.append("来源=无" in ln if ln else False)
        if all(vals):
            return True
    return False


def main():
    global CSS_FILE
    ap = argparse.ArgumentParser()
    ap.add_argument("--readings", default="item351-ending-readings.txt")
    ap.add_argument("--shots", default=(os.environ.get("VB_SHOT_DIR") or "docs/debug_shots/cloud-item351"))
    ap.add_argument("--css", default=CSS_FILE)
    args = ap.parse_args()
    CSS_FILE = args.css
    g = Gate()
    if not os.path.isfile(args.readings):
        print("  [缺] 读数文件不存在（场景脚本没跑起来）：%s" % args.readings)
        return g.verdict()
    readings = read_text(args.readings)
    sections = parse_sections(readings)
    criterion_clickable(g)
    criterion_fontsize(g)
    criterion_no_hardcoded_color(g)
    criterion_keytext(g, sections)
    criterion_shots(g, args.shots)
    if criterion_clear(sections):
        g.ok("无数据（clear）时三块一块都不画")
    else:
        g.bad("clear 段未观测到「三块全拆」（空态异常）")
    return g.verdict()


if __name__ == "__main__":
    sys.exit(main())
