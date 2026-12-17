#!/usr/bin/env python3
"""Item 372 P3 云端场景：新路网城市的「高台俯瞰」与「近景街道」两张图。

流程：新建世界 → 进沙盘 → setup three → 在离锚城 100+ 格处找空位
→ `worldbox sim city found <x> <z> <polity> 500`（tier3：两道墙 + 王宫 + 环城路 + 放射街）
→ 等 build-growth 判据显示铺满（道路/围墙/房屋都 ≥0.99）→ 读 `build info` 拿首栋房地面 y 当机位基准
→ 高台俯瞰一张（overview）→ 主街正中近景一张（street）→ 收尾记 `build status`。
图只落盘不回看；字节数、非黑比例、平均亮度、色彩桶数写进 readings.json，判据交给 city-plan-gate.py。
"""
import json
import math
import os
import re
import struct
import sys
import time
import urllib.request
import zlib

PORT = int(os.environ.get('VB_PORT', '25599'))
BASE = 'http://127.0.0.1:%d' % PORT
OUT = os.environ.get('VB_OUT_DIR', 'build/cloud-city-plan')
SHOT_DIR = os.environ.get('VB_SHOT_DIR', os.path.join(OUT, 'shots'))
LOG_PATH = os.environ.get('VB_RUN_LOG', 'run/client.log')
WORLD = os.environ.get('CITY_PLAN_WORLD', 'city-plan')
SEED = int(os.environ.get('CITY_PLAN_SEED', '20261218'))
CITY_POP = int(os.environ.get('CITY_PLAN_POP', '500'))
WAIT_GROW = float(os.environ.get('CITY_PLAN_WAIT', '45'))
SEA_LEVEL = 66
BOUND_MIN = 24
BOUND_MAX = 1000

GROW_LINE = re.compile(
    r'build-growth 判据 城#(\d+) 已铺=(\d+)/(\d+) 帧龄=(\d+)ms '
    r'显示网格=([\d.]+) 显示道路=([\d.]+) 显示围墙=([\d.]+) 显示房屋=([\d.]+) '
    r'目标道路=([\d.]+) 目标围墙=([\d.]+) 目标房屋=([\d.]+)')
THREE_LINE = re.compile(r'setup three：王国 #(\d+)「(.+?)」城 #(\d+)「(.+?)」@(-?\d+),(-?\d+)')
FOUND_OK = re.compile(r'sim city found: .*?#(\d+)')
CITY_LINE = re.compile(r'sim city: #(\d+) .*?@(-?\d+),(-?\d+)')
INFO_HOUSE_Y = re.compile(r'首栋房 .*?地面 y=(-?\d+)')


def log(msg, *args):
    print('[%s] %s' % (time.strftime('%H:%M:%S'), msg % args if args else msg), flush=True)


def http(path, body=None, raw=False, timeout=300):
    data = None if body is None else json.dumps(body).encode('utf-8')
    req = urllib.request.Request(BASE + path, data=data, method='GET' if body is None else 'POST',
                                 headers={'Content-Type': 'application/json'})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        blob = resp.read()
    if raw:
        return blob
    return json.loads(blob.decode('utf-8', 'replace'))


def pcmd(text):
    return http('/api/call', {'name': 'mc.runCommand',
                              'args': {'command': 'execute as Dev at Dev run ' + text.strip()}}, timeout=600)


def tp(x, y, z, yaw, pitch):
    return pcmd('tp @s %.2f %.2f %.2f %.1f %.1f' % (x, y, z, yaw, pitch))


def read_tail(nbytes=800000):
    try:
        with open(LOG_PATH, 'rb') as handle:
            handle.seek(0, os.SEEK_END)
            size = handle.tell()
            handle.seek(max(0, size - nbytes))
            blob = handle.read()
    except OSError:
        return ''
    for enc in ('utf-8', 'gb18030'):
        try:
            return blob.decode(enc)
        except UnicodeDecodeError:
            continue
    return blob.decode('utf-8', 'replace')


def wait_line(regex, timeout, desc):
    deadline = time.time() + timeout
    while time.time() < deadline:
        tail = read_tail()
        m = regex.search(tail) if tail else None
        if m:
            return m
        time.sleep(0.4)
    raise SystemExit('等待超时（%s）' % desc)


def latest_growth_line(city_id):
    tail = read_tail()
    best = None
    for line in tail.splitlines():
        if 'build-growth 判据 ' not in line:
            continue
        m = GROW_LINE.search(line)
        if m and int(m.group(1)) == city_id:
            best = line.strip()
    return best


def parse_reading(line):
    if not line:
        return None
    m = GROW_LINE.search(line)
    if not m:
        return None
    return {
        'city': int(m.group(1)), 'placed': int(m.group(2)), 'total': int(m.group(3)),
        'age_ms': int(m.group(4)), 'grid': float(m.group(5)), 'road': float(m.group(6)),
        'wall': float(m.group(7)), 'house': float(m.group(8)),
        'target_road': float(m.group(9)), 'target_wall': float(m.group(10)),
        'target_house': float(m.group(11)),
    }


