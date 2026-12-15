#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Item 308 判据：色盲辅助线型（不靠色相，只靠线型分辨相邻疆域）。

五组判据、两路读数：
  1. 图案存在且是「亮度」图案：同机位开/关两张差分圈出的像素里，灰度上同时有近白与近黑
     （>=200 / <=100 各占 15%），且关掉那张在同一片像素上几乎没有这种高对比像素；并且
     边界两侧的两块相邻疆域，各自的图案签名必须不同（两边画同一种图案时签名距离≈0，判红）。
  2. 同联盟同线型 / 不同联盟线型不同 / 独立王国 = 双线（读 `[colorblind]` 探针）；入盟成员的
     线型只许 {solid, dashed, dotted}，double 只归独立王国；至少两个入盟联盟、至少一个联盟
     有两名成员，否则「同联盟同线型 / 异联盟异线型」无从判起。
  3. 图例每行都带线型字段、有名字、预览块真的画了（读 `[map-layer] legend*`），
     且与探针里该联盟的线型逐字一致（图例和地图不许各说各话）；每个预期联盟都必须有一行
     图例，缺行、重复行都拒绝。
  4. 关掉后线型回到「无」：存在一条 enabled=off 探针全 line=none，且它之后的图例批
     全部 line=none（切换之前的旧图例行不算数）。
  5. 三种色盲模拟（protan / deutan / tritan）+ 全色盲（灰度）下，图案判据 1 仍然成立。

阈值写死在本文件，调用方一个字不改、不放宽。

用法：
  python3 tools/item308_colorblind.py --shots DIR --log FILE [--json OUT]
  python3 tools/item308_colorblind.py --selftest        # 合成数据自测：只改色相不加纹理、
                                                       # 两边画同一种图案等判红对照
