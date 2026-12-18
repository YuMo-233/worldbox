#!/usr/bin/env bash
# Item 411 云端场景：选中面板 #selpanel 主次分层 —— 默认只留核心 ≤5 行、可点「+N」展开全部行。
#
# 两档视口各拍「默认收起」「点开」两组图 + 读数：
#   1920x1080 窗口 guiScale 1 → 逻辑 1920x1080（桌面档）
#   1280x720  窗口 guiScale 2 → 逻辑 640x360 （窄档，同 item295 的 B 档）
# 读数写 build/item411-fold-readings.txt，判据是 item411-fold-gate.sh。
# 本场景自己重启 Xvfb 到 1920x1080（headless.sh 默认 1280x800，prep 在它之后跑改不到）。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "$HERE/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"

SEED="${VB_WORLD_SEED:-20261206}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/cloud-item411}"
RUN_DIR="${VB_RUN_DIR:-run}"
BUILD_DIR="${VB_OUT_DIR:-build}"
RESULT="$BUILD_DIR/item411-fold-readings.txt"
AUI_PY="$HERE/../../aui_dom.py"
CROP_PY="$HERE/../../crop_png.py"
LIB="${VB_LIB_DIR:-$HERE/../../}"
OPTS_TEMPLATE="$HERE/options.txt"
OPTS="$RUN_DIR/options.txt"
DN="${VB_DISPLAY_NUM:-99}"
mkdir -p "$OUT" "$BUILD_DIR" "$RUN_DIR"
: >"$RESULT"

note() { echo "$*" | tee -a "$RESULT"; }
srv() { local r; r=$(vb_server_cmd "$1" 2>&1); note "> $1 => $r"; }
cli() { local r; r=$(vb_cmd "$1" 2>&1); note "> [C] $1 => $r"; }

log_text() {
  if iconv -f UTF-8 -t UTF-8 "$VB_RUN_LOG" >/dev/null 2>&1; then tail -4000 "$VB_RUN_LOG"
  else tail -4000 "$VB_RUN_LOG" | iconv -f GBK -t UTF-8 -c 2>/dev/null || tail -4000 "$VB_RUN_LOG"; fi
}
log_wide() {
  if iconv -f UTF-8 -t UTF-8 "$VB_RUN_LOG" >/dev/null 2>&1; then tail -12000 "$VB_RUN_LOG"
  else tail -12000 "$VB_RUN_LOG" | iconv -f GBK -t UTF-8 -c 2>/dev/null || tail -12000 "$VB_RUN_LOG"; fi
}

jget() {
  python3 - "$1" "$2" <<'PY' 2>/dev/null || true
import json, sys
try:
    node = json.loads(sys.argv[1])
except Exception:
    sys.exit(0)
for part in sys.argv[2].split("."):
    if not isinstance(node, dict):
        sys.exit(0)
    node = node.get(part)
print("" if node is None else node)
PY
}

shot() { # <file> <min_bytes>
  local file="$OUT/$1" size
  vb_shot "$file"
  size=$(stat -c%s "$file" 2>/dev/null || echo 0)
  note "  shot $1 ${size} 字节"
}
crop() { # <src> <dst> <x> <y> <w> <h> <guiScale> <maxW> <maxH>
  local src="$1" dst="$2" x="$3" y="$4" w="$5" h="$6" factor="$7" maxw="$8" maxh="$9"
  # DOM 读数是逻辑 GUI 坐标，截图是物理像素：按 guiScale 换算
  x=$((x * factor)); y=$((y * factor)); w=$((w * factor)); h=$((h * factor))
  [ "$w" -lt 8 ] && w=8
  [ "$h" -lt 8 ] && h=8
  [ "$x" -lt 0 ] && { w=$((w + x)); x=0; }
  [ "$y" -lt 0 ] && { h=$((h + y)); y=0; }
  [ $((x + w)) -gt "$maxw" ] && w=$((maxw - x))
  [ $((y + h)) -gt "$maxh" ] && h=$((maxh - y))
  [ "$w" -lt 8 ] && w=8
  [ "$h" -lt 8 ] && h=8
  note "  特写 $dst 裁 $x,$y,$w,$h ×2"
  python3 "$CROP_PY" --in "$OUT/$src" --out "$OUT/$dst" --rect "$x,$y,$w,$h" --scale 2 --filter nearest >>"$RESULT" 2>&1 || note "  【失败】裁 $dst"
}

dom_box() { # <tag> <selector>
  local tag="$1" sel="$2" out rc
  out=$(python3 "$AUI_PY" borderbox "$sel" 2>/dev/null); rc=$?
  if [ $rc -eq 0 ] && [ -n "$out" ]; then note "  $tag box $sel $out"; else note "  $tag box $sel 没量到"; fi
}
dom_css() { # <tag> <prop> <selector>
  local tag="$1" prop="$2" sel="$3" out val
  out=$(python3 "$AUI_PY" css "$sel" 2>/dev/null)
  val=$(printf "%s" "$out" | tr ";{}" "\n\n\n" | sed -n "s/^ *$prop *: *//p" | head -1)
  if [ -n "$val" ]; then note "  $tag css $prop $sel $val"; else note "  $tag css $prop $sel 没读到"; fi
}

