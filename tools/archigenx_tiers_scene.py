#!/usr/bin/env python3
# Item 530 云端场景：群系分桶 x 阶段（tier）双维验证近景。
#
# 郁酱验收口径：建筑类型是屋型属性标签（不另起维度），屋型库是 biome(群系外层) -> tier(阶段内层)
# -> house。验收两组近景：
#   A「不同群系同阶段」：birch_forest / jungle / desert 三城，同 tier3（pop=500）——
#      证明不同群系桶选到不同模板（birch / jungle / sand），群系风格有区分度；
#   B「同群系不同阶段」：birch_forest 两城 tier2（pop=120）与 tier4（pop=900）——
#      证明同群系桶模板不变、规模随 tier 变（同一风格，房子大小不同）。
#
# 群系用 /fillbiome 现造（沙盒只生成 plains/forest/desert，见 Item 446）；tier 用建城人口控。
# 取图/木料分类器/八方位近景机位复用 Item 528 的 archigenx_biomes_scene 模块函数。
import json
import os
import re
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import archigenx_biomes_scene as A  # 复用 take/take_best/closeup_cams/wood_fractions 等
import city_plan_scene as S

OUT = os.environ.get("VB_OUT_DIR", "build/cloud-archigenx-tiers")
SHOT_DIR = os.path.join(OUT, "shots")
A.SHOT_DIR = SHOT_DIR  # 覆盖 528 模块的取图目录，让复用函数写到本场景目录

SEED = int(os.environ.get("VB_SEED", "20261207"))
POP_T2 = int(os.environ.get("VB_POP_T2", "120"))    # [50,200) -> tier2
POP_T3 = int(os.environ.get("VB_POP_T3", "500"))    # [200,800) -> tier3
POP_T4 = int(os.environ.get("VB_POP_T4", "900"))    # >=800 -> tier4
GROW_WAIT = float(os.environ.get("VB_GROW_WAIT", "300"))
MIN_CITY_GAP = 260

# 新日志格式（CityBuilder 保留的 528 前缀 + 530 追加的分桶/tags 后缀）
BIOME_TPL = re.compile(
    r"城#(\d+) 群系模板=([a-z0-9_]+)（tier (\d+)）分桶=([a-z0-9_]+)（tags=([^）]*)）")
PER_HOUSE = A.PER_HOUSE
FIRST_HOUSE = A.FIRST_HOUSE
BUILD_BLOCKS = A.BUILD_BLOCKS

# (tag, 群系 key, pop, 期望模板, 轴标签)
REGIONS = [
    ("birch-t3", "minecraft:birch_forest", POP_T3, "birch", "different_biome_same_tier"),
    ("jungle-t3", "minecraft:jungle", POP_T3, "jungle", "different_biome_same_tier"),
    ("desert-t3", "minecraft:desert", POP_T3, "sand", "different_biome_same_tier"),
    ("birch-t2", "minecraft:birch_forest", POP_T2, "birch", "same_biome_different_tier"),
    ("birch-t4", "minecraft:birch_forest", POP_T4, "birch", "same_biome_different_tier"),
]


def wait_client(timeout=450):
    A.wait_client(timeout)


def biome_is(x, y, z, biome_id):
    return A.biome_is(x, y, z, biome_id)


def apply_biome(x, z, biome_key):
    return A.apply_biome(x, z, biome_key)


def try_found(cand, polity, pop, tag):
    return A.try_found(cand, polity, pop, tag)


def found_with_biome(tag, biome_key, anchors, used, polity, pop):
    tried = 0
    for cand in S.spot_candidates(anchors):
        if any(abs(cand[0] - x) < MIN_CITY_GAP and abs(cand[1] - z) < MIN_CITY_GAP
               for x, z in used):
            continue
        tried += 1
        if not apply_biome(cand[0], cand[1], biome_key):
            S.log("%s 候选 @(%d,%d) 群系未落位，换下一个", tag, cand[0], cand[1])
            continue
        res = try_found(cand, polity, pop, tag)
        if res:
            return res
        S.log("%s 候选 @(%d,%d) 建城被拒，换下一个", tag, cand[0], cand[1])
    raise SystemExit("%s 建城失败（试遍候选点 %d 个）" % (tag, tried))


def wait_growth(cid):
    return A.wait_growth(cid)


def build_info(cid):
    return A.build_info(cid)


def per_house(cid):
    return A.per_house(cid)


def capture(tag, prefer_wood, cams):
    return A.take_best("%s-closeup.png" % tag, cams, prefer=prefer_wood)


