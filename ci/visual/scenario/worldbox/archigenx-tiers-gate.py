#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Item 530 判据门禁：读 archigenx_tiers_scene 产出的 readings.json，按字面量断两条轴。

A 轴「不同群系同阶段」：同 tier3 的 birch/jungle/desert 三城，模板互不相同（群系风格有区分度）。
B 轴「同群系不同阶段」：同 birch 群系的 tier2/tier4 两城，模板一致（群系风格不随 tier 变）。
另：模板命中期望桶模板（birch/jungle/sand）；每栋 seed 唯一（有界种子集合内不重复）。
退出码 0 过 / 1 不过。
"""
import json
import os
import sys


def main():
    path = sys.argv[1] if len(sys.argv) > 1 else "build/cloud-archigenx-tiers/readings.json"
    if not os.path.isfile(path):
        print("[FAIL] readings.json 不存在: %s" % path)
        return 1
    d = json.load(open(path, encoding="utf-8"))
    cities = d.get("cities", [])
    if len(cities) < 4:
        print("[FAIL] 城数 %d 不足（至少 4 座：A 轴 3 + B 轴 2，有重叠 birch）" % len(cities))
        return 1
    problems = []
    # 模板命中期望
    for c in cities:
        tpl = c.get("template")
        exp = c.get("expected_template")
        if exp and tpl != exp:
            problems.append("%s 模板=%s 期望=%s" % (c.get("tag"), tpl, exp))
        if not c.get("template_matches_expected"):
            problems.append("%s template_matches_expected 不为真" % c.get("tag"))
    # A 轴：不同群系同 tier，模板互不相同
    a = [c for c in cities if c.get("axis") == "different_biome_same_tier"]
    a_tpls = [c.get("template") for c in a]
    if len(a) < 3 or len(set(a_tpls)) != len(a_tpls):
        problems.append("A 轴不同群系同 tier 模板撞车: %s" % a_tpls)
    # B 轴：同群系不同 tier，模板一致
    b = [c for c in cities if c.get("axis") == "same_biome_different_tier"]
    b_tpls = [c.get("template") for c in b]
    if len(b) < 2 or len(set(b_tpls)) > 1:
        problems.append("B 轴同群系不同 tier 模板不一致: %s" % b_tpls)
    # 每栋 seed 唯一（有界集合内不重复）
    for c in cities:
        seeds = c.get("distinct_seeds", 0)
        placed = c.get("houses_placed", 0)
        if placed and seeds != placed:
            problems.append("%s seed 数 %d != 栋数 %d" % (c.get("tag"), seeds, placed))
    if problems:
        print("[FAIL] 530 判据未过：")
        for p in problems:
            print("  - " + p)
        return 1
    print("[OK] 530 判据过：A 轴模板=%s（互不相同） B 轴模板=%s（一致）" % (a_tpls, b_tpls))
    return 0


if __name__ == "__main__":
    sys.exit(main())
