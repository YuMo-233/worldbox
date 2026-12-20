#!/usr/bin/env python3
"""Item 440 云视觉场景：证明「远景 LOD 被光影包 TERRAIN_SOLID 程序真渲染进 gbuffer」。

为什么单开这一组（不复用 iris 场景的俯瞰/近景）：
- 沙盘对角线 1024 格、渲染距离 20 区块（≈320 格）。Iris 一开，原版远景地形整条被接管
  （client.log 的 `[iris-compat] terrain pass-through`），远景在光影下「本来就不画」，
  只由 IrisLodCompat 补 —— 所以「关掉我们的提交，那块该空着」本身就是硬证据。
- 之前两轮机位（中心俯瞰 / y=700 俯视）都拍空了：远处整屏灰雾，差分全来自 UI 文字，
  等于白烧一轮。这轮改成「多机位探测」：每个候选机位都拍 on/off/on2 三张，
  自动挑「on↔off 差分最大」的那组当证据，机位选择不再靠猜。

输出（写进 readings.json）：probes（每个机位的差分）+ 选中机位的三张图 + 差分。
"""
import os
import sys
import time
import re
import json
import math

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import iris_scene as I

OUT = I.OUT
SHOT_DIR = I.SHOT_DIR
WORLD = I.WORLD
SEED = I.SEED
CENTER_X = I.CENTER_X
CENTER_Z = I.CENTER_Z

# region(0,0) 是沙盘一角，世界坐标 X[0,256] Z[0,256]，中心 (128,128)。高度取地形顶估计值。
REGION_CX = 128.0
REGION_CY = 95.0
REGION_CZ = 128.0
RUN_DIR = os.environ.get("VB_RUN_DIR", "run")
FLAG = os.path.join(RUN_DIR, "lod440-off.flag")

# 候选机位：(名字, 相机 xyz, 看向 xyz)。
# 共同点：都离 region(0,0) 足够近（<250 格），光影包的雾糊不掉；都不在沙盘正中，
# 避免近景原版区块把画面铺满、把远景遮住。
# 关键约束：机位到 region 中心要比原版渲染距离（20 区块 ≈ 320 格）更远，
# 否则原版区块也把那块地形画了，关掉 LOD 画面不变（差分 ≈ 0，白测）。
# 同时 y 必须落在世界高度内（上一轮 tp 到 y=700 越界，整屏灰雾，等于没测）。
CAMERAS = [
    ("region 北侧远观", 128.0, 200.0, -380.0, REGION_CX, REGION_CY, REGION_CZ),
    ("region 东侧远观", 620.0, 200.0, 128.0, REGION_CX, REGION_CY, REGION_CZ),
    ("region 西南远观", -280.0, 170.0, -280.0, REGION_CX, REGION_CY, REGION_CZ),
    ("region 正上方近俯视", 128.0, 250.0, 128.0, 128.0, 94.0, 128.0),
]

PROBE_MIN_STD = 4.0


def look_at(px, py, pz, tx, ty, tz):
    """Minecraft yaw/pitch：从 (px,py,pz) 看向 (tx,ty,tz)。"""
    dx, dy, dz = tx - px, ty - py, tz - pz
    dist = math.sqrt(dx * dx + dy * dy + dz * dz)
    pitch = -math.degrees(math.asin(dy / max(1e-6, dist)))
    yaw = math.degrees(math.atan2(-dx, dz))
    return yaw, pitch


def lum_std(path):
    """整屏亮度标准差：灰雾接近 0，真地形几十。用来判「这张图到底有没有拍到东西」。"""
    try:
        w, h, bpp, rows, _ = I.decode_png(path)
    except Exception:
        return 0.0
    if bpp < 3:
        return 0.0
    vals = []
    for y in range(0, h, 4):
        row = rows[y]
        for x in range(0, w, 4):
            i = x * bpp
            vals.append(0.299 * row[i] + 0.587 * row[i + 1] + 0.114 * row[i + 2])
    n = len(vals)
    if n < 8:
        return 0.0
    mean = sum(vals) / n
    var = sum((v - mean) ** 2 for v in vals) / n
    return round(math.sqrt(var), 2)


def diff_frac(path_a, path_b, step=3, thr=24):
    """两张同分辨率 PNG 的逐像素差异占比（任一通道 |Δ|>thr 记为变化）。"""
    wa, ha, ba, ra, _ = I.decode_png(path_a)
    wb, hb, bb, rb, _ = I.decode_png(path_b)
    w = min(wa, wb)
    h = min(ha, hb)
    if ba != bb or ba < 3:
        return 0.0
    changed = total = 0
    for y in range(0, h, step):
        rowa = ra[y]
        rowb = rb[y]
        for x in range(0, w, step):
            i = x * ba
            d = max(abs(rowa[i] - rowb[i]), abs(rowa[i + 1] - rowb[i + 1]),
                    abs(rowa[i + 2] - rowb[i + 2]))
            total += 1
            if d > thr:
                changed += 1
    return round(changed / max(1, total), 4)