def main():
    os.makedirs(OUT, exist_ok=True)
    os.makedirs(SHOT_DIR, exist_ok=True)
    wait_client()
    try:
        S.http("/api/game/leave", {}, timeout=60)
        time.sleep(2)
    except Exception:
        pass
    S.log("新建世界 seed=%d", SEED)
    S.http("/api/game/create", {"name": "archigenx-tiers", "seed": str(SEED),
                                "gamemode": "creative", "worldType": "normal"}, timeout=180)
    time.sleep(3)
    S.pcmd("worldbox enter")
    time.sleep(3)
    S.pcmd("worldbox sim speed 0")
    S.pcmd("gamemode spectator Dev")
    S.pcmd("execute in worldbox:sandbox run gamerule doDaylightCycle false")
    S.pcmd("execute in worldbox:sandbox run gamerule doWeatherCycle false")
    S.pcmd("execute in worldbox:sandbox run time set 6000")
    S.pcmd("execute in worldbox:sandbox run weather clear")
    S.pcmd("worldbox ui labels on")
    S.pcmd("worldbox ui hud off")
    S.pcmd("worldbox ui panel off")
    S.pcmd("worldbox setup three %d" % SEED)
    S.wait_line(re.compile(r"setup three 完成"), 600, "setup three 完成")
    S.pcmd("worldbox sim speed 0")
    S.pcmd("execute in worldbox:sandbox run time set 6000")
    S.pcmd("execute in worldbox:sandbox run weather clear")
    tail = S.read_tail()
    anchors = [(int(m.group(5)), int(m.group(6))) for m in S.THREE_LINE.finditer(tail)]
    polity = 1
    pol = re.search(r"setup three：王国 #(\d+)", tail)
    if pol:
        polity = int(pol.group(1))
    for m in S.CITY_LINE.finditer(tail):
        pt = (int(m.group(2)), int(m.group(3)))
        if pt not in anchors:
            anchors.append(pt)
    S.log("已有城 %d 座，王国 #%d", len(anchors), polity)

    readings = {"seed": SEED, "pop_t2": POP_T2, "pop_t3": POP_T3, "pop_t4": POP_T4, "cities": []}
    used = []
    for tag, biome_key, pop, expected, axis in REGIONS:
        cid, spot = found_with_biome(tag, biome_key, anchors, used, polity, pop)
        used.append(spot)
        final = wait_growth(cid)
        info = build_info(cid)
        houses = per_house(cid)
        template = None
        bucket = None
        tags_hit = None
        for m in BIOME_TPL.finditer(S.read_tail()):
            if int(m.group(1)) == cid:
                template = m.group(2)
                bucket = m.group(4)
                tags_hit = m.group(5)
        distinct_seeds = sorted(set(h["seed"] for h in houses))
        templates_used = sorted(set(h["template"] for h in houses))
        fh = info.get("first_house")
        cams = A.closeup_cams(fh, spot)
        prefer = {"birch": "light_wood", "jungle": "jungle_wood"}.get(expected)
        close = capture(tag, prefer, cams)
        readings["cities"].append({
            "tag": tag, "axis": axis, "biome": biome_key, "city_id": cid, "spot": list(spot),
            "pop": pop, "tier": info.get("tier"), "template": template, "expected_template": expected,
            "bucket": bucket, "tags": tags_hit,
            "template_matches_expected": (template == expected) if template else False,
            "bucket_template_stable_across_tier": None,  # B 轴同群系各城模板应一致，由下面断言
            "growth": final, "plan_blocks": info.get("plan_blocks"),
            "houses_placed": info.get("houses_placed"),
            "distinct_seeds": len(distinct_seeds), "templates_used": templates_used,
            "first_house": fh, "closeup": close,
        })
    # B 轴断言：同群系（birch）各 tier 城模板一致（风格不变）。
    birch_tpl = {c["tier"]: c["template"] for c in readings["cities"]
                 if c["axis"] == "same_biome_different_tier"}
    if len(set(birch_tpl.values())) > 1:
        S.log("断言失败：同群系不同阶段模板不一致 %s", birch_tpl)
        readings["assert_same_biome_template_stable"] = False
    else:
        readings["assert_same_biome_template_stable"] = True
    # A 轴断言：不同群系同 tier 模板互不相同（区分度）。
    a_tpls = [c["template"] for c in readings["cities"]
              if c["axis"] == "different_biome_same_tier"]
    readings["assert_diff_biome_distinct"] = (len(set(a_tpls)) == len(a_tpls) and None not in a_tpls)

    with open(os.path.join(OUT, "readings.json"), "w", encoding="utf-8") as f:
        json.dump(readings, f, ensure_ascii=False, indent=1)
    S.log("场景结束：%s  A轴模板=%s B轴稳定=%s", OUT, a_tpls,
          readings["assert_same_biome_template_stable"])
    sys.exit(0)


if __name__ == "__main__":
    main()
