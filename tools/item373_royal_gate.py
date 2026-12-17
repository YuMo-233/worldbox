#!/usr/bin/env python3
# -*- coding: utf-8 -*-
# Item 373 Phase 2B 门禁：王座顶栏（国号 / 承平年号 / 在位天数 / 兵粮民心三数）+ 加冕演出（≤3s）+ 胜仗战报。
# 读数来自云端场景 ci/visual/scenario/worldbox/item373-royal.sh 写出的 item373-royal-readings.txt：
#   DATA 键=值（DOM 回读、服务端城表重算、帧文件路径） + 原始 [royal] 探针日志行。
# 另有 --cities 模式：把 `sim city list` 的 City.describe() 行解析成键=值，供场景取目标城与服务端真值。
import argparse
import os
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / 'ci' / 'visual'))

CORONATION_LINE = '承平元年，你即位'
ERA_NAME = '承平'
SCREEN_W = 854
SCREEN_H = 480

CITY_RE = re.compile(
    r'^#(\d+)\s+(\S+)\s+国(\d+)\s+@(-?\d+),(-?\d+)\s+人口(\d+)\s+等级(\d+)'
    r'\s+粮(\d+)\s+幸福(\d+)\s+科技(\d+)\s+兵(\d+)\s+墙(\d+)\s+策(.+)$')


def parse_cities(path):
    rows = []
    with open(path, encoding='utf-8-sig', errors='replace') as f:
        for line in f:
            m = CITY_RE.match(line.strip())
            if not m:
                continue
            rows.append({
                'id': int(m.group(1)), 'name': m.group(2), 'polity': int(m.group(3)),
                'pop': int(m.group(6)), 'food': int(m.group(8)), 'happiness': int(m.group(9)),
                'troops': int(m.group(11)), 'walls': int(m.group(12)), 'policy': m.group(13),
            })
    return rows


def cmd_cities(path, self_polity):
    rows = parse_cities(path)
    mine = [r for r in rows if r['polity'] == self_polity]
    targets = [r for r in rows if r['polity'] != self_polity]
    troops = sum(r['troops'] for r in mine)
    food = sum(r['food'] for r in mine)
    mood = int(sum(r['happiness'] for r in mine) / len(mine) + 0.5) if mine else 0
    # 攻击源城：己方兵力最多的城（通常只有一座）
    src = max(mine, key=lambda r: (r['troops'], -r['id'])) if mine else None

    def def10(r):
        return r['troops'] * (10 + 3 * r['walls'])

    best = min(targets, key=lambda r: (def10(r), r['id'])) if targets else None
    out = {
        'n_cities': len(rows),
        'my_cities': len(mine),
        'my_city': src['id'] if src else 0,
        'my_city_troops': src['troops'] if src else 0,
        'my_city_policy': src['policy'] if src else '',
        'troops': troops,
        'food': food,
        'mood': mood,
        'best_target': best['id'] if best else 0,
        'best_target_def10': def10(best) if best else 0,
    }
    for k, v in out.items():
        print('%s=%s' % (k.upper(), v))
    return 0


def load_readings(path):
    data = {}
    raw = []
    with open(path, encoding='utf-8', errors='replace') as f:
        for line in f:
            line = line.rstrip('\n').rstrip('\r')
            raw.append(line)
            if line.startswith('DATA ') and '=' in line:
                k, v = line[5:].split('=', 1)
                data[k.strip()] = v
    return data, '\n'.join(raw)


def parse_box(text):
    parts = (text or '').split()
    if len(parts) != 4:
        return None
    try:
        return [float(p) for p in parts]
    except ValueError:
        return None


def has_emoji(text):
    for ch in text or '':
        cp = ord(ch)
        if cp >= 0x1F000 or 0x2600 <= cp <= 0x27BF:
            return True
    return False


BAD_WORDS = ['？', '?', '点击', '按钮', '请选择', '待办', '请回话', '操作']


