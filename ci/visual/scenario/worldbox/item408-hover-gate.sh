#!/usr/bin/env bash
# Item 408 gate：只读场景读数与截图文件，不读像素；不改既有 item298 / item351 / item372 / item397 门禁。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../.." && pwd)"
RESULT="${1:-${VB_OUT_DIR:-$REPO/build}/item408-hover-readings.txt}"
SHOT_DIR="${VB_SHOT_DIR:-$REPO/docs/debug_shots/item408-hover}"
python3 - "$RESULT" "$REPO" "$SHOT_DIR" <<'PY'
import os, re, sys

result_path, repo, shot_dir = sys.argv[1], sys.argv[2], sys.argv[3]
fails = 0
def check(cond, msg):
    global fails
    if cond:
        print('PASS ' + msg)
    else:
        fails += 1
        print('FAIL ' + msg)

if not os.path.exists(result_path):
    print('FAIL 读数文件不存在：%s' % result_path)
    print('verdict=FAIL')
    sys.exit(1)
lines = open(result_path, encoding='utf-8', errors='replace').read().splitlines()
states = {}
cur = None
for line in lines:
    m = re.match(r'^===== STATE (.+) =====$', line.strip())
    if m:
        cur = m.group(1).strip()
        states[cur] = {'begin': None, 'targets': {}, 'rects': {}}
        continue
    if cur is None:
        continue
    st = states[cur]
    if 'REVEAL-BEGIN' in line:
        bm = re.search(r'REVEAL-BEGIN .*?motion=(\S+) .*?focus=(\S+)', line)
        st['begin'] = {'motion': bm.group(1), 'focus': bm.group(2), 'raw': line} if bm else {'motion': '?', 'focus': '?', 'raw': line}
    tm = re.search(r'\[worldbox\] REVEAL target=(\S+) (.*)$', line)
    if tm:
        target, rest = tm.group(1), tm.group(2)
        head, _, shadow = rest.partition(' shadow=')
        fields = {}
        for tok in head.split():
            if '=' in tok:
                k, v = tok.split('=', 1)
                fields[k] = v
        fields['shadow'] = shadow
        st['targets'][target] = fields
    rm = re.search(r'RECT doc=\S+ el=(\S+) x=([-0-9.]+) y=([-0-9.]+) w=([-0-9.]+) h=([-0-9.]+)', line)
    if rm:
        st['rects'][rm.group(1)] = tuple(float(rm.group(i)) for i in (2, 3, 4, 5))

required = ['collapsed', 'hover-cities', 'collapsed-after-cities', 'hover-armies',
            'collapsed-after-armies', 'hover-hint', 'restored', 'focus-cities',
            'focus-armies', 'focus-hint', 'focus-none', 'motion-off-hover', 'motion-off-collapsed']
missing = []
for tag in required:
    st = states.get(tag)
    if not st or not st['begin'] or not st['rects'] or len(st['targets']) < 3:
        missing.append(tag)
for tag in missing:
    check(False, '状态 %s 的 REVEAL/RECT 读数缺失或不完整' % tag)
if missing:
    print('verdict=FAIL（%d 项没过）' % fails)
    sys.exit(1)

def fval(fields, key):
    try:
        return float(str(fields.get(key, '')).replace('px', '').strip())
    except Exception:
        return float('nan')

def px(v):
    mm = re.search(r'[-0-9.]+', v or '')
    return float(mm.group()) if mm else 0.0

def rgb(value):
    if not value:
        return None
    v = value.strip().lower()
    if v.startswith('#'):
        h = v[1:]
        if len(h) in (3, 4):
            h = ''.join(c * 2 for c in h[:3])
        if len(h) >= 6:
            try:
                return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))
            except Exception:
                return None
    nums = [float(x) for x in re.findall(r'[-0-9.]+', v)]
    if len(nums) >= 3:
        return tuple(int(max(0, min(255, nums[i]))) for i in range(3))
    return None

def lin(c):
    c = c / 255.0
    return c / 12.92 if c <= 0.03928 else ((c + 0.055) / 1.055) ** 2.4

def contrast(a, b):
    ca, cb = rgb(a), rgb(b)
    if not ca or not cb:
        return 0.0
    la = 0.2126 * lin(ca[0]) + 0.7152 * lin(ca[1]) + 0.0722 * lin(ca[2])
    lb = 0.2126 * lin(cb[0]) + 0.7152 * lin(cb[1]) + 0.0722 * lin(cb[2])
    hi, lo = max(la, lb), min(la, lb)
    return (hi + 0.05) / (lo + 0.05)

def glow(fields):
    s = (fields.get('shadow') or '').strip().lower()
    return '4px' in s and s not in ('none', 'unset', '')

def hidden(fields):
    return fields.get('label_display') == 'none' and fval(fields, 'label_opacity') <= 0.01 and fval(fields, 'label_w') <= 0.5

