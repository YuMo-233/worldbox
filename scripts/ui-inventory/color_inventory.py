#!/usr/bin/env python3
"""worldbox AUI 界面取色统计（Item 351 子任务 A 的取证脚本）。

用法（仓库根目录执行）：
    python scripts/ui-inventory/color_inventory.py [--top 30]

做三件事，全部只读、只打印，不改任何文件：
  1. 从 AUI 页面（src/main/resources/worldbox/pages/hud/*.css / *.html）抽取颜色字面量：
     #RGB / #RRGGBB / #RRGGBBAA、rgb()/rgba()、以及 black/white 这类具名色。
  2. 从 Java 侧的 AUI / HUD 绘制代码抽取 0xAARRGGBB / 0xRRGGBB 字面量。
  3. 按 CSS 属性名把出现次数分类成 背景 / 文字 / 边框(强调) / 其它，并给出前 N 名与总数。

所有数字都是脚本现算的，报告里粘贴的就是这里的输出。
"""

import argparse
import os
import re
import sys
from collections import Counter, defaultdict

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
PAGES_DIR = os.path.join(ROOT, "src", "main", "resources", "worldbox", "pages", "hud")
JAVA_DIRS = [
    os.path.join(ROOT, "src", "main", "java", "com", "yumo233", "worldbox", "client"),
    os.path.join(ROOT, "src", "main", "java", "com", "yumo233", "worldbox", "god"),
]

# #RGB / #RGBA / #RRGGBB / #RRGGBBAA。前面不能紧跟标识符字符（避免把 #fff 里的一部分切出来）。
HEX_RE = re.compile(r"(?<![\w&])#([0-9a-fA-F]{8}|[0-9a-fA-F]{6}|[0-9a-fA-F]{3,4})\b")
RGB_RE = re.compile(r"rgba?\(([^)]*)\)", re.IGNORECASE)
NAMED = {"black", "white", "transparent"}
HEX32_RE = re.compile(r"0x([0-9a-fA-F]{8})\b")

# CSS 里出现颜色的属性名 -> 分类
PROP_CLASSES = (
    ("background", "背景"),
    ("color", "文字"),
    ("border", "边框/强调"),
    ("outline", "边框/强调"),
    ("box-shadow", "阴影/强调"),
    ("text-shadow", "阴影/强调"),
    ("fill", "图形填充"),
    ("stroke", "图形描边"),
)


def classify(prop):
    """把 CSS 属性名映射到分类；本函数只认属性名，不看颜色本身。"""
    for key, name in PROP_CLASSES:
        if key in prop:
            return name
    return "其它"


def norm_hex(digits):
    """统一成小写、带 # 的写法，3 位补成 6 位。"""
    d = digits.lower()
    if len(d) == 3:
        d = "".join(c * 2 for c in d)
    elif len(d) == 4:
        d = "".join(c * 2 for c in d)
    return "#" + d


def norm_rgb(args):
    """把 rgb()/rgba() 的内部参数规范化成 rgba(r,g,b,a) 文本。"""
    parts = [p.strip() for p in args.replace("/", ",").split(",") if p.strip()]
    nums = []
    for p in parts:
        try:
            nums.append(round(float(p), 3))
        except ValueError:
            return "rgba(" + ",".join(parts) + ")"
    if len(nums) >= 3:
        r, g, b = (int(v) for v in nums[:3])
        a = nums[3] if len(nums) > 3 else 1.0
        if float(a) == 1.0:
            return "#%02x%02x%02x" % (r, g, b)
        return "rgba(%d,%d,%d,%s)" % (r, g, b, a)
    return "rgba(" + ",".join(parts) + ")"


def scan_css(path):
    """逐行扫描一个 css/html 文件，产出 (file, line, 颜色, 分类)。"""
    out = []
    with open(path, "r", encoding="utf-8", errors="replace") as fh:
        for lineno, raw in enumerate(fh, 1):
            line = raw.strip()
            if not line or line.startswith("/*") or line.startswith("*"):
                continue
            prop = ""
            if ":" in line:
                head = line.split(":", 1)[0].strip().lower()
                if all(ch.isalpha() or ch in "-_" for ch in head) and head:
                    prop = head
            found = []
            for m in HEX_RE.finditer(line):
                found.append(norm_hex(m.group(1)))
            for m in RGB_RE.finditer(line):
                found.append(norm_rgb(m.group(1)))
            for token in re.findall(r"[A-Za-z]+", line):
                low = token.lower()
                if low in NAMED and ":" in line and prop:
                    found.append(low)
            for color in found:
                out.append((path, lineno, color, classify(prop)))
    return out


