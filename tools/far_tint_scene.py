#!/usr/bin/env python3
"""Item 372 云端场景：远景草地群系染色。

流程：新建世界 → 进沙盘 → 清干净 HUD/面板 → 选两块纯草斑块(按 patchNoise 哈希对齐)
→ sculpt flatten + raise/lower 到 topSolid=70 → 清空上方并铺 grass_block →
对 B 区 /fillbiome desert（y 32..127 覆盖原始高度）→ /worldbox far-tint reload 重采并重发高度图
→ 拍近景草地表面(plains)与两张远景俯瞰(plains 区/desert 区) → 计算区域平均 RGB 写 readings.json。
图只落盘不回看；判据交给 far-tint-gate.py。
"""
import json
import os
import re
import struct
import sys
import time
import urllib.request
import zlib

PORT = int(os.environ.get('VB_PORT', '25599'))
BASE = 'http://127.0.0.1:%d' % PORT
OUT = os.environ.get('VB_OUT_DIR', 'build/cloud-far-tint')
SHOT_DIR = os.environ.get('VB_SHOT_DIR', os.path.join(OUT, 'shots'))
LOG_PATH = os.environ.get('VB_RUN_LOG', 'run/client.log')
WORLD = os.environ.get('FAR_TINT_WORLD', 'far-tint')
SEED = int(os.environ.get('FAR_TINT_SEED', '20261218'))

# 纯草斑块（16x16 对齐）：四个 patchNoise 角点 hash 均 < 0.405 < 0.42 => GRASS；
# 且 n00≈0.39 => 太阳因子 sun=0.88+0.24*n00≈0.974（接近 1，远景不过亮/不过暗）。
PATCH_A = (384, 144)   # px=24, pz=9, n00=0.393 sun=0.9743
PATCH_B = (752, 752)   # px=47, pz=47, n00=0.402 sun=0.9764
TARGET_TOP = 70
FLAT_RADIUS = 12       # 圆覆盖 16x16 斑块（半对角 11.3）
PROBE_R = 7            # 探针正方形 15x15 全落在斑块内
PROBE_CELLS = (2 * PROBE_R + 1) ** 2
SEA_LEVEL = 66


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


def read_tail(nbytes=900000):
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


def shot_to(path):
    parent = os.path.dirname(path)
    if parent:
        os.makedirs(parent, exist_ok=True)
    blob = http('/api/screen/shot', raw=True, timeout=120)
    with open(path, 'wb') as handle:
        handle.write(blob)
    return len(blob)


def decode_png(path):
    data = open(path, 'rb').read()
    if data[:8] != b'\x89PNG\r\n\x1a\n':
        raise ValueError('not-png')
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
        raise ValueError('unsupported png bitdepth=%d colortype=%d' % (bitdepth, colortype))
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
        rows.append(bytes(line))
        prev = line
    return width, height, bpp, rows, len(data)


def region_stats(path, box):
    width, height, bpp, rows, nbytes = decode_png(path)
    x0, y0, x1, y1 = box
    x0 = max(0, x0); y0 = max(0, y0); x1 = min(width, x1); y1 = min(height, y1)
    rs = gs = bs = n = 0
    for y in range(y0, y1):
        line = rows[y]
        for x in range(x0, x1):
            i = x * bpp
            rs += line[i]; gs += line[i + 1]; bs += line[i + 2]; n += 1
    rgb = [round(rs / max(1, n), 2), round(gs / max(1, n), 2), round(bs / max(1, n), 2)]
    return {'rgb': rgb, 'pixels': n, 'box': [x0, y0, x1, y1], 'png_size': [width, height], 'bytes': nbytes}


