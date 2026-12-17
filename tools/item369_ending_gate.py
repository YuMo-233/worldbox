#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Item 369 门禁：成就弹条 + 终局结算统一到「A 晨光羊皮」+ 终局胜者炫酷版。

判据分两层：
  * 静态层 —— 直接读 ending.css / 三份 HTML / 三份 Java，判「颜色是不是只剩 token 一处」、
    「胜者那一档字号够不够大、金字 / 金线 / 羊皮卷面是不是都走 token」。
  * 运行时层 —— 读场景脚本落的探针读数（VB_ENDING_STATES=last,ach,toast 只拍六张图），
    判 AUI 真正算出来的字号 / 颜色 / 金线宽度 / 内联样式，以及布局有没有互相压住。

每条判据打印 [有]/[缺]，末尾打印「判据汇总：PASS/FAIL/SKIP」，SKIP 必须为 0 ——
「缺图 / 跳过」不算过，读不到就是缺。
"""

import argparse
import os
import re
import sys

CSS_FILE = "src/main/resources/worldbox/pages/hud/ending.css"
HTML_FILES = [
    "src/main/resources/worldbox/pages/hud/ending.html",
    "src/main/resources/worldbox/pages/hud/achievements.html",
    "src/main/resources/worldbox/pages/hud/ach-toast.html",
]
JAVA_FILES = [
    "src/main/java/com/yumo233/worldbox/client/ui/EndingToastStyle.java",
    "src/main/java/com/yumo233/worldbox/client/ui/EndingPanel.java",
    "src/main/java/com/yumo233/worldbox/client/ui/AchievementToast.java",
]

ROOT_BLOCK_RE = re.compile(r":root\s*\{.*?\}", re.S)
TOKEN_RE = re.compile(r"(--wb-color-[a-z0-9-]+)\s*:\s*#([0-9A-Fa-f]{6})")
HEX_RE = re.compile(r"#[0-9A-Fa-f]{3,8}\b")
RGBA_RE = re.compile(r"rgba?\s*\(")

STATES = ("last", "ach", "toast")
# 已知基线交叠：窄档 (640x360) 下结算面板顶到 215px 高度上限时，会压住「放置确认」那块瞬时面板。
# 这是 master 上就有的（同机位实测 02 段 结算 高度同为 215 → 交叠 [结算-放置]），
# 不是本工单引入的；放置确认是瞬时提示、不属于常驻 HUD，所以只允许这一对，别的交叠一律红。
ALLOWED_OVERLAP = {"结算-放置"}
SEGMENTS = ("01", "02")


def read_text(path):
    with open(path, "r", encoding="utf-8", errors="replace") as fh:
        return fh.read()


def css_block(css, selector):
    at = css.find(selector + " {")
    if at < 0:
        at = css.find(selector + "{")
    if at < 0:
        return ""
    open_at = css.find("{", at)
    close_at = css.find("}", open_at)
    if open_at < 0 or close_at < 0:
        return ""
    return css[open_at + 1:close_at]


def strip_java_comments(text):
    """去掉 Java 注释再扫色值：注释里讲解「以前这里是 #RRGGBB / rgba()」不算残留配色。"""
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    return re.sub(r"//[^\n]*", "", text)


def tokens(css):
    root = ROOT_BLOCK_RE.search(css)
    if not root:
        return {}
    return {name: ("#" + hexv).upper() for name, hexv in TOKEN_RE.findall(root.group(0))}


def norm_color(value):
    """#RRGGBB / rgb(r,g,b) / rgba(r,g,b,a) 归一到 #RRGGBB；认不出来回 None。"""
    if not value:
        return None
    v = value.strip()
    if re.match(r"^#[0-9A-Fa-f]{6}$", v):
        return v.upper()
    m = re.match(r"^rgba?\(\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)", v)
    if m:
        return ("#%02X%02X%02X" % (int(m.group(1)), int(m.group(2)), int(m.group(3)))).upper()
    return None


