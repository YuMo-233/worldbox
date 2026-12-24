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
CITY_POP_T1 = int(os.environ.get('CITY_PLAN_POP_T1', '40'))
CITY_POP_T4 = int(os.environ.get('CITY_PLAN_POP_T4', '900'))
# Item 448：tier4 城接入 ArchiGenX 后生成 32 栋要 ~80s、铺满再 ~30s，45s 等不到判据行。
WAIT_GROW = float(os.environ.get('CITY_PLAN_WAIT', '240'))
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
FIRST_HOUSE = re.compile(
    r'首栋房 (\d+)×(\d+) 在 \((-?\d+),(-?\d+)\)，屋心 \((-?\d+),(-?\d+)\) 地面 y=(-?\d+)，门朝 (\w+)')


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
    cmd = 'execute as @a at @s run tp @s %.2f %.2f %.2f %.1f %.1f' % (x, y, z, yaw, pitch)
    pcmd(cmd)
    time.sleep(1.0)
    pcmd(cmd)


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
    for radius in (230, 250, 270, 290):
        for deg in range(0, 360, 15):
            rad = math.radians(deg)
            x = int(round(cx + radius * math.cos(rad)))
            z = int(round(cz + radius * math.sin(rad)))
            if x < BOUND_MIN or x > BOUND_MAX or z < BOUND_MIN or z > BOUND_MAX:
                continue
            if all(math.hypot(x - ax, z - az) >= 260.0 for ax, az in anchors):
                out.append((x, z))
    if not out:
        raise SystemExit('找不到离已有城 260 格以上的空位')
    return out


def load_png(path):
    data = open(path, 'rb').read()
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
    return width, height, bpp, rows


def built_pixel(r, g, b):
    lum = (r * 299 + g * 587 + b * 114) // 1000
    if lum < 22:
        return False
    if g > r + 12 and g > b + 18:
        return False
    if b > r + 15 and b > g + 5:
        return False
    return True


