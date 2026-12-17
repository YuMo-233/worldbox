
#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
ui-research / contrast.py
WCAG 2.1 对比度计算与配色令牌审计脚本（仅标准库，无第三方依赖）。

用途：
  1. 对 docs/reports/ui-overhaul-design-research.md 中的 3 套候选配色逐对计算对比度。
  2. 按 WCAG 阈值判定：正文 >= 4.5，大字 >= 3.0，非文本 UI >= 3.0。
  3. 统计每套配色里的"色值频次"（pastel 浅色 vs ink 深墨 的令牌计数），
     并输出整套配色的令牌清单，供报告直接粘贴。

所有数字均由本脚本生成，报告只粘贴输出，不手填。
"""
from __future__ import annotations
import colorsys
import sys

try:  # 保证在 GBK/CP936 控制台也能输出中文，不会因编码崩溃
    sys.stdout.reconfigure(encoding="utf-8")
except Exception:
    pass

# ---------------------------------------------------------------- WCAG 核心
def _srgb_to_lin(c: float) -> float:
    c = c / 255.0
    return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4

def rel_luminance(hex_color: str) -> float:
    h = hex_color.lstrip("#")
    r, g, b = (int(h[i:i+2], 16) for i in (0, 2, 4))
    return 0.2126*_srgb_to_lin(r) + 0.7152*_srgb_to_lin(g) + 0.0722*_srgb_to_lin(b)

def contrast_ratio(fg: str, bg: str) -> float:
    l1, l2 = rel_luminance(fg), rel_luminance(bg)
    hi, lo = max(l1, l2), min(l1, l2)
    return (hi + 0.05) / (lo + 0.05)

def hsl(hex_color: str):
    h = hex_color.lstrip("#")
    r, g, b = (int(h[i:i+2], 16)/255.0 for i in (0, 2, 4))
    hh, ll, ss = colorsys.rgb_to_hls(r, g, b)
    return hh*360.0, ss*100.0, ll*100.0

def classify(hex_color: str) -> str:
    """pastel = 高明度低饱和；ink = 深墨；其它归 mid。仅用于频次统计，不做审美判断。"""
    _, s, l = hsl(hex_color)
    if l >= 72 and s <= 62:
        return "pastel"
    if l <= 45:
        return "ink"
    return "mid"

# ---------------------------------------------------------------- 阈值
TEXT_MIN   = 4.5   # WCAG 1.4.3 正文
LARGE_MIN  = 3.0   # WCAG 1.4.3 大字 (>=24px 或 >=18.66px 粗体)
NONTEXT_MIN= 3.0   # WCAG 1.4.11 非文本 UI / 图形对象

# ---------------------------------------------------------------- 配色数据
PALETTES = {
  "A 晨光羊皮 DawnParchment (light warm)": {
    "tone": "浅色暖底 / 中世纪手抄本 / 日间主界面",
    "bg":  {"base": "#EFE7D6", "surface": "#F7F1E3", "raised": "#FDFAF2"},
    "text":{"primary": "#2B2419", "secondary": "#574B39", "tertiary": "#8B7B63"},
    "accent": {"primary": "#8A3E14", "secondary": "#2F5D50", "success": "#2F6B3A",
               "warning": "#8A5A00", "danger": "#A02020", "info": "#2C5C8A"},
    "god":   {"creation": "#9A6A00", "destruction": "#A83A18", "life": "#2F7A45",
              "death": "#5A3A7A", "water": "#2C6A8A", "fire": "#B5541E"},
    "faction": {"crimson": "#A0342A", "azure": "#1F5C8A", "verdant": "#2F6B3A", "ochre": "#7A5A12",
                "amethyst": "#5A3A7A", "teal": "#146B6B", "ember": "#8A4A1E", "rose": "#8A2A5A"},
    # Item 372：马卡龙 6 色只当「面」（fill），承载信息的前景一律用同色相的 ink。
    "macaron": {"mint": "#D7F0E0", "peach": "#FFE0C7", "sakura": "#FFD9E2",
                "sky": "#D5E9FA", "lemon": "#FAF0BC", "lavender": "#E6DDF6"},
    "macaronInk": {"mint": "#14523C", "peach": "#7A3A0F", "sakura": "#7A2348",
                   "sky": "#17496F", "lemon": "#6B4E00", "lavender": "#4E3078"},
  },
  "B 夜巡墨蓝 NightwatchInk (dark)": {
    "tone": "深色墨蓝底 / 马卡龙发光点缀 / 夜间与沉浸模式",
    "bg":  {"base": "#12151C", "surface": "#191E28", "raised": "#222936"},
    "text":{"primary": "#ECE7DC", "secondary": "#BAB4A7", "tertiary": "#8B8578"},
    "accent": {"primary": "#E8B96A", "secondary": "#8FD3C1", "success": "#7FD18B",
               "warning": "#F0C060", "danger": "#FF8A8A", "info": "#8FBEFF"},
    "god":   {"creation": "#F2C86B", "destruction": "#FF8F6B", "life": "#86D89A",
              "death": "#C39BFF", "water": "#78C6F0", "fire": "#FF9A5A"},
    "faction": {"crimson": "#FF7A7A", "azure": "#8FB4FF", "verdant": "#7FD88F", "ochre": "#E8C15A",
                "amethyst": "#C79BFF", "teal": "#63D6C4", "ember": "#FFA45C", "rose": "#FF8FC4"},
  },
  "C 青瓷釉彩 CeladonGlaze (light cool)": {
    "tone": "浅色冷底 / 青瓷低饱和 / 清爽但不失克制",
    "bg":  {"base": "#E3EAE4", "surface": "#EDF2EE", "raised": "#F7FAF7"},
    "text":{"primary": "#1E2A26", "secondary": "#46564F", "tertiary": "#75867E"},
    "accent": {"primary": "#1F6F5C", "secondary": "#3A5A8A", "success": "#2F6B3A",
               "warning": "#7A5A00", "danger": "#A03030", "info": "#2C5C8A"},
    "god":   {"creation": "#8A6A00", "destruction": "#A84A28", "life": "#2F7A45",
              "death": "#5A3A7A", "water": "#1F6A8A", "fire": "#B5541E"},
    "faction": {"crimson": "#A0342A", "azure": "#1F5C8A", "verdant": "#2F6B3A", "ochre": "#7A6412",
                "amethyst": "#5A3A7A", "teal": "#146B6B", "ember": "#8A4A1E", "rose": "#8A2A5A"},
  },
}

def fmt(ok: bool) -> str:
    return "PASS" if ok else "FAIL"

def audit(name: str, p: dict):
    print("=" * 78)
    print("配色", name)
    print("调性：", p["tone"])
    print("-" * 78)
    bgs = p["bg"]; fails = []
    def row(label, fg, bg, need, kind):
        r = contrast_ratio(fg, bg)
        ok = r >= need
        if not ok: fails.append((label, fg, bg, r, need))
        print(f"  {label:<26} {fg} on {bg}  {r:5.2f}:1  need>={need}  [{kind}] {fmt(ok)}")
    print("[文字层级 vs 三层背景]  阈值：primary/secondary=4.5   tertiary=3.0(大字/次级)")
    for tl in ("base", "surface", "raised"):
        row(f"text.primary / bg.{tl}", p["text"]["primary"], bgs[tl], TEXT_MIN, "正文")
        row(f"text.secondary / bg.{tl}", p["text"]["secondary"], bgs[tl], TEXT_MIN, "正文")
        row(f"text.tertiary / bg.{tl}", p["text"]["tertiary"], bgs[tl], LARGE_MIN, "大字")
    print("  强调色 vs bg.raised / bg.base（作文字与图标，阈值 4.5）")
    for k, v in p["accent"].items():
        row(f"accent.{k} / bg.raised", v, bgs["raised"], TEXT_MIN, "文字/图标")
        row(f"accent.{k} / bg.base", v, bgs["base"], TEXT_MIN, "文字/图标")
    print("  上帝能力 6 色 vs bg.surface（作图标/描边，阈值 3.0 非文本）")
    for k, v in p["god"].items():
        row(f"god.{k} / bg.surface", v, bgs["surface"], NONTEXT_MIN, "非文本")
    print("  阵营 8 色 vs bg.base（作旗带/标记，阈值 3.0 非文本）")
    for k, v in p["faction"].items():
        row(f"faction.{k} / bg.base", v, bgs["base"], NONTEXT_MIN, "非文本")
    if p.get("macaron"):
        print("  马卡龙 6 色（Item 372）：ink 落自家 pastel 面 / 落 bg.raised（都按正文阈值 4.5）")
        for k, fill in p["macaron"].items():
            ink = p["macaronInk"][k]
            row(f"macaronInk.{k} / macaron.{k}", ink, fill, TEXT_MIN, "正文")
            row(f"macaronInk.{k} / bg.raised", ink, bgs["raised"], TEXT_MIN, "正文")
    print("-" * 78)
    print("  结论：", "全部通过" if not fails else f"未通过 {len(fails)} 项 -> {fails}")
    return fails

def tally(name: str, p: dict):
    counts = {"pastel": 0, "mid": 0, "ink": 0}
    total = 0
    for cat in ("bg", "text", "accent", "god", "faction", "macaron", "macaronInk"):
        for _, v in (p.get(cat) or {}).items():
            counts[classify(v)] += 1; total += 1
    print(f"[色值频次] {name}")
    print(f"  令牌总数 {total}  pastel(高明度低饱和)={counts['pastel']}  "
          f"mid={counts['mid']}  ink(深墨)={counts['ink']}")
    print()

def main():
    print("WCAG 2.1 对比度审计  |  正文>=4.5  大字>=3.0  非文本UI>=3.0")
    print("公式：contrast=(L1+0.05)/(L2+0.05)，L 为相对亮度（IEC 61966-2-1）")
    print()
    allfails = {}
    for name, p in PALETTES.items():
        allfails[name] = audit(name, p)
        print()
    print("=" * 78)
    print("色值频次统计（pastel vs ink）")
    print("=" * 78)
    for name, p in PALETTES.items():
        tally(name, p)
    bad = {k: v for k, v in allfails.items() if v}
    print("=" * 78)
    if bad:
        print("存在未达标项：")
        for k, v in bad.items():
            print(" -", k, v)
        raise SystemExit(1)
    print("所有配色对比度审计通过。")

if __name__ == "__main__":
    main()
