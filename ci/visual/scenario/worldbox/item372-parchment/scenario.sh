#!/usr/bin/env bash
# Item 372 e5002 云端场景：顶栏羊皮纸纹理 + 四文明阶段皮肤（body 类驱动）。
# 读数写进 build/item372-parchment-readings.txt，由 item372-parchment-gate.sh 离线判：
#   四个阶段：era1 暗暖羊皮纸 / era2 亮暖 / era3 亮黄 / era4 暗冷；纹理 = SVG feTurbulence 噪点。
# 固定 guiScale=1（逻辑 854×480）。$1 = 语言（默认 zh_cn，本场景不读文字、命令回执是代码侧串）。
set -uo pipefail
# three-cities.sh 内部会重赋值 HERE（=worldbox 目录），这里用独立变量，避免库覆盖后路径拼错。
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

# three-cities.sh 当库用：内部连带 source lib.sh（HTTP 客户端 / vb_shot）与 lang.sh，
# 并按 $1 在库内解析语言；同时提供 srv / cli / wait_in_sandbox 等。
trap 'echo "【场景中断】第 ${LINENO} 行：${BASH_COMMAND}" >&2' ERR
VB_SCENE_LIB_ONLY=1 . "$SCRIPT_DIR/../three-cities.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item372-parchment}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/item372-parchment}"
BUILD_DIR="${VB_OUT_DIR:-build}"
RESULT="$BUILD_DIR/item372-parchment-readings.txt"
AUI_PY="$SCRIPT_DIR/../../../aui_dom.py"
LOG="${VB_RUN_LOG:-build/visual-client.log}"
READINGS="$RESULT"
mkdir -p "$OUT" "$BUILD_DIR"
: > "$READINGS"

# aui_dom 调用统一走这里：stderr 落盘，失败不再被 2>/dev/null 吞掉，读数为空时可直接查日志。
AUI_ERR_LOG="$BUILD_DIR/item372-parchment-aui_err.log"
: > "$AUI_ERR_LOG"
aui_py() {
  local label="$1"; shift
  local out rc=0
  out=$(python3 "$AUI_PY" "$@" 2>>"$AUI_ERR_LOG") || rc=$?
  if [ "$rc" -ne 0 ]; then
    printf '[aui_dom:%s] rc=%s 调用: python3 %s %s\n' "$label" "$rc" "$AUI_PY" "$*" | tee -a "$AUI_ERR_LOG" >&2
    tail -5 "$AUI_ERR_LOG" >&2
  fi
  [ -n "$out" ] && printf '%s\n' "$out"
}

note() { printf "%s\n" "$*" | tee -a "$READINGS"; }
reading() { note "$*"; }
step() { echo; echo "== $* =="; }

log_lines() {
  if grep -aq -- "$1" "$LOG" 2>/dev/null; then
    grep -a -- "$1" "$LOG"
  else
    grep -a 'worldbox\|WorldBoxMod' "$LOG" 2>/dev/null | iconv -f GBK -t UTF-8 -c | grep -a -- "$1"
  fi
}
last_line() { log_lines "$1" | tail -1; }

srv_rep() { vb_server_cmd "$1" 2>/dev/null || true; }
srv()    { vb_server_cmd "$1" 2>/dev/null || true; }

# 只有状态页的 body 挂 wb-era-N；panel/selection/eventlog 等文档的 body 是空类。
# 裸 "body" 会命中 Target.list 里第一个活动文档、读错，用阶段类列表把选择器钉死到状态页 body。
ERA_SEL="body.wb-era-1,body.wb-era-2,body.wb-era-3,body.wb-era-4"
body_class() { aui_py body_class attrs "$ERA_SEL" | grep "^class=" | head -1; }
# 从计算样式 cssText 里取一条属性值（color / background-color / --wb-parchment-base 等）。
css_field() { aui_py css_field css "$1" | tr ";{}" "\n\n\n" | sed -n "s/^ *$2 *: *//p" | head -1; }
# 客户端把服务端快照落到 body class 有秒级延迟：轮询等到 wb-era-$1 再返回 0。
wait_era() {
  local want="$1" sec="${2:-40}" waited=0
  while [ "$waited" -lt "$sec" ]; do
    if body_class | grep -q "wb-era-$want"; then return 0; fi
    sleep 2; waited=$((waited+2))
  done
  return 1
}

note "==== Item 372 e5002：顶栏羊皮纸 + 四文明阶段皮肤 ===="
step "段 A：建世界 / 进沙盘"
VB_HTTP_TIMEOUT=300 vb_post /api/game/create "$(printf '{"name":"%s","seed":"%s","gamemode":"creative","worldType":"normal"}' "$WORLD" "$SEED")" >"$BUILD_DIR/item372-parchment-create.json"
sleep 5
srv '/execute as @a run worldbox enter'
sleep 5
wait_in_sandbox 120 || note "【警】没等到沙盘维度，继续（顶栏是屏幕坐标，不依赖机位）"
# 关浮层 / 冻世界：避免状态条文案抖动与 tier 漂移。
srv '/gamemode spectator Dev'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'

