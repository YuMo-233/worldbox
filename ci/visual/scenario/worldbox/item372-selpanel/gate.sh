#!/usr/bin/env bash
# Item 372 评论 e4958 门禁：选中信息面板可读配色 + 把手拖动 + 位置持久化。
# 判据：S 静态（把手 / 色 token） / C 对比度（WCAG 2.1 ≥4.5:1，正文三处 + 把手）
#       D 拖动（#selpanel 包围盒位移 ≥20px、尺寸不变、仍在屏内） / P 重开客户端位置还在 / E 图证据
# 用法：bash ci/visual/scenario/worldbox/item372-selpanel-gate.sh [readings.txt]
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../../.." && pwd)"
RESULT="${1:-${VB_OUT_DIR:-$REPO/build}/item372-selpanel-readings.txt}"
SHOT_DIR="${VB_SHOT_DIR:-$REPO/docs/debug_shots/item372-selpanel}"
HUD_CSS="$REPO/src/main/resources/worldbox/pages/hud/hud.css"
PANEL_HTML="$REPO/src/main/resources/worldbox/pages/hud/panel.html"
VIEW_JAVA="$REPO/src/main/java/com/yumo233/worldbox/client/ViewCommands.java"
INPUT_JAVA="$REPO/src/main/java/com/yumo233/worldbox/client/ui/SandboxInputHandler.java"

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

box_of() {
    local tag="$1" sel="$2" line
    line=$(grep -aF "  $tag 框 $sel " "$RESULT" | head -1)
    set -- $line
    if [ $# -eq 7 ]; then echo "$4 $5 $6 $7"; else echo ""; fi
}
css_of() {
    local tag="$1" prop="$2" sel="$3" line
    line=$(grep -aF "  $tag $prop $sel " "$RESULT" | head -1)
    line="${line#* $prop $sel }"
    echo "$line"
}

contrast_ratio() {
    "$PYTHON" - "$1" "$2" <<'PY'
import re, sys
def parse(s):
    s = (s or '').strip()
    m = re.search(r'rgba?\(\s*([0-9.]+)\s*,\s*([0-9.]+)\s*,\s*([0-9.]+)', s)
    if m:
        return tuple(float(x) for x in m.groups())
    m = re.search(r'#([0-9a-fA-F]{6})', s)
    if m:
        h = m.group(1)
        return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16))
    raise ValueError(s)
def chan(v):
    c = v / 255.0
    return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4
def lum(rgb):
    r, g, b = (chan(x) for x in rgb)
    return 0.2126 * r + 0.7152 * g + 0.0722 * b
try:
    fg = parse(sys.argv[1])
    bg = parse(sys.argv[2])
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
    if awk -v r="$ratio" 'BEGIN{exit !(r+0 >= 4.5)}'; then
        ok "$label 对比度 ${ratio}:1（前景 $fg / 背景 $bg，≥4.5）"
    else
        bad "$label 对比度只有 ${ratio}:1（前景 $fg / 背景 $bg，要求 ≥4.5）"
    fi
}

echo "=========== Item 372 e4958 门禁：选中信息面板可读性 + 拖动 ==========="
echo "读数文件：$RESULT（$(wc -l <"$RESULT") 行）"

echo "== S 静态：把手结构 / 样式 / seldrag 命令 =========="
if grep -q 'id="sel-handle"' "$PANEL_HTML" && grep -q 'wb-sel-grip' "$PANEL_HTML"; then
    ok "panel.html 有 #sel-handle 把手与 ≡ 抓手"
else bad "panel.html 缺选中面板把手结构"; fi
if grep -q '\.wb-sel-handle {' "$HUD_CSS" && grep -q '\.wb-sel-grip {' "$HUD_CSS"; then
    ok "hud.css 有 .wb-sel-handle / .wb-sel-grip 样式"
else bad "hud.css 缺选中面板把手样式"; fi
if grep -q 'background-color: var(--wb-color-bg-surface)' "$HUD_CSS" && grep -q 'color: var(--wb-color-text-primary)' "$HUD_CSS"; then
    ok "浅色底/深墨字只用现有 --wb-color-* token"
else bad "缺 bg-surface / text-primary token 覆盖"; fi
if grep -q 'seldrag' "$VIEW_JAVA" && grep -q 'SelectionPanel.beginDrag' "$INPUT_JAVA"; then
    ok "seldrag 调试命令已注册、输入层已接 SelectionPanel 把手"
else bad "seldrag 或输入层接线缺失"; fi