def field(line, key):
    """读数行里的 键=值 —— 值里可以有空格（胜者描边=1px #FDFAF2），到下一个 键= 为止；方括号值优先。"""
    m = re.search(key + r"=\[(.*?)\]", line)
    if m:
        return m.group(1)
    m = re.search(key + r"=(.*?)(?=\s+\S+=|\s*$)", line)
    return m.group(1).strip() if m else None


def px(value):
    if not value:
        return None
    m = re.match(r"^(-?\d+(?:\.\d+)?)px$", value.strip())
    return float(m.group(1)) if m else None


def parse_sections(readings):
    """### tag state 分段 -> {(tag, state): 段文本}。"""
    out = {}
    cur = None
    buf = []
    for line in readings.splitlines():
        m = re.match(r"^###\s+(\S+)\s+(\S+)\s*$", line)
        if m:
            if cur:
                out[cur] = "\n".join(buf)
            cur = (m.group(1), m.group(2))
            buf = []
            continue
        if cur:
            buf.append(line)
    if cur:
        out[cur] = "\n".join(buf)
    return out


class Gate:
    def __init__(self):
        self.passed = 0
        self.failed = 0
        self.skipped = 0

    def ok(self, msg):
        self.passed += 1
        print("  [有] " + msg)

    def bad(self, msg):
        self.failed += 1
        print("  [缺] " + msg)

    def check(self, cond, good, bad):
        if cond:
            self.ok(good)
        else:
            self.bad(bad)
        return cond

    def summary(self):
        total = self.passed + self.failed
        verdict = "PASS" if self.failed == 0 and self.skipped == 0 else "FAIL"
        print("")
        print("判据汇总：PASS=%d FAIL=%d SKIP=%d" % (self.passed, self.failed, self.skipped))
        print("verdict=%s (%d/%d 判据通过)" % (verdict, self.passed, total))
        return 0 if verdict == "PASS" else 1


def criterion_tokens_only(g, css, tok):
    print("== 判据 a：颜色只剩 :root 一处（规则体 / Java / HTML 里不许再有字面色值）==")
    root = ROOT_BLOCK_RE.search(css)
    outside = css if not root else css[:root.start()] + css[root.end():]
    hit = HEX_RE.search(outside)
    g.check(hit is None and RGBA_RE.search(outside) is None,
            "ending.css 的 :root 之外没有字面色值（%d 个 token 全部走 var）" % len(tok),
            "ending.css 的 :root 之外还有字面色值：%s" % (hit.group(0) if hit else "rgba(...)"))
    dirty = []
    for path in JAVA_FILES + HTML_FILES:
        if not os.path.isfile(path):
            dirty.append("%s 不存在" % path)
            continue
        text = read_text(path)
        if path.endswith(".java"):
            text = strip_java_comments(text)
        for m in list(HEX_RE.finditer(text)) + list(RGBA_RE.finditer(text)):
            dirty.append("%s: %s" % (os.path.basename(path), m.group(0)))
    g.check(not dirty, "Java / HTML 里一个 HEX / rgba 都没有（配色唯一来源是 ending.css）",
            "Java / HTML 里还有字面色值：%s" % ", ".join(sorted(set(dirty))[:6]))