# 单阶段：清场 -> 建王国 -> 落一座城 -> 等客户端挂 wb-era-N -> 读数 + 拍图。
era_of() {
  local era="$1" pop="$2" x z polity ok
  srv '/worldbox setup start' >/dev/null
  srv '/worldbox sim speed 0'
  sleep 3
  # 王国号只写进客户端日志，HTTP 回执不含，按日志末行解析；空局后首个新建王国=2。
  srv '/worldbox sim polity new 造景国' >/dev/null
  sleep 1
  polity=$(last_line 'sim polity new' | sed -n "s/.*王国[^0-9]*\([0-9][0-9]*\).*/\1/p")
  if [ -z "$polity" ]; then
    note "【警】王国号日志解析失败，兜底=2"; polity=2
  fi
  # 建城成功文案只写进客户端日志，HTTP 回执不含；按日志「建城成功」行数增量判，
  # 避免把上一阶段/上一轮落点的旧成功行当成新信号。
  base_ok=$(log_lines '建城成功' | grep -ac . || true)
  ok=0
  for pair in "512 512" "384 384" "640 640" "256 256" "768 256" "256 768" "768 768" \
              "512 256" "512 768" "256 512" "768 512" "128 128" "896 128" "128 896" "896 896" \
              "320 320" "704 704" "320 704" "704 320" "448 448"; do
    x="${pair% *}"; z="${pair#* }"
    srv "/worldbox sim city found $x $z $polity $pop" >/dev/null
    ok=0
    for _ in 1 2 3; do
      now_ok=$(log_lines '建城成功' | grep -ac . || true)
      if [ "${now_ok:-0}" -gt "$base_ok" ]; then ok=1; break; fi
      sleep 1
    done
    if [ "$ok" = 1 ]; then
      base_ok=$((base_ok + 1))
      note "era$era 落点 ($x,$z) 人口=$pop 王国=$polity：成功"; break
    fi
    note "era$era 落点 ($x,$z) 被拒（地形/间距），换下一个"
  done
  [ "$ok" = 1 ] || note "【警】era$era 所有落点被拒，仍尝试拍图"
  wait_era "$era" 40 || note "【警】era$era 等到超时，仍拍图"
  sleep 1
  era_class=$(body_class)
  era_base=$(aui_py era_base css "$ERA_SEL" | tr ";{}" "\n\n\n" | sed -n "s/^ *--wb-parchment-base *: *//p" | head -1)
  # 自定义属性未必出现在 cssText，退一步读 .wb-status 的计算背景色（即 --wb-parchment-base 解析值）。
  if [ -z "$era_base" ]; then
    era_base=$(aui_py era_base_fallback css .wb-status | tr ";{}" "\n\n\n" | sed -n "s/^ *background-color *: *//p" | head -1)
  fi
  era_box=$(aui_py era_box borderbox .wb-status)
  # chip 文字/底：纸纹换肤不许弄坏可读性，判据要真色值（场景运行时烤进读数）。
  era_chip_fg=$(css_field .wb-chip color)
  era_chip_bg=$(css_field .wb-chip background-color)
  era_phase_fg=$(css_field "#chip-phase" color)
  era_phase_bg=$(css_field "#chip-phase" background-color)
  era_cd_fg=$(css_field "#chip-countdown" color)
  era_cd_bg=$(css_field "#chip-countdown" background-color)
  note "era$era.polity=$polity"
  note "era$era.city=$x,$z,$pop"
  note "era$era.class=$era_class"
  note "era$era.base=$era_base"
  note "era$era.box=$era_box"
  note "era$era.chip_fg=$era_chip_fg"
  note "era$era.chip_bg=$era_chip_bg"
  note "era$era.phase_fg=$era_phase_fg"
  note "era$era.phase_bg=$era_phase_bg"
  note "era$era.countdown_fg=$era_cd_fg"
  note "era$era.countdown_bg=$era_cd_bg"
  vb_shot "$OUT/era$era.png"
  note "era$era.shot=$(stat -c%s "$OUT/era$era.png" 2>/dev/null)"
}

# ---- 四个阶段：每阶段独立 setup，避免城间距 >=100 冲突 ----
# 人口 -> tier：SimRules.tierForPopulation  <50->1 / >=50->2 / >=200->3 / >=800->4；
# 阶段 = 快照所有城市 tier 的 max（无城市兜底 1）。
step "段 B：四阶段顶栏皮肤"
era_of 1 20     # 人口 20 -> tier1（era1 暗暖）
era_of 2 60     # 人口 60 -> tier2（era2 亮暖）
era_of 3 300    # 人口 300 -> tier3（era3 亮黄）
era_of 4 900    # 人口 900 -> tier4（era4 暗冷）
note "阶段序列：era1 兜底=1 / era2=2 / era3=3 / era4=4（快照 max tier，已挂 wb-era-N 并拍图）"
