#!/usr/bin/env python3
"""Item 372 云端场景：远景草地群系染色。

流程：新建世界 → 进沙盘 → 关 HUD/面板 → 扫描候选纯草斑块（patchNoise >= 0.43 且地表在草地高度带）
→ 半径 6 捏平到 topSolid=70 → 铺 grass_block → 对 B 区 fillbiome swamp → worldbox far-tint reload
→ 拍近景草地表面与两张远景俯瞰 → 计算区域平均 RGB 写 readings.json。
图只落盘不回看；判据交给 far-tint-gate.py。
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
OUT = os.environ.get("VB_OUT_DIR", "build/cloud-far-tint")
SHOT_DIR = os.environ.get("VB_SHOT_DIR", os.path.join(OUT, "shots"))
LOG_PATH = os.environ.get("VB_RUN_LOG", "run/client.log")
WORLD = os.environ.get("FAR_TINT_WORLD", "far-tint")
SEED = int(os.environ.get("FAR_TINT_SEED", "20261218"))

TARGET_TOP = 70
FLAT_RADIUS = 6
PROBE_R = 4
BIOME_R = 16
# /fillbiome 单次改动上限 32768 格（1.21 FillBiomeCommand 的硬限）：只填取样那一层，
# 不能像 /fill 那样铺 y 32..127（33x33x96=104544 格超限，命令报错不生效）。
BIOME_Y0 = 64
BIOME_Y1 = 79
PROBE_CELLS = (2 * PROBE_R + 1) ** 2
SEA_LEVEL = 66
CAM_Y = 430.0
PITCH = 89.0

MASK64 = (1 << 64) - 1


def hash01(x, z):
    h = (x * 0x9E3779B97F4A7C15) ^ (z * 0xC2B2AE3D27D4EB4F)
    h &= MASK64
    h ^= h >> 33
    h = (h * 0xFF51AFD7ED558CCD) & MASK64
    h ^= h >> 33
    h = (h * 0xC4CEB9FE1A85EC53) & MASK64
    h ^= h >> 33
    return (h >> 11) * 2.0 ** -53


def patch_noise(x, z):
    px = x // 16
    pz = z // 16
    fx = (x % 16) / 16.0
    fz = (z % 16) / 16.0
    n00 = hash01(px, pz)
    n10 = hash01(px + 1, pz)
    n01 = hash01(px, pz + 1)
    n11 = hash01(px + 1, pz + 1)
    top = n00 + (n10 - n00) * fx
    bottom = n01 + (n11 - n01) * fx
    return top + (bottom - top) * fz


def pure_grass_square(cx, cz, r):
    x0 = cx - r
    x1 = cx + r
    z0 = cz - r
    z1 = cz + r
    for gx in range(x0 // 16, x1 // 16 + 2):
        for gz in range(z0 // 16, z1 // 16 + 2):
            if hash01(gx, gz) < 0.43:
                return False
    return True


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


def pcmd_note(text, what):
    """发一条关键命令并打出回包：mc.runCommand 只在 sendSuccess 时回 ok，失败是静默的。"""
    resp = pcmd(text)
    ok = isinstance(resp, dict) and bool(resp.get("ok"))
    log("%s 回包 ok=%s %s", what, ok, str(resp)[:200])
    return resp, ok


def biome_is(x, y, z, biome_id):
    """原版 /execute if biome 回读：命中才真跑 run 后面的命令，不命中命令没有回执（ok=false）。"""
    tag = "biome_" + biome_id.split(":")[-1]
    resp = pcmd("execute in worldbox:sandbox run execute if biome %d %d %d %s"
                " run worldbox far-tint probe %d %d 0 %s" % (x, y, z, biome_id, x, z, tag))
    ok = isinstance(resp, dict) and bool(resp.get("ok"))
    log("群系回读 %s @(%d,%d,%d)：%s %s", biome_id, x, y, z,
        "命中" if ok else "未命中", str(resp)[:160])
    return ok


def tp(x, y, z, yaw=180.0, pitch=89.0):
    return pcmd("tp @s %.2f %.2f %.2f %.1f %.1f" % (x, y, z, yaw, pitch))


def read_from(pos):
    try:
        with open(LOG_PATH, "rb") as handle:
            handle.seek(max(0, pos))
            blob = handle.read()
    except OSError:
        return ""
    for enc in ("utf-8", "gb18030"):
        try:
            return blob.decode(enc)
        except UnicodeDecodeError:
            continue
    return blob.decode("utf-8", "replace")


def read_tail(nbytes=900000):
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


def log_pos():
    try:
        return os.path.getsize(LOG_PATH)
    except OSError:
        return 0


def wait_new(regex, timeout, pos, desc):
    deadline = time.time() + timeout
    while time.time() < deadline:
        text = read_from(pos)
        m = regex.search(text) if text else None
        if m:
            return m
        time.sleep(0.5)
    raise SystemExit("等待超时（%s）" % desc)


def wait_line(regex, timeout, desc):
    deadline = time.time() + timeout
    while time.time() < deadline:
        tail = read_tail()
        m = regex.search(tail) if tail else None
        if m:
            return m
        time.sleep(0.4)
    raise SystemExit("等待超时（%s）" % desc)


PROBE_KV = re.compile(r"([A-Za-z_]+)=([^\s]+)")


def parse_probe(line):
    out = {}
    for key, val in PROBE_KV.findall(line):
        if val.startswith("#") or val.startswith("("):
            out[key] = val
        else:
            try:
                out[key] = int(val)
            except ValueError:
                out[key] = val
    return out


def probe(label, cx, cz):
    pos = log_pos()
    pcmd("worldbox far-tint probe %d %d %d %s" % (cx, cz, PROBE_R, label))
    pat = re.compile(r"\[far-tint\] probe label=" + re.escape(label) + r"\s.*")
    m = wait_new(pat, 30, pos, "探针日志 %s" % label)
    raw = m.group(0).strip()
    return raw, parse_probe(raw)


def shot_to(path):
    parent = os.path.dirname(path)
    if parent:
        os.makedirs(parent, exist_ok=True)
    blob = http("/api/screen/shot", raw=True, timeout=120)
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


def region_stats(path, box):
    width, height, bpp, rows, nbytes = decode_png(path)
    x0, y0, x1, y1 = box
    x0 = max(0, x0); y0 = max(0, y0); x1 = min(width, x1); y1 = min(height, y1)
    rs = gs = bs = n = 0
    for y in range(y0, y1):
        line = rows[y]
        for x in range(x0, x1):
            i = x * bpp
            rs += line[i]; gs += line[i + 1]; bs += line[i + 2]; n += 1
    rgb = [round(rs / max(1, n), 2), round(gs / max(1, n), 2), round(bs / max(1, n), 2)]
    return {"rgb": rgb, "pixels": n, "box": [x0, y0, x1, y1], "png_size": [width, height], "bytes": nbytes}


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


def find_patch(label, avoid=None):
    size = 1024
    for cx in range(24, size - 24, 32):
        for cz in range(24, size - 24, 32):
            if not pure_grass_square(cx, cz, PROBE_R):
                continue
            if avoid and abs(cx - avoid[0]) < 256 and abs(cz - avoid[1]) < 256:
                continue
            raw, d = probe("scan_%s_%d_%d" % (label, cx, cz), cx, cz)
            if d.get("grass") != PROBE_CELLS:
                continue
            if not (65 <= d.get("minTop", 0) and d.get("maxTop", 0) <= 76):
                continue
            log("找到候选 %s @%d,%d top=%s..%s", label, cx, cz, d.get("minTop"), d.get("maxTop"))
            return (cx, cz, d)
    raise SystemExit("没扫描到 %s 纯草斑块" % label)


def sculpt_patch(tag, cx, cz, pre):
    center_top = pre["centerTop"]
    tp(cx + 0.5, 84.0, cz + 0.5, 180.0, 40.0)
    time.sleep(2.0)
    if pre["minTop"] == pre["maxTop"] == TARGET_TOP:
        log("斑块 %s 已平 @%d", TARGET_TOP)
    else:
        pos = log_pos()
        pcmd("worldbox sculpt at %d %d flatten %d 1" % (cx, cz, FLAT_RADIUS))
        wait_new(re.compile(r"\[worldbox\] 高度图发给"), 180, pos, "斑块 %s flatten 重发" % tag)
        diff = TARGET_TOP - center_top
        if diff != 0:
            mode = "raise" if diff > 0 else "lower"
            remain = abs(diff)
            while remain > 0:
                step = min(32, remain)
                pos = log_pos()
                pcmd("worldbox sculpt at %d %d %s %d %d" % (cx, cz, mode, FLAT_RADIUS, step))
                wait_new(re.compile(r"\[worldbox\] 高度图发给"), 180, pos, "斑块 %s %s 重发" % (tag, mode))
                remain -= step
    for i in range(10):
        raw, d = probe("%s_flat" % tag, cx, cz)
        if d.get("grass") == PROBE_CELLS and d.get("minTop") == TARGET_TOP \
                and d.get("maxTop") == TARGET_TOP and d.get("centerTop") == TARGET_TOP:
            log("斑块 %s 捏平完成：%s", tag, raw)
            return d
        time.sleep(1.0)
    raise SystemExit("斑块 %s 捏平后探针不合格：%s" % (tag, raw))


def pave_grass(cx, cz):
    x0 = cx - PROBE_R
    x1 = cx + PROBE_R
    z0 = cz - PROBE_R
    z1 = cz + PROBE_R
    pcmd("execute in worldbox:sandbox run fill %d %d %d %d %d %d minecraft:air"
         % (x0, TARGET_TOP + 1, z0, x1, TARGET_TOP + 1, z1))
    pcmd("execute in worldbox:sandbox run fill %d %d %d %d %d %d minecraft:grass_block"
         % (x0, TARGET_TOP, z0, x1, TARGET_TOP, z1))
    time.sleep(1.0)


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
    time.sleep(3)
    pcmd("worldbox sim speed 0")
    # 选点网格（phase=paused + mode=manual）会把地表压暗 + 底部挂提示条，近景取样框直接变成 19/37/1：
    # setup go 把 phase 推到 running 让网格撤掉，随即再把 sim speed 打回 0 冻住世界。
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

    patches = {}
    probes = {}
    probes_raw = []
    a = find_patch("A")
    patches["A"] = {"center": [a[0], a[1]], "pre": a[2]}
    probes["A_pre"] = a[2]
    probes_raw.append("A_pre %s" % a[2])
    probes["A_flat"] = sculpt_patch("A", a[0], a[1], a[2])
    probes_raw.append("A_flat %s" % probes["A_flat"])
    pave_grass(a[0], a[1])

    b = find_patch("B", avoid=(a[0], a[1]))
    patches["B"] = {"center": [b[0], b[1]], "pre": b[2]}
    probes["B_pre"] = b[2]
    probes_raw.append("B_pre %s" % b[2])
    probes["B_flat"] = sculpt_patch("B", b[0], b[1], b[2])
    probes_raw.append("B_flat %s" % probes["B_flat"])
    pave_grass(b[0], b[1])

    # 群系要盖得比取样框大得多：远景 2.1 px/格，只填 9 格宽的话取样框里混进邻居 plains 格，
    # 实测把 26 的通道差压到 16。填到半径 16（33 格 ≈ 70 px）后中心 10x10 取样框全在沼泽内。
    # 用 swamp 而不是 desert：swamp 草色 #6A7039 与 plains #91BD59 的 G 通道差约 45，
    # desert #BFB755 只有约 26，远景稀释后沙漠压到 16 就过不了 >= 20 的门槛。
    log("对斑块 B 填沼泽群系…")
    bx, bz = b[0], b[1]
    x0 = bx - BIOME_R
    x1 = bx + BIOME_R
    z0 = bz - BIOME_R
    z1 = bz + BIOME_R
    volume = (x1 - x0 + 1) * (z1 - z0 + 1) * (BIOME_Y1 - BIOME_Y0 + 1)
    if volume > 32768:
        raise SystemExit("fillbiome 体积 %d 超原版上限 32768：缩 BIOME_R 或压 BIOME_Y0..BIOME_Y1" % volume)
    fillbiome = ("execute in worldbox:sandbox run fillbiome %d %d %d %d %d %d minecraft:swamp"
                 % (x0, BIOME_Y0, z0, x1, BIOME_Y1, z1))
    pcmd_note(fillbiome, "fillbiome")
    biome_ok = biome_is(bx, TARGET_TOP, bz, "minecraft:swamp")
    if not biome_ok:
        log("fillbiome 没落到方块上，先 forceload 再试一次")
        pcmd("execute in worldbox:sandbox run forceload add %d %d %d %d" % (x0, z0, x1, z1))
        time.sleep(8.0)
        pcmd_note(fillbiome, "fillbiome 重试")
        biome_ok = biome_is(bx, TARGET_TOP, bz, "minecraft:swamp")
        pcmd("execute in worldbox:sandbox run forceload remove %d %d %d %d" % (x0, z0, x1, z1))
    log("群系落位=%s（体积 %d 格）", biome_ok, volume)
    time.sleep(2.0)
    pos = log_pos()
    pcmd("worldbox far-tint reload")
    wait_new(re.compile(r"\[far-tint\] 群系 tint 已重采"), 180, pos, "far-tint reload")
    wait_new(re.compile(r"\[worldbox\] 高度图发给"), 180, pos, "reload 重发")
    time.sleep(2.0)
    raw_a, pa = probe("A_final", a[0], a[1])
    raw_b, pb = probe("B_final", b[0], b[1])
    probes["A_final"] = pa
    probes["B_final"] = pb
    probes_raw.extend([raw_a, raw_b])
    log("A_final=%s", raw_a)
    log("B_final=%s", raw_b)

    ax, az = a[0], a[1]
    shot_names = {}
    tp(ax + 0.5, TARGET_TOP + 6.0, az + 0.5, 180.0, PITCH)
    time.sleep(6.0)
    near_path = os.path.join(SHOT_DIR, "far-tint-near.png")
    shot_to(near_path)
    shot_names["near"] = frame_stats(near_path)
    width, height = shot_names["near"]["width"], shot_names["near"]["height"]
    near_box = (width // 2 - 70, height // 2 - 45, width // 2 - 30, height // 2 - 5)
    regions = {"near_grass": region_stats(near_path, near_box)}

    tp(ax + 0.5, CAM_Y, az + 0.5 + 6.27, 180.0, PITCH)
    time.sleep(10.0)
    far_a_path = os.path.join(SHOT_DIR, "far-tint-far-plains.png")
    shot_to(far_a_path)
    shot_names["far_plains"] = frame_stats(far_a_path)
    width, height = shot_names["far_plains"]["width"], shot_names["far_plains"]["height"]
    far_box = (width // 2 - 5, height // 2 - 5, width // 2 + 5, height // 2 + 5)
    regions["far_plains"] = region_stats(far_a_path, far_box)

    tp(bx + 0.5, CAM_Y, bz + 0.5 + 6.27, 180.0, PITCH)
    time.sleep(10.0)
    far_b_path = os.path.join(SHOT_DIR, "far-tint-far-swamp.png")
    shot_to(far_b_path)
    shot_names["far_swamp"] = frame_stats(far_b_path)
    regions["far_swamp"] = region_stats(far_b_path, far_box)

    report = {
        "seed": SEED,
        "biome_applied": biome_ok,
        "patches": patches,
        "probe_cells": PROBE_CELLS,
        "probes": probes,
        "probes_raw": probes_raw,
        "shots": shot_names,
        "regions": regions,
    }
    for path in (os.path.join(SHOT_DIR, "readings.json"), os.path.join(OUT, "readings.json")):
        with open(path, "w", encoding="utf-8") as handle:
            json.dump(report, handle, ensure_ascii=False, indent=2)
    log("读数已写：%s", os.path.join(SHOT_DIR, "readings.json"))


if __name__ == "__main__":
    main()