def criterion_victor_style(g, css):
    print("== 判据 b：终局胜者那一档 —— 大字号 + 烫金描边 + 羊皮卷面（全走 token）==")
    victor = css_block(css, ".wb-end-victor")
    size = px(re.search(r"font-size:\s*([^;]+);", victor).group(1)) if "font-size:" in victor else None
    g.check(size is not None and size >= 24.0,
            "胜者国名字号 %.0fpx（≥24px 大字档）" % (size or 0),
            "胜者国名字号不够大或读不到：%s" % (size,))
    g.check("color: var(--wb-color-god-creation)" in victor,
            "胜者国名用金档 token var(--wb-color-god-creation)",
            "胜者国名的 color 不是 var(--wb-color-god-creation)")
    g.check("text-stroke:" in victor and "var(--wb-color-" in victor,
            "胜者国名有 text-stroke 亮描边（AUI 1.3.2 FontDrawer 真画）",
            "胜者国名没有 text-stroke 描边")
    g.check("text-shadow:" in victor and "var(--wb-color-" in victor,
            "胜者国名有 text-shadow 落影（同档金 token）",
            "胜者国名没有 text-shadow")
    card = css_block(css, ".wb-end-victor-card")
    g.check("linear-gradient(" in card and "var(--wb-color-" in card,
            "胜者卡面是 linear-gradient 羊皮卷面（bg-raised → bg-surface）",
            "胜者卡面没有 token 色 linear-gradient")
    g.check("border: 1px solid var(--wb-color-god-creation)" in card and "box-shadow:" in card,
            "胜者卡面金框 + 阴影（shadow-raised + 金辉）",
            "胜者卡面缺金框或阴影")


def criterion_crest(g, css):
    print("== 判据 c：纹章（金线 + 方印）与展开起点 ==")
    rule = css_block(css, ".wb-end-crest-rule")
    seal = css_block(css, ".wb-end-crest-seal")
    inner = css_block(css, ".wb-end-crest-inner")
    g.check("background: var(--wb-color-god-creation)" in rule and "width: 0" in rule,
            "金线初始宽 0 且底色走金 token（展开由 Java 每 tick 写 width）",
            "金线规则缺 width: 0 或金色 token")
    g.check("border: 2px solid var(--wb-color-god-creation)" in seal,
            "方印外圈 2px 金框（token）",
            "方印外圈不是 2px 金框 token")
    g.check("border: 1px solid var(--wb-color-accent-warning)" in inner
            and "background: var(--wb-color-god-creation)" in inner,
            "方印内圈 warning 金线 + 金色实心（两档金拼出的纹章）",
            "方印内圈缺 warning 金线或金色实心")


def criterion_one_language(g, css):
    print("== 判据 d：三屏同一套羊皮纸 + 金线（结算 / 成就列表 / 成就弹条）==")
    panels = {
        "结算面板 .wb-end": css_block(css, ".wb-end"),
        "成就列表 .wb-ach": css_block(css, ".wb-ach"),
        "成就弹条 .wb-ach-toast-row": css_block(css, ".wb-ach-toast-row"),
    }
    ok_paper = [name for name, body in panels.items()
                if "var(--wb-color-bg-raised)" in body or "var(--wb-color-bg-surface)" in body]
    g.check(len(ok_paper) == len(panels),
            "三屏底色都走羊皮纸 token（bg-raised / bg-surface）：%s" % "、".join(ok_paper),
            "有屏底色没走羊皮纸 token：%s" % "、".join(sorted(set(panels) - set(ok_paper))))
    gold_bits = {
        "结算胜者卡 .wb-end-victor-card": css_block(css, ".wb-end-victor-card"),
        "成就列表头 .wb-ach-head": css_block(css, ".wb-ach-head"),
        "成就弹条 .wb-ach-toast-row": css_block(css, ".wb-ach-toast-row"),
    }
    ok_gold = [name for name, body in gold_bits.items() if "--wb-color-god-creation" in body]
    g.check(len(ok_gold) == len(gold_bits),
            "三屏都出现同一档金线（god-creation）：%s" % "、".join(ok_gold),
            "有屏没有金线：%s" % "、".join(sorted(set(gold_bits) - set(ok_gold))))