def frame_stats(path):
    width, height, bpp, rows, nbytes = decode_png(path)
    step = max(1, height // 180)
    total = nonblack = lum_sum = 0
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
    return {'width': width, 'height': height, 'non_black': round(nonblack / max(1, total), 4),
            'mean_lum': round(lum_sum / max(1, total), 2), 'color_buckets': len(colors), 'bytes': nbytes}


PROBE_KV = re.compile(r'([A-Za-z_]+)=([^\s]+)')


def parse_probe(line):
    out = {}
    for key, val in PROBE_KV.findall(line):
        if val.startswith('#'):
            out[key] = val
        elif val.startswith('('):
            out[key] = val
        else:
            try:
                out[key] = int(val)
            except ValueError:
                out[key] = val
    return out


def probe(label, cx, cz):
    pcmd('worldbox far-tint probe %d %d %d %s' % (cx, cz, PROBE_R, label))
    pat = re.compile(r'\[far-tint\] probe label=' + re.escape(label) + r'\s.*')
    deadline = time.time() + 10
    while time.time() < deadline:
        tail = read_tail()
        hits = pat.findall(tail) if tail else []
        if hits:
            raw = hits[-1].strip()
            return raw, parse_probe(raw)
        time.sleep(0.3)
    raise SystemExit('等不到探针日志：%s' % label)


def sculpt_to(cx, cz, top, pre_line):
    pcmd('worldbox sculpt at %d %d flatten %d 1' % (cx, cz, FLAT_RADIUS))
    time.sleep(1.0)
    diff = TARGET_TOP - top
    mode = 'raise' if diff > 0 else 'lower'
    remain = abs(diff)
    while remain > 0:
        step = min(32, remain)
        pcmd('worldbox sculpt at %d %d %s %d %d' % (cx, cz, mode, FLAT_RADIUS, step))
        remain -= step
        time.sleep(0.6)
    if diff == 0:
        log('中心已在目标高度 top=%d，只 flatten', top)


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
    pcmd('gamemode spectator @s')
    pcmd('worldbox ui hud off')
    pcmd('worldbox ui panel off')
    pcmd('execute in worldbox:sandbox run time set 6000')
    pcmd('execute in worldbox:sandbox run weather clear')
    pcmd('execute in worldbox:sandbox run gamerule doDaylightCycle false')
    pcmd('execute in worldbox:sandbox run gamerule doWeatherCycle false')
    log('沙盘干净帧设置完成')

    probes_raw = []
    probes = {}
    patches = {}
    for tag, (x0, z0) in (('A', PATCH_A), ('B', PATCH_B)):
        cx = x0 + 8
        cz = z0 + 8
        patches[tag] = {'origin': [x0, z0], 'center': [cx, cz]}
        log('斑块 %s 处理中 @%d,%d', tag, cx, cz)
        tp(cx + 0.5, 84.0, cz + 0.5, 180, 40)
        time.sleep(2.0)
        raw_pre, pre = probe('%s_pre' % tag, cx, cz)
        probes_raw.append(raw_pre); probes['%s_pre' % tag] = pre
        sculpt_to(cx, cz, pre['centerTop'], raw_pre)
        ok = False
        wait_raw = None
        for i in range(40):
            raw_w, d = probe('%s_wait%d' % (tag, i), cx, cz)
            wait_raw = raw_w
            if d.get('minTop') == TARGET_TOP and d.get('maxTop') == TARGET_TOP and d.get('grass') == PROBE_CELLS:
                ok = True
                probes['%s_post' % tag] = d
                probes_raw.append(raw_w)
                break
            time.sleep(0.8)
        if not ok:
            probes_raw.append(wait_raw or '')
            raise SystemExit('斑块 %s 未到目标高度/纯草：%s' % (tag, wait_raw))
        log('斑块 %s 高度到位：%s', tag, wait_raw)
        pcmd('execute in worldbox:sandbox run fill %d 71 %d %d 79 %d minecraft:air' % (x0, z0, x0 + 15, z0 + 15))
        pcmd('execute in worldbox:sandbox run fill %d %d %d %d %d %d minecraft:grass_block' % (x0, TARGET_TOP, z0, x0 + 15, TARGET_TOP, z0 + 15))
        time.sleep(0.8)

    log('对斑块 B 填沙漠群系…')
    bx, bz = PATCH_B
    tp(bx + 8.5, 90.0, bz + 8.5, 180, 40)
    time.sleep(1.5)
    # y=32..127 共 96 层：覆盖原始高度图所有可能 top（40..95），体积 16*16*96=24576 <= 32768
    pcmd('execute in worldbox:sandbox run fillbiome %d 32 %d %d 127 %d minecraft:desert' % (bx, bz, bx + 15, bz + 15))
    time.sleep(1.0)
    pcmd('worldbox far-tint reload')
    m = wait_line(re.compile(r'\[far-tint\] reload size=\d+ rawBytes=\d+ compressedBytes=\d+ parts=\d+'), 30, 'far-tint reload')
    reload_line = m.group(0)
    log('重采完成：%s', reload_line)
    time.sleep(2.0)

    for tag, (x0, z0) in (('A', PATCH_A), ('B', PATCH_B)):
        raw_post, post = probe('%s_final' % tag, x0 + 8, z0 + 8)
        probes_raw.append(raw_post); probes['%s_final' % tag] = post

    log('拍近景草地表面（plains 斑块 A）…')
    ax, az = PATCH_A
    tp(ax + 8.5, 76.0, az + 8.5, 180, 89)
    time.sleep(3.5)
    near_path = os.path.join(SHOT_DIR, 'far-tint-near.png')
    shot_to(near_path)
    time.sleep(0.6)

    log('拍远景俯瞰 plains 斑块 A…')
    tp(ax + 8.5, 430.0, az + 8.5 + 6.27, 180, 89)
    time.sleep(3.5)
    far_a_path = os.path.join(SHOT_DIR, 'far-tint-far-plains.png')
    shot_to(far_a_path)
    time.sleep(0.6)

    log('拍远景俯瞰 desert 斑块 B…')
    tp(bx + 8.5, 430.0, bz + 8.5 + 6.27, 180, 89)
    time.sleep(3.5)
    far_b_path = os.path.join(SHOT_DIR, 'far-tint-far-desert.png')
    shot_to(far_b_path)

    nw = nh = 0
    for p in (near_path, far_a_path, far_b_path):
        if not os.path.exists(p) or os.path.getsize(p) < 1000:
            raise SystemExit('截图缺失或过小：%s' % p)
    width, height, _, _, _ = decode_png(near_path)
    near_box = (width // 2 - 120 - 30, height // 2 - 40 - 20, width // 2 - 120 + 30, height // 2 - 40 + 20)
    fw, fh, _, _, _ = decode_png(far_a_path)
    far_box = (fw // 2 - 5, fh // 2 - 5, fw // 2 + 5, fh // 2 + 5)
    near_stats = region_stats(near_path, near_box)
    far_a_stats = region_stats(far_a_path, far_box)
    far_b_stats = region_stats(far_b_path, far_box)

    report = {
        'world': WORLD,
        'seed': SEED,
        'sea_level': SEA_LEVEL,
        'patches': patches,
        'probe_cells': PROBE_CELLS,
        'probes': probes,
        'probes_raw': probes_raw,
        'reload_line': reload_line,
        'shots': {
            'near': frame_stats(near_path),
            'far_plains': frame_stats(far_a_path),
            'far_desert': frame_stats(far_b_path),
        },
        'regions': {
            'near_grass': near_stats,
            'far_plains': far_a_stats,
            'far_desert': far_b_stats,
        },
    }
    for path in (os.path.join(SHOT_DIR, 'readings.json'), os.path.join(OUT, 'readings.json')):
        with open(path, 'w', encoding='utf-8') as handle:
            json.dump(report, handle, ensure_ascii=False, indent=2)
    log('近景草地平均 RGB=%s', near_stats['rgb'])
    log('远景 plains 平均 RGB=%s', far_a_stats['rgb'])
    log('远景 desert 平均 RGB=%s', far_b_stats['rgb'])
    log('readings 已写：%s', os.path.join(OUT, 'readings.json'))


if __name__ == '__main__':
    main()
