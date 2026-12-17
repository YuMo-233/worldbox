#!/usr/bin/env bash
# Item 372 云端场景：HUD 羊皮纸 + 马卡龙皮肤 / 事件日志气泡 + 顶底淡入淡出 / 按住把手拖到别处并记住。
#
# 四张主图 + 三张特写，读数写进 build/item372-hud-readings.txt，由 item372-hud-gate.sh 离线判。
# 固定 guiScale=1（逻辑 854×480），跟 item351-hud 同一套坐标口径。
# $1 = 语言（默认 zh_cn）。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "${VB_LIB_DIR:-$HERE/../../../}/lib.sh"

LANG_IN="${1:-zh_cn}"
case "$LANG_IN" in en_us|zh_cn) CLIENT_LANG="$LANG_IN" ;; *) CLIENT_LANG="zh_cn" ;; esac
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item372-hud}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/item372-hud}"
RUN_DIR="${VB_RUN_DIR:-run}"
BUILD_DIR="${VB_OUT_DIR:-build}"
RESULT="$BUILD_DIR/item372-hud-readings.txt"
AUI_PY="$HERE/../../../aui_dom.py"
CROP_PY="$HERE/../../../crop_png.py"
OPTS="$RUN_DIR/options.txt"
mkdir -p "$OUT" "$BUILD_DIR"
: >"$RESULT"

note() { echo "$*" | tee -a "$RESULT"; }
srv() { local r; r=$(vb_server_cmd "$1"); note "> $1 => $r"; }
# 客户端命令（/worldbox view … / probe296 …）走 /api/clientcommand；用 srv 发会被服务端当未知命令，等满 10 秒超时。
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

wait_ready() {
    local i
    for i in $(seq 1 90); do
        if python3 "$AUI_PY" ready 2>/dev/null | grep -q "ready=1"; then note "  AUI 文档就绪（第 $i 次探测）"; return 0; fi
        sleep 2
    done
    note "  【失败】AUI 文档一直没就绪"; return 1
}
wait_box() {
    local sel="$1" i out
    for i in $(seq 1 20); do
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

note "==== Item 372：HUD 皮肤 + 事件日志气泡 / 拖动 ===="

# ---- 段 A：重启到 guiScale=1 ----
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
# yumoai 的聊天 HUD：引擎没启动时会一直铺一块 320×104 的深色空板（站在世界 HUD 的左下角），
# 那不是本仓库画的。取证时照 pixel-bands.sh 的先例把它关掉，画面里只留世界 HUD。
cli "/yumoai hud off"
sleep 1

# ---- 段 B：进沙盘 + 铺三城 + 选第一座城（#panel 出真值） ----
note "---- 段 B：进沙盘 + 铺三城 + 选中城市 ----"
enter_sandbox
srv "/worldbox setup three $SEED"
sleep 8
srv "/worldbox setup go"
sleep 14
cli "/worldbox probe296 select 0"
sleep 4
srv "/worldbox game status"
cli "/worldbox probe296 log"
if wait_box "#status"; then note "  #status 已在 DOM"; else note "  【失败】#status 没出来"; fi

# ---- 段 C：常规 HUD（状态条 + 选中面板）新质感与配色 ----
note "---- 段 C：状态条 / 选中面板 / 日志容器 ----"
dom_box 01 "#status"
dom_box 01 "#chip-phase"
dom_box 01 "#panel"
dom_box 01 "#eventlog"
dom_box 01 "#log-handle"
dom_css 01 "background-color" "#chip-phase"
dom_css 01 "background-color" "#chip-speed"
dom_css 01 "border-radius" "#log-handle"
dom_css 01 "font-family" "#log-title-text"
dom_css 01 "font-size" "#log-title-text"
dom_css 01 "font-size" "#day-0"
dom_css 01 "mask-image" "#eventlog"
dom_css 01 "backdrop-filter" "#eventlog"
dom_css 01 "background-color" "#eventlog"
dom_css 01 "border-radius" "#row-0"
dom_css 01 "border" "#row-0"
shot "01-hud-skin.png"
# 文字特写用双线性放大（最近邻会把 13px 汉字放大成 3×3 方块，看着像马赛克）
crop "01-hud-skin.png" "01b-hud-skin-closeup.png" 0 0 240 170 3 smooth

# ---- 段 D：事件日志气泡（拖动前基线） ----
note "---- 段 D：事件日志气泡（拖动前） ----"
dom_box 02 "#eventlog"
dom_box 02 "#row-0"
dom_box 02 "#row-1"
dom_css 02 "border-radius" "#row-0"
LOG_BOX=$(python3 "$AUI_PY" borderbox "#eventlog" 2>/dev/null)
read -r lx ly lw lh <<<"${LOG_BOX:-6 160 176 106}"
shot "02-log-before-drag.png"
crop "02-log-before-drag.png" "02b-log-closeup.png" "$((lx - 6))" "$((ly - 6))" "$((lw + 12))" "$((lh + 12))" 3 smooth

# ---- 段 E：按住把手拖到右上（同场景对比） ----
note "---- 段 E：拖动日志到右上 ----"
HANDLE_BOX=$(python3 "$AUI_PY" borderbox "#log-handle" 2>/dev/null)
read -r hx hy hw hh <<<"${HANDLE_BOX:-10 164 60 12}"
DX=120; DY=-70
note "  把手框 $HANDLE_BOX 抓点 $((hx + hw / 2)),$((hy + hh / 2)) 位移 $DX,$DY"
cli "/worldbox view logdrag $((hx + hw / 2)) $((hy + hh / 2)) $DX $DY"
sleep 2
dom_box 03 "#eventlog"
dom_box 03 "#log-handle"
shot "03-log-after-drag.png"
LOG3=$(python3 "$AUI_PY" borderbox "#eventlog" 2>/dev/null)
read -r l3x l3y l3w l3h <<<"${LOG3:-0 0 1 1}"
crop "03-log-after-drag.png" "03b-log-after-drag-closeup.png" "$((l3x - 6))" "$((l3y - 6))" "$((l3w + 12))" "$((l3h + 12))" 3 smooth

# ---- 段 F：重开客户端，位置仍在 ----
note "---- 段 F：重开客户端验证位置记住 ----"
stop_game
start_client
cli "/yumoai hud off"
sleep 1
# 重开后的世界换个名字，免得旧存档挡路；位置落在配置里，跟世界无关。
WORLD="${WORLD}-r"
enter_sandbox
srv "/worldbox setup three $SEED"
sleep 8
srv "/worldbox setup go"
sleep 14
if wait_box "#eventlog"; then note "  重开后 #eventlog 已在 DOM"; else note "  【失败】重开后 #eventlog 没出来"; fi
sleep 2
dom_box 04 "#eventlog"
dom_box 04 "#log-handle"
dom_css 04 "border-radius" "#row-0"
shot "04-log-after-restart.png"
LOG4=$(python3 "$AUI_PY" borderbox "#eventlog" 2>/dev/null)
read -r l4x l4y l4w l4h <<<"${LOG4:-0 0 1 1}"
crop "04-log-after-restart.png" "04b-log-after-restart-closeup.png" "$((l4x - 6))" "$((l4y - 6))" "$((l4w + 12))" "$((l4h + 12))" 3 smooth

note "==== 场景结束 ===="
vb_timing_summary 2>/dev/null | tee -a "$RESULT" || true
exit 0