def criterion_victor_runtime(g, sections, tok):
    print("== 判据 e：运行时 —— 胜者国名的真字号 / 真颜色 / 展开终态（两档）==")
    gold = (tok.get("--wb-color-god-creation") or "").upper()
    paper = (tok.get("--wb-color-bg-raised") or "").upper()
    for tag in SEGMENTS:
        body = sections.get((tag, "last"))
        if body is None:
            g.bad("段 %s/last 没有读数（场景没拍这一态）" % tag)
            continue
        # 段里第一行是日志前缀（时间戳 + 探针名），字段都在第二行起：直接整段搜
        name = field(body, "胜者")
        size = px(field(body, "胜者字号"))
        color = norm_color(field(body, "胜者色"))
        stroke = (field(body, "胜者描边") or "")
        rule = px(field(body, "金线宽"))
        settled = field(body, "展开")
        runs = field(body, "展开次数")
        crest = field(body, "纹章")
        g.check(bool(name), "%s 胜者国名文本存在：[%s]" % (tag, name),
                "%s 胜者国名文本是空的" % tag)
        g.check(size is not None and size >= 24.0,
                "%s 胜者国名 AUI 算出来 %.0fpx（≥24 大字档）" % (tag, size or 0),
                "%s 胜者国名字号读不到或不够大：%s" % (tag, size))
        g.check(color == gold,
                "%s 胜者国名解析后颜色 = %s（金档 token 值）" % (tag, color),
                "%s 胜者国名颜色 %s ≠ 金档 %s" % (tag, color, gold))
        g.check(paper.upper() in stroke.upper() or gold in stroke.upper(),
                "%s 胜者国名描边解析后 = %s（走 token）" % (tag, stroke),
                "%s 胜者国名描边 %s 不是 token 色" % (tag, stroke))
        g.check(rule is not None and rule >= 60.0,
                "%s 纹章金线展开到 %.0fpx（终态）" % (tag, rule or 0),
                "%s 纹章金线没展开：%s" % (tag, rule))
        g.check(settled == "已收尾",
                "%s 展开已收尾（200ms 内收尾，不挡操作）" % tag,
                "%s 展开状态异常：%s" % (tag, settled))
        g.check(runs is not None and runs != "0",
                "%s 展开真的起过（次数 %s）" % (tag, runs),
                "%s 展开次数为 0（仪式没起）" % tag)
        g.check(crest == "是",
                "%s 纹章那块占着像素（真画出来了）" % tag,
                "%s 纹章没画出来：%s" % (tag, crest))


def criterion_toast_runtime(g, sections, tok):
    print("== 判据 f：运行时 —— 弹条底色 / 字色 / 左脊全走 token，内联只剩 opacity ==")
    paper = (tok.get("--wb-color-bg-raised") or "").upper()
    gold = (tok.get("--wb-color-god-creation") or "").upper()
    text = (tok.get("--wb-color-text-primary") or "").upper()
    for tag in SEGMENTS:
        body = sections.get((tag, "toast"))
        if body is None:
            g.bad("段 %s/toast 没有读数（场景没拍这一态）" % tag)
            continue
        bg = norm_color(field(body, "底色"))
        fg = norm_color(field(body, "字色"))
        spine = (field(body, "左脊") or "")
        inline = (field(body, "内联") or "")
        alpha = field(body, "不透明")
        g.check(bg == paper,
                "%s 弹条底色解析后 = %s（羊皮纸 token）" % (tag, bg),
                "%s 弹条底色 %s ≠ %s" % (tag, bg, paper))
        g.check(fg == text,
                "%s 弹条字色解析后 = %s（正文 token）" % (tag, fg),
                "%s 弹条字色 %s ≠ %s" % (tag, fg, text))
        g.check(gold in spine.upper(),
                "%s 弹条左脊金线 = %s（同档金 token）" % (tag, spine),
                "%s 弹条左脊 %s 不是金 token" % (tag, spine))
        g.check(bool(inline) and "opacity" in inline and HEX_RE.search(inline) is None
                and "rgb" not in inline.lower(),
                "%s 弹条内联样式只有透明度：%s" % (tag, inline),
                "%s 弹条内联样式里还有颜色：%s" % (tag, inline))
        g.check(alpha is not None and 0.0 < float(alpha) <= 1.0,
                "%s 弹条不透明度 %s（淡出正当时）" % (tag, alpha),
                "%s 弹条不透明度读不到：%s" % (tag, alpha))


