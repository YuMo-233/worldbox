#!/usr/bin/env bash
# Item 372 门禁：读场景写下的读数（build/item372-hud-readings.txt）+ 源码静态链。
# 判据：S 静态（马卡龙色板 / 日志容器 mask+blur / 气泡圆角≥10 且无描边 / 把手元素）
#       R 计算样式（DOM 里真读到这些值） / G 拖动后位置变了且在屏内 / P 重开客户端后位置还在 / E 图证据
# 用法：bash ci/visual/scenario/worldbox/item372-hud-gate.sh [readings.txt]
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../../.." && pwd)"
RESULT="${1:-${VB_OUT_DIR:-$REPO/build}/item372-hud-readings.txt}"
SHOT_DIR="${VB_SHOT_DIR:-$REPO/docs/debug_shots/item372-hud}"
HUD_CSS="$REPO/src/main/resources/worldbox/pages/hud/hud.css"
LOG_HTML="$REPO/src/main/resources/worldbox/pages/hud/eventlog.html"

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

echo "=========== Item 372 门禁：HUD 皮肤 + 事件日志气泡 ==========="
echo "读数文件：$RESULT（$(wc -l <"$RESULT") 行）"

echo "== S 静态：色板 / 气泡 / 容器 / 把手 =="
for c in mint peach sakura sky lemon lavender; do
    if grep -q -- "--wb-color-accent-$c:" "$HUD_CSS" && grep -q -- "--wb-color-accent-$c-ink:" "$HUD_CSS"; then
        ok "马卡龙令牌 $c 与 $c-ink 都在 hud.css"
    else
        bad "hud.css 缺马卡龙令牌 $c / $c-ink"
    fi
done
grep -q -- "--wb-paper-fiber:" "$HUD_CSS" && ok "纸纹变量 --wb-paper-fiber 在" || bad "hud.css 缺纸纹变量"
if grep -q "mask-image:" "$HUD_CSS"; then ok "hud.css 有 mask-image 渐隐"; else bad "hud.css 没有 mask-image"; fi
if grep -q "backdrop-filter:" "$HUD_CSS"; then ok "hud.css 有 backdrop-filter 高斯模糊"; else bad "hud.css 没有 backdrop-filter"; fi
if grep -qF '.wb-log-handle {' "$HUD_CSS" && grep -q 'wb-log-handle' "$LOG_HTML"; then ok "日志把手：HTML 有 #log-handle 结构、CSS 有样式"; else bad "日志把手缺（HTML 或 CSS）"; fi
if grep -q 'wb-log-grip' "$LOG_HTML"; then ok "把手上有 ≡ 抓手"; else bad "把手缺抓手元素"; fi
# Item 372 修：日志标题与「第 N 天」徽标必须从 9px 抬到 13px（9px 特写糊成方块）
if grep -A4 '^.wb-log-title,' "$HUD_CSS" 2>/dev/null | grep -q 'font-size: var(--wb-font-body)'; then ok "日志标题/徽标已抬到正文档 13px"; else bad "日志标题/徽标还是 9px（hud.css 里没抬到 --wb-font-body）"; fi
if grep -qE 'transform: *scale' "$HUD_CSS"; then bad "hud.css 还有 transform: scale（非整数缩放就是马赛克的根因）"; else ok "hud.css 没有 transform: scale（缩放不是文字糊的原因）"; fi
if grep -qF -- '"--filter"' "$REPO/ci/visual/crop_png.py" && grep -qF '"smooth"' "$REPO/ci/visual/crop_png.py" && grep -q 'smooth' "$HERE/scenario.sh"; then ok "特写走双线性放大（最近邻把 13px 字放大成方块）"; else bad "特写还在用最近邻放大（汉字会成方块）"; fi
# Item 372 修：左下角那块黑底是 yumoai 的聊天 HUD 空板（--ya-surface #101216），不在本仓库画的
if grep -q '/yumoai hud off' "$HERE/scenario.sh"; then ok "场景里关掉了 yumoai 聊天 HUD（黑底不归世界 HUD）"; else bad "场景没关 yumoai HUD，左下角还会留一块黑底"; fi

