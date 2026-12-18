#!/usr/bin/env bash
# Item 414 云端场景：退役左侧重复选择面板 #panel —— 全屏只剩右上 #selpanel 一套选择面板。
#
# 读数写进 build/item414-hud-readings.txt，由 item414-gate.sh 离线判（不读像素）。
#   01-city.png       选城态：右上 #selpanel 有非零框且带读数；左侧旧面板不存在；
#                     #eventlog 独占左上固定锚点 top:50
#   02-army.png       选军态：右上 #selpanel 内容换成军行（文本与选城不同）；左侧仍无旧面板
#   03-panel-off.png  /worldbox ui panel off：右上 #selpanel 整块不画（开关只管这块）
#   04-panel-on.png   再 on：右上 #selpanel 回来
#
# 固定 guiScale=1（逻辑 854×480）：/api/input/tap 与 DOM 读数是同一套坐标。
# $1 = 语言（默认 zh_cn）。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "${VB_LIB_DIR:-$HERE/../../../}/lib.sh"

LANG_IN="${1:-zh_cn}"
case "$LANG_IN" in en_us|zh_cn) CLIENT_LANG="$LANG_IN" ;; *) CLIENT_LANG="zh_cn" ;; esac
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item414-hud}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/item414-hud}"
RUN_DIR="${VB_RUN_DIR:-run}"
BUILD_DIR="${VB_OUT_DIR:-build}"
RESULT="$BUILD_DIR/item414-hud-readings.txt"
AUI_PY="$HERE/../../../aui_dom.py"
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

dom_box() { # <tag> <选择器>
  local tag="$1" sel="$2" out rc
  out=$(python3 "$AUI_PY" borderbox "$sel" 2>/dev/null); rc=$?
  if [ "$rc" -eq 0 ] && [ -n "$out" ]; then note "  $tag 框 $sel $(printf '%s' "$out" | tr '\n' ' ')"
  else note "  $tag 框 $sel 没量到"; fi
}
dom_css() { # <tag> <prop> <选择器>
  local tag="$1" prop="$2" sel="$3" out val
  out=$(python3 "$AUI_PY" css "$sel" 2>/dev/null)
  val=$(printf '%s' "$out" | tr ';{}' '\n\n\n' | sed -n "s/^ *$prop *: *//p" | head -1 | tr -d ' ' )
  [ -z "$val" ] && val=$(printf '%s' "$out" | tr ';{}' '\n\n\n' | sed -n "s/^ *$prop *: *//p" | head -1)
  if [ -n "$val" ]; then note "  $tag display $sel $val"; else note "  $tag display $sel 没读到"; fi
}
dom_text() { # <tag> <选择器>
  local tag="$1" sel="$2" out
  out=$(python3 "$AUI_PY" text "$sel" 2>/dev/null | tr '\n' ' ')
  note "  $tag 文本 $sel ${out:-空}"
}

wait_box() {
  local sel="$1" i out
  for i in $(seq 1 20); do
    out=$(python3 "$AUI_PY" borderbox "$sel" 2>/dev/null)
    if [ $? -eq 0 ] && [ -n "$out" ]; then
      set -- $out
      if [ "${3:-0}" -gt 0 ] && [ "${4:-0}" -gt 0 ]; then return 0; fi
    fi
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
start_client() {
  bash "${VB_LIB_DIR:-$HERE/../../../}/client.sh" start 2>&1 | tee -a "$RESULT" | tail -3
  vb_wait_client || note "  【失败】客户端健康检查没通过"
  sleep 20
}

note "==== Item 414：退役左侧重复选择面板 #panel（只剩右上 #selpanel） ===="

note "---- 段 A：重启到 guiScale=1（lang=$CLIENT_LANG） ----"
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
note "  options.txt guiScale=$(grep '^guiScale:' "$OPTS" | cut -d: -f2) lang=$(grep '^lang:' "$OPTS" | cut -d: -f2)"
start_client

note "---- 段 B：进沙盘 + 铺三城 ----"
note "  建世界 返回=$(VB_HTTP_TIMEOUT=300 vb_post /api/game/create "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}")"
sleep 12
srv "/gamerule fallDamage false"
srv "/execute as @a at @s run worldbox enter"
sleep 10
srv "/worldbox setup start"
sleep 2
cli "/yumoai hud off"
sleep 1
srv "/worldbox setup three $SEED"
sleep 8
srv "/worldbox setup go"
sleep 14
srv "/worldbox game status"
cli "/worldbox view ctlhover off"
sleep 1

note "---- 段 C：选城态（右上 #selpanel 上屏、左侧旧面板不存在） ----"
# 选中的设置按玩家各存一份：控制台身份（srv 不带 execute as）只会改控制台那份，
# 玩家的快照永远还是「没选」。用 execute as @a at @s 把执行者换成玩家。
srv '/execute as @a at @s run worldbox ui select "city:1"'
sleep 3
if wait_box "#selpanel"; then note "  #selpanel 已在 DOM"; else note "  【失败】#selpanel 没出来"; fi
sleep 1
dom_box 01 "#selpanel"
dom_box 01 "#panel"
dom_box 01 "#eventlog"
dom_css 01 "background-color" "#selpanel"
dom_css 01 "width" "#selpanel"
dom_text 01 "#selpanel"
dom_text 01 "#sel-title"
dom_text 01 "#sel-city"
shot "01-city.png"

note "---- 段 D：选军态（同一块 #selpanel 换成军行，左侧仍无旧面板） ----"
# 三国开局只建城、不出军；先让城 1 对城 2 出兵，军队 #1 才会出现。
srv '/worldbox sim attack 1 2'
sleep 2
srv '/execute as @a at @s run worldbox ui select "army:1"'
sleep 3
dom_box 02 "#selpanel"
dom_box 02 "#panel"
dom_box 02 "#eventlog"
dom_css 02 "background-color" "#selpanel"
dom_text 02 "#selpanel"
shot "02-army.png"

note "---- 段 E：ui panel off / on 现在还只管右上 #selpanel ----"
srv '/execute as @a at @s run worldbox ui panel off'
sleep 3
dom_box 03 "#selpanel"
dom_box 03 "#panel"
dom_css 03 "display" "#selpanel"
dom_text 03 "#selpanel"
shot "03-panel-off.png"
srv '/execute as @a at @s run worldbox ui panel on'
sleep 3
dom_box 04 "#selpanel"
dom_box 04 "#panel"
dom_css 04 "display" "#selpanel"
dom_text 04 "#selpanel"
shot "04-panel-on.png"

note "==== 场景结束 ===="
