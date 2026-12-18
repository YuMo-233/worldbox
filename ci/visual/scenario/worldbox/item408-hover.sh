#!/usr/bin/env bash
# Item 408 云端场景：顶栏城市 / 军队 chip 与 #ctl-hint 的 hover / 键盘 focus 展开。
# 读数落 ${VB_OUT_DIR:-build}/item408-hover-readings.txt，离线 gate 只读读数与截图文件。
# 固定 guiScale=1（逻辑 854×480）；$1 = 语言（默认 zh_cn）。
set -uo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
trap 'echo "【场景中断】第 ${LINENO} 行：${BASH_COMMAND}" >&2' ERR
VB_SCENE_LIB_ONLY=1 . "$SCRIPT_DIR/three-cities.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item408-hover}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/item408-hover}"
BUILD_DIR="${VB_OUT_DIR:-build}"
READINGS="$BUILD_DIR/item408-hover-readings.txt"
LAST_RECTS="$BUILD_DIR/item408-hover-last-rects.txt"
LOG="${VB_RUN_LOG:-build/visual-client.log}"
mkdir -p "$OUT" "$BUILD_DIR"
: > "$READINGS"
: > "$LAST_RECTS"

note() { printf "%s\n" "$*" | tee -a "$READINGS"; }
step() { echo; echo "== $* =="; }
log_text() {
  if [ ! -f "$LOG" ]; then return 0; fi
  if iconv -f UTF-8 -t UTF-8 "$LOG" >/dev/null 2>&1; then cat "$LOG"
  else iconv -f GBK -t UTF-8 "$LOG" 2>/dev/null || cat "$LOG"; fi
}
block() { # <start-marker> <end-marker> → 日志里最后一整块
  log_text | awk -v s="$1" -v e="$2" '
    index($0, s) { buf = ""; on = 1 }
    on { buf = buf $0 "\n" }
    on && index($0, e) { out = buf; on = 0 }
    END { printf "%s", out }'
}
wait_new() { # <marker> <before-count>
  local marker="$1" before="$2" i now
  for ((i = 0; i < 60; i++)); do
    now=$(log_text | grep -ac -- "$marker" || true)
    if [ "${now:-0}" -gt "$before" ]; then return 0; fi
    sleep 0.25
  done
  return 1
}
log_lines() { log_text | grep -a -- "$1" || true; }
last_line() { log_lines "$1" | tail -1; }
client_cmd() { local out; out=$(vb_cmd "$1" 2>&1 || true); note "  > $1 => $out"; }
probe_state() { # <tag>：抓最新 REVEAL 块 + RECT 块，按 STATE 分段落读数
  local tag="$1" before rc
  before=$(log_text | grep -ac 'REVEAL-END' || true)
  vb_cmd '/worldbox ui reveal' >/dev/null 2>&1 || true
  rc=0; wait_new 'REVEAL-END' "$before" || rc=$?
  before=$(log_text | grep -ac 'RECT-END' || true)
  vb_cmd '/worldbox ui rects' >/dev/null 2>&1 || true
  if ! wait_new 'RECT-END' "$before"; then
    vb_server_cmd '/worldbox ui rects' >/dev/null 2>&1 || true
    wait_new 'RECT-END' "$before" || rc=1
  fi
  note "===== STATE $tag ====="
  if [ "$rc" -eq 0 ]; then
    block 'REVEAL-BEGIN' 'REVEAL-END' | tee -a "$READINGS" >/dev/null
    block 'RECT-BEGIN' 'RECT-END' | tee -a "$READINGS" >/dev/null
    block 'RECT-BEGIN' 'RECT-END' > "$LAST_RECTS"
  else
    note "【警】$tag 的探针块超时（REVEAL 或 RECT 没等到）"
  fi
}
rect_of() { # <#id> → x y w h（读当前 LAST_RECTS）
  local line
  line=$(grep -a 'RECT doc=' "$LAST_RECTS" 2>/dev/null | grep -aF "el=$1 " | tail -1)
  [ -n "$line" ] || return 1
  echo "$line" | sed -n 's/.*x=\([-0-9.]*\) y=\([-0-9.]*\) w=\([-0-9.]*\) h=\([-0-9.]*\).*/\1 \2 \3 \4/p'
}
# 云端 Xvfb 里真鼠标是冻的：走与 412 同一条 /worldbox view ctlhover 探针注入 GUI 坐标。
move_to() { vb_cmd "/worldbox view ctlhover $1 $2" >/dev/null 2>&1 || true; }
move_neutral() { move_to 427 240; }
move_to_element() { # <#id>
  local r cx cy
  r=$(rect_of "$1") || { note "【警】找不到 $1 的 RECT，移不过去"; return 1; }
  cx=$(echo "$r" | awk '{printf "%d", $1 + $3 / 2}')
  cy=$(echo "$r" | awk '{printf "%d", $2 + $4 / 2}')
  move_to "$cx" "$cy"
  note "  move→$1 中心 ($cx,$cy)（rect=$r）"
}
press_key() { vb_post /api/input/key "{\"key\":\"$1\"}" >/dev/null 2>&1 || true; note "  key $1"; }
shot() {
  vb_shot "$OUT/$1" >/dev/null 2>&1 || true
  note "  shot $1 bytes=$(stat -c%s "$OUT/$1" 2>/dev/null || echo 0)"
}

