#!/usr/bin/env python3
"""Item 372 判据：tier1/tier4 两城铺满 + 四张图结构合格 + 像素可证 tier4 更大、城墙非方框。"""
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

cities = {c.get('tag'): c for c in report.get('cities', [])}
for tag in ('tier1', 'tier4'):
    c = cities.get(tag) or {}
    g = c.get('growth_final') or {}
    print('%s growth_final: %s' % (tag, json.dumps(g, ensure_ascii=False)))
    check(g.get('total', 0) > 0 and g.get('placed') == g.get('total'),
          '%s 建城铺满：已铺 %s/%s' % (tag, g.get('placed'), g.get('total')))
    check(g.get('road', 0) >= 0.99, '%s 路网显示率 %.3f ≥ 0.99' % (tag, g.get('road', 0)))
    check(g.get('wall', 0) >= 0.99, '%s 城墙显示率 %.3f ≥ 0.99' % (tag, g.get('wall', 0)))
    check(g.get('house', 0) >= 0.99, '%s 房屋显示率 %.3f ≥ 0.99' % (tag, g.get('house', 0)))
    check(g.get('target_road', 0) > 0, '%s 规划路网格数 目标道路=%s > 0' % (tag, g.get('target_road')))
    info = c.get('build_info_line') or ''
    print('%s build_info: %s' % (tag, info))
    mh = re.search(r'房 (\d+)/(\d+) 栋', info)
    mb = re.search(r'方块 (\d+)', info)
    houses = int(mh.group(1)) if mh else 0
    blocks = int(mb.group(1)) if mb else 0
    min_houses = 3 if tag == 'tier1' else 8
    min_blocks = 200 if tag == 'tier1' else 500
    check(houses >= min_houses, '%s 临街房已盖 %d 栋 ≥ %d' % (tag, houses, min_houses))
    check(blocks >= min_blocks, '%s 规划方块 %d ≥ %d' % (tag, blocks, min_blocks))

shots = {s.get('file'): s for s in report.get('shots', [])}
# Byte count is only a safety net for "black frame / blank frame" (the real criteria are non-black ratio, brightness, color buckets and shape comparison);
# Software rendering compresses large areas of the same color very tightly, so the threshold is set low.
# 字节下限只当「空帧/纯色帧」兜底：软件渲染把大片同色压得极狠，黑帧只有几百字节。
# 一档图（俯瞰）本身色块少、压缩后 3~4 万字节是正常的，真判据仍是非黑比例、亮度、色彩桶与像素面积对照。
expect = [
    ('city-plan-tier1-overview.png', 0.50, 55.0, 30000),
    ('city-plan-tier1-street.png', 0.35, 30.0, 60000),
    ('city-plan-tier4-overview.png', 0.50, 55.0, 30000),
    ('city-plan-tier4-street.png', 0.35, 30.0, 60000),
]
for name, min_nonblack, min_lum, min_bytes in expect:
    s = shots.get(name) or {}
    print('shot %s: %s' % (name, json.dumps(s, ensure_ascii=False)))
    check(s.get('bytes', 0) >= min_bytes, '%s 字节 %s ≥ %d' % (name, s.get('bytes'), min_bytes))
    check(s.get('non_black', 0) >= min_nonblack,
          '%s 非黑比例 %s ≥ %.2f' % (name, s.get('non_black'), min_nonblack))
    check(s.get('mean_lum', 0) >= min_lum,
          '%s 平均亮度 %s ≥ %.0f' % (name, s.get('mean_lum'), min_lum))
    check(s.get('color_buckets', 0) >= 24, '%s 色彩桶 %s ≥ 24' % (name, s.get('color_buckets')))

# 像素级对照：同机位同比例尺下 tier4 城必须明显比 tier1 大，且城墙轮廓不是方框
s1 = (shots.get('city-plan-tier1-overview.png') or {}).get('shape') or {}
s4 = (shots.get('city-plan-tier4-overview.png') or {}).get('shape') or {}
print('shape tier1: %s' % json.dumps(s1, ensure_ascii=False))
print('shape tier4: %s' % json.dumps(s4, ensure_ascii=False))
b1 = s1.get('built', 0)
b4 = s4.get('built', 0)
check(b1 > 0 and b4 > 0, '两城俯瞰都能认出人工方块像素（tier1=%d tier4=%d）' % (b1, b4))
check(b4 >= 2.0 * max(1, b1), 'tier4 城像素面积 %d ≥ 2.0×tier1 的 %d' % (b4, b1))
w1 = (s1.get('bbox') or [0, 0, 0, 0])[2]
w4 = (s4.get('bbox') or [0, 0, 0, 0])[2]
check(w4 >= 2.0 * max(1, w1), 'tier4 城包围盒宽 %d px ≥ 2.0×tier1 的 %d px' % (w4, w1))
check(0.0 < s4.get('fill', 1.0) <= 0.80,
      'tier4 城轮廓填满率 %.3f ≤ 0.80（方框应接近 1）' % s4.get('fill', 1.0))
check(s4.get('center_density', 0) >= 0.50,
      'tier4 城中心占用 %.3f ≥ 0.50' % s4.get('center_density', 0))
check(s4.get('corner_mean', 1.0) <= 0.6 * max(1e-6, s4.get('center_density', 0)),
      'tier4 城四角占用 %.3f ≤ 0.6×中心 %.3f（非方框）'
      % (s4.get('corner_mean', 1.0), s4.get('center_density', 0)))

print('----')
print('city-plan 判据：%d 条失败' % len(FAILS))
sys.exit(1 if FAILS else 0)
