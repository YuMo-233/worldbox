#!/usr/bin/env bash
# Item 552（552 排版）：事件日志布局在三档缩放下的云端实拍与 DOM 读数。
#   tier-2    guiScale=2  → 1536×864 窗口，逻辑 768×432
#   tier-3    guiScale=3  → 1536×864 窗口，逻辑 512×288
#   tier-auto guiScale=0(自动) → 854×480 窗口，云端自动落 2（逻辑 427×240）
# 每档：建局喂事件 → 探针读数（要事档 / 折叠摘要 / 档位菜单 / 高级浮层）→
#   拍默认态 + 高级浮层两张 PNG。判据在 item552-scales-gate.sh（只查读数与出图，
#   不碰既有门禁；D1/D2/D3 布局的判据由 item525-gate.sh 单档把关，这里只补三档实拍）。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"
OUT="${VB_SHOT_DIR:-docs/debug_shots/item552-scales}"
BUILD_DIR="${VB_OUT_DIR:-build}"
RESULT="$BUILD_DIR/item552-scales-readings.txt"
AUI_PY="$HERE/../../aui_dom.py"
CROP_PY="$HERE/../../crop_png.py"
STATS_PY="$HERE/../../png_stats.py"
SEED="${SEED_ARG:-20261206}"
CLIENT_LANG="${LANG_ARG:-zh_cn}"
WORLD="item552"
RUN_DIR="${VB_RUN_DIR:-$BUILD_DIR/run}"
OPTS="$RUN_DIR/options.txt"
mkdir -p "$OUT" "$BUILD_DIR"
: >"$RESULT"

note(){ echo "$*" | tee -a "$RESULT"; }
cli(){ local r; r=$(vb_cmd "$*" 2>&1); note "  > $* => $r"; }
srv(){ local r; r=$(vb_server_cmd "$*" 2>&1); note "  > $* => $r"; }

set_fml_window() {
  local w="$1" h="$2" cfg="$RUN_DIR/config/fml.toml"
  mkdir -p "$RUN_DIR/config"
  if [ -f "$cfg" ]; then
    sed -i -E "s/^earlyWindowWidth[[:space:]]*=.*/earlyWindowWidth = $w/" "$cfg"
    sed -i -E "s/^earlyWindowHeight[[:space:]]*=.*/earlyWindowHeight = $h/" "$cfg"
    grep -q "^earlyWindowWidth" "$cfg" || printf "earlyWindowWidth = %s\n" "$w" >>"$cfg"
    grep -q "^earlyWindowHeight" "$cfg" || printf "earlyWindowHeight = %s\n" "$h" >>"$cfg"
  else
    printf "earlyWindowWidth = %s\nearlyWindowHeight = %s\n" "$w" "$h" >"$cfg"
  fi
}
set_scale() { # <guiScale 0/2/3> <winW> <winH>：重写 options.txt 与 fml.toml 的窗口尺寸
  local g="$1" w="$2" h="$3"
  mkdir -p "$RUN_DIR"
  [ -f "$OPTS" ] || cp "$HERE/options.txt" "$OPTS"
  sed -i -E "s/^guiScale:.*/guiScale:$g/" "$OPTS"
  grep -q "^guiScale:" "$OPTS" || printf "guiScale:%s\n" "$g" >>"$OPTS"
  sed -i -E "s/^overrideWidth:.*/overrideWidth:$w/; s/^overrideHeight:.*/overrideHeight:$h/" "$OPTS"
  grep -q "^overrideWidth:" "$OPTS" || printf "overrideWidth:%s\n" "$w" >>"$OPTS"
  grep -q "^overrideHeight:" "$OPTS" || printf "overrideHeight:%s\n" "$h" >>"$OPTS"
  sed -i -E "s/^lang:.*/lang:$CLIENT_LANG/" "$OPTS" 2>/dev/null || true
  grep -q "^lang:" "$OPTS" || printf "lang:%s\n" "$CLIENT_LANG" >>"$OPTS"
  set_fml_window "$w" "$h"
  note "  options.txt $(grep -E "^(guiScale|overrideWidth|overrideHeight|lang):" "$OPTS" | tr "\n" " ")"
}
log_text(){
  if iconv -f UTF-8 -t UTF-8 "${VB_RUN_LOG:-build/visual-client.log}" >/dev/null 2>&1; then cat "${VB_RUN_LOG:-build/visual-client.log}"
  else iconv -f GBK -t UTF-8 "${VB_RUN_LOG:-build/visual-client.log}" 2>/dev/null || cat "${VB_RUN_LOG:-build/visual-client.log}"; fi
}
probe525(){ local tag="$1" mark i line clean
  mark=$(log_text | wc -l)
  for i in 1 2 3 4 5; do
    vb_cmd "/worldbox probe296 log" >/dev/null 2>&1 || true
    sleep 2
    line=$(log_text | tail -n "+$((mark + 1))" | grep -aF "[probe296]" || true)
    printf "%s\n" "$line" | grep -aqF "LOG-TIER" && { line="$line"; break; }
  done
  [ -z "$line" ] && { note "  probe $tag 无新读数"; return 1; }
  while IFS= read -r line; do
    [ -z "$line" ] && continue
    note "  probe $tag $(printf "%s" "$line" | sed "s/^.*\[probe296\] //")"
  done <<< "$line"
}
style_lines(){ grep -aF "  probe $1 LOG-STYLE " "$RESULT"; }
tier_of(){ grep -aF "  probe $1 LOG-TIER " "$RESULT" | tail -1; }
field_of(){ local line="$1" key="$2" rest
  rest="${line#*${key}=}"; [ "$rest" = "$line" ] && return 0; printf "%s" "${rest%% *}"; }
