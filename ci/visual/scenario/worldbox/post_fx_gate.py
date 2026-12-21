#!/usr/bin/env python3
"""Item 372 P4 门禁：后期质感层数值判据（白色暗角版），直接读 shots/ 里两张 PNG。

判据（写死）：
  0) 后期链（后加，排最前）：客户端日志（VB_RUN_LOG）必须含 [postfx] chain=ok ——
     PostFxLayer 建链成功的语义断言（光量亮度证不出后期层在跑）。
  1) 暗角（同机位同帧、后期开/关对照）：四角各 8×8 的 (开/关) 亮度比 ≤ 0.80
     （理论 ~0.64，留余量）；另要求暗角是径向的：四角(开/关)比值须比中心(开/关)比值至少暗 5%。
     注：整条后期链还含全屏对比度/暖沙色/大气，会同时压暗中心，故不要求中心不变（那是判据假设错，不是 bug）。
  2) 交战冲击（同帧 Shock=0 vs Shock=1）：中心 40×40 平均亮度提升 ≤ 5%（中心不许泛白）
  3) 同上：四角 8×8 平均亮度提升在 10% ~ 30% 之间（白色暗角要看得见、不能像闪光弹）
  4) 同上：整屏平均亮度提升 ≤ 12%
  5) 平静帧无变化：readings.json 里平静帧拍摄时 wars=0 battles_live=0 stains=0（无交战冲击 → Shock=0）
  6) 总开关健全性：客户端日志含 [postfx] master=off（后期关帧真的走了「不画后期链」分支）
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


def _client_log_path():
    """客户端日志候选路径：reusable workflow 把 VB_RUN_LOG 设在 job env。"""
    cands = []
    v = os.environ.get('VB_RUN_LOG')
    if v:
        cands.append(v)
    out = os.environ.get('VB_OUT_DIR')
    if out:
        cands.append(os.path.join(out, 'client.log'))
    cands.append('build/visual-client.log')
    for p in cands:
        if p and os.path.isfile(p):
            return p
    return None


def chain_ok_line():
    """在客户端日志里找 [postfx] chain=ok；返回 (日志路径, 命中行或 None)。"""
    path = _client_log_path()
    if not path:
        return None, None
    try:
        with open(path, encoding='utf-8', errors='replace') as fh:
            for ln in fh:
                if '[postfx] chain=ok' in ln:
                    return path, ln.strip()
    except Exception:
        return None, None
    return path, None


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
    # 四张对照图（同机位同帧）：后期关=基线，后期开=画后期链；交战帧 Shock=0 与 Shock=1。
    calm_on_path = os.path.join(SHOT_DIR, 'postfx-calm.png')
    calm_off_path = os.path.join(SHOT_DIR, 'postfx-calm-off.png')
    battle_on_path = os.path.join(SHOT_DIR, 'postfx-battle.png')
    battle_off_path = os.path.join(SHOT_DIR, 'postfx-battle-off.png')
    readings_path = os.path.join(SHOT_DIR, 'readings.json')
    fails = []
    for p in (calm_on_path, calm_off_path, battle_on_path, battle_off_path):
        if not os.path.isfile(p):
            fails.append('缺图: %s' % p)
    if fails:
        for f in fails:
            log('post-fx 判据：%s', f)
        log('post-fx verdict=FAIL')
        return 1
    calm_on = frame_stats(calm_on_path)
    calm_off = frame_stats(calm_off_path)
    battle_on = frame_stats(battle_on_path)
    battle_off = frame_stats(battle_off_path)
    if os.path.isfile(readings_path):
        with open(readings_path, encoding='utf-8') as fh:
            readings = json.load(fh)
    else:
        readings = {}
    # 判据0（后加，第一条）：后期链必须真的建起来——日志里要有 [postfx] chain=ok。
    # 光量亮度证不出后期层在跑（悄悄没跑也能量出一堆数字），这条补语义断言。
    log_path, chain_line = chain_ok_line()
    if chain_line:
        log('post-fx 判据0 后期链：日志含 [postfx] chain=ok（%s）', chain_line)
    else:
        log('post-fx 判据0 后期链：日志缺 [postfx] chain=ok（日志=%s）—— 后期链没建起来',
            log_path or '(没找到客户端日志)')
        fails.append('后期链没建起来（客户端日志缺 [postfx] chain=ok）')
    cam_ok = readings.get('same_camera', True)
    log('post-fx 图像：平静帧(后期开) %dx%d 均值=%.2f 亮像素=%d | 平静帧(后期关) 均值=%.2f 亮像素=%d | 交战帧(Shock=1) 均值=%.2f 亮像素=%d | 交战帧(Shock=0) 均值=%.2f 亮像素=%d',
        calm_on['width'], calm_on['height'], calm_on['mean_lum'], calm_on['bright'],
        calm_off['mean_lum'], calm_off['bright'],
        battle_on['mean_lum'], battle_on['bright'],
        battle_off['mean_lum'], battle_off['bright'])

    # 判据1（同机位同帧、后期开/关对照）：开=画后期链，关=整帧不画后期链。
    # 暗角是径向压暗：四角必须比中心更暗。注意后期链除暗角外还有全屏调色
    # （对比度/暖沙色/大气），会同时压暗中心，所以不能要求「中心不变」——
    # 只要求「四角比中心更暗」，这才是暗角本身的性质；链没渲染或暗角丢了仍会红。
    # 同一帧自己比自己，与画面内容（天空/地形占比）无关。
    k_ratio = calm_on['corner_avg'] / max(1e-6, calm_off['corner_avg'])
    c_ratio = calm_on['center_avg'] / max(1e-6, calm_off['center_avg'])
    log('post-fx 判据1 暗角(同帧 开/关)：四角8x8 关=%.2f 开=%.2f 比值=%.4f（要 ≤0.80）；中心40x40 关=%.2f 开=%.2f 比值=%.4f；暗角径向性 角/心=%.4f（要 ≤0.95）',
        calm_off['corner_avg'], calm_on['corner_avg'], k_ratio,
        calm_off['center_avg'], calm_on['center_avg'], c_ratio,
        k_ratio / max(1e-6, c_ratio))
    if k_ratio > 0.80:
        fails.append('暗角四角 开/关 比值 %.4f > 0.80' % k_ratio)
    if k_ratio > c_ratio * 0.95:
        fails.append('暗角非径向：四角比值 %.4f 未比中心比值 %.4f 至少暗 5%%' % (k_ratio, c_ratio))

    # 判据2/3/4（同帧 Shock=0 vs Shock=1）：尘埃/碎屑在两张里同时出现被抵掉，
    # 差值只反映 Shock 自己的白色暗角（不是「交战帧比平静帧」的内容差）。
    c_up = 100.0 * (battle_on['center_avg'] - battle_off['center_avg']) / max(1e-6, battle_off['center_avg'])
    log('post-fx 判据2 中心区提升(Shock 0→1)：Shock=0 %.2f Shock=1 %.2f 提升=%+.2f%%（要 ≤ +5%%）',
        battle_off['center_avg'], battle_on['center_avg'], c_up)
    if c_up > 5.0:
        fails.append('中心区提升 %+.2f%% > +5%%' % c_up)
    k_up = 100.0 * (battle_on['corner_avg'] - battle_off['corner_avg']) / max(1e-6, battle_off['corner_avg'])
    log('post-fx 判据3 四角区提升(Shock 0→1)：Shock=0 %.2f Shock=1 %.2f 提升=%+.2f%%（要 10%%~30%%）',
        battle_off['corner_avg'], battle_on['corner_avg'], k_up)
    if k_up < 10.0 or k_up > 30.0:
        fails.append('四角区提升 %+.2f%% 不在 10%%~30%%' % k_up)
    m_up = 100.0 * (battle_on['mean_lum'] - battle_off['mean_lum']) / max(1e-6, battle_off['mean_lum'])
    log('post-fx 判据4 整屏均值提升(Shock 0→1)：Shock=0 %.2f Shock=1 %.2f 提升=%+.2f%%（要 ≤ +12%%）',
        battle_off['mean_lum'], battle_on['mean_lum'], m_up)
    if m_up > 12.0:
        fails.append('整屏均值提升 %+.2f%% > +12%%' % m_up)

    calm_war = str((readings.get('calm') or {}).get('war', ''))
    calm_idle = all(tok in calm_war for tok in ('wars=0', 'battles_live=0', 'stains=0'))
    log('post-fx 判据5 平静帧无变化：平静帧 war=%s（要 wars=0 battles_live=0 stains=0 → Shock=0）',
        calm_war or '(缺读数)')
    if not calm_idle:
        fails.append('平静帧不是无交战状态的依据（war=%s）' % (calm_war or '(缺读数)'))

    # 判据6（后加）：总开关健全性 —— 后期关帧必须真的走了「不画后期链」的分支（日志有
    # [postfx] master=off），否则「开关没生效、两张一模一样」时判据1 就白跑了。
    off_line = None
    if log_path:
        try:
            with open(log_path, encoding='utf-8', errors='replace') as fh:
                for ln in fh:
                    if '[postfx] master=off' in ln:
                        off_line = ln.strip()
                        break
        except Exception:
            off_line = None
    if off_line:
        log('post-fx 判据6 总开关：日志含 [postfx] master=off（%s）', off_line)
    else:
        log('post-fx 判据6 总开关：日志缺 [postfx] master=off（日志=%s）—— 后期关基线的开关没生效',
            log_path or '(没找到客户端日志)')
        fails.append('后期总开关没生效（客户端日志缺 [postfx] master=off）')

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
