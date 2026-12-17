#!/usr/bin/env python3
# -*- coding: utf-8 -*-
# Item 373 Phase 3 门禁：战略图层 + 急报先机的客户端读侧。
#
# 读数来自云端场景 ci/visual/scenario/worldbox/item373-strategic.sh 写出的
# item373-strategic-readings.txt：DATA 键=值 + 原始 [map-layer] point 逐点行。
# 判据：
#  1. [map-layer] mode=strategic points=N 的 N >= 3（战略点名册真出得来）；
#  2. 每条 point 行的名字非空、价值是数字（不是空壳 / 占位）；
#  3. 静态：语言表 worldbox.log.strategic_alert 与 worldbox.layer.strategic 双份都在，
#     MapLayerMode 有 STRATEGIC 档，ViewCommands 接了 strategic 子命令。
import argparse
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
Q = chr(34)

POINT_RE = re.compile(r'^\[map-layer\] point id=(?P<id>\d+) kind=(?P<kind>\S+) name=(?P<name>\S+) x=(?P<x>-?\d+) z=(?P<z>-?\d+) value=(?P<value>-?\d+)')


def read_data(path):
    data = {}
    if not path.exists():
        return data
    for line in path.read_text(encoding='utf-8-sig', errors='replace').splitlines():
        if line.startswith('DATA ') and '=' in line:
            k, v = line[5:].split('=', 1)
            data[k.strip()] = v.strip()
    return data


def read_points(path):
    points = []
    if not path.exists():
        return points
    for line in path.read_text(encoding='utf-8-sig', errors='replace').splitlines():
        m = POINT_RE.match(line.strip())
        if m:
            points.append(m.groupdict())
    return points


def check_static(fail):
    # 语言键双份都在 + 客户端接线
    for lang in ('zh_cn', 'en_us'):
        p = ROOT / 'src' / 'main' / 'resources' / 'assets' / 'worldbox' / 'lang' / (lang + '.json')
        text = p.read_text(encoding='utf-8', errors='replace')
        for key in ('worldbox.log.strategic_alert', 'worldbox.layer.strategic'):
            if Q + key + Q not in text:
                fail(lang + ' 语言表缺 ' + key)
    jdir = ROOT / 'src' / 'main' / 'java' / 'com' / 'yumo233' / 'worldbox' / 'client'
    mode = (jdir / 'ui' / 'MapLayerMode.java').read_text(encoding='utf-8', errors='replace')
    if 'STRATEGIC' not in mode:
        fail('MapLayerMode 没有 STRATEGIC 档')
    vc = (jdir / 'ViewCommands.java').read_text(encoding='utf-8', errors='replace')
    if Q + 'strategic' + Q not in vc:
        fail('ViewCommands 没接 maplayer strategic 子命令')


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--readings', default=str(ROOT / 'build' / 'item373-strategic-readings.txt'))
    args = ap.parse_args()
    path = pathlib.Path(args.readings)
    fails = []

    def fail(msg):
        fails.append(msg)
        print('FAIL ' + msg)

    if not path.exists():
        fail('读数文件不存在：' + str(path))
        print('verdict=FAIL')
        return 1

    data = read_data(path)
    points = read_points(path)

    n = int(data.get('strategic_points', '0') or 0)
    if n < 3:
        fail('战略点数不足：points=' + repr(data.get('strategic_points')) + '（要 >=3）')
    if len(points) < 3:
        fail('逐点行数不足：' + str(len(points)) + ' 条（要 >=3）')
    for p in points:
        if not p['name'] or p['name'] in ('?', 'null'):
            fail('point id=' + p['id'] + ' 名字是空壳')
        try:
            int(p['value'])
        except ValueError:
            fail('point id=' + p['id'] + ' 价值不是数字：' + repr(p['value']))

    check_static(fail)

    print('points=' + str(n) + ' 逐点行=' + str(len(points)))
    for p in points:
        print('  point id=' + p['id'] + ' kind=' + p['kind'] + ' name=' + p['name'] + ' value=' + p['value'])
    if fails:
        print('verdict=FAIL')
        return 1
    print('verdict=PASS')
    return 0


if __name__ == '__main__':
    sys.exit(main())