dom_box(){ local tag="$1" sel="$2" out
  out=$(python3 "$AUI_PY" borderbox "$sel" 2>/dev/null | head -1)
  if [ -n "$out" ]; then note "  $tag 框 $sel $out"; else note "  $tag 框 $sel 没量到"; fi; }
dom_text(){ local tag="$1" sel="$2" out
  out=$(python3 "$AUI_PY" text "$sel" 2>/dev/null | head -1)
  note "  $tag 文本 $sel ${out:-空}"; }
dom_class(){ local tag="$1" sel="$2" out
  out=$(python3 "$AUI_PY" attrs "$sel" 2>/dev/null | sed -n "s/^class=//p" | head -1)
  note "  $tag class $sel ${out:-没读到}"; }
dom_css(){ local tag="$1" sel="$2" prop="$3" out
  out=$(python3 "$AUI_PY" css "$sel" 2>/dev/null | grep -aoE "${prop}: [^;]+" | head -1)
  note "  $tag 样式 $sel $prop ${out:-没读到}"; }
dom_count(){ local tag="$1" sel="$2" out n
  out=$(python3 "$AUI_PY" textall "$sel" 2>/dev/null)
  n=$(printf "%s" "$out" | grep -c . || true)
  note "  $tag 计数 $sel $n"; }
shot(){ local name="$1"
  if vb_shot "$OUT/$name" >/dev/null 2>&1 && [ -s "$OUT/$name" ]; then
    note "  shot $OUT/$name bytes=$(stat -c%s "$OUT/$name" 2>/dev/null || echo 0)"
  else note "  【失败】shot $name 没生成"; fi; }
crop(){ python3 "$CROP_PY" --in "$OUT/$1" --out "$OUT/$2" --rect "$3,$4,$5,$6" --scale "$7" --filter smooth 2>/dev/null || true; }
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
ensure_events(){ # 要事档下凑齐：要事行≥3、折叠摘要≥1、带实体名的行≥1
  local k tag line shown folded named
  for k in $(seq 1 8); do
    tag="cand$k"
    probe525 "$tag"
    line=$(tier_of "$tag")
    shown=$(field_of "$line" shown); folded=$(field_of "$line" folded)
    named=$(style_lines "$tag" | grep -avF "names=none" | wc -l)
    if [ "${shown:-0}" -ge 3 ] && [ "${folded:-0}" -ge 1 ] && [ "$named" -ge 1 ]; then return 0; fi
    srv "/worldbox sim tick 2"
    srv "/worldbox sim creatures raid 1"
    sleep 2
  done
  return 1
}
wait_box(){ local sel="$1" i out
  for i in $(seq 1 30); do out=$(python3 "$AUI_PY" borderbox "$sel" 2>/dev/null); [ -n "$out" ] && return 0; sleep 1; done
  return 1; }
