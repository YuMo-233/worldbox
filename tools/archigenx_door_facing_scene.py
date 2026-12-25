#!/usr/bin/env python3
# Item 540 云端场景：门口朝路近景取证。
#
# 建 tier1 / tier4 两城，各取「首栋房」，把相机摆到临街一侧拍近景：
# 画面里同时有房屋正面（含主门）与它临的那条路，门正对道路那一侧，一眼能分辨。
# 机位按 build info 的「门朝」推——门朝 = 房屋指向街道的方向，道路在该侧。
# 取多个候选机位，按非黑比例挑一张最实的；图只落盘供人眼验收，
# 程序化读数只用来滤空帧，不替代人眼判断。
import json
import math
import os
import re
import shutil
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import city_plan_scene as S

OUT = os.environ.get("VB_OUT_DIR", "build/cloud-archigenx-door")
SHOT_DIR = os.path.join(OUT, "shots")
SEED = int(os.environ.get("ARCHIGENX_DOOR_SEED", "20261218"))
POP_T1 = int(os.environ.get("VB_POP_T1", "40"))
POP_T4 = int(os.environ.get("VB_POP_T4", "900"))
WAIT_GROW = float(os.environ.get("VB_GROW_WAIT", "240"))
SETUP_DONE = re.compile("setup three 完成")

VEC = {"north": (0, -1), "south": (0, 1), "east": (1, 0), "west": (-1, 0)}


def door_road_cams(fh):
    # 门朝 = 从房屋指向街道的方向；道路在该侧。机位从门面（门所在那面墙）往外退 back 格，
    # 保证房屋正面与它临的那条路同框（退少了会贴墙、路面在画面外）。
    # 瞄准门面偏上（门高），前景是路面、中景是带门正墙；给几个高低/侧偏候选挑最实的一张。
    d = VEC.get(fh["facing"].lower(), VEC["north"])
    dx, dz = d
    px, pz = -dz, dx
    cx, cz, fy = fh["cx"] + 0.5, fh["cz"] + 0.5, fh["floor_y"]
    half = fh["w"] / 2.0
    fx = cx + dx * half
    fz = cz + dz * half
    tx, ty, tz = fx, fy + 2.5, fz
    cams = []
    for back, height, lat in ((15.0, 10.0, 0.0), (18.0, 13.0, 0.0),
                              (17.0, 12.0, 8.0), (22.0, 16.0, 0.0)):
        camx = fx + dx * back + px * lat
        camz = fz + dz * back + pz * lat
        camy = fy + height
        ddx, ddz = tx - camx, tz - camz
        dy = ty - camy
        yaw = round(math.degrees(math.atan2(ddz, ddx)) - 90.0, 1)
        pitch = round(-math.degrees(math.atan2(dy, math.hypot(ddx, ddz))), 1)
        cams.append({"x": round(camx, 2), "y": round(camy, 2), "z": round(camz, 2),
                     "yaw": yaw, "pitch": pitch, "back": back, "height": height, "lat": lat})
    return cams


def take(name, cam, tries=3):
    stats = {"error": "shot-failed"}
    for attempt in range(tries):
        S.pcmd("execute in worldbox:sandbox run time set 6000")
        S.pcmd("execute in worldbox:sandbox run weather clear")
        S.pcmd("worldbox ui hud off")
        S.pcmd("worldbox ui panel off")
        S.tp(cam["x"], cam["y"], cam["z"], cam["yaw"], cam["pitch"])
        time.sleep(3.4)
        path = os.path.join(SHOT_DIR, name)
        try:
            size = S.shot_to(path)
        except Exception as exc:
            S.log("%s 第 %d 次拍图失败：%s", name, attempt + 1, exc)
            time.sleep(1.0)
            continue
        stats = S.png_stats(path)
        stats["file"] = name
        stats["camera"] = cam
        stats["attempts"] = attempt + 1
        S.log("%s 第 %d 次：%d 字节 stats=%s", name, attempt + 1, size, stats)
        if size >= 30000 and stats.get("non_black", 0) >= 0.35:
            return stats
    return stats


