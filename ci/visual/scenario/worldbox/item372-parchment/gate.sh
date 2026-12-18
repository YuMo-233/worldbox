#!/usr/bin/env bash
# Item 372 e5002 门禁：顶栏羊皮纸纹理 + 四文明阶段皮肤。
#
# 判据（读数由 item372-parchment/scenario.sh 生成，四帧 PNG 在 $VB_SHOT_DIR）：
#   S 静态   hud.css 四阶段规则；.wb-status 用 --wb-parchment-base/fiber；阶段规则无字面色值
#   C 对比度 chip 文字 vs chip 底（WCAG 2.1 相对亮度，正文 ≥4.5:1）——纸纹换肤不许弄坏可读性
#   E 阶段   四张读数的 body.wb-era-N 都挂上；.wb-status 还在顶栏（y≈0、宽≈屏、高≈24）
#   P/T 像素 四帧顶栏边条平均色两两互异；亮度排序 = token 亮度排序；纸纹有起伏且非周期条纹
#   E 图证据 四帧存在、字节数合理
# 用法：bash ci/visual/scenario/worldbox/item372-parchment-gate.sh [readings.txt]
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../../.." && pwd)"
RESULT="${1:-${VB_OUT_DIR:-$REPO/build}/item372-parchment-readings.txt}"
SHOT_DIR="${VB_SHOT_DIR:-$REPO/docs/debug_shots/item372-parchment}"
HUD_CSS="$REPO/src/main/resources/worldbox/pages/hud/hud.css"
AUI_PY="$REPO/ci/visual/aui_dom.py"
PYTHON="${PYTHON:-python3}"
PASS_N=0; FAIL_N=0; SKIP_N=0
ok()   { PASS_N=$((PASS_N + 1)); echo "  PASS $*"; }
bad()  { FAIL_N=$((FAIL_N + 1)); echo "  FAIL $*"; }
skip() { SKIP_N=$((SKIP_N + 1)); echo "  SKIP $*"; }

if [ ! -s "$RESULT" ]; then
    echo "【致命】读数文件缺失或为空：$RESULT"
    echo "判据汇总：PASS 0 / FAIL 1 / SKIP 0"
    echo "verdict=FAIL"
    exit 1
fi

reading_field() {
    local tag="$1" field="$2" line
    line=$(grep -aF "$tag.$field=" "$RESULT" | head -1)
    line=${line#*$tag.$field=}
    echo "$line"
}

contrast_ratio() {
    "$PYTHON" - "$1" "$2" <<'PY'
import sys
def parse(s):
    s = (s or '').strip()
    if s.startswith('rgb'):
        nums = []; cur = ''
        for ch in s:
            if ch.isdigit():
                cur += ch
            elif cur:
                nums.append(int(cur)); cur = ''
            if len(nums) == 3:
                return tuple(nums[:3])
    if s.startswith('#'):
        h = s[1:7]
        return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16))
    raise ValueError(s)
def chan(v):
    c = v / 255.0
    return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4
def lum(rgb):
    r, g, b = (chan(x) for x in rgb)
    return 0.2126 * r + 0.7152 * g + 0.0722 * b
try:
    fg = parse(sys.argv[1]); bg = parse(sys.argv[2])
except Exception:
    sys.exit(2)
a, b = lum(fg), lum(bg)
hi, lo = max(a, b), min(a, b)
print('%.2f' % ((hi + 0.05) / (lo + 0.05)))
PY
}

check_contrast() {
    local label="$1" fg="$2" bg="$3" ratio
    if [ -z "$fg" ]; then bad "$label 前景色没读到"; return; fi
    if [ -z "$bg" ]; then bad "$label 背景色没读到"; return; fi
    ratio=$(contrast_ratio "$fg" "$bg" 2>/dev/null)
    if [ -z "$ratio" ]; then bad "$label 颜色格式不认识：前景「$fg」背景「$bg」"; return; fi
    if awk "BEGIN{exit !($ratio >= 4.5)}"; then
        ok "$label 对比度 ${ratio}:1（前景 $fg / 背景 $bg，≥4.5）"
    else
        bad "$label 对比度只有 ${ratio}:1（前景 $fg / 背景 $bg，要求 ≥4.5）"
    fi
}

