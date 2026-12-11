"""把报告里出现的每一个 `path.java:123` 引用解回源码，打印该行实际内容。

用法：
    python tools/audit/check_citations.py [输出文件]

不维护引用清单——清单在报告里，脚本只负责解析与回读。这样报告改了行号之后，
重跑本脚本就能立刻看出哪条对不上，而不是先改脚本再对。

判定：
  * 文件找不到 → `unresolved`
  * 行号超出文件行数 → `OUT OF RANGE`
  * 其余全部打印该行内容，人工扫一遍即可确认「引用的行是不是想说的那行」

裸引用 `:123` 归属到它前面最近的那个文件名；如果该行之前没有任何文件名，
记入 unresolved（提醒这里补上文件名，否则机器无法复核）。
"""

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
MAIN = ROOT / "src/main/java/com/yumo233/worldbox"
TEST = ROOT / "src/test/java"
REPORT = ROOT / "docs/reports/code-audit.md"

FILE_RE = re.compile(r"([A-Za-z0-9_./]+\.java):([0-9][0-9,\-]*)")
BARE_RE = re.compile(r"`:([0-9][0-9,\-]*)`")

_cache = {}


def _lines(path):
    if path not in _cache:
        _cache[path] = path.read_text(encoding="utf-8", errors="replace").splitlines()
    return _cache[path]


def resolve(rel):
    """报告里写的是简写（sim/SimHost.java），这里补全到真实路径。

    带省略号的（test/.../Foo.java）不解析；补不全时按文件名在两侧源集里找唯一命中。
    """
    rel = rel.strip()
    if "..." in rel:
        return None
    for base in (MAIN, TEST):
        candidate = base / rel
        if candidate.is_file():
            return candidate
    tail = rel.split("/")[-1]
    for base in (MAIN, TEST):
        hits = [h for h in base.rglob(tail) if h.is_file()]
        if len(hits) == 1:
            return hits[0]
    return None


def spans(spec):
    """:12 / :12-21 / :12,34 / :12-21,34-56 → [(a, b), ...]"""
    out = []
    for chunk in spec.split(","):
        chunk = chunk.strip()
        if not chunk:
            continue
        try:
            if "-" in chunk:
                a, b = chunk.split("-", 1)
                out.append((int(a), int(b)))
            else:
                out.append((int(chunk), int(chunk)))
        except ValueError:
            continue
    return out


def main():
    report = REPORT.read_text(encoding="utf-8")

    rows = []
    unresolved = []
    checked = 0

    for lineno, line in enumerate(report.splitlines(), 1):
        # 两种写法（带文件名 / 裸 :123）合并成一个按出现位置排序的事件流，
        # 这样裸引用只会归属到它**前面紧邻**的文件名，而不是本行最后一个。
        events = []
        for m in FILE_RE.finditer(line):
            events.append((m.start(1), "file", m.group(1), m.group(2)))
        for m in BARE_RE.finditer(line):
            events.append((m.start(1), "bare", None, m.group(1)))
        events.sort()

        current = None
        for _, kind, rel, spec in events:
            if kind == "file":
                current = resolve(rel)
                if current is None:
                    unresolved.append((lineno, rel, spec, "文件找不到"))
                    continue
            elif current is None:
                unresolved.append((lineno, "(裸引用，前面没有文件名)", spec, "无法归属"))
                continue

            text = _lines(current)
            for a, b in spans(spec):
                for n in sorted({a, b}):
                    checked += 1
                    if n < 1 or n > len(text):
                        rows.append((lineno, current.name, n,
                                     "<<OUT OF RANGE: 文件只有 %d 行>>" % len(text)))
                    else:
                        rows.append((lineno, current.name, n, text[n - 1].strip()[:110]))

    buf = ["已核对行引用：%d" % checked, "未解析：%d" % len(unresolved)]
    for lineno, rel, spec, why in unresolved:
        buf.append("  报告第 %d 行  %s:%s  (%s)" % (lineno, rel, spec, why))
    buf.append("")
    for lineno, name, n, content in rows:
        buf.append("报告%-4d %-30s %5d | %s" % (lineno, name, n, content))
    out = "\n".join(buf)

    if len(sys.argv) > 1:
        Path(sys.argv[1]).write_text(out, encoding="utf-8", newline="\n")
    else:
        print(out)


if __name__ == "__main__":
    main()