def scan_java(path):
    """扫 Java 里的 0xAARRGGBB 字面量，分类记为 Java 侧。"""
    out = []
    with open(path, "r", encoding="utf-8", errors="replace") as fh:
        for lineno, raw in enumerate(fh, 1):
            for m in HEX32_RE.finditer(raw):
                digits = m.group(1).lower()
                alpha = digits[:2]
                rgb = digits[2:]
                color = "rgba(%d,%d,%d,%s)" % (
                    int(rgb[0:2], 16), int(rgb[2:4], 16), int(rgb[4:6], 16),
                    round(int(alpha, 16) / 255.0, 3))
                out.append((path, lineno, color, "Java 绘制"))
    return out


def walk(roots, exts):
    for root in roots:
        for dirpath, _dirnames, filenames in os.walk(root):
            for name in sorted(filenames):
                if name.lower().endswith(exts):
                    yield os.path.join(dirpath, name)


def rel(path):
    return os.path.relpath(path, ROOT).replace("\\", "/")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--top", type=int, default=30)
    args = ap.parse_args()

    records = []
    for path in walk([PAGES_DIR], (".css", ".html")):
        records.extend(scan_css(path))
    for path in walk(JAVA_DIRS, (".java",)):
        records.extend(scan_java(path))

    if not records:
        print("没有扫到任何颜色字面量，检查路径是否对（仓库根 = %s）" % ROOT)
        return 1

    overall = Counter(r[2] for r in records)
    by_class = defaultdict(Counter)
    for _path, _line, color, cls in records:
        by_class[cls][color] += 1

    print("=" * 78)
    print("worldbox AUI 取色统计（脚本输出，勿手改）")
    print("=" * 78)
    print("扫描范围：")
    print("  CSS/HTML : %s" % rel(PAGES_DIR))
    for d in JAVA_DIRS:
        print("  Java     : %s" % rel(d))
    print()
    print("颜色引用总次数          : %d" % len(records))
    print("不同颜色值（去重后）    : %d" % len(overall))
    print()

    print("-- 出现次数前 %d 名（全量合并） --" % args.top)
    print("%-4s %-22s %6s  %s" % ("#", "颜色值", "次数", "分类"))
    for idx, (color, count) in enumerate(overall.most_common(args.top), 1):
        classes = ",".join(sorted(c for c in by_class if by_class[c][color]))
        print("%-4d %-22s %6d  %s" % (idx, color, count, classes))
    print()

    for cls in ("背景", "文字", "边框/强调", "阴影/强调", "图形填充", "图形描边", "Java 绘制", "其它"):
        bucket = by_class.get(cls)
        if not bucket:
            continue
        total = sum(bucket.values())
        print("-- 分类「%s」：共 %d 次引用 / %d 个不同颜色，前 %d --" % (
            cls, total, len(bucket), min(args.top, len(bucket))))
        for idx, (color, count) in enumerate(bucket.most_common(args.top), 1):
            print("  %2d. %-22s %5d" % (idx, color, count))
        print()

    # 黑色系：供「清一色黑」定位，按引用次数排序，只报 top 15 的出处
    blacks = [r for r in records if r[2] in ("black", "#000000", "#000", "#00000000")
              or r[2].startswith("rgba(0,0,0,")]
    print("-- 黑色系字面量：%d 次引用 --" % len(blacks))
    sites = Counter((rel(p), l) for p, l, c, _ in blacks)
    for (path, line), count in sites.most_common(15):
        print("  %s:%d  x%d" % (path, line, count))

    # 深底家族：把 rgba() 的 alpha 剥掉、只按基色聚类，用来定位「面板清一色黑」的来源。
    families = defaultdict(list)
    for path, line, color, _cls in records:
        if not color.startswith("rgba("):
            continue
        base = color[len("rgba("):color.index(")", 6)]
        r, g, b = (int(v) for v in base.split(",")[:3])
        if r + g + b <= 96:  # 近黑：三通道合计不超过 96 / 765
            families["#%02x%02x%02x" % (r, g, b)].append((rel(path), line, color))
    fam_total = sum(len(v) for v in families.values())
    print()
    print("-- 近黑深底家族（RGB 合计 <= 96，alpha 合并后按引用次数排）：%d 次 / %d 个基色 --" % (
        fam_total, len(families)))
    for base, items in sorted(families.items(), key=lambda kv: -len(kv[1]))[:6]:
        print("  基色 %s  共 %d 次" % (base, len(items)))
        for path, line, color in items:
            print("      %s:%d  %s" % (path, line, color))
    return 0


if __name__ == "__main__":
    sys.exit(main())
