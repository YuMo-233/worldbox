#!/usr/bin/env python3
"""Item 372 判据：远景纯草斑块平均 RGB 对齐近景草方块表面平均 RGB，
plains 与 swamp 两个群系的远景草色可区分（证明群系染色生效），并打印 verdict=PASS。

对齐判据二选一，任一满足即算过（验收条款 a 明确允许 ΔE 路线）：
  - 每通道差 <= 12；
  - CIE ΔE2000 <= 15（D65、sRGB 转 Lab、kL=kC=kH=1）。
用 ΔE 是因为近景是带明暗与 AO 的真实方块表面、远景是按贴图均值算的平面色，
两者在亮度上的系统差不是染色错误，逐通道比会把这类差异当成缺陷。

群系判据：两区平均色的 ΔE2000 >= 15 或单通道差 >= 20，任一满足即算过。
只填 9 格宽的群系会被邻居 plains 格稀释（实测通道差从 26 掉到 16），
所以场景把群系铺到半径 16，取样框才落在纯色区。
"""
import json
import math
import os
import re
import sys

OUT = os.environ.get('VB_OUT_DIR', 'build/cloud-far-tint')
SHOT_DIR = os.environ.get('VB_SHOT_DIR', os.path.join(OUT, 'shots'))
PATH = os.path.join(SHOT_DIR, 'readings.json')
if not os.path.exists(PATH):
    PATH = os.path.join(OUT, 'readings.json')
FAILS = []


def _srgb_to_linear(v):
    c = v / 255.0
    return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4


def _rgb_to_lab(rgb):
    r, g, b = [_srgb_to_linear(float(x)) for x in rgb]
    x = r * 0.4124564 + g * 0.3575761 + b * 0.1804375
    y = r * 0.2126729 + g * 0.7151522 + b * 0.0721750
    z = r * 0.0193339 + g * 0.1191920 + b * 0.9503041
    xn, yn, zn = 0.95047, 1.0, 1.08883

    def f(t):
        return t ** (1.0 / 3.0) if t > 0.008856 else (7.787 * t + 16.0 / 116.0)

    fx, fy, fz = f(x / xn), f(y / yn), f(z / zn)
    return (116.0 * fy - 16.0, 500.0 * (fx - fy), 200.0 * (fy - fz))


def delta_e2000(rgb1, rgb2):
    """CIE dE2000（kL=kC=kH=1），两端按 sRGB -> D65 Lab 解释。"""
    l1, a1, b1 = _rgb_to_lab(rgb1)
    l2, a2, b2 = _rgb_to_lab(rgb2)
    c1 = math.hypot(a1, b1)
    c2 = math.hypot(a2, b2)
    cbar = (c1 + c2) / 2.0
    cb7 = cbar ** 7
    g = 0.5 * (1.0 - math.sqrt(cb7 / (cb7 + 6103515625.0))) if cbar > 0 else 0.0
    a1p, a2p = a1 * (1.0 + g), a2 * (1.0 + g)
    c1p, c2p = math.hypot(a1p, b1), math.hypot(a2p, b2)
    h1p = math.degrees(math.atan2(b1, a1p)) % 360.0
    h2p = math.degrees(math.atan2(b2, a2p)) % 360.0
    dl = l2 - l1
    dc = c2p - c1p
    if c1p * c2p == 0:
        dh = 0.0
    elif abs(h1p - h2p) <= 180.0:
        dh = h2p - h1p
    elif h1p - h2p > 180.0:
        dh = h2p - h1p + 360.0
    else:
        dh = h2p - h1p - 360.0
    dsh = 2.0 * math.sqrt(c1p * c2p) * math.sin(math.radians(dh) / 2.0)
    lbar = (l1 + l2) / 2.0
    cbarp = (c1p + c2p) / 2.0
    if c1p * c2p == 0:
        hbar = h1p + h2p
    elif abs(h1p - h2p) <= 180.0:
        hbar = (h1p + h2p) / 2.0
    elif h1p + h2p < 360.0:
        hbar = (h1p + h2p + 360.0) / 2.0
    else:
        hbar = (h1p + h2p - 360.0) / 2.0
    tt = (1.0 - 0.17 * math.cos(math.radians(hbar - 30.0))
          + 0.24 * math.cos(math.radians(2.0 * hbar))
          + 0.32 * math.cos(math.radians(3.0 * hbar + 6.0))
          - 0.20 * math.cos(math.radians(4.0 * hbar - 63.0)))
    sl = 1.0 + (0.015 * (lbar - 50.0) ** 2) / math.sqrt(20.0 + (lbar - 50.0) ** 2)
    sc = 1.0 + 0.045 * cbarp
    sh = 1.0 + 0.015 * cbarp * tt
    cbp7 = cbarp ** 7
    rt = (-2.0 * math.sqrt(cbp7 / (cbp7 + 6103515625.0))
          * math.sin(math.radians(60.0 * math.exp(-(((hbar - 275.0) / 25.0) ** 2)))))
    return math.sqrt((dl / sl) ** 2 + (dc / sc) ** 2 + (dsh / sh) ** 2
                     + rt * (dc / sc) * (dsh / sh))


