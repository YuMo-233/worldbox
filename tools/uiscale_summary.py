#!/usr/bin/env python3
"""Item 117：把 docs/debug_shots/ui-scale/rects-*.txt 汇总成一张 markdown 表（报告 / GATES 用）。

用法：
    PYTHONIOENCODING=utf-8 python tools/uiscale_summary.py [目录]

每行一组「档位 + 窗口 + 状态」，判定直接复用 tools/uiscale_check.py（子进程跑，口径不会漂）。
"""
import os
import re
import subprocess
import sys

ROOTS = ("#status", "#panel", "#eventlog", "#selpanel")
HERE = os.path.dirname(os.path.abspath(__file__))
CHECK = os.path.join(HERE, "uiscale_check.py")
NAME = re.compile(r"rects-(s(\d+)-(\d+)x(\d+))-(hud|sel)\.txt$")


def run(path):
    out = subprocess.run([sys.executable, CHECK, path], capture_output=True, text=True,
                         encoding="utf-8", errors="replace")
    text = out.stdout
    begin = re.search(r"BEGIN guiScale=(\d+) window=(\d+)x(\d+) gui=(\d+)x(\d+)", text)
    roots = re.search(r"ROOTS (.*)", text)
    bounds = re.search(r"BOUNDS 检查了 (\d+) 个可见元素，越界 (\d+) 个", text)
    overlap = re.search(r"OVERLAP 可见根 (\d+) 个，相交 (\d+) 对", text)
    return {
        "pass": out.returncode == 0,
        "begin": begin.groups() if begin else None,
        "roots": roots.group(1) if roots else "",
        "checked": int(bounds.group(1)) if bounds else -1,
        "oob": int(bounds.group(2)) if bounds else -1,
        "roots_n": int(overlap.group(1)) if overlap else -1,
        "overlap": int(overlap.group(2)) if overlap else -1,
        "fails": [l for l in text.splitlines() if l.startswith("FAIL ")],
    }


def root_map(roots_text):
    # 注意：矩形自身带逗号，不能按逗号切，直接全局 findall
    m = {}
    for mm in re.finditer(r"(#[A-Za-z0-9_-]+)\[[^\]]*\]="
                          r"(-?\d+),(-?\d+),(\d+),(\d+)", roots_text):
        m[mm.group(1)] = tuple(int(mm.group(i)) for i in range(2, 6))
    return m


def main():
    shots = sys.argv[1] if len(sys.argv) > 1 else os.path.join(HERE, "..", "docs", "debug_shots", "ui-scale")
    files = []
    for name in os.listdir(shots):
        m = NAME.match(name)
        if m:
            files.append((int(m.group(2)), int(m.group(3)), int(m.group(4)), m.group(5), name))
    if not files:
        print("没找到 rects-*.txt（先跑 tools/uiscale_matrix.sh）")
        return 1
    files.sort()

    print("| 组 | 档 | 窗口(MC 报) | GUI 视口 | #status | #panel | #eventlog | #selpanel | 元素/越界 | 相交 | 结果 |")
    print("|---|---|---|---|---|---|---|---|---|---|---|")
    bad = 0
    for scale, _w, _h, state, name in files:
        r = run(os.path.join(shots, name))
        b = r["begin"]
        if not b:
            print(f"| {name} | - | - | - | - | - | - | - | - | - | FAIL 探针没跑 |")
            bad += 1
            continue
        gs, win_w, win_h, gui_w, gui_h = b
        rm = root_map(r["roots"])
        cells = []
        for root in ROOTS:
            v = rm.get(root)
            cells.append(f"{v[0]},{v[1]},{v[2]}×{v[3]}" if v else "—")
        tag = f"{name[6:-4]}".replace("-", " ", 1)
        verdict = "PASS" if r["pass"] else "FAIL " + ";".join(r["fails"][:2])
        if not r["pass"]:
            bad += 1
        print(f"| {tag} | {gs} | {win_w}×{win_h} | {gui_w}×{gui_h} | " + " | ".join(cells)
              + f" | {r['checked']}/{r['oob']} | {r['overlap']} | {verdict} |")
    print(f"\n共 {len(files)} 份探针输出，FAIL {bad} 份。")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())