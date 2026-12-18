#!/usr/bin/env bash
# Item 397 门禁：顶栏 6 枚 chip 的背景（重点盯第 4 城市 / 第 5 军队）。
#
# 判据（读数由 item397-chip-bg/scenario.sh 生成，chips.png 在 $VB_SHOT_DIR）：
#   S 静态   hud.css 里顶栏 chip 有纯色底规则（.wb-status .wb-chip：background-image: none）
#   D 读数   6 枚 chip 的 background-color 非空、background-image 为 none；城市 / 军队 chip 底色与 day chip 一致
#   P 像素   按读数边框盒裁每枚 chip 内区，与该 chip 计算底色的覆盖率 ≥ 0.30（被后景穿透时 ≈ 0）
#   E 图证据  chips.png 存在、字节数合理
# 用法：bash ci/visual/scenario/worldbox/item397-chip-bg-gate.sh [readings.txt]
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../../.." && pwd)"
RESULT="${1:-${VB_OUT_DIR:-$REPO/build}/item397-chip-bg-readings.txt}"
SHOT_DIR="${VB_SHOT_DIR:-$REPO/docs/debug_shots/item397-chip-bg}"
HUD_CSS="$REPO/src/main/resources/worldbox/pages/hud/hud.css"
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

key_value() {
    local key="$1" line
    line=$(grep -aF "$key=" "$RESULT" | head -1)
    line=${line#*$key=}
    echo "$line"
}

reading_field() {
    local tag="$1" field="$2" line
    line=$(grep -aF "$tag.$field=" "$RESULT" | head -1)
    line=${line#*$tag.$field=}
    echo "$line"
}

box_field() {
    local tag="$1" name="$2" val
    val=$(reading_field "$tag" box)
    echo "$val" | awk -v n="$name" '{print $n}'
}

echo "=========== Item 397 门禁：顶栏 chip 背景（城市 / 军队） ==========="
echo "读数文件：$RESULT（$(wc -l <"$RESULT") 行）"

echo "== S 静态：顶栏 chip 纯色底规则 =="
if grep -q '.wb-status .wb-chip {' "$HUD_CSS"; then
    ok "hud.css 有 .wb-status .wb-chip 纯色底规则"
else
    bad "hud.css 缺 .wb-status .wb-chip 纯色底规则"
fi
if grep -A4 '.wb-status .wb-chip {' "$HUD_CSS" | grep -q 'background-image: none;'; then
    ok "顶栏 chip 的 background-image 已置 none（只用纯色底）"
else
    bad "顶栏 chip 的 background-image 未置 none"
fi

echo "== D 读数：6 枚 chip 计算样式与几何 =="
count=$(reading_field chips count)
if [ "$count" = "6" ]; then
    ok "chips.count=6"
else
    bad "chips.count=${count:-空}（要 6）"
fi
sy=$(box_field status 2); sw=$(box_field status 3); sh=$(box_field status 4)
if [ -n "$sy" ] && [ -n "$sw" ] && [ -n "$sh" ]; then
    if awk "BEGIN{exit !($sy <= 2 && $sw >= 800 && $sh >= 18 && $sh <= 32)}"; then
        ok "顶栏 .wb-status 框在顶部且横跨屏：y=$sy w=$sw h=$sh"
    else
        bad "顶栏 .wb-status 框异常：y=$sy w=$sw h=$sh（要 y≤2、w≥800、18≤h≤32）"
    fi
else
    bad "没读到顶栏 .wb-status 边框盒"
fi
city_idx=$(key_value city_chip)
army_idx=$(key_value army_chip)
if [ -n "$city_idx" ] && [ "$city_idx" != "0" ] && [ -n "$army_idx" ] && [ "$army_idx" != "0" ] && [ "$city_idx" != "$army_idx" ]; then
    ok "城市 / 军队 chip 已归位：city_chip=$city_idx army_chip=$army_idx"
else
    bad "城市 / 军队 chip 归位失败：city_chip=${city_idx:-空} army_chip=${army_idx:-空}"
fi
day_bg=$(reading_field chip2 bg_color)
day_img=$(reading_field chip2 bg_image)
for i in 1 2 3 4 5 6; do
    cw=$(box_field "chip$i" 3); ch=$(box_field "chip$i" 4)
    bg=$(reading_field "chip$i" bg_color)
    img=$(reading_field "chip$i" bg_image)
    if [ -z "$cw" ] || [ -z "$ch" ]; then
        bad "chip$i 没读到边框盒"
    elif awk "BEGIN{exit !($cw >= 30 && $ch >= 12)}"; then
        ok "chip$i 框宽高正常：${cw}x${ch}"
    else
        bad "chip$i 框过小：${cw}x${ch}"
    fi
    case "$bg" in
        ""|transparent|"rgba(0, 0, 0, 0)"|"rgba(0,0,0,0)")
            bad "chip$i background-color 透明/未读到：「${bg}」" ;;
        *)
            ok "chip$i background-color=${bg}" ;;
    esac
    case "$img" in
        none|"")
            ok "chip$i background-image=none（纯色底）" ;;
        *)
            bad "chip$i background-image 仍有渐变层（${#img} 字）：「${img:0:40}」" ;;
    esac
