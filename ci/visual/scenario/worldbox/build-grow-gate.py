#!/usr/bin/env python3
"""Item 372 P2 判据：读 build-grow 场景落下的 readings.json，逐帧解析客户端日志的
「build-growth 判据」读数，判「网格 → 道路 → 房屋」的起势顺序与完成帧。

只读数值，不读图（图由人看）。任何一条不满足就 exit 1。
"""
import json
import os
import re
import sys

OUT = os.environ.get("VB_OUT_DIR", "build/cloud-build-grow")
SHOT_DIR = os.environ.get("VB_SHOT_DIR", os.path.join(OUT, "shots"))
GROW_LINE = re.compile(
    r"build-growth 判据 城#(\d+) 已铺=(\d+)/(\d+) 帧龄=(\d+)ms "
    r"显示网格=([\d.]+) 显示道路=([\d.]+) 显示房屋=([\d.]+) "
    r"目标道路=([\d.]+) 目标房屋=([\d.]+)")


def parse(line):
    if not line:
        return None
    m = GROW_LINE.search(line)
    if not m:
        return None
    return {"city": int(m.group(1)), "placed": int(m.group(2)), "total": int(m.group(3)),
            "age_ms": int(m.group(4)), "grid": float(m.group(5)), "road": float(m.group(6)),
            "house": float(m.group(7)), "target_road": float(m.group(8)), "target_house": float(m.group(9))}


def main():
    path = os.path.join(SHOT_DIR, "readings.json")
    if not os.path.isfile(path):
        path = os.path.join(OUT, "readings.json")
    if not os.path.isfile(path):
        print("【失败】找不到 readings.json（%s / %s）" % (OUT, SHOT_DIR))
        return 1
    with open(path, "r", encoding="utf-8") as handle:
        report = json.load(handle)
    frames = report.get("frames", [])
    rows = []
    for fr in frames:
        p = parse(fr.get("reading")) or fr.get("parsed")
        if p:
            rows.append({"frame": fr["frame"], "file": fr.get("file"), "at": fr.get("at"), "r": p})
    fails = []

    def tag(row):
        r = row["r"]
        return "帧 %02d %s(龄 %dms 显示网格=%.3f 道路=%.3f 房屋=%.3f 已铺=%d/%d)" % (
            row["frame"], row["file"], r["age_ms"], r["grid"], r["road"], r["house"],
            r["placed"], r["total"])

    print("读数帧 %d / 拍图 %d，落城：%s" % (len(rows), len(frames), report.get("found")))
    if len(frames) < 8:
        fails.append("拍到的帧太少：%d < 8" % len(frames))
    if len(rows) < 6:
        fails.append("带 build-growth 读数的帧太少：%d < 6（客户端没吐判据？）" % len(rows))
    if not rows:
        for f in fails:
            print("【失败】" + f)
        return 1

    def first(cond):
        for row in rows:
            if cond(row["r"]):
                return row
        return None

    grid_start = first(lambda r: r["grid"] >= 0.05)
    grid_mid = first(lambda r: 0.10 <= r["grid"] <= 0.92)
    grid_full = first(lambda r: r["grid"] >= 0.999)
    road_start = first(lambda r: r["road"] >= 0.02)
    house_start = first(lambda r: r["house"] >= 0.02)
    road_full = first(lambda r: r["road"] >= 0.98)
    house_full = first(lambda r: r["house"] >= 0.98)
    done = first(lambda r: r["total"] > 0 and r["placed"] == r["total"]
                 and r["road"] >= 0.98 and r["house"] >= 0.98)

    checks = []
    if grid_start and grid_full:
        checks.append(("网格显形（起势→完整）",
                       "帧 %02d → 帧 %02d；%s → %s" % (grid_start["frame"], grid_full["frame"],
                                                        tag(grid_start), tag(grid_full)), True))
    else:
        checks.append(("网格显形", "没有看到 显示网格 从 <0.05 到 ≥0.999 的过程", False))
    if grid_mid:
        checks.append(("网格浮现中间帧（由内向外）", tag(grid_mid), True))
    else:
        checks.append(("网格浮现中间帧", "没有采到 0.10≤显示网格≤0.92 的中间帧", False))

    seq_ok = bool(grid_start and road_start and house_start
                  and grid_start["frame"] < road_start["frame"] < house_start["frame"])
    seq_text = "网格起(帧%s) 道路起(帧%s) 房屋起(帧%s)" % tuple(
        ("--" if x is None else "%02d" % x["frame"]) for x in (grid_start, road_start, house_start))
    checks.append(("起势顺序 网格→道路→房屋", seq_text, seq_ok))
    if grid_full and house_start:
        checks.append(("网格完整后房屋才起势", "网格完整帧 %02d ≤ 房屋起势帧 %02d" % (
            grid_full["frame"], house_start["frame"]), grid_full["frame"] <= house_start["frame"]))
    else:
        checks.append(("网格完整后房屋才起势", "缺网格完整帧或房屋起势帧", False))

    for label, row in (("道路长满", road_full), ("房屋显示率达标", house_full)):
        if row:
            checks.append((label, tag(row), True))
        else:
            checks.append((label, "没有采到该分项 ≥0.98 的帧", False))
    if done:
        checks.append(("生长完成帧（铺满且道路、房屋显示达标）", tag(done), True))
    else:
        checks.append(("生长完成帧（铺满且道路、房屋显示达标）", "缺少两项显示率同时 ≥0.98 的铺满帧", False))
    last = rows[-1]["r"]
    ok_last = last["total"] > 0 and last["placed"] == last["total"]
    checks.append(("末帧账实相符（已铺=总量）",
                   "已铺=%d/%d" % (last["placed"], last["total"]), ok_last))
    targets_full = last["target_road"] >= 0.999 and last["target_house"] >= 0.999
    checks.append(("末帧道路和房屋均铺满", "目标道路=%.3f 目标房屋=%.3f" % (
        last["target_road"], last["target_house"]), targets_full))
    city_ids = {row["r"]["city"] for row in rows}
    checks.append(("读数同城", "城号集合 %s" % sorted(city_ids), len(city_ids) == 1))

    for i, (label, detail, ok) in enumerate(checks, 1):
        print("%s 判据[%d] %s：%s" % ("【通过】" if ok else "【失败】", i, label, detail))
        if not ok:
            fails.append("%s：%s" % (label, detail))
    ledger = report.get("ledger_line")
    print("判据[账本] 建城账本：%s" % (ledger or "（场景没收着 build status 行）"))
    print()
    if fails:
        print("结论：【失败】%d 条不达标" % len(fails))
        for f in fails:
            print("  - " + f)
        return 1
    print("结论：【通过】网格浮现→道路→房屋 顺序与完成帧全部可读")
    return 0


if __name__ == "__main__":
    sys.exit(main())