def cmd_gate(readings_path):
    import png_stats

    data, raw = load_readings(readings_path)
    results = []

    def check(ok, text):
        results.append(bool(ok))
        print('CRIT ' + ('PASS' if ok else 'FAIL') + ' ' + text, flush=True)
        return bool(ok)

    # ---------------- 一、加冕演出
    m_start = re.search(r'\[royal\] coronation start day=(\d+) nation=(\S+) ms=(\d+)', raw)
    start_day = int(m_start.group(1)) if m_start else -1
    nation = m_start.group(2) if m_start else ''
    ms = int(m_start.group(3)) if m_start else 0
    check(m_start is not None and start_day >= 0 and nation != '' and 0 < ms <= 3000,
          '加冕开始探针：day=%s nation=%s ms=%s（开局日 = 元年，演出总长 ≤3s）' % (start_day, nation or '?', ms))

    m_stage2 = re.search(r'\[royal\] coronation stage=2 nation=(\S+) line=(.*?) crown=(\S+) seal=(\S+) elapsed=(\d+)', raw)
    check(m_stage2 is not None and m_stage2.group(1) == nation and m_stage2.group(2) == CORONATION_LINE
          and m_stage2.group(3) == 'yes' and m_stage2.group(4) == 'yes',
          '加冕定格（王座/王冠 + 国号落印 + 一句文案）：stage=2 line=%s crown=%s seal=%s' % (
              m_stage2.group(2) if m_stage2 else '?', m_stage2.group(3) if m_stage2 else '?',
              m_stage2.group(4) if m_stage2 else '?'))

    check(data.get('coronation_dom_line', '') == CORONATION_LINE,
          '加冕文案取自 DOM #coronation-line：%s' % (data.get('coronation_dom_line', '') or '（空）'))
    check(data.get('coronation_dom_seal', '') == nation and nation != '',
          '国号落印取自真实 Polity.name：seal=%s' % (data.get('coronation_dom_seal', '') or '（空）'))

    m_end = re.search(r'\[royal\] coronation end elapsed=(\d+) ms=(\d+) line=(.*?) seal=(\S+)', raw)
    elapsed = int(m_end.group(1)) if m_end else -1
    check(m_end is not None and 0 < elapsed <= 3000 and elapsed >= ms and m_end.group(3) == CORONATION_LINE
          and m_end.group(4) == nation,
          '加冕收场 elapsed=%sms ≤ 3000ms（ms=%s line=%s seal=%s）' % (
              elapsed if m_end else '?', m_end.group(2) if m_end else '?',
              m_end.group(3) if m_end else '?', m_end.group(4) if m_end else '?'))
    check(data.get('coronation_line_after', '').strip() == '',
          '加冕收场后 DOM #coronation-line 已清空（现为「%s」）' % data.get('coronation_line_after', ''))

    lat = int(data.get('coronation_shot_latency_ms', '-1') or -1)
    coronation_png = data.get('coronation_png', '')
    ok_png, note_png = False, '缺文件'
    if coronation_png and os.path.isfile(coronation_png):
        try:
            st = png_stats.stats(coronation_png)
            ok_png = st['width'] == SCREEN_W and st['height'] == SCREEN_H and st['nonblack_ratio'] >= 0.9
            note_png = '%dx%d nonblack=%.3f' % (st['width'], st['height'], st['nonblack_ratio'])
        except Exception as exc:  # noqa: BLE001
            note_png = '解码失败 %s' % exc
    check(ok_png and 0 <= lat <= 1200,
          '加冕定格帧 02-coronation.png（落印后 %sms ≤1200ms 内拍下；%s）' % (lat, note_png))

    # ---------------- 二、王座顶栏
    check(data.get('dom_title', '') == '陛下',
          '玩家称呼为「陛下」：throne-title=%s' % (data.get('dom_title', '') or '（空）'))
    check(data.get('dom_nation', '') == nation and nation != '',
          '国号取真实 Polity.name：%s' % (data.get('dom_nation', '') or '（空）'))

    m_reign = re.match(r'^在位 (\d+) 天$', data.get('dom_reign', '') or '')
    throne_days = int(m_reign.group(1)) if m_reign else -1
    m_src = re.search(r'\[royal\] throne-src nation=(\S+) troops=(\d+) food=(\d+) mood=(\d+) reignDays=(\d+) cities=(\d+)', raw)
    src_days = int(m_src.group(5)) if m_src else -1
    m_info = re.search(r'\[worldbox\] sim info: 模拟 第(\d+)天', raw)
    server_day = int(m_info.group(1)) if m_info else -1
    check(throne_days >= 0 and throne_days == src_days and server_day >= 0 and start_day >= 0
          and start_day + throne_days == server_day,
          '在位天数 = day − 开局日：DOM「%s」 src.reignDays=%s，服务端第 %s 天，开局日 %s（%s+%s=%s）' % (
              data.get('dom_reign', ''), src_days, server_day, start_day, start_day, throne_days, server_day))
    expected_era = '%s元年' % ERA_NAME
    check(data.get('dom_era', '') == expected_era,
          '年号：%s（开局日 = 元年）' % (data.get('dom_era', '') or '（空）'))

    # 服务端城表重算真值：兵=Σ兵、粮=Σ粮、民心=round(平均幸福)（只看国 1）
    cities_file = data.get('throne_cities_file', '')
    truth = None
    if cities_file and os.path.isfile(cities_file):
        rows = parse_cities(cities_file)
        mine = [r for r in rows if r['polity'] == int(data.get('self_polity', '1'))]
        if mine:
            truth = {
                'troops': sum(r['troops'] for r in mine),
                'food': sum(r['food'] for r in mine),
                'mood': int(sum(r['happiness'] for r in mine) / len(mine) + 0.5),
                'cities': len(mine),
            }
    dom_troops = data.get('dom_troops', '')
    dom_food = data.get('dom_food', '')
    dom_mood = data.get('dom_mood', '')
    check(truth is not None and dom_troops == str(truth['troops']) and dom_food == str(truth['food'])
          and dom_mood == str(truth['mood']),
          '三数读数 = 服务端城表重算：DOM 兵/粮/民心=%s/%s/%s vs 真值 %s' % (
              dom_troops, dom_food, dom_mood,
              ('%s/%s/%s（Σ兵/Σ粮/round(均幸福)）' % (truth['troops'], truth['food'], truth['mood'])) if truth else '（城表缺失）'))
    m_throne_log = re.search(r'\[royal\] throne nation=(\S+) era=(\S+) reign=(在位 \d+ 天) troops=(\d+) food=(\d+) mood=(\d+)', raw)
    check(m_throne_log is not None and m_throne_log.group(1) == nation and m_throne_log.group(2) == expected_era
          and m_throne_log.group(3) == data.get('dom_reign', '') and m_throne_log.group(4) == dom_troops
          and m_throne_log.group(5) == dom_food and m_throne_log.group(6) == dom_mood,
          'HUD 回读探针与 DOM 一致：[royal] throne … troops/food/mood=%s/%s/%s' % (
              m_throne_log.group(4) if m_throne_log else '?', m_throne_log.group(5) if m_throne_log else '?',
              m_throne_log.group(6) if m_throne_log else '?'))
    check(data.get('throne_num_count', '') == '3',
          '常驻数字三枚（兵/粮/民心）计数=%s' % data.get('throne_num_count', '?'))

    box = parse_box(data.get('throne_box', ''))
    check(box is not None and box[0] >= -0.6 and box[1] >= -0.6 and box[2] >= 100 and box[3] >= 18
          and box[0] + box[2] <= SCREEN_W + 0.6 and box[1] + box[3] <= SCREEN_H + 0.6,
          '王座顶栏在 %dx%d 屏内：#wb-throne box=%s' % (SCREEN_W, SCREEN_H, data.get('throne_box', '?')))

    overview_png = data.get('overview_png', '')
    ok_ov, note_ov = False, '缺文件'
    if overview_png and os.path.isfile(overview_png):
        try:
            st = png_stats.stats(overview_png)
            ok_ov = st['width'] == SCREEN_W and st['height'] == SCREEN_H and st['nonblack_ratio'] >= 0.9
            note_ov = '%dx%d nonblack=%.3f' % (st['width'], st['height'], st['nonblack_ratio'])
        except Exception as exc:  # noqa: BLE001
            note_ov = '解码失败 %s' % exc
    check(ok_ov, '王座总览帧 01-overview.png（%s）' % note_ov)

    # ---------------- 三、战报演出
    m_b = re.search(r'\[royal\] bulletin day=(\d+) defended=(\w+) foe=(\S+) sent=(\d+) returned=(\d+)'
                    r' line=(.*?) numbers=(.*)$', raw, re.M)
    ok_b = m_b is not None and m_b.group(2) == 'false'
    sent = int(m_b.group(4)) if ok_b else -1
    returned = int(m_b.group(5)) if ok_b else -1
    line = m_b.group(6) if m_b else ''
    numbers = m_b.group(7) if m_b else ''
    foe = m_b.group(3) if m_b else ''
    expect_numbers = '出征 %d 兵 → 归家 %d 兵' % (sent, returned) if ok_b else ''
    check(ok_b and sent > 0 and 0 <= returned < sent and numbers == expect_numbers,
          '胜仗战报（出征 vs 归家）：line=「%s」 numbers=「%s」（sent=%s returned=%s）' % (
              line, numbers, sent, returned))
    check(data.get('dom_bulletin_line', '') == line and data.get('dom_bulletin_numbers', '') == numbers and line != '',
          '战报取自 DOM #bulletin-line / #bulletin-numbers 回读：%s ｜ %s' % (
              data.get('dom_bulletin_line', '') or '（空）', data.get('dom_bulletin_numbers', '') or '（空）'))
    check(line.startswith('陛下') and foe in line and line.endswith('。') and not has_emoji(line)
          and not has_emoji(numbers) and not any(w in line or w in numbers for w in BAD_WORDS)
          and '**' not in line and '`' not in line and '[' not in line,
          '战报措辞：称陛下、带真实敌国名、平铺一句、无问号/emoji/markdown/操作词')
    check(data.get('bulletin_btn_count', '') == '0',
          '战报无按钮（#wb-bulletin 内 button 数=%s）' % data.get('bulletin_btn_count', '?'))

    bbox = parse_box(data.get('bulletin_box', ''))
    check(bbox is not None and bbox[0] >= -0.6 and bbox[1] >= -0.6 and bbox[2] > 0 and bbox[3] > 0
          and bbox[0] + bbox[2] <= SCREEN_W + 0.6 and bbox[1] + bbox[3] <= SCREEN_H + 0.6,
          '战报在 %dx%d 屏内：#wb-bulletin box=%s' % (SCREEN_W, SCREEN_H, data.get('bulletin_box', '?')))
    blat = int(data.get('battle_shot_latency_ms', '-1') or -1)
    battle_png = data.get('battle_png', '')
    ok_bp, note_bp = False, '缺文件'
    if battle_png and os.path.isfile(battle_png):
        try:
            st = png_stats.stats(battle_png)
            ok_bp = st['width'] == SCREEN_W and st['height'] == SCREEN_H and st['nonblack_ratio'] >= 0.9
            note_bp = '%dx%d nonblack=%.3f' % (st['width'], st['height'], st['nonblack_ratio'])
        except Exception as exc:  # noqa: BLE001
            note_bp = '解码失败 %s' % exc
    check(ok_bp and 0 <= blat <= 3000,
          '战报帧 03-battle-report.png（%s；拍图耗时 %sms）' % (note_bp, blat))

    # ---------------- 四、静态红线
    html_path = ROOT / 'src/main/resources/worldbox/pages/hud/royal.html'
    html = html_path.read_text(encoding='utf-8') if html_path.is_file() else ''
    hex_hits = re.findall(r'#[0-9a-fA-F]{6}\b', html)
    check(html != '' and '<button' not in html.lower() and 'style=' not in html and ' onclick' not in html
          and not hex_hits,
          'royal.html 无按钮/无内联样式/无字面色值（页面 %d 字节，色值命中 %d）' % (len(html), len(hex_hits)))
    for rel in ('src/main/java/com/yumo233/worldbox/client/ui/RoyalCourt.java',
                'src/main/java/com/yumo233/worldbox/client/ui/RoyalBulletin.java'):
        src = (ROOT / rel).read_text(encoding='utf-8') if (ROOT / rel).is_file() else ''
        bad = [ln.strip() for ln in src.splitlines() if ln.strip().startswith('import ')]
        bad = [ln for ln in bad if 'net.minecraft' in ln or 'yumoai' in ln]
        check(src != '' and not bad,
              '%s 不依赖 net.minecraft / yumoai（越界 import %d 条）' % (os.path.basename(rel), len(bad)))

    failed = results.count(False)
    print('SUMMARY criteria=%d passed=%d failed=%d' % (len(results), results.count(True), failed), flush=True)
    return 0 if failed == 0 else 1


def main(argv):
    ap = argparse.ArgumentParser()
    ap.add_argument('--readings')
    ap.add_argument('--cities')
    ap.add_argument('--self-polity', type=int, default=1)
    args = ap.parse_args(argv)
    if args.cities:
        return cmd_cities(args.cities, args.self_polity)
    if args.readings:
        if not os.path.isfile(args.readings):
            print('读数文件不存在：%s' % args.readings)
            return 2
        return cmd_gate(args.readings)
    ap.print_help()
    return 2


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
