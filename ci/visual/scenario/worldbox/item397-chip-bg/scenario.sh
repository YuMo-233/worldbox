#!/usr/bin/env bash
# Item 397 云端场景：顶栏 6 枚 chip 的背景（含第 4 城市 / 第 5 军队）。
# 读数写进 build/item397-chip-bg-readings.txt，由 item397-chip-bg/gate.sh 离线判：
#   D 读数：6 枚 chip 的计算 background-color / background-image 全部非空；城市 / 军队 chip 的底色与 day chip 一致（薄荷）
#   P 像素：按读数边框盒裁 chip 内区，底板主色必须是该 chip 自己的底色（不是被后景穿透）
# 固定 guiScale=1（逻辑 854×480）。$1 = 语言（默认 zh_cn，本场景不读文字、命令回执是代码侧串）。
set -uo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

trap 'echo "【场景中断】第 ${LINENO} 行：${BASH_COMMAND}" >&2' ERR
VB_SCENE_LIB_ONLY=1 . "$SCRIPT_DIR/../three-cities.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item397-chip-bg}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/item397-chip-bg}"
BUILD_DIR="${VB_OUT_DIR:-build}"
RESULT="$BUILD_DIR/item397-chip-bg-readings.txt"
READINGS_PY="$SCRIPT_DIR/readings.py"
LOG="${VB_RUN_LOG:-build/visual-client.log}"
READINGS="$RESULT"
mkdir -p "$OUT" "$BUILD_DIR"
: > "$READINGS"

AUI_ERR_LOG="$BUILD_DIR/item397-chip-bg-readings_err.log"
: > "$AUI_ERR_LOG"
note() { printf "%s\n" "$*" | tee -a "$READINGS"; }
step() { echo; echo "== $* =="; }

log_lines() {
  if grep -aq -- "$1" "$LOG" 2>/dev/null; then
    grep -a -- "$1" "$LOG"
  else
    grep -a 'worldbox\|WorldBoxMod' "$LOG" 2>/dev/null | iconv -f GBK -t UTF-8 -c | grep -a -- "$1"
  fi
}
last_line() { log_lines "$1" | tail -1; }

srv() { vb_server_cmd "$1" 2>/dev/null || true; }

note "==== Item 397：顶栏 chip 背景（城市 / 军队） ===="
step "段 A：建世界 / 进沙盘"
VB_HTTP_TIMEOUT=300 vb_post /api/game/create "$(printf '{"name":"%s","seed":"%s","gamemode":"creative","worldType":"normal"}' "$WORLD" "$SEED")" >"$BUILD_DIR/item397-chip-bg-create.json"
sleep 5
srv '/execute as @a run worldbox enter'
sleep 5
wait_in_sandbox 120 || note "【警】没等到沙盘维度，继续（顶栏是屏幕坐标，不依赖机位）"
srv '/gamemode spectator Dev'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'

step "段 B：建王国 + 落一座城（城市 / 军队 chip 有非零读数）"
srv '/worldbox setup start' >/dev/null
srv '/worldbox sim speed 0'
sleep 3
srv '/worldbox sim polity new 造景国' >/dev/null
sleep 1
polity=$(last_line 'sim polity new' | sed -n "s/.*王国[^0-9]*\([0-9][0-9]*\).*/\1/p")
if [ -z "$polity" ]; then
  note "【警】王国号日志解析失败，兜底=2"; polity=2
fi
base_ok=$(log_lines '建城成功' | grep -ac . || true)
ok=0
for pair in "512 512" "384 384" "640 640" "256 256" "768 256" "256 768" "768 768" "512 256" "512 768"; do
  x="${pair% *}"; z="${pair#* }"
  srv "/worldbox sim city found $x $z $polity 20" >/dev/null
  ok=0
  for _ in 1 2 3; do
    now_ok=$(log_lines '建城成功' | grep -ac . || true)
    if [ "${now_ok:-0}" -gt "$base_ok" ]; then ok=1; break; fi
    sleep 1
  done
  if [ "$ok" = 1 ]; then
    base_ok=$((base_ok + 1))
    note "落点 ($x,$z) 人口=20 王国=$polity：成功"; break
  fi
  note "落点 ($x,$z) 被拒（地形/间距），换下一个"
done
[ "$ok" = 1 ] || note "【警】所有落点被拒，仍尝试读数与拍图"
sleep 4

step "段 C：等换肤类（若本分支有 body.wb-era-N）"
AUI_PY="$SCRIPT_DIR/../../../aui_dom.py"
era_seen=0
for _ in 1 2 3 4 5 6 7 8 9 10 11 12; do
  cls=$(python3 "$AUI_PY" attrs "body.wb-era-1,body.wb-era-2,body.wb-era-3,body.wb-era-4" 2>/dev/null | grep '^class=' | head -1)
  if printf '%s' "$cls" | grep -q 'wb-era-'; then era_seen=1; break; fi
  sleep 2
done
note "era_class_seen=$era_seen"

step "段 D：读数（DOM 框 + 计算样式）"
got=0
for _ in 1 2 3 4 5 6 7 8 9 10; do
  python3 "$READINGS_PY" >"$BUILD_DIR/item397-chip-bg-dom.txt" 2>>"$AUI_ERR_LOG" || true
  if grep -q '^chips.count=6$' "$BUILD_DIR/item397-chip-bg-dom.txt" \
     && grep -qE '^city_chip=[1-6]$' "$BUILD_DIR/item397-chip-bg-dom.txt" \
     && grep -qE '^army_chip=[1-6]$' "$BUILD_DIR/item397-chip-bg-dom.txt"; then
    got=1; break
  fi
  sleep 2
done
if [ "$got" = 1 ]; then
  grep -av '^ERROR ' "$BUILD_DIR/item397-chip-bg-dom.txt" >>"$READINGS"
else
  note "【警】读数重试 10 次仍不完整，落盘最后一份原始读数"
  cat "$BUILD_DIR/item397-chip-bg-dom.txt" >>"$READINGS" 2>/dev/null || true
fi

vb_shot "$OUT/chips.png"
note "shot=$(stat -c%s "$OUT/chips.png" 2>/dev/null || echo 0)"
