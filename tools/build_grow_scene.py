#!/usr/bin/env python3
"""Item 372 P2 云端场景：建城网格浮现 + 道路/围墙/房屋生长 + 旗帜摆动。

流程：新建世界 → 进沙盘 → setup three（给一个王国）→ 在离锚城 100+ 格处找空位
→ `worldbox sim city found <x> <z> <polity> 150`（人口 150 = 有围墙的城）
→ 把镜头摆到城中南侧近景机位 → 连拍到生长完成（最多 30 秒，完成后补 1.5 秒），每帧把客户端日志里最新的
`build-growth 判据` 读数一起记进 readings.json → 收尾补一条 `worldbox build status`。

图只落盘不回看（read_image 禁用）；数值判据交给 build-grow-gate.py。
"""
import json
import math
import os
import re
import sys
import time
import urllib.request

PORT = int(os.environ.get("VB_PORT", "25599"))
BASE = "http://127.0.0.1:%d" % PORT
OUT = os.environ.get("VB_OUT_DIR", "build/cloud-build-grow")
SHOT_DIR = os.environ.get("VB_SHOT_DIR", os.path.join(OUT, "shots"))
LOG_PATH = os.environ.get("VB_RUN_LOG", "run/client.log")
WORLD = os.environ.get("BUILD_GROW_WORLD", "build-grow")
SEED = int(os.environ.get("BUILD_GROW_SEED", "20261217"))
CAPTURE_SECONDS = float(os.environ.get("BUILD_GROW_CAPTURE", "30"))
CITY_POP = int(os.environ.get("BUILD_GROW_POP", "150"))
SEA_LEVEL = 66
PITCH_DOWN = 90
CAM_UP = 30
CAM_BACK = 55
CAM_PITCH = 25
BOUND_MIN = 24
BOUND_MAX = 1000

GROW_LINE = re.compile(
    r"build-growth 判据 城#(\d+) 已铺=(\d+)/(\d+) 帧龄=(\d+)ms "
    r"显示网格=([\d.]+) 显示道路=([\d.]+) 显示围墙=([\d.]+) 显示房屋=([\d.]+) "
    r"目标道路=([\d.]+) 目标围墙=([\d.]+) 目标房屋=([\d.]+)")
THREE_LINE = re.compile(r"setup three：王国 #(\d+)「(.+?)」城 #(\d+)「(.+?)」@(-?\d+),(-?\d+)")
FOUND_OK = re.compile(r"sim city found: .*?#(\d+)")
CITY_LINE = re.compile(r"sim city: #(\d+) .*?@(-?\d+),(-?\d+)")


def log(msg, *args):
    print("[%s] %s" % (time.strftime("%H:%M:%S"), msg % args if args else msg), flush=True)


