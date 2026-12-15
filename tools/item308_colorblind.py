#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Item 308 判据：色盲辅助线型（不靠色相，只靠线型分辨相邻疆域）。

五条判据、两路读数：
  1. 图案存在且是「亮度」图案：同机位开/关两张差分圈出的像素里，灰度上同时有近白与近黑
     （>=200 / <=100 各占 15%），且关掉那张在同一片像素上几乎没有这种高对比像素。
  2. 同联盟同线型 / 不同联盟线型不同 / 独立王国 = 双线（读 `[colorblind]` 探针）。
  3. 图例每行都带线型字段、有名字、预览块真的画了（读 `[map-layer] legend*`），
     且与探针里该联盟的线型逐字一致（图例和地图不许各说各话）。
  4. 关掉后线型回到「无」：最后一条 enabled=off 探针全 line=none，图例也出现 line=none。
  5. 三种色盲模拟（protan / deutan / tritan）+ 全色盲（灰度）下，图案判据 1 仍然成立。

阈值写死在本文件，调用方一个字不改、不放宽。

用法：
  python3 tools/item308_colorblind.py --shots DIR --log FILE [--json OUT]
  python3 tools/item308_colorblind.py --selftest        # 合成数据自测：只改色相不加纹理必须判红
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
    """按日志顺序返回 [(enabled, {polity: {alliance, line, label}}, 原始行)]。"""
    probes = []
    for line in text.splitlines():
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
        probes.append((match.group(1), items, line.strip()))
    return probes


def parse_legend(text):
    """返回 (名册行, 线型行)：各自按日志顺序。"""
    rosters, lines = [], []
    for raw in text.splitlines():
        roster = RE_ROSTER_RE.search(raw)
        if roster:
            rosters.append({'name': roster.group(1).strip(), 'id': int(roster.group(2))})
            continue
        line = RE_LEGEND_LINE_RE.search(raw)
        if line:
            lines.append({'name': line.group(1).strip(), 'line': line.group(2),
                          'lineLabel': line.group(3).strip(), 'preview': line.group(4)})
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
        reports[label] = reading
        report.check('1', '[%s] 相邻疆域灰度上仍有图案差异' % label, passing, detail)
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
        problems = []
        for polity, info in sorted(items.items()):
            by_alliance.setdefault(info['alliance'], set()).add(info['line'])
        for alliance, styles in by_alliance.items():
            if len(styles) > 1:
                problems.append('盟 %d 的成员线型不一致 %s' % (alliance, sorted(styles)))
        alliance_styles = {a: sorted(s)[0] for a, s in by_alliance.items() if a > 0}
        values = list(alliance_styles.values())
        if len(values) != len(set(values)):
            problems.append('不同联盟线型撞车 %s' % alliance_styles)
        if 0 in by_alliance and by_alliance[0] != {'double'}:
            problems.append('独立王国应为双线，实为 %s' % sorted(by_alliance[0]))
        if 0 not in by_alliance:
            problems.append('探针里没有独立王国（无法判「独立 = 双线」）')
        if not alliance_styles:
            problems.append('探针里没有入盟政体')
        report.check('2', '同联盟同线型 / 异联盟异线型 / 独立 = 双线', not problems,
                     ('；'.join(problems) if problems else
                      '盟→线型 %s，独立 = %s' % (alliance_styles, sorted(by_alliance.get(0, [])))))
        report.note('探针：' + on_probes[-1][2][:400])

    # ---------------- 判据 3：图例带线型字段、名字、预览，且与探针一致
    if not legend_lines:
        report.check('3', '图例每行带线型字段与名字', False,
                     '日志里没有 `[map-layer] legend-line` 行（图例没画线型预览）')
    else:
        on_legend = [row for row in legend_lines if row['line'] != 'none']
        problems = []
        if not on_legend:
            problems.append('开着的时候没有一行带线型')
        items = on_probes[-1][1] if on_probes else {}
        alliance_to_line = {info['alliance']: info['line'] for info in items.values() if info['alliance'] > 0}
        roster_by_name = {row['name']: row['id'] for row in rosters}
        for row in on_legend:
            if not row['name']:
                problems.append('图例行名字为空')
            if row['preview'] != 'yes':
                problems.append('%s 的预览块没画出来（preview=%s）' % (row['name'], row['preview']))
            if not row['lineLabel']:
                problems.append('%s 缺中文线型名' % row['name'])
            alliance_id = roster_by_name.get(row['name'])
            if alliance_id is None:
                problems.append('%s 不在图例名册里' % row['name'])
            elif alliance_to_line.get(alliance_id) != row['line']:
                problems.append('%s 图例线型 %s 与地图探针 %s 不一致'
                                % (row['name'], row['line'], alliance_to_line.get(alliance_id)))
        report.check('3', '图例每行带线型字段与名字', not problems,
                     ('；'.join(problems) if problems else
                      '%d 行联盟图例都带线型、名字与探针一致：%s'
                      % (len(on_legend), [(r['name'], r['line']) for r in on_legend])))

    # ---------------- 判据 4：关掉后回到「无」
    if not off_probes:
        report.check('4', '关掉后线型回到「无」', False, '日志里没有 `[colorblind] enabled=off` 探针')
    else:
        items = off_probes[-1][1]
        styles = sorted({info['line'] for info in items.values()})
        legends_off = [row for row in legend_lines if row['line'] == 'none']
        passing = styles == ['none'] and bool(legends_off)
        detail = '探针线型 %s，图例 line=none 行 %d 条' % (styles, len(legends_off))
        if not legends_off:
            detail += '（图例没有跟着回到「无」）'
        report.check('4', '关掉后线型回到「无」', passing, detail)

    return report


