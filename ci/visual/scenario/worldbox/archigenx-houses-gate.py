#!/usr/bin/env python3
"""Item 448 判据：复用 worldbox/city-plan 场景拍 ArchiGenX 房屋视觉证据。

场景产出 tier1（人口 40，模板 timber）与 tier4（人口 900，模板 azalea）两城，
每城一张高台俯瞰（远景城区）+ 一张主街近景（临街房屋）。本门禁判据：

1. 两城铺设判据不放宽：道路/围墙/房屋显示率均 ≥ 0.99，已铺 == 规划总数；
2. 图全部存在且非黑比例/平均亮度/色彩桶达到 city-plan 原判据：俯瞰×2、街道×2、远景×1，
   以及每城三个房屋近景候选（house / house-high / house-top），每城至少一张达标；
   阈值不放宽，其余候选只记录读数；
3. ArchiGenX 真跑证据：client.log 中 [archigenx] 模板行 ≥ 10 条、无一条
   「生成出 0 块 / 生成失败 / blueprint 失败」，模板至少覆盖 timber 与 azalea，
   且不同房屋的种子数 ≥ 8（同档每栋不同）。

失败项写进 $VB_OUT_DIR/gate-archigenx.txt，退出码非 0 即红。
"""
import json
import os
import re
import sys

OUT = os.environ.get('VB_OUT_DIR', 'build/cloud-city-plan')
SHOT_DIR = os.environ.get('VB_SHOT_DIR', os.path.join(OUT, 'shots'))
LOG_PATH = os.environ.get('VB_RUN_LOG', os.path.join(OUT, 'client.log'))

GEN_OK = re.compile(r'\[archigenx\] seed=(-?\d+) facadeWidth=(\d+) 模板=(\w+) → (\d+) 块')
FAIL_PAT = re.compile(r'\[archigenx\].*(生成出 0 块|生成失败|失败)')

FAILS = []


def check(ok, text):
    print(('PASS ' if ok else 'FAIL ') + text, flush=True)
    if not ok:
        FAILS.append(text)


