#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Item 534 云端场景：群系×阶段嵌套对比。

证明两件事（郁酱 2026-12-23 嵌套口径）：
  A. 同群系不同阶段：birch 群系在 tier1/tier2/tier4 建三座城，模板恒为 birch（群系风格不变），
     聚落规模随阶段变大（housesRequested = HOUSE_CAP[tier]，4→6→14）。
  B. 不同群系同阶段：birch 与 jungle 同在 tier2，模板不同（birch vs jungle），木料可辨。

链路对齐 archigenx_biomes_scene.py：新建世界 -> setup three(取王国号+锚城) -> 每落点
forceload+fillbiome 铺群系 -> sim city found(严格落请求坐标) -> build info 取规模 -> 等成长落房
-> 拍全景+近景 -> 写 readings.json 交给 archigenx-stages-gate.py。
"""
import json
import math
import os
import re
import shutil
import sys
import time

import city_plan_scene as S

OUT = os.environ.get("VB_OUT_DIR", "build/cloud-archigenx-stages")
SHOT_DIR = os.path.join(OUT, "shots")
SEED = int(os.environ.get("VB_SEED", "20261224"))
GROW_WAIT = float(os.environ.get("VB_GROW_WAIT", "180"))
# build info 命令在服务器忙（ house 生成排队）或刚落城还没排上建造时会迟吐/拒答日志行，
# 单次读 tail 会漏；给一个重试预算，读到该城行为止（命令只读，重发无副作用）。
BUILD_INFO_WAIT = float(os.environ.get("VB_BUILD_INFO_WAIT", "150"))
FILL_HALF = 40
FILL_Y0, FILL_Y1 = 64, 67
MIN_CITY_GAP = 300
FOUND_TEMPLATE = {}

# (tag, 群系 key, 人口(决定 tier), 期望 tier, 期望模板)
CITIES = [
    ("birch_t1", "minecraft:birch_forest", 30, 1, "birch"),
    ("birch_t2", "minecraft:birch_forest", 100, 2, "birch"),
    ("birch_t4", "minecraft:birch_forest", 900, 4, "birch"),
    ("jungle_t2", "minecraft:jungle", 100, 2, "jungle"),
]

PER_HOUSE = re.compile(r"\[archigenx\] 城#(\d+) 栋#(\d+) 模板=([a-z_]+) seed=(-?\d+) facadeWidth=(\d+) → (\d+) 块")
BIOME_TPL = re.compile(r"城#(\d+) 群系模板=([a-z_]+)（tier (\d+)）")
BUILD_BLOCKS = re.compile(r"build info: 城#(\d+) · tier(\d+) · 人口\d+ · 房 (\d+)/(\d+) 栋 .*?方块 (\d+)（越界丢弃")
FIRST_HOUSE = re.compile(r"首栋房 (\d+)×(\d+) 在 \((-?\d+),(-?\d+)\)，屋心 \((-?\d+),(-?\d+)\) 地面 y=(-?\d+)，门朝 (\S+)")


def wait_client(timeout=450):
    deadline = time.time() + timeout
    S.log("等客户端就位…")
    while time.time() < deadline:
        try:
            health = S.http("/api/health", timeout=15)
            if health.get("client"):
                return
        except Exception:
            pass
        time.sleep(4.0)
    raise SystemExit("等不到客户端（/api/health client=true，450s）")


def biome_is(x, y, z, biome_id):
    tag = "biome_" + biome_id.split(":")[-1]
    resp = S.pcmd("execute in worldbox:sandbox run execute if biome %d %d %d %s"
                  " run worldbox far-tint probe %d %d 0 %s" % (x, y, z, biome_id, x, z, tag))
    return isinstance(resp, dict) and bool(resp.get("ok"))


def apply_biome(x, z, biome_key):
    x0, x1 = x - FILL_HALF, x + FILL_HALF
    z0, z1 = z - FILL_HALF, z + FILL_HALF
    vol = (x1 - x0 + 1) * (z1 - z0 + 1) * (FILL_Y1 - FILL_Y0 + 1)
    if vol > 32768:
        raise SystemExit("fillbiome 体积 %d 超上限 32768" % vol)
    S.pcmd("execute in worldbox:sandbox run forceload add %d %d %d %d" % (x0, z0, x1, z1))
    time.sleep(6.0)
    S.pcmd("execute in worldbox:sandbox run fillbiome %d %d %d %d %d %d %s"
           % (x0, FILL_Y0, z0, x1, FILL_Y1, z1, biome_key))
    time.sleep(2.0)
    ok = biome_is(x, FILL_Y1, z, biome_key)
    if not ok:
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
            cid = int(S.FOUND_OK.search(line).group(1))
            at = re.search(r"@(-?\d+),(-?\d+)", line)
            spot = (int(at.group(1)), int(at.group(2))) if at else cand
            S.log("%s 落城成功：%s", tag, line)
            return cid, spot
        time.sleep(0.15)
    return None


def found_with_biome(tag, biome_key, pop, anchors, used, polity):
    tried = 0
    for cand in S.spot_candidates(anchors):
        if any(math.hypot(cand[0] - x, cand[1] - z) < MIN_CITY_GAP for x, z in used):
            continue
        tried += 1
        if not apply_biome(cand[0], cand[1], biome_key):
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
        if parsed:
            if parsed["total"] > 0 and parsed["placed"] == parsed["total"] \
                    and parsed["house"] >= 0.99 and parsed["road"] >= 0.99 and parsed["wall"] >= 0.99:
                final = parsed
                break
            if parsed.get("house", 0) > 0:
                final = parsed
                break
        time.sleep(0.6)
    if final is None:
        final = S.parse_reading(S.latest_growth_line(cid)) or {}
    S.pcmd("worldbox sim speed 0")
    return final


def build_info(cid):
    out = {"plan_blocks": None, "houses_placed": None, "houses_requested": None,
           "first_house": None, "tier": None, "block_count": None}
    deadline = time.time() + BUILD_INFO_WAIT
    while time.time() < deadline:
        try:
            S.pcmd("worldbox build info %d" % cid)
        except Exception:
            pass  # 单次命令失败不算数，预算内重试
        time.sleep(1.2)
        for ln in S.read_tail().splitlines():
            m = BUILD_BLOCKS.search(ln)
            if m and int(m.group(1)) == cid:
                out["tier"] = int(m.group(2))
                out["houses_placed"] = int(m.group(3))
                out["houses_requested"] = int(m.group(4))
                out["block_count"] = int(m.group(5))  # BUILD_BLOCKS 第 5 组=方块数（原 group(6) 越界，云端 scene 步骤 IndexError）
                h = FIRST_HOUSE.search(ln)
                if h:
                    out["first_house"] = {"minX": int(h.group(3)), "minZ": int(h.group(4)),
                                          "cx": int(h.group(5)), "cz": int(h.group(6)),
                                          "y": int(h.group(7)), "door": h.group(8)}
                return out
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


def take_best(name, cams, prefer=None, tries=2):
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
    S.http("/api/game/create", {"name": "archigenx-stages", "seed": str(SEED),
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

    readings = []
    used = []
    for tag, biome_key, pop, exp_tier, exp_tpl in CITIES:
        cid, spot = found_with_biome(tag, biome_key, pop, anchors, used, polity)
        used.append(spot)
        info = build_info(cid)
        final = wait_growth(cid)
        houses = per_house(cid)
        template = FOUND_TEMPLATE.get(cid)
        if template is None:
            for m in BIOME_TPL.finditer(S.read_tail()):
                if int(m.group(1)) == cid:
                    template = m.group(2)
        fh = info.get("first_house")
        base_y = fh["y"] if fh else S.SEA_LEVEL
        pan_cam = {"x": spot[0] + 0.5, "y": base_y + 26.0, "z": spot[1] + 55.0,
                   "yaw": 180.0, "pitch": 20.0}
        pan = take("%s_pan.png" % tag, pan_cam, tries=2)
        prefer = "light_wood" if exp_tpl == "birch" else "jungle_wood"
        close = take_best("%s_close.png" % tag, closeup_cams(fh, spot), prefer=prefer)
        # Item 534：多类型同框——同一城里的市政/餐饮/生活/住宅一起入镜，供门禁核「类型可辨」。
        types = take_best("%s_types.png" % tag, closeup_cams(fh, spot), prefer=prefer)
        S.log("%s types 近景：%s", tag, types.get("file"))
        growth_done = bool(final) and final.get("house", 0) >= 0.99
        readings.append({
            "tag": tag, "city_id": cid, "biome": biome_key, "pop": pop,
            "expected_tier": exp_tier, "expected_template": exp_tpl,
            "tier": info.get("tier"), "template": template,
            "growth_done": growth_done,
            "houses_placed": info.get("houses_placed"),
            "houses_requested": info.get("houses_requested"),
            "block_count": sum(h["blocks"] for h in houses),
            "arch_blocks": [h["blocks"] for h in houses],
            "templates_used": sorted(set(h["template"] for h in houses)),
            "first_house": fh,
            "shots": {"panorama": pan, "closeup": close, "types": types},
        })
        S.log("%s: tier=%s tpl=%s 房%s/%s 块=%s", tag, info.get("tier"), template,
              info.get("houses_placed"), info.get("houses_requested"),
              sum(h["blocks"] for h in houses))
    with open(os.path.join(OUT, "readings.json"), "w", encoding="utf-8") as f:
        json.dump({"seed": SEED, "cities": readings}, f, ensure_ascii=False, indent=1)
    S.log("场景结束：%s", OUT)
    sys.exit(0)


main()