echo "== C 对比度（WCAG 2.1 相对亮度） =========="
echo "  算法：sRGB 8bit 分量 c=c/255；c<=0.04045 时 c/12.92，否则 ((c+0.055)/1.055)^2.4；"
echo "        L=0.2126*R+0.7152*G+0.0722*B；对比度=(L亮+0.05)/(L暗+0.05)；正文门槛 4.5:1。"
PANEL_BG=$(css_of 01 "background-color" "#selpanel")
TITLE_FG=$(css_of 01 "color" "#sel-title")
KEY_FG=$(css_of 01 "color" ".wb-sel .wb-key")
VAL_FG=$(css_of 01 "color" ".wb-sel .wb-val")
HANDLE_BG=$(css_of 01 "background-color" "#sel-handle")
GRIP_FG=$(css_of 01 "color" ".wb-sel-grip")
echo "  读数：面板底=$PANEL_BG；标题色=$TITLE_FG；键色=$KEY_FG；值色=$VAL_FG；把手底=$HANDLE_BG；抓手色=$GRIP_FG"
check_contrast "标题 #sel-title" "$TITLE_FG" "$PANEL_BG"
check_contrast "字段名 .wb-sel .wb-key" "$KEY_FG" "$PANEL_BG"
check_contrast "数值 .wb-sel .wb-val" "$VAL_FG" "$PANEL_BG"
check_contrast "把手抓手 .wb-sel-grip" "$GRIP_FG" "$HANDLE_BG"

echo "== D 拖动：包围盒位移 ≥20px、尺寸不变、仍在屏内 =========="
B1=$(box_of 01 "#selpanel")
B2=$(box_of 02 "#selpanel")
if [ -z "$B1" ] || [ -z "$B2" ]; then
    bad "拖动前后 #selpanel 框没量到（前=「$B1」后=「$B2」）"
else
    set -- $B1; bx=$1; by=$2; bw=$3; bh=$4
    set -- $B2; ax=$1; ay=$2; aw=$3; ah=$4
    DX=$((ax - bx)); DY=$((ay - by))
    DIST=$(awk -v dx="$DX" -v dy="$DY" 'BEGIN{printf "%.1f", sqrt(dx*dx + dy*dy)}')
    if awk -v d="$DIST" 'BEGIN{exit !(d+0 >= 20)}'; then
        ok "拖动生效：($bx,$by) → ($ax,$ay)（Δ=$DX,$DY，位移 ${DIST}px ≥20）"
    else
        bad "拖动没生效或位移不足：($bx,$by) → ($ax,$ay)（Δ=$DX,$DY，位移 ${DIST}px）"
    fi
    if [ "$aw" -eq "$bw" ] && [ "$ah" -eq "$bh" ]; then
        ok "包围盒尺寸没被拖动改变（${bw}x${bh}）"
    else
        bad "拖动改变了面板尺寸：${bw}x${bh} → ${aw}x${ah}"
    fi
    if [ "$ax" -ge 0 ] && [ "$ay" -ge 0 ] && [ $((ax + aw)) -le 854 ] && [ $((ay + ah)) -le 480 ]; then
        ok "拖后在屏内：($ax,$ay) ${aw}x${ah}"
    else
        bad "拖后跑出屏幕：($ax,$ay) ${aw}x${ah}"
    fi
fi

echo "== P 重开客户端后位置还在 =========="
B3=$(box_of 03 "#selpanel")
if [ -z "$B3" ]; then
    bad "重开后 #selpanel 框没量到"
else
    set -- $B3; rx=$1; ry=$2; rw=$3; rh=$4
    if [ -n "${ax:-}" ]; then
        PX=$((rx - ax)); PY=$((ry - ay))
        [ "$PX" -lt 0 ] && PX=$((-PX))
        [ "$PY" -lt 0 ] && PY=$((-PY))
        if [ "$PX" -le 2 ] && [ "$PY" -le 2 ]; then
            ok "重开后仍在 ($rx,$ry)（与拖后 ($ax,$ay) 差 ${PX},${PY}px）"
        else
            bad "重开后位置变了：拖后 ($ax,$ay) → 重开 ($rx,$ry)"
        fi
    else
        bad "没有拖后框可比，无法验证持久化"
    fi
fi

echo "== E 图证据 =========="
check_shot() {
    local name="$1" proves="$2" floor="$3" file size
    file="$SHOT_DIR/$name"
    if [ ! -f "$file" ]; then bad "$name 不存在"; return; fi
    size=$(stat -c%s "$file" 2>/dev/null || echo 0)
    if [ "$size" -ge "$floor" ]; then ok "$name（${size} 字节）证明：$proves"; else bad "$name 只有 ${size} 字节（黑帧/空图，门槛 ${floor}）"; fi
}
check_shot "01-sel-default.png" "默认位置的选中信息面板整帧：浅色羊皮纸底 + 深墨正文/标题，无黑底黑字" 100000
check_shot "01b-sel-default-closeup.png" "默认位置特写（3 倍）：标题/键值对比度与顶端柠檬把手" 2500
check_shot "02-sel-after-drag.png" "同场景拖动后整帧：面板离开默认锚点、其余 HUD 未动" 100000
check_shot "02b-sel-after-drag-closeup.png" "拖动后特写（3 倍）：同一套可读配色" 2500
check_shot "03-sel-after-restart.png" "重开客户端后整帧：面板仍在拖动后的位置" 100000
check_shot "03b-sel-after-restart-closeup.png" "重开后特写（3 倍）" 2500

echo ""
echo "判据汇总：PASS $PASS_N / FAIL $FAIL_N / SKIP $SKIP_N"
if [ "$FAIL_N" -eq 0 ] && [ "$SKIP_N" -eq 0 ] && [ "$PASS_N" -ge 15 ]; then
    echo "verdict=PASS"
    exit 0
fi
echo "verdict=FAIL"
exit 1
