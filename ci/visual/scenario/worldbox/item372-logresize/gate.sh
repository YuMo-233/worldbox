#!/usr/bin/env bash
# Item 372 评论 e5002：事件日志面板高度可拖 + 排版密度 —— 视觉门禁。
# 判据：① 静态：热区 DOM/CSS/命令/日志/纯函数都在；② 默认高度没变（仍是 --wb-ov-h 预算）；
# ③ 按住底部热区拖动后高度确实变化 ≥60px；④ 上限夹边（底边留 60px 不越界）；⑤ 下限夹边（≥3 行）；
# ⑥ 位置与尺寸一起落盘、重开客户端后高度保留；⑦ 图证据非空。
# 用法：bash ci/visual/scenario/worldbox/item372-logresize-gate.sh [readings.txt]
set -uo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../../.." && pwd)"
SHOT_DIR="${VB_SHOT_DIR:-$REPO/docs/debug_shots/item372-logresize}"
RESULT="${1:-${VB_OUT_DIR:-$REPO/build}/item372-logresize-readings.txt}"
PASS_N=0; FAIL_N=0; SKIP_N=0
ok(){ PASS_N=$((PASS_N+1)); echo "  [PASS] $*"; }
bad(){ FAIL_N=$((FAIL_N+1)); echo "  [FAIL] $*"; }
skip(){ SKIP_N=$((SKIP_N+1)); echo "  [SKIP] $*"; }

HTML="$REPO/src/main/resources/worldbox/pages/hud/eventlog.html"
CSS="$REPO/src/main/resources/worldbox/pages/hud/hud.css"
VC="$REPO/src/main/java/com/yumo233/worldbox/client/ViewCommands.java"
ELP="$REPO/src/main/java/com/yumo233/worldbox/client/ui/EventLogPanel.java"
ELD="$REPO/src/main/java/com/yumo233/worldbox/client/ui/EventLogDrag.java"
ELDT="$REPO/src/test/java/com/yumo233/worldbox/client/ui/EventLogDragTest.java"

# 读数字：场景用 "  reading <key> <v1> [v2 v3 v4]" 落盘，这里按 key 取第 n 列。
rv(){ awk -v k="$1" -v i="${2:-3}" '{ sub(/.*reading /, "reading "); if ($1=="reading" && $2==k) { print $i; exit } }' "$RESULT"; }

echo "== A 静态存在性 =="
[ -f "$HTML" ] && ok "eventlog.html 存在" || bad "eventlog.html 不存在"
grep -q "wb-log-resize" "$HTML" && ok "eventlog.html 有 #log-resize 热区 DOM" || bad "eventlog.html 缺 #log-resize"
grep -q "logresize" "$VC" && ok "ViewCommands 注册 logresize" || bad "ViewCommands 缺 logresize"
grep -q "eventlog-resize" "$ELP" && ok "EventLogPanel 有 [eventlog-resize] 日志" || bad "EventLogPanel 缺 [eventlog-resize] 日志"
grep -q "MIN_ROWS = 3" "$ELD" && ok "EventLogDrag 下限 3 行" || bad "EventLogDrag 缺 MIN_ROWS=3"
grep -q "parsePosition" "$ELD" && ok "持久化兼容两/三/四段 parsePosition" || bad "EventLogDrag 缺 parsePosition"
grep -q "parseHeight" "$ELD" && ok "持久化带高度 parseHeight" || bad "EventLogDrag 缺 parseHeight"
grep -q "parseRows" "$ELDT" && ok "EventLogDragTest 已加行数用例" || bad "EventLogDragTest 缺行数用例"
grep -q "parseHeight" "$ELDT" && ok "EventLogDragTest 已加高度用例" || bad "EventLogDragTest 缺高度用例"

css_seg(){
    [ -f "$CSS" ] || { bad "hud.css 不存在"; return; }
    if sed -n "/^$1 *{/,/^}/p" "$CSS" | grep -q "$2"; then
        ok "hud.css $1 段含 $2"
    else
        bad "hud.css $1 段缺 $2"
    fi
}
css_seg ".wb-log-resize" "height: 8px"
css_seg ".wb-log-resize" "ns-resize"
grep -q "height: var(--wb-ov-h" "$CSS" && ok "#eventlog 默认高度仍接 --wb-ov-h 预算" || bad "#eventlog 默认高度规则被改"

echo "== B 默认排版密度（默认高度未变） =="
H1=$(rv height01)
VH=$(rv shot01 4)
if [ -n "$H1" ] && [ -n "$VH" ]; then
    ok "默认高度 $H1 px / 视口高 $VH px"
    if [ "$H1" -gt 60 ] && [ "$H1" -lt "$VH" ]; then ok "默认高度是中档预算（未压到地板/天花板）"; else bad "默认高度异常：$H1 / 视口 $VH"; fi