def hint_hidden(fields):
    return fields.get('text_display') == 'none' and fval(fields, 'text_opacity') <= 0.01 and fval(fields, 'text_w') <= 0.5

def overlap(a, b):
    ax, ay, aw, ah = a; bx, by, bw, bh = b
    return ax < bx + bw - 0.01 and bx < ax + aw - 0.01 and ay < by + bh - 0.01 and by < ay + ah - 0.01

TOP_CHIPS = ['wb-chip:chip-phase', 'wb-chip:-', 'wb-chip:chip-speed',
             'wb-chip:chip-cities', 'wb-chip:chip-armies', 'wb-chip:chip-countdown']
CTL_ROW = ['#ctl-speed-toggle', '#ctl-year', '#ctl-dur']

def check_row(tag, keys, label):
    rects = states[tag]['rects']
    absent = [k for k in keys if k not in rects]
    check(not absent, '%s：%s 的 RECT 都在%s' % (tag, label, ('（缺 ' + ','.join(absent) + '）') if absent else ''))
    if absent:
        return
    bad = []
    for a, b in zip(keys, keys[1:]):
        if overlap(rects[a], rects[b]):
            bad.append('%s×%s' % (a, b))
    check(not bad, '%s：%s 相邻矩形不相交%s' % (tag, label, ('（重叠 ' + ','.join(bad) + '）') if bad else ''))

st = states['collapsed']
begin = st['begin']
check(begin['motion'] == 'on', '默认读数 motion=on（读数：%s）' % begin['motion'])
for el in ['#ctl', '#ctl-speed-toggle', '#ctl-year', '#ctl-dur']:
    r = st['rects'].get(el)
    check(bool(r) and r[2] > 0 and r[3] > 0, '默认收起时可见控制条 RECT %s 非零：%s' % (el, r))
for el in ['#ctl-speed-0', '#ctl-speed-1', '#ctl-speed-2', '#ctl-speed-4',
           '#ctl-speed-8', '#ctl-hint']:
    hr = st['rects'].get(el)
    off = hr is None or (hr[2] <= 0.5 and hr[3] <= 0.5)
    check(off, '默认收起时 412 隐藏元素 %s 无可见占位（rect=%s）' % (el, hr))
for target in ['chip-cities', 'chip-armies']:
    f = st['targets'][target]
    check(hidden(f) and fval(f, 'progress') <= 0.01,
          '默认收起：%s 标签隐藏且宽度 0（display=%s w=%s opacity=%s progress=%s）'
          % (target, f.get('label_display'), f.get('label_w'), f.get('label_opacity'), f.get('progress')))
    check(fval(f, 'chip_w') > 0, '默认收起：%s 本体宽度 >0（%s）' % (target, f.get('chip_w')))
hf = st['targets']['ctl-hint']
check(hint_hidden(hf) and fval(hf, 'progress') <= 0.01,
      '默认收起：#ctl-hint 文字隐藏（display=%s w=%s opacity=%s progress=%s）'
      % (hf.get('text_display'), hf.get('text_w'), hf.get('text_opacity'), hf.get('progress')))
check('#ctl-hint' not in st['rects'],
      '默认收起：#ctl-hint 整块 wb-hidden，RECT 不出现（rect=%s）' % (st['rects'].get('#ctl-hint'),))
check_row('collapsed', TOP_CHIPS, '顶栏 chip')
check_row('collapsed', CTL_ROW, '控制条按钮')

def check_chip_hover(tag, target, label):
    stt = states[tag]
    f = stt['targets'][target]
    base = states['collapsed']['targets'][target]
    check(stt['begin']['focus'] == 'none' and f.get('focus') == '0', '%s：纯 hover 不挂 focus（focus=%s）' % (tag, stt['begin']['focus']))
    check(fval(f, 'progress') >= 0.98, '%s：%s 展开进度到 1（%s）' % (tag, label, f.get('progress')))
    check(f.get('label_display') != 'none' and fval(f, 'label_opacity') >= 0.98 and fval(f, 'label_w') > 8,
          '%s：%s 标签显示且文字宽 >0（display=%s w=%s opacity=%s）' % (tag, label, f.get('label_display'), f.get('label_w'), f.get('label_opacity')))
    check(fval(f, 'chip_w') >= fval(base, 'chip_w') + 8, '%s：%s 外框随标签变宽（%s → %s）' % (tag, label, base.get('chip_w'), f.get('chip_w')))
    cr = contrast(f.get('label_color'), f.get('chip_bg'))
    check(cr >= 4.5, '%s：标签文字对比 ≥4.5（%s on %s = %.2f）' % (tag, f.get('label_color'), f.get('chip_bg'), cr))
    nr = contrast(f.get('border_color'), f.get('chip_bg'))
    check(nr >= 3.0, '%s：hover 边框对比 ≥3.0（%s on %s = %.2f）' % (tag, f.get('border_color'), f.get('chip_bg'), nr))
    check(glow(f) and f.get('shadow') != base.get('shadow'), '%s：hover 阴影含 4px 令牌色发光（%s）' % (tag, f.get('shadow')))
    check_row(tag, TOP_CHIPS, '顶栏 chip')
    check_row(tag, CTL_ROW, '控制条按钮')

