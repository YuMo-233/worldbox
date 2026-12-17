#!/usr/bin/env bash
# Item 373 Phase 2B 云端取证场景：王座顶栏 + 加冕演出（≤3s）+ 胜仗战报。
#
# 取证三件事（判据见 ci/visual/scenario/worldbox/item373-royal-gate.sh → tools/item373_royal_gate.py）：
#   1. 王座顶栏：国号 / 承平年号 / 在位天数 / 兵 / 粮 / 民心（常驻数字恰 3 枚）。
#      DOM 读 #throne-*，真值用 `sim city list` 对国1 的城重算（Σ兵 / Σ粮 / round(均幸福)），两边对齐。
#   2. 加冕演出：落子进 RUNNING 后，极短间隔轮询 #coronation-line → #coronation-seal（国号落印），
#      落印一出现立刻拍 02-coronation.png；日志 [royal] coronation end elapsed= 必须 ≤3000。
#   3. 战报演出：先养兵（征兵策 + 推天）到己方 ≥1.4×目标防御，再 `sim attack`，逐日 `sim tick 1` ×0.6s
#      让客户端快照看到行军中的军队（出征兵力 = 真实跟踪到的行军兵力，不落到兜底值），
#      一出现 [royal] bulletin（胜仗）立刻读 #bulletin-line / #bulletin-numbers 并拍 03-battle-report.png。
#      行军按 /worldbox sim march 32 走（600 格 ≈ 19 天），出征后逐日最多等 45 天。
#
# 坐标准：prep 走 prep-item258-854x480.sh（窗口 854×480 + guiScale 1 → GUI 像素 = 窗口像素）。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item373-royal}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/item373-royal}"
RESULT="${VB_OUT_DIR:-build}/item373-royal-readings.txt"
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
shot() { vb_shot "$1" >/dev/null && note "  图 $1 ($(wc -c <"$1" 2>/dev/null || echo 0) 字节)"; }

# 刷 `sim city list` 到指定文件（取日志尾部这次输出的 n 行）
refresh_cities() {
    # 只取本次 sim city list 新追加的若干行：城数会随 AI 建城/易主变化，不能写死开局那 4 行
    local out="$1" before cur prev
    before=$(count_log '\[worldbox\] sim city: #')
    vb_server_cmd '/worldbox sim city list' >/dev/null
    prev=$before
    for ((i = 0; i < 80; i++)); do
        cur=$(count_log '\[worldbox\] sim city: #')
        if [ "$cur" -gt "$before" ] && [ "$cur" -eq "$prev" ]; then break; fi
        prev=$cur
        sleep 0.25
    done
    log_text | grep -a '\[worldbox\] sim city: #' | tail -n +$((before + 1)) | sed 's/^.*sim city: //' >"$out"
}

OUT_ABS="$(cd "$OUT" && pwd)"
RUN_ABS="$(cd "${VB_OUT_DIR:-build}" && pwd)"

note '=== worldbox Item 373 Phase 2B：王座顶栏 + 加冕演出 + 胜仗战报 ==='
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

# ------------------------------------------------------------ 1 真开局 → 落子 → RUNNING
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
# 落子即进 RUNNING：立刻把模拟速度钉成 0，天数不再自己走，后面用 sim tick 精确推进
srv '/worldbox speed 0'

# ------------------------------------------------------------ 2 加冕演出（≤3s）
note '--- 2 加冕演出 ---'
COR_SEEN=0
cl=''
for _ in $(seq 1 200); do
    cl=$(aui text '#coronation-line' | tr -d '\r\n')
    if [ -n "$cl" ]; then COR_SEEN=1; break; fi
    sleep 0.15
done
data coronation_dom_first_line "$cl"
if [ "$COR_SEEN" = 1 ]; then
    seal=''
    for _ in $(seq 1 80); do
        seal=$(aui text '#coronation-seal' | tr -d '\r\n')
        [ -n "$seal" ] && break
        sleep 0.05
    done
    data coronation_dom_line "$cl"
    data coronation_dom_seal "$seal"
    T0=$(date +%s%3N)
    shot "$OUT/02-coronation.png"
    T1=$(date +%s%3N)
    data coronation_shot_latency_ms "$((T1 - T0))"
    data coronation_png "$OUT/02-coronation.png"
    data coronation_png_bytes "$(wc -c <"$OUT/02-coronation.png" 2>/dev/null | tr -d ' ')"
