#!/usr/bin/env python3
"""Item 529 视觉场景：同一群系不同阶段 + 不同群系同阶段两组对比图。

组 A（同群系不同阶段）：plains tier1（pop 20）vs plains tier3（pop 500）——阶段只改规模，风格不变。
组 B（不同群系同阶段）：tier3（pop 500）plains vs birch_forest vs jungle——同阶段换群系，528 的
biome 覆盖模板换皮（default/birch/jungle），屋型几何由预烘焙库按 (tier,index) 给出、与群系正交。

每城：填群系 -> sim city found（pop 直接控 tier）-> 等生长完成 -> build info 解析
tier/首栋 -> 近景八方位×两档高度选最佳 -> 木料分类器辅助确认换皮落地。
产出 readings.json（含 tier/template/首栋/近景 stats/木料占比），供 gate 与监工人工比对。

用法: archigenx_529_scene.py [输出目录]
日志认 [scene:529] 行；视觉任务认 SHOTS/ 下的 PNG 与 readings.json。
"""
import json
import math
import os
import re
import shutil
import sys
import time

import scene_lib as S

SEED = 5290009
# tier1：tierForPopulation(20)=1（<50）；tier3：tierForPopulation(500)=3（200<=500<800）。
POP_T1 = 20
POP_T3 = 500
GROW_WAIT = 300.0
MIN_CITY_GAP = 70
SHOT_DIR = os.path.join(S.RUN_DIR, "shots")
OUT = sys.argv[1] if len(sys.argv) > 1 else S.RUN_DIR

# (标签, 群系键, 期望模板, 人口)
REGIONS = [
    ("t1-plains", "minecraft:plains", "default", POP_T1),
    ("t3-plains", "minecraft:plains", "default", POP_T3),
    ("t3-birch", "minecraft:birch_forest", "birch", POP_T3),
    ("t3-jungle", "minecraft:jungle", "jungle", POP_T3),
]

BIOME_TPL = re.compile(r"城#(d+).*群系模板=([a-z]+)")
BUILD_BLOCKS = re.compile(
    r"build info：城#(d+) tier=(d+) placed=(d+)/(d+) plan_blocks=(d+)")
FIRST_HOUSE = re.compile(
    r"城#(d+) 栋#(d+) min=((-?d+),(-?d+)) center=((-?d+),(-?d+)) y=(-?d+) door=(S+)")
PER_HOUSE = re.compile(r"城#(d+) 栋#(d+) 模板=(S+) seed=(d+) facadeWidth=(d+) → (d+) 块")
FOUND_TEMPLATE = {}
FOUND_OK = re.compile(r"sim city found: .* @((-?d+),(-?d+))")

FILL_Y0 = 40
FILL_Y1 = 90
# 候选锚点半径 140 与 biomes 场景一致（世界 256，候选点落在 [-120,120]）。
FILL_RADIUS = 140


def wait_client():
    deadline = time.time() + 360
    while time.time() < deadline:
        try:
            state = S.http("/api/client/state", {}, timeout=10)
            if state.get("status") == "ok":
                return
        except Exception:
            pass
        time.sleep(3)
    raise SystemExit("客户端 360s 未就绪")


def biome_is(x, y, z, biome_key):
    try:
        return S.pget("data.biomeName", x, y, z) == biome_key
    except Exception:
        return False


def fillbiome(center, biome_key):
    x, z = center
    x0, z0 = max(-128, x - FILL_RADIUS), max(-128, z - FILL_RADIUS)
    x1, z1 = min(127, x + FILL_RADIUS), min(127, z + FILL_RADIUS)
    vol = (x1 - x0) * (z1 - z0) * (FILL_Y1 - FILL_Y0)
    S.log("填群系 %s @(%d,%d) 体积=%d", biome_key, x, z, vol)
    S.pcmd("execute in worldbox:sandbox run forceload add %d %d %d %d" % (x0, z0, x1, z1))
    time.sleep(6.0)
    S.pcmd("execute in worldbox:sandbox run fillbiome %d %d %d %d %d %d %s"
           % (x0, FILL_Y0, z0, x1, FILL_Y1, z1, biome_key))
    time.sleep(2.0)
    ok = biome_is(x, FILL_Y1, z, biome_key)
    if not ok:
        S.log("fillbiome 未落位，重试")
        S.pcmd("execute in worldbox:sandbox run fillbiome %d %d %d %d %d %d %s"
               % (x0, FILL_Y0, z0, x1, FILL_Y1, z1, biome_key))
        time.sleep(2.0)
        ok = biome_is(x, FILL_Y1, z, biome_key)
    S.log("已铺群系 %s @(%d,%d) 落位=%s", biome_key, x, z, ok)
    return ok