check_chip_hover('hover-cities', 'chip-cities', '城市 chip')
check_chip_hover('hover-armies', 'chip-armies', '军队 chip')

# 提示条 hover
stt = states['hover-hint']
hf2 = stt['targets']['ctl-hint']
check(stt['begin']['focus'] == 'none' and hf2.get('focus') == '0', 'hover-hint：纯 hover 不挂 focus（focus=%s）' % stt['begin']['focus'])
check(fval(hf2, 'progress') >= 0.98, 'hover-hint：#ctl-hint 展开进度到 1（%s）' % hf2.get('progress'))
check(hf2.get('text_display') != 'none' and fval(hf2, 'text_opacity') >= 0.98 and fval(hf2, 'text_w') > 20,
      'hover-hint：说明文字显示且宽 >20（display=%s w=%s opacity=%s）' % (hf2.get('text_display'), hf2.get('text_w'), hf2.get('text_opacity')))
hr = stt['rects'].get('#ctl-hint')
check(hr is not None and hr[2] >= fval(hf2, 'text_w') + 8,
      'hover-hint：#ctl-hint 外框实际出现并撑宽（rect=%s text_w=%s）' % (hr, hf2.get('text_w')))
cr = contrast(hf2.get('text_color'), hf2.get('bg'))
check(cr >= 4.5, 'hover-hint：说明文字对比 ≥4.5（%s on %s = %.2f）' % (hf2.get('text_color'), hf2.get('bg'), cr))
nr = contrast(hf2.get('border_color'), hf2.get('bg'))
check(nr >= 3.0, 'hover-hint：提示条边框对比 ≥3.0（%s on %s = %.2f）' % (hf2.get('border_color'), hf2.get('bg'), nr))
check(glow(hf2) and hf2.get('shadow') != hf.get('shadow'), 'hover-hint：提示条图标/边框含 4px 发光（%s）' % hf2.get('shadow'))
check_row('hover-hint', TOP_CHIPS, '顶栏 chip')
check_row('hover-hint', CTL_ROW, '控制条按钮')

# 移开恢复
for tag, target in [('collapsed-after-cities', 'chip-cities'), ('collapsed-after-armies', 'chip-armies')]:
    f = states[tag]['targets'][target]
    base = states['collapsed']['targets'][target]
    check(hidden(f) and fval(f, 'progress') <= 0.01,
          '%s：%s 移开恢复收起（display=%s w=%s progress=%s）' % (tag, target, f.get('label_display'), f.get('label_w'), f.get('progress')))
    check(abs(fval(f, 'chip_w') - fval(base, 'chip_w')) <= 1.0,
          '%s：%s 外框宽度回到默认（%s vs %s）' % (tag, target, f.get('chip_w'), base.get('chip_w')))
rh = states['restored']['targets']['ctl-hint']
check(hint_hidden(rh) and fval(rh, 'progress') <= 0.01 and '#ctl-hint' not in states['restored']['rects'],
      'restored：#ctl-hint 移开收回隐藏（text_display=%s progress=%s rect=%s）' % (rh.get('text_display'), rh.get('progress'), states['restored']['rects'].get('#ctl-hint')))
for target in ['chip-cities', 'chip-armies']:
    f = states['restored']['targets'][target]
    check(hidden(f) and fval(f, 'progress') <= 0.01, 'restored：%s 保持收起' % target)

# 键盘焦点
def check_focus(tag, target, chip):
    stt = states[tag]
    f = stt['targets'][target]
    check(stt['begin']['focus'] == target, '%s：H 键焦点在 %s（%s）' % (tag, target, stt['begin']['focus']))
    check(f.get('focus') == '1', '%s：目标 focus=1（%s）' % (tag, f.get('focus')))
    check(fval(f, 'progress') >= 0.98, '%s：focus 同样展开到 1（%s）' % (tag, f.get('progress')))
    if chip:
        check(f.get('label_display') != 'none' and fval(f, 'label_w') > 8, '%s：focus 时标签可见（w=%s）' % (tag, f.get('label_w')))
        check(px(f.get('outline_width')) >= 2.0 and (f.get('outline_style') or 'none') != 'none',
              '%s：focus 环 2px solid（width=%s style=%s）' % (tag, f.get('outline_width'), f.get('outline_style')))
        oc = contrast(f.get('outline_color'), f.get('chip_bg'))
        check(oc >= 3.0, '%s：focus 环对比 ≥3.0（%s on %s = %.2f）' % (tag, f.get('outline_color'), f.get('chip_bg'), oc))
    else:
        check(f.get('text_display') != 'none' and fval(f, 'text_w') > 20, '%s：focus 时说明文字可见（w=%s）' % (tag, f.get('text_w')))
        check(px(f.get('outline_width')) >= 2.0 and (f.get('outline_style') or 'none') != 'none',
              '%s：focus 环 2px solid（width=%s style=%s）' % (tag, f.get('outline_width'), f.get('outline_style')))
        oc = contrast(f.get('outline_color'), f.get('bg'))
        check(oc >= 3.0, '%s：focus 环对比 ≥3.0（%s on %s = %.2f）' % (tag, f.get('outline_color'), f.get('bg'), oc))