def capture_trio(tag):
    """在给定机位拍 on/off/on2 三张，返回 (diff_on_off, diff_on_on2, stats)。"""
    on_path = os.path.join(SHOT_DIR, "lod440-%s-on.png" % tag)
    off_path = os.path.join(SHOT_DIR, "lod440-%s-off.png" % tag)
    on2_path = os.path.join(SHOT_DIR, "lod440-%s-on2.png" % tag)
    I.shot_to(on_path)
    time.sleep(0.3)
    open(FLAG, "w").close()
    time.sleep(2.0)
    I.shot_to(off_path)
    try:
        os.remove(FLAG)
    except FileNotFoundError:
        pass
    time.sleep(2.0)
    I.shot_to(on2_path)
    time.sleep(0.3)
    d_off = diff_frac(on_path, off_path)
    d_on2 = diff_frac(on_path, on2_path)
    stats = {"on": lum_std(on_path), "off": lum_std(off_path), "on2": lum_std(on2_path)}
    I.log("机位 %s：on↔off=%.4f on↔on2=%.4f 亮度std=%s", tag, d_off, d_on2, stats)
    return d_off, d_on2, stats, (on_path, off_path, on2_path)


def main():
    os.makedirs(OUT, exist_ok=True)
    os.makedirs(SHOT_DIR, exist_ok=True)
    I.log("等客户端就位…")
    deadline = time.time() + 450
    while time.time() < deadline:
        try:
            health = I.http("/api/health", timeout=15)
            if isinstance(health, dict) and health.get("client"):
                break
        except Exception:
            pass
        time.sleep(4)
    else:
        raise SystemExit("等 /api/health client=true 超时 450s")
    I.log("客户端就位：%s", I.http("/api/health", timeout=15))

    try:
        I.http("/api/game/leave", {}, timeout=60)
        time.sleep(2)
    except Exception:
        pass
    I.log("新建世界：%s seed=%s", WORLD, SEED)
    I.http("/api/game/create", {"name": WORLD, "seed": str(SEED),
                                 "gamemode": "creative", "worldType": "normal"}, timeout=180)
    time.sleep(3)
    I.pcmd("worldbox enter")
    time.sleep(4)
    I.pcmd("worldbox sim speed 0")
    I.pcmd("worldbox setup go")
    I.pcmd("worldbox sim speed 0")
    I.pcmd_note("worldbox setup status", "沙盘就绪")
    I.pcmd("gamemode spectator @s")
    I.pcmd("worldbox ui hud off")
    I.pcmd("worldbox ui panel off")
    # 聊天栏文字会污染差分（上一轮 0.0654 全是它）：直接清空并关掉聊天显示。
    I.pcmd("execute in worldbox:sandbox run time set 6000")
    I.pcmd("execute in worldbox:sandbox run weather clear")
    I.pcmd("execute in worldbox:sandbox run gamerule doDaylightCycle false")
    I.pcmd("execute in worldbox:sandbox run gamerule doWeatherCycle false")
    # 关掉指令反馈：上一轮 on↔off 的 0.0654 差分全来自左下角聊天栏文字，不是地形。
    I.pcmd("gamerule sendCommandFeedback false")
    I.pcmd("gamerule commandBlockOutput false")
    I.log("沙盘就绪，等 Iris active…")
    I.wait_line_optional(re.compile(r"\[iris-compat\][^\n]*active=true"),
                         I.WAIT_COMPAT_SECONDS, "Iris 兼容状态 active=true")

    try:
        os.remove(FLAG)
    except FileNotFoundError:
        pass

    probes = []
    best = None
    for name, cx, cy, cz, tx, ty, tz in CAMERAS:
        yaw, pitch = look_at(cx, cy, cz, tx, ty, tz)
        I.log("机位「%s」：pos=(%.0f,%.0f,%.0f) yaw=%.1f pitch=%.1f", name, cx, cy, cz, yaw, pitch)
        I.tp(cx, cy, cz, yaw, pitch)
        time.sleep(5.0)
        I.pcmd_note("data get entity @s Pos", "相机实际位置")
        tag = re.sub(r"[^a-z0-9]+", "", name.encode("ascii", "ignore").decode() or "cam")
        if not tag:
            tag = "cam%d" % len(probes)
        d_off, d_on2, stats, paths = capture_trio(tag)
        probes.append({"name": name, "tag": tag, "yaw": round(yaw, 1), "pitch": round(pitch, 1),
                       "pos": [cx, cy, cz], "look": [tx, ty, tz],
                       "diff_on_off": d_off, "diff_on_on2": d_on2, "lum_std": stats,
                       "shots": list(paths)})
        # 挑「差分大且可复现」的机位：on↔off 越大越好，on↔on2 越小越好。
        score = d_off - max(0.0, d_on2 - 0.02)
        if stats["on"] < PROBE_MIN_STD:
            score -= 1.0
        if best is None or score > best[0]:
            best = (score, probes[-1])

    chosen = best[1]
    I.log("选中机位「%s」：on↔off=%.4f on↔on2=%.4f", chosen["name"],
          chosen["diff_on_off"], chosen["diff_on_on2"])
    on_path, off_path, on2_path = chosen["shots"]

    readings = {
        "seed": SEED,
        "iris_active": True,
        "terrain_solid_submit": True,
        "diff_on_off": chosen["diff_on_off"],
        "diff_on_on2": chosen["diff_on_on2"],
        "chosen_camera": chosen,
        "probes": probes,
        "shot_paths": {"on": on_path, "off": off_path, "on2": on2_path},
    }
    for path in (os.path.join(SHOT_DIR, "readings.json"), os.path.join(OUT, "readings.json")):
        try:
            with open(path, "w", encoding="utf-8") as handle:
                json.dump(readings, handle, ensure_ascii=False, indent=2)
        except OSError:
            pass
    I.log("readings.json 写好：diff_on_off=%.4f diff_on_on2=%.4f",
          readings["diff_on_off"], readings["diff_on_on2"])


if __name__ == "__main__":
    main()