def main():
    os.makedirs(OUT, exist_ok=True)
    os.makedirs(SHOT_DIR, exist_ok=True)
    S.log("等客户端就位…")
    deadline = time.time() + 450
    while time.time() < deadline:
        try:
            health = S.http("/api/health", timeout=15)
            if health.get("client"):
                break
        except Exception:
            pass
        time.sleep(4)
    else:
        raise SystemExit("等不到客户端（/api/health client=true，450s）")
    try:
        S.http("/api/game/leave", {}, timeout=60)
        time.sleep(2)
    except Exception:
        pass
    S.log("新建世界 seed=%s", SEED)
    S.http("/api/game/create", {"name": "archigenx-door", "seed": str(SEED),
                                "gamemode": "creative", "worldType": "normal"}, timeout=180)
    time.sleep(3)
    S.pcmd("worldbox enter")
    time.sleep(3)
    S.pcmd("worldbox sim speed 0")
    S.pcmd("gamemode spectator Dev")
    S.pcmd("execute in worldbox:sandbox run gamerule doDaylightCycle false")
    S.pcmd("execute in worldbox:sandbox run gamerule doWeatherCycle false")
    S.pcmd("worldbox setup three %d" % SEED)
    S.wait_line(SETUP_DONE, 600, "setup three 完成")
    S.pcmd("worldbox sim speed 0")
    S.pcmd("execute in worldbox:sandbox run gamerule doDaylightCycle false")
    S.pcmd("execute in worldbox:sandbox run gamerule doWeatherCycle false")
    S.pcmd("execute in worldbox:sandbox run time set 6000")
    S.pcmd("execute in worldbox:sandbox run weather clear")
    S.pcmd("worldbox ui labels on")
    S.pcmd("worldbox ui hud off")
    S.pcmd("worldbox ui panel off")
    tail = S.read_tail()
    three = list(S.THREE_LINE.finditer(tail))
    anchors = [(int(m.group(5)), int(m.group(6))) for m in three]
    polity = int(three[0].group(1)) if three else 1
    for m in S.CITY_LINE.finditer(tail):
        pt = (int(m.group(2)), int(m.group(3)))
        if pt not in anchors:
            anchors.append(pt)
    S.log("已有城 %d 座，王国 #%d", len(anchors), polity)

    def found_city(pop, anchors, tag):
        for cand in S.spot_candidates(anchors):
            n0 = len(S.FOUND_OK.findall(S.read_tail()))
            S.pcmd("worldbox sim city found %d %d %d %d" % (cand[0], cand[1], polity, pop))
            deadline = time.time() + 2.0
            line = None
            while time.time() < deadline:
                fresh = [ln for ln in S.read_tail().splitlines()
                         if "sim city found: " in ln and S.FOUND_OK.search(ln)]
                if len(fresh) > n0:
                    line = fresh[-1].strip()
                    break
                time.sleep(0.15)
            if line:
                cid = int(S.FOUND_OK.search(line).group(1))
                S.log("%s 落城成功：%s", tag, line)
                anchors.append(cand)
                return cid, cand, line
        raise SystemExit("%s 落城失败（试遍候选点）" % tag)

    def wait_growth(cid):
        deadline = time.time() + WAIT_GROW
        final = None
        while time.time() < deadline:
            parsed = S.parse_reading(S.latest_growth_line(cid))
            ok = (parsed and parsed["total"] > 0 and parsed["placed"] == parsed["total"]
                  and parsed["house"] >= 0.99 and parsed["road"] >= 0.99
                  and parsed["wall"] >= 0.99)
            if ok:
                final = parsed
                break
            time.sleep(0.6)
        if final is None:
            final = S.parse_reading(S.latest_growth_line(cid)) or {}
        S.pcmd("worldbox sim speed 0")
        return final

    cities = []
    shots = []
    for tag, pop in (("tier1", POP_T1), ("tier4", POP_T4)):
        cid, spot, line = found_city(pop, anchors, tag)
        S.pcmd("worldbox sim speed 0")
        final = wait_growth(cid)
        S.log("%s 铺设读数：%s", tag, final)
        S.pcmd("worldbox build info %d" % cid)
        time.sleep(1.2)
        info_line = None
        for ln in S.read_tail().splitlines():
            if "build info:" in ln:
                info_line = ln.strip()
        fh = None
        if info_line:
            mf = S.FIRST_HOUSE.search(info_line)
            if mf:
                fh = {"w": int(mf.group(1)), "d": int(mf.group(2)),
                      "min_x": int(mf.group(3)), "min_z": int(mf.group(4)),
                      "cx": int(mf.group(5)), "cz": int(mf.group(6)),
                      "floor_y": int(mf.group(7)), "facing": mf.group(8)}
        S.log("%s #%d @%s 首栋房=%s", tag, cid, spot, fh)
        cities.append({"tag": tag, "pop": pop, "city_id": cid, "spot": list(spot),
                       "found": line, "growth_final": final,
                       "build_info_line": info_line, "first_house": fh})
        if not fh:
            S.log("%s 没拿到首栋房，跳过近景", tag)
            continue
        best = None
        for k, cam in enumerate(door_road_cams(fh)):
            st = take("archigenx-door-facing-%s-c%d.png" % (tag, k), cam)
            if st.get("bytes", 0) >= 30000 and st.get("non_black", 0) >= 0.35:
                if best is None or st["non_black"] > best["non_black"]:
                    best = st
        if best is not None:
            final_name = "archigenx-door-facing-%s.png" % tag
            shutil.copyfile(os.path.join(SHOT_DIR, best["file"]),
                            os.path.join(SHOT_DIR, final_name))
            entry = dict(best)
            entry["file"] = final_name
            entry["final"] = True
            shots.append(entry)
            S.log("%s 近景选定 %s（非黑 %s）", tag, final_name, best["non_black"])
        else:
            S.log("%s 近景全部不合格（空帧）", tag)

    S.pcmd("worldbox build status")
    time.sleep(1.2)
    report = {"scene": "worldbox/archigenx-door-facing", "seed": SEED,
              "cities": cities, "shots": shots}
    for target in (os.path.join(SHOT_DIR, "readings.json"),
                   os.path.join(OUT, "readings.json")):
        with open(target, "w", encoding="utf-8") as handle:
            json.dump(report, handle, ensure_ascii=False, indent=1)
    S.log("拍完（%d 张近景），readings.json 已落档", len(shots))
    return 0


if __name__ == '__main__':
    sys.exit(main())