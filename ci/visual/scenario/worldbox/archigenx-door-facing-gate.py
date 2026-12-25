#!/usr/bin/env python3
"""Item 540 判据：tier1/tier4 两城铺满 + 各一张门口朝路近景非空帧。
门口是否真的朝路、画面是否一眼能分辨，由人看图定夺；判据只保证
两城铺满、首栋房拿到、近景图不是空帧/黑帧。"""
import json
import os
import sys

OUT = os.environ.get('VB_OUT_DIR', 'build/cloud-archigenx-door')
SHOT_DIR = os.path.join(OUT, 'shots')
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

VALID_FACING = {'north', 'south', 'east', 'west'}
cities = {c.get('tag'): c for c in report.get('cities', [])}
for tag in ('tier1', 'tier4'):
    c = cities.get(tag) or {}
    g = c.get('growth_final') or {}
    print('%s growth_final: %s' % (tag, json.dumps(g, ensure_ascii=False)))
    check(g.get('total', 0) > 0 and g.get('placed') == g.get('total'),
          '%s 建城铺满：已铺 %s/%s' % (tag, g.get('placed'), g.get('total')))
    check(g.get('road', 0) >= 0.99, '%s 路网显示率 %.3f ≥ 0.99' % (tag, g.get('road', 0)))
    check(g.get('house', 0) >= 0.99, '%s 房屋显示率 %.3f ≥ 0.99' % (tag, g.get('house', 0)))
    fh = c.get('first_house') or {}
    print('%s first_house: %s' % (tag, json.dumps(fh, ensure_ascii=False)))
    check(fh.get('facing', '').lower() in VALID_FACING,
          '%s 首栋房门朝可读：%s' % (tag, fh.get('facing')))

by_file = {s.get('file'): s for s in report.get('shots', [])}
for tag in ('tier1', 'tier4'):
    name = 'archigenx-door-facing-%s.png' % tag
    s = by_file.get(name) or {}
    print('shot %s: %s' % (name, json.dumps(s, ensure_ascii=False)))
    check(name in by_file, '%s 有门口朝路近景图 %s' % (tag, name))
    check(s.get('bytes', 0) >= 30000, '%s 近景字节 %s ≥ 30000（非空帧）' % (tag, s.get('bytes')))
    check(s.get('non_black', 0) >= 0.35, '%s 近景非黑比例 %s ≥ 0.35' % (tag, s.get('non_black')))
    check(s.get('mean_lum', 0) >= 30, '%s 近景平均亮度 %s ≥ 30' % (tag, s.get('mean_lum')))

print('----')
print('archigenx-door-facing 判据：%d 条失败' % len(FAILS))
sys.exit(1 if FAILS else 0)