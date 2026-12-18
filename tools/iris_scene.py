#!/usr/bin/env python3
"""Item 384 云端场景：Iris 光影兼容（Plan A）结构烟测。

流程：等客户端 → 新建世界 → 进沙盘 → 关掉 HUD/面板、冻住时间天气 →
等 Iris 兼容状态行 → 沙盘俯瞰远景区 → 沙盘近景 LOD 覆盖区 → 拍两张图。
图只落盘不回看；判据交给 iris_gate.py。

光影包（MakeUp-UltraFast-9.6b）由 prep-iris.sh 放进 shaderpacks/ 并写 iris.properties。
这里只验证：Iris 报告光影在跑、worldbox 的 `[iris-compat]` 兼容分支真走到、两张图非黑。
"""
import json
import os
import re
import struct
import time
import urllib.request
import zlib

PORT = int(os.environ.get("VB_PORT", "25599"))
BASE = "http://127.0.0.1:%d" % PORT
OUT = os.environ.get("VB_OUT_DIR", "build/cloud-iris")
SHOT_DIR = os.environ.get("VB_SHOT_DIR", os.path.join(OUT, "shots"))
LOG_PATH = os.environ.get("VB_RUN_LOG", "run/client.log")
WORLD = os.environ.get("IRIS_WORLD", "iris-compat")
SEED = int(os.environ.get("IRIS_SEED", "20261218"))
WAIT_COMPAT_SECONDS = int(os.environ.get("IRIS_WAIT_COMPAT_SECONDS", "420"))
# 屏幕层领土日志等待（秒）。无光影场景（新路径不激活）传 0，别让时序和对照帧错开。
WAIT_TERRITORY_SECONDS = int(os.environ.get("VB_TERRITORY_WAIT_SECONDS", "30"))

# 沙盘默认 1024×1024，中心 512,512。Plan A 下远景 LOD 被光影放行分支关掉，俯瞰段只能吃
# 原版区块渲染距离，所以机位不能再飘到 430：降到 230（sea≈66，仍稳落 OVERVIEW）并靠 prep-iris.sh
# 把 renderDistance 提到 20，让正下方/近旁真地面落在雾与渲染距离内；近景段保持 120 稳落 NEAR。
CENTER_X = 512.0
CENTER_Z = 512.0
OVERVIEW_Y = 230.0
OVERVIEW_Z_OFFSET = 6.77
NEAR_Y = 120.0

def log(msg, *args):
    print("[%s] %s" % (time.strftime("%H:%M:%S"), msg % args if args else msg), flush=True)


