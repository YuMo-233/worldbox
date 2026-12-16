#!/usr/bin/env python3
"""AUI 界面清单与规模盘点（Item 351 子任务 A）。

只做两件事：
  1. 枚举 src/main/resources/worldbox/pages/hud 下全部页面文件与行数；
  2. 枚举 src/main/java 下引用 ApricityUI 的实现类与行数。

所有数字都从这里出，报告里不许手写。
用法： python scripts/ui-inventory/file_inventory.py
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PAGES = ROOT / "src/main/resources/worldbox/pages/hud"
JAVA = ROOT / "src/main/java"
AUI_IMPORT = "com.sighs.apricityui"


def line_count(path: Path) -> int:
    try:
        return len(path.read_text(encoding="utf-8", errors="replace").splitlines())
    except OSError:
        return 0


def rel(path: Path) -> str:
    return path.resolve().relative_to(ROOT).as_posix()


def pages() -> list[Path]:
    if not PAGES.is_dir():
        return []
    return sorted(p for p in PAGES.rglob("*") if p.is_file())


def aui_classes() -> list[Path]:
    hits = []
    for path in JAVA.rglob("*.java"):
        text = path.read_text(encoding="utf-8", errors="replace")
        if AUI_IMPORT in text:
            hits.append(path)
    return sorted(hits)


def main() -> int:
    page_files = pages()
    by_ext: dict[str, list[Path]] = {}
    for path in page_files:
        by_ext.setdefault(path.suffix, []).append(path)

    print("== AUI 页面资源（src/main/resources/worldbox/pages/hud）==")
    print(f"{'文件':<28}{'行数':>6}{'字节':>9}")
    for path in page_files:
        print(f"{rel(path):<52}{line_count(path):>6}{path.stat().st_size:>9}")
    print()
    print(f"页面文件总数：{len(page_files)}")
    for ext in sorted(by_ext):
        total = sum(line_count(p) for p in by_ext[ext])
        print(f"  {ext or '(无扩展名)':<8}{len(by_ext[ext]):>3} 个文件，合计 {total} 行")

    classes = aui_classes()
    print()
    print("== 引用 ApricityUI 的 Java 实现类 ==")
    print(f"{'文件':<60}{'行数':>6}")
    for path in classes:
        print(f"{rel(path):<60}{line_count(path):>6}")
    print()
    print(f"Java 实现类总数：{len(classes)}，合计 {sum(line_count(p) for p in classes)} 行")

    # 页面路径常量：谁声明了哪个 html
    print()
    print("== 页面路径常量（*PATH* = \"worldbox/hud/*.html\"）==")
    pat = re.compile(r'(?:String|var)\s+(\w*PATH\w*)\s*=\s*"(worldbox/hud/[^"]+)"')
    for path in JAVA.rglob("*.java"):
        for lineno, line in enumerate(
            path.read_text(encoding="utf-8", errors="replace").splitlines(), 1
        ):
            m = pat.search(line)
            if m:
                print(f"  {rel(path)}:{lineno}  {m.group(1)} = {m.group(2)}")

    return 0


if __name__ == "__main__":
    sys.exit(main())
