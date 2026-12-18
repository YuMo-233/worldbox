#!/usr/bin/env bash
# Item 412 云端场景：控制条去重 —— 倍速只留顶栏 #chip-speed 常显，5 档收进「速度 ▾」，idle 时 #ctl-hint 不占位。
#
# 读数写进 build/item412-hud-readings.txt，由 item412-gate.sh 离线判（不读像素）。
#   01-collapsed.png      默认态：5 档折叠（#ctl-speed-menu display:none）、#ctl-hint 不占位、#chip-speed 有读数
#   02-expanded-hint.png  展开态：5 档可见、当前档高亮（wb-ctl-on）、指针压在 4× 上说明行出现
#   03-speed4.png         点 4× 之后：命中走 ControlBar.command（产品日志「控制条 速度点击 目标=4」）
#   04-collapsed-again.png 再点一下收起：5 档又回到不可见
#
# 固定 guiScale=1（逻辑 854×480）：/api/input/tap 与 DOM 读数是同一套坐标。
# $1 = 语言（默认 zh_cn）。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "${VB_LIB_DIR:-$HERE/../../../}/lib.sh"

LANG_IN="${1:-zh_cn}"
case "$LANG_IN" in en_us|zh_cn) CLIENT_LANG="$LANG_IN" ;; *) CLIENT_LANG="zh_cn" ;; esac
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item412-hud}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/item412-hud}"
RUN_DIR="${VB_RUN_DIR:-run}"
BUILD_DIR="${VB_OUT_DIR:-build}"
RESULT="$BUILD_DIR/item412-hud-readings.txt"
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

log_text() {
  if iconv -f UTF-8 -t UTF-8 "${VB_RUN_LOG:-build/visual-client.log}" >/dev/null 2>&1; then cat "${VB_RUN_LOG:-build/visual-client.log}"
  else iconv -f GBK -t UTF-8 "${VB_RUN_LOG:-build/visual-client.log}" 2>/dev/null || cat "${VB_RUN_LOG:-build/visual-client.log}"; fi
}
probe_line() { log_text | grep -a '\[worldbox\] 控制条 ' | tail -1 | sed 's/^.*\[worldbox\] 控制条 //'; }
wait_probe() { # <子串> <tag>
  local pat="$1" tag="$2" i l
  for i in $(seq 1 40); do
    l=$(probe_line)
    case "$l" in *"$pat"*) note "  probe $tag $l"; return 0;; esac
    sleep 0.5
  done
  note "  probe $tag ${l:-无}"
  return 1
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
dom_class() { # <tag> <选择器>
  local tag="$1" sel="$2" out
  out=$(python3 "$AUI_PY" attrs "$sel" 2>/dev/null | sed -n 's/^class=//p' | tr '\n' ' ')
  note "  $tag class $sel ${out:-没读到}"
}