echo "== R 计算样式：DOM 里真读到 =="
MASK=$(css_of 01 "mask-image" "#eventlog")
if printf "%s" "$MASK" | grep -q "gradient"; then ok "#eventlog mask-image = $(printf "%s" "$MASK" | cut -c1-72)…"; else bad "#eventlog mask-image 没读到渐变（读到「${MASK:-空}」）"; fi
BLUR=$(css_of 01 "backdrop-filter" "#eventlog")
if printf "%s" "$BLUR" | grep -q "blur"; then ok "#eventlog backdrop-filter = $BLUR"; else bad "#eventlog backdrop-filter 没读到 blur（读到「${BLUR:-空}」）"; fi
LOGBG=$(css_of 01 "background-color" "#eventlog")
if printf "%s" "$LOGBG" | grep -qiE "transparent|rgba\(0, ?0, ?0, ?0\)"; then ok "#eventlog 底板透明（$LOGBG）"; else bad "#eventlog 还有底板：${LOGBG:-空}"; fi
RADIUS=$(css_of 01 "border-radius" "#row-0")
RNUM=$(printf "%s" "$RADIUS" | sed -n "s/^\([0-9]\+\)px.*/\1/p")
if [ -n "$RNUM" ] && [ "$RNUM" -ge 10 ]; then ok "事件气泡圆角 = ${RNUM}px（>=10）"; else bad "事件气泡圆角没达到 10px（读到「${RADIUS:-空}」）"; fi
BORD=$(css_of 01 "border" "#row-0")
if [ -z "$BORD" ] || printf "%s" "$BORD" | grep -qiE "none|0px|0 solid"; then ok "事件气泡没有描边（border=${BORD:-none}）"; else bad "事件气泡还带描边：$BORD"; fi
FAM=$(css_of 01 "font-family" "#log-title-text")
# Item 372 修：标题与全 HUD 同字体（郁酱要求「同字体」），不再另拉一套衬线字族
if printf "%s" "$FAM" | grep -qiE '(^|[^a-z-])serif'; then bad "日志标题还在用衬线字族（$FAM）"; else ok "日志标题与 HUD 同一字体（$FAM）"; fi
FSIZE=$(css_of 01 "font-size" "#log-title-text")
FNUM=$(printf "%s" "$FSIZE" | sed -n "s/^\([0-9]\+\)px.*/\1/p")
if [ -n "$FNUM" ] && [ "$FNUM" -ge 13 ]; then ok "日志标题字号 = $FSIZE（整数 px，>=13）"; else bad "日志标题字号没到 13px（读到「${FSIZE:-空}」）"; fi
DAYF=$(css_of 01 "font-size" "#day-0")
DNUM=$(printf "%s" "$DAYF" | sed -n "s/^\([0-9]\+\)px.*/\1/p")
if [ -n "$DNUM" ] && [ "$DNUM" -ge 13 ]; then ok "日志「第 N 天」徽标字号 = $DAYF（>=13）"; else bad "日志徽标字号没到 13px（读到「${DAYF:-空}」）"; fi
# 字号必须整数 px：非整数会被重采样、笔画发毛（郁酱说的「非整数放大成马赛克」）
if printf "%s" "$FSIZE" | grep -qE "[0-9]+\.[0-9]"; then bad "日志标题字号不是整数 px（$FSIZE）"; else ok "日志标题字号是整数 px（$FSIZE）"; fi
HANDLE_R=$(css_of 01 "border-radius" "#log-handle")
if printf "%s" "$HANDLE_R" | grep -q "px"; then ok "把手是圆角条（border-radius=${HANDLE_R}）"; else bad "把手没有圆角（读到「${HANDLE_R:-空}」）"; fi
CHIPBG=$(css_of 01 "background-color" "#chip-phase")
# AUI 读回来的底色可能是 rgb(230,221,246) 也可能是 #E6DDF6，两种都认。
CHIPSUM=$(printf "%s" "$CHIPBG" | tr -d " " | sed -n "s/rgb(\([0-9]*\),\([0-9]*\),\([0-9]*\)).*/\1+\2+\3/p")
if [ -z "$CHIPSUM" ]; then
    HEX=$(printf "%s" "$CHIPBG" | sed -n "s/^#\([0-9a-fA-F]\{6\}\).*/\1/p")
    if [ -n "$HEX" ]; then
        CHIPSUM=$((0x${HEX:0:2} + 0x${HEX:2:2} + 0x${HEX:4:2}))
    fi
