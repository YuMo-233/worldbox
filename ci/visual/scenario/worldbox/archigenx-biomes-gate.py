#!/usr/bin/env python3
"""Item 528 判据：群系模板生效。

读 archigenx-biomes 场景的 readings.json（模板选择/落块数/facadeWidth/图像统计），判：
  1. 三城都建起来且生长完成、有落块记录、落块数 > 0；
  2. birch 城模板=birch、jungle 城模板=jungle、plains 对照组不走群系模板（证明确实按群系区分，
     不是所有城都被替换）；
  3. 同城每栋样式有随机区分：每城 facadeWidth >= 2 种；
  4. 六张图非黑像素 >= 0.35、色桶 >= 40（图不能是黑屏/纯色）；
  5. 群系木料可辨：白桦城浅木占比高于丛林城，丛林城红棕木占比高于白桦城（全景与近景各判一次）。

判据 5 是相对量（同一场景内白桦城与丛林城互相比），不依赖绝对色值阈值；
木料色判定在场景侧用同一套分类器算好，本脚本只比大小。
"""
import json
import os
import sys

OUT = os.environ.get("VB_OUT_DIR", "build/cloud-archigenx-biomes")
SHOT_DIR = os.path.join(OUT, "shots")
PATH = os.path.join(SHOT_DIR, "readings.json")
if not os.path.exists(PATH):
    PATH = os.path.join(OUT, "readings.json")
FAILS = []


def check(ok, text):
    if not ok:
        FAILS.append(text)
    print(("PASS " if ok else "FAIL ") + text)


def main():
    if not os.path.exists(PATH):
        print("FAIL readings.json 不存在：" + PATH)
        sys.exit(1)
    with open(PATH, encoding="utf-8") as f:
        data = json.load(f)
    cities = {c["tag"]: c for c in data["cities"]}
    for tag in ("birch", "plains", "jungle"):
        check(tag in cities, tag + " 城存在")
    if FAILS:
        print("verdict=FAIL 失败项=" + str(len(FAILS)))
        sys.exit(1)
    b = cities["birch"]
    j = cities["jungle"]
    p = cities["plains"]
    for c, tag in ((b, "birch"), (j, "jungle"), (p, "plains")):
        check(bool(c.get("growth_done")), tag + " 城生长完成")
        check(bool(c.get("block_counts")), tag + " 城有落块记录")
        check(all(int(n) > 0 for n in c.get("block_counts", [])), tag + " 城落块数 > 0")
    check(b.get("template") == "birch", "birch 城群系模板=birch，实际=" + str(b.get("template")))
    check(j.get("template") == "jungle", "jungle 城群系模板=jungle，实际=" + str(j.get("template")))
    check(p.get("template") not in ("birch", "jungle"),
          "plains 对照组不走群系模板（证明按群系区分），实际=" + str(p.get("template")))
    check("birch" in b.get("templates_used", []) and "jungle" not in b.get("templates_used", []),
          "birch 城只用白桦模板，实际=" + str(b.get("templates_used")))
    check("jungle" in j.get("templates_used", []) and "birch" not in j.get("templates_used", []),
          "jungle 城只用丛林模板，实际=" + str(j.get("templates_used")))
    check(len(b.get("facade_widths", [])) >= 2, "birch 城 facadeWidth >= 2 种（同城样式随机区分），实际=" + str(b.get("facade_widths")))
    check(len(j.get("facade_widths", [])) >= 2, "jungle 城 facadeWidth >= 2 种，实际=" + str(j.get("facade_widths")))
    for c, tag in ((b, "birch"), (p, "plains"), (j, "jungle")):
        for kind in ("panorama", "closeup"):
            st = c["shots"]["stats_" + kind]
            png = st.get("png", {})
            check(float(png.get("non_black", 0)) >= 0.35,
                  tag + " " + kind + " 非黑像素 >= 0.35，实际=" + str(png.get("non_black")))
            check(int(png.get("color_buckets", 0)) >= 40,
                  tag + " " + kind + " 色桶 >= 40，实际=" + str(png.get("color_buckets")))
    for kind in ("panorama", "closeup"):
        bw = b["shots"]["stats_" + kind]["wood"]
        jw = j["shots"]["stats_" + kind]["wood"]
        check(float(bw["light_wood"]) > float(jw["light_wood"]),
              "白桦城浅木占比高于丛林城（" + kind + "）：" + str(bw["light_wood"]) + " > " + str(jw["light_wood"]))
        check(float(jw["jungle_wood"]) > float(bw["jungle_wood"]),
              "丛林城红棕木占比高于白桦城（" + kind + "）：" + str(jw["jungle_wood"]) + " > " + str(bw["jungle_wood"]))
    print("verdict=" + ("PASS" if not FAILS else "FAIL") + " 失败项=" + str(len(FAILS)))
    sys.exit(1 if FAILS else 0)


main()