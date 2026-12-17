#!/usr/bin/env bash
# Item 373 Phase 3 云端取证场景：战略图层（战略据点名册）。
#
# 判据（见 ci/visual/scenario/worldbox/item373-strategic-gate.sh → tools/item373_strategic_gate.py）：
#   1. 切到 /worldbox view maplayer strategic 后，客户端日志出现 `[map-layer] mode=strategic points=N`，N ≥ 3；
#   2. 每条 `point=` 行的名字与战略价值都不是空 / 占位；
#   3. 静态：语言表里 worldbox.log.strategic_alert 与 worldbox.hud.maplayer.strategic 都在，MapLayerMode 有 STRATEGIC 档。
#
# 坐标准：prep 走 prep-item258-854x480.sh（窗口 854×480 + guiScale 1 → GUI 像素 = 窗口像素）。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item373-strategic}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/item373-strategic}"
RESULT="${VB_OUT_DIR:-build}/item373-strategic-readings.txt"
AUI_PY="$HERE/../../aui_dom.py"
mkdir -p "$OUT" "${VB_OUT_DIR:-build}"
: >"$RESULT"

VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh" "$OUT"

FAIL_COUNT=0
note() { printf '%s\n' "$*" | tee -a "$RESULT"; }
fail() { FAIL_COUNT=$((FAIL_COUNT + 1)); printf '【FAIL】%s\n' "$*" | tee -a "$RESULT" >&2; }
data() {
    local v="${2:-}"
    v="${v//$'\r'/}"
    v="${v//$'\n'/ }"
    printf 'DATA %s=%s\n' "$1" "$v" | tee -a "$RESULT"
}
log_text() {
    if iconv -f UTF-8 -t UTF-8 "$VB_RUN_LOG" >/dev/null 2>&1; then cat "$VB_RUN_LOG"
    elif iconv -f GBK -t UTF-8 "$VB_RUN_LOG" 2>/dev/null; then :
    else cat "$VB_RUN_LOG" 2>/dev/null; fi
}
count_log() { log_text 2>/dev/null | grep -ac -- "$1" || true; }
last_log() { log_text 2>/dev/null | grep -a -- "$1" | tail -1; }
wait_log() {
    local pat="$1" to="${2:-60}" t=0
    while [ "$t" -lt "$to" ]; do
        log_text 2>/dev/null | grep -aq -- "$pat" && return 0
        sleep 1
        t=$((t + 1))
    done
    return 1
}
aui() { python3 "$AUI_PY" "$@" 2>/dev/null; }
srv() { local r; r=$(vb_server_cmd "$1"); note "> $1 => $r"; }
cli() { local r; r=$(vb_cmd "$1"); note "> $1 => $r"; }
shot() { vb_shot "$1" >/dev/null && note "  图 $1 ($(wc -c <"$1" 2>/dev/null || echo 0) 字节)"; }

note '=== worldbox Item 373 Phase 3：战略据点名册 ==='
note "seed=$SEED world=$WORLD 窗口 854×480 guiScale 1"
note "VB_RUN_LOG=$VB_RUN_LOG"

# ------------------------------------------------------------ 0 建世界 + 进沙盘
note '--- 0 建世界 + 进沙盘 ---'
vb_post /api/game/create "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}" >/dev/null
sleep 3
srv '/execute as @a run worldbox enter'
sleep 5
wait_in_sandbox || true
check_in_sandbox
srv '/gamemode spectator Dev'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'

# ------------------------------------------------------------ 1 真开局 + 落子 → RUNNING
note '--- 1 真开局 + 落子 ---'
srv '/worldbox game rule wildAiPolities 3'
srv '/worldbox game rule aiCanDeclareWarOnPlayer false'
srv '/worldbox game start'
PLACED=0
for xy in "512 512" "540 512" "484 512" "512 540" "512 484" "544 544" "480 480" "576 512" "448 512" "512 576" "448 448" "576 576"; do
    set -- $xy
    before=$(count_log '投部落成功')
    reply=$(vb_server_cmd "/execute as @a run worldbox game place $1 $2")
    note "> game place $1 $2 => $reply"
    for _ in $(seq 1 24); do
        if [ "$(count_log '投部落成功')" -gt "$before" ]; then
            PLACED=1
            data place_coord "$1 $2"
            break 2
        fi
        sleep 0.5
    done