fi
if [ -n "$CHIPSUM" ]; then
    TOTAL=$((CHIPSUM))
    if [ "$TOTAL" -ge 600 ]; then ok "#chip-phase 底色 = $CHIPBG（三通道和 $TOTAL，马卡龙浅面）"; else bad "#chip-phase 还是暗底：$CHIPBG（三通道和 $TOTAL）"; fi
else
    bad "#chip-phase 底色读不出来或格式不认识：${CHIPBG:-空}"
fi

echo "== G 拖动：位置真的动了，而且还在屏幕里 =="
B2=$(box_of 02 "#eventlog")
B3=$(box_of 03 "#eventlog")
if [ -z "$B2" ] || [ -z "$B3" ]; then
    bad "拖动前后 #eventlog 框没量到（前=「$B2」后=「$B3」）"
else
    set -- $B2; bx=$1; by=$2; bw=$3; bh=$4
    set -- $B3; ax=$1; ay=$2; aw=$3; ah=$4
    DX=$((ax - bx)); DY=$((ay - by))
    if [ "$DX" -ge 60 ] && [ "$DY" -le -20 ]; then ok "拖动生效：($bx,$by) → ($ax,$ay)（Δ=$DX,$DY）"; else bad "拖动没生效：($bx,$by) → ($ax,$ay)（Δ=$DX,$DY）"; fi
    if [ "$ax" -ge 0 ] && [ "$ay" -ge 0 ] && [ $((ax + aw)) -le 854 ] && [ $((ay + ah)) -le 480 ]; then ok "拖后在屏内：($ax,$ay) ${aw}x${ah}"; else bad "拖后跑出屏幕：($ax,$ay) ${aw}x${ah}"; fi
fi

echo "== P 重开客户端后位置还在 =="
B4=$(box_of 04 "#eventlog")
if [ -z "$B4" ]; then
    bad "重开后 #eventlog 框没量到"
else
    set -- $B4; rx=$1; ry=$2; rw=$3; rh=$4
    if [ -n "${ax:-}" ]; then
        PX=$((rx - ax)); PY=$((ry - ay))
        [ "$PX" -lt 0 ] && PX=$((-PX))
        [ "$PY" -lt 0 ] && PY=$((-PY))
        if [ "$PX" -le 2 ] && [ "$PY" -le 2 ]; then ok "重开后仍在 ($rx,$ry)（与拖后 ($ax,$ay) 差 ${PX},${PY}px）"; else bad "重开后位置变了：拖后 ($ax,$ay) → 重开 ($rx,$ry)"; fi
    else
        skip "没有拖后框可比"
    fi
fi

echo "== E 图证据 =="
check_shot() {
    local name="$1" proves="$2" floor="$3" file size
    file="$SHOT_DIR/$name"
    if [ ! -f "$file" ]; then bad "$name 不存在"; return; fi
    size=$(stat -c%s "$file" 2>/dev/null || echo 0)
    if [ "$size" -ge "$floor" ]; then ok "$name（${size} 字节）证明：$proves"; else bad "$name 只有 ${size} 字节（黑帧/空图，门槛 ${floor}）"; fi
}
check_shot "01-hud-skin.png" "常规 HUD 整帧：状态条马卡龙 chip + 选中面板纸面" 100000
check_shot "01b-hud-skin-closeup.png" "状态条特写（4 倍）：纸纹 / 描边 / 六个马卡龙面" 2500
check_shot "02-log-before-drag.png" "事件日志气泡（拖动前整帧）" 100000
check_shot "02b-log-closeup.png" "日志特写（4 倍）：圆角气泡 + 顶底 mask 渐隐 + 柠檬把手" 2500
check_shot "03-log-after-drag.png" "同场景拖动后整帧：日志移到右上" 100000
check_shot "03b-log-after-drag-closeup.png" "拖动后日志特写（4 倍）" 2500
check_shot "04-log-after-restart.png" "重开客户端后整帧：日志仍在拖动后的位置" 100000
check_shot "04b-log-after-restart-closeup.png" "重开后日志特写（4 倍）" 2500

echo ""
echo "判据汇总：PASS $PASS_N / FAIL $FAIL_N / SKIP $SKIP_N"
if [ "$FAIL_N" -eq 0 ] && [ "$PASS_N" -ge 20 ]; then
    echo "verdict=PASS"
    exit 0
fi
echo "verdict=FAIL"
exit 1
