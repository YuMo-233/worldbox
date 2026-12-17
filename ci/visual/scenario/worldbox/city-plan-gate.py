#!/usr/bin/env python3
"""Item 372 P3 判据：新路网城市铺满 + 两张图结构合格。"""
import json
import os
import re
import sys

OUT = os.environ.get('VB_OUT_DIR', 'build/cloud-city-plan')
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

g = report.get('growth_final') or {}
print('growth_final: %s' % json.dumps(g, ensure_ascii=False))
check(g.get('total', 0) > 0 and g.get('placed') == g.get('total'),
      '建城铺满：已铺 %s/%s' % (g.get('placed'), g.get('total')))
check(g.get('road', 0) >= 0.99, '路网显示率 %.3f ≥ 0.99' % g.get('road', 0))
check(g.get('wall', 0) >= 0.99, '城墙显示率 %.3f ≥ 0.99' % g.get('wall', 0))
check(g.get('house', 0) >= 0.99, '房屋显示率 %.3f ≥ 0.99' % g.get('house', 0))
check(g.get('target_road', 0) > 0, '规划路网格数 目标道路=%s > 0' % g.get('target_road'))

info = report.get('build_info_line') or ''
print('build_info: %s' % info)
mh = re.search(r'房 (\d+)/(\d+) 栋', info)
mb = re.search(r'方块 (\d+)', info)
check(bool(mh) and int(mh.group(1)) >= 8,
      '临街房已盖 %s 栋 ≥ 8' % (mh.group(1) if mh else '?'))
check(bool(mb) and int(mb.group(1)) >= 500,
      '规划方块 %s ≥ 500' % (mb.group(1) if mb else '?'))

shots = {s.get('file'): s for s in report.get('shots', [])}
expect = [('city-plan-overview.png', 0.50, 60.0, 150000),
          ('city-plan-street.png', 0.40, 35.0, 100000)]
for name, min_nonblack, min_lum, min_bytes in expect:
    s = shots.get(name) or {}
    print('shot %s: %s' % (name, json.dumps(s, ensure_ascii=False)))
    check(s.get('bytes', 0) >= min_bytes, '%s 字节 %s ≥ %d' % (name, s.get('bytes'), min_bytes))
    check(s.get('non_black', 0) >= min_nonblack, '%s 非黑比例 %s ≥ %.2f' % (name, s.get('non_black'), min_nonblack))
    check(s.get('mean_lum', 0) >= min_lum, '%s 平均亮度 %s ≥ %.0f' % (name, s.get('mean_lum'), min_lum))
    check(s.get('color_buckets', 0) >= 24, '%s 色彩桶 %s ≥ 24' % (name, s.get('color_buckets')))

print('----')
print('city-plan 判据：%d 条失败' % len(FAILS))
sys.exit(1 if FAILS else 0)