check_focus('focus-cities', 'chip-cities', True)
check_focus('focus-armies', 'chip-armies', True)
check_focus('focus-hint', 'ctl-hint', False)
fs = states['focus-none']
check(fs['begin']['focus'] == 'none', 'focus-none：再按 H 清掉焦点（%s）' % fs['begin']['focus'])
for target in ['chip-cities', 'chip-armies']:
    f = fs['targets'][target]
    check(hidden(f) and fval(f, 'progress') <= 0.01, 'focus-none：%s 焦点失去后收回' % target)
fh = fs['targets']['ctl-hint']
check(hint_hidden(fh) and fval(fh, 'progress') <= 0.01, 'focus-none：#ctl-hint 焦点失去后收回')

# 减少动效
mo = states['motion-off-hover']
mof = mo['targets']['chip-cities']
check(mo['begin']['motion'] == 'off', 'motion off：读数确认 motion=off（%s）' % mo['begin']['motion'])
check(fval(mof, 'progress') >= 0.99 and mof.get('label_display') != 'none' and fval(mof, 'label_w') > 8,
      'motion off：hover 立即到展开终态（progress=%s display=%s w=%s）' % (mof.get('progress'), mof.get('label_display'), mof.get('label_w')))
mc = states['motion-off-collapsed']
mcf = mc['targets']['chip-cities']
check(mc['begin']['motion'] == 'off', 'motion off：移开读数仍为 motion=off')
check(hidden(mcf) and fval(mcf, 'progress') <= 0.01, 'motion off：移开立即回到收起终态（progress=%s）' % mcf.get('progress'))
check(states['restored']['begin']['motion'] == 'on', '动效开关默认 / 恢复后 motion=on')

# 截图证据
for name in ['01-collapsed.png', '02-hover-cities.png', '03-hover-armies.png',
             '04-hover-hint.png', '05-restored.png', '06-focus-cities.png']:
    p = os.path.join(shot_dir, name)
    ok = os.path.exists(p) and os.path.getsize(p) > 5000
    check(ok, '截图存在且非空：%s（%s 字节）' % (name, os.path.getsize(p) if os.path.exists(p) else 0))

# 令牌与文档静态护栏
css_path = os.path.join(repo, 'src/main/resources/worldbox/pages/hud/hud.css')
try:
    css = open(css_path, encoding='utf-8').read()
    idx = css.find('Item 408')
    tail = css[idx:] if idx >= 0 else ''
    check(idx >= 0 and '.wb-chip.wb-reveal-on' in tail and '.wb-ctl-hint.wb-reveal-on' in tail,
          'hud.css 末尾有 Item 408 展开样式段')
    check('outline: 2px solid var(--wb-color-accent-primary)' in tail, 'hud.css 焦点态统一用 accent-primary 2px solid')
    check(not re.search(r'#[0-9a-fA-F]{3,8}\b', tail, re.M) and not re.search(r'rgba?\(', tail),
          'Item 408 样式只用 §2 token，无原始 hex/rgb 色值')
except Exception as exc:
    check(False, '读取 hud.css 失败：%s' % exc)
try:
    version_src = open(os.path.join(repo, 'src/main/java/com/yumo233/worldbox/client/ui/HudResources.java'), encoding='utf-8').read()
    vm = re.search(r'UI_VERSION\s*=\s*"(\d+)"', version_src)
    check(bool(vm) and int(vm.group(1)) >= 29, '页面改动已升 UI_VERSION（当前 %s）' % (vm.group(1) if vm else '?'))
    doc = open(os.path.join(repo, 'docs/ui/design-language.md'), encoding='utf-8').read()
    check('hover-reveal' in doc and 'Item 408' in doc, 'design-language.md 已记录 hover-reveal（Item 408）')
except Exception as exc:
    check(False, '读取版本/设计文档失败：%s' % exc)

print('----')
if fails == 0:
    print('verdict=PASS')
    sys.exit(0)
print('verdict=FAIL（%d 项没过）' % fails)
sys.exit(1)
PY