done
if [ "$PLACED" != 1 ]; then
    fail '落子全部候选都被拦，真开局没开成'
    note 'scene-result=FAIL(unplaced)'
    exit 1
fi
data place_log "$(last_log '投部落成功')"
wait_log '对局阶段 -> RUNNING' 20 || true
data phase_running "$(last_log '对局阶段 -> RUNNING')"
# 落子即进 RUNNING：把模拟速度钉成 0，天数不再自己走，后面用 sim tick 精确推进
srv '/worldbox speed 0'

# ------------------------------------------------------------ 2 推天让 AI 建城（战略点靠都城/前线/粮仓）
note '--- 2 推天让 AI 建城 ---'
srv '/worldbox ui hud on'
srv '/worldbox ui panel off'
srv '/worldbox ui labels off'
srv '/worldbox ui territory mode fill'
sleep 3
NCITIES=0
for i in 1 2 3 4 5 6; do
    srv '/worldbox sim tick 10'
    sleep 1.2
    srv '/worldbox sim info'
    sleep 0.5
    info=$(last_log '\[worldbox\] sim info:')
    NCITIES=$(printf '%s' "$info" | sed -n 's/.*城\([0-9]*\)座.*/\1/p')
    NCITIES=${NCITIES:-0}
    data "day_after_tick_$i" "$(printf '%s' "$info" | sed -n 's/.*模拟 第\([0-9]*\)天.*/\1/p') cities=$NCITIES"
    [ "$NCITIES" -ge 3 ] && break
done
data n_cities_final "$NCITIES"
if [ "$NCITIES" -lt 3 ]; then
    fail "推了 60 天城市仍不足 3（$NCITIES），战略点凑不齐"
fi

# ------------------------------------------------------------ 3 切战略档 → 客户端出点名册
note '--- 3 切战略档 → 出点名册 ---'
cli '/worldbox view maplayer strategic'
sleep 4
wait_log '\[map-layer\] mode=strategic points=' 30 || true
POINTS_LINE=$(last_log '\[map-layer\] mode=strategic points=')
data strategic_points_line "$POINTS_LINE"
N=$(printf '%s' "$POINTS_LINE" | sed -n 's/.*points=\([0-9]*\).*/\1/p')
N=${N:-0}
data strategic_points "$N"
note '  客户端逐点读数：'
log_text 2>/dev/null | grep -a '\[map-layer\] point ' | tee -a "$RESULT"
POINT_LINES=$(log_text 2>/dev/null | grep -a '\[map-layer\] point ' | sed 's/^\[map-layer\] point //')
data strategic_point_names "$(printf '%s\n' "$POINT_LINES" | sed -n 's/.*name=\([^ ]*\).*/\1/p' | tr '\n' ',' | sed 's/,$//')"
data strategic_point_count "$(printf '%s\n' "$POINT_LINES" | grep -c . || true)"

# 回执：切档指令自己那行读数
data layer_reply "$(last_log '\[worldbox\] 图层 strategic')"

# ------------------------------------------------------------ 4 截图
note '--- 4 截图 ---'
shot "$OUT/01-strategic.png"
data strategic_png "$OUT/01-strategic.png"
data strategic_png_bytes "$(wc -c <"$OUT/01-strategic.png" 2>/dev/null | tr -d ' ')"

note "读数文件：$RESULT"
if [ "$FAIL_COUNT" -eq 0 ]; then note 'scene-result=OK'; else note "scene-result=FAIL($FAIL_COUNT)"; fi
exit 0