# ------------------------------------------------------------------ 自测（判红对照）

def synthetic(mono_left, mono_right, with_pattern):
    np = _np()
    height, width = 120, 200
    rgb = np.zeros((height, width, 3), dtype=np.float32)
    rgb[:, :width // 2] = mono_left
    rgb[:, width // 2:] = mono_right
    if with_pattern:
        for x in range(width // 2 - 10, width // 2 + 10):
            rgb[20:100, x] = (240, 240, 240) if (x // 2) % 2 == 0 else (16, 16, 16)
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
                     '[map-layer] legend-line name=甲乙同盟 line=none lineLabel=无 preview=no\n')

SELFTEST_LOG_BAD = ('[colorblind] enabled=on, polity=1 alliance=7 line=solid label=实线, '
                    'polity=2 alliance=7 line=dashed label=虚线\n'
                    '[map-layer] legend name=甲乙同盟 id=7 color=#2A6BFF swatch=yes\n'
                    '[map-layer] legend-line name=甲乙同盟 line=solid lineLabel=实线 preview=no\n'
                    '[colorblind] enabled=off, polity=1 alliance=7 line=solid label=实线\n')


def selftest():
    failures = []
    results = []

    def expect(name, condition, detail):
        results.append(('%s %s — %s' % ('PASS' if condition else 'FAIL', name, detail)))
        if not condition:
            failures.append(name)

    # 1) 带纹理（近白 / 近黑条纹）→ 必须通过
    on = synthetic((118, 118, 118), (138, 138, 138), True)
    off = synthetic((118, 118, 118), (138, 138, 138), False)
    reading = pattern_reading(on, off)
    passing, detail = pattern_ok(reading)
    expect('带线型纹理应通过', passing, detail)

    # 2) 只改色相、不加纹理（红 / 绿两块，开 = 关，一模一样）→ 必须判红
    hue_on = synthetic((255, 0, 0), (0, 130, 0), False)
    hue_off = synthetic((255, 0, 0), (0, 130, 0), False)
    hue_reading = pattern_reading(hue_on, hue_off)
    hue_pass, hue_detail = pattern_ok(hue_reading)
    expect('只改色相不加纹理必须判红', not hue_pass, '图案判据 -> %s（%s）' % ('PASS' if hue_pass else 'FAIL', hue_detail))
    # 灰度下两块也确实分不出来（这就是色盲玩家的处境）
    gl_left = float(gray(hue_on)[:, :100].mean())
    gl_right = float(gray(hue_on)[:, 100:].mean())
    expect('只改色相的两块在灰度上几乎同亮', abs(gl_left - gl_right) < 3.0,
           '左 %.1f / 右 %.1f' % (gl_left, gl_right))

    # 3) 带纹理的红 / 绿（同样的色相 + 线型）→ 必须通过（证明判据不是恒红）
    hue_tex_on = synthetic((255, 0, 0), (0, 130, 0), True)
    hue_tex_off = synthetic((255, 0, 0), (0, 130, 0), False)
    tex_pass, tex_detail = pattern_ok(pattern_reading(hue_tex_on, hue_tex_off))
    expect('只改色相但加了线型应通过', tex_pass, tex_detail)

    # 4) 日志：全绿的样例必须整份通过
    pass_report = run_checks(None, SELFTEST_LOG_PASS)
    pass_report = run_checks(None, SELFTEST_LOG_PASS, with_images=False)
    log_pass = all('FAIL' not in line for line in pass_report.lines)
    expect('日志样例（全绿）应通过', log_pass,
           '; '.join(line for line in pass_report.lines if 'FAIL' in line) or '判据 2/3/4 全 PASS')

    # 5) 日志：同联盟线型不一致 / 预览没画 / 关掉仍在线型 → 必须判红
    bad_report = run_checks(None, SELFTEST_LOG_BAD)
    bad_report = run_checks(None, SELFTEST_LOG_BAD, with_images=False)
    bad_has_fail = any('FAIL' in line for line in bad_report.lines)
    expect('坏日志样例必须判红', bad_has_fail,
           '; '.join(line for line in bad_report.lines if 'FAIL' in line))

    print('== 自测（合成数据，判据函数与线上同一套） ==')
    for line in results:
        print(line)
    print()
    print('== 自测里的日志判据明细（坏样例） ==')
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