def try_found(cand, polity, pop, tag):
    n0 = len(S.FOUND_OK.findall(S.read_tail()))
    S.pcmd("worldbox sim city found %d %d %d %d" % (cand[0], cand[1], polity, pop))
    deadline = time.time() + 2.5
    while time.time() < deadline:
        fresh = [ln for ln in S.read_tail().splitlines()
                 if "sim city found: " in ln and S.FOUND_OK.search(ln)]
        if len(fresh) > n0:
            line = fresh[-1].strip()
            cid = int(re.search(r"sim city found: 城#(d+)", line).group(1))
            at = re.search(r"@(-?d+),(-?d+)", line)
            spot = (int(at.group(1)), int(at.group(2))) if at else cand
            S.log("%s 落城成功：%s", tag, line)
            return cid, spot
        time.sleep(0.15)
    return None


def found_with_biome(tag, biome_key, anchors, used, polity, pop):
    tried = 0
    for cand in S.spot_candidates(anchors):
        if any(math.hypot(cand[0] - x, cand[1] - z) < MIN_CITY_GAP for x, z in used):
            continue
        tried += 1
        if not fillbiome(cand, biome_key):
            S.log("%s 候选 @(%d,%d) 群系未落位，换下一个", tag, cand[0], cand[1])
            continue
        res = try_found(cand, polity, pop, tag)
        if res:
            cid0 = res[0]
            tpl0 = None
            for m in BIOME_TPL.finditer(S.read_tail()):
                if int(m.group(1)) == cid0:
                    tpl0 = m.group(2)
            FOUND_TEMPLATE[cid0] = tpl0
            S.log("%s 落城即刻群系模板=%s", tag, tpl0)
            return res
        S.log("%s 候选 @(%d,%d) 建城被拒，换下一个", tag, cand[0], cand[1])
    raise SystemExit("%s 建城失败（试遍候选点 %d 个）" % (tag, tried))


def wait_growth(cid):
    deadline = time.time() + GROW_WAIT
    final = None
    while time.time() < deadline:
        parsed = S.parse_reading(S.latest_growth_line(cid))
        if parsed and parsed["total"] > 0 and parsed["placed"] == parsed["total"]                 and parsed["house"] >= 0.99 and parsed["road"] >= 0.99 and parsed["wall"] >= 0.99:
            final = parsed
            break
        time.sleep(0.6)
    if final is None:
        final = S.parse_reading(S.latest_growth_line(cid)) or {}
    S.pcmd("worldbox sim speed 0")
    return final


def build_info(cid):
    S.pcmd("worldbox build info %d" % cid)
    time.sleep(1.2)
    tail = S.read_tail()
    out = {"plan_blocks": None, "houses_placed": None, "houses_requested": None,
           "first_house": None, "tier": None}
    for ln in tail.splitlines():
        m = BUILD_BLOCKS.search(ln)
        if m and int(m.group(1)) == cid:
            out["tier"] = int(m.group(2))
            out["houses_placed"] = int(m.group(3))
            out["houses_requested"] = int(m.group(4))
            out["plan_blocks"] = int(m.group(5))
        h = FIRST_HOUSE.search(ln)
        if h:
            out["first_house"] = {"minX": int(h.group(3)), "minZ": int(h.group(4)),
                                  "cx": int(h.group(5)), "cz": int(h.group(6)),
                                  "y": int(h.group(7)), "door": h.group(8)}
    return out


def per_house(cid):
    rows = []
    for ln in S.read_tail().splitlines():
        m = PER_HOUSE.search(ln)
        if m and int(m.group(1)) == cid:
            rows.append({"index": int(m.group(2)), "template": m.group(3),
                         "seed": int(m.group(4)), "facade_width": int(m.group(5)),
                         "blocks": int(m.group(6))})
    return rows


