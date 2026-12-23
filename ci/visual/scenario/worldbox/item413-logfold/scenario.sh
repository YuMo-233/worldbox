#!/usr/bin/env bash
# Item 413：事件日志默认 4 行 + 标题行 +N，点开变 12 行并记住展开状态。
# 只做 DOM / 探针语义读数，不读像素。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "${VB_LIB_DIR:-$HERE/../../../}/lib.sh"
OUT="${VB_SHOT_DIR:-docs/debug_shots/item413-logfold}"
BUILD_DIR="${VB_OUT_DIR:-build}"
RESULT="$BUILD_DIR/item413-logfold-readings.txt"
AUI_PY="$HERE/../../../aui_dom.py"
CROP_PY="$HERE/../../../crop_png.py"
SEED="${SEED_ARG:-20261206}"
CLIENT_LANG="${LANG_ARG:-zh_cn}"
WORLD="item413-logfold"
RUN_DIR="${VB_RUN_DIR:-$BUILD_DIR/run}"
OPTS="$RUN_DIR/options.txt"
mkdir -p "$OUT" "$BUILD_DIR"
: >"$RESULT"
note(){ echo "$*" | tee -a "$RESULT"; }
cli(){ local r; r=$(vb_cmd "$*" 2>&1); note "  > $* => $r"; }
srv(){ local r; r=$(vb_server_cmd "$*" 2>&1); note "  > $* => $r"; }
log_text(){
  if iconv -f UTF-8 -t UTF-8 "${VB_RUN_LOG:-build/visual-client.log}" >/dev/null 2>&1; then cat "${VB_RUN_LOG:-build/visual-client.log}"
  else iconv -f GBK -t UTF-8 "${VB_RUN_LOG:-build/visual-client.log}" 2>/dev/null || cat "${VB_RUN_LOG:-build/visual-client.log}"; fi
}
probe296(){ # <tag>：只收命令之后新打出的 [probe296] 行
  local tag="$1" mark i line clean
  mark=$(log_text | wc -l)
  PROBE_NEW=""
  for i in 1 2 3 4 5; do
    vb_cmd "/worldbox probe296 log" >/dev/null 2>&1 || true
    sleep 2
    PROBE_NEW=$(log_text | tail -n "+$((mark + 1))" | grep -a '\[probe296\] ' || true)
    printf '%s\n' "$PROBE_NEW" | grep -aq 'LOG-FOLD' && break
  done
  if [ -z "$PROBE_NEW" ]; then note "  probe $tag 无新读数"; return 1; fi
  while IFS= read -r line; do
    [ -z "$line" ] && continue
    clean=$(printf '%s' "$line" | sed 's/^.*\[probe296\] //')
    note "  probe $tag $clean"
  done <<< "$PROBE_NEW"
}
probe_line(){ # <tag> <prefix>：该 tag 最近一条某前缀读数
  grep -aE "^  probe $1 $2" "$RESULT" | tail -1
}
fold_of(){ probe_line "$1" 'LOG-FOLD '; }
field_of(){ # <line> <key>
  local s=" $1 "
  printf '%s' "$s" | sed -n "s/.* $2=\([^ ]*\).*/\1/p" | head -1
}
dom_box(){ # <tag> <选择器>
  local tag="$1" sel="$2" out
  out=$(python3 "$AUI_PY" borderbox "$sel" 2>/dev/null)
  if [ -n "$out" ]; then note "  $tag 框 $sel $(printf '%s' "$out" | tr '\n' ' ')"
  else note "  $tag 框 $sel 没量到"; fi
}
dom_text(){ # <tag> <选择器>
  local tag="$1" sel="$2" out
  out=$(python3 "$AUI_PY" text "$sel" 2>/dev/null | tr '\n' ' ')
  note "  $tag 文本 $sel ${out:-空}"
}
dom_class(){ # <tag> <选择器>
  local tag="$1" sel="$2" out
  out=$(python3 "$AUI_PY" attrs "$sel" 2>/dev/null | sed -n 's/^class=//p' | tr '\n' ' ')
  note "  $tag class $sel ${out:-没读到}"
}
box_center(){ # <选择器> → "cx cy"
  local r
  r=$(python3 "$AUI_PY" borderbox "$1" 2>/dev/null) || return 1
  set -- $r
  python3 -c "print(round($1 + $3 / 2), round($2 + $4 / 2))"
}
tap_sel(){ # <tag> <选择器>
  local tag="$1" sel="$2" c cx cy
  c=$(box_center "$sel") || { note "  【跳过】$tag 点 $sel：没量到框"; return 1; }
  set -- $c; cx="$1"; cy="$2"
  note "  tap $tag $sel@($cx,$cy) => $(vb_post /api/input/tap "{\"x\":$cx,\"y\":$cy}" 2>&1 | tr -d '\n')"
}
wait_box(){
  local sel="$1" i out
  for i in $(seq 1 30); do
    out=$(python3 "$AUI_PY" borderbox "$sel" 2>/dev/null)
    if [ -n "$out" ]; then return 0; fi
    sleep 1
  done
  return 1
}
stop_game(){
  local baseline="$BUILD_DIR/java-before.txt" pid
  for pid in $(pgrep -f "java" 2>/dev/null || true); do
    grep -q "GradleDaemon" "/proc/$pid/cmdline" 2>/dev/null && continue
    if [ -f "$baseline" ] && grep -qx "$pid" "$baseline"; then continue; fi
    kill "$pid" 2>/dev/null || true
  done
  local i
  for i in $(seq 1 30); do curl -s --max-time 2 "$VB_BASE/api/health" >/dev/null 2>&1 || return 0; sleep 1; done
}
start_client(){
  bash "${VB_LIB_DIR:-$HERE/../../../}/client.sh" start 2>&1 | tee -a "$RESULT" | tail -3
  vb_wait_client || note "  【失败】客户端健康检查没通过"
  sleep 20
}
shot(){ # <文件名>
  local name="$1"
  if vb_shot "$OUT/$name" >/dev/null 2>&1 && [ -s "$OUT/$name" ]; then
    note "  shot $OUT/$name bytes=$(stat -c%s "$OUT/$name" 2>/dev/null || echo 0)"
  else note "  【失败】shot $name 没生成"; fi
}
crop(){ # <输入> <输出> <x> <y> <w> <h> <scale>
  python3 "$CROP_PY" --in "$OUT/$1" --out "$OUT/$2" --rect "$3,$4,$5,$6" --scale "$7" --filter smooth 2>/dev/null || true
}
ensure_events(){ # 不够 12 条就补 sim tick / raid，直到候选 >=12
  local k tag line v h total
  for k in $(seq 1 8); do
    tag="cand$k"
    probe296 "$tag"
    line=$(fold_of "$tag")
    v=$(field_of "$line" visible); h=$(field_of "$line" hidden)
    total=$(( ${v:-0} + ${h:-0} ))
    note "  候选事件 visible=${v:-0} hidden=${h:-0} total=$total（第 $k 轮）"
    if [ "$total" -ge 12 ]; then return 0; fi
    srv "/worldbox sim tick 2"
    srv "/worldbox sim creatures raid 1"
    sleep 2
  done
  return 1
}
wait_fold(){ # <tag> <必须包含的字段串>
  local tag="$1" want="$2" i line
  for i in $(seq 1 12); do
    probe296 "$tag"
    line=$(fold_of "$tag")
    case "$line" in *"$want"*) return 0;; esac
    sleep 1
  done
  return 1
}
enter_world(){
  VB_HTTP_TIMEOUT=300 vb_post /api/game/create "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}" >/dev/null 2>&1 || true
  sleep 12
  srv "/gamerule fallDamage false"
  srv "/execute as @a at @s run worldbox enter"
  sleep 8
  srv "/worldbox setup start"
  sleep 2
  cli "/yumoai hud off"
  sleep 1
  srv "/worldbox setup three $SEED"
  sleep 6
  srv "/worldbox setup go"
  sleep 10
  srv "/worldbox log on"
  srv "/worldbox sim speed 0"
  sleep 2
}
note "==== Item 413：事件日志默认 4 行 + 展开 12 行并记住 ===="
note "---- 段 A：重启到 guiScale=1 / 1280x720（prep-item258-1280x720.sh） ----"
stop_game
mkdir -p "$RUN_DIR"
if [ -f "$OPTS" ]; then
  sed -i "s/^guiScale:.*/guiScale:1/" "$OPTS"
  grep -q "^guiScale:" "$OPTS" || echo "guiScale:1" >>"$OPTS"
