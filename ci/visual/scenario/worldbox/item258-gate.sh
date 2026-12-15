#!/usr/bin/env bash
# item 258 的判据：只读产品日志与 RECT 几何读数，不读像素。
#
# 判据：
#   A. 面板滚到底成功（PANEL-SCROLL available=yes，scrollTop 到 limit）
#   B. 四行决策指标都在：label 走语言键、value 不是占位「-」、行盒在面板盒内
#   C. 每行行首是 <img> PNG 图标：src 指到 /worldbox/icons/<name>.png 且 loaded=yes、在面板内
#   D. RECT 里四条 wb-row:sel-row-* 的宽高 > 0（几何支点，交叉验证）
#
# 阈值常量写在本文件顶部：改判据要改这里，场景脚本不动。
OUT="${VB_OUT_DIR:-build}"
RESULT="${VB_OUT_DIR:-build}/item258-readings.txt"
RECTS="${VB_OUT_DIR:-build}/item258-rects.txt"
LOGS_FILE="$OUT/item258-logs.txt"
GATE_RESULT="$OUT/item258-assertions.txt"
mkdir -p "$OUT"
# 语言：reusable workflow 只把语言当场景参数传给场景脚本，判据脚本拿不到，所以从 RECT 头里的 lang= 反查。
LANG_CODE="${1:-}"
if [ -z "$LANG_CODE" ] && [ -f "$RECTS" ]; then
  LANG_CODE="$(grep -a "RECT-BEGIN" "$RECTS" | tail -1 | sed -n "s/.*lang=\([a-z_]*\).*/\1/p")"
fi
LANG_CODE="${LANG_CODE:-zh_cn}"

log_text() {
  if [ -f "${VB_RUN_LOG:-}" ]; then
    if iconv -f UTF-8 -t UTF-8 "$VB_RUN_LOG" >/dev/null 2>&1; then cat "$VB_RUN_LOG"
    else iconv -f GBK -t UTF-8 "$VB_RUN_LOG" 2>/dev/null || cat "$VB_RUN_LOG"; fi
  fi
}
log_text > "$LOGS_FILE" 2>/dev/null || : > "$LOGS_FILE"

# 解释器：云端 runner 有 python3；本机自测时 WindowsApps 下的 python3 只是个商店占位桩，
# 跑起来直接失败，所以按「能不能真的执行」探一次。
PY=""
for cand in python3 python; do
    if command -v "$cand" >/dev/null 2>&1 && "$cand" -c "import sys" >/dev/null 2>&1; then
        PY="$cand"
        break
    fi
done
if [ -z "$PY" ]; then
    echo "FAIL 找不到可用的 python 解释器（判据靠 python 解析日志）" | tee "$GATE_RESULT"
    echo "verdict=FAIL fail=1"
    exit 1
fi

rm -f "$GATE_RESULT"
"$PY" - "$LOGS_FILE" "$RECTS" "$LANG_CODE" "$GATE_RESULT" <<'PY'
import io, os, re, sys
logs_path, rects_path, lang, out_path = sys.argv[1:5]
text = io.open(logs_path, encoding='utf-8', errors='replace').read()

ROWS = [('sel-row-happiness', 'happiness'),
        ('sel-row-tech', 'tech'),
        ('sel-row-tier', 'tier'),
        ('sel-row-territory', 'territory')]
LABELS = {'zh_cn': {'happiness': '幸福', 'tech': '科技', 'tier': '等级', 'territory': '疆域'},
          'en_us': {'happiness': 'Happiness', 'tech': 'Tech', 'tier': 'Tier', 'territory': 'Territory'}}
labels = LABELS.get(lang, LABELS['zh_cn'])

row_re = re.compile(r'PANEL-ROW id=(\S+) label=(\S*) value=(\S*) x=(\S+) y=(\S+) w=(\S+) h=(\S+) inside=(\S+)')
icon_re = re.compile(r'PANEL-ICON row=(\S+) src=(\S+) loaded=(\S*) natural=(\S+)x(\S+) x=(\S+) y=(\S+) w=(\S+) h=(\S+) inside=(\S+)')
rows, icons = {}, {}
for line in text.splitlines():
    m = row_re.search(line)
    if m:
        rows[m.group(1)] = m.groups()[1:]
    m = icon_re.search(line)
    if m:
        icons[m.group(1)] = m.groups()[1:]

# 面板包围盒（判「行是否在可视区内」用它，比产品自身的 inside 更贴合「图里能读到」）。
# 为什么不用产品 inside=yes：AUI 的 scrollHeight 漏算 padding-bottom（.wb-sel 是 3px），
# 滚到底时最后一行底边被面板底内边距裁掉约 3px（行高 20 里露出 17px），产品 inside 判 no；
# 但这一行文字和行首图标都在行上部，图上完全读得到。判据按「可见高度 ≥ 60% 行高」判它在，
# 既卡住「真的滚出去看不见」，又不因这 3px 既有内边距裁切误判红。
panel_box = None
_m = re.search(r'PANEL-SCROLL available=yes x=(\S+) y=(\S+) w=(\S+) h=(\S+)', text)
if _m:
    panel_box = tuple(float(v) for v in _m.groups())
def visible_ratio(y, h):
    if panel_box is None or h <= 0:
        return 0.0
    bx, by, bw, bh = panel_box
    vis = max(0.0, min(y + h, by + bh) - max(y, by))
    return vis / h

lines = []
def say(s):
    lines.append(s)
def pass_(s): say('PASS ' + s)
def fail(s): say('FAIL ' + s)

# ---------- A. 面板滚到底（必须真的滚到 limit，光 available=yes 不算）
if not re.search(r'PANEL-SCROLL available=yes', text):
    fail('A 面板滚不动：日志里没有 PANEL-SCROLL available=yes（探针没跑 / 面板没开）')
else:
    m = re.search(r'PANEL-SCROLL available=yes .*limit=(\S+) scrollTop=(\S+)', text)
    if m is None:
        fail('A PANEL-SCROLL 没带全 limit/scrollTop 读数，判不了滚没滚到底')
    else:
        limit, top = float(m.group(1)), float(m.group(2))
        if limit <= 0.0:
            fail('A 面板没有可滚内容（limit=0.0）：四行不在折线以下 / 面板是空的')
        elif abs(top - limit) <= 0.5:
            pass_('A 面板滚到底成功（scrollTop=%.1f limit=%.1f）' % (top, limit))
        else:
            fail('A 面板没滚到底（scrollTop=%.1f limit=%.1f）' % (top, limit))

# ---------- B/C. 四行 + 图标
for el_id, icon_name in ROWS:
    want_label = labels[icon_name]
    r = rows.get(el_id)
    if r is None:
        fail('B %s 没有 PANEL-ROW 读数（这一行没渲染出来）' % el_id)
    else:
        label, value, x, y, w, h, inside = r
        ok = True
        if label != want_label:
            fail('B %s 标签是「%s」，应为「%s」（语言 %s）' % (el_id, label, want_label, lang)); ok = False
        if value in ('-', ''):
            fail('B %s 数值还是占位「%s」（没从快照取到数）' % (el_id, value)); ok = False
        try:
            if float(w) <= 0 or float(h) <= 0:
                fail('B %s 行盒 %sx%s 没有尺寸' % (el_id, w, h)); ok = False
        except ValueError:
            fail('B %s 行盒读数坏了：w=%s h=%s' % (el_id, w, h)); ok = False
        try:
            ratio = visible_ratio(float(y), float(h))
        except ValueError:
            ratio = 0.0
        if ratio < 0.6:
            fail('B %s 行盒只有 %.0f%% 可见（滚动没把它带进来/被裁掉太多）' % (el_id, ratio * 100)); ok = False
        if ok:
            pass_('B %s 标签=%s 值=%s 盒=%s,%s,%sx%s 可见 %.0f%%' % (el_id, label, value, x, y, w, h, ratio * 100))
    ic = icons.get(el_id)
    if ic is None:
        fail('C %s 没有 PANEL-ICON 读数（行首没挂图标）' % el_id)
    else:
        src, loaded, nw, nh, x, y, w, h, inside = ic
        want_src = '/worldbox/icons/%s.png' % icon_name
        ok = True
        if not src.endswith(want_src):
            fail('C %s 图标 src=%s，应为 ...%s' % (el_id, src, want_src)); ok = False
        if loaded != 'yes':
            fail('C %s 图标加载失败（%s）' % (el_id, want_src)); ok = False
        try:
            if float(nw) <= 0 or float(nh) <= 0:
                fail('C %s 图标自然尺寸 %sx%s 为 0，实际没解出图' % (el_id, nw, nh)); ok = False
        except ValueError:
            fail('C %s 图标自然尺寸读数坏了：%sx%s' % (el_id, nw, nh)); ok = False
        if inside != 'yes':
            fail('C %s 图标不在面板可视区内（inside=%s）' % (el_id, inside)); ok = False
        if ok:
            pass_('C %s 行首图标 %s 加载成功 自然尺寸 %sx%s（PNG 名 %s.png）' % (el_id, src, nw, nh, icon_name))

# ---------- D. RECT 交叉验证（几何支点）
rect_rows = {}
if os.path.isfile(rects_path):
    rt = io.open(rects_path, encoding='utf-8', errors='replace').read()
    for m in re.finditer(r'RECT doc=\S+ el=wb-row:(sel-row-\w+) x=(\S+) y=(\S+) w=(\S+) h=(\S+)', rt):
        rect_rows[m.group(1)] = m.groups()[1:]
for el_id, _icon in ROWS:
    rr = rect_rows.get(el_id)
    if rr is None:
        fail('D RECT 里没有 %s（rects 探针没覆盖这一行）' % el_id)
    else:
        x, y, w, h = rr
        try:
            ok = float(w) > 0 and float(h) > 0
        except ValueError:
            ok = False
        (pass_ if ok else fail)('D RECT %s 盒=%s,%s,%sx%s' % (el_id, x, y, w, h))

p = sum(1 for l in lines if l.startswith('PASS'))
f = sum(1 for l in lines if l.startswith('FAIL'))
lines.append('')
lines.append('PASS=%d FAIL=%d' % (p, f))
lines.append('verdict=PASS' if f == 0 else 'verdict=FAIL fail=%d' % f)
body = '\n'.join(lines)
# newline='\n'：本机 Windows 的 python 默认写 CRLF，Git for Windows 的 grep 是二进制模式，
# 末尾 ^verdict=PASS$ 匹配不到，会把正常 PASS 判成退出码 1。
io.open(out_path, 'w', encoding='utf-8', newline='\n').write(body + '\n')
sys.stdout.write(body + '\n')
PY
py_rc=$?

# 只有「解析器正常跑完」且「刚写出的结果里有明确 verdict=PASS」才算过：
# 解析器崩了 / 结果文件没生成 / 还是旧的 FAIL，一律判红（以前 grep 不到 FAIL 就 exit 0，会假绿）。
if [ "$py_rc" -ne 0 ] || ! grep -aq '^verdict=' "$GATE_RESULT" 2>/dev/null; then
    echo "FAIL 判据解析没跑出 verdict（python 退出码 $py_rc，结果文件 $GATE_RESULT）" | tee "$GATE_RESULT"
    echo "verdict=FAIL fail=1"
    exit 1
fi
grep -aq '^verdict=PASS$' "$GATE_RESULT" || exit 1
exit 0