def wood_fractions(path):
    try:
        w, h, bpp, rows = S.load_png(path)
    except Exception:
        return {"error": "not-png"}
    light = jungle = total = 0
    step = max(1, h // 180)
    for y in range(0, h, step):
        row = rows[y]
        for x in range(0, w, 3):
            i = x * bpp
            r, g, b = row[i], row[i + 1], row[i + 2]
            total += 1
            lum = (r * 299 + g * 587 + b * 114) // 1000
            sat = max(r, g, b) - min(r, g, b)
            if lum >= 165 and 20 <= (r - b) <= 100 and (g - b) >= 15 and sat >= 30 and abs(r - g) <= 40:
                light += 1
            elif 100 <= lum <= 165 and (r - b) >= 70 and (r - g) >= 40 and sat >= 60:
                jungle += 1
    f = 1.0 / max(1, total)
    return {"sampled": total, "light_wood": round(light * f, 4), "jungle_wood": round(jungle * f, 4)}


def take(name, cam, tries=3):
    path = os.path.join(SHOT_DIR, name)
    stats = {"error": "shot-failed"}
    for attempt in range(tries):
        S.pcmd("execute in worldbox:sandbox run time set 6000")
        S.pcmd("execute in worldbox:sandbox run weather clear")
        S.pcmd("worldbox ui hud off")
        S.pcmd("worldbox ui panel off")
        S.tp(cam["x"], cam["y"], cam["z"], cam["yaw"], cam["pitch"])
        time.sleep(3.4)
        try:
            size = S.shot_to(path)
        except Exception as exc:
            S.log("%s 第 %d 次拍图失败：%s", name, attempt + 1, exc)
            time.sleep(1.0)
            continue
        st = S.png_stats(path)
        S.log("%s 第 %d 次：%d 字节 stats=%s", name, attempt + 1, size, st)
        if size >= 30000 and st.get("non_black", 0) >= 0.35:
            st["file"] = name
            st["camera"] = cam
            st["wood"] = wood_fractions(path)
            return st
    if os.path.exists(path):
        st = S.png_stats(path)
    else:
        st = {"error": "no-file"}
    st["file"] = name
    st["camera"] = cam
    st["wood"] = wood_fractions(path) if os.path.exists(path) else {"error": "no-png"}
    return st


def closeup_cams(fh, spot):
    if fh:
        cx, cz, fy = fh["cx"], fh["cz"], fh["y"]
    else:
        cx, cz, fy = spot[0] + 4, spot[1] + 4, S.SEA_LEVEL
    cams = []
    for d, h, pitch in ((8.0, 3.0, 16.0), (12.0, 5.0, 20.0), (16.0, 7.0, 24.0)):
        for dx, dz, yaw in ((0.0, d, 180.0), (0.0, -d, 0.0), (d, 0.0, 270.0), (-d, 0.0, 90.0)):
            cams.append({"x": cx + 0.5 + dx, "y": fy + h, "z": cz + dz, "yaw": yaw, "pitch": pitch})
    return cams


def take_best(name, cams, prefer=None, tries=1):
    best = None
    best_part = None
    best_score = None
    for i, cam in enumerate(cams):
        part = "cand-%d-%s" % (i, name)
        st = take(part, cam, tries=tries)
        nb = st.get("non_black", 0) or 0
        wood = st.get("wood") or {}
        wf = (wood.get(prefer, 0) or 0) if prefer else 0
        score = (1000.0 if nb >= 0.35 else 0.0) + wf
        if best_score is None or score > best_score:
            best = st
            best_part = part
            best_score = score
        if nb >= 0.35 and wf >= 0.02:
            break
    final = os.path.join(SHOT_DIR, name)
    if best_part and os.path.exists(os.path.join(SHOT_DIR, best_part)):
        shutil.copyfile(os.path.join(SHOT_DIR, best_part), final)
    if best is not None:
        best["file"] = name
        if os.path.exists(final):
            best["wood"] = wood_fractions(final)
    return best or {"error": "no-cam"}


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
    S.http("/api/game/create", {"name": "archigenx-529", "seed": str(SEED),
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
    pol = re.search(r"setup three：王国 #(d+)", tail)
    if pol:
        polity = int(pol.group(1))
    for m in S.CITY_LINE.finditer(tail):
        pt = (int(m.group(2)), int(m.group(3)))
        if pt not in anchors:
            anchors.append(pt)
    S.log("已有城 %d 座，王国 #%d", len(anchors), polity)

    readings = {"seed": SEED, "pop_t1": POP_T1, "pop_t3": POP_T3, "cities": []}
    used = []
    for tag, biome_key, expected, pop in REGIONS:
        cid, spot = found_with_biome(tag, biome_key, anchors, used, polity, pop)
        used.append(spot)
        final = wait_growth(cid)
        S.log("城#%d %s 生长=%s", cid, tag, final)
        info = build_info(cid)
        houses = per_house(cid)
        template = FOUND_TEMPLATE.get(cid)
        if template is None:
            for m in BIOME_TPL.finditer(S.read_tail()):
                if int(m.group(1)) == cid:
                    template = m.group(2)
        distinct_seeds = sorted(set(h["seed"] for h in houses))
        fh = info.get("first_house")
        base_y = fh["y"] if fh else S.SEA_LEVEL
        pan_cam = {"x": spot[0] + 0.5, "y": base_y + 26.0, "z": spot[1] + 55.0,
                   "yaw": 180.0, "pitch": 20.0}
        close_cams = closeup_cams(fh, spot)
        prefer_wood = {"t3-birch": "light_wood", "t3-jungle": "jungle_wood"}.get(tag)
        pan = take("%s-panorama.png" % tag, pan_cam)
        close = take_best("%s-closeup.png" % tag, close_cams, prefer=prefer_wood)
        growth_done = bool(final) and final.get("placed") == final.get("total") and final.get("total", 0) > 0
        readings["cities"].append({
            "tag": tag, "biome": biome_key, "pop": pop, "city_id": cid, "spot": list(spot),
            "tier": info.get("tier"), "template": template, "expected_template": expected,
            "growth_done": growth_done, "growth": final,
            "plan_blocks": info.get("plan_blocks"),
            "houses_placed": info.get("houses_placed"),
            "houses_requested": info.get("houses_requested"),
            "arch_blocks": [h["blocks"] for h in houses],
            "block_count": sum(h["blocks"] for h in houses),
            "distinct_seeds": len(distinct_seeds),
            "first_house": fh,
            "shots": {"panorama": pan, "closeup": close},
        })
    with open(os.path.join(OUT, "readings.json"), "w", encoding="utf-8") as f:
        json.dump(readings, f, ensure_ascii=False, indent=1)
    S.log("场景结束：%s", OUT)
    sys.exit(0)


main()