echo "=========== Item 372 e5002 门禁：顶栏羊皮纸 + 四文明阶段皮肤 ==========="
echo "读数文件：$RESULT（$(wc -l <"$RESULT") 行）"

echo "== S 静态：阶段皮肤与 token 接线 =="
if grep -q "body.wb-era-1 { --wb-parchment-base: var(--wb-color-accent-warning); }" "$HUD_CSS" \
   && grep -q "body.wb-era-2 { --wb-parchment-base: var(--wb-color-bg-raised); }" "$HUD_CSS" \
   && grep -q "body.wb-era-3 { --wb-parchment-base: var(--wb-color-accent-lemon); }" "$HUD_CSS" \
   && grep -q "body.wb-era-4 { --wb-parchment-base: var(--wb-color-accent-secondary); }" "$HUD_CSS"; then
    ok "hud.css 四条 body.wb-era-1..4 阶段规则齐全"
else bad "hud.css 缺 body.wb-era-1..4 阶段规则（纸底 token 没接上）"; fi
if grep -q "background-color: var(--wb-parchment-base);" "$HUD_CSS" \
   && grep -q "background-image: var(--wb-parchment-fiber), var(--wb-parchment-sheen), var(--wb-parchment-edge);" "$HUD_CSS"; then
    ok ".wb-status 纸底走 --wb-parchment-base、纸纹走 --wb-parchment-fiber"
else bad ".wb-status 没接 --wb-parchment-base / --wb-parchment-fiber"; fi
if grep -qE "linear-gradient\(" "$HUD_CSS" \
   && ! grep -q "url(" "$HUD_CSS" \
   && ! grep -q "data:image" "$HUD_CSS" \
   && ! grep -q "radial-gradient" "$HUD_CSS"; then
    ok "纸纹是 AUI 支持的线性渐变（无 url() / data-URI / radial-gradient）"
else bad "纸纹不是 AUI 支持的线性渐变（出现 url() / data-URI / radial-gradient 或缺失）"; fi
if grep "body.wb-era" "$HUD_CSS" | grep -q "#"; then
    bad "阶段规则里出现了字面色值（配色须取 --wb-color-*）"
else ok "阶段规则无字面色值，全部走 --wb-color-* token"; fi

