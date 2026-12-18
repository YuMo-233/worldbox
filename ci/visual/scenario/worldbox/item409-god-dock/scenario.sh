#!/usr/bin/env bash
# Item 409：上帝面板底部收纳条 / 悬停弹出 / 固定 —— 云端视觉场景。
# 窗口 1280×800、guiScale 2（prep-godpanel 固定），AUI 逻辑视口 640×400。
# 量 3 个状态（收起小条 / 悬停弹出 / 钉住且指针移开）以及接近预测、移开不触发、减少动效、键盘焦点。
set -uo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
. "${VB_LIB_DIR:-$HERE/../../../}/lib.sh"

OUT="${VB_SHOT_DIR:-docs/debug_shots/item409-god-dock}"
BUILD_DIR="${VB_OUT_DIR:-build}"
RESULT="$BUILD_DIR/item409-god-dock-readings.txt"
AUI_PY="$HERE/../../../aui_dom.py"
CROP_PY="$HERE/../../../crop_png.py"

SEED="${SEED_ARG:-20261206}"
CLIENT_LANG="${LANG_ARG:-${1:-zh_cn}}"
WORLD="item409-god-dock"
VW=640; VH=400

RUN_DIR="${VB_RUN_DIR:-$BUILD_DIR/run}"
OPTS="$RUN_DIR/options.txt"
CLOG="${VB_RUN_LOG:-build/visual-client.log}"

mkdir -p "$OUT" "$BUILD_DIR"
: >"$RESULT"
note(){ echo "$*" | tee -a "$RESULT" >/dev/null; }
srv(){ vb_server_cmd "$*" 2>&1 | tee -a "$RESULT" | tail -2; }
cli(){ vb_cmd "$*" 2>&1 | tee -a "$RESULT" | tail -2; }
rd(){ echo "  reading $*" >>"$RESULT"; }
# 客户端 stdout（log4j 的 [worldbox] 行）——单人集成服与客户端同一份进程输出。
clog(){
    if [ -f "$CLOG" ]; then
        if iconv -f UTF-8 -t UTF-8 "$CLOG" >/dev/null 2>&1; then cat "$CLOG"
        else iconv -f GBK -t UTF-8 "$CLOG" 2>/dev/null || cat "$CLOG"; fi
    fi
}
clog_mark(){ clog | wc -l; }
clog_since(){ clog | tail -n +$(( ${1:-0} + 1 )); }

# 跑 /worldbox view goddock 并取它刚打出来的那一行「上帝停靠 ...」。
dock_status(){
    cli "/worldbox view goddock" >/dev/null 2>&1
    sleep 0.3
    clog | grep -a '上帝停靠 enabled=' | tail -1
}
fval(){ printf '%s\n' "$1" | sed -n "s/.*[ ]$2=\([^ ]*\).*/\1/p" | head -1; }
rbox(){
    local tag="$1" sel="$2" raw x y w h
    raw=$(python3 "$AUI_PY" borderbox "$sel" 2>/dev/null)
    read -r x y w h <<<"${raw:-0 0 0 0}"
    rd "box$tag" "${x:-0}" "${y:-0}" "${w:-0}" "${h:-0}"
    note "  $tag $sel box=${x:-0} ${y:-0} ${w:-0} ${h:-0}"
}
shot(){
    vb_shot "$OUT/$1" && note "  shot $OUT/$1"
    local png="$OUT/$1"
    if [ -f "$png" ]; then
        local dims
        dims=$(python3 -c "import struct,sys; f=open(sys.argv[1],\"rb\"); f.read(16); w,h=struct.unpack(\">II\",f.read(8)); print(w,h)" "$png" 2>/dev/null || echo "1280 800")
        rd "shot$2" $dims
    fi
}
# 截图设备像素，GUI 坐标 × guiScale(2)
crop_gui(){
    local src="$1" dst="$2" gx="$3" gy="$4" gw="$5" gh="$6" scale="${7:-2}"
    [ "$gx" -lt 0 ] && { gw=$((gw + gx)); gx=0; }
    [ "$gy" -lt 0 ] && { gh=$((gh + gy)); gy=0; }
    vb_crop "$OUT/$src" "$OUT/$dst" $((gx * scale)) $((gy * scale)) $((gw * scale)) $((gh * scale)) 2>/dev/null \
        || python3 "$CROP_PY" --in "$OUT/$src" --out "$OUT/$dst" --rect "$((gx * scale)),$((gy * scale)),$((gw * scale)),$((gh * scale))" --scale 1 --filter smooth 2>/dev/null || true
}
wait_box(){
    local i
    for i in $(seq 1 60); do
        if python3 "$AUI_PY" borderbox "$1" 2>/dev/null | grep -Eq "^-?[0-9]+(.[0-9]+)? "; then return 0; fi
        sleep 1
    done
    return 1
}

VB_PIDFILE="${VB_PIDFILE:-build/visual-client.pid}"
VB_JAVA_BEFORE="${VB_JAVA_BEFORE:-build/java-before.txt}"
stop_game(){
    if [ -f "$VB_PIDFILE" ]; then kill -TERM "$(cat "$VB_PIDFILE")" 2>/dev/null || true; fi
    local pid
    for pid in $(pgrep -x java || true); do
        grep -qx "$pid" "$VB_JAVA_BEFORE" 2>/dev/null && continue
        case "$(tr "\0" " " <"/proc/$pid/cmdline" 2>/dev/null)" in *GradleDaemon*) continue;; esac
        kill -TERM "$pid" 2>/dev/null || true
    done
    sleep 6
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

note "==== Item 409：上帝面板底部收纳条 / 悬停弹出 / 固定 ===="
note "---- 段 A：准备客户端（guiScale=2 / 1280×800 / lang=$CLIENT_LANG） ----"
stop_game
mkdir -p "$RUN_DIR"
[ -f "$OPTS" ] || cp "$HERE/../options.txt" "$OPTS"
if grep -q '^lang:' "$OPTS"; then sed -i "s/^lang:.*/lang:$CLIENT_LANG/" "$OPTS"; else printf 'lang:%s\n' "$CLIENT_LANG" >>"$OPTS"; fi
note "  options: guiScale=$(grep '^guiScale:' "$OPTS" | cut -d: -f2) lang=$(grep '^lang:' "$OPTS" | cut -d: -f2)"
start_client

note "---- 段 B：进沙盘、造城、回俯瞰段 ----"
vb_post /api/game/create "{\"name\":\"$WORLD\",\"seed\":$SEED}" >/dev/null 2>&1 || true
sleep 12
srv "/gamerule fallDamage false"
srv "/execute as @a at @s run worldbox enter"
sleep 12
srv "/worldbox setup three $SEED"
sleep 4
srv "/worldbox setup go"
sleep 10
srv "/execute in worldbox:sandbox run gamerule doDaylightCycle false"
srv "/execute in worldbox:sandbox run gamerule doWeatherCycle false"
srv "/execute in worldbox:sandbox run time set 6000"
srv "/execute in worldbox:sandbox run weather clear"
cli "/yumoai hud off"
sleep 1
cli "/worldbox view force overview" >/dev/null
sleep 2
if wait_box "#god"; then note "  #god 已在 DOM"; else note "  【失败】#god 没出来"; fi
if wait_box "#god-strip"; then note "  #god-strip 已在 DOM"; else note "  【失败】#god-strip 没出来"; fi
sleep 1

note "---- 段 C：默认收起（只露底部小条） ----"
cli "/worldbox view godhover off" >/dev/null
sleep 0.6
cli "/worldbox view godmotion on" >/dev/null
sleep 0.2
cli "/worldbox view godpin off" >/dev/null
sleep 0.5
DOCKED=$(dock_status)
note "  默认停靠：$DOCKED"
rd docked_enabled "$(fval "$DOCKED" enabled)"
rd docked_state "$(fval "$DOCKED" state)"
rd docked_progress "$(fval "$DOCKED" progress)"
rd docked_pin "$(fval "$DOCKED" pin)"
rd docked_motion "$(fval "$DOCKED" motion)"
rd open_ms "$(fval "$DOCKED" open_ms)"
rd close_ms "$(fval "$DOCKED" close_ms)"
rd max_ms "$(fval "$DOCKED" max_ms)"
rd strip_css_w "$(printf '%s\n' "$DOCKED" | sed -n 's/.* strip=\([0-9]*\)x\([0-9]*\).*/\1/p')"
rd strip_css_h "$(printf '%s\n' "$DOCKED" | sed -n 's/.* strip=\([0-9]*\)x\([0-9]*\).*/\2/p')"
rd hot_h "$(fval "$DOCKED" hot_h)"
rd approach_h "$(fval "$DOCKED" approach_h)"
rd viewport "$VW" "$VH"
rbox docked_root "#god"
rbox docked_strip "#god-strip"
shot "01-docked-strip.png" 01
crop_gui "01-docked-strip.png" "01b-docked-strip-closeup.png" 236 350 168 50 2
SX=$(awk '{for(i=1;i<=NF;i++) if($i=="boxdocked_strip"){print $(i+1); exit}}' "$RESULT")
SY=$(awk '{for(i=1;i<=NF;i++) if($i=="boxdocked_strip"){print $(i+2); exit}}' "$RESULT")
SW=$(awk '{for(i=1;i<=NF;i++) if($i=="boxdocked_strip"){print $(i+3); exit}}' "$RESULT")
SH=$(awk '{for(i=1;i<=NF;i++) if($i=="boxdocked_strip"){print $(i+4); exit}}' "$RESULT")
CX=$(( ${SX:-256} + ${SW:-128} / 2 )); CY=$(( ${SY:-374} + ${SH:-24} / 2 ))
note "  小条中心 GUI=($CX,$CY)（条 $SX,$SY ${SW}x${SH}）"

note "---- 段 D：悬停小条弹出 ----"
M=$(clog_mark)
cli "/worldbox view godhover $CX $CY" >/dev/null
sleep 0.5
HOVER=$(dock_status)
SEG=$(clog_since "$M")
OPEN_H=$(printf '%s\n' "$SEG" | grep -a '\[god-dock\] done state=open' | tail -1)
rd hover_enabled "$(fval "$HOVER" enabled)"
rd hover_state "$(fval "$HOVER" state)"
rd hover_progress "$(fval "$HOVER" progress)"
rd hover_reason "$(fval "$OPEN_H" reason)"
rd hover_elapsed "$(printf '%s\n' "$OPEN_H" | sed -n 's/.* elapsed=\([0-9]*\)ms.*/\1/p')"
rd hover_duration "$(printf '%s\n' "$OPEN_H" | sed -n 's/.* duration=\([0-9]*\)ms.*/\1/p')"
rd hover_instant "$(fval "$OPEN_H" instant)"
rbox hover_root "#god"
rbox hover_pin "#god-pin"
shot "02-hover-open.png" 02
crop_gui "02-hover-open.png" "02b-hover-open-closeup.png" 0 320 220 80 2
PY=$(awk '{for(i=1;i<=NF;i++) if($i=="boxhover_root"){print $(i+2); exit}}' "$RESULT")
note "  悬停打开：$OPEN_H"

note "---- 段 E：点固定钮 → 指针移开仍展开 → 再点解除 ----"
PINBOX=$(python3 "$AUI_PY" borderbox "#god-pin" 2>/dev/null)
read -r PX PY0 PW PH <<<"${PINBOX:-0 0 0 0}"
note "  #god-pin box=${PX:-0} ${PY0:-0} ${PW:-0} ${PH:-0}"
rd pin_w "${PW:-0}"; rd pin_h "${PH:-0}"
PCX=$(( ${PX:-0} + ${PW:-0} / 2 )); PCY=$(( ${PY0:-0} + ${PH:-0} / 2 ))
M=$(clog_mark)
cli "/worldbox view godtap $PCX $PCY" >/dev/null
sleep 0.4
PINON=$(dock_status)
rd pin_on_pin "$(fval "$PINON" pin)"
rd pin_on_state "$(fval "$PINON" state)"
rd pin_on_progress "$(fval "$PINON" progress)"
note "  固定后：$PINON"
# 指针移到屏上远处（不在小条/感应区）
M=$(clog_mark)
cli "/worldbox view godhover 8 100" >/dev/null
sleep 0.6
PINNED=$(dock_status)
rd pinned_pin "$(fval "$PINNED" pin)"
rd pinned_state "$(fval "$PINNED" state)"
rd pinned_progress "$(fval "$PINNED" progress)"
rd pinned_closed_events "$(clog_since "$M" | grep -ac '\[god-dock\] done state=closed' || true)"
rbox pinned_root "#god"
rbox pinned_pin_el "#god-pin"
shot "03-pinned-away.png" 03
PY2=$(awk '{for(i=1;i<=NF;i++) if($i=="boxpinned_pin_el"){print $(i+2); exit}}' "$RESULT")
crop_gui "03-pinned-away.png" "03b-pinned-away-closeup.png" 0 $(( ${PY2:-336} - 10 )) 230 $(( VH - (${PY2:-336} - 10) )) 2
note "  指针移开后仍展开：$PINNED"
# 再点固定钮解除
PINBOX2=$(python3 "$AUI_PY" borderbox "#god-pin" 2>/dev/null)
read -r PX2 PY3 PW2 PH2 <<<"${PINBOX2:-0 0 0 0}"
PCX2=$(( ${PX2:-0} + ${PW2:-0} / 2 )); PCY2=$(( ${PY3:-0} + ${PH2:-0} / 2 ))
cli "/worldbox view godtap $PCX2 $PCY2" >/dev/null
sleep 0.6
UNPIN=$(dock_status)
rd unpin_pin "$(fval "$UNPIN" pin)"
rd unpin_state "$(fval "$UNPIN" state)"
rd unpin_progress "$(fval "$UNPIN" progress)"
rbox unpin_root "#god"
shot "04-unpinned-closed.png" 04
note "  解除固定：$UNPIN"

note "---- 段 F：接近预测（快速朝小条移动放大感应区）+ 静止/移开/路过不触发 ----"
# 先停在接近区上方静止 0.7s：不该弹
cli "/worldbox view godhover $CX 300" >/dev/null
sleep 0.7
STATIC=$(dock_status)
rd static_state "$(fval "$STATIC" state)"
rd static_progress "$(fval "$STATIC" progress)"
note "  静止在 (CX,300) 0.7s：$STATIC"
# 先上移到接近区外 (CX,140) 并等指针停稳；云端低帧率下 EMA 才会从 0 起算。
cli "/worldbox view godhover $CX 140" >/dev/null
sleep 0.8
# 快速下移到 327（仍在热区上沿 328 之外）：140→327 跨 187px，应触发预测并弹出
M=$(clog_mark)
cli "/worldbox view godhover $CX 327" >/dev/null
for _ in $(seq 1 40); do
  sleep 0.05
  SEG=$(clog_since "$M")
  printf '%s\n' "$SEG" | grep -aq '\[god-dock\] done state=open' && break
done
PRED=$(printf '%s\n' "$SEG" | grep -a '\[god-dock\] predict=1' | tail -1)
APP=$(printf '%s\n' "$SEG" | grep -a '\[god-dock\] done state=open' | tail -1)
rd approach_predict "$(printf '%s\n' "$PRED" | grep -c 'predict=1' || true)"
rd approach_reason "$(fval "$APP" reason)"
rd approach_elapsed "$(printf '%s\n' "$APP" | sed -n 's/.* elapsed=\([0-9]*\)ms.*/\1/p')"
rd approach_duration "$(printf '%s\n' "$APP" | sed -n 's/.* duration=\([0-9]*\)ms.*/\1/p')"
APPROACH=$(dock_status)
rd approach_state "$(fval "$APPROACH" state)"
rd approach_progress "$(fval "$APPROACH" progress)"
rbox approach_root "#god"
note "  接近预测日志：$PRED"
note "  接近预测弹出：$APP"
sleep 1.0
SETTLE=$(dock_status)
rd approach_settle_state "$(fval "$SETTLE" state)"
note "  锁存过期后：$SETTLE"
# 移开（向上远离）不触发
M=$(clog_mark)
cli "/worldbox view godhover $CX 280" >/dev/null
sleep 0.30
AWAY_SEG=$(clog_since "$M")
rd away_events "$(printf '%s\n' "$AWAY_SEG" | grep -ac 'predict=1\|\[god-dock\] done state=open' || true)"
AWAY=$(dock_status)
rd away_state "$(fval "$AWAY" state)"
note "  向上移开事件数=$(printf '%s\n' "$AWAY_SEG" | grep -ac 'predict=1\|\[god-dock\] done state=open' || true) 状态=$AWAY"
# 侧向路过不触发（vy=0）
cli "/worldbox view godhover $((CX - 120)) 300" >/dev/null
sleep 0.5
M=$(clog_mark)
cli "/worldbox view godhover $((CX + 40)) 300" >/dev/null
sleep 0.30
PASS_SEG=$(clog_since "$M")
rd pass_events "$(printf '%s\n' "$PASS_SEG" | grep -ac 'predict=1\|\[god-dock\] done state=open' || true)"
PASS=$(dock_status)
rd pass_state "$(fval "$PASS" state)"
note "  侧向路过事件数=$(printf '%s\n' "$PASS_SEG" | grep -ac 'predict=1\|\[god-dock\] done state=open' || true) 状态=$PASS"

note "---- 段 G：减少动效（/worldbox view godmotion off）瞬切 ----"
cli "/worldbox view godhover 8 100" >/dev/null
sleep 0.6
cli "/worldbox view godmotion off" >/dev/null
sleep 0.2
M=$(clog_mark)
cli "/worldbox view godhover $CX $CY" >/dev/null
sleep 0.15
SEG=$(clog_since "$M")
INST_O=$(printf '%s\n' "$SEG" | grep -a '\[god-dock\] done state=open' | tail -1)
rd inst_open_instant "$(fval "$INST_O" instant)"
rd inst_open_elapsed "$(printf '%s\n' "$INST_O" | sed -n 's/.* elapsed=\([0-9]*\)ms.*/\1/p')"
INST_S=$(dock_status)
rd inst_open_state "$(fval "$INST_S" state)"
rd inst_open_progress "$(fval "$INST_S" progress)"
note "  动效关闭打开：$INST_O"
M=$(clog_mark)
cli "/worldbox view godhover 8 100" >/dev/null
sleep 0.15
SEG=$(clog_since "$M")
INST_C=$(printf '%s\n' "$SEG" | grep -a '\[god-dock\] done state=closed' | tail -1)
rd inst_close_instant "$(fval "$INST_C" instant)"
rd inst_close_elapsed "$(printf '%s\n' "$INST_C" | sed -n 's/.* elapsed=\([0-9]*\)ms.*/\1/p')"
INST_S2=$(dock_status)
rd inst_close_state "$(fval "$INST_S2" state)"
rd inst_close_progress "$(fval "$INST_S2" progress)"
note "  动效关闭收起：$INST_C"
cli "/worldbox view godmotion on" >/dev/null
sleep 0.2

note "---- 段 H：键盘焦点（真按 P；焦点激活等价按钮） ----"
cli "/worldbox view godhover 8 100" >/dev/null
sleep 0.6
M=$(clog_mark)
KEY_RESP=$(vb_post /api/input/key '{"key":"P"}' 2>&1 || true)
note "  /api/input/key P => $KEY_RESP"
sleep 0.5
SEG=$(clog_since "$M")
KEYF=$(printf '%s\n' "$SEG" | grep -ac '\[god-dock\] focus=1' || true)
rd key_p_focus "$KEYF"
if [ "${KEYF:-0}" = "0" ]; then
    note "  真按 P 没打出 focus=1，回退走同方法命令 /worldbox view godfocus"
    M=$(clog_mark)
    cli "/worldbox view godfocus" >/dev/null
    sleep 0.4
    SEG=$(clog_since "$M")
fi
FOCUS=$(dock_status)
rd focus_enabled "$(fval "$FOCUS" enabled)"
rd focus_pin "$(fval "$FOCUS" pin)"
rd focus_state "$(fval "$FOCUS" state)"
rd focus_progress "$(fval "$FOCUS" progress)"
rd focus_focus "$(fval "$FOCUS" focus)"
note "  键盘聚焦：$FOCUS"
M=$(clog_mark)
cli "/worldbox view godfocusact" >/dev/null
sleep 0.5
FACT=$(dock_status)
rd focus_act_pin "$(fval "$FACT" pin)"
rd focus_act_state "$(fval "$FACT" state)"
rd focus_act_progress "$(fval "$FACT" progress)"
note "  焦点激活（等价 Enter/空格）：$FACT"
# 收尾：解除固定与焦点，回默认停靠
cli "/worldbox view godfocus" >/dev/null
sleep 0.2
cli "/worldbox view godpin off" >/dev/null
sleep 0.6
FINAL=$(dock_status)
rd final_state "$(fval "$FINAL" state)"
rd final_progress "$(fval "$FINAL" progress)"
rd final_pin "$(fval "$FINAL" pin)"
rd final_focus "$(fval "$FINAL" focus)"
note "  收尾：$FINAL"
cli "/worldbox view godhover off" >/dev/null
sleep 0.3
note "==== 场景结束 ===="