done
for idx in "$city_idx" "$army_idx"; do
    case "$idx" in
        ""|0) continue ;;
    esac
    bg=$(reading_field "chip$idx" bg_color)
    img=$(reading_field "chip$idx" bg_image)
    if [ "$bg" = "$day_bg" ]; then
        ok "chip$idx 底色与 day chip 一致（$bg）"
    else
        bad "chip$idx 底色与 day chip 不一致：${bg} vs ${day_bg}"
    fi
    if [ "$img" = "$day_img" ]; then
        ok "chip$idx 背景图与 day chip 一致"
    else
        bad "chip$idx 背景图与 day chip 不一致"
    fi
done
sbs=$(reading_field status bg_size)
sbr=$(reading_field status bg_repeat)
sbi=$(reading_field status bg_image)
if [ -n "$sbs" ] && [ -n "$sbr" ] && [[ "$sbs" != *,* ]] && [[ "$sbr" != *,* ]]; then
    ok "顶栏 background-size / background-repeat 单值：size=${sbs} repeat=${sbr}"
else
    bad "顶栏 size/repeat 不是单值：size=${sbs:-空} repeat=${sbr:-空}"
fi
case "$sbi" in
    *gradient*) ok "顶栏 background-image 已解析成渐变（${#sbi} 字）" ;;
    *) bad "顶栏 background-image 空/none：${sbi:-空}" ;;
esac

echo "== P 像素：按边框盒裁 chip 内区，底色覆盖率 =="
PYOUT=$("$PYTHON" - "$RESULT" "$SHOT_DIR" "$REPO" <<'PY'
import os, re, sys
result, shot_dir, repo = sys.argv[1], sys.argv[2], sys.argv[3]
sys.path.insert(0, repo + '/ci/visual')
from png_stats import _decode_png

fields = {}
for line in open(result, encoding='utf-8', errors='replace'):
    line = line.strip()
    if '=' in line and not line.startswith('===='):
        k, v = line.split('=', 1)
        fields[k.strip()] = v.strip()

def parse_color(s):
    s = (s or '').strip()
    if s.startswith('#'):
        h = s[1:7]
        return int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16)
    nums = re.findall(r'\d+', s)
    if len(nums) >= 3:
        return int(nums[0]), int(nums[1]), int(nums[2])
    raise ValueError(s)

def cbox(tag):
    return [float(x) for x in fields.get(tag + '.box', '').split()]

path = os.path.join(shot_dir, 'chips.png')
if not os.path.exists(path):
    print('FAIL chips.png 不存在：%s' % path)
    sys.exit(3)
w, h, px = _decode_png(path)
sb = cbox('status')
if len(sb) != 4:
    print('FAIL 读数缺 status.box')
    sys.exit(3)
scale = w / sb[2] if sb[2] > 0 else 1.0
city_idx = fields.get('city_chip', '')
army_idx = fields.get('army_chip', '')
inset = max(2, int(round(3 * scale)))
fracs = {}
for i in range(1, 7):
    b = cbox('chip%d' % i)
    if len(b) != 4:
        print('FAIL 读数缺 chip%d.box' % i)
        continue
    exp = parse_color(fields.get('chip%d.bg_color' % i, ''))
    x0 = int(round(b[0] * scale)) + inset
    y0 = int(round(b[1] * scale)) + inset
    x1 = int(round((b[0] + b[2]) * scale)) - inset
    y1 = int(round((b[1] + b[3]) * scale)) - inset
    x0 = max(0, x0); y0 = max(0, y0); x1 = min(w, x1); y1 = min(h, y1)
    tot = hit = 0
    if x1 > x0 and y1 > y0:
        for yy in range(y0, y1):
            row = yy * w
            for xx in range(x0, x1):
                c = px[row + xx]
                tot += 1
                if max(abs(c[k] - exp[k]) for k in range(3)) <= 12:
                    hit += 1
    frac = hit / tot if tot else 0.0
    fracs[i] = frac
    label = '（城市）' if str(i) == city_idx else ('（军队）' if str(i) == army_idx else '')
    if frac >= 0.30:
        print('PASS chip%d%s 底色覆盖率 %.3f（期望 rgb%s，≥ 0.30）' % (i, label, frac, exp))
    else:
        print('FAIL chip%d%s 底色覆盖率只有 %.3f（期望 rgb%s，要 ≥ 0.30 —— 背景被后景穿透）'
              % (i, label, frac, exp))
if '2' in fracs:
    for idx in (city_idx, army_idx):
        try:
            j = int(idx)
        except Exception:
            continue
        if j in fracs and fracs[j] < 0.5 * fracs.get(2, 1.0):
            print('FAIL chip%d 底色覆盖率 %.3f 低于 day chip2 的一半（%.3f）'
                  % (j, fracs[j], 0.5 * fracs.get(2, 1.0)))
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
file="$SHOT_DIR/chips.png"
if [ ! -f "$file" ]; then
    bad "chips.png 不存在"
else
    size=$(stat -c%s "$file" 2>/dev/null || echo 0)
    if [ "$size" -ge 60000 ]; then
        ok "chips.png（${size} 字节）整帧存在"
    else
        bad "chips.png 只有 ${size} 字节（黑帧/空图）"
    fi
fi

echo ""
echo "判据汇总：PASS $PASS_N / FAIL $FAIL_N / SKIP $SKIP_N"
if [ "$FAIL_N" -eq 0 ] && [ "$SKIP_N" -eq 0 ] && [ "$PASS_N" -ge 15 ]; then
    echo "verdict=PASS"
    exit 0
fi
echo "verdict=FAIL"
exit 1