tap_sel(){ local tag="$1" sel="$2" c cx cy
  c=$(python3 "$AUI_PY" borderbox "$sel" 2>/dev/null | head -1) || { note "  【跳过】$tag 点 $sel：没量到框"; return 1; }
  [ -z "$c" ] && { note "  【跳过】$tag 点 $sel：空框"; return 1; }
  set -- $c; cx="$(( $1 + $3 / 2 ))"; cy="$(( $2 + $4 / 2 ))"
  note "  tap $tag $sel@($cx,$cy) => $(vb_post /api/input/tap "{\"x\":$cx,\"y\":$cy}" 2>&1 | tr -d "\\n")"; }
run_tier(){ # <tag> <guiScale> <winW> <winH>
  local tag="$1" g="$2" w="$3" h="$4"
  note "==== 档位 $tag：guiScale=$g 窗口 ${w}x${h} ===="
  stop_game
  set_scale "$g" "$w" "$h"
  start_client
  enter_world
  if wait_box "#eventlog"; then note "  #eventlog 已在 DOM"; else note "  【失败】$tag #eventlog 没出来"; return 1; fi
  ensure_events || note "  【警告】$tag 候选事件不足"
  sleep 2
  probe525 "$tag-def" || true
  dom_box "$tag-def" "#eventlog"
  dom_class "$tag-def" "#eventlog"
  dom_css "$tag-def" "#log-title-text" "font-size"
  dom_css "$tag-def" "#day-0" "font-size"
  dom_css "$tag-def" ".wb-log-row" "padding"
  dom_css "$tag-def" ".wb-log-row" "border-radius"
  dom_css "$tag-def" ".wb-log-more" "min-height"
  dom_css "$tag-def" ".wb-log-text" "line-height"
  dom_text "$tag-def" "#log-tier"
  shot "$tag-default.png"
  read -r EX EY EW EH <<<"$(python3 "$AUI_PY" borderbox "#eventlog" 2>/dev/null | head -1 || echo 0 0 0 0)"
  crop "$tag-default.png" "$tag-default-closeup.png" "$((EX - 6))" "$((EY - 6))" "$((EW + 12))" "$((EH + 12))" 3
  note "---- $tag：开档位菜单 + 高级浮层 ----"
  tap_sel "$tag-menu" "#log-tier" || true
  sleep 1
  dom_box "$tag-menu" "#log-tier-menu"
  dom_box "$tag-menu" "#tier-item-3"
  dom_text "$tag-menu" "#tier-item-3"
  tap_sel "$tag-menu" "#tier-item-3" || true
  sleep 1
  dom_class "$tag-adv" "#log-adv"
  dom_text "$tag-adv" "#log-adv-restore"
  dom_box "$tag-adv" "#log-adv-restore"
  dom_count "$tag-adv" ".wb-log-adv-chip"
  probe525 "$tag-adv" || true
  shot "$tag-adv.png"
  # Item 552（D3 返工）：像素级验证浮层下半截没被容器 mask 渐隐掉。
  # 上一版踩的坑：.wb-log 上有 mask-image（78% 以下淡到 0 alpha），浮层是它的子元素，
  # DOM 几何全绿（chips shown=18、last=280 都 PASS），但像素上下半截全透明、chips 一个看不见。
  # 办法：在浮层左侧内边距里取两段纯底色竖条（上 20% / 下 88%，都不压字），
  # 底色不该有上下差异；一旦下半截被渐隐，下条会露出背后的游戏画面，两段均值就拉开。
  read -r AX AY AW AH <<<"$(python3 "$AUI_PY" borderbox "#log-adv" 2>/dev/null | head -1 || echo 0 0 0 0)"
  if [ "${AW:-0}" -gt 12 ] 2>/dev/null && [ "${AH:-0}" -gt 20 ] 2>/dev/null; then
    # borderbox 给 GUI 坐标，crop_png --rect 要设备像素：按档位 guiScale 放大。
    SC=${g:-0}
    [ "$SC" -gt 0 ] 2>/dev/null || { case "$w" in 85[0-9]*) SC=2;; *) SC=3;; esac; }
    [ "$SC" -gt 0 ] 2>/dev/null || SC=2
    DX=$((AX * SC)); DY=$((AY * SC)); DW=$((AW * SC)); DH=$((AH * SC)); BW=$((3 * SC)); BH=$((6 * SC))
    PY1=$((DY + DH * 18 / 100)); PY2=$((DY + DH * 84 / 100))
    python3 "$CROP_PY" --in "$OUT/$tag-adv.png" --out "$BUILD_DIR/.px-top-$tag.png" \
      --rect "$((DX + 2 * SC)),$PY1,$BW,$BH" >/dev/null 2>&1 || true
    python3 "$CROP_PY" --in "$OUT/$tag-adv.png" --out "$BUILD_DIR/.px-bot-$tag.png" \
      --rect "$((DX + 2 * SC)),$PY2,$BW,$BH" >/dev/null 2>&1 || true
    PT=$(python3 "$STATS_PY" "$BUILD_DIR/.px-top-$tag.png" 2>/dev/null | grep -aoE "meanRGB=\([0-9.]+,[0-9.]+,[0-9.]+\)" | head -1 | tr -dc "0-9,." | sed -E "s/\.[0-9]+//g")
    PB=$(python3 "$STATS_PY" "$BUILD_DIR/.px-bot-$tag.png" 2>/dev/null | grep -aoE "meanRGB=\([0-9.]+,[0-9.]+,[0-9.]+\)" | head -1 | tr -dc "0-9,." | sed -E "s/\.[0-9]+//g")
    note "  probe $tag-adv LOG-ADV-PIXEL guiScale=$SC box=${AX},${AY},${AW},${AH} top=${PT:-n} bottom=${PB:-n}"
  else
    note "  probe $tag-adv LOG-ADV-PIXEL top=n bottom=n"
  fi
}
note "==== Item 552：事件日志三档缩放布局实拍（2x / 3x / 自动） ===="
run_tier tier-2 2 1536 864
run_tier tier-3 3 1536 864
run_tier tier-auto 0 854 480
note "==== 产物（$OUT） ===="
ls -l "$OUT" | sed "s/^/  /"
note "==== 场景结束 ===="
exit 0