def http(path, body=None, timeout=180, raw=False):
    data = None if body is None else json.dumps(body).encode("utf-8")
    req = urllib.request.Request(BASE + path, data=data,
                                 method="GET" if body is None else "POST",
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        blob = resp.read()
    if raw:
        return blob
    return json.loads(blob.decode("utf-8", "replace"))


def pcmd(text):
    return http("/api/call", {"name": "mc.runCommand",
                              "args": {"command": "execute as Dev at Dev run " + text.strip()}}, timeout=600)


def pcmd_note(text, what):
    resp = pcmd(text)
    ok = isinstance(resp, dict) and bool(resp.get("ok"))
    log("%s 回包 ok=%s %s", what, ok, str(resp)[:200])
    return resp, ok


def tp(x, y, z, yaw=180.0, pitch=89.0):
    return pcmd("tp @s %.2f %.2f %.2f %.1f %.1f" % (x, y, z, yaw, pitch))


def read_tail(nbytes=2_000_000):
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


def wait_line_optional(regex, timeout, desc):
    deadline = time.time() + timeout
    while time.time() < deadline:
        text = read_tail()
        m = regex.search(text) if text else None
        if m:
            log("等待命中：%s", desc)
            return m
        time.sleep(0.5)
    log("等待超时（%s）——继续拍图，交给 gate 判", desc)
    return None


def shot_to(path):
    parent = os.path.dirname(path)
    if parent:
        os.makedirs(parent, exist_ok=True)
    blob = http("/api/screen/shot", raw=True, timeout=180)
    with open(path, "wb") as handle:
        handle.write(blob)
    return len(blob)


def decode_png(path):
    data = open(path, "rb").read()
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError("not-png")
    pos = 8
    idat = b""
    width = height = bitdepth = colortype = 0
    while pos < len(data):
        ln = struct.unpack(">I", data[pos:pos + 4])[0]
        typ = data[pos + 4:pos + 8]
        chunk = data[pos + 8:pos + 8 + ln]
        pos += 12 + ln
        if typ == b"IHDR":
            width, height, bitdepth, colortype = struct.unpack(">IIBB", chunk[:10])
        elif typ == b"IDAT":
            idat += chunk
        elif typ == b"IEND":
            break
    if bitdepth != 8 or colortype not in (2, 6):
        raise ValueError("unsupported png bitdepth=%d colortype=%d" % (bitdepth, colortype))
    bpp = 3 if colortype == 2 else 4
    raw = zlib.decompress(idat)
    stride = width * bpp
    rows = []
    prev = bytearray(stride)
    off = 0
    for _ in range(height):
        ft = raw[off]
        off += 1
        line = bytearray(raw[off:off + stride])
        off += stride
        if ft == 1:
            for i in range(bpp, stride):
                line[i] = (line[i] + line[i - bpp]) & 0xFF
        elif ft == 2:
            for i in range(stride):
                line[i] = (line[i] + prev[i]) & 0xFF
        elif ft == 3:
            for i in range(stride):
                a = line[i - bpp] if i >= bpp else 0
                line[i] = (line[i] + ((a + prev[i]) >> 1)) & 0xFF
        elif ft == 4:
            for i in range(stride):
                a = line[i - bpp] if i >= bpp else 0
                b = prev[i]
                c = prev[i - bpp] if i >= bpp else 0
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                pr = a if (pa <= pb and pa <= pc) else (b if pb <= pc else c)
                line[i] = (line[i] + pr) & 0xFF
        rows.append(bytes(line))
        prev = line
    return width, height, bpp, rows, len(data)


def frame_stats(path):
    width, height, bpp, rows, nbytes = decode_png(path)
    step = max(1, height // 180)
    total = nonblack = lum_sum = 0
    colors = set()
    for y in range(0, height, step):
        line = rows[y]
        for x in range(0, width, 3):
            i = x * bpp
            r, g, b = line[i], line[i + 1], line[i + 2]
            lum = (r * 299 + g * 587 + b * 114) // 1000
            total += 1
            if lum > 18:
                nonblack += 1
            lum_sum += lum
            colors.add((r >> 4, g >> 4, b >> 4))
    return {"width": width, "height": height, "non_black": round(nonblack / max(1, total), 4),
            "mean_lum": round(lum_sum / max(1, total), 2), "color_buckets": len(colors), "bytes": nbytes}


def collect_evidence(text):
    lines = text.splitlines()
    return {
        "iris_compat": [l for l in lines if "[iris-compat]" in l][-20:],
        "postfx": [l for l in lines if "[worldbox-postfx]" in l][-40:],
        "ocean": [l for l in lines if "[worldbox-ocean]" in l][-20:],
        "shaderpack": [l for l in lines
                       if re.search(r"Using shaderpack|MakeUp|Iris", l, re.I)][-12:],
        "errors": [l for l in lines
                   if re.search(r"Failed to create shader rendering pipeline|disabling shaders"
                                r"|Crash report|EXCEPTION_ACCESS_VIOLATION", l, re.I)][-20:],
    }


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
        except Exception:
            pass
        time.sleep(4)
    else:
        raise SystemExit("等不到客户端（/api/health client=true，450s）")
    log("客户端就位：%s", http("/api/health", timeout=15))

    try:
        http("/api/game/leave", {}, timeout=60)
        time.sleep(2)
    except Exception:
        pass
    log("新建世界 %s seed=%s", WORLD, SEED)
    http("/api/game/create", {"name": WORLD, "seed": str(SEED),
                              "gamemode": "creative", "worldType": "normal"}, timeout=180)
    time.sleep(3)
    pcmd("worldbox enter")
    time.sleep(4)
    pcmd("worldbox sim speed 0")
    pcmd("worldbox setup go")
    pcmd("worldbox sim speed 0")
    pcmd_note("worldbox setup status", "开局状态")
    pcmd("gamemode spectator @s")
    pcmd("worldbox ui hud off")
    pcmd("worldbox ui panel off")
    pcmd("execute in worldbox:sandbox run time set 6000")
    pcmd("execute in worldbox:sandbox run weather clear")
    pcmd("execute in worldbox:sandbox run gamerule doDaylightCycle false")
    pcmd("execute in worldbox:sandbox run gamerule doWeatherCycle false")
    log("沙盘干净帧设置完成")

    compat = wait_line_optional(re.compile(r"\[iris-compat\][^\n]*active=true"),
                                WAIT_COMPAT_SECONDS, "Iris 兼容状态 active=true")
    if compat is None:
        log("警告：没等到 active=true，仍拍图留证（gate 会判红）")

    shot_names = {}
    tp(CENTER_X, OVERVIEW_Y, CENTER_Z + OVERVIEW_Z_OFFSET, 180.0, 89.0)
    time.sleep(20.0)
    overview_path = os.path.join(SHOT_DIR, "iris-overview.png")
    overview_bytes = shot_to(overview_path)
    shot_names["overview"] = frame_stats(overview_path)
    log("俯瞰图 %s（%d bytes）%s", overview_path, overview_bytes, shot_names["overview"])

    # Item 384 Phase D：屏幕层领土日志留痕（gate 会认这行；控制帧预期缺席）。
    territory_line = wait_line_optional(re.compile(r"\[iris-territory\] screen=true[^\n]*"),
                                        WAIT_TERRITORY_SECONDS, "屏幕层领土日志 [iris-territory]")

    wait_line_optional(re.compile(r"\[iris-compat\] terrain pass-through"),
                       45, "原版地形层放行留痕")

    tp(CENTER_X, NEAR_Y, CENTER_Z, 180.0, 70.0)
    time.sleep(12.0)
    near_path = os.path.join(SHOT_DIR, "iris-near.png")
    near_bytes = shot_to(near_path)
    shot_names["near"] = frame_stats(near_path)
    log("近景图 %s（%d bytes）%s", near_path, near_bytes, shot_names["near"])

    # Item 428：站到棋盘外海洋环带的上空俯视海面（棋盘边在画面远端），留一张「光影下的环带海水」。
    tp(CENTER_X + 688.0, 100.0, CENTER_Z, 90.0, 75.0)
    time.sleep(14.0)
    sea_path = os.path.join(SHOT_DIR, "iris-sea.png")
    sea_bytes = shot_to(sea_path)
    shot_names["sea"] = frame_stats(sea_path)
    log("海面图 %s（%d bytes）%s", sea_path, sea_bytes, shot_names["sea"])

    # Item 428：站到世界域之外（世界域最远 1536，这里 2112）俯视海面——这块没有任何真水方块，
    # 只有自绘 LOD 海面环；光影下能看到水 = LOD 没被 Iris 遮罩。
    tp(CENTER_X + 1600.0, 200.0, CENTER_Z, 90.0, 10.0)
    time.sleep(14.0)
    far_path = os.path.join(SHOT_DIR, "iris-far.png")
    far_bytes = shot_to(far_path)
    shot_names["far"] = frame_stats(far_path)
    log("远海图 %s（%d bytes）%s", far_path, far_bytes, shot_names["far"])

    log_text = read_tail()
    evidence = collect_evidence(log_text)
    report = {
        "seed": SEED,
        "log_path": os.path.abspath(LOG_PATH),
        "wait_compat_active": compat is not None,
        "territory_screen_seen": territory_line is not None,
        "territory_screen_line": (territory_line.group(0).strip() if territory_line else ""),
        "postfx_probe_flag": os.path.exists(os.path.join(os.environ.get("VB_RUN_DIR", "run"),
                                                   "worldbox-postfx-probe.flag")),
        "evidence": evidence,
        "shot_paths": {"overview": os.path.abspath(overview_path),
                       "near": os.path.abspath(near_path),
                       "sea": os.path.abspath(sea_path),
                       "far": os.path.abspath(far_path)},
        "shots": shot_names,
    }
    for path in (os.path.join(SHOT_DIR, "readings.json"), os.path.join(OUT, "readings.json")):
        with open(path, "w", encoding="utf-8") as handle:
            json.dump(report, handle, ensure_ascii=False, indent=2)
    log("读数已写：%s", os.path.join(SHOT_DIR, "readings.json"))


if __name__ == "__main__":
    main()