def shape_stats(path, baseline=None):
    """城市轮廓像素统计：优先与「建城前同机位底图」逐像素做差，取新增人工方块；否则按颜色兜底。"""
    try:
        width, height, bpp, rows = load_png(path)
    except Exception:
        return {}
    base_rows = None
    if baseline:
        try:
            bw0, bh0, bpp0, base_rows = load_png(baseline)
            if (bw0, bh0) != (width, height):
                base_rows = None
        except Exception:
            base_rows = None
    mask = bytearray(width * height)
    minx, miny, maxx, maxy = width, height, -1, -1
    count = 0
    # 俯视机位（pitch 90）画面全是地面，没有远景地平线带；只裁掉底部 85 行聊天字/提示行。
    for y in range(24, max(25, height - 85)):
        line = rows[y]
        base = y * width
        brow = base_rows[y] if base_rows is not None else None
        bpp0 = bpp if brow is None else (3 if len(brow) == width * 3 else bpp)
        for x in range(0, width):
            i = x * bpp
            if brow is not None:
                j = x * bpp0
                dr = abs(line[i] - brow[j])
                dg = abs(line[i + 1] - brow[j + 1])
                db = abs(line[i + 2] - brow[j + 2])
                if dr + dg + db < 36:
                    continue
            elif not built_pixel(line[i], line[i + 1], line[i + 2]):
                continue
            mask[base + x] = 1
            count += 1
            if x < minx:
                minx = x
            if x > maxx:
                maxx = x
            if y < miny:
                miny = y
    # 只量「城市本体的连通道路/建筑格」的 bbox，不被远景噪声污染：
    # 俯视俯瞰里城市是一块连通的人工方块（房子经路网连成一整片），而雾边界的
    # 远处精灵是城外 69~93 格的灰色细条（实测 ≤ 300 px），两者不相连、各自成片。
    # 取面积最大的连通片作城市本体，其 bbox 才反映真实城宽；若把所有 ≥200px 片取并集，
    # 那些雾边界细条会把 tier1 的 bbox 撑到整帧宽（641 px），让 tier4≥2×tier1 的
    # 城市体量对比变成噪声反推的几何巧合（假红）。实测 tier1 主片 20801 px、
    # tier4 主片 128196 px，次大的雾边界碎块 ≤ 300 px，最大片稳定就是城市。
    seen = bytearray(width * height)
    keep = bytearray(width * height)
    largest = []
    for start in range(width * height):
        if not mask[start] or seen[start]:
            continue
        comp = [start]
        seen[start] = 1
        head = 0
        while head < len(comp):
            p = comp[head]
            head += 1
            py = p // width
            px = p - py * width
            if px > 0 and mask[p - 1] and not seen[p - 1]:
                seen[p - 1] = 1
                comp.append(p - 1)
            if px + 1 < width and mask[p + 1] and not seen[p + 1]:
                seen[p + 1] = 1
                comp.append(p + 1)
            if py > 0 and mask[p - width] and not seen[p - width]:
                seen[p - width] = 1
                comp.append(p - width)
            if py + 1 < height and mask[p + width] and not seen[p + width]:
                seen[p + width] = 1
                comp.append(p + width)
        if len(comp) >= 200 and len(comp) > len(largest):
            largest = comp
    # 只把最大连通片（城市本体）标进 keep；雾边界细条、散房城残影不再计入 bbox。
    for p in largest:
        keep[p] = 1
    count = 0
    minx, miny, maxx, maxy = width, height, -1, -1
    for y in range(height):
        base = y * width
        for x in range(width):
            if not keep[base + x]:
                continue
            count += 1
            if x < minx:
                minx = x
            if x > maxx:
                maxx = x
            if y < miny:
                miny = y
            if y > maxy:
                maxy = y
    mask = keep
    if count < 50 or maxx < minx:
        return {'built': count}
    bw = maxx - minx + 1
    bh = maxy - miny + 1
    bbox_area = bw * bh
    cw = max(4, int(bw * 0.18))
    ch = max(4, int(bh * 0.18))
    corners = [(minx, miny), (maxx - cw, miny), (minx, maxy - ch), (maxx - cw, maxy - ch)]
    corner_sum = 0
    for cx0, cy0 in corners:
        c = 0
        for y in range(cy0, min(cy0 + ch, height)):
            base = y * width
            for x in range(cx0, min(cx0 + cw, width)):
                if mask[base + x]:
                    c += 1
        corner_sum += c / max(1, cw * ch)
    cw2 = max(4, int(bw * 0.36))
    ch2 = max(4, int(bh * 0.36))
    cx0 = minx + (bw - cw2) // 2
    cy0 = miny + (bh - ch2) // 2
    center = 0
    for y in range(cy0, min(cy0 + ch2, height)):
        base = y * width
        for x in range(cx0, min(cx0 + cw2, width)):
            if mask[base + x]:
                center += 1
    center_density = center / max(1, cw2 * ch2)
    return {
        'built': count,
        'bbox': [minx, miny, bw, bh],
        'fill': round(count / max(1, bbox_area), 4),
        'corner_mean': round(corner_sum / 4.0, 4),
        'center_density': round(center_density, 4),
    }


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
    # 相机要旁观者模式才不飘（创造飞行会往下掉）；时间/天气按沙盘维度钉死，避免昼夜差分
    pcmd('gamemode spectator Dev')
    pcmd('execute in worldbox:sandbox run gamerule doDaylightCycle false')
    pcmd('execute in worldbox:sandbox run gamerule doWeatherCycle false')
    pcmd('worldbox setup three %d' % SEED)
    wait_line(re.compile(r'setup three 完成'), 600, 'setup three 完成')
    pcmd('worldbox sim speed 0')
    pcmd('execute in worldbox:sandbox run gamerule doDaylightCycle false')
    pcmd('execute in worldbox:sandbox run gamerule doWeatherCycle false')
    pcmd('execute in worldbox:sandbox run time set 6000')
    pcmd('execute in worldbox:sandbox run weather clear')
    pcmd('worldbox ui labels on')
    pcmd('worldbox ui hud off')
    pcmd('worldbox ui panel off')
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
    def found_city(pop, anchors, tag, pre=None):
        for cand in spot_candidates(anchors):
            if pre is not None:
                pre(cand)
            n0 = len(FOUND_OK.findall(read_tail()))
            pcmd('worldbox sim city found %d %d %d %d' % (cand[0], cand[1], polity, pop))
            deadline = time.time() + 2.0
            line = None
            while time.time() < deadline:
                fresh = [ln for ln in read_tail().splitlines()
                         if 'sim city found: ' in ln and FOUND_OK.search(ln)]
                if len(fresh) > n0:
                    line = fresh[-1].strip()
                    break
                time.sleep(0.15)
            if line:
                cid = int(FOUND_OK.search(line).group(1))
                at = re.search(r'@(-?\d+),(-?\d+)', line)
                spot = (int(at.group(1)), int(at.group(2))) if at else cand
                log('%s 落城成功：%s', tag, line)
                anchors.append(spot)
                return cid, spot, line
        raise SystemExit('%s 落城失败（试遍候选点）' % tag)

    def wait_growth(cid):
        deadline = time.time() + WAIT_GROW
        final = None
        while time.time() < deadline:
            parsed = parse_reading(latest_growth_line(cid))
            if parsed and parsed['total'] > 0 and parsed['placed'] == parsed['total'] \
                    and parsed['house'] >= 0.99 and parsed['road'] >= 0.99 and parsed['wall'] >= 0.99:
                final = parsed
                break
            time.sleep(0.6)
        if final is None:
            final = parse_reading(latest_growth_line(cid)) or {}
        pcmd('worldbox sim speed 0')
        return final

    def overview_cam_for(spot):
        # 机位用绝对高度，建城前后完全一致，才能拿建城前底图做像素差分
        # 机位钉在 y=190：云层在 y≈192，机位必须在云下，否则云块盖住城。
        # 俯角 90°：镜头正对城心垂直向下，城心恒在帧中心，不依赖地面高度估算透视偏移。
        # 高差 ~120 时半高 ≈ 120*tan(35°) ≈ 84 格：tier4（含农田半径 ~106）竖直略出帧，
        # 城墙本体（半径 62）稳在帧内；tier1（半径 ~11）只有 ~70 px 宽，靠像素面积比区分。
        # 画面全是地面、没有地平线与天空，野生城（候选点 ≥260 格外）不会入镜。
        return {'x': float(spot[0]), 'y': 190.0, 'z': float(spot[1]),
                'yaw': 0.0, 'pitch': 90.0}

    def take(name, cam, tries=3, baseline=None):
        stats = {'error': 'shot-failed'}
        for attempt in range(tries):
            pcmd('execute in worldbox:sandbox run time set 6000')
            pcmd('execute in worldbox:sandbox run weather clear')
            pcmd('worldbox ui hud off')
            pcmd('worldbox ui panel off')
            tp(cam['x'], cam['y'], cam['z'], cam['yaw'], cam['pitch'])
            time.sleep(3.4)
            path = os.path.join(SHOT_DIR, name)
            try:
                size = shot_to(path)
            except Exception as exc:
                log('%s 第 %d 次拍图失败：%s', name, attempt + 1, exc)
                time.sleep(1.0)
                continue
            stats = png_stats(path)
            stats['shape'] = shape_stats(path, baseline)
            log('%s 第 %d 次：%d 字节 stats=%s', name, attempt + 1, size, stats)
            shape_ok = baseline is None or stats.get('shape', {}).get('built', 0) >= 1200
            if size >= 30000 and stats.get('non_black', 0) >= 0.35 and shape_ok:
                stats['file'] = name
                stats['camera'] = cam
                stats['attempts'] = attempt + 1
                return stats
        stats['file'] = name
        stats['camera'] = cam
        stats['attempts'] = tries
        return stats

    def house_cam(h, kind='house'):
        # Item 448：按首栋房「门朝」摆近景机位——门所朝方向后退、抬高看屋心（门朝 = 从房屋指向街道）。
        # 3.2 格高时门口村民会把画面挡满；抬到 6.5 格又可能掉进树冠，故一轮拍三个候选：
        #   house      低位斜视（后退 w+5 格、抬高 6.5 格）
        #   house-high 高位斜视（后退 w+7 格、抬高 16 格，俯角按几何算）
        #   house-top  正上方俯拍（抬高 26 格、pitch 90，避树冠最稳）
        vec = {'north': (0, -1), 'south': (0, 1), 'east': (1, 0), 'west': (-1, 0)}
        dx, dz = vec[h['facing'].lower()]
        cx, cz = h['cx'] + 0.5, h['cz'] + 0.5
        if kind == 'top':
            return {'x': round(cx, 2), 'y': float(h['floor_y']) + 26.0,
                    'z': round(cz, 2), 'yaw': 0.0, 'pitch': 90.0}
        dist = (h['w'] + 5.0) if kind == 'house' else (h['w'] + 7.0)
        lift = 6.5 if kind == 'house' else 16.0
        cam = {'x': round(cx + dx * dist, 2), 'y': float(h['floor_y']) + lift,
               'z': round(cz + dz * dist, 2)}
        ddx, ddz = cx - cam['x'], cz - cam['z']
        dy = h['floor_y'] + 2.2 - cam['y']
        cam['yaw'] = round(math.degrees(math.atan2(ddz, ddx)) - 90.0, 1)
        cam['pitch'] = round(-math.degrees(math.atan2(dy, math.hypot(ddx, ddz))), 1)
        return cam

    cities = []
    for tag, pop in (('tier1', CITY_POP_T1), ('tier4', CITY_POP_T4)):
        def _pre(cand, _tag=tag):
            take('city-plan-%s-baseline.png' % _tag, overview_cam_for(cand), tries=1)
            log('%s 建城前底图已拍 @%s', _tag, cand)
        cid, spot, line = found_city(pop, anchors, tag, pre=_pre)
        pcmd('worldbox sim speed 0')
        final = wait_growth(cid)
        log('%s 铺设读数：%s', tag, final)
        pcmd('worldbox build info %d' % cid)
        time.sleep(1.2)
        info_line = None
        for ln in read_tail().splitlines():
            if 'build info:' in ln:
                info_line = ln.strip()
        base_y = SEA_LEVEL
        if info_line:
            m = INFO_HOUSE_Y.search(info_line)
            if m:
                base_y = int(m.group(1))
        log('%s #%d @%s 机位基准 y=%d', tag, cid, spot, base_y)
        first_house = None
        if info_line:
            mf = FIRST_HOUSE.search(info_line)
            if mf:
                first_house = {'w': int(mf.group(1)), 'd': int(mf.group(2)),
                               'min_x': int(mf.group(3)), 'min_z': int(mf.group(4)),
                               'cx': int(mf.group(5)), 'cz': int(mf.group(6)),
                               'floor_y': int(mf.group(7)), 'facing': mf.group(8)}
        cities.append({
            'tag': tag, 'pop': pop, 'city_id': cid, 'spot': list(spot),
            'found': line, 'base_y': base_y,
            'growth_final': final,
            'growth_final_line': latest_growth_line(cid),
            'build_info_line': info_line,
            'first_house': first_house,
        })

    shots = []
    for c in cities:
        tag = c['tag']
        cx0, cz0 = c['spot']
        # 两座城用同一套绝对机位与比例尺，像素面积可直接对比
        overview_cam = overview_cam_for(c['spot'])
        street_cam = {'x': cx0 + 0.5, 'y': c['base_y'] + 5.0, 'z': cz0 + 30.0,
                      'yaw': 180.0, 'pitch': 6.0}
        baseline = os.path.join(SHOT_DIR, 'city-plan-%s-baseline.png' % tag)
        ov = take('city-plan-%s-overview.png' % tag, overview_cam, baseline=baseline)
        st = take('city-plan-%s-street.png' % tag, street_cam)
        shots.append(ov)
        shots.append(st)
        fh = c.get('first_house')
        if fh:
            for kind, suffix in (('house', ''), ('high', '-high'), ('top', '-top')):
                shots.append(take('city-plan-%s-house%s.png' % (tag, suffix), house_cam(fh, kind)))
        if tag == 'tier4':
            # Item 448：斜俯视远景，机位沿用 build-grow 已验收的 (海平面+30 高、后退 55 格、俯角 25°)
            distant_cam = {'x': float(cx0), 'y': float(SEA_LEVEL) + 30.0,
                           'z': float(cz0) - 55.0, 'yaw': 0.0, 'pitch': 25.0}
            shots.append(take('city-plan-tier4-distant.png', distant_cam))

    pcmd('worldbox build status')
    time.sleep(1.2)
    ledger = None
    for ln in read_tail().splitlines():
        if 'build status:' in ln:
            ledger = ln.strip()
    report = {
        'scene': 'worldbox/city-plan',
        'world': WORLD,
        'seed': SEED,
        'cities': cities,
        'ledger_line': ledger,
        'shots': shots,
    }
    for target in (os.path.join(SHOT_DIR, 'readings.json'), os.path.join(OUT, 'readings.json')):
        with open(target, 'w', encoding='utf-8') as handle:
            json.dump(report, handle, ensure_ascii=False, indent=1)
    log('图拍完（%d 张），readings.json 已落档', len(shots))
    return 0


if __name__ == '__main__':
    sys.exit(main())