wait_box() { # <selector>
  local sel="$1" i out
  for i in $(seq 1 30); do
    out=$(python3 "$AUI_PY" borderbox "$sel" 2>/dev/null)
    if [ $? -eq 0 ] && [ -n "$out" ]; then return 0; fi
    sleep 1
  done
  return 1
}

ensure_screen() { # <geom>
  local geom="$1" i
  unset VB_XVFB_PID
  bash "$LIB/client.sh" stop >/dev/null 2>&1 || true
  sleep 2
  for i in $(pgrep -f "Xvfb :${DN}" 2>/dev/null || true); do kill -TERM "$i" 2>/dev/null || true; done
  sleep 1
  rm -f "/tmp/.X${DN}-lock" "/tmp/.X11-unix/X${DN}" 2>/dev/null || true
  Xvfb ":${DN}" -screen 0 "${geom}x24" -nolisten tcp >/tmp/xvfb-item411.log 2>&1 &
  echo $! >/tmp/xvfb-item411.pid
  sleep 2
  export DISPLAY=":${DN}"
  if ! kill -0 "$(cat /tmp/xvfb-item411.pid)" 2>/dev/null; then
    note "  【失败】Xvfb ${geom} 起不来：$(tail -5 /tmp/xvfb-item411.log 2>/dev/null)"
  else
    note "  Xvfb 改为 ${geom}（pid $(cat /tmp/xvfb-item411.pid) DISPLAY=$DISPLAY）"
  fi
}

set_fml_window() { # <w> <h>
  local cfg="$RUN_DIR/config/fml.toml"
  mkdir -p "$RUN_DIR/config"
  if [ -f "$cfg" ]; then
    sed -i -E "s/^earlyWindowWidth[[:space:]]*=.*/earlyWindowWidth = $1/; s/^earlyWindowHeight[[:space:]]*=.*/earlyWindowHeight = $2/" "$cfg"
    grep -q "^earlyWindowWidth" "$cfg" || printf "earlyWindowWidth = %s\n" "$1" >>"$cfg"
    grep -q "^earlyWindowHeight" "$cfg" || printf "earlyWindowHeight = %s\n" "$2" >>"$cfg"
  else
    printf "earlyWindowWidth = %s\nearlyWindowHeight = %s\n" "$1" "$2" >"$cfg"
  fi
}

write_options() { # <w> <h> <scale>
  cp "$OPTS_TEMPLATE" "$OPTS"
  sed -i -E "s/^guiScale:.*/guiScale:$3/; s/^overrideWidth:.*/overrideWidth:$1/; s/^overrideHeight:.*/overrideHeight:$2/; s/^lang:.*/lang:$LANG_CODE/" "$OPTS"
  grep -qE "^lang:" "$OPTS" || echo "lang:$LANG_CODE" >>"$OPTS"
  note "  options $(grep -E "^(guiScale|overrideWidth|overrideHeight|lang):" "$OPTS" | tr "\n" " ")"
}

wait_client_window() { # <WxH> <guiW> <guiH>
  local want="$1" gw="$2" gh="$3" i line
  for i in $(seq 1 20); do
    vb_cmd "/worldbox ui rects" >/dev/null 2>&1 || true
    sleep 2
    line=$(log_text | grep -a "RECT-BEGIN" | tail -1)
    case "$line" in
      *"window=$want"*"gui=${gw}x${gh} "*) note "  客户端窗口已是 $want、逻辑 ${gw}x${gh}（第 $i 次确认）"; return 0 ;;
    esac
  done
  note "  【警告】窗口/逻辑不是 $want / ${gw}x${gh}，最后一条：${line:-（没有 RECT-BEGIN）}"
  return 1
}

start_client() {
  bash "$LIB/client.sh" start 2>&1 | tee -a "$RESULT" | tail -3
  vb_wait_client 600 "${VB_RUN_LOG}" || note "  【警告】客户端没等到就绪"
  sleep 5
}

enter_sandbox() { # <world>
  local name="$1" resp
  resp=$(VB_HTTP_TIMEOUT=300 vb_post /api/game/create "{\"name\":\"$name\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}")
  note "  建世界 $name 返回 world=$(jget "$resp" world)"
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
  srv "/worldbox sim speed 0"
}

select_city() {
  cli "/yumoai hud off" >/dev/null 2>&1 || true
  sleep 1
  srv "/worldbox setup three $SEED"
  sleep 8
  srv "/worldbox setup go"
  sleep 14
  cli "/worldbox probe296 select 0"
  sleep 4
  if wait_box "#selpanel"; then note "  #selpanel 已在 DOM"; else note "  【失败】#selpanel 没出来"; fi
  if wait_box "#sel-more-city"; then note "  #sel-more-city 已在 DOM"; else note "  【失败】#sel-more-city 没出来"; fi
  sleep 1
}

probe_fold() { # <tag>
  local tag="$1" before after i line
  before=$(log_wide | grep -ac "\[worldbox\] panel fold " || true)
  vb_cmd "/worldbox ui panelfold" >/dev/null 2>&1 || true
  for i in $(seq 1 20); do
    sleep 0.5
    after=$(log_wide | grep -ac "\[worldbox\] panel fold " || true)
    [ "${after:-0}" -gt "${before:-0}" ] && break
  done
  line=$(log_wide | grep -a "\[worldbox\] panel fold " | tail -1 | sed "s/^.*\[worldbox\] panel fold //")
  note "  $tag fold $line"
}

click_fold() { # <tag>
  local tag="$1" before after i line
  before=$(log_wide | grep -ac "\[worldbox\] panel fold click " || true)
  vb_cmd "/worldbox ui panelfold click" >/dev/null 2>&1 || true
  for i in $(seq 1 20); do
    sleep 0.5
    after=$(log_wide | grep -ac "\[worldbox\] panel fold click " || true)
    [ "${after:-0}" -gt "${before:-0}" ] && break
  done
  line=$(log_wide | grep -a "\[worldbox\] panel fold click " | tail -1 | sed "s/^.*\[worldbox\] panel fold click //")
  note "  $tag click $line"
  sleep 2
}

run_segment() { # <tag> <world> <phw> <phh> <gw> <gh> <scale> <cshot> <eshot> <cshot_b> <eshot_b>
  local tag="$1" world="$2" phw="$3" phh="$4" gw="$5" gh="$6" scale="$7"
  local cshot="$8" eshot="$9" cb="${10}" eb="${11}" maxw="$phw" maxh="$phh"
  note "== $tag：${phw}x${phh} + guiScale $scale → 逻辑 ${gw}x${gh} =="
  unset VB_XVFB_PID
  bash "$LIB/client.sh" stop >/dev/null 2>&1 || true
  sleep 2
  write_options "$phw" "$phh" "$scale"
  set_fml_window "$phw" "$phh"
  start_client
  wait_client_window "${phw}x${phh}" "$gw" "$gh" || true
  enter_sandbox "$world"
  sleep 5
  cli "/worldbox view force overview" >/dev/null 2>&1 || true
  sleep 3
  select_city
  # 收起态（默认）
  probe_fold "$tag-collapsed"
  dom_box "$tag-collapsed" "#selpanel"
  dom_box "$tag-collapsed" "#sel-more-city"
  dom_css "$tag-collapsed" "min-width" ".wb-sel-more"
  dom_css "$tag-collapsed" "min-height" ".wb-sel-more"
  dom_css "$tag-collapsed" "cursor" ".wb-sel-more"
  shot "$cshot"
  local box; box=$(python3 "$AUI_PY" borderbox "#selpanel" 2>/dev/null)
  read -r sx sy sw sh <<<"${box:-0 0 176 120}"
  crop "$cshot" "$cb" "$((sx - 6))" "$((sy - 6))" "$((sw + 12))" "$((sh + 12))" "$scale" "$maxw" "$maxh"
  # 点开（真实命中路径点按钮中心）
  click_fold "$tag-expand"
  probe_fold "$tag-expanded"
  dom_box "$tag-expanded" "#selpanel"
  shot "$eshot"
  box=$(python3 "$AUI_PY" borderbox "#selpanel" 2>/dev/null)
  read -r ex ey ew eh <<<"${box:-0 0 176 200}"
  crop "$eshot" "$eb" "$((ex - 6))" "$((ey - 6))" "$((ew + 12))" "$((eh + 12))" "$scale" "$maxw" "$maxh"
  # 会话内记忆：换一次选中（TAB）后仍是展开态
  vb_post /api/input/key '{"key":"TAB"}' >/dev/null 2>&1 || true
  sleep 3
  probe_fold "$tag-memory"
  # 再点一下收回（展开态按钮写「收起」）
  click_fold "$tag-collapse"
  probe_fold "$tag-recollapsed"
}

note "==== Item 411：选中面板主次分层（默认收起核心 ≤5 行 + 可点「+N」） ===="
ensure_screen "1920x1080"

run_segment "1920x1080" "item411-1920" 1920 1080 1920 1080 1 \
  "01-1920x1080-collapsed.png" "02-1920x1080-expanded.png" \
  "01b-1920x1080-collapsed-closeup.png" "02b-1920x1080-expanded-closeup.png"

run_segment "640x360" "item411-640" 1280 720 640 360 2 \
  "03-640x360-collapsed.png" "04-640x360-expanded.png" \
  "03b-640x360-collapsed-closeup.png" "04b-640x360-expanded-closeup.png"

note "==== 场景结束 ===="
vb_timing_summary 2>/dev/null | tee -a "$RESULT" || true
exit 0
