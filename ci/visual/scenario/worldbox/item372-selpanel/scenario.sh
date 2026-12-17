#!/usr/bin/env bash
# Item 372 评论 e4958 云端场景：选中信息面板（#selpanel）可读配色 + 顶端把手拖动 + 位置持久化。
#
# 读数写进 build/item372-selpanel-readings.txt，由 item372-selpanel-gate.sh 离线判：
#   01 默认位置（配色/把手读数 + 整帧/特写）
#   02 按住把手拖到左下方（位移读数 + 整帧/特写）
#   03 重开客户端后仍在拖到的位置（持久化）
# 固定 guiScale=1（逻辑 854×480）。$1 = 语言（默认 zh_cn）。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "${VB_LIB_DIR:-$HERE/../../../}/lib.sh"

LANG_IN="${1:-zh_cn}"
case "$LANG_IN" in en_us|zh_cn) CLIENT_LANG="$LANG_IN" ;; *) CLIENT_LANG="zh_cn" ;; esac
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item372-selpanel}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/item372-selpanel}"
RUN_DIR="${VB_RUN_DIR:-run}"
BUILD_DIR="${VB_OUT_DIR:-build}"
RESULT="$BUILD_DIR/item372-selpanel-readings.txt"
AUI_PY="$HERE/../../../aui_dom.py"
CROP_PY="$HERE/../../../crop_png.py"
OPTS="$RUN_DIR/options.txt"
mkdir -p "$OUT" "$BUILD_DIR"
: >"$RESULT"

note() { echo "$*" | tee -a "$RESULT"; }
srv() { local r; r=$(vb_server_cmd "$1"); note "> $1 => $r"; }
cli() { local r; r=$(vb_cmd "$1"); note "> [C] $1 => $r"; }

shot() {
    local file="$OUT/$1"
    vb_shot "$file"
    local size=$(stat -c%s "$file" 2>/dev/null || echo 0)
    note "  shot $1 ${size} 字节"
}
crop() {
    local src="$1" dst="$2" x="$3" y="$4" w="$5" h="$6" scale="$7" resample="${8:-nearest}"
    [ "$w" -lt 8 ] && w=8
    [ "$h" -lt 8 ] && h=8
    [ "$x" -lt 0 ] && { w=$((w + x)); x=0; }
    [ "$y" -lt 0 ] && { h=$((h + y)); y=0; }
    [ $((x + w)) -gt 854 ] && w=$((854 - x))
    [ $((y + h)) -gt 480 ] && h=$((480 - y))
    note "  特写 $dst 裁 $x,$y,$w,$h ×$scale"
    python3 "$CROP_PY" --in "$OUT/$src" --out "$OUT/$dst" --rect "$x,$y,$w,$h" --scale "$scale" --filter "$resample" >>"$RESULT" 2>&1 || note "  【失败】裁 $dst"
}

dom_box() {
    local tag="$1" sel="$2" out
    out=$(python3 "$AUI_PY" borderbox "$sel" 2>/dev/null)
    if [ $? -eq 0 ] && [ -n "$out" ]; then note "  $tag 框 $sel $out"; else note "  $tag 框 $sel 没量到"; fi
}
dom_css() {
    local tag="$1" prop="$2" sel="$3" out val
    out=$(python3 "$AUI_PY" css "$sel" 2>/dev/null)
    val=$(printf "%s" "$out" | tr ";{}" "\n\n\n" | sed -n "s/^ *$prop *: *//p" | head -1)
    if [ -n "$val" ]; then note "  $tag $prop $sel $val"; else note "  $tag $prop $sel 没读到"; fi
}

wait_box() {
    local sel="$1" i out
    for i in $(seq 1 25); do
        out=$(python3 "$AUI_PY" borderbox "$sel" 2>/dev/null)
        if [ $? -eq 0 ] && [ -n "$out" ]; then return 0; fi
        sleep 1
    done
    return 1
}

stop_game() {
    local baseline="$BUILD_DIR/java-before.txt" pid
    for pid in $(pgrep -f "java" 2>/dev/null || true); do
        grep -q "GradleDaemon" "/proc/$pid/cmdline" 2>/dev/null && continue
        if [ -f "$baseline" ] && grep -qx "$pid" "$baseline"; then continue; fi
        kill "$pid" 2>/dev/null || true
    done
    local i
    for i in $(seq 1 30); do curl -s --max-time 2 "$VB_BASE/api/health" >/dev/null 2>&1 || return 0; sleep 1; done
}

enter_sandbox() {
    local resp
    resp=$(VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
        "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}")
    note "  建世界 返回=$resp"
    sleep 12
    srv "/gamerule fallDamage false"
    srv "/execute as @a at @s run worldbox enter"
    sleep 10
    srv "/worldbox setup start"
    sleep 2
    srv "/execute in worldbox:sandbox run gamerule doDaylightCycle false"
    srv "/execute in worldbox:sandbox run gamerule doWeatherCycle false"
    srv "/execute in worldbox:sandbox run time set 6000"
    srv "/execute in worldbox:sandbox run weather clear"
}

start_client() {
    bash "${VB_LIB_DIR:-$HERE/../../../}/client.sh" start 2>&1 | tee -a "$RESULT" | tail -3
    vb_wait_client || note "  【失败】客户端健康检查没通过"
    sleep 20
}

