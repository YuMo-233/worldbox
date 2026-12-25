#!/usr/bin/env bash
# Item 525：事件日志颗粒度筛选（方案 D）。场景只落 DOM / 探针读数，不读像素。
# 判据脚本：ci/visual/scenario/worldbox/item525-gate.sh
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"
OUT="${VB_SHOT_DIR:-docs/debug_shots/item525}"
BUILD_DIR="${VB_OUT_DIR:-build}"
RESULT="$BUILD_DIR/item525-readings.txt"
AUI_PY="$HERE/../../aui_dom.py"
CROP_PY="$HERE/../../crop_png.py"
SEED="${SEED_ARG:-20261206}"
CLIENT_LANG="${LANG_ARG:-zh_cn}"
WORLD="item525"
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
probe525(){ # <tag>：收命令之后新打出的 [probe296] 行，直到看见 LOG-TIER
  local tag="$1" mark i line clean
  mark=$(log_text | wc -l)
  PROBE_NEW=""
  for i in 1 2 3 4 5; do
    vb_cmd "/worldbox probe296 log" >/dev/null 2>&1 || true
    sleep 2
    PROBE_NEW=$(log_text | tail -n "+$((mark + 1))" | grep -aF "[probe296]" || true)
    printf "%s\n" "$PROBE_NEW" | grep -aqF "LOG-TIER" && break
  done
  if [ -z "$PROBE_NEW" ]; then note "  probe $tag 无新读数"; return 1; fi
  while IFS= read -r line; do
    [ -z "$line" ] && continue
    clean=$(printf "%s" "$line" | sed 's/^.*\[probe296\] //')
    note "  probe $tag $clean"
  done <<< "$PROBE_NEW"
}
style_lines(){ grep -aF "  probe $1 LOG-STYLE " "$RESULT"; }
fold_of(){ grep -aF "  probe $1 LOG-FOLD " "$RESULT" | tail -1; }
tier_of(){ grep -aF "  probe $1 LOG-TIER " "$RESULT" | tail -1; }
field_of(){ # <line> <key> → 值（只给值里没空格的字段用；text= 别用）
  local line="$1" key="$2" rest
  rest="${line#*${key}=}"
  [ "$rest" = "$line" ] && return 0
  printf "%s" "${rest%% *}"
}
dom_box(){
  local tag="$1" sel="$2" out
  out=$(python3 "$AUI_PY" borderbox "$sel" 2>/dev/null | head -1)
  if [ -n "$out" ]; then note "  $tag 框 $sel $out"
  else note "  $tag 框 $sel 没量到"; fi
}
dom_text(){
  local tag="$1" sel="$2" out
  out=$(python3 "$AUI_PY" text "$sel" 2>/dev/null | head -1)
  note "  $tag 文本 $sel ${out:-空}"
}
dom_class(){
  local tag="$1" sel="$2" out
  out=$(python3 "$AUI_PY" attrs "$sel" 2>/dev/null | sed -n "s/^class=//p" | head -1)
    note "  $tag class $sel ${out:-没读到}"
}
# Item 552（D3）：数一个选择器命中几个元素（每命中一行文本）
dom_count(){
    local tag="$1" sel="$2" out n
    out=$(python3 "$AUI_PY" textall "$sel" 2>/dev/null)
    n=$(printf "%s" "$out" | grep -c . || true)
    note "  $tag 计数 $sel $n"
}
box_center(){
  local r
  r=$(python3 "$AUI_PY" borderbox "$1" 2>/dev/null | head -1) || return 1
  [ -z "$r" ] && return 1
  set -- $r
  python3 -c "print(round($1 + $3 / 2), round($2 + $4 / 2))"
}
tap_sel(){
  local tag="$1" sel="$2" c cx cy
  c=$(box_center "$sel") || { note "  【跳过】$tag 点 $sel：没量到框"; return 1; }
  set -- $c; cx="$1"; cy="$2"
  note "  tap $tag $sel@($cx,$cy) => $(vb_post /api/input/tap '{"x":'$cx',"y":'$cy'}' 2>&1 | tr -d "\n")"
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
  bash "${VB_LIB_DIR:-$HERE/../../}/client.sh" start 2>&1 | tee -a "$RESULT" | tail -3
  vb_wait_client || note "  【失败】客户端健康检查没通过"
  sleep 20
}
shot(){
  local name="$1"
  if vb_shot "$OUT/$name" >/dev/null 2>&1 && [ -s "$OUT/$name" ]; then
    note "  shot $OUT/$name bytes=$(stat -c%s "$OUT/$name" 2>/dev/null || echo 0)"
  else note "  【失败】shot $name 没生成"; fi
}
crop(){ # <输入> <输出> <x> <y> <w> <h> <scale>
  python3 "$CROP_PY" --in "$OUT/$1" --out "$OUT/$2" --rect "$3,$4,$5,$6" --scale "$7" --filter smooth 2>/dev/null || true
}
ensure_events(){ # 要事档下：有要事行、有折叠摘要行、有带实体名的行，才够拍默认态 + 名字样式
  local k tag line shown folded named
  for k in $(seq 1 8); do
    tag="cand$k"
    probe525 "$tag"
    line=$(tier_of "$tag")
    shown=$(field_of "$line" shown); folded=$(field_of "$line" folded)
    named=$(style_lines "$tag" | grep -avF "names=none" | wc -l)
    note "  候选事件 shown=${shown:-0} folded=${folded:-0} 带名字行=$named（第 $k 轮）"
    if [ "${shown:-0}" -ge 3 ] && [ "${folded:-0}" -ge 1 ] && [ "$named" -ge 1 ]; then return 0; fi
    srv "/worldbox sim tick 2"
    srv "/worldbox sim creatures raid 1"
    sleep 2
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
note "==== Item 525：事件日志颗粒度筛选（方案 D） ===="
note "---- 段 A：重启到 guiScale=1 / 1280x720 ----"
stop_game
mkdir -p "$RUN_DIR"
if [ -f "$OPTS" ]; then
  sed -i "s/^guiScale:.*/guiScale:1/" "$OPTS"
  grep -q "^guiScale:" "$OPTS" || echo "guiScale:1" >>"$OPTS"
else echo "guiScale:1" >"$OPTS"; fi
sed -i "s/^lang:.*/lang:$CLIENT_LANG/" "$OPTS" 2>/dev/null || true
grep -q "^lang:" "$OPTS" || echo "lang:$CLIENT_LANG" >>"$OPTS"
note "  options.txt guiScale=$(grep "^guiScale:" "$OPTS" | cut -d: -f2) lang=$(grep "^lang:" "$OPTS" | cut -d: -f2)"
start_client
note "---- 段 B：进沙盘、造够事件 ----"
enter_world
if [ ! -f "$AUI_PY" ]; then note "  【失败】aui_dom.py 找不到：$AUI_PY"; fi
if wait_box "#eventlog"; then note "  #eventlog 已在 DOM"; else note "  【失败】#eventlog 没出来"; fi
ensure_events || note "  【失败】候选事件不足（要事行/摘要行/带名字行没凑齐）"
sleep 2
note "---- 段 C：默认档 = 要事（杂事折成摘要行，菜单默认收起） ----"
probe525 01 || true
sleep 1
dom_box 01 "#eventlog"
dom_box 01 "#log-more"
dom_box 01 "#log-tier"
dom_box 01 "#log-tier-menu"
dom_text 01 "#log-tier"
shot "01-default.png"
read -r CX1 CY1 CW1 CH1 <<<"$(python3 "$AUI_PY" borderbox "#eventlog" 2>/dev/null | head -1 || echo 0 0 0 0)"
crop "01-default.png" "01b-default-closeup.png" "$((CX1 - 6))" "$((CY1 - 6))" "$((CW1 + 12))" "$((CH1 + 12))" 3
note "---- 段 D：点档位按钮 → 下拉展开（4 项，高级…先灰） ----"
tap_sel 02 "#log-tier" || true
sleep 1
probe525 02 || true
dom_box 02 "#log-tier-menu"
dom_box 02 "#tier-item-0"
dom_box 02 "#tier-item-1"
dom_box 02 "#tier-item-2"
dom_box 02 "#tier-item-3"
dom_text 02 "#tier-item-0"
dom_text 02 "#tier-item-1"
dom_text 02 "#tier-item-2"
dom_text 02 "#tier-item-3"
dom_class 02 "#tier-item-3"
shot "02-tier-menu.png"
note "---- 段 E：切「常规」档 ----"
tap_sel 03 "#tier-item-1" || true
sleep 1
probe525 03 || true
dom_text 03 "#log-tier"
shot "03-tier-normal.png"
note "---- 段 F：再开菜单切「全部」档 ----"
tap_sel 04 "#log-tier" || true
sleep 1
tap_sel 04 "#tier-item-2" || true
sleep 1
probe525 04 || true
dom_text 04 "#log-tier"
shot "04-tier-all.png"
note "---- 段 G：名字样式读数（加粗 / 「」 / 专名下划线） ----"
probe525 05-style || true
NAME_ROW=""
for i in 0 1 2 3 4 5 6 7 8 9 10 11; do
  NL=$(grep -aF "  probe 05-style LOG-STYLE row=$i " "$RESULT" | tail -1)
  NN=$(field_of "$NL" names)
  if [ -n "$NN" ] && [ "$NN" != "none" ]; then NAME_ROW="$i"; break; fi
done
note "  第一个带名字的行 = ${NAME_ROW:-无}"
if [ -n "$NAME_ROW" ]; then
  read -r NX NY NW NH <<<"$(python3 "$AUI_PY" borderbox "#row-$NAME_ROW" 2>/dev/null | head -1 || echo 0 0 0 0)"
  crop "04-tier-all.png" "05-style-closeup.png" "$((NX - 6))" "$((NY - 6))" "$((NW + 12))" "$((NH + 12))" 4
  note "  名字特写 row=$NAME_ROW rect=$NX,$NY,$NW,$NH"
else
  note "  【失败】没有带实体名的日志行，名字特写没裁"
fi
cli "/worldbox probe296 style"
sleep 2
SYN=$(log_text | grep -aF "[probe296] LOG-SYNTH " | tail -1)
if [ -n "$SYN" ]; then
  note "  probe 05-synth $(printf "%s" "$SYN" | sed 's/^.*\[probe296\] //')"
else
  note "  【失败】probe296 style 没打出 LOG-SYNTH"
fi
note "---- 段 H：高级… 一期占位，点它不改档 ----"
tap_sel 06 "#log-tier" || true
sleep 1
tap_sel 06 "#tier-item-3" || true
sleep 1
probe525 06 || true
# Item 552（D3）：点「高级…」后应打开高级设置浮层——量浮层类名、还原默认、分类 chips，再出图
dom_class 06 "#log-adv"
dom_text 06 "#log-adv-restore"
dom_box 06 "#log-adv-restore"
dom_count 06 ".wb-log-adv-chip"
shot "06-advanced-overlay.png"
note "==== 场景结束 ===="
exit 0
