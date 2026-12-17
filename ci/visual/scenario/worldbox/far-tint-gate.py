#!/usr/bin/env python3
"""Item 372 判据：远景纯草斑块平均 RGB 对齐近景草方块表面平均 RGB（每通道差 <= 12），
plains 与 desert 两个群系的远景草色平均通道差 >= 20（证明群系染色生效），并打印 verdict=PASS。
"""
import json
import os
import re
import sys

OUT = os.environ.get('VB_OUT_DIR', 'build/cloud-far-tint')
SHOT_DIR = os.environ.get('VB_SHOT_DIR', os.path.join(OUT, 'shots'))
PATH = os.path.join(SHOT_DIR, 'readings.json')
if not os.path.exists(PATH):
    PATH = os.path.join(OUT, 'readings.json')
FAILS = []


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

for key in ('near_grass', 'far_plains', 'far_desert'):
    r = regions.get(key) or {}
    rgb = r.get('rgb') or []
    check(len(rgb) == 3 and r.get('pixels', 0) > 0,
          '区域 %s 平均 RGB=%s（%s 像素，框 %s）' % (key, rgb, r.get('pixels'), r.get('box')))

for key in ('near', 'far_plains', 'far_desert'):
    s = shots.get(key) or {}
    check(s.get('non_black', 0) >= 0.5 and s.get('mean_lum', 0) >= 20,
          '截图 %s 非黑/亮度合格：%s' % (key, json.dumps(s, ensure_ascii=False)))

near = (regions.get('near_grass') or {}).get('rgb') or [0, 0, 0]
far_a = (regions.get('far_plains') or {}).get('rgb') or [0, 0, 0]
far_b = (regions.get('far_desert') or {}).get('rgb') or [0, 0, 0]
diff_near = [round(abs(far_a[i] - near[i]), 2) for i in range(3)]
print('READING near_grass RGB=%s' % near, flush=True)
print('READING far_plains RGB=%s' % far_a, flush=True)
print('READING far_desert RGB=%s' % far_b, flush=True)
print('READING diff_far_plains_vs_near channel=%s max=%.2f' % (diff_near, max(diff_near)), flush=True)
check(max(diff_near) <= 12.0,
      '远/近草色每通道差 <= 12：各通道=%s 最大=%.2f' % (diff_near, max(diff_near)))
diff_biome = [round(abs(far_a[i] - far_b[i]), 2) for i in range(3)]
mean_biome = round(sum(diff_biome) / 3.0, 2)
print('READING diff_far_plains_vs_desert channel=%s max=%.2f mean=%.2f' %
      (diff_biome, max(diff_biome), mean_biome), flush=True)
check(max(diff_biome) >= 20.0,
      '两群系远景草色通道差 >= 20：各通道=%s 最大=%.2f 均值=%.2f' % (diff_biome, max(diff_biome), mean_biome))

print('summary near=%s far_plains=%s far_desert=%s diff_near=%s diff_biome=%s' %
      (near, far_a, far_b, diff_near, diff_biome), flush=True)
if FAILS:
    print('verdict=FAIL fails=%d' % len(FAILS))
    sys.exit(1)
print('verdict=PASS')