else echo "guiScale:1" >"$OPTS"; fi
sed -i "s/^lang:.*/lang:$CLIENT_LANG/" "$OPTS" 2>/dev/null || true
grep -q "^lang:" "$OPTS" || echo "lang:$CLIENT_LANG" >>"$OPTS"
note "  options.txt guiScale=$(grep '^guiScale:' "$OPTS" | cut -d: -f2) lang=$(grep '^lang:' "$OPTS" | cut -d: -f2) width=$(grep '^overrideWidth:' "$OPTS" | cut -d: -f2) height=$(grep '^overrideHeight:' "$OPTS" | cut -d: -f2)"
start_client
note "---- 段 B：进沙盘、造够 12 条事件 ----"
enter_world
# item 525：档位默认「要事」会把细碎 / 常规事件折成摘要行；本场景要的是 525 之前那种「12 条明细」，
# 显式切「全部」，让 C1「visible=4 hidden=8」与门禁逐字一致（门禁脚本不动）。
cli "/worldbox probe296 tier all"
sleep 2
if wait_box "#eventlog"; then note "  #eventlog 已在 DOM"; else note "  【失败】#eventlog 没出来"; fi
ensure_events || note "  【失败】候选事件不足 12 条"
sleep 2
note "---- 段 C：默认折叠态（4 行 + 独立 +N 按钮） ----"
wait_fold 01 "expanded=0 visible=4" || true
sleep 1
probe296 01
dom_box 01 "#eventlog"
dom_box 01 "#log-more"
dom_box 01 "#log-handle"
dom_box 01 "#log-title"
dom_text 01 "#log-more"
dom_class 01 "#log-more"
shot "01-default.png"
read -r EX1 EY1 EW1 EH1 <<<"$(python3 "$AUI_PY" borderbox "#eventlog" 2>/dev/null || echo 0 0 0 0)"
crop "01-default.png" "01b-default-closeup.png" "$((EX1 - 6))" "$((EY1 - 6))" "$((EW1 + 12))" "$((EH1 + 12))" 3
note "---- 段 D：点 +N 展开到 12 行（真实 tap，不拖走位置） ----"
tap_sel 02 "#log-more" || true
wait_fold 03 "expanded=1 visible=12 hidden=0" || true
sleep 1
probe296 03
dom_box 03 "#eventlog"
dom_box 03 "#log-more"
dom_box 03 "#log-handle"
dom_text 03 "#log-more"
shot "02-expanded.png"
read -r EX3 EY3 EW3 EH3 <<<"$(python3 "$AUI_PY" borderbox "#eventlog" 2>/dev/null || echo 0 0 0 0)"
crop "02-expanded.png" "02b-expanded-closeup.png" "$((EX3 - 6))" "$((EY3 - 6))" "$((EW3 + 12))" "$((EH3 + 12))" 3
POSFILE=$(find "$RUN_DIR" -name "eventlog-pos.txt" 2>/dev/null | head -1)
if [ -n "$POSFILE" ]; then POS=$(tr -d "\r\n" <"$POSFILE"); note "  persist 03 $POS"; else note "  persist 03 "; fi
note "---- 段 E：重开客户端验证展开状态与高度记住 ----"
stop_game
start_client
enter_world
if wait_box "#eventlog"; then note "  重开后 #eventlog 已回来"; else note "  【失败】重开后 #eventlog 没出来"; fi
ensure_events || note "  【失败】重开后候选事件不足 12 条"
sleep 2
wait_fold 05 "expanded=1 visible=12 hidden=0" || true
sleep 1
probe296 05
dom_box 05 "#eventlog"
shot "03-after-restart.png"
read -r EX5 EY5 EW5 EH5 <<<"$(python3 "$AUI_PY" borderbox "#eventlog" 2>/dev/null || echo 0 0 0 0)"
crop "03-after-restart.png" "03b-after-restart-closeup.png" "$((EX5 - 6))" "$((EY5 - 6))" "$((EW5 + 12))" "$((EH5 + 12))" 3
POSFILE=$(find "$RUN_DIR" -name "eventlog-pos.txt" 2>/dev/null | head -1)
if [ -n "$POSFILE" ]; then POS=$(tr -d "\r\n" <"$POSFILE"); note "  persist 05 $POS"; else note "  persist 05 "; fi
note "==== 场景结束 ===="
exit 0