else
    note '加冕演出的 DOM 文案没轮询到'
fi
wait_log '\[royal\] coronation end' 15 || true
data coronation_start "$(last_log '\[royal\] coronation start day=')"
data coronation_stage2 "$(log_text | grep -a '\[royal\] coronation stage=2 ' | tail -1)"
data coronation_end "$(last_log '\[royal\] coronation end elapsed=')"
sleep 0.3
data coronation_line_after "$(aui text '#coronation-line' | tr -d '\r\n')"

# ------------------------------------------------------------ 3 王座顶栏读数
note '--- 3 王座顶栏 ---'
srv '/worldbox sim tick 1'
sleep 1.8
srv '/worldbox sim info'
sleep 0.4
info=$(last_log '\[worldbox\] sim info:')
data sim_info "$info"
DAY=$(printf '%s' "$info" | sed -n 's/.*模拟 第\([0-9]*\)天.*/\1/p')
NCITIES=$(printf '%s' "$info" | sed -n 's/.*城\([0-9]*\)座.*/\1/p')
NCITIES=${NCITIES:-1}
data server_day "$DAY"
data n_cities "$NCITIES"

THRONE_CITIES="$RUN_ABS/item373-throne-cities.txt"
refresh_cities "$THRONE_CITIES" "$NCITIES"
data throne_cities_file "$THRONE_CITIES"
data throne_cities_count "$(wc -l <"$THRONE_CITIES" | tr -d ' ')"
data self_polity 1
note '  城表（国1 真值来源）：'
grep -a ' 国1 ' "$THRONE_CITIES" | sed 's/^/    /' | tee -a "$RESULT"

sleep 0.5
data dom_title "$(aui text '#throne-title' | tr -d '\r\n')"
data dom_nation "$(aui text '#throne-nation' | tr -d '\r\n')"
data dom_era "$(aui text '#throne-era' | tr -d '\r\n')"
data dom_reign "$(aui text '#throne-reign' | tr -d '\r\n')"
data dom_troops "$(aui text '#throne-troops' | tr -d '\r\n')"
data dom_food "$(aui text '#throne-food' | tr -d '\r\n')"
data dom_mood "$(aui text '#throne-mood' | tr -d '\r\n')"
data throne_num_count "$(aui textall '.wb-throne-num' | grep -c . || true)"
data throne_box "$(aui borderbox '#wb-throne' | tr -d '\r\n')"
data throne_log "$(last_log '\[royal\] throne nation=')"
data throne_src "$(last_log '\[royal\] throne-src')"
shot "$OUT/01-overview.png"
data overview_png "$OUT/01-overview.png"
data overview_png_bytes "$(wc -c <"$OUT/01-overview.png" 2>/dev/null | tr -d ' ')"

# ------------------------------------------------------------ 4 战报演出（胜仗一报）
note '--- 4 战报演出 ---'
srv '/worldbox sim march 32'
CITIES_TMP="$RUN_ABS/item373-battle-cities.txt"
refresh_cities "$CITIES_TMP" "$NCITIES"
eval "$(python3 tools/item373_royal_gate.py --cities "$CITIES_TMP" --self-polity 1)"
MY_CITY=${MY_CITY:-1}
data battle_init "my_city=$MY_CITY own_troops=$MY_CITY_TROOPS troops=$TROOPS best_target=$BEST_TARGET def10=$BEST_TARGET_DEF10 policy=$MY_CITY_POLICY"
# 改成征兵策（驻军 ×1.5），城策只认服务端回执
srv "/worldbox city policy $MY_CITY muster"

BULLETIN_FOUND=0
ATTEMPT=0
BEFORE_B=0
BEFORE_I=0

