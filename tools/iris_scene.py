#!/usr/bin/env python3
"""Item 384 云端场景：Iris 光影兼容（Plan A）结构烟测。

流程：等客户端 → 新建世界 → 进沙盘 → 关掉 HUD/面板、冻住时间天气 →
等 Iris 兼容状态行 → 沙盘俯瞰远景区 → 沙盘近景 LOD 覆盖区 → 拍两张图。
图只落盘不回看；判据交给 iris_gate.py。

Item 522 返工：每个机位拍两张——门禁数值图（探针开，判据要 magenta_frac）落 SHOT_DIR/iris-*.png，
成品交付图（探针关，画面无紫块）落 SHOT_DIR/deliver/iris-*.png。探针全程用客户端指令
/worldbox view probe on|off 逐帧开关，不再靠 prep 放标志文件。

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
# Item 522：成品交付图（摘掉后处理探针）单独放一个子目录，门禁图仍留在 SHOT_DIR 根下。
DELIVER_DIR = os.path.join(SHOT_DIR, "deliver")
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


def client_cmd(command):
    """/worldbox view 是客户端指令（RegisterClientCommands），只能走 client.command 投递。"""
    return http("/api/call", {"name": "client.command", "args": {"command": command}}, timeout=60)


def log_count(needle):
    try:
        with open(LOG_PATH, "r", encoding="utf-8", errors="replace") as handle:
            return handle.read().count(needle)
    except OSError:
        return 0


PROBE_FLAG = os.path.join(os.environ.get("VB_RUN_DIR", "run"), "worldbox-postfx-probe.flag")


def set_probe(on):
    """开关后处理探针（左上 1/4 染洋红）：放上/删掉 run/worldbox-postfx-probe.flag，等两秒让渲染读到。"""
    try:
        if on:
            os.makedirs(os.path.dirname(PROBE_FLAG), exist_ok=True)
            open(PROBE_FLAG, "w").close()
            log("探针已打开（%s）", PROBE_FLAG)
        elif os.path.exists(PROBE_FLAG):
            os.remove(PROBE_FLAG)
            log("探针已关闭（%s）", PROBE_FLAG)
    except OSError as exc:  # noqa: BLE001
        log("警告：切探针失败（%s）：%s", PROBE_FLAG, exc)
        return False
    time.sleep(2.0)
    return True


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
    total = nonblack = lum_sum = water = blue = 0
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
            if b >= r + 12 and b >= g + 4 and b >= 50 and lum <= 150:
                water += 1
            if b >= r + 8:
                blue += 1
    return {"width": width, "height": height, "non_black": round(nonblack / max(1, total), 4),
            "mean_lum": round(lum_sum / max(1, total), 2), "color_buckets": len(colors), "bytes": nbytes,
            "water_frac": round(water / max(1, total), 4), "blue_frac": round(blue / max(1, total), 4)}


def collect_evidence(text):
    lines = text.splitlines()
    return {
        "iris_compat": [l for l in lines if "[iris-compat]" in l][-20:],
        "postfx": [l for l in lines if "[worldbox-postfx]" in l][-40:],
        "ocean": [l for l in lines if "[worldbox-ocean]" in l][-20:],
        "ocean_draw": [l for l in lines if "光影下画远景海面 LOD" in l][-20:],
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
    deliver_paths = {}


    def take_pair(kind, tp_args, settle, label):
        """Item 522：同一机位拍两张——探针开 → 门禁图；探针关 → 成品交付图（画面干净）。"""
        tp(*tp_args)
        tp_resp = pcmd("tp @s %.2f %.2f %.2f %.1f %.1f" % tp_args)
        log("%s机位 tp 请求=%s 回包=%s", label, "%.1f %.1f %.1f %.1f %.1f" % tp_args, str(tp_resp)[:160])
        time.sleep(settle)
        if not os.path.exists(PROBE_FLAG):
            set_probe(True)
        gate_path = os.path.join(SHOT_DIR, "iris-%s.png" % kind)
        gate_bytes = shot_to(gate_path)
        shot_names[kind] = frame_stats(gate_path)
        log("%s门禁图 %s（%d bytes）%s", label, gate_path, gate_bytes, shot_names[kind])
        if os.path.exists(PROBE_FLAG):
            set_probe(False)
        deliver_path = os.path.join(DELIVER_DIR, "iris-%s.png" % kind)
        deliver_bytes = shot_to(deliver_path)
        shot_names["deliver-" + kind] = frame_stats(deliver_path)
        deliver_paths[kind] = os.path.abspath(deliver_path)
        log("%s成品图 %s（%d bytes）%s", label, deliver_path, deliver_bytes,
            shot_names["deliver-" + kind])
        return gate_path


    overview_path = take_pair("overview",
                              (CENTER_X, OVERVIEW_Y, CENTER_Z + OVERVIEW_Z_OFFSET, 180.0, 89.0),
                              20.0, "俯瞰")

    # Item 384 Phase D：屏幕层领土日志留痕（gate 会认这行；控制帧预期缺席）。
    territory_line = wait_line_optional(re.compile(r"\[iris-territory\] screen=true[^\n]*"),
                                        WAIT_TERRITORY_SECONDS, "屏幕层领土日志 [iris-territory]")

    wait_line_optional(re.compile(r"\[iris-compat\] terrain pass-through"),
                       45, "原版地形层放行留痕")

    near_path = take_pair("near", (CENTER_X, NEAR_Y, CENTER_Z, 180.0, 70.0), 12.0, "近景")

    # Item 428：站到棋盘外海洋环带的上空俯视海面（棋盘边在画面远端），留一张「光影下的环带海水」。
    sea_path = take_pair("sea", (CENTER_X + 688.0, 100.0, CENTER_Z, 90.0, 75.0), 14.0, "海面")

    # Item 522 返工 v3：远海机位挪进环带。上一版站在世界域之外（x=2112 > 域最远 1536），那里一滴水
    # 都没有，画面是纯灰白雾/天，旧判据 b>=r+12 把浅蓝雾当水才 PASS（郁酱亲眼看图确认的假阳性）。
    # 这一版站到环带内（1288 = 东缘外 276 格，z 32 贴环带南缘、朝正北看 = 沿环带长轴看出去近 1000 格），
    # 高度 100＝离水面（y=66）34 格，yaw 180、pitch 8 小俯角：地平线压在画面上方，中段是 LOD 海面
    # （渲染距离 320 格外那条平的水带），下半幅整片是近处原版水。画面里必须有真水，不再停在域外拍雾。
    far_path = take_pair("far", (CENTER_X + 776.0, 100.0, CENTER_Z - 480.0, 180.0, 8.0), 14.0, "远海")

    # Item 522 返工：LOD 海面 draw 调用留痕 + 环带生成留痕（gate 会认这两行，证明 LOD 水在画、环带水在生成）。
    lod_draw = wait_line_optional(re.compile(r"\[worldbox\] 光影下画远景海面 LOD[^\n]*"),
                                  30, "LOD 海面 draw 留痕 [worldbox]")
    ocean_gen = wait_line_optional(re.compile(r"\[worldbox-ocean\] 环带海水已生成[^\n]*"),
                                   30, "环带海水生成留痕 [worldbox-ocean]")

    # Item 522 返工 v2：接缝机位。上一版站在棋盘东缘外 8 格、yaw 270、pitch -14，实测整张图是
    # 棋盘草地＋雾（画面下半全是草、上半是发白天空），水面占比 0.037 —— 机位根本没对着海。
    # 这一版挪到环带中央（1200 = 东缘外 176 格，z 512 在环带内），高度 86＝离水面（y=66）20 格，
    # yaw 180 沿环带的 Z 方向平视、pitch 0（地平线正好落画面中线）：画面下半整片是水面，
    # 近处 20-320 格是原版水方块，320 格外（渲染距离之外）是 LOD 海面，地平线附近那条 LOD 带
    # 与近处原版水的衔接就是「接缝」。只取 0/180 这类沿环带的方向，不再用 270（实测对着棋盘）。
    seam_path = take_pair("seam", (CENTER_X + 688.0, 86.0, CENTER_Z, 180.0, 0.0), 16.0, "接缝")

    # Item 522 返工 v3：LOD 水体机位同样挪进环带。上一版站在世界域之外（x=1900 > 1536）回头拍，
    # 画面和远海图几乎同一张纯雾（逐像素平均差 0.16/255），旧判据把浅蓝雾当水，也是假阳性。
    # 这一版站到环带内（1288,32，贴环带南缘朝正北看 = 沿环带长轴约 992 格），高度 150＝离水面 84 格，
    # yaw 180、pitch 22：按几何 LOD 海面（320~992 格那条平水带）落在画面中段且最厚，下半幅是近处原版水，
    # 上方一条天＋地平线附近薄雾带。这一张专门证明 LOD 海面在光影下被画出来了。
    lod_path = take_pair("lod", (CENTER_X + 776.0, 150.0, CENTER_Z - 480.0, 180.0, 22.0), 16.0, "LOD 水体")

    # Item 522 返工 v4：流动感证据帧。机位不动，隔 3 秒再拍一张同机位交付图：
    # 水面 FBM 由 System.nanoTime 驱动，两帧水面区差异 > 0 才叫「会流动」；纯色平铺两帧完全相同。
    time.sleep(3.0)
    flow_path = os.path.join(DELIVER_DIR, "iris-lod-flow.png")
    flow_bytes = shot_to(flow_path)
    shot_names["deliver-lod-flow"] = frame_stats(flow_path)
    deliver_paths["lod-flow"] = os.path.abspath(flow_path)
    log("LOD 流动对照帧 %s（%d bytes）%s", flow_path, flow_bytes, shot_names["deliver-lod-flow"])

    # Item 522 返工 v4：城市倒影机位。站到棋盘南缘外 776 格（z=1288，环带内），朝北正视棋盘：
    # 画面下段是 320 格外的 LOD 海面（倒影 RT 按屏幕 UV 采样，城市镜像就落在这片水里），
    # 上段是棋盘南缘的城市与地形 —— 城市与近处水面同框，一眼能看出水里有没有城市倒影。
    # 关键几何：渲染距离 320 格内的水是原版水（走 Iris，不碰 far_voxel 着色器），只有更远的水才是
    # LOD 海面、才会采样倒影 RT。所以相机必须站到环带外缘（z=CENTER_Z+988=1500，距棋盘边 476 格），
    # 朝北看棋盘：画面下段 320~476 格那一条才是带城市倒影的 LOD 水，上段是棋盘与城市。
    city_path = take_pair("city", (CENTER_X + 1000.0, 190.0, CENTER_Z + 1000.0, 135.0, 16.0), 16.0, "城市倒影")

    # Item 522 返工 v4：城市倒影的 A/B 对照帧——同一机位把 LOD 水材质关掉再拍一张（交付图），
    # 与 city 成品图的水面区逐像素相减：差显著才说明材质（含城市倒影）真的混进了水里。
    off_path = os.path.join(DELIVER_DIR, "iris-city-off.png")
    pcmd("/worldbox view fx lodwater off")
    time.sleep(2.0)
    off_bytes = shot_to(off_path)
    shot_names["deliver-city-off"] = frame_stats(off_path)
    deliver_paths["city-off"] = os.path.abspath(off_path)
    log("城市倒影关材质对照帧 %s（%d bytes）%s", off_path, off_bytes, shot_names["deliver-city-off"])
    pcmd("/worldbox view fx lodwater on")
    time.sleep(1.0)

    # Item 522 返工 v2：近景原版水机位。上一版 pitch -55、yaw 270，实测水面只占 0.18、大半是棋盘
    # 地形和雾。这一版同样站到环带中央（1200,512），高度 78＝离水面 12 格，俯角 75 直看水面：
    # 画面整片是水面，脚下 12 格外就是 1 格水方块的原版水（与海面图同款俯角，但更近、更低）。
    watenear_path = take_pair("watenear", (CENTER_X + 688.0, 78.0, CENTER_Z, 0.0, 75.0), 16.0, "近景原版水")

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
    "far": os.path.abspath(far_path),
    "seam": os.path.abspath(seam_path),
    "lod": os.path.abspath(lod_path),
    "watenear": os.path.abspath(watenear_path)},
    "shots": shot_names,
    "lod_draw_seen": lod_draw is not None,
    "lod_draw_line": (lod_draw.group(0).strip() if lod_draw else ""),
    "ocean_gen_seen": ocean_gen is not None,
    "ocean_gen_line": (ocean_gen.group(0).strip() if ocean_gen else ""),
}
    for path in (os.path.join(SHOT_DIR, "readings.json"), os.path.join(OUT, "readings.json")):
        with open(path, "w", encoding="utf-8") as handle:
            json.dump(report, handle, ensure_ascii=False, indent=2)
    log("读数已写：%s", os.path.join(SHOT_DIR, "readings.json"))


if __name__ == "__main__":
    main()
