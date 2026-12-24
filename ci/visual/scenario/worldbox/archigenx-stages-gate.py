#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Item 534 判据：屋型库嵌套结构（群系外层 → 阶段内层）在云端场景里成立。

读 archigenx-stages 场景的 readings.json，判：
  1. 三座 birch 城(birch_t1/t2/t4)与一座 jungle 城(jungle_t2)都建起来、开了房、落了块；
  2. 嵌套 A（阶段变体在群系内）：birch 三城跨 tier1/2/4 模板恒为 birch —— 群系风格不变；
  3. 规模随阶段变大：housesRequested(birch_t1) < (birch_t2) < (birch_t4)，tier 也 1<2<4；
  4. 嵌套 B（群系变体）：同 tier2 下 birch 城模板=birch、jungle 城模板=jungle，且两者不同；
  5. 木料可辨：jungle 近景的丛林木占比高于 birch 近景，birch 近景的浅木占比高于 jungle；
  6. 每城全景+近景非黑像素 >= 0.35、色桶 >= 40（图不能是黑屏/纯色）。

判据 2/4 是相对量（同场景内互比），不依赖绝对色值；判据 5 的木料分类口径在场景侧算出，本脚本只比大小。
"""
import json
import os
import sys

OUT = os.environ.get("VB_OUT_DIR", "build/cloud-archigenx-stages")
SHOT_DIR = os.environ.get("VB_SHOT_DIR", os.path.join(OUT, "shots"))
PATH = os.path.join(SHOT_DIR, "readings.json")
if not os.path.exists(PATH):
    PATH = os.path.join(OUT, "readings.json")
FAILS = []


def check(ok, text):
    if not ok:
        FAILS.append(text)
    print(("PASS " if ok else "FAIL ") + text)


def shots_ok(city, tag):
    # Item 534 返工：types 为多类型同框近景，同样必须非黑（证明市政/餐饮/生活/住宅都拍到了）。
    for kind in ("panorama", "closeup", "types"):
        st = (city.get("shots") or {}).get(kind) or {}
        check(st.get("non_black", 0) >= 0.35,
              "%s %s 非黑像素>=0.35，实际=%s" % (tag, kind, st.get("non_black")))
        check(st.get("color_buckets", 0) >= 40,
              "%s %s 色桶>=40，实际=%s" % (tag, kind, st.get("color_buckets")))


def wood(city):
    return ((city.get("shots") or {}).get("closeup") or {}).get("wood") or {}


def main():
    if not os.path.exists(PATH):
        print("FAIL readings.json 不存在：" + PATH)
        sys.exit(1)
    with open(PATH, encoding="utf-8") as f:
        data = json.load(f)
    cities = {c["tag"]: c for c in data.get("cities", [])}
    for tag in ("birch_t1", "birch_t2", "birch_t4", "jungle_t2"):
        check(tag in cities, tag + " 城存在")
    if FAILS:
        print("verdict=FAIL 失败项=" + str(len(FAILS)))
        sys.exit(1)

    b1, b2, b4, j2 = cities["birch_t1"], cities["birch_t2"], cities["birch_t4"], cities["jungle_t2"]

    for c, tag, tier, tpl in ((b1, "birch_t1", 1, "birch"), (b2, "birch_t2", 2, "birch"),
                              (b4, "birch_t4", 4, "birch"), (j2, "jungle_t2", 2, "jungle")):
        check(c.get("tier") == tier, "%s tier=%d，实际=%s" % (tag, tier, c.get("tier")))
        check(c.get("template") == tpl, "%s 模板=%s，实际=%s" % (tag, tpl, c.get("template")))
        check(int(c.get("block_count", 0)) > 0, "%s 房屋落块>0，实际=%s" % (tag, c.get("block_count")))
        shots_ok(c, tag)

    # 判据 2：同群系跨 tier 模板恒定（群系风格不变）。
    check(b1.get("template") == "birch" and b2.get("template") == "birch" and b4.get("template") == "birch",
          "嵌套A：birch 三城跨 tier1/2/4 模板恒为 birch")

    # 判据 3：规模随阶段变大（housesRequested = HOUSE_CAP[tier]）。
    try:
        hr1 = int(b1.get("houses_requested"))
        hr2 = int(b2.get("houses_requested"))
        hr4 = int(b4.get("houses_requested"))
        check(hr1 < hr2 < hr4, "规模随阶段变大：housesRequested %d < %d < %d" % (hr1, hr2, hr4))
    except (TypeError, ValueError):
        check(False, "housesRequested 缺失，无法判规模（birch_t1/t2/t4）")

    # 判据 4：不同群系同 tier 模板不同（群系变体）。
    check(b2.get("tier") == 2 and j2.get("tier") == 2, "birch_t2 与 jungle_t2 同为 tier2")
    check(b2.get("template") == "birch" and j2.get("template") == "jungle", "birch_t2=birch、jungle_t2=jungle")
    check(b2.get("template") != j2.get("template"), "嵌套B：同 tier2 下两群系模板不同")

    # 判据 5：木料可辨（相对量）。
    wb, wj = wood(b2), wood(j2)
    check(wj.get("jungle_wood", 0) > wb.get("jungle_wood", 0),
          "jungle 近景丛林木占比高于 birch：%.4f > %.4f" % (wj.get("jungle_wood", 0), wb.get("jungle_wood", 0)))
    check(wb.get("light_wood", 0) > wj.get("light_wood", 0),
          "birch 近景浅木占比高于 jungle：%.4f > %.4f" % (wb.get("light_wood", 0), wj.get("light_wood", 0)))

    if FAILS:
        print("verdict=FAIL 失败项=" + str(len(FAILS)))
        sys.exit(1)
    print("verdict=PASS 全部判据通过")


if __name__ == "__main__":
    main()