def shot_to(path):
    parent = os.path.dirname(path)
    if parent:
        os.makedirs(parent, exist_ok=True)
    blob = http('/api/screen/shot', raw=True, timeout=120)
    with open(path, 'wb') as handle:
        handle.write(blob)
    return len(blob)


def png_stats(path):
    data = open(path, 'rb').read()
    if data[:8] != b'\x89PNG\r\n\x1a\n':
        return {'error': 'not-png', 'bytes': len(data)}
    pos = 8
    idat = b''
    width = height = bitdepth = colortype = 0
    while pos < len(data):
        ln = struct.unpack('>I', data[pos:pos + 4])[0]
        typ = data[pos + 4:pos + 8]
        chunk = data[pos + 8:pos + 8 + ln]
        pos += 12 + ln
        if typ == b'IHDR':
            width, height, bitdepth, colortype = struct.unpack('>IIBB', chunk[:10])
        elif typ == b'IDAT':
            idat += chunk
        elif typ == b'IEND':
            break
    if bitdepth != 8 or colortype not in (2, 6):
        return {'width': width, 'height': height, 'unsupported': True, 'bytes': len(data)}
    bpp = 3 if colortype == 2 else 4
    raw = zlib.decompress(idat)
    stride = width * bpp
    rows = []
    prev = bytearray(stride)
    off = 0
    for _ in range(height):
        ft = raw[off]
        off += 1
        line = bytearray(raw[off:off + stride])
        off += stride
        if ft == 1:
            for i in range(bpp, stride):
                line[i] = (line[i] + line[i - bpp]) & 0xFF
        elif ft == 2:
            for i in range(stride):
                line[i] = (line[i] + prev[i]) & 0xFF
        elif ft == 3:
            for i in range(stride):
                a = line[i - bpp] if i >= bpp else 0
                line[i] = (line[i] + ((a + prev[i]) >> 1)) & 0xFF
        elif ft == 4:
            for i in range(stride):
                a = line[i - bpp] if i >= bpp else 0
                b = prev[i]
                c = prev[i - bpp] if i >= bpp else 0
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                pr = a if (pa <= pb and pa <= pc) else (b if pb <= pc else c)
                line[i] = (line[i] + pr) & 0xFF
        rows.append(line)
        prev = line
    step = max(1, height // 180)
    total = 0
    nonblack = 0
    lum_sum = 0
    colors = set()
    for y in range(0, height, step):
        line = rows[y]
        for x in range(0, width, 3):
            i = x * bpp
            r, g, b = line[i], line[i + 1], line[i + 2]
            lum = (r * 299 + g * 587 + b * 114) // 1000
            total += 1
            if lum > 18:
                nonblack += 1
            lum_sum += lum
            colors.add((r >> 4, g >> 4, b >> 4))
    return {'width': width, 'height': height, 'sampled': total,
            'non_black': round(nonblack / max(1, total), 4),
            'mean_lum': round(lum_sum / max(1, total), 2),
            'color_buckets': len(colors), 'bytes': len(data)}


def spot_candidates(anchors):
    cx, cz = (anchors[0] if anchors else (512, 512))
    out = []
    for radius in range(100, 121, 3):
        for deg in range(0, 360, 8):
            rad = math.radians(deg)
            x = int(round(cx + radius * math.cos(rad)))
            z = int(round(cz + radius * math.sin(rad)))
            if x < BOUND_MIN or x > BOUND_MAX or z < BOUND_MIN or z > BOUND_MAX:
                continue
            if all(math.hypot(x - ax, z - az) >= 101.0 for ax, az in anchors):
                out.append((x, z))
    if not out:
        raise SystemExit('找不到离已有城 100 格以上的空位')
    return out


def main():
    os.makedirs(OUT, exist_ok=True)
    os.makedirs(SHOT_DIR, exist_ok=True)
    log('等客户端就位…')
    deadline = time.time() + 450
    while time.time() < deadline:
        try:
            health = http('/api/health', timeout=15)
            if health.get('client'):
                break
        except Exception:
            pass
        time.sleep(4)
    else:
        raise SystemExit('等不到客户端（/api/health client=true，450s）')
    log('客户端就位：%s', http('/api/health', timeout=15))
    try:
        http('/api/game/leave', {}, timeout=60)
        time.sleep(2)
    except Exception:
        pass
    log('新建世界 %s seed=%s', WORLD, SEED)
    http('/api/game/create', {'name': WORLD, 'seed': str(SEED),
                              'gamemode': 'creative', 'worldType': 'normal'}, timeout=180)
    time.sleep(3)
    pcmd('worldbox enter')
    time.sleep(3)
    pcmd('worldbox sim speed 0')
    pcmd('worldbox setup three %d' % SEED)
    wait_line(re.compile(r'setup three 完成'), 600, 'setup three 完成')
    pcmd('worldbox sim speed 0')
    log('setup three 完成')
    tail = read_tail()
    anchors = [(int(m.group(5)), int(m.group(6))) for m in THREE_LINE.finditer(tail)]
    polity = 1
    pol = re.search(r'setup three：王国 #(\d+)', tail)
    if pol:
        polity = int(pol.group(1))
    for m in CITY_LINE.finditer(tail):
        pt = (int(m.group(2)), int(m.group(3)))
        if pt not in anchors:
            anchors.append(pt)
    log('已有城 %d 座，王国 #%d', len(anchors), polity)
    found_line = None
    spot = None
    tried = 0
    for cand in spot_candidates(anchors):
        tried += 1
        n0 = len(FOUND_OK.findall(read_tail()))
        pcmd('worldbox sim city found %d %d %d %d' % (cand[0], cand[1], polity, CITY_POP))
        deadline = time.time() + 1.8
        line = None
        while time.time() < deadline:
            fresh = [ln for ln in read_tail().splitlines() if 'sim city found: ' in ln and FOUND_OK.search(ln)]
            if len(fresh) > n0:
                line = fresh[-1].strip()
                break
            time.sleep(0.15)
        if line:
            spot = cand
            found_line = line
            break
    if not found_line:
        raise SystemExit('试了 %d 个候选点都落城失败' % tried)
    log('落城成功（第 %d 个候选点 %s）：%s', tried, spot, found_line)
    pcmd('worldbox sim speed 0')
    cid_m = FOUND_OK.search(found_line)
    city_id = int(cid_m.group(1)) if cid_m else 0
    at_m = re.search(r'@(-?\d+),(-?\d+)', found_line)
    if at_m:
        spot = (int(at_m.group(1)), int(at_m.group(2)))
    log('新城 #%d @%s', city_id, spot)

    # 等建造器把 CityLayout.Plan 铺满（CityPlan 的路网/城墙/临街房都在里面）
    deadline = time.time() + WAIT_GROW
    final = None
    while time.time() < deadline:
        parsed = parse_reading(latest_growth_line(city_id))
        if parsed and parsed['total'] > 0 and parsed['placed'] == parsed['total'] \
                and parsed['house'] >= 0.99 and parsed['road'] >= 0.99 and parsed['wall'] >= 0.99:
            final = parsed
            break
        time.sleep(0.6)
    if final is None:
        final = parse_reading(latest_growth_line(city_id)) or {}
    log('铺设读数：%s', final)

    pcmd('worldbox build info %d' % city_id)
    time.sleep(1.2)
    info_line = None
    for line in read_tail().splitlines():
        if 'build info:' in line:
            info_line = line.strip()
    base_y = SEA_LEVEL
    if info_line:
        m = INFO_HOUSE_Y.search(info_line)
        if m:
            base_y = int(m.group(1))
    log('机位基准地面 y=%d（build info: %s）', base_y, info_line)

    def take(name, cam, tries=3):
        stats = {'error': 'shot-failed'}
        for attempt in range(tries):
            tp(cam['x'], cam['y'], cam['z'], cam['yaw'], cam['pitch'])
            time.sleep(2.6)
            path = os.path.join(SHOT_DIR, name)
            try:
                size = shot_to(path)
            except Exception as exc:
                log('%s 第 %d 次拍图失败：%s', name, attempt + 1, exc)
                time.sleep(1.0)
                continue
            stats = png_stats(path)
            log('%s 第 %d 次：%d 字节 stats=%s', name, attempt + 1, size, stats)
            if size >= 120000 and stats.get('non_black', 0) >= 0.35:
                stats['file'] = name
                stats['camera'] = cam
                stats['attempts'] = attempt + 1
                return stats
        stats['file'] = name
        stats['camera'] = cam
        stats['attempts'] = tries
        return stats

    overview_cam = {'x': spot[0] + 18.0, 'y': base_y + 78.0, 'z': spot[1] - 104.0, 'yaw': 10.0, 'pitch': 44.0}
    street_cam = {'x': spot[0] + 0.5, 'y': base_y + 5.0, 'z': spot[1] + 34.0, 'yaw': 180.0, 'pitch': 6.0}
    shots = []
    shots.append(take('city-plan-overview.png', overview_cam))
    shots.append(take('city-plan-street.png', street_cam))

    pcmd('worldbox build status')
    time.sleep(1.2)
    ledger = None
    for line in read_tail().splitlines():
        if 'build status:' in line:
            ledger = line.strip()
    report = {
        'scene': 'worldbox/city-plan',
        'world': WORLD,
        'seed': SEED,
        'population': CITY_POP,
        'found': found_line,
        'city_id': city_id,
        'spot': list(spot),
        'base_y': base_y,
        'growth_final': final,
        'growth_final_line': latest_growth_line(city_id),
        'build_info_line': info_line,
        'ledger_line': ledger,
        'shots': shots,
    }
    for target in (os.path.join(SHOT_DIR, 'readings.json'), os.path.join(OUT, 'readings.json')):
        with open(target, 'w', encoding='utf-8') as handle:
            json.dump(report, handle, ensure_ascii=False, indent=1)
    log('两张图拍完，readings.json 已落档')
    return 0


if __name__ == '__main__':
    sys.exit(main())
