#!/usr/bin/env python3
"""Item 440 云视觉场景：证明「远景 LOD 被光影包 TERRAIN_SOLID 程序真渲染进 gbuffer」。

为什么单开这一组（不复用 iris 场景的俯瞰/近景）：
  - iris 场景机位在地沙盘中心、渲染距离 20（≈320 格），沙盘对角线 1024 格，
    region(0,0) 在角落、距中心 543 格，落在原版渲染距离之外 —— 俯瞰机位 pitch 89
    根本拍不到那块；之前那张 far 图整片灰雾，就是因为雾把远景糊掉了。
  - 本组把相机对准 region(0,0)（沙盘一角），并用「差分开关」拍三张图：
      lod440-on.png   —— 画远景 LOD（默认）
      lod440-off.png  —— run/lod440-off.flag 存在时不画（IrisLodCompat.proofDisabled）
      lod440-on2.png  —— 删掉 flag 再画，验证可复现
    off→on 的像素差就是「这块地形真被光影管线画进去」的硬证据：关掉就变样、
    关掉再开又变回来，排除了「原版区块/雾/天空」的干扰。

所有 HTTP / 拍图 / 世界搭建都复用 tools/iris_scene.py 的 helper（import），
本脚本只负责：建世界→对准角落→三张图→算差分→写 readings.json。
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
LOG_PATH = I.LOG_PATH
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

# 机位放在沙盘外侧的 -Z 方向、比地形高一大截，回头俯瞰 region(0,0)。
# 为什么不在沙盘中心拍：（上一轮）中心机位 pitch 10、距角落 543 格，
# 视线被中间的近景地形整片挡住，加上原版雾，只能拍到雾色。
# 现在机位在 Z=-300：渲染距离 20 区块（≈320 格）只覆盖到 Z≈20，
# region(0,0) 的绝大部分落在原版区块渲染之外 —— 画面上那块东西只可能来自
# 我们的 LOD 提交，开关 flag 的差分就是硬证据，也不会和原版区块双画打架。
CAM_X, CAM_Y, CAM_Z = CENTER_X, 700.0, CENTER_Z


def look_at(px, py, pz, tx, ty, tz):
    """Minecraft yaw/pitch：从 (px,py,pz) 看向 (tx,ty,tz)。"""
    dx, dy, dz = tx - px, ty - py, tz - pz
    dist = math.sqrt(dx * dx + dy * dy + dz * dz)
    pitch = -math.degrees(math.asin(dy / max(1e-6, dist)))
    yaw = math.degrees(math.atan2(-dx, dz))
    return yaw, pitch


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
            d = max(abs(rowa[i] - rowb[i]),
                    abs(rowa[i + 1] - rowb[i + 1]),
                    abs(rowa[i + 2] - rowb[i + 2]))
            total += 1
            if d > thr:
                changed += 1
    return round(changed / max(1, total), 4)


def main():
    os.makedirs(OUT, exist_ok=True)
    os.makedirs(SHOT_DIR, exist_ok=True)
    I.log("等客户端就位…")
    deadline = time.time() + 450
    while time.time() < deadline:
        try:
            health = I.http("/api/health", timeout=15)
            if health.get("client"):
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
    I.log("新建世界 %s seed=%s", WORLD, SEED)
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
    I.pcmd("execute in worldbox:sandbox run time set 6000")
    I.pcmd("execute in worldbox:sandbox run weather clear")
    I.pcmd("execute in worldbox:sandbox run gamerule doDaylightCycle false")
    I.pcmd("execute in worldbox:sandbox run gamerule doWeatherCycle false")
    I.log("沙盘就绪，等 Iris active…")

    I.wait_line_optional(re.compile(r"\[iris-compat\][^\n]*active=true"),
                         I.WAIT_COMPAT_SECONDS, "Iris 兼容状态 active=true")

    # 保证 flag 不存在 = LOD 画。
    try:
        os.remove(FLAG)
    except FileNotFoundError:
        pass

    yaw, pitch = look_at(CAM_X, CAM_Y, CAM_Z, REGION_CX, REGION_CY, REGION_CZ)
    I.log("对准 region(0,0) 角落：yaw=%.1f pitch=%.1f", yaw, pitch)
    I.tp(CAM_X, CAM_Y, CAM_Z, yaw, pitch)
    time.sleep(6.0)

    on_path = os.path.join(SHOT_DIR, "lod440-on.png")
    I.shot_to(on_path)
    on_stats = I.frame_stats(on_path)
    I.log("LOD 开 图 %s %s", on_path, on_stats)

    # 放下 flag → 这一帧不画远景 LOD。
    open(FLAG, "w").close()
    time.sleep(2.0)
    off_path = os.path.join(SHOT_DIR, "lod440-off.png")
    I.shot_to(off_path)
    off_stats = I.frame_stats(off_path)
    I.log("LOD 关 图 %s %s", off_path, off_stats)

    # 删掉 flag → 再画，验证可复现。
    os.remove(FLAG)
    time.sleep(2.0)
    on2_path = os.path.join(SHOT_DIR, "lod440-on2.png")
    I.shot_to(on2_path)
    on2_stats = I.frame_stats(on2_path)
    I.log("LOD 再开 图 %s %s", on2_path, on2_stats)

    d_on_off = diff_frac(on_path, off_path)
    d_on_on2 = diff_frac(on_path, on2_path)
    I.log("像素差分：on↔off=%.4f  on↔on2=%.4f", d_on_off, d_on_on2)

    log_text = I.read_tail()
    evidence = I.collect_evidence(log_text)
    report = {
        "seed": SEED,
        "log_path": os.path.abspath(LOG_PATH),
        "iris_active": bool(re.search(r"\[iris-compat\][^\n]*active=true", log_text)),
        "makeup_pack_used": bool(re.search(r"Using shaderpack:[^\n]*MakeUp", log_text, re.I)),
        "terrain_solid_submit": bool(re.search(r"\[worldbox\] Iris LOD：已用光影包 TERRAIN_SOLID", log_text)),
        "diff_on_off": d_on_off,
        "diff_on_on2": d_on_on2,
        "shot_paths": {"on": os.path.abspath(on_path),
                       "off": os.path.abspath(off_path),
                       "on2": os.path.abspath(on2_path)},
        "shots": {"on": on_stats, "off": off_stats, "on2": on2_stats},
        "evidence": evidence,
    }
    for path in (os.path.join(SHOT_DIR, "readings.json"), os.path.join(OUT, "readings.json")):
        with open(path, "w", encoding="utf-8") as handle:
            json.dump(report, handle, ensure_ascii=False, indent=2)
    I.log("读数已写：%s", os.path.join(OUT, "readings.json"))


if __name__ == "__main__":
    main()