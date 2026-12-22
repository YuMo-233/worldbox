import json
import os
import re
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import city_plan_scene as S

OUT = os.environ.get("VB_OUT_DIR", "build/cloud-archigenx-biomes")
SHOT_DIR = os.path.join(OUT, "shots")
SEED = int(os.environ.get("VB_SEED", "20260513"))
GROW_WAIT = 120

REGION = 96
REGION_Y = (65, 67)

# (tag, biome key, region center x, z)
REGIONS = [
    ("birch", "minecraft:birch_forest", -96, 0),
    ("plains", "minecraft:plains", 0, 0),
    ("jungle", "minecraft:jungle", 96, 0),
]


def wait_client(timeout=450):
    log = S.log
    deadline = time.time() + timeout
    log("等客户端就位…")
    while time.time() < deadline:
        try:
            if S.http("/status", timeout=3).get("state") in ("ready", "live"):
                return
        except Exception:
            pass
        time.sleep(2.0)
    raise SystemExit("客户端未就位")


def found_city_at(x, z, pop, tag):
    log = S.log
    n0 = len(S.FOUND_OK.findall(S.read_tail()))
    S.pcmd("worldbox sim city found %d %d 1 %d" % (x, z, pop))
    deadline = time.time() + 2.0
    while time.time() < deadline:
        fresh = [ln for ln in S.read_tail().splitlines()
                 if "sim city found: " in ln and S.FOUND_OK.search(ln)]
        if len(fresh) > n0:
            line = fresh[-1].strip()
            cid = int(S.FOUND_OK.search(line).group(1))
            at = re.search("@(-?[0-9]+),(-?[0-9]+)", line)
            spot = (int(at.group(1)), int(at.group(2))) if at else (x, z)
            log("%s 落城成功：%s", tag, line)
            return cid, spot
        time.sleep(0.15)
    raise SystemExit("%s 落城失败" % tag)


def wait_growth(cid):
    deadline = time.time() + GROW_WAIT
    while time.time() < deadline:
        parsed = S.parse_reading(S.latest_growth_line(cid))
        if parsed and parsed["placed"] > 0 and parsed["placed"] == parsed["total"]:
            return True
        time.sleep(0.5)
    return False


def house_coords(cid):
    tail = S.read_tail()
    best = None
    for ln in tail.splitlines():
        if ("城#%d " % cid) in ln and "first house" in ln:
            m = re.search(r"first house [0-9]+×[0-9]+ at (-?[0-9]+),(-?[0-9]+)", ln)
            if m:
                best = (int(m.group(1)), int(m.group(2)))
    return best


def log_lines(cid):
    out = {"facade_widths": [], "templates": []}
    for ln in S.read_tail().splitlines():
        if "facadeWidth=" not in ln:
            continue
        m = re.search("facadeWidth=([0-9]+)", ln)
        if not m:
            continue
        out["facade_widths"].append(int(m.group(1)))
        t = re.search("模板=([a-z]+)", ln)
        if t:
            out["templates"].append(t.group(1))
    return out


def city_blocks(cid):
    out = []
    for ln in S.read_tail().splitlines():
        if ("城#%d " % cid) in ln and "→ " in ln and "facadeWidth=" in ln:
            m = re.search("→ ([0-9]+) 块", ln)
            if m:
                out.append(int(m.group(1)))
    return out


def template_of(cid):
    m = re.search("城#%d 群系模板=([a-z_]+)" % cid, S.read_tail())
    return m.group(1) if m else None


def wood_fractions(path):
    """近景木料占比：light_wood 白桦浅木（高亮度暖色），jungle_wood 丛林木红棕（中亮度暖色）。"""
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
            mx = max(r, g, b)
            mn = min(r, g, b)
            sat = mx - mn
            if lum >= 170 and (r - b) >= 18 and (r - b) <= 110 and (g - b) >= 10 and sat >= 25:
                light += 1
            elif 90 <= lum <= 170 and (r - b) >= 25 and (r - b) <= 140 and sat >= 35 and (r - g) >= 0:
                jungle += 1
    f = 1.0 / max(1, total)
    return {"sampled": total, "light_wood": round(light * f, 4), "jungle_wood": round(jungle * f, 4)}

def main():
    os.makedirs(OUT, exist_ok=True)
    os.makedirs(SHOT_DIR, exist_ok=True)
    wait_client()
    S.http("/api/sessions/current", raw=True,
           body=json.dumps({"name": "archigenx-biomes", "seed": SEED, "gameMode": "sandbox",
                             "gameRules": {"doDaylightCycle": False, "doWeatherCycle": False},
                             "gamemode": "creative", "worldType": "normal"}), timeout=180)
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
    for tag, key, cx, cz in REGIONS:
        S.pcmd("execute in worldbox:sandbox run fillbiome %d %d %d %d %d %d %s"
               % (cx - 48, REGION_Y[0], cz - 48, cx + 48, REGION_Y[1], cz + 48, key))
    S.pcmd("worldbox setup three %d" % SEED)
    S.wait_line(re.compile("setup three 完成"), 600, "setup three 完成")
    S.pcmd("worldbox sim speed 0")
    readings = {"seed": SEED, "cities": []}
    for tag, key, cx, cz in REGIONS:
        cid, spot = found_city_at(cx, cz, 900, tag)
        ok = wait_growth(cid)
        S.log("城#%d 群系=%s 生长完成=%s", cid, tag, ok)
        info = log_lines(cid)
        tpl = template_of(cid)
        hc = house_coords(cid)
        shots = {}
        y = S.SEA_LEVEL + 1
        pan = os.path.join(SHOT_DIR, "%s-panorama.png" % tag)
        S.tp(spot[0] + 8, y + 5, spot[1] + 30, 180, 6)
        time.sleep(1.0)
        S.shot_to(pan)
        close = os.path.join(SHOT_DIR, "%s-closeup.png" % tag)
        if hc:
            S.tp(hc[0] + 4, y + 3, hc[1] + 8, 180, 10)
        else:
            S.tp(spot[0] + 4, y + 3, spot[1] + 8, 180, 10)
        time.sleep(1.0)
        S.shot_to(close)
        shots["panorama"] = pan
        shots["closeup"] = close
        shots["stats_panorama"] = {"png": S.png_stats(pan), "wood": wood_fractions(pan)}
        shots["stats_closeup"] = {"png": S.png_stats(close), "wood": wood_fractions(close)}
        readings["cities"].append({
            "tag": tag, "biome": key, "city_id": cid, "spot": spot,
            "template": tpl, "growth_done": ok,
            "facade_widths": sorted(set(info["facade_widths"])),
            "templates_used": sorted(set(info["templates"])),
            "block_counts": sorted(set(city_blocks(cid))),
            "first_house": hc, "shots": shots,
        })
    with open(os.path.join(OUT, "readings.json"), "w", encoding="utf-8") as f:
        json.dump(readings, f, ensure_ascii=False, indent=1)
    S.log("场景结束：%s", OUT)
    sys.exit(0)


main()