box_center() { # <选择器> → 打印 "cx cy"
  local r
  r=$(python3 "$AUI_PY" borderbox "$1" 2>/dev/null) || return 1
  set -- $r
  python3 -c "print(round($1 + $3 / 2), round($2 + $4 / 2))"
}
tap_sel() { # <tag> <选择器>
  local tag="$1" sel="$2" c cx cy
  c=$(box_center "$sel") || { note "  【跳过】$tag 点 $sel：没量到框"; return 1; }
  set -- $c; cx="$1"; cy="$2"
  note "  tap $tag $sel@($cx,$cy) => $(vb_post /api/input/tap "{\"x\":$cx,\"y\":$cy}" 2>&1 | tr -d '\n')"
}
hover_sel() { # <tag> <选择器>
  local tag="$1" sel="$2" c cx cy
  c=$(box_center "$sel") || { note "  【跳过】$tag 悬停 $sel：没量到框"; return 1; }
  set -- $c; cx="$1"; cy="$2"
  note "  hover $tag $sel@($cx,$cy)"
  cli "/worldbox view ctlhover $cx $cy" >/dev/null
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
start_client() {
  bash "${VB_LIB_DIR:-$HERE/../../../}/client.sh" start 2>&1 | tee -a "$RESULT" | tail -3
  vb_wait_client || note "  【失败】客户端健康检查没通过"
  sleep 20
}

note "==== Item 412：控制条去重（折叠 5 档 / idle 不占位 / 顶栏 chip 常显） ===="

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
if wait_box "#ctl"; then note "  #ctl 已在 DOM"; else note "  【失败】#ctl 没出来"; fi
cli "/worldbox view ctlhover off"
sleep 1

note "---- 段 C：默认态（5 档折叠 / hint 不占位 / 顶栏 chip 有读数） ----"
wait_probe "collapsed=true expanded=false hint=idle" 01 || true
dom_box 01 "#ctl"
dom_box 01 "#chip-speed"
dom_box 01 "#ctl-speed-toggle"
dom_css 01 "display" "#ctl-speed-menu"
dom_css 01 "display" "#ctl-hint"
dom_text 01 "#chip-speed"
dom_text 01 "#ctl-speed-label"
dom_box 01 "#ctl-speed-0"
dom_box 01 "#ctl-speed-1"
dom_box 01 "#ctl-speed-2"
dom_box 01 "#ctl-speed-4"
dom_box 01 "#ctl-speed-8"
shot "01-collapsed.png"

note "---- 段 D：折叠态悬停倍速芯片（说明行才出现，不延迟） ----"
hover_sel 02 "#chip-speed" || true
wait_probe "hint=visible" 02 || true
dom_css 02 "display" "#ctl-hint"
dom_box 02 "#ctl-hint"
dom_text 02 "#ctl-hint"
sleep 1
cli "/worldbox view ctlhover off"
sleep 1
wait_probe "hint=idle" 02b || true
dom_css 02b "display" "#ctl-hint"

note "---- 段 E：点「速度 ▾」展开 5 档 ----"
tap_sel 03 "#ctl-speed-toggle" || true
sleep 1
wait_probe "expanded=true" 03 || true
dom_css 03 "display" "#ctl-speed-menu"
dom_box 03 "#ctl-speed-0"
dom_box 03 "#ctl-speed-1"
dom_box 03 "#ctl-speed-2"
dom_box 03 "#ctl-speed-4"
dom_box 03 "#ctl-speed-8"
dom_text 03 "#ctl-speed-label"
dom_class 03 "#ctl-speed-0"
dom_class 03 "#ctl-speed-1"
dom_class 03 "#ctl-speed-2"
dom_class 03 "#ctl-speed-4"
dom_class 03 "#ctl-speed-8"

note "---- 段 F：悬停 4× 出说明 + 展开态截图 ----"
hover_sel 04 "#ctl-speed-4" || true
wait_probe "hint=visible" 04 || true
dom_css 04 "display" "#ctl-hint"
dom_box 04 "#ctl-hint"
dom_text 04 "#ctl-hint"
shot "02-expanded-hint.png"

note "---- 段 G：点 4×：命中仍走 ControlBar.command ----"
tap_sel 05 "#ctl-speed-4" || true
sleep 3
note "  log 速度点击 $(log_text | grep -a '控制条 速度点击' | tail -1 | sed 's/^.*\[worldbox\] //')"
wait_probe "speed=4" 05 || true
dom_text 05 "#chip-speed"
dom_text 05 "#ctl-speed-label"
dom_class 05 "#ctl-speed-4"
shot "03-speed4.png"

note "---- 段 H：再点一下收起 ----"
cli "/worldbox view ctlhover off"
sleep 1
tap_sel 06 "#ctl-speed-toggle" || true
sleep 1
wait_probe "collapsed=true expanded=false" 06 || true
dom_css 06 "display" "#ctl-speed-menu"
dom_box 06 "#ctl-speed-0"
shot "04-collapsed-again.png"

note "==== 场景结束 ===="
vb_timing_summary 2>/dev/null | tee -a "$RESULT" || true
exit 0