"""
import argparse
import json
import os
import re
import sys

MIN_PATTERN_PX = 300          # 一对疆域边界上至少要有的图案像素
EXTREME_FRACTION = 0.15       # 近白 / 近黑各至少占图案像素的比例
OFF_RATIO = 1.5               # 开时的极端像素至少是关时的这么多倍（证明图案来自辅助线型）
DIFF_TAU = 12                 # 开 / 关差分的灰度阈值
BRIGHT_MIN = 200              # 「近白」的灰度下限
DARK_MAX = 60                 # 「近黑」的灰度上限（60 以下才算，普通中灰不算）
SIDE_DIFF_MIN = 0.25          # 边界两侧图案签名的距离下限：两边同图案时距离≈0，必须判红
SIDE_MIN_PX = 60              # 每一侧至少要有这么多图案像素，否则「两侧比较」无从谈起
ALLOWED_ALLIED_STYLES = {'solid', 'dashed', 'dotted'}   # 入盟成员允许的线型；double 只归独立王国

# 标准色盲模拟矩阵（Viénot / Machado 常用近似）。
SIM_MATRICES = {
    'protan': [[0.567, 0.433, 0.000], [0.558, 0.442, 0.000], [0.000, 0.242, 0.758]],
    'deutan': [[0.625, 0.375, 0.000], [0.700, 0.300, 0.000], [0.000, 0.300, 0.700]],
    'tritan': [[0.950, 0.050, 0.000], [0.000, 0.433, 0.567], [0.000, 0.475, 0.525]],
}

PAIRS = [
    ('north', '01-north-aid-on.png', '02-north-aid-off.png'),
    ('south', '03-south-aid-on.png', '04-south-aid-off.png'),
]


def _np():
    import numpy as np
    return np


def load_rgb(path):
    from PIL import Image
    with Image.open(path) as image:
        return _np().asarray(image.convert('RGB'), dtype=_np().float32)


def gray(rgb):
    return 0.299 * rgb[:, :, 0] + 0.587 * rgb[:, :, 1] + 0.114 * rgb[:, :, 2]


def simulate(rgb, kind):
    np = _np()
    if kind == 'achromat':
        return np.repeat(gray(rgb)[:, :, None], 3, axis=2)
    matrix = np.array(SIM_MATRICES[kind], dtype=np.float32)
    return np.clip(rgb.reshape(-1, 3) @ matrix.T, 0, 255).reshape(rgb.shape)


def pattern_reading(on_rgb, off_rgb):
    """一片像素上「线型图案」的读数：图案像素数、其中近白 / 近黑各多少、关时同位置各多少。"""
    np = _np()
    gl_on, gl_off = gray(on_rgb), gray(off_rgb)
    mask = np.abs(gl_on - gl_off) > DIFF_TAU
    count = int(mask.sum())
    if count == 0:
        return {'patternPx': 0, 'bright': 0, 'dark': 0, 'brightOff': 0, 'darkOff': 0,
                'brightFrac': 0.0, 'darkFrac': 0.0}
    values, off_values = gl_on[mask], gl_off[mask]
    bright = int((values >= BRIGHT_MIN).sum())
    dark = int((values <= DARK_MAX).sum())
    bright_off = int((off_values >= BRIGHT_MIN).sum())
    dark_off = int((off_values <= DARK_MAX).sum())
    return {'patternPx': count, 'bright': bright, 'dark': dark,
            'brightOff': bright_off, 'darkOff': dark_off,
            'brightFrac': bright / count, 'darkFrac': dark / count}


def pattern_ok(reading):
    """图案判据：够多像素、灰度上近白近黑都显著、且关时几乎没有。"""
    count = reading['patternPx']
    if count < MIN_PATTERN_PX:
        return False, '图案像素 %d < %d' % (count, MIN_PATTERN_PX)
    if reading['brightFrac'] < EXTREME_FRACTION:
        return False, '近白只占 %.0f%%（要 >= %.0f%%）' % (reading['brightFrac'] * 100, EXTREME_FRACTION * 100)
    if reading['darkFrac'] < EXTREME_FRACTION:
        return False, '近黑只占 %.0f%%（要 >= %.0f%%）' % (reading['darkFrac'] * 100, EXTREME_FRACTION * 100)
    on_extreme = reading['bright'] + reading['dark']
    off_extreme = reading['brightOff'] + reading['darkOff']
    if on_extreme < OFF_RATIO * max(1, off_extreme):
        return False, '开时极端像素 %d 不到关时 %d 的 %.0f 倍' % (on_extreme, off_extreme, OFF_RATIO)
    return True, '图案 %d px，近白 %d / 近黑 %d，关时极端 %d' % (
        count, reading['bright'], reading['dark'], off_extreme)


def _components(mask):
    """布尔掩膜的连通块个数（8 邻域）。图案越碎（虚线 / 点线）连通块越多。"""
    np = _np()
    height, width = mask.shape
    seen = np.zeros((height, width), dtype=bool)
    count = 0
    for y in range(height):
        for x in range(width):
            if mask[y, x] and not seen[y, x]:
                count += 1
                stack = [(y, x)]
                seen[y, x] = True
                while stack:
                    cy, cx = stack.pop()
                    for dy in (-1, 0, 1):
                        for dx in (-1, 0, 1):
                            ny, nx = cy + dy, cx + dx
                            if 0 <= ny < height and 0 <= nx < width and mask[ny, nx] and not seen[ny, nx]:
                                seen[ny, nx] = True
                                stack.append((ny, nx))
    return count


def _split_1d(coords):
    """一维 2-means：把坐标分成两组（左 / 右，或上 / 下）。

    两块相邻疆域各占一侧，图案带垂直于分界线；只用一个轴做一维聚类，
    不让另一个轴的坐标把分组带偏。
    """
    np = _np()
    x = coords.astype(np.float64)
    center0, center1 = float(x.min()), float(x.max())
    labels = np.zeros(len(x), dtype=int)
    for _ in range(30):
        labels = (np.abs(x - center1) < np.abs(x - center0)).astype(int)
        if labels.sum() == 0 or labels.sum() == len(labels):
            break
        new0 = float(x[labels == 0].mean())
        new1 = float(x[labels == 1].mean())
        if abs(new0 - center0) < 1e-6 and abs(new1 - center1) < 1e-6:
            break
        center0, center1 = new0, new1
    return labels


def _side_signature(gl_on, ys, xs, selected):
    """一侧的图案签名：近白 / 近黑占比 + 图案碎片度（连通块个数）。"""
    np = _np()
    count = int(selected.sum())
    if count == 0:
        return {'px': 0, 'brightFrac': 0.0, 'darkFrac': 0.0, 'components': 0, 'frag': 0.0}
    values = gl_on[ys[selected], xs[selected]]
    bright_frac = int((values >= BRIGHT_MIN).sum()) / count
    dark_frac = int((values <= DARK_MAX).sum()) / count
    side_mask = np.zeros(gl_on.shape, dtype=bool)
    side_mask[ys[selected], xs[selected]] = True
    components = _components(side_mask)
    return {'px': count, 'brightFrac': bright_frac, 'darkFrac': dark_frac,
            'components': components, 'frag': components / max(1.0, count / 40.0)}


def side_pair_check(on_rgb, off_rgb):
    """同一条边界两侧，两块相邻疆域的图案签名必须不同（总量够多还不够）。

    只数「相邻疆域图案总量」的话，两边画同一种图案总量也够多、照样能过。这里把差分像素
    分成两组，各算签名（近白占比 / 近黑占比 / 碎片度），两组签名距离必须 >= SIDE_DIFF_MIN；
    两边画同一种图案时签名几乎相同，必然判红。

    分界方向未知（可能横可能竖），横 / 纵两个轴各做一次一维分组，
    取签名距离最大的那次：两侧同图案时任何分组距离都≈0，照样判红。
    """
    np = _np()
    gl_on, gl_off = gray(on_rgb), gray(off_rgb)
    mask = np.abs(gl_on - gl_off) > DIFF_TAU
    ys, xs = np.nonzero(mask)
    best = None
    for axis_name, coords in (('横向', xs), ('纵向', ys)):
        labels = _split_1d(coords)
        left = _side_signature(gl_on, ys, xs, labels == 0)
        right = _side_signature(gl_on, ys, xs, labels == 1)
        if min(left['px'], right['px']) < SIDE_MIN_PX:
            continue
        distance = (abs(left['brightFrac'] - right['brightFrac'])
                    + abs(left['darkFrac'] - right['darkFrac'])
                    + abs(left['frag'] - right['frag']))
        if best is None or distance > best[0]:
            best = (distance, axis_name, left, right)
    if best is None:
        return False, '两侧图案像素都不足（每侧至少 %d）' % SIDE_MIN_PX
    distance, axis_name, left, right = best
    detail = ('%s分组：第一侧 %d px（近白 %.0f%% / 近黑 %.0f%% / %d 段），'
              '第二侧 %d px（近白 %.0f%% / 近黑 %.0f%% / %d 段），签名距离 %.2f' % (
        axis_name, left['px'], left['brightFrac'] * 100, left['darkFrac'] * 100, left['components'],
        right['px'], right['brightFrac'] * 100, right['darkFrac'] * 100, right['components'], distance))
    if distance < SIDE_DIFF_MIN:
        return False, detail + ' < %.2f（两侧画了同一种图案）' % SIDE_DIFF_MIN
    return True, detail + ' >= %.2f（两侧线型可分辨）' % SIDE_DIFF_MIN


# ------------------------------------------------------------------ 日志读数

PROBE_RE = re.compile(r'\[colorblind\]\s+enabled=(on|off)(.*)$')
PROBE_ITEM_RE = re.compile(r'polity=(-?\d+)\s+alliance=(-?\d+)\s+line=(\w+)\s+label=([^,]*)')
RE_ROSTER_RE = re.compile(r'\[map-layer\] legend name=(.*?) id=(-?\d+)')
RE_LEGEND_LINE_RE = re.compile(
    r'\[map-layer\] legend-line name=(.*?) line=(\w+) lineLabel=([^\s]*) preview=(yes|no)')


def read_log(path):
    if not os.path.isfile(path):
        return None
    data = open(path, 'rb').read()
    for encoding in ('utf-8', 'gbk'):
        try:
            return data.decode(encoding)
        except UnicodeDecodeError:
            continue
    return data.decode('utf-8', 'replace')


def parse_probes(text):
    """按日志顺序返回 [(enabled, {polity: {alliance, line, label}}, 原始行, 行号)]。"""
    probes = []
    for index, line in enumerate(text.splitlines()):
        match = PROBE_RE.search(line)
        if not match:
            continue
        items = {}
        for item in PROBE_ITEM_RE.finditer(match.group(2)):
            items[int(item.group(1))] = {
                'alliance': int(item.group(2)),
                'line': item.group(3),
                'label': item.group(4).strip(),
            }
        probes.append((match.group(1), items, line.strip(), index))
    return probes


def parse_legend(text):
    """返回 (名册行, 线型行)：各自按日志顺序，行号跟着走（判据 4 要用位置）。"""
    rosters, lines = [], []
    for index, raw in enumerate(text.splitlines()):
        roster = RE_ROSTER_RE.search(raw)
        if roster:
            rosters.append({'name': roster.group(1).strip(), 'id': int(roster.group(2)),
                            'pos': index})
            continue
        line = RE_LEGEND_LINE_RE.search(raw)
        if line:
            lines.append({'name': line.group(1).strip(), 'line': line.group(2),
                          'lineLabel': line.group(3).strip(), 'preview': line.group(4),
                          'pos': index})
    return rosters, lines


class Report(object):
    def __init__(self):
        self.lines = []
        self.ok = True

    def check(self, number, title, passing, reading):
        if not passing:
            self.ok = False
        self.lines.append('%s %s %s — %s' % ('PASS' if passing else 'FAIL', number, title, reading))
        return passing

    def note(self, text):
        self.lines.append('     ' + text)


def run_checks(shots, log_text, with_images=True):
    report = Report()
    texts = log_text if log_text is not None else ''
    probes = parse_probes(texts)
    rosters, legend_lines = parse_legend(texts)

    on_probes = [p for p in probes if p[0] == 'on']
    off_probes = [p for p in probes if p[0] == 'off']

    # ---------------- 判据 1 + 5：像素图案（灰度 / 三种色盲模拟）
    reports = {}
    if not with_images:
        pass
    elif shots is None:
        report.check('1', '相邻疆域灰度上仍有图案差异', False, '没有截图目录（缺读数不算通过）')
        report.check('5', '三种色盲模拟下仍可分辨', False, '没有截图目录')
        return report
    for label, on_name, off_name in (PAIRS if with_images else []):
        on_path, off_path = os.path.join(shots, on_name), os.path.join(shots, off_name)
        if not (os.path.isfile(on_path) and os.path.isfile(off_path)):
            report.check('1', '[%s] 灰度图案' % label, False, '缺 %s / %s' % (on_name, off_name))
            report.check('5', '[%s] 色盲模拟图案' % label, False, '缺图')
            continue
        on_rgb, off_rgb = load_rgb(on_path), load_rgb(off_path)
        if on_rgb.shape != off_rgb.shape:
            report.check('1', '[%s] 灰度图案' % label, False,
                         '两帧尺寸不同 %s vs %s（同机位没拍成）' % (on_rgb.shape[:2], off_rgb.shape[:2]))
            report.check('5', '[%s] 色盲模拟图案' % label, False, '尺寸不一致')
            continue
        reading = pattern_reading(on_rgb, off_rgb)
        passing, detail = pattern_ok(reading)
        # 两侧图案签名必须不同：两边画同一种图案时总量够多也没用，必须判红。
        side_pass, side_detail = side_pair_check(on_rgb, off_rgb)
        reports[label] = reading
        report.check('1', '[%s] 相邻疆域灰度上仍有图案差异' % label,
                     passing and side_pass, detail + '；两侧比较：' + side_detail)
        for kind in ('protan', 'deutan', 'tritan', 'achromat'):
            sim_reading = pattern_reading(simulate(on_rgb, kind), simulate(off_rgb, kind))
            sim_pass, sim_detail = pattern_ok(sim_reading)
            report.check('5', '[%s] %s 下仍可分辨' % (label, kind), sim_pass, sim_detail)

    # ---------------- 判据 2：同联盟同线型 / 异联盟异线型 / 独立 = 双线
    if not on_probes:
        report.check('2', '线型分配规则', False, '日志里没有 `[colorblind] enabled=on` 探针')
    else:
        items = on_probes[-1][1]
        by_alliance = {}
        by_alliance_members = {}
        problems = []
        for polity, info in sorted(items.items()):
            by_alliance.setdefault(info['alliance'], set()).add(info['line'])
            by_alliance_members.setdefault(info['alliance'], []).append(polity)
        for alliance, styles in by_alliance.items():
            if len(styles) > 1:
                problems.append('盟 %d 的成员线型不一致 %s' % (alliance, sorted(styles)))
            if alliance > 0 and not styles <= ALLOWED_ALLIED_STYLES:
                problems.append('盟 %d 出现只归独立王国的线型 %s（double 只归独立王国）'
                                % (alliance, sorted(styles)))
        alliance_styles = {a: sorted(s)[0] for a, s in by_alliance.items() if a > 0}
        values = list(alliance_styles.values())
        if len(values) != len(set(values)):
            problems.append('不同联盟线型撞车 %s' % alliance_styles)
        if 0 in by_alliance and by_alliance[0] != {'double'}:
            problems.append('独立王国应为双线，实为 %s' % sorted(by_alliance[0]))
        if 0 not in by_alliance:
            problems.append('探针里没有独立王国（无法判「独立 = 双线」）')
        allied_ids = [a for a in by_alliance if a > 0]
        if len(allied_ids) < 2:
            problems.append('入盟联盟不足两个（判不了「异联盟异线型」）：%s' % sorted(allied_ids))
        if not any(len(members) >= 2 for members in by_alliance_members.values()):
            problems.append('没有成员数 >= 2 的联盟（判不了「同联盟同线型」）')
        if not alliance_styles:
            problems.append('探针里没有入盟政体')
        report.check('2', '同联盟同线型 / 异联盟异线型 / 独立 = 双线', not problems,
                     ('；'.join(problems) if problems else
                      '盟→线型 %s，独立 = %s' % (alliance_styles, sorted(by_alliance.get(0, [])))))
        report.note('探针：' + on_probes[-1][2][:400])

    # ---------------- 判据 3：图例行有线型字段、名字、预览，且与对应探针一致
    # 图例每次切换都会重发一遍，所以不拿全日志累计，分两批查：
    #   a) 最后一批图例 对照 最后一条探针（最终状态）；
    #   b) 有开着探针时，最后带线型的那批图例 对照 最后一条开着探针
    #      （每个预期联盟一行，缺行、重复行都拒绝）。
    if not legend_lines:
        report.check('3', '图例每行带线型字段与名字', False,
                   '日志里没有 `[map-layer] legend-line` 行（图例没画线型预览）')
    elif not probes:
        report.check('3', '图例每行带线型字段与名字', False, '没有探针，无从知道预期线型')
    else:
        merged = sorted([{'pos': row['pos'], 'kind': 'legend', 'row': row} for row in legend_lines]
                        + [{'pos': row['pos'], 'kind': 'roster', 'row': row} for row in rosters],
                        key=lambda item: item['pos'])
        # 按行号连续切「批」：名册 / 图例行相邻算同一批，中间隔了别的行就是新一批。
        batches = []
        for item in merged:
            if batches and item['pos'] == batches[-1][-1]['pos'] + 1:
                batches[-1].append(item)
            else:
                batches.append([item])
        global_roster = {row['name']: row['id'] for row in rosters}

        def check_batch(batch, expected, want_preview, problems, what):
            batch_legend = [item['row'] for item in batch if item['kind'] == 'legend']
            batch_roster = {item['row']['name']: item['row']['id'] for item in batch if item['kind'] == 'roster'}
            if not batch_legend:
                problems.append('%s是空的' % what)
                return
            seen = {}
            for row in batch_legend:
                if not row['name']:
                    problems.append('图例行名字为空')
                if row['preview'] != want_preview:
                    problems.append('%s 预览块没画出来（preview=%s）' % (row['name'], row['preview']))
                if want_preview == 'yes' and not row['lineLabel']:
                    problems.append('%s 缺中文线型名' % row['name'])
                alliance_id = batch_roster.get(row['name'])
                if alliance_id is None:
                    alliance_id = global_roster.get(row['name'])
                if alliance_id is None:
                    problems.append('%s 不在图例名册里' % row['name'])
                    continue
                seen.setdefault(alliance_id, []).append(row)
                want = expected.get(alliance_id)
                if want is not None and row['line'] != want:
                    problems.append('%s 图例线型 %s 与地图探针 %s 不一致'
                                    % (row['name'], row['line'], want))
            duplicates = sorted(aid for aid, rows in seen.items() if len(rows) > 1)
            if duplicates:
                problems.append('图例有重复联盟行 %s' % duplicates)
            missing = sorted(set(expected) - set(seen))
            if missing:
                problems.append('图例缺联盟行 %s' % missing)

        problems = []
        last_probe = probes[-1]
        if last_probe[0] == 'on':
            expected = {info['alliance']: info['line'] for info in last_probe[1].values() if info['alliance'] > 0}
        else:
            expected = {info['alliance']: 'none' for info in last_probe[1].values() if info['alliance'] > 0}
        check_batch(batches[-1], expected, 'yes' if last_probe[0] == 'on' else 'no',
                    problems, '最后一批图例')
        on_probes = [p for p in probes if p[0] == 'on']
        if on_probes:
            last_on = on_probes[-1]
            on_batches = [b for b in batches
                          if any(item['kind'] == 'legend' and item['row']['line'] != 'none' for item in b)]
            if not on_batches:
                problems.append('开着的时候没有任何一批带线型的图例')
            else:
                check_batch(on_batches[-1],
                            {info['alliance']: info['line'] for info in last_on[1].values() if info['alliance'] > 0},
                            'yes', problems, '开着时的最后一批图例')
        report.check('3', '图例每行带线型字段与名字', not problems,
                     ('；'.join(problems) if problems else
                      '最终图例批与开着时的图例批都带线型、名字、预览，且与探针一致'))

    # ---------------- 判据 4：关掉后线型回到「无」（该 off 之后的图例批必须全为 none）
    off_none_probes = [p for p in off_probes
                       if sorted({info['line'] for info in p[1].values()}) == ['none']]
    if not off_probes:
        report.check('4', '关掉后线型回到「无」', False, '日志里没有 `[colorblind] enabled=off` 探针')
    elif not off_none_probes:
        report.check('4', '关掉后线型回到「无」', False,
                     '最后一条 off 探针不是全 line=none：%s' % off_probes[-1][2][:200])
    else:
        found = None
        for probe in off_none_probes:
            # 找该探针之后的第一块连续图例（名册 / 图例行相邻算同一批）
            tail = sorted([{'pos': row['pos'], 'kind': 'legend'} for row in legend_lines
                           if row['pos'] > probe[3]]
                          + [{'pos': row['pos'], 'kind': 'roster'} for row in rosters
                             if row['pos'] > probe[3]],
                          key=lambda item: item['pos'])
            if not tail:
                continue
            run = [tail[0]]
            for item in tail[1:]:
                if item['pos'] <= run[-1]['pos'] + 1:
                    run.append(item)
                else:
                    break
            run_legend = []
            for item in run:
                if item['kind'] == 'legend':
                    run_legend.extend(row for row in legend_lines if row['pos'] == item['pos'])
            if run_legend and all(row['line'] == 'none' for row in run_legend):
                found = (probe, run_legend)
                break
        if found:
            report.check('4', '关掉后线型回到「无」', True,
                   'off 探针（行 %d）之后的图例批全为 line=none，共 %d 行' % (found[0][3] + 1, len(found[1])))
        else:
            report.check('4', '关掉后线型回到「无」', False,
                   '每条 off 探针之后的图例批都不全是 line=none（切换之前的旧图例行不算数）')

    return report


# ------------------------------------------------------------------ 自测（判红对照）

def synthetic(mono_left, mono_right, pattern_left=None, pattern_right=None):
    """左右两块；边界两侧各画自己的线型带（竖直方向 = 边界方向）。

    pattern ∈ None / 'solid' / 'dashed' / 'double'，带宽 8 像素：
      solid  = 连续带：6 像素近白 + 2 像素近黑；
      dashed = 每 4 像素一段，只在前 2 像素画带（沿边界方向有缺口）；
      double = 双线：2 近黑 + 4 近白 + 2 近黑。
    """
    np = _np()
    height, width = 120, 200
    rgb = np.zeros((height, width, 3), dtype=np.float32)
    rgb[:, :width // 2] = mono_left
    rgb[:, width // 2:] = mono_right
    light, dark = (240.0, 240.0, 240.0), (16.0, 16.0, 16.0)

    def band(x0, pattern):
        if pattern not in ('solid', 'dashed', 'double'):
            return
        for y in range(20, 100):
            if pattern == 'dashed' and (y // 4) % 2 != 0:
                continue
            for x in range(x0, x0 + 8):
                offset = x - x0
                if pattern == 'double':
                    rgb[y, x] = dark if offset < 2 or offset >= 6 else light
                else:
                    rgb[y, x] = light if offset < 6 else dark

    band(width // 2 - 10, pattern_left)
    band(width // 2, pattern_right)
    return rgb


SELFTEST_LOG_PASS = ('[colorblind] enabled=on, polity=1 alliance=7 line=solid label=实线, '
                     'polity=2 alliance=7 line=solid label=实线, polity=3 alliance=9 line=dashed '
                     'label=虚线, polity=5 alliance=0 line=double label=双线\n'
                     '[map-layer] legend name=甲乙同盟 id=7 color=#2A6BFF swatch=yes\n'
                     '[map-layer] legend-line name=甲乙同盟 line=solid lineLabel=实线 preview=yes\n'
                     '[map-layer] legend name=丙丁同盟 id=9 color=#2ABF6B swatch=yes\n'
                     '[map-layer] legend-line name=丙丁同盟 line=dashed lineLabel=虚线 preview=yes\n'
                     '[colorblind] enabled=off, polity=1 alliance=7 line=none label=无, '
                     'polity=2 alliance=7 line=none label=无, polity=3 alliance=9 line=none label=无, '
                     'polity=5 alliance=0 line=none label=无\n'
                     '[map-layer] legend-line name=甲乙同盟 line=none lineLabel=无 preview=no\n'
                     '[map-layer] legend name=丙丁同盟 id=9 color=#2ABF6B swatch=yes\n'
                     '[map-layer] legend-line name=丙丁同盟 line=none lineLabel=无 preview=no\n')

SELFTEST_LOG_BAD = ('[colorblind] enabled=on, polity=1 alliance=7 line=solid label=实线, '
                    'polity=2 alliance=7 line=dashed label=虚线\n'
                    '[map-layer] legend name=甲乙同盟 id=7 color=#2A6BFF swatch=yes\n'
                    '[map-layer] legend-line name=甲乙同盟 line=solid lineLabel=实线 preview=no\n'
                    '[colorblind] enabled=off, polity=1 alliance=7 line=solid label=实线\n')

# 入盟成员画了只归独立王国的双线 → 判据 2 必须判红。
SELFTEST_LOG_DOUBLE_ALLIANCE = SELFTEST_LOG_PASS.replace('alliance=7 line=solid', 'alliance=7 line=double')

# 入盟联盟只有一个 → 「异联盟异线型」无从判起，判红。
SELFTEST_LOG_ONE_ALLIANCE = ('[colorblind] enabled=on, polity=1 alliance=7 line=solid label=实线, '
                             'polity=2 alliance=7 line=solid label=实线, polity=3 alliance=7 '
                             'line=solid label=实线, polity=5 alliance=0 line=double label=双线\n'
                             '[map-layer] legend name=甲乙同盟 id=7 color=#2A6BFF swatch=yes\n'
                             '[map-layer] legend-line name=甲乙同盟 line=solid lineLabel=实线 preview=yes\n'
                             '[colorblind] enabled=off, polity=1 alliance=7 line=none label=无, '
                             'polity=2 alliance=7 line=none label=无, polity=3 alliance=7 '
                             'line=none label=无, polity=5 alliance=0 line=none label=无\n'
                             '[map-layer] legend-line name=甲乙同盟 line=none lineLabel=无 preview=no\n')

# 两个联盟都只有一名成员 → 「同联盟同线型」无从判起，判红。
SELFTEST_LOG_SINGLE_MEMBER = ('[colorblind] enabled=on, polity=1 alliance=7 line=solid label=实线, '
                              'polity=2 alliance=9 line=dashed label=虚线, '
                              'polity=5 alliance=0 line=double label=双线\n'
                              '[map-layer] legend name=甲乙同盟 id=7 color=#2A6BFF swatch=yes\n'
                              '[map-layer] legend-line name=甲乙同盟 line=solid lineLabel=实线 preview=yes\n'
                              '[map-layer] legend name=丙丁同盟 id=9 color=#2ABF6B swatch=yes\n'
                              '[map-layer] legend-line name=丙丁同盟 line=dashed lineLabel=虚线 preview=yes\n'
                              '[colorblind] enabled=off, polity=1 alliance=7 line=none label=无, '
                              'polity=2 alliance=9 line=none label=无, '
                              'polity=5 alliance=0 line=none label=无\n'
                              '[map-layer] legend-line name=甲乙同盟 line=none lineLabel=无 preview=no\n'
                              '[map-layer] legend name=丙丁同盟 id=9 color=#2ABF6B swatch=yes\n'
                              '[map-layer] legend-line name=丙丁同盟 line=none lineLabel=无 preview=no\n')

# 图例缺一个联盟的行 → 判据 3 必须判红。
SELFTEST_LOG_MISSING_LEGEND = SELFTEST_LOG_PASS.replace(
    '[map-layer] legend-line name=丙丁同盟 line=dashed lineLabel=虚线 preview=yes\n', '')

# 图例的 line=none 行出现在最后一次切换之前 → 判据 4 必须判红。
SELFTEST_LOG_STALE_OFF_LEGEND = ('[colorblind] enabled=on, polity=1 alliance=7 line=solid label=实线, '
                             'polity=2 alliance=7 line=solid label=实线, polity=3 alliance=9 line=dashed '
                             'label=虚线, polity=5 alliance=0 line=double label=双线\n'
                             '[map-layer] legend name=甲乙同盟 id=7 color=#2A6BFF swatch=yes\n'
                             '[map-layer] legend-line name=甲乙同盟 line=solid lineLabel=实线 preview=yes\n'
                             '[map-layer] legend name=丙丁同盟 id=9 color=#2ABF6B swatch=yes\n'
                             '[map-layer] legend-line name=丙丁同盟 line=dashed lineLabel=虚线 preview=yes\n'
                             '[map-layer] legend-line name=甲乙同盟 line=none lineLabel=无 preview=no\n'
                             '[colorblind] enabled=off, polity=1 alliance=7 line=none label=无, '
                             'polity=2 alliance=7 line=none label=无, polity=3 alliance=9 line=none label=无, '
                             'polity=5 alliance=0 line=none label=无\n')


def selftest():
    failures = []
    results = []

    def expect(name, condition, detail):
        results.append(('%s %s — %s' % ('PASS' if condition else 'FAIL', name, detail)))
        if not condition:
            failures.append(name)

    # 1) 两侧线型不同（左实线、右虚线）→ 必须通过
    on = synthetic((118, 118, 118), (138, 138, 138), 'solid', 'dashed')
    off = synthetic((118, 118, 118), (138, 138, 138))
    reading = pattern_reading(on, off)
    passing, detail = pattern_ok(reading)
    side_pass, side_detail = side_pair_check(on, off)
    expect('带线型纹理应通过', passing and side_pass, detail + '；' + side_detail)

    # 2) 只改色相、不加纹理（红 / 绿两块，开 = 关，一模一样）→ 必须判红
    hue_on = synthetic((255, 0, 0), (0, 130, 0))
    hue_off = synthetic((255, 0, 0), (0, 130, 0))
    hue_reading = pattern_reading(hue_on, hue_off)
    hue_pass, hue_detail = pattern_ok(hue_reading)
    expect('只改色相不加纹理必须判红', not hue_pass, '图案判据 -> %s（%s）' % ('PASS' if hue_pass else 'FAIL', hue_detail))
    # 灰度下两块也确实分不出来（这就是色盲玩家的处境）
    gl_left = float(gray(hue_on)[:, :100].mean())
    gl_right = float(gray(hue_on)[:, 100:].mean())
    expect('只改色相的两块在灰度上几乎同亮', abs(gl_left - gl_right) < 3.0,
           '左 %.1f / 右 %.1f' % (gl_left, gl_right))

    # 3) 带纹理的红 / 绿（同样的色相 + 线型）→ 必须通过（证明判据不是恒红）
    hue_tex_on = synthetic((255, 0, 0), (0, 130, 0), 'solid', 'dashed')
    hue_tex_off = synthetic((255, 0, 0), (0, 130, 0))
    tex_pass, tex_detail = pattern_ok(pattern_reading(hue_tex_on, hue_tex_off))
    expect('只改色相但加了线型应通过', tex_pass, tex_detail)

    # 4) 两侧画同一种图案 → 总量够多但签名相同 → 必须判红（渲染器到处画一种图案的对照）
    same_on = synthetic((118, 118, 118), (138, 138, 138), 'solid', 'solid')
    same_off = synthetic((118, 118, 118), (138, 138, 138))
    same_reading = pattern_reading(same_on, same_off)
    same_pooled, same_detail = pattern_ok(same_reading)
    same_side, same_side_detail = side_pair_check(same_on, same_off)
    expect('两边画同一种图案必须判红', same_pooled and not same_side,
           '总量判据 -> %s（%s）；两侧比较 -> %s' % (
               'PASS' if same_pooled else 'FAIL', same_detail, same_side_detail))

    # 5) 日志：全绿的样例必须整份通过
    pass_report = run_checks(None, SELFTEST_LOG_PASS, with_images=False)
    log_pass = all('FAIL' not in line for line in pass_report.lines)
    expect('日志样例（全绿）应通过', log_pass,
           '; '.join(line for line in pass_report.lines if 'FAIL' in line) or '判据 2/3/4 全 PASS')

    # 6) 日志：同联盟线型不一致 / 预览没画 / 关掉仍在线型 → 必须判红
    bad_report = run_checks(None, SELFTEST_LOG_BAD, with_images=False)
    bad_has_fail = any('FAIL' in line for line in bad_report.lines)
    expect('坏日志样例必须判红', bad_has_fail,
           '; '.join(line for line in bad_report.lines if 'FAIL' in line))

    # 7) 日志：逐条负控制（联盟画双线 / 联盟不足 / 无多成员联盟 / 图例缺行 / 旧图例行）
    for name, log in ((
            '入盟联盟画双线应判红', SELFTEST_LOG_DOUBLE_ALLIANCE),
            ('入盟联盟不足两个应判红', SELFTEST_LOG_ONE_ALLIANCE),
            ('没有多成员联盟应判红', SELFTEST_LOG_SINGLE_MEMBER),
            ('图例缺联盟行应判红', SELFTEST_LOG_MISSING_LEGEND),
            ('切换前的旧图例行不算数', SELFTEST_LOG_STALE_OFF_LEGEND)):
        rep = run_checks(None, log, with_images=False)
        failed = [line for line in rep.lines if 'FAIL' in line]
        expect(name, bool(failed), '; '.join(failed) or '没有被判红')

    print('== 自测（合成数据，判据函数与线上同一套） ==')
    for line in results:
        print(line)
    print()
    print('== 自测里的日志判据明细（坏样例；合成数据，带 [自检合成] 前缀，不是线上读数） ==')
    for line in bad_report.lines:
        print('[自检合成] ' + line)
    print()
    if failures:
        print('selftest=FAIL（%d 条不符预期：%s）' % (len(failures), ', '.join(failures)))
        return 1
    print('selftest=PASS')
    return 0


def main(argv):
    parser = argparse.ArgumentParser()
    parser.add_argument('--shots')
    parser.add_argument('--log')
    parser.add_argument('--json')
    parser.add_argument('--selftest', action='store_true')
    args = parser.parse_args(argv)

    if args.selftest:
        return selftest()

    text = read_log(args.log) if args.log else None
    report = run_checks(args.shots, text)
    for line in report.lines:
        print(line)
    verdict = 'PASS' if report.ok else 'FAIL'
    print('verdict=%s' % verdict)
    if args.json:
        with open(args.json, 'w', encoding='utf-8') as handle:
            json.dump({'verdict': verdict, 'lines': report.lines}, handle, ensure_ascii=False, indent=2)
    return 0 if report.ok else 1


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))