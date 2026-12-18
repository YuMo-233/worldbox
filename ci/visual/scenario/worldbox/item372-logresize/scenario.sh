#!/usr/bin/env bash
# Item 372 评论 e5002：事件日志面板高度可拖 + 排版密度 —— 云端视觉场景。
# 用真实拖拽（命中底部 8px 热区）改高度，量拖动前后/上限/下限/重开后的面板高度。
set -uo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
. "${VB_LIB_DIR:-$HERE/../../../}/lib.sh"

OUT="${VB_SHOT_DIR:-docs/debug_shots/item372-logresize}"
BUILD_DIR="${VB_OUT_DIR:-build}"
RESULT="$BUILD_DIR/item372-logresize-readings.txt"
AUI_PY="$HERE/../../../aui_dom.py"
CROP_PY="$HERE/../../../crop_png.py"

SEED="${SEED_ARG:-20261206}"
CLIENT_LANG="${LANG_ARG:-zh_cn}"
WORLD="item372-logresize"
SHOT_W=854; SHOT_H=480

RUN_DIR="${VB_RUN_DIR:-$BUILD_DIR/run}"
OPTS="$RUN_DIR/options.txt"

mkdir -p "$OUT" "$BUILD_DIR"
: >"$RESULT"
note(){ echo "$*" | tee -a "$RESULT"; }
srv(){ vb_server_cmd "$*" 2>&1 | tee -a "$RESULT" | tail -2; }
cli(){ vb_cmd "$*" 2>&1 | tee -a "$RESULT" | tail -2; }

# 读数统一写成 "  reading <key> <v...>"，门禁按 key 取列。
rd(){ echo "  reading $*" | tee -a "$RESULT"; }
dump_diag(){
    local f
    f=$(find "$RUN_DIR" -name "eventlog-resize-diag.txt" 2>/dev/null | head -1)
    if [ -n "$f" ]; then
        while IFS= read -r dl; do note "  DIAG $dl"; done <"$f"
    else
        note "  【无】没找到 eventlog-resize-diag.txt"
    fi
}
rbox(){ local tag="$1" sel="$2" raw; raw=$(python3 "$AUI_PY" borderbox "$sel" 2>/dev/null); rd "box$tag" ${raw:-0 0 0 0}; note "  $tag 框 $sel ${raw:-0 0 0 0}"; }

shot(){
    vb_shot "$OUT/$1" && note "  shot $OUT/$1"
    local png="$OUT/$1"
    if [ -f "$png" ]; then
        local dims
        dims=$(python3 -c "import struct,sys; f=open(sys.argv[1],\"rb\"); f.read(16); w,h=struct.unpack(\">II\",f.read(8)); print(w,h)" "$png" 2>/dev/null || echo "$SHOT_W $SHOT_H")
        rd "shot$2" $dims
        note "  截图尺寸 $1 $dims"
    fi
}

crop(){
    vb_crop "$OUT/$1" "$OUT/$2" "$3" "$4" "$5" "$6" "$7" 2>/dev/null || python3 "$CROP_PY" --in "$OUT/$1" --out "$OUT/$2" --rect "$3,$4,$5,$6" --scale "$7" --filter smooth 2>/dev/null || true
}

wait_box(){
    local i
    for i in $(seq 1 40); do
        if python3 "$AUI_PY" borderbox "$1" 2>/dev/null | grep -Eq "^-?[0-9]+(\.[0-9]+)? "; then return 0; fi
        sleep 1
    done
    return 1
}

VB_PIDFILE="${VB_PIDFILE:-build/visual-client.pid}"
VB_JAVA_BEFORE="${VB_JAVA_BEFORE:-build/java-before.txt}"
# 只杀本次的游戏 JVM，不碰 Xvfb：第二段重开客户端还要用同一个显示。
stop_game(){
    if [ -f "$VB_PIDFILE" ]; then kill -TERM "$(cat "$VB_PIDFILE")" 2>/dev/null || true; fi
    local pid
    for pid in $(pgrep -x java || true); do
        grep -qx "$pid" "$VB_JAVA_BEFORE" 2>/dev/null && continue
        case "$(tr "\0" " " <"/proc/$pid/cmdline" 2>/dev/null)" in *GradleDaemon*) continue;; esac
        kill -TERM "$pid" 2>/dev/null || true
    done
    sleep 8
    for pid in $(pgrep -x java || true); do
        grep -qx "$pid" "$VB_JAVA_BEFORE" 2>/dev/null && continue
        case "$(tr "\0" " " <"/proc/$pid/cmdline" 2>/dev/null)" in *GradleDaemon*) continue;; esac
        kill -KILL "$pid" 2>/dev/null || true
    done
    sleep 2
    note "  已停游戏 JVM（Xvfb 保留）"
}

start_client(){
    bash "${VB_LIB_DIR:-$HERE/../../../}/client.sh" start 2>&1 | tee -a "$RESULT" | tail -3
    vb_wait_client || note "  【失败】客户端健康检查没通过"
    sleep 20
}

enter_sandbox(){
    vb_post /api/game/create "{\"name\":\"$WORLD\",\"seed\":$SEED}" >/dev/null 2>&1 || true
    sleep 12
    srv "/gamerule doDaylightCycle false"
    srv "/gamerule doWeatherCycle false"
    srv "/execute as @a at @s run worldbox enter"
    sleep 6
    srv "/worldbox setup start"
    sleep 3
    srv "/execute in worldbox:sandbox run worldborder set 600"
    srv "/execute in worldbox:sandbox run time set 6000"
    srv "/execute in worldbox:sandbox run weather clear"
}

note "==== Item 372 e5002：事件日志面板高度可拖 + 排版密度 ===="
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

note "---- 段 B：进沙盘 + 铺三城，让事件日志有内容 ----"
enter_sandbox
cli "/yumoai hud off"
sleep 1
srv "/worldbox setup three $SEED"
sleep 8
srv "/worldbox setup go"
sleep 14
srv "/worldbox game status"
cli "/worldbox probe296 select 0"
sleep 4
cli "/worldbox probe296 log"
sleep 2

note "---- 段 C：默认高度（排版密度基线，不许改） ----"
if wait_box "#eventlog"; then note "  #eventlog 已在 DOM"; else note "  【失败】#eventlog 没出来"; fi
if wait_box "#log-resize"; then note "  #log-resize 已在 DOM"; else note "  【失败】#log-resize 没出来"; fi
sleep 1
rbox 01 "#eventlog"
rbox handle "#log-resize"
RH=$(python3 "$AUI_PY" css "#log-resize" 2>/dev/null | tr ";{}" "\n\n\n" | sed -n "s/^ *height *: *//p" | head -1 | tr -d " ")
rhnum=$(echo "${RH:-}" | sed -E "s/([0-9]+(\.[0-9]+)?)px/\1/")
rd handle_height "${rhnum:-0}"
note "  热区 高 #log-resize ${RH:-?}"
note "  #eventlog 高 $(python3 "$AUI_PY" css "#eventlog" 2>/dev/null | tr ";{}" "\n\n\n" | sed -n "s/^ *height *: *//p" | head -1)"
H1BOX=$(python3 "$AUI_PY" borderbox "#eventlog" 2>/dev/null); read -r ex ey ew eh <<<"${H1BOX:-0 0 0 0}"
rd height01 "$eh"
note "  事件日志 高01 ${eh}px"
shot "01-log-default.png" 01
crop "01-log-default.png" "01b-log-default-closeup.png" "$((ex - 6))" "$((ey - 6))" "$((ew + 12))" "$((eh + 12))" 4
dump_diag

note "---- 段 D：按住底部热区向下拖 120px（真实拖拽） ----"
HANDLE_BOX=$(python3 "$AUI_PY" borderbox "#log-resize" 2>/dev/null); read -r hx hy hw hh <<<"${HANDLE_BOX:-0 0 0 8}"
CX=$((hx + hw / 2)); CY=$((hy + hh / 2))
note "  热区中心 ($CX,$CY) 高 ${hh}px"
cli "/worldbox view logresize drag $CX $CY 120"
sleep 2
H2BOX=$(python3 "$AUI_PY" borderbox "#eventlog" 2>/dev/null); read -r ex2 ey2 ew2 eh2 <<<"${H2BOX:-0 0 0 0}"
rd box02 $ex2 $ey2 $ew2 $eh2
rd height02 "$eh2"
note "  事件日志 高02 ${eh2}px"
shot "02-log-after-drag.png" 02
crop "02-log-after-drag.png" "02b-log-after-drag-closeup.png" "$((ex2 - 6))" "$((ey2 - 6))" "$((ew2 + 12))" "$((eh2 + 12))" 4

note "---- 段 E：拉到上限（logresize 99，应夹到视口底留 60px） ----"
cli "/worldbox view logresize 99"
sleep 2
H3BOX=$(python3 "$AUI_PY" borderbox "#eventlog" 2>/dev/null); read -r ex3 ey3 ew3 eh3 <<<"${H3BOX:-0 0 0 0}"
rd box03 $ex3 $ey3 $ew3 $eh3
rd height03 "$eh3"
note "  事件日志 高03 ${eh3}px"
shot "03-log-max.png" 03
crop "03-log-max.png" "03b-log-max-closeup.png" "$((ex3 - 6))" "$((ey3 - 6))" "$((ew3 + 12))" "$((eh3 + 12))" 4

note "---- 段 F：缩到下限（logresize 3，应夹到 3 行） ----"
cli "/worldbox view logresize 3"
sleep 2
H4BOX=$(python3 "$AUI_PY" borderbox "#eventlog" 2>/dev/null); read -r ex4 ey4 ew4 eh4 <<<"${H4BOX:-0 0 0 0}"
rd box04 $ex4 $ey4 $ew4 $eh4
rd height04 "$eh4"
note "  事件日志 高04 ${eh4}px"
shot "04-log-min.png" 04
crop "04-log-min.png" "04b-log-min-closeup.png" "$((ex4 - 6))" "$((ey4 - 6))" "$((ew4 + 12))" "$((eh4 + 12))" 4

note "---- 段 G：落盘检查（位置与尺寸一起写 eventlog-pos.txt） ----"
POSFILE=$(find "$RUN_DIR" -name "eventlog-pos.txt" 2>/dev/null | head -1)
if [ -n "$POSFILE" ]; then
    POS=$(tr -d "\r\n" <"$POSFILE")
    rd persist "$POS"
    note "  eventlog-pos.txt = $POS"
else
    note "  【失败】没找到 eventlog-pos.txt"
    rd persist ""
fi

note "---- 段 H：重开客户端，验证高度保留 ----"
dump_diag

note "---- 段 H：重开客户端，验证高度保留 ----"
stop_game
start_client
enter_sandbox
sleep 4
if wait_box "#eventlog"; then note "  重开后 #eventlog 已回来"; else note "  【失败】重开后 #eventlog 没出来"; fi
sleep 1
H5BOX=$(python3 "$AUI_PY" borderbox "#eventlog" 2>/dev/null); read -r ex5 ey5 ew5 eh5 <<<"${H5BOX:-0 0 0 0}"
rd box05 $ex5 $ey5 $ew5 $eh5
rd height05 "$eh5"
note "  事件日志 高05 ${eh5}px"
shot "05-log-after-restart.png" 05
crop "05-log-after-restart.png" "05b-log-after-restart-closeup.png" "$((ex5 - 6))" "$((ey5 - 6))" "$((ew5 + 12))" "$((eh5 + 12))" 4

note "==== 场景结束 ===="