echo "== C 对比度：chip 文字 vs chip 底（纸纹换肤不许弄坏可读性）=="
# 读数在客户端运行时由场景烤进 readings：判据跑在客户端停掉之后，不能再连调试服取色。
chip_field() {
    local f="$1" n v
    for n in 1 2 3 4; do
        v=$(reading_field "era$n" "$f"); [ -n "$v" ] && { echo "$v"; return; };
    done
    echo ""
}
for pair in ".wb-chip:常规 chip:chip" "#chip-phase:阶段 chip:phase" "#chip-countdown:倒计时 chip:countdown"; do
    sel=${pair%%:*}; rest=${pair#*:}; label=${rest%%:*}; key=${rest#*:}
    check_contrast "chip 文字/底（$label）" "$(chip_field "${key}_fg")" "$(chip_field "${key}_bg")"
done

echo "== E 阶段：body 类 + 顶栏位置 =="
for n in 1 2 3 4; do
    cls=$(reading_field "era$n" "class")
    if printf "%s" "$cls" | grep -q "wb-era-$n"; then
        ok "era$n 的 body 已挂 wb-era-$n（class=$cls）"
    else
        bad "era$n 的 body 类不是 wb-era-$n（读到：$cls）"
    fi
    box=$(reading_field "era$n" "box")
    set -- $box
    if [ $# -eq 4 ] && [ "$2" -le 1 ] && [ "$4" -ge 20 ] && [ "$4" -le 30 ] && [ "$3" -ge 800 ]; then
        ok "era$n 顶栏 .wb-status 在原位（$box）"
    else
        bad "era$n 顶栏框不对：era$n.box=$box（应 x≈0 y≈0 宽≈屏 高≈24）"
    fi
done

# --wb-parchment-base 的计算值：证明换的是 token，不是硬写色；四阶段取值须互不相同。
for n in 1 2 3 4; do
    b=$(reading_field "era$n" "base")
    if [ -n "$b" ]; then
        ok "era$n 读到 --wb-parchment-base 计算值（$b）"
    else
        bad "era$n 没读到 --wb-parchment-base 计算值"
    fi
done
if grep -a "^era[1-4].base=" "$RESULT" | cut -d= -f2- | sort | uniq -d | grep -q .; then
    bad "两个阶段的 --wb-parchment-base 计算值相同（换肤没生效）"
else
    ok "四阶段 --wb-parchment-base 计算值互不相同"
fi

echo "== P/T 像素：四阶段底色互异、纸纹非条纹 =="
PYOUT=$("$PYTHON" - "$SHOT_DIR" "$REPO" <<'PY'
import sys, math
shot_dir, repo = sys.argv[1], sys.argv[2]
sys.path.insert(0, repo + '/ci/visual')
from png_stats import _decode_png

def band(path):
    w, h, px = _decode_png(path)
    y0 = max(2, round(h * 3 / 480)); y1 = max(y0 + 2, round(h * 21 / 480))
    xl0 = max(1, round(w * 2 / 854)); xl1 = max(xl0 + 2, round(w * 60 / 854))
    xr0 = min(w - 3, round(w * 794 / 854)); xr1 = min(w - 1, round(w * 852 / 854))
    def at(x, y): return px[y * w + x]
    tot = [0, 0, 0]; n = 0; l = [0, 0, 0]; nl = 0; r = [0, 0, 0]; nr = 0
    for y in range(y0, y1):
        for x in range(xl0, xl1):
            c = at(x, y); tot[0] += c[0]; tot[1] += c[1]; tot[2] += c[2]; n += 1
            l[0] += c[0]; l[1] += c[1]; l[2] += c[2]; nl += 1
        for x in range(xr0, xr1):
            c = at(x, y); tot[0] += c[0]; tot[1] += c[1]; tot[2] += c[2]; n += 1
            r[0] += c[0]; r[1] += c[1]; r[2] += c[2]; nr += 1
    mean = (tot[0] / n, tot[1] / n, tot[2] / n)
    mean_l = (l[0] / nl, l[1] / nl, l[2] / nl)
    mean_r = (r[0] / nr, r[1] / nr, r[2] / nr)
    sig = []
    for x in range(xl0, xl1):
        sig.append(sum(at(x, y)[0] for y in range(y0, y1)) / (y1 - y0))
    k = 5; d = []
    for i in range(len(sig)):
        lo = max(0, i - k); hi = min(len(sig), i + k + 1)
        m = sum(sig[lo:hi]) / (hi - lo); d.append(sig[i] - m)
    m = sum(d) / len(d); var = sum((v - m) ** 2 for v in d)
    acs = []
    for lag in range(2, 11):
        if lag >= len(d): break
        num = sum((d[i] - m) * (d[i + lag] - m) for i in range(len(d) - lag))
        acs.append(num / var if var > 0 else 0.0)
    peak = max((abs(a) for a in acs), default=0.0)
    tex = sum(abs(v) for v in d) / len(d)
    return w, h, mean, mean_l, mean_r, tex, peak

res = {}
for n in (1, 2, 3, 4):
    try:
        res[n] = band(shot_dir + '/era%d.png' % n)
    except Exception as e:
        print('FAIL era%d 像素分析失败：%s' % (n, e))
        sys.exit(3)
# 边条左右同色（确认采样没打到居中 chip）
for n in (1, 2, 3, 4):
    A = res[n][3]; B = res[n][4]
    df = max(abs(A[i] - B[i]) for i in range(3))
    if df < 25:
        print('PASS 边条采样干净：era%d 左右边条同色（最大通道差 %.1f < 25）' % (n, df))
    else:
        print('FAIL 边条采样不干净：era%d 左右边条最大通道差 %.1f ≥ 25（可能打到居中 chip）' % (n, df))
for a in (1, 2, 3):
    for b in range(a + 1, 5):
        A = res[a][2]; B = res[b][2]
        dist = math.sqrt(sum((x - y) ** 2 for x, y in zip(A, B)))
        if dist >= 30:
            print('PASS 阶段 %d 与 %d 底色互异（欧氏距离 %.1f ≥ 30）' % (a, b, dist))
        else:
            print('FAIL 阶段 %d 与 %d 底色太接近（欧氏距离 %.1f < 30，四阶段没真正换肤）' % (a, b, dist))
order = sorted((1, 2, 3, 4), key=lambda n: 0.2126 * res[n][2][0] + 0.7152 * res[n][2][1] + 0.0722 * res[n][2][2])
if ','.join(str(x) for x in order) == '4,1,3,2':
    print('PASS 实测亮度排序与 token 亮度排序一致（%s）' % ','.join(str(x) for x in order))
else:
    print('FAIL 实测亮度排序 %s 与 token 排序 4,1,3,2 不一致' % ','.join(str(x) for x in order))
for n in (1, 2, 3, 4):
    w, h, mean, mean_l, mean_r, tex, peak = res[n]
    if tex >= 0.30:
        print('PASS era%d 纸纹有起伏（去趋势起伏均值 %.2f ≥ 0.30，非平涂）' % (n, tex))
    else:
        print('FAIL era%d 纸纹太平（去趋势起伏均值 %.2f < 0.30，可能纸纹没渲染）' % (n, tex))
    if peak <= 0.60:
        print('PASS era%d 非周期条纹（自相关 lag2..10 峰值 %.2f ≤ 0.60）' % (n, peak))
    else:
        print('FAIL era%d 像周期条纹（自相关 lag2..10 峰值 %.2f > 0.60）' % (n, peak))

# 材质指纹：四阶段必须是四种不同「材质」，不是一套纹理换四个颜色。
def profiles(path):
    w, h, px = _decode_png(path)
    y0 = max(2, round(h * 3 / 480)); y1 = max(y0 + 2, round(h * 21 / 480))
    xl0 = max(1, round(w * 2 / 854)); xl1 = max(xl0 + 2, round(w * 60 / 854))
    lum = lambda c: 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]
    at = lambda x, y: px[y * w + x]
    colp = [sum(lum(at(x, y)) for y in range(y0, y1)) / (y1 - y0) for x in range(xl0, xl1)]
    rowp = [sum(lum(at(x, y)) for x in range(xl0, xl1)) / (xl1 - xl0) for y in range(h)]
    m = lambda a, b: sum(rowp[a:b]) / (b - a)
    cm = sum(colp) / len(colp)
    return dict(colp=colp, rowp=rowp, rowb=rowp[y0:y1], interior=m(y0 + 5, y0 + 12), top3=m(y0, y0 + 3), bot3=m(y1 - 3, y1),
                top0=m(0, y0), bot0=m(y1 + 1, y1 + 3), rc=max(rowp[y0:y1]) - min(rowp[y0:y1]),
                colmax=max(colp) - cm)

def corr(a, b):
    ma = sum(a) / len(a); mb = sum(b) / len(b)
    num = sum((x - ma) * (y - mb) for x, y in zip(a, b))
    da = sum((x - ma) ** 2 for x in a) ** 0.5; db = sum((y - mb) ** 2 for y in b) ** 0.5
    return num / (da * db) if da > 0 and db > 0 else 0.0

pr = {}
for n in (1, 2, 3, 4):
    try:
        pr[n] = profiles(shot_dir + '/era%d.png' % n)
    except Exception as e:
        print('FAIL era%d 材质指纹取不到：%s' % (n, e))
if len(pr) == 4:
    worst = ('', 0.0)
    for a in (1, 2, 3):
        for b in range(a + 1, 5):
            for kind in ('colp', 'rowb'):
                v = corr(pr[a][kind], pr[b][kind])
                if v > worst[1]:
                    worst = ('era%d-era%d %s' % (a, b, {'colp': 'col', 'rowb': 'row'}[kind]), v)
    if worst[1] < 0.85:
        print('PASS 四阶段材质不同源：行列轮廓互相关最大 %.2f（%s）< 0.85（同一套纹理换色会≈1.00）' % (worst[1], worst[0]))
    else:
        print('FAIL 四阶段像同一套纹理换色：行列轮廓互相关 %.2f（%s）≥ 0.85' % (worst[1], worst[0]))
    p1, p2, p3, p4 = pr[1], pr[2], pr[3], pr[4]
    d = lambda p, k: p[k] - p['interior']
    # era2 羊皮纸：上下缘焦黄（比中段暗）
    if d(p2, 'top3') <= -10.0 and d(p2, 'bot3') <= -10.0 and d(p2, 'top0') <= -25.0:
        print('PASS era2 是羊皮纸：焦边比中段暗 top3 %.1f / bot3 %.1f / top0 %.1f（门槛 ≤ -10 / ≤ -10 / ≤ -25）'
              % (d(p2, 'top3'), d(p2, 'bot3'), d(p2, 'top0')))
    else:
        print('FAIL era2 没有焦边：top3 %.1f / bot3 %.1f / top0 %.1f（要 ≤ -10 / ≤ -10 / ≤ -25）'
              % (d(p2, 'top3'), d(p2, 'bot3'), d(p2, 'top0')))
    # era3 砖墙：横灰缝（行轮廓大起大落）+ 竖灰缝（列高亮峰）
    if p3['rc'] >= 30.0 and p3['colmax'] >= 15.0:
        print('PASS era3 是砖墙：行轮廓起伏 %.1f（≥ 30，横灰缝）+ 竖缝亮峰 %.1f（≥ 15）' % (p3['rc'], p3['colmax']))
    else:
        print('FAIL era3 不像砖墙：行轮廓起伏 %.1f（要 ≥ 30）/ 竖缝亮峰 %.1f（要 ≥ 15）' % (p3['rc'], p3['colmax']))
    # era4 金边漆面：上下缘金边明显比中段亮
    if d(p4, 'top0') >= 20.0 and d(p4, 'bot0') >= 20.0:
        print('PASS era4 是金边：上下金边比中段亮 top0 %.1f / bot0 %.1f（≥ 20）' % (d(p4, 'top0'), d(p4, 'bot0')))
    else:
        print('FAIL era4 没有金边：top0 %.1f / bot0 %.1f（要 ≥ 20）' % (d(p4, 'top0'), d(p4, 'bot0')))
    # era1 原木：无亮缝/金线、无灰缝大起大落、底部压暗
    if p1['colmax'] <= 20.0 and p1['rc'] <= 45.0 and d(p1, 'bot0') <= -12.0:
        print('PASS era1 是原木：无亮竖缝 %.1f（≤ 20）、无灰缝起伏 %.1f（≤ 45）、落地压暗 %.1f（≤ -12）'
              % (p1['colmax'], p1['rc'], d(p1, 'bot0')))
    else:
        print('FAIL era1 不像原木：亮竖缝 %.1f（要 ≤ 20）/ 行起伏 %.1f（要 ≤ 45）/ 底边 %.1f（要 ≤ -12）'
              % (p1['colmax'], p1['rc'], d(p1, 'bot0')))
PY
)
if [ -z "$PYOUT" ]; then
    bad "像素分析脚本没出结果"
else
    echo "$PYOUT"
    NP=$(printf "%s\n" "$PYOUT" | grep -c "^PASS ")
    NFL=$(printf "%s\n" "$PYOUT" | grep -c "^FAIL ")
    PASS_N=$((PASS_N + NP))
    FAIL_N=$((FAIL_N + NFL))
fi

echo "== E 图证据 =="
for n in 1 2 3 4; do
    file="$SHOT_DIR/era$n.png"
    if [ ! -f "$file" ]; then bad "era$n.png 不存在"; continue; fi
    size=$(stat -c%s "$file" 2>/dev/null || echo 0)
    if [ "$size" -ge 60000 ]; then
        ok "era$n.png（${size} 字节）整帧存在"
    else
        bad "era$n.png 只有 ${size} 字节（黑帧/空图）"
    fi
done

echo ""
echo "判据汇总：PASS $PASS_N / FAIL $FAIL_N / SKIP $SKIP_N"
if [ "$FAIL_N" -eq 0 ] && [ "$SKIP_N" -eq 0 ] && [ "$PASS_N" -ge 18 ]; then
    echo "verdict=PASS"
    exit 0
fi
echo "verdict=FAIL"
exit 1