def channel_diff(rgb1, rgb2):
    return [round(abs(float(rgb1[i]) - float(rgb2[i])), 2) for i in range(3)]

def check(ok, text):
    print(('PASS ' if ok else 'FAIL ') + text, flush=True)
    if not ok:
        FAILS.append(text)


if not os.path.exists(PATH):
    print('FAIL 找不到 readings.json：%s' % PATH)
    sys.exit(1)
report = json.load(open(PATH, encoding='utf-8'))
print('readings: %s' % PATH)
probes = report.get('probes') or {}
shots = report.get('shots') or {}
regions = report.get('regions') or {}


def probe_ok(tag):
    p = probes.get(tag) or {}
    cells = report.get('probe_cells')
    raw = p.get('expectedGrass', '')
    m = re.match(r'\((\d+),(\d+),(\d+)\)', str(raw))
    ok = (p.get('grass') == cells and p.get('minTop') == 70 and p.get('maxTop') == 70
          and p.get('centerTop') == 70 and m is not None)
    check(ok, '探针 %s 纯草+等高 top=70：%s' % (tag, json.dumps(p, ensure_ascii=False)))
    return p


a = probe_ok('A_final')
b = probe_ok('B_final')
check(str(a.get('grassTint', '')) != str(b.get('grassTint', '')),
      '群系 tint 不同：A=%s B=%s' % (a.get('grassTint'), b.get('grassTint')))
check(str(a.get('grassTint', '')).lower() != '#7cbd6b' or str(b.get('grassTint', '')).lower() != '#7cbd6b',
      '至少一个区域不是默认 tint #7CBD6B')

for key in ('near_grass', 'far_plains', 'far_swamp'):
    r = regions.get(key) or {}
    rgb = r.get('rgb') or []
    check(len(rgb) == 3 and r.get('pixels', 0) > 0,
          '区域 %s 平均 RGB=%s（%s 像素，框 %s）' % (key, rgb, r.get('pixels'), r.get('box')))

for key in ('near', 'far_plains', 'far_swamp'):
    s = shots.get(key) or {}
    check(s.get('non_black', 0) >= 0.5 and s.get('mean_lum', 0) >= 20,
          '截图 %s 非黑/亮度合格：%s' % (key, json.dumps(s, ensure_ascii=False)))

near = (regions.get('near_grass') or {}).get('rgb') or [0, 0, 0]
far_a = (regions.get('far_plains') or {}).get('rgb') or [0, 0, 0]
far_b = (regions.get('far_swamp') or {}).get('rgb') or [0, 0, 0]
diff_near = channel_diff(far_a, near)
de_near = round(delta_e2000(far_a, near), 2)
print('READING near_grass RGB=%s' % near, flush=True)
print('READING far_plains RGB=%s' % far_a, flush=True)
print('READING far_swamp RGB=%s' % far_b, flush=True)
print('READING diff_far_plains_vs_near channel=%s max=%.2f dE2000=%.2f' %
      (diff_near, max(diff_near), de_near), flush=True)
check(max(diff_near) <= 12.0 or de_near <= 15.0,
      '远/近草色对齐（通道差<=12 或 dE2000<=15）：各通道=%s 最大=%.2f dE2000=%.2f' %
      (diff_near, max(diff_near), de_near))
diff_biome = channel_diff(far_a, far_b)
mean_biome = round(sum(diff_biome) / 3.0, 2)
de_biome = round(delta_e2000(far_a, far_b), 2)
print('READING diff_far_plains_vs_swamp channel=%s max=%.2f mean=%.2f dE2000=%.2f' %
      (diff_biome, max(diff_biome), mean_biome, de_biome), flush=True)
check(max(diff_biome) >= 20.0 or de_biome >= 15.0,
      '两群系远景草色可区分（通道差>=20 或 dE2000>=15）：各通道=%s 最大=%.2f 均值=%.2f dE2000=%.2f' %
      (diff_biome, max(diff_biome), mean_biome, de_biome))

print('summary near=%s far_plains=%s far_swamp=%s diff_near=%s diff_biome=%s' %
      (near, far_a, far_b, diff_near, diff_biome), flush=True)
if FAILS:
    print('verdict=FAIL fails=%d' % len(FAILS))
    sys.exit(1)
print('verdict=PASS')
