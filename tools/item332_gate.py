#!/usr/bin/env python3
"""Item 332 判据：远景精灵树点必须等于世界里真实树干列。

输入是 item332.sh 从日志里 grep 出来的三行读数（每种取样区各一行）：
  [worldbox] [trees-region] kind=forest x0=.. z0=.. x1=.. z1=.. window=160
  [worldbox] [trees-real]   tag=forest x0=.. z0=.. x1=.. z1=.. trunks=N logs=N leaves=N
  [worldbox] [trees-sprite] tag=forest x0=.. z0=.. x1=.. z1=.. sprites=N sites=N version=N

判据（不放宽）：
  1) forest / open / city 三个区都有读数，且读数矩形与 region 行一致；
  2) 每个区 abs(sprites - trunks) / max(1, trunks) <= 0.10；
  3) 空地区的 sprites <= max(5, 0.5 * 森林区 sprites)（空地明显比森林稀，挡住旧版均匀撒树）；
  4) 缺行 / 解析失败判红。
末行打印 verdict=PASS|FAIL；失败退出码 1。
"""

import argparse
import re
import sys

TOLERANCE = 0.10
OPEN_RATIO = 0.5
OPEN_FLOOR = 5
KINDS = ("forest", "open", "city")
KV = re.compile(r"(\w+)=(-?\d+)")


def parse(text):
    regions = {}
    real = {}
    sprites = {}
    for line in text.splitlines():
        if "[trees-region]" in line:
            m = re.search(r"kind=(\w+)", line)
            if m:
                regions[m.group(1)] = {k: int(v) for k, v in KV.findall(line)}
        elif "[trees-real]" in line:
            m = re.search(r"tag=(\w+)", line)
            if m:
                real[m.group(1)] = {k: int(v) for k, v in KV.findall(line)}
        elif "[trees-sprite]" in line:
            m = re.search(r"tag=(\w+)", line)
            if m:
                sprites[m.group(1)] = {k: int(v) for k, v in KV.findall(line)}
    return regions, real, sprites


def evaluate(text):
    regions, real, sprites = parse(text)
    failures = []
    lines = []

    def check(ok, msg):
        lines.append(("PASS " if ok else "FAIL ") + msg)
        if not ok:
            failures.append(msg)

    for kind in KINDS:
        if kind not in regions:
            check(False, f"region {kind}: 缺 [trees-region] 行")
            continue
        reg = regions[kind]
        if reg.get("x1", 0) - reg.get("x0", 0) + 1 != 160 or reg.get("z1", 0) - reg.get("z0", 0) + 1 != 160:
            check(False, f"region {kind}: 取样窗不是 160×160：{reg}")
        if kind not in real:
            check(False, f"real {kind}: 缺 [trees-real] 行")
            continue
        if kind not in sprites:
            check(False, f"sprite {kind}: 缺 [trees-sprite] 行")
            continue
        r = real[kind]
        s = sprites[kind]
        coords_ok = all(reg.get(k) == r.get(k) == s.get(k) for k in ("x0", "z0", "x1", "z1"))
        check(coords_ok, f"{kind}: 三个读数矩形一致 x0/z0/x1/z1"
              + ("" if coords_ok else f" region={reg} real={r} sprite={s}"))
        trunks = r.get("trunks", 0)
        sp = s.get("sprites", 0)
        err = abs(sp - trunks) / max(1, trunks)
        check(err <= TOLERANCE,
              f"{kind}: sprites={sp} trunks={trunks} 相对误差={err:.4f}（要求 <= {TOLERANCE:.2f}）")

    if "forest" in sprites and "open" in sprites:
        forest_sp = sprites["forest"].get("sprites", 0)
        open_sp = sprites["open"].get("sprites", 0)
        limit = max(OPEN_FLOOR, int(OPEN_RATIO * forest_sp))
        check(open_sp <= limit,
              f"open 稀疏：sprites={open_sp} <= {limit}（森林区 {forest_sp} 的 {OPEN_RATIO:.0%}，至少 {OPEN_FLOOR}）")
    else:
        check(False, "open 稀疏：缺 forest/open 的 sprite 读数")

    verdict = "PASS" if not failures else "FAIL"
    return lines, verdict, len(failures)


def selftest():
    sys.path.insert(0, __file__.rsplit("/", 1)[0] if "/" in __file__ else ".")
    import item332_fixture
    overall = 0
    for mode, want in (("legacy", "FAIL"), ("fixed", "PASS")):
        text = item332_fixture.render(mode)
        lines, verdict, fails = evaluate(text)
        print(f"== selftest {mode}（期望 {want}）==")
        for line in lines:
            print(line)
        print(f"verdict={verdict}")
        if verdict != want:
            overall = 1
    return overall


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("readings", nargs="?")
    ap.add_argument("--selftest", action="store_true")
    args = ap.parse_args()
    if args.selftest:
        sys.exit(selftest())
    if not args.readings:
        ap.error("需要 readings 文件，或 --selftest")
    with open(args.readings, encoding="utf-8", errors="replace") as f:
        text = f.read()
    lines, verdict, fails = evaluate(text)
    for line in lines:
        print(line)
    print(f"verdict={verdict}")
    sys.exit(0 if verdict == "PASS" else 1)


if __name__ == "__main__":
    main()
