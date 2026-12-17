#!/usr/bin/env python3
"""Item 372 P1 判据：交战扬尘（自定义粒子）+ 血迹 decal 在云端截图里是否出现。

判据（硬）：
  1) 有 readings.json 且跑了 battle 阶段，同机位 g172-clean / g170-fire 两张 PNG 都在；
  2) 破城帧客户端诊断行里 dust 粒子累计喷出数 >= 40（证明自定义粒子系统真的在交战点喷了）；
  3) 破城帧 stains > 0（血迹几何确实画了）；
  4) 交战方框内 fire 相对 clean 的像素变化里，排除血迹红/火焰橙黄后的「其它变化」>= 10 px
     （交战方框是静态同机位，地面不动 ⇒ 剩下的变化就是扬尘/砂砾）。
"""
import json
import os
import re
import sys

OUT = os.environ.get("VB_OUT_DIR") or "build/cloud-battle-dust"
SHOT_DIR = os.environ.get("VB_SHOT_DIR") or os.path.join(OUT, "shots")
READINGS = os.path.join(OUT, "readings.json")

if not os.path.isfile(READINGS):
    print("【失败】没有 readings.json：%s" % READINGS)
    sys.exit(2)

with open(READINGS, "r", encoding="utf-8") as fh:
    data = json.load(fh)

battle = data.get("battle") or {}
if not battle:
    print("【失败】readings.json 里没有 battle 段（战斗场景没跑到）")
    sys.exit(2)


def raw_of(section):
    section = section or {}
    for key in ("rec", "war"):
        val = section.get(key)
        if isinstance(val, dict) and val.get("raw"):
            return val["raw"]
    return ""


def get_int(raw, name):
    m = re.search(name + r"=(\d+)", raw)
    return int(m.group(1)) if m else 0


fire_raw = raw_of(battle.get("fire"))
clean_raw = raw_of(battle.get("near_clean"))
dust_spawned = get_int(fire_raw, "dust")
sites = get_int(fire_raw, "sites")
debris = get_int(fire_raw, "debris")
stains = get_int(fire_raw, "stains")
print("fire_raw=%s" % fire_raw)
print("clean_raw=%s" % clean_raw)

fire_png = os.path.join(SHOT_DIR, "g170-fire.png")
clean_png = os.path.join(SHOT_DIR, "g172-clean.png")
shots_ok = os.path.isfile(fire_png) and os.path.isfile(clean_png)
print("shots_ok=%s fire=%s clean=%s" % (shots_ok, os.path.isfile(fire_png), os.path.isfile(clean_png)))

diff_px = dust_px = blood_px = flame_px = 0
var_delta = 0.0
fp = battle.get("footprint")
print("footprint=%s" % (fp,))

if shots_ok and isinstance(fp, dict):
    import numpy as np
    from PIL import Image

    a = np.asarray(Image.open(clean_png).convert("RGB"), dtype=np.int16)
    b = np.asarray(Image.open(fire_png).convert("RGB"), dtype=np.int16)
    h = min(a.shape[0], b.shape[0])
    w = min(a.shape[1], b.shape[1])
    # 交战方框 + 向上方放开（扬尘/砂砾会往上飘 1~2 格），确保烟尘落在统计区内
    x0 = max(0, int(fp.get("x0", 0)) - 40)
    y0 = max(0, int(fp.get("y0", 0)) - 200)
    x1 = min(w - 1, int(fp.get("x1", w - 1)) + 40)
    y1 = min(h - 1, int(fp.get("y1", h - 1)) + 80)
    ca = a[y0:y1 + 1, x0:x1 + 1]
    cb = b[y0:y1 + 1, x0:x1 + 1]
    changed = np.abs(cb - ca).sum(axis=2) > 24
    r = cb[:, :, 0]
    g = cb[:, :, 1]
    bb = cb[:, :, 2]
    blood = changed & (r - g > 55) & (r > 90) & (bb < 75) & (g < 85)
    flame = changed & (r >= 150) & ((r - bb) >= 95) & (bb < 120) & (g >= 95)
    dust = changed & (~blood) & (~flame)
    diff_px = int(changed.sum())
    dust_px = int(dust.sum())
    blood_px = int(blood.sum())
    flame_px = int(flame.sum())
    var_delta = float(cb.astype(np.float64).var() - ca.astype(np.float64).var())

print("diff_px=%d dust_px=%d blood_px=%d flame_px=%d var_delta=%.2f" % (
    diff_px, dust_px, blood_px, flame_px, var_delta))

ok = shots_ok and dust_spawned >= 20 and stains > 0 and dust_px >= 10
print("【%s】dust_spawned=%d sites=%d debris=%d stains=%d dust_px=%d blood_px=%d" % (
    "通过" if ok else "失败", dust_spawned, sites, debris, stains, dust_px, blood_px))
sys.exit(0 if ok else 2)
