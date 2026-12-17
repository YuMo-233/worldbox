#!/usr/bin/env python3
"""Item 372 P4 门禁：后期质感层三条数值判据，直接读 shots/ 里两张 PNG。

判据（写死）：
  1) 暗角：四角各 8×8 区域的平均亮度 ≤ 中心 40×40 区域平均亮度的 85%（平静帧）
  2) 亮像素（亮度 ≥ 220）像素数：交战帧 > 平静帧
  3) 平均亮度：交战帧 − 平静帧 ≥ +10
读取环境变量 VB_SHOT_DIR（默认 build/cloud-post-fx/shots）。
"""
import json
import os
import struct
import sys
import zlib

SHOT_DIR = os.environ.get('VB_SHOT_DIR', 'build/cloud-post-fx/shots')


def log(msg, *args):
    print(msg % args if args else msg, flush=True)


def decode(path):
    data = open(path, 'rb').read()
    assert data[:8] == b'\x89PNG\r\n\x1a\n', '不是 PNG: %s' % path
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
        raise SystemExit('不支持的 PNG 格式 bitdepth=%s colortype=%s' % (bitdepth, colortype))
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
                pa = abs(p - a)
                pb = abs(p - b)
                pc = abs(p - c)
                pr = a if (pa <= pb and pa <= pc) else (b if pb <= pc else c)
                line[i] = (line[i] + pr) & 0xFF
        rows.append(line)
        prev = line
    return width, height, bpp, rows


def _lum(row, x, bpp):
    i = x * bpp
    return (row[i] * 299 + row[i + 1] * 587 + row[i + 2] * 114) // 1000


def frame_stats(path):
    width, height, bpp, rows = decode(path)
    total = 0
    lum_sum = 0
    bright = 0
    for y in range(height):
        row = rows[y]
        for x in range(width):
            lv = _lum(row, x, bpp)
            total += 1
            lum_sum += lv
            if lv >= 220:
                bright += 1
    mean = lum_sum / max(1, total)

    def block_avg(x0, y0, bw, bh):
        s = 0
        n = 0
        for y in range(y0, y0 + bh):
            row = rows[y]
            for x in range(x0, x0 + bw):
                s += _lum(row, x, bpp)
                n += 1
        return s / max(1, n)

    c = 8
    corners = [
        block_avg(0, 0, c, c),
        block_avg(width - c, 0, c, c),
        block_avg(0, height - c, c, c),
        block_avg(width - c, height - c, c, c),
    ]
    corner_avg = sum(corners) / 4.0
    cx = (width - 40) // 2
    cy = (height - 40) // 2
    center_avg = block_avg(cx, cy, 40, 40)
    return {
        'path': path,
        'width': width,
        'height': height,
        'mean_lum': round(mean, 2),
        'bright': bright,
        'corner_avg': round(corner_avg, 2),
        'center_avg': round(center_avg, 2),
        'vignette_ratio': round(corner_avg / max(1e-6, center_avg), 4),
    }


def main():
    calm_path = os.path.join(SHOT_DIR, 'postfx-calm.png')
    battle_path = os.path.join(SHOT_DIR, 'postfx-battle.png')
    readings_path = os.path.join(SHOT_DIR, 'readings.json')
    fails = []
    for p in (calm_path, battle_path):
        if not os.path.isfile(p):
            fails.append('缺图: %s' % p)
    if fails:
        for f in fails:
            log('post-fx 判据：%s', f)
        log('post-fx verdict=FAIL')
        return 1
    calm = frame_stats(calm_path)
    battle = frame_stats(battle_path)
    if os.path.isfile(readings_path):
        with open(readings_path, encoding='utf-8') as fh:
            readings = json.load(fh)
    else:
        readings = {}
    cam_ok = readings.get('same_camera', True)
    log('post-fx 图像：平静帧 %dx%d 均值=%.2f 亮像素=%d | 交战帧 均值=%.2f 亮像素=%d',
        calm['width'], calm['height'], calm['mean_lum'], calm['bright'],
        battle['mean_lum'], battle['bright'])
    log('post-fx 判据1 暗角：四角8x8均值=%.2f 中心40x40均值=%.2f 比值=%.4f（要 ≤0.85）',
        calm['corner_avg'], calm['center_avg'], calm['vignette_ratio'])
    if calm['vignette_ratio'] > 0.85:
        fails.append('暗角比值 %.4f > 0.85' % calm['vignette_ratio'])
    log('post-fx 判据2 亮像素(≥220)：交战帧=%d 平静帧=%d（要 交战帧 > 平静帧）',
        battle['bright'], calm['bright'])
    if not battle['bright'] > calm['bright']:
        fails.append('亮像素 交战帧 %d 不大于 平静帧 %d' % (battle['bright'], calm['bright']))
    dmean = battle['mean_lum'] - calm['mean_lum']
    log('post-fx 判据3 均值亮度差：交战帧 − 平静帧 = %+.2f（要 ≥ +10）', dmean)
    if dmean < 10.0:
        fails.append('均值亮度差 %+.2f < +10' % dmean)
    if not cam_ok:
        fails.append('两张图不是同机位')
    if fails:
        for f in fails:
            log('post-fx 失败项：%s', f)
        log('post-fx verdict=FAIL')
        return 1
    log('post-fx verdict=PASS')
    return 0


if __name__ == '__main__':
    sys.exit(main())
