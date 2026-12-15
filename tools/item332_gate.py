#!/usr/bin/env python3
"""Item 332 判据：远景精灵树点必须等于世界里真实树干列。

输入是 item332.sh 从日志里 grep 出来的三行读数（每种取样区各一行）：
  [worldbox] [trees-region] kind=forest x0=.. z0=.. x1=.. z1=.. window=160
  [worldbox] [trees-real]   tag=forest x0=.. z0=.. x1=.. z1=.. trunks=N logs=N leaves=N
  [worldbox] [trees-sprite] tag=forest x0=.. z0=.. x1=.. z1=.. sprites=N sites=N mesh_ready=0|1 version=N

判据（不放宽）：
  1) forest / open / city 三个区都有读数，且读数矩形与 region 行一致；
  2) 每个区 abs(sprites - trunks) / max(1, trunks) <= 0.10；
  3) 空地区的 sprites <= max(5, 0.5 * 森林区 sprites)（空地明显比森林稀，挡住旧版均匀撒树）；
  4) 精灵行 mesh_ready 必须为 1（网格没建 / 精灵层关掉时判红，挡住「表里有数但没画」的假绿）；
  5) 缺行 / 缺字段 / 解析失败判红（count 缺失不当 0）。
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


REGION_KEYS = ("x0", "z0", "x1", "z1", "window")
REAL_KEYS = ("x0", "z0", "x1", "z1", "trunks", "logs", "leaves")
SPRITE_KEYS = ("x0", "z0", "x1", "z1", "sprites", "sites", "version", "mesh_ready")


def _ints(line, keys):
    """整数字段全要齐才算一行；缺任何一个返回 None（缺字段不当 0）。"""
    got = dict(KV.findall(line))
    out = {}
    for k in keys:
        if k not in got:
            return None
        out[k] = int(got[k])
    return out


def parse(text):
    """解析读数行。缺字段的行不算数，但会把该区标成「有坏行」，交给 evaluate 判红。

    不能只把坏行丢掉：同一区先来一条完整行、后跟一条缺字段的坏行时，
    只丢坏行会让 evaluate 拿着前一条照样判绿，那条坏行等于没看见。
    """
    regions = {}
    real = {}
    sprites = {}
    broken = set()
    for line in text.splitlines():
        if "[trees-region]" in line:
            m = re.search(r"kind=(\w+)", line)
            rec = _ints(line, REGION_KEYS)
            if not m:
                continue
            kind = m.group(1)
            if rec:
                regions[kind] = rec
            else:
                broken.add(("region", kind))
        elif "[trees-real]" in line:
            m = re.search(r"tag=(\w+)", line)
            rec = _ints(line, REAL_KEYS)
            if not m:
                continue
            kind = m.group(1)
            if rec:
                real[kind] = rec
            else:
                broken.add(("real", kind))
        elif "[trees-sprite]" in line:
            m = re.search(r"tag=(\w+)", line)
            rec = _ints(line, SPRITE_KEYS)
            if not m:
                continue
            kind = m.group(1)
            if rec:
                sprites[kind] = rec
            else:
                broken.add(("sprite", kind))
    return regions, real, sprites, broken


def evaluate(text):
    regions, real, sprites, broken = parse(text)
    failures = []
    lines = []

    def check(ok, msg):
        lines.append(("PASS " if ok else "FAIL ") + msg)
        if not ok:
            failures.append(msg)

    for kind in KINDS:
        for src in ("region", "real", "sprite"):
            if (src, kind) in broken:
                check(False, f"{src} {kind}: 读数行缺字段或解析失败（{src} {kind} 的坏行不能被前面的好行盖住）")
        if kind not in regions:
            check(False, f"region {kind}: 缺 [trees-region] 行")
            continue
        reg = regions[kind]
        if reg["x1"] - reg["x0"] + 1 != 160 or reg["z1"] - reg["z0"] + 1 != 160:
            check(False, f"region {kind}: 取样窗不是 160×160：{reg}")
        if kind not in real:
            check(False, f"real {kind}: 缺 [trees-real] 行")
            continue
        if kind not in sprites:
            check(False, f"sprite {kind}: 缺 [trees-sprite] 行")
            continue
        r = real[kind]
        s = sprites[kind]
        coords_ok = all(reg[k] == r[k] == s[k] for k in ("x0", "z0", "x1", "z1"))
        check(coords_ok, f"{kind}: 三个读数矩形一致 x0/z0/x1/z1"
              + ("" if coords_ok else f" region={reg} real={r} sprite={s}"))
        if s["mesh_ready"] != 1:
            check(False, f"{kind}: 树网格未就绪 mesh_ready={s['mesh_ready']}（没画树，别拿表里的数凑）")
        trunks = r["trunks"]
        sp = s["sprites"]
        err = abs(sp - trunks) / max(1, trunks)
        check(err <= TOLERANCE,
              f"{kind}: sprites={sp} trunks={trunks} 相对误差={err:.4f}（要求 <= {TOLERANCE:.2f}）")

    if "forest" in sprites and "open" in sprites:
        forest_sp = sprites["forest"]["sprites"]
        open_sp = sprites["open"]["sprites"]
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

    # 坏行不许被前面的好行盖住：forest 先一条完整 sprite 行，后跟一条缺 sprites 的坏行
    base = item332_fixture.render("fixed")
    broken = base + "\n[worldbox] [trees-sprite] tag=forest x0=488 z0=488 x1=647 z1=647 sites=999 version=99\n"
    lines, verdict, fails = evaluate(broken)
    print("== selftest broken（期望 FAIL）==")
    for line in lines:
        if line.startswith("FAIL") and "坏行" in line:
            print(line)
    print(f"verdict={verdict}")
    if verdict != "FAIL":
        overall = 1
    else:
        print("PASS broken: 缺字段的 sprite 行被判红")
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