note "==== Item 408：hover / 键盘 focus 展开 ===="
step "段 A：建世界 / 进沙盘 / 开三城对局（guiScale=1）"
vb_wait_client 120 >/dev/null 2>&1 || note "  【警】等客户端超时"
VB_HTTP_TIMEOUT=300 vb_post /api/game/create "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}" >"$BUILD_DIR/item408-hover-create.json" 2>/dev/null || true
sleep 5
vb_server_cmd '/execute as @a run worldbox enter' >/dev/null 2>&1 || true
sleep 5
wait_in_sandbox 120 || note "【警】没等到沙盘维度，继续（顶栏是屏幕坐标，不依赖机位）"
vb_server_cmd '/gamemode spectator Dev' >/dev/null 2>&1 || true
vb_server_cmd '/execute in worldbox:sandbox run gamerule doDaylightCycle false' >/dev/null 2>&1 || true
vb_server_cmd '/execute in worldbox:sandbox run gamerule doWeatherCycle false' >/dev/null 2>&1 || true
vb_server_cmd '/execute in worldbox:sandbox run time set 6000' >/dev/null 2>&1 || true
vb_server_cmd '/execute in worldbox:sandbox run weather clear' >/dev/null 2>&1 || true
vb_server_cmd '/worldbox setup start' >/dev/null 2>&1 || true
vb_server_cmd '/worldbox sim speed 0' >/dev/null 2>&1 || true
sleep 3
vb_server_cmd '/worldbox sim polity new 造景国' >/dev/null 2>&1 || true
sleep 1
polity=$(last_line 'sim polity new' | sed -n "s/.*王国[^0-9]*\([0-9][0-9]*\).*/\1/p")
if [ -z "$polity" ]; then
  note "  【警】王国号日志解析失败，兜底=2"; polity=2
fi
base_ok=$(log_lines '建城成功' | grep -ac . || true)
ok=0
for pair in "512 512" "384 384" "640 640" "256 256" "768 256" "256 768" "768 768" "512 256" "512 768"; do
  x="${pair% *}"; z="${pair#* }"
  vb_server_cmd "/worldbox sim city found $x $z $polity 20" >/dev/null 2>&1 || true
  ok=0
  for _ in 1 2 3; do
    now_ok=$(log_lines '建城成功' | grep -ac . || true)
    if [ "${now_ok:-0}" -gt "$base_ok" ]; then ok=1; break; fi
    sleep 1
  done
  if [ "$ok" = 1 ]; then
    base_ok=$((base_ok + 1))
    note "  落点 ($x,$z) 人口=20 王国=$polity：成功"; break
  fi
  note "  落点 ($x,$z) 被拒（地形/间距），换下一个"
done
[ "$ok" = 1 ] || note "【警】所有落点被拒，仍尝试读数与拍图"
sleep 4

step "段 B：默认收起（指针移到画面中央，三项都应隐藏）"
move_neutral; sleep 1
probe_state collapsed
shot 01-collapsed.png

step "段 C：hover 城市 chip → 标签从左往右抽出"
move_to_element '#chip-cities' || true
sleep 1
probe_state hover-cities
shot 02-hover-cities.png

step "段 D：移开恢复 → 再 hover 军队 chip"
move_neutral; sleep 1
probe_state collapsed-after-cities
move_to_element '#chip-armies' || true
sleep 1
probe_state hover-armies
shot 03-hover-armies.png
move_neutral; sleep 1
probe_state collapsed-after-armies

step "段 E：hover 控制条按钮（412 才露出 #ctl-hint）→ 408 说明文字向右展开"
move_to_element '#ctl-speed-toggle' || true
sleep 1
probe_state hover-hint
shot 04-hover-hint.png
move_neutral; sleep 1
probe_state restored
shot 05-restored.png

step "段 F：键盘 H 轮转焦点（城市 → 军队 → 提示 → 清焦点）"
press_key H; sleep 1; probe_state focus-cities; shot 06-focus-cities.png
press_key H; sleep 1; probe_state focus-armies
press_key H; sleep 1; probe_state focus-hint
press_key H; sleep 1; probe_state focus-none

step "段 G：减少动效回退（motion off 立即终态，再恢复 on）"
client_cmd '/worldbox ui motion off'
sleep 0.3
move_to_element '#chip-cities' || true
sleep 0.3
probe_state motion-off-hover
move_neutral; sleep 0.3
probe_state motion-off-collapsed
client_cmd '/worldbox ui motion on'
sleep 0.3

note "读数落 $READINGS；插图在 $OUT"