def main():
    path = os.path.join(SHOT_DIR, 'readings.json')
    if not os.path.exists(path):
        path = os.path.join(OUT, 'readings.json')
    if not os.path.exists(path):
        print('FAIL 找不到 readings.json：%s' % path)
        return 1
    report = json.load(open(path, encoding='utf-8'))
    print('readings: %s' % path)

    cities = {c.get('tag'): c for c in report.get('cities', [])}
    for tag in ('tier1', 'tier4'):
        c = cities.get(tag) or {}
        g = c.get('growth_final') or {}
        print('%s growth_final: %s' % (tag, json.dumps(g, ensure_ascii=False)))
        check(g.get('total', 0) > 0 and g.get('placed') == g.get('total'),
              '%s 建城铺满：已铺 %s/%s' % (tag, g.get('placed'), g.get('total')))
        for key, label in (('road', '路网'), ("wall", '围墙'), ("house", '房屋')):
            check(g.get(key, 0) >= 0.99, '%s %s显示率 %.3f ≥ 0.99' % (tag, label, g.get(key, 0)))
        info = c.get('build_info_line') or ''
        print('%s build_info: %s' % (tag, info))
        mh = re.search(r'房 (\d+)/(\d+) 栋', info)
        mb = re.search(r'方块 (\d+)', info)
        houses = int(mh.group(1)) if mh else 0
        blocks = int(mb.group(1)) if mb else 0
        check(houses >= (3 if tag == 'tier1' else 8),
              '%s 临街房已盖 %d 栋 ≥ %d' % (tag, houses, 3 if tag == 'tier1' else 8))
        check(blocks >= (200 if tag == 'tier1' else 500),
              '%s 规划方块 %d ≥ %d' % (tag, blocks, 200 if tag == 'tier1' else 500))
        fh = c.get('first_house') or {}
        check(bool(fh), '%s build info 能解析出首栋房（近景机位来源）' % tag)
        if fh:
            print('%s first_house: %s' % (tag, json.dumps(fh, ensure_ascii=False)))

    shots = {s.get('file'): s for s in report.get('shots', [])}
    expect = [
        ('city-plan-tier1-overview.png', 0.50, 55.0, 30000),
        ('city-plan-tier1-street.png', 0.35, 30.0, 60000),
        ('city-plan-tier4-overview.png', 0.50, 55.0, 30000),
        ('city-plan-tier4-street.png', 0.35, 30.0, 60000),
        ('city-plan-tier4-distant.png', 0.35, 30.0, 60000),
    ]
    for name, min_nonblack, min_lum, min_bytes in expect:
        s = shots.get(name) or {}
        print('shot %s: %s' % (name, json.dumps(s, ensure_ascii=False)))
        check('error' not in s, '%s 拍图成功（无 error）' % name)
        check(s.get('bytes', 0) >= min_bytes, '%s 字节 %s ≥ %d' % (name, s.get('bytes'), min_bytes))
        check(s.get('non_black', 0) >= min_nonblack,
              '%s 非黑比例 %s ≥ %.2f' % (name, s.get('non_black'), min_nonblack))
        check(s.get('mean_lum', 0) >= min_lum,
              '%s 平均亮度 %s ≥ %.0f' % (name, s.get('mean_lum'), min_lum))
        check(s.get('color_buckets', 0) >= 24, '%s 色彩桶 %s ≥ 24' % (name, s.get('color_buckets')))

    # 房屋近景每城三个候选（低位斜视 / 高位斜视 / 正上方俯拍）：
    # 判据不放宽——必须有一张同时满足 字节≥60000、非黑≥0.35、亮度≥30、色彩桶≥24；
    # 其余候选只记录读数并说明哪张没达标（村民、树冠遮挡属构图问题，不因不合构图放宽阈值）。
    for tag in ('tier1', 'tier4'):
        cands = [('city-plan-%s-house%s.png' % (tag, sfx), sfx or '-low')
                 for sfx in ('', '-high', '-top')]
        best = None
        for name, label in cands:
            s = shots.get(name) or {}
            print('candidate %s (%s): %s' % (name, label, json.dumps(s, ensure_ascii=False)))
            if 'error' in s:
                continue
            good = (s.get('bytes', 0) >= 60000 and s.get('non_black', 0) >= 0.35
                    and s.get('mean_lum', 0) >= 30.0 and s.get('color_buckets', 0) >= 24)
            if good and (best is None or s.get('mean_lum', 0) > best[1].get('mean_lum', 0)):
                best = (name, s)
        if best:
            s = best[1]
            print('shot %s: %s' % (best[0], json.dumps(s, ensure_ascii=False)))
            check('error' not in s, '%s 拍图成功（无 error）' % best[0])
            check(s.get('bytes', 0) >= 60000, '%s 字节 %s ≥ 60000' % (best[0], s.get('bytes')))
            check(s.get('non_black', 0) >= 0.35, '%s 非黑比例 %s ≥ 0.35' % (best[0], s.get('non_black')))
            check(s.get('mean_lum', 0) >= 30.0, '%s 平均亮度 %s ≥ 30' % (best[0], s.get('mean_lum')))
            check(s.get('color_buckets', 0) >= 24, '%s 色彩桶 %s ≥ 24' % (best[0], s.get('color_buckets')))
        else:
            check(False, '%s 三个房屋近景候选无一达标（字节≥60000 / 非黑≥0.35 / 亮度≥30 / 色彩桶≥24）' % tag)

    # ArchiGenX 生成证据（直接读云端 client.log，场景与拍图同进程、同目录）
    if not os.path.exists(LOG_PATH):
        check(False, '找不到客户端日志：%s' % LOG_PATH)
    else:
        blob = open(LOG_PATH, 'rb').read().decode('utf-8', 'replace')
        lines = blob.splitlines()
        gens = [GEN_OK.search(ln.strip()) for ln in lines]
        gens = [m for m in gens if m]
        templates = {}
        seeds = set()
        for m in gens:
            templates[m.group(3)] = templates.get(m.group(3), 0) + 1
            seeds.add(m.group(1))
        print('[archigenx] 生成行：%d 条，模板分布 %s，不同种子 %d'
              % (len(gens), json.dumps(templates, ensure_ascii=False), len(seeds)))
        check(len(gens) >= 10, '[archigenx] 生成行 %d ≥ 10' % len(gens))
        bad = [ln.strip() for ln in lines if FAIL_PAT.search(ln)]
        check(not bad, '无生成失败行（0 条）' if not bad else '存在失败行：%s' % bad[:3])
        check(templates.get('timber', 0) > 0, '模板 timber 出现 %d 次（tier1 木棚）' % templates.get('timber', 0))
        check(templates.get('azalea', 0) > 0, '模板 azalea 出现 %d 次（tier4 花簇）' % templates.get('azalea', 0))
        check(len(seeds) >= 8, '不同房屋种子 %d ≥ 8（每栋不同）' % len(seeds))
        with open(os.path.join(OUT, 'archigenx-lines.txt'), 'w', encoding='utf-8') as handle:
            for ln in lines:
                if '[archigenx]' in ln:
                    handle.write(ln + '\n')

    print('----')
    summary = 'Item 448 ArchiGenX 房屋视觉判据：%d 条失败' % len(FAILS)
    print(summary)
    try:
        with open(os.path.join(OUT, 'gate-archigenx.txt'), 'w', encoding='utf-8') as handle:
            handle.write(summary + '\n' + '\n'.join('FAIL ' + f for f in FAILS) + '\n')
    except OSError:
        pass
    return 1 if FAILS else 0


if __name__ == '__main__':
    sys.exit(main())