grab_bulletin() {
    local bl bn box btns t0 t1
    bl=$(aui text '#bulletin-line' | tr -d '\r\n')
    bn=$(aui text '#bulletin-numbers' | tr -d '\r\n')
    box=$(aui borderbox '#wb-bulletin' | tr -d '\r\n')
    btns=$(aui textall '#wb-bulletin button' | grep -c . || true)
    t0=$(date +%s%3N)
    shot "$OUT/03-battle-report.png"
    t1=$(date +%s%3N)
    data dom_bulletin_line "$bl"
    data dom_bulletin_numbers "$bn"
    data bulletin_box "$box"
    data bulletin_btn_count "$btns"
    data battle_shot_latency_ms "$((t1 - t0))"
    data battle_png "$OUT/03-battle-report.png"
    data battle_png_bytes "$(wc -c <"$OUT/03-battle-report.png" 2>/dev/null | tr -d ' ')"
    data bulletin_log "$(last_log '\[royal\] bulletin day=')"
    for _ in $(seq 1 60); do
        [ "$(count_log '\[royal\] bulletin end')" -gt "$BEFORE_I" ] && break
        sleep 0.25
    done
    data bulletin_end "$(last_log '\[royal\] bulletin end elapsed=')"
}

while [ "$ATTEMPT" -lt 4 ] && [ "$BULLETIN_FOUND" -eq 0 ]; do
    ATTEMPT=$((ATTEMPT + 1))
    note "--- 第 $ATTEMPT 次尝试：养兵 → 出兵 ---"
    GROWN=0
    while [ "$GROWN" -lt 90 ]; do
        refresh_cities "$CITIES_TMP" "$NCITIES"
        eval "$(python3 tools/item373_royal_gate.py --cities "$CITIES_TMP" --self-polity 1)"
        ATT=$MY_CITY_TROOPS
        DEF10=$BEST_TARGET_DEF10
        TGT=$BEST_TARGET
        if [ "$ATT" -ge 5 ] && [ $((ATT * 10)) -ge $((DEF10 * 12)) ]; then
            break
        fi
        srv '/worldbox sim tick 5'
        GROWN=$((GROWN + 5))
        sleep 0.25
    done
    data "battle_growth_$ATTEMPT" "grown=$GROWN own=$ATT def10=$DEF10 target=$TGT"
    if [ "$ATT" -lt 5 ]; then
        note "第 $ATTEMPT 次：兵力 $ATT 不到出兵下限 5，再推 10 天"
        srv '/worldbox sim tick 10'
        continue
    fi
    note "第 $ATTEMPT 次出兵：我城 #$MY_CITY 兵=$ATT → 目标城 #$TGT 防御×10=$DEF10（养兵 $GROWN 天）"
    # 等旧战报收完
    for _ in $(seq 1 80); do
        if [ "$(count_log '\[royal\] bulletin end')" -ge "$(count_log '\[royal\] bulletin day=')" ]; then break; fi
        sleep 0.25
    done
    sleep 0.3
    BEFORE_B=$(count_log '\[royal\] bulletin day=')
    BEFORE_I=$(count_log '\[royal\] bulletin end')
    reply=$(vb_server_cmd "/worldbox sim attack $MY_CITY $TGT")
    note "> sim attack $MY_CITY $TGT => $reply"
    data attack_reply "$reply"
    # 行军 600 格 ÷ 32 格/天 ≈ 19 天，留到 45 天再判负
    for mday in $(seq 1 45); do
        srv '/worldbox sim tick 1'
        sleep 0.6
        shown=0
        for _ in $(seq 1 6); do
            if [ "$(count_log '\[royal\] bulletin day=')" -gt "$BEFORE_B" ]; then shown=1; break; fi
            bl=$(aui text '#bulletin-line' | tr -d '\r\n')
            if [ -n "$bl" ]; then shown=1; break; fi
            sleep 0.25
        done
        if [ "$shown" = 1 ]; then
            grab_bulletin
            BULLETIN_FOUND=1
            data battle_march_days "$mday"
            break
        fi
    done
    if [ "$BULLETIN_FOUND" != 1 ]; then
        note "第 $ATTEMPT 次出征 45 天没等到胜仗战报（大概率打输了），推 10 天重新养兵再试"
        srv '/worldbox sim tick 10'
        sleep 0.3
    fi
done
data battle_attempts "$ATTEMPT"
data battle_found "$BULLETIN_FOUND"
if [ "$BULLETIN_FOUND" != 1 ]; then
    fail "$ATTEMPT 次出征都没等到胜仗战报"
fi

note "读数文件：$RESULT"
if [ "$FAIL_COUNT" -eq 0 ]; then note 'scene-result=OK'; else note "scene-result=FAIL($FAIL_COUNT)"; fi
exit 0