def criterion_layout(g, sections):
    print("== 判据 g：不遮关键 HUD（两档 × 三态的交叠 / 越界）==")
    for tag in SEGMENTS:
        for state in STATES:
            body = sections.get((tag, state))
            if body is None:
                g.bad("段 %s/%s 没有读数" % (tag, state))
                continue
            over = re.search(r"交叠=\[([^\]]*)\]", body)
            out = re.search(r"越界=\[[^\]]*\]", body)
            pairs = [p for p in (over.group(1).split(",") if over else []) if p]
            extra = [p for p in pairs if p not in ALLOWED_OVERLAP]
            g.check(over is not None and not extra,
                    "%s/%s 与其它面板零像素交叠" % (tag, state),
                    "%s/%s 多出非预期的交叠：%s" % (tag, state, ",".join(extra) if over else "缺交叠字段"))
            g.check(out is not None and out.group(0) == "越界=[]",
                    "%s/%s 没有越出视口" % (tag, state),
                    "%s/%s 越界读数异常：%s" % (tag, state, out.group(0) if out else "缺越界字段"))


def criterion_shots(g, shot_dir):
    print("== 判据 h：六张图各证一点（两档 × 终局 / 成就列表 / 弹条）==")
    proofs = [
        ("01-last.png", "宽档(854x480) 终局胜者：28px 金字 + 纹章金线 + 羊皮卷面 + 金框"),
        ("01-ach.png", "宽档成就列表：同套羊皮纸 + 金色列头线（视觉语言一致）"),
        ("01-toast.png", "宽档成就弹条：金色左脊 + 羊皮底，不压面板与快捷栏"),
        ("02-last.png", "窄档(640x360) 终局胜者：小视口下大字不溢出不压侧栏"),
        ("02-ach.png", "窄档成就列表：同套金色列头线，行不被裁"),
        ("02-toast.png", "窄档成就弹条：窄档下仍不压结算面板与快捷栏"),
    ]
    names = sorted(os.listdir(shot_dir)) if os.path.isdir(shot_dir) else []
    for shot, proof in proofs:
        path = os.path.join(shot_dir, shot)
        if not os.path.isfile(path):
            g.bad("缺图 %s（应证明：%s）" % (shot, proof))
            continue
        size = os.path.getsize(path)
        g.check(size > 20000, "%s 有内容（%d 字节）→ %s" % (shot, size, proof),
                "%s 太小（%d 字节），多半是黑帧" % (shot, size))
    extra = [n for n in names if n.endswith(".png") and n not in [p for p, _ in proofs]]
    if extra:
        print("  （附：本轮还拍了 %s，不在六张判据内）" % ", ".join(extra))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--readings", default="item369-ending-readings.txt")
    ap.add_argument("--shots", default=(os.environ.get("VB_SHOT_DIR") or "docs/debug_shots/cloud-item369"))
    ap.add_argument("--css", default=CSS_FILE)
    args = ap.parse_args()

    g = Gate()
    if not os.path.isfile(args.css):
        g.bad("找不到 ending.css：%s" % args.css)
        return g.summary()
    css = read_text(args.css)
    tok = tokens(css)
    g.check(len(tok) == 26, "ending.css :root 仍是 26 个 --wb-color-* token（一位没多）",
            "ending.css :root 的 token 数不是 26：%d" % len(tok))

    criterion_tokens_only(g, css, tok)
    criterion_victor_style(g, css)
    criterion_crest(g, css)
    criterion_one_language(g, css)

    if not os.path.isfile(args.readings):
        g.bad("读数文件不存在（场景脚本没跑起来）：%s" % args.readings)
        return g.summary()
    sections = parse_sections(read_text(args.readings))
    criterion_victor_runtime(g, sections, tok)
    criterion_toast_runtime(g, sections, tok)
    criterion_layout(g, sections)
    criterion_shots(g, args.shots)
    return g.summary()


if __name__ == "__main__":
    sys.exit(main())