note "==== Item 372 e4958：选中信息面板可读配色 + 拖动 ===="

note "---- 段 A：重启客户端（guiScale=1 / lang=$CLIENT_LANG） ----"
stop_game
mkdir -p "$RUN_DIR"
if [ -f "$OPTS" ]; then
    sed -i "s/^guiScale:.*/guiScale:1/" "$OPTS"
    grep -q "^guiScale:" "$OPTS" || echo "guiScale:1" >>"$OPTS"
else
    echo "guiScale:1" >"$OPTS"
fi
sed -i "s/^lang:.*/lang:$CLIENT_LANG/" "$OPTS" 2>/dev/null || true
grep -q "^lang:" "$OPTS" || echo "lang:$CLIENT_LANG" >>"$OPTS"
note "  options.txt guiScale=$(grep "^guiScale:" "$OPTS" | cut -d: -f2) lang=$(grep "^lang:" "$OPTS" | cut -d: -f2)"
start_client

note "---- 段 B：进沙盘 + 铺三城 + 选中城市 0 ----"
enter_sandbox
cli "/yumoai hud off"
sleep 1
srv "/worldbox setup three $SEED"
sleep 8
srv "/worldbox setup go"
sleep 14
cli "/worldbox probe296 select 0"
sleep 4
srv "/worldbox game status"
cli "/worldbox probe296 log"

note "---- 段 C：选中信息面板默认位置（配色 + 把手） ----"
if wait_box "#selpanel"; then note "  #selpanel 已在 DOM"; else note "  【失败】#selpanel 没出来"; fi
if wait_box "#sel-handle"; then note "  #sel-handle 已在 DOM"; else note "  【失败】#sel-handle 没出来"; fi
sleep 1
dom_box 01 "#selpanel"
dom_box 01 "#sel-handle"
dom_box 01 "#sel-title"
dom_css 01 "background-color" "#selpanel"
dom_css 01 "color" "#sel-title"
dom_css 01 "color" ".wb-sel .wb-key"
dom_css 01 "color" ".wb-sel .wb-val"
dom_css 01 "background-color" "#sel-handle"
dom_css 01 "color" ".wb-sel-grip"
dom_css 01 "border-radius" "#sel-handle"
dom_css 01 "cursor" "#sel-handle"
shot "01-sel-default.png"
SEL_BOX=$(python3 "$AUI_PY" borderbox "#selpanel" 2>/dev/null)
read -r sx sy sw sh <<<"${SEL_BOX:-680 26 176 160}"
crop "01-sel-default.png" "01b-sel-default-closeup.png" "$((sx - 6))" "$((sy - 6))" "$((sw + 12))" "$((sh + 12))" 3 smooth

note "---- 段 D：按住把手拖到左下方（同场景对比） ----"
HANDLE_BOX=$(python3 "$AUI_PY" borderbox "#sel-handle" 2>/dev/null)
read -r hx hy hw hh <<<"${HANDLE_BOX:-680 28 168 15}"
DX=-220; DY=120
note "  把手框 $HANDLE_BOX 抓点 $((hx + hw / 2)),$((hy + hh / 2)) 位移 $DX,$DY"
cli "/worldbox view seldrag $((hx + hw / 2)) $((hy + hh / 2)) $DX $DY"
sleep 2
dom_box 02 "#selpanel"
dom_box 02 "#sel-handle"
dom_css 02 "background-color" "#selpanel"
dom_css 02 "color" "#sel-title"
dom_css 02 "color" ".wb-sel .wb-key"
dom_css 02 "color" ".wb-sel .wb-val"
note "  selection-pos.txt = $(cat "$RUN_DIR/apricity/worldbox/selection-pos.txt" 2>/dev/null || echo 缺)"
shot "02-sel-after-drag.png"
SEL2=$(python3 "$AUI_PY" borderbox "#selpanel" 2>/dev/null)
read -r s2x s2y s2w s2h <<<"${SEL2:-0 0 1 1}"
crop "02-sel-after-drag.png" "02b-sel-after-drag-closeup.png" "$((s2x - 6))" "$((s2y - 6))" "$((s2w + 12))" "$((s2h + 12))" 3 smooth

note "---- 段 E：重开客户端验证位置记住 ----"
stop_game
start_client
WORLD="${WORLD}-r"
enter_sandbox
cli "/yumoai hud off"
sleep 1
srv "/worldbox setup three $SEED"
sleep 8
srv "/worldbox setup go"
sleep 14
cli "/worldbox probe296 select 0"
sleep 4
if wait_box "#selpanel"; then note "  重开后 #selpanel 已在 DOM"; else note "  【失败】重开后 #selpanel 没出来"; fi
sleep 2
dom_box 03 "#selpanel"
dom_css 03 "background-color" "#selpanel"
dom_css 03 "color" "#sel-title"
shot "03-sel-after-restart.png"
SEL3=$(python3 "$AUI_PY" borderbox "#selpanel" 2>/dev/null)
read -r s3x s3y s3w s3h <<<"${SEL3:-0 0 1 1}"
crop "03-sel-after-restart.png" "03b-sel-after-restart-closeup.png" "$((s3x - 6))" "$((s3y - 6))" "$((s3w + 12))" "$((s3h + 12))" 3 smooth

note "==== 场景结束 ===="
vb_timing_summary 2>/dev/null | tee -a "$RESULT" || true
exit 0