def http(path, body=None, raw=False, timeout=300):
    data = None if body is None else json.dumps(body).encode("utf-8")
    req = urllib.request.Request(BASE + path, data=data, method="GET" if body is None else "POST",
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        blob = resp.read()
    if raw:
        return blob
    return json.loads(blob.decode("utf-8", "replace"))


def pcmd(text):
    return http("/api/call", {"name": "mc.runCommand",
                              "args": {"command": "execute as Dev at Dev run " + text.strip()}}, timeout=600)


def tp(x, y, z, yaw, pitch):
    return pcmd("tp @s %.2f %.2f %.2f %.1f %.1f" % (x, y, z, yaw, pitch))


def read_tail(nbytes=800000):
    try:
        with open(LOG_PATH, "rb") as handle:
            handle.seek(0, os.SEEK_END)
            size = handle.tell()
            handle.seek(max(0, size - nbytes))
            blob = handle.read()
    except OSError:
        return ""
    for enc in ("utf-8", "gb18030"):
        try:
            return blob.decode(enc)
        except UnicodeDecodeError:
            continue
    return blob.decode("utf-8", "replace")


def wait_line(regex, timeout, desc, after=None):
    deadline = time.time() + timeout
    while time.time() < deadline:
        tail = read_tail()
        if after is not None:
            idx = tail.rfind(after)
            if idx < 0:
                tail = ""
            else:
                tail = tail[idx:]
        m = regex.search(tail) if tail else None
        if m:
            return m
        time.sleep(0.4)
    raise SystemExit("等待超时（%s）" % desc)


def latest_growth_line(city_id):
    tail = read_tail()
    best = None
    for line in tail.splitlines():
        if "build-growth 判据 " not in line:
            continue
        m = GROW_LINE.search(line)
        if m and int(m.group(1)) == city_id:
            best = line.strip()
    return best


def shot_to(path):
    parent = os.path.dirname(path)
    if parent:
        os.makedirs(parent, exist_ok=True)
    blob = http("/api/screen/shot", raw=True, timeout=120)
    with open(path, "wb") as handle:
        handle.write(blob)
    return len(blob)


def parse_reading(line):
    if not line:
        return None
    m = GROW_LINE.search(line)
    if not m:
        return None
    return {
        "city": int(m.group(1)),
        "placed": int(m.group(2)),
        "total": int(m.group(3)),
        "age_ms": int(m.group(4)),
        "grid": float(m.group(5)),
        "road": float(m.group(6)),
        "wall": float(m.group(7)),
        "house": float(m.group(8)),
        "target_road": float(m.group(9)),
        "target_wall": float(m.group(10)),
        "target_house": float(m.group(11)),
    }


def spot_candidates(anchors):
    # 绕锚城 100~120 格的一圈候选点（>= 建城最小间距 100）
    cx, cz = (anchors[0] if anchors else (512, 512))
    out = []
    for radius in range(100, 121, 3):
        for deg in range(0, 360, 8):
            rad = math.radians(deg)
            x = int(round(cx + radius * math.cos(rad)))
            z = int(round(cz + radius * math.sin(rad)))
            if x < BOUND_MIN or x > BOUND_MAX or z < BOUND_MIN or z > BOUND_MAX:
                continue
            if all(math.hypot(x - ax, z - az) >= 101.0 for ax, az in anchors):
                out.append((x, z))
    if not out:
        raise SystemExit("找不到离已有城 100 格以上的空位")
    return out


def main():
    os.makedirs(OUT, exist_ok=True)
    os.makedirs(SHOT_DIR, exist_ok=True)
    log("等客户端就位…")
    deadline = time.time() + 450
    while time.time() < deadline:
        try:
            health = http("/api/health", timeout=15)
            if health.get("client"):
                break
        except Exception:  # noqa: BLE001 - 启动期容忍
            pass
        time.sleep(4)
    else:
        raise SystemExit("等不到客户端（/api/health client=true，450s）")
    log("客户端就位：%s", http("/api/health", timeout=15))

    try:
        http("/api/game/leave", {}, timeout=60)
        time.sleep(2)
    except Exception:  # noqa: BLE001
        pass
    log("新建世界 %s seed=%s", WORLD, SEED)
    http("/api/game/create", {"name": WORLD, "seed": str(SEED),
                              "gamemode": "creative", "worldType": "normal"}, timeout=180)
    time.sleep(3)
    pcmd("worldbox enter")
    time.sleep(3)
    pcmd("worldbox sim speed 0")
    mark = "[worldbox] setup three"
    pcmd("worldbox setup three %d" % SEED)
    wait_line(re.compile(r"setup three 完成"), 600, "setup three 完成")
    pcmd("worldbox sim speed 0")
    log("setup three 完成")

    tail = read_tail()
    anchors = [(int(m.group(5)), int(m.group(6))) for m in THREE_LINE.finditer(tail)]
    polity = 1
    pol = re.search(r"setup three：王国 #(\d+)", tail)
    if pol:
        polity = int(pol.group(1))
    for m in CITY_LINE.finditer(tail):
        pt = (int(m.group(2)), int(m.group(3)))
        if pt not in anchors:
            anchors.append(pt)
    log("已有城 %d 座，王国 #%d", len(anchors), polity)

    # 地形/间距不合会被拒（拒因只回玩家聊天、不进日志）→ 绕锚城逐个试候选点，靠成功日志认。
    found_line = None
    spot = None
    tried = 0
    for cand in spot_candidates(anchors):
        tried += 1
        n0 = len(FOUND_OK.findall(read_tail()))
        pcmd("worldbox sim city found %d %d %d %d" % (cand[0], cand[1], polity, CITY_POP))
        deadline = time.time() + 1.6
        line = None
        while time.time() < deadline:
            fresh = [ln for ln in read_tail().splitlines()
                     if "sim city found: " in ln and FOUND_OK.search(ln)]
            if len(fresh) > n0:
                line = fresh[-1].strip()
                break
            time.sleep(0.15)
        if line:
            spot = cand
            found_line = line
            break
    if not found_line:
        raise SystemExit("试了 %d 个候选点都落城失败" % tried)
    log("落城成功（第 %d 个候选点 %s）：%s", tried, spot, found_line)
    pcmd("worldbox sim speed 0")
    cid_m = FOUND_OK.search(found_line)
    city_id = int(cid_m.group(1)) if cid_m else 0
    at_m = re.search(r"@(-?\d+),(-?\d+)", found_line)
    if at_m:
        spot = (int(at_m.group(1)), int(at_m.group(2)))
    log("新城 #%d @%s", city_id, spot)

    # 机位：城中南侧 CAM_BACK 格、离海平面 CAM_UP 格，低头 CAM_PITCH（近景相位的经验值）
    tp(spot[0], SEA_LEVEL + CAM_UP, spot[1] - CAM_BACK, 0.0, float(CAM_PITCH))
    start = time.time()
    frames = []
    idx = 0
    done_at = None
    TAIL_AFTER_DONE = 1.5
    while True:
        elapsed = time.time() - start
        if elapsed >= CAPTURE_SECONDS:
            break
        if done_at is not None and time.time() - done_at >= TAIL_AFTER_DONE:
            log("生长已显满，补拍 %.1fs 收尾", TAIL_AFTER_DONE)
            break
        idx += 1
        name = "build-grow-%02d.png" % idx
        path = os.path.join(SHOT_DIR, name)
        at = time.time() - start
        try:
            size = shot_to(path)
        except Exception as exc:  # noqa: BLE001
            log("帧 %02d 拍图失败：%s", idx, exc)
            size = 0
        reading = latest_growth_line(city_id)
        frames.append({"frame": idx, "file": name, "at": round(at, 3), "bytes": size,
                       "reading": reading, "parsed": parse_reading(reading)})
        log("帧 %02d t=%.2fs %d 字节 %s", idx, at, size, reading or "（还没有读数）")
        parsed = frames[-1]["parsed"]
        if (done_at is None and parsed and parsed["total"] > 0 and parsed["placed"] == parsed["total"]
                and parsed["house"] >= 0.99):
            done_at = time.time()
            log("判据：生长完成 已铺=%d/%d 显示房屋=%.3f（帧 %02d，t=%.2fs）", parsed["placed"], parsed["total"], parsed["house"], idx, at)
        if elapsed - at > 0:
            time.sleep(0.05)

    pcmd("worldbox build status")
    time.sleep(1.5)
    ledger = None
    for line in read_tail().splitlines():
        if "build status" in line or "建城账本" in line:
            ledger = line.strip()
    final = latest_growth_line(city_id)
    report = {
        "scene": "worldbox/build-grow",
        "world": WORLD,
        "seed": SEED,
        "found": found_line,
        "city_id": city_id,
        "spot": list(spot),
        "camera": {"x": spot[0], "y": SEA_LEVEL + CAM_UP, "z": spot[1] - CAM_BACK,
                   "yaw": 0.0, "pitch": CAM_PITCH},
        "capture_seconds": CAPTURE_SECONDS,
        "frames": frames,
        "ledger_line": ledger,
        "final_reading": final,
    }
    with open(os.path.join(SHOT_DIR, "readings.json"), "w", encoding="utf-8") as handle:
        json.dump(report, handle, ensure_ascii=False, indent=1)
    with open(os.path.join(OUT, "readings.json"), "w", encoding="utf-8") as handle:
        json.dump(report, handle, ensure_ascii=False, indent=1)
    log("拍完 %d 帧，readings.json 已落档", len(frames))
    return 0


if __name__ == "__main__":
    sys.exit(main())
