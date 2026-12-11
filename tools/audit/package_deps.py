#!/usr/bin/env python3
"""worldbox 代码审查：聚合数字生成器（可复跑）。

用法：python tools/audit/package_deps.py
在仓库根目录运行。只读 src/main/java，不修改任何源码。

口径说明：
  - 「含空行」= Python readlines() 的条目数，等价于 `wc -l`（文件末尾无换行时最后一行仍计 1）。
  - 「非空行」= 去掉仅含空白字符的行后的条目数（注释行仍计入）。
  - 包节点 = com.yumo233.worldbox 下的目录路径（如 client.ui）；根目录文件归为 (root)。
  - import 计数用正则匹配整行 import 语句，只统计 import 到某个类所在包的情况。

输出为 UTF-8。重定向到文件即可得到报告可直接粘贴的 Markdown。
"""
import io
import os
import re
import sys
from collections import defaultdict

ROOT = "src/main/java"
BASE = "com.yumo233.worldbox"

IMPORT_RE = re.compile(r"^\s*import\s+(?:static\s+)?com\.yumo233\.worldbox\.([\w.]+?)(?:\.\*)?\s*;")

def package_of_file(path):
    rel = os.path.relpath(path, ROOT).replace(os.sep, "/")
    seg = rel[len(BASE) + 1:]
    pkg_dir = seg.rsplit("/", 1)[0] if "/" in seg else ""
    return pkg_dir.replace("/", ".") if pkg_dir else "(root)"

def imported_package(sym):
    """com.yumo233.worldbox.<sym> 中 sym 是包+类名（或包名）。
    取第一个大写开头的段之前的部分作为包。"""
    parts = [p for p in sym.split(".") if p]
    pkg = []
    for p in parts:
        if p[0].isupper():
            break
        pkg.append(p)
    return ".".join(pkg) if pkg else "(root)"

def main():
    files = []
    for dirpath, _d, names in os.walk(ROOT):
        for n in names:
            if n.endswith(".java"):
                files.append(os.path.join(dirpath, n))
    files.sort()

    total_with, total_nonblank = 0, 0
    pkg_lines, pkg_files = defaultdict(int), defaultdict(int)
    rows = []                       # (with_blank, nonblank, relpath)
    edges = defaultdict(int)        # (src, dst) -> n
    hash_files = defaultdict(list)  # relpath -> [lineno]
    hash_re = re.compile(r"0x9E3779B97F4A7C15L")

    for path in files:
        with open(path, "r", encoding="utf-8", errors="replace") as fh:
            lines = fh.readlines()
        wb = len(lines)
        nb = sum(1 for ln in lines if ln.strip())
        total_with += wb
        total_nonblank += nb
        rel = os.path.relpath(path, ROOT).replace(os.sep, "/")
        src = package_of_file(path)
        pkg_lines[src] += wb
        pkg_files[src] += 1
        rows.append((wb, nb, rel))
        for i, ln in enumerate(lines, 1):
            m = IMPORT_RE.match(ln)
            if m:
                dst = imported_package(m.group(1))
                if dst != src:
                    edges[(src, dst)] += 1
            if hash_re.search(ln):
                hash_files[rel].append(i)

    out = sys.stdout
    def p(s=""):
        out.write(s + "\n")

    p("<!-- 本文件第一部分由 python tools/audit/package_deps.py 生成，可复跑 -->")
    p()

    # 1
    p("## 1. 文件数与总行数")
    p()
    p("| 指标 | 值 |")
    p("|---|---|")
    p(f"| `src/main/java` 下 .java 文件数 | {len(files)} |")
    p(f"| 总行数（含空行，`wc -l` 口径） | {total_with} |")
    p(f"| 总行数（非空行，注释计入） | {total_nonblank} |")
    p()

    # 2
    p("## 2. 每个包的文件数与总行数（行数含空行）")
    p()
    p("| 包 | 文件数 | 行数 |")
    p("|---|---:|---:|")
    for pkg in sorted(pkg_lines, key=lambda x: (-pkg_lines[x], x)):
        p(f"| `{pkg}` | {pkg_files[pkg]} | {pkg_lines[pkg]} |")
    p()

    # 3 matrix as markdown
    nodes = sorted({s for s, _ in edges} | {d for _, d in edges})
    p("## 3. 包间导入次数矩阵")
    p()
    p("行 = 出发包，列 = 目标包，格内为该包 import 目标包的次数。0 显示为空格。")
    p()
    p("| 出发 \\ 目标 | " + " | ".join(f"`{n}`" for n in nodes) + " |")
    p("|---|" + "---:|" * len(nodes))
    for s in nodes:
        cells = []
        for d in nodes:
            v = edges.get((s, d), 0)
            cells.append(str(v) if v else " ")
        p(f"| `{s}` | " + " | ".join(cells) + " |")
    p()

    # 4 cycles
    cycles, seen = [], set()
    for (a, b), v in edges.items():
        if v > 0 and edges.get((b, a), 0) > 0:
            k = frozenset((a, b))
            if k not in seen:
                seen.add(k)
                cycles.append((a, b, v, edges[(b, a)]))
    cycles.sort()
    p("## 4. 双向环（判据：矩阵里 A→B 与 B→A 同时非零，由脚本自算）")
    p()
    p(f"双向环组数：**{len(cycles)}**")
    p()
    p("| A | B | A→B | B→A |")
    p("|---|---|---:|---:|")
    for a, b, ab, ba in cycles:
        p(f"| `{a}` | `{b}` | {ab} | {ba} |")
    p()

    # 5 dependents
    deps = defaultdict(set)
    for (s, d), v in edges.items():
        if v > 0:
            deps[d].add(s)
    p("## 5. 各包被多少个包 import")
    p()
    p("| 包 | 被依赖包数 | 依赖它的包 |")
    p("|---|---:|---|")
    for pkg in sorted(deps, key=lambda x: (-len(deps[x]), x)):
        lst = ", ".join(f"`{x}`" for x in sorted(deps[pkg]))
        p(f"| `{pkg}` | {len(deps[pkg])} | {lst} |")
    p()
    sim = deps.get("sim", set())
    sim_noroot = [x for x in sim if x != "(root)"]
    p(f"`sim` 被 **{len(sim)}** 个包 import（若不计 `(root)` 根目录文件则为 **{len(sim_noroot)}** 个）。")
    p()

    # 6 oversized
    over_w = sorted([r for r in rows if r[0] > 600], key=lambda r: -r[0])
    over_n = sorted([r for r in rows if r[1] > 600], key=lambda r: -r[1])
    p("## 6. 超大文件清单")
    p()
    p(f"口径 A（含空行 > 600）：**{len(over_w)}** 个文件。")
    p()
    p("| 行数（含空行） | 非空行 | 文件 |")
    p("|---:|---:|---|")
    for wb, nb, rel in over_w:
        p(f"| {wb} | {nb} | `{rel}` |")
    p()
    p(f"口径 B（非空行 > 600）：**{len(over_n)}** 个文件。")
    p()
    p("| 非空行 | 含空行 | 文件 |")
    p("|---:|---:|---|")
    for wb, nb, rel in over_n:
        p(f"| {nb} | {wb} | `{rel}` |")
    p()

    # 7 hash const
    p("## 7. 哈希常量 `0x9E3779B97F4A7C15L` 的文件分布")
    p()
    p(f"出现该常量的文件数：**{len(hash_files)}**；出现总次数："
      f"**{sum(len(v) for v in hash_files.values())}**。")
    p()
    p("| 文件 | 行号 |")
    p("|---|---|")
    for rel in sorted(hash_files):
        locs = ", ".join(str(x) for x in hash_files[rel])
        p(f"| `{rel}` | {locs} |")
    p()

if __name__ == "__main__":
    # 可选第一个参数为输出文件路径：python tools/audit/package_deps.py out.md
    # 不给则打印到 stdout（UTF-8）。
    if len(sys.argv) > 1:
        with open(sys.argv[1], "w", encoding="utf-8", newline="\n") as fh:
            sys.stdout = fh
            main()
    else:
        if hasattr(sys.stdout, "reconfigure"):
            sys.stdout.reconfigure(encoding="utf-8")
        main()