else skip "默认高度或视口高读数缺失"
fi

echo "== C 热区尺寸与拖动改变高度 =="
RESIZE_H=$(rv handle_height)
[ "${RESIZE_H:-}" = "8" ] && ok "#log-resize 高 8px" || bad "#log-resize 高不是 8px（$RESIZE_H）"
H2=$(rv height02)
if [ -n "$H1" ] && [ -n "$H2" ]; then
    D=$((H2 - H1))
    if [ "$D" -ge 60 ]; then ok "拖动后高度 +${D}px（≥60，拖动确实生效）"; else bad "拖动后高度只 +${D}px（门槛 60）"; fi
else skip "拖动前后高度读数不全"
fi

echo "== D 夹边：上限不越界、下限 ≥3 行 =="
B3Y=$(rv box03 4); H3=$(rv height03)
if [ -n "$B3Y" ] && [ -n "$H3" ] && [ -n "$VH" ]; then
    BOTTOM=$((B3Y + H3)); LIMIT=$((VH - 60))
    if [ "$BOTTOM" -le "$LIMIT" ]; then ok "上限夹边：底边 $BOTTOM ≤ 视口底留白 $LIMIT（不越界）"; else bad "上限夹边失败：底边 $BOTTOM > $LIMIT"; fi
else skip "上限读数不全"
fi
if [ -n "$H1" ] && [ -n "$H3" ] && [ "$H3" -gt "$H1" ]; then ok "logresize 上限命令拉高面板：$H1 → $H3"; else bad "上限命令没拉高：$H1 → $H3"; fi
H4=$(rv height04)
if [ -n "$H4" ]; then
    if [ -n "$H3" ] && [ "$H4" -lt "$H3" ] && [ "$H4" -ge 40 ]; then ok "下限夹边：$H4 px（缩到 3 行，且低于上限）"; else bad "下限夹边异常：$H4 px"; fi
else skip "下限高度读数缺失"
fi

echo "== E 持久化（位置与尺寸一起落盘、重开保留） =="
POS=$(rv persist)
if echo "$POS" | grep -Eq "^[0-9]+([.][0-9]+)?,[0-9]+([.][0-9]+)?,[0-9]+,[0-9]+([.][0-9]+)?$"; then ok "持久化文件是四段 x,y,rows,height：$POS"; else bad "持久化文件格式不对：$POS"; fi
H5=$(rv height05)
if [ -n "$H4" ] && [ -n "$H5" ]; then
    PD=$((H5 - H4)); [ "$PD" -lt 0 ] && PD=$((-PD))
    if [ "$PD" -le 2 ]; then ok "重开客户端后高度保留（$H4 → $H5，差 ${PD}px）"; else bad "重开后高度变了：$H4 → $H5"; fi
else skip "重开高度读数不全"
fi

echo "== F 图证据 =="
check_shot(){
    local name="$1" proves="$2" floor="$3" file size
    file="$SHOT_DIR/$name"
    if [ ! -f "$file" ]; then bad "$name 不存在"; return; fi
    size=$(stat -c%s "$file" 2>/dev/null || echo 0)
    if [ "$size" -ge "$floor" ]; then ok "$name（${size} 字节）证明：$proves"; else bad "$name 只有 ${size} 字节（黑帧/空图，门槛 ${floor}）"; fi
}
check_shot "01-log-default.png" "默认高度的事件日志面板整帧（排版密度基线）" 100000
check_shot "01b-log-default-closeup.png" "默认面板特写（4 倍）：行内容与留白" 2500
check_shot "02-log-after-drag.png" "拖高 120px 后整帧：面板变高、行数增多" 100000
check_shot "02b-log-after-drag-closeup.png" "拖高后特写（4 倍）" 2500
check_shot "03-log-max.png" "拉到上限整帧：底边留白 60px 不越界" 100000
check_shot "03b-log-max-closeup.png" "上限特写（4 倍）" 2500
check_shot "04-log-min.png" "缩到下限（3 行）整帧" 100000
check_shot "04b-log-min-closeup.png" "下限特写（4 倍）" 2500
check_shot "05-log-after-restart.png" "重开客户端整帧：高度保留" 100000
check_shot "05b-log-after-restart-closeup.png" "重开后特写（4 倍）" 2500

echo ""
echo "判据汇总：PASS $PASS_N / FAIL $FAIL_N / SKIP $SKIP_N"
if [ "$FAIL_N" -eq 0 ] && [ "$SKIP_N" -eq 0 ] && [ "$PASS_N" -ge 22 ]; then
    echo "verdict=PASS"
    exit 0
fi
echo "verdict=FAIL"
exit 1
