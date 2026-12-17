#!/usr/bin/env bash
# worldbox × AI 参谋「真开局 + 改城策」云端场景（G490~G494）：
# 真开局开到 RUNNING → 先读一次 1 号城城策（默认扩张）→ 让参谋把 #1 城城策改成征兵（muster）→
# 再读一次（策征兵）→ 截图。判据只认服务端快照里的城策词，不认模型嘴上说改好了。
#
# 为什么另起场景，不复用 ai-declare-confirm.sh：
#   那条场景验「宣战计划卡 + 服务端进备战」，这条场景验「参谋的 set_city_policy 在 RUNNING 里真被
#   执行」。沙盘（phase=IDLE）里 set_city_policy 会被 AiActionService 的 phase 校验拒掉
#   （回「对局不在进行中，参谋不能动手」），所以必须先真开局。Item 181 的完成口径里
#   「说全改征兵城策，城策真变」之前没验过——set_city_policy 成功调用一直是 0。
#
# 读数来源：`/worldbox sim city list`（现有 god 指令，City.describe() 末尾带「策<城策名>」：
#   改前 `… 兵4 墙5 策扩张`，改后 `… 兵4 墙5 策征兵`）。这条指令把每座城的一行同时写进
#   服务端日志（`[worldbox] sim city: …`）和 HTTP 回执，快照读数不依赖模型愿不愿意查。
#
# 计划卡这条路线为什么不展开：PlanConfirm.Stashed 只 permits SendMail / ReplyMail
#   （src/main/java/com/yumo233/worldbox/advisor/PlanConfirm.java:34），城策没有「点执行才生效」
#   的暂存态——set_city_policy 一旦 RUNNING 就立即执行。场景还是把计划卡点击与「已按计划执行」
#   收进来了，模型如果硬要交计划，点了之后照样用快照读数验收；变了才算绿。
#
# 硬规矩：判据脚本 G490~G494 一条不改；场景自己从不调用 `/worldbox city policy` 改城策
#   （改城策只能出自参谋工具），改之前先读改之后再读。
#
# 超时纪律：单步等客户端收尾最多 CHAT_TIMEOUT 秒；整场 45 分钟硬上限，超时自动收尾并写读数。
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"

OUT="${VB_SHOT_DIR:-${VB_OUT_DIR:-build}/ai-city-policy}"
READINGS="${VB_OUT_DIR:-build}/ai-city-policy-readings.txt"
AUI_PY="$HERE/../../aui_dom.py"
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-ai-city-policy}"
CHAT_TIMEOUT=260          # 单步等客户端收尾上限（秒）
SCENE_BUDGET_SECONDS=2700 # 整场 45 分钟（含建世界、开引擎、多轮模型对话）
START_TS=$(date +%s)

mkdir -p "$OUT"
: >"$READINGS"

VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh" "$OUT"

FAIL_COUNT=0
note() { printf '%s\n' "$*" | tee -a "$READINGS"; }
fail() { FAIL_COUNT=$((FAIL_COUNT + 1)); printf '【FAIL】%s\n' "$*" | tee -a "$READINGS" >&2; }

elapsed_left() { echo $((SCENE_BUDGET_SECONDS - ($(date +%s) - START_TS))); }

# ------------------------------------------------------------ 日志（统一 UTF-8）
log_text() {
    if iconv -f UTF-8 -t UTF-8 "$VB_RUN_LOG" >/dev/null 2>&1; then
        cat "$VB_RUN_LOG"
    elif iconv -f GBK -t UTF-8 "$VB_RUN_LOG" 2>/dev/null; then
        :
    else
        cat "$VB_RUN_LOG" 2>/dev/null
    fi
}
wait_log() { # pattern timeout(秒)
    local pat="$1" to="${2:-60}" t=0
    while [ "$t" -lt "$to" ]; do
        log_text 2>/dev/null | grep -aq -- "$pat" && return 0
        sleep 1
        t=$((t + 1))
    done
    return 1
}

# ------------------------------------------------------------ AUI DOM
aui() { python3 "$AUI_PY" "$@"; }
aui_ready() { aui ready >/dev/null 2>&1; }
wait_chat() { # 秒
    local to="${1:-45}" t=0
    while [ "$t" -lt "$to" ]; do
        aui_ready && return 0
        sleep 1
        t=$((t + 1))
    done
    return 1
}
ctl_human() { vb_post /api/control '{"state":"human"}' >/dev/null; sleep 1; }
ctl_ai()    { vb_post /api/control '{"state":"ai"}'    >/dev/null; sleep 1; }
ensure_chat() {
    aui_ready && return 0
    vb_post /api/control '{"state":"ai"}' >/dev/null
    sleep 1
    vb_post /api/input/key '{"key":"V"}' >/dev/null
    if ! wait_chat 45; then
        fail '聊天面板 45 秒没开出来（V 键没唤起 AUI？）'
        return 1
    fi
    return 0
}

# ------------------------------------------------------------ 指令
srv() { local r; r=$(vb_server_cmd "$1"); log_reply "$1" "$r"; }
cli() { local r; r=$(vb_cmd "$1"); log_reply "$1" "$r"; }

# 某座城的 `sim city:` 日志行（城 id 是参数）：改前/改后各读一次就是快照读数。
city_line() { # 城id
    log_text 2>/dev/null | grep -a "sim city: #$1 " | tail -1 | sed 's/^.*sim city: //'
}
city_policy_of() { # 城id  ← 输出城策词（扩张/征兵/守城）
    local line; line=$(city_line "$1")
    printf '%s' "$line" | grep -oE '策[^ ]*' | head -1 | sed 's/^策//'
}
# `sim city list` 的日志行是服务端异步落盘的（跟 diplo 回执一样会晚一拍），
# 所以「发指令 → 读日志」之间要轮询，不能 sleep 1 抢读：抢读会把上一次的行当这次的。
# 用法：city_snapshot 城id [期望城策词] [超时秒]
#   每 1 秒重读一次目标城行，等到「城策 == 期望词」为止；不给期望词就等到行出现。
#   到超时也不猜：返回 1，调用方照样把最后一行写进读数文件（FAIL 由判据记）。
city_snapshot() {
    local id="$1" want="${2:-}" to="${3:-15}" t=0 line
    while [ "$t" -lt "$to" ]; do
        line=$(city_line "$id")
        if [ -n "$line" ]; then
            if [ -z "$want" ] || [ "$(city_policy_of "$id")" = "$want" ]; then
                printf '%s\n' "$line"
                return 0
            fi
        fi
        sleep 1
        t=$((t + 1))
    done
    city_line "$id"
    return 1
}

# ------------------------------------------------------------ 世界读数
sim_tick_text() {
    log_text 2>/dev/null | grep -a '\[worldbox\] sim tick:' | tail -1 | sed 's/^.*sim tick: //'
}
sim_day() {
    local line day
    line=$(log_text 2>/dev/null | grep -a '\[worldbox\] sim info:\|\[worldbox\] sim tick:' | tail -1)
    day=$(printf '%s' "$line" | grep -oE '第[0-9]+天' | tail -1 | tr -dc '0-9')
    echo "${day:-0}"
}
tick_to() { # 目标天
    local target="$1" cur n
    cur=$(sim_day)
    n=$((target - cur))
    if [ "$n" -le 0 ]; then
        note "  [NOTE] 已经第 ${cur} 天，不用再推"
        return 0
    fi
    srv "/worldbox sim tick $n"
}

# ------------------------------------------------------------ 开真引擎
start_engine() {
    cli '/yumoai on'
    if ! wait_log '引擎就绪' 300; then
        fail '引擎 300 秒没就绪（真模型加载慢或起不来）'
        return 1
    fi
    cli '/yumoai status'
    note '  引擎就绪；客户端日志关键行：'
    log_text 2>/dev/null | grep -a '启动引擎\|引擎就绪' | tail -4 | sed 's/^/    /' | tee -a "$READINGS"
    note "  剩余预算 $(elapsed_left)s"
    return 0
}

# ------------------------------------------------------------ 对话
reply_after() {
    aui ai_reply "$1" "${AI_BEFORE:-0}" ${ALL_PROMPTS[@]+"${ALL_PROMPTS[@]}"} || true
}
wait_idle() { # 秒
    local to="${1:-60}" t=0 st
    while [ "$t" -lt "$to" ]; do
        st=$(aui text '#ya-status' 2>/dev/null || true)
        case "$st" in
            *思考*|*生成*|*排队*) sleep 2; t=$((t + 2));;
            *) return 0;;
        esac
    done
    return 0
}
eng_log_path() { echo "${VB_RUN_DIR:-run}/yumoai-ai/logs/llama-server.log"; }
eng_releases() {
    local f n
    f=$(eng_log_path)
    [ -f "$f" ] || { echo 0; return 0; }
    n=$(grep -ac 'release:' "$f" 2>/dev/null || true)
    echo "${n:-0}"
}
wait_engine_free() { # 发这一单之前的 release 计数  timeout(秒)
    local prev="${1:-0}" to="${2:-150}" t=0 cur
    while [ "$t" -lt "$to" ]; do
        cur=$(eng_releases)
        if [ "${cur:-0}" -gt "${prev:-0}" ]; then
            note "  引擎已把上一单跑完（release $prev → $cur，等了 ${t}s）"
            return 0
        fi
        sleep 2
        t=$((t + 2))
    done
    note "  [NOTE] ${to}s 内没等到引擎释放（release 仍是 $prev），直接往下走"
    return 1
}
client_log_path() { echo "${VB_RUN_LOG:-$OUT/client.log}"; }
turn_marker() {
    local f n
    f=$(client_log_path)
    [ -f "$f" ] || { echo 0; return 0; }
    n=$(grep -ac '本轮回复\|网络错误' "$f" 2>/dev/null || true)
    echo "${n:-0}"
}
err_marker() {
    local f n
    f=$(client_log_path)
    [ -f "$f" ] || { echo 0; return 0; }
    n=$(grep -ac '网络错误' "$f" 2>/dev/null || true)
    echo "${n:-0}"
}
reply_len_expected() {
    local f ln n
    f=$(client_log_path)
    [ -f "$f" ] || { echo 0; return 0; }
    ln=$(grep -a '本轮回复\|网络错误' "$f" 2>/dev/null | tail -1)
    case "$ln" in
        *本轮回复*) n=$(printf '%s' "$ln" | sed -nE 's/.*本轮回复[[:space:]]*([0-9]+)[[:space:]]*字.*/\1/p');;
        *) n=0;;
    esac
    echo "${n:-0}"
}
reply_is_zero() {
    local f ln
    f=$(client_log_path)
    [ -f "$f" ] || return 1
    ln=$(grep -a '本轮回复\|网络错误' "$f" 2>/dev/null | tail -1)
    case "$ln" in
        *本轮回复*) case "$ln" in *'本轮回复 0 字'*) return 0;; esac ;;
    esac
    return 1
}
status_text_or_none() {
    local st
    st=$(aui text '#ya-status' 2>/dev/null || true)
    case "$st" in
        ''|*"Enter 继续说"*|*"说完了"*) echo '（本轮无文字回复）';;
        *) echo "$st";;
    esac
}
CHAT_REPLY=""
CHAT_SENT=""
CHAT_TYPED=""
ALL_PROMPTS=()
AI_BEFORE=0
YA_LOG_SEQ=0
CHAT_SECONDS=0
CHAT_ERR=0
turn_bad() {
    [ "${CHAT_ERR:-0}" = 1 ] && return 0
    [ -z "${CHAT_REPLY// /}" ] && return 0
    case "$CHAT_REPLY" in
        *排队超时*|*暂无可用算力*|*网络错误*) return 0;;
        *"提交计划 · 成功"*) return 0;;
    esac
    return 1
}
chat_send() {
    ctl_ai
    ensure_chat || return 1
    wait_idle 60
    AI_BEFORE=$(aui aicount 2>/dev/null || true)
    case "${AI_BEFORE:-}" in ''|*[!0-9]*) AI_BEFORE=999999;; esac
    AI_BEFORE=$(( ${AI_BEFORE:-0} + 0 ))
    local out val
    CHAT_TYPED="$1"
    out=$(aui fill '#ya-input' "$1" 2>/dev/null || true)
    val=$(printf '%s' "$out" | sed -n 's/^filled .* -> //p')
    if [ -n "$val" ]; then CHAT_SENT="$val"; else CHAT_SENT="$1"; fi
    ALL_PROMPTS+=("$CHAT_SENT")
    aui click '#ya-send'
    return 0
}
wait_turn() { # 步骤名 发送前 marker [soft]
    local name="$1" prev="$2" soft="${3:-}" t0 t=0 cur st k
    t0=$(date +%s)
    while [ "$t" -lt "$CHAT_TIMEOUT" ]; do
        if [ "$(elapsed_left)" -le 0 ]; then
            CHAT_SECONDS=$(( $(date +%s) - t0 ))
            fail "整场预算 ${SCENE_BUDGET_SECONDS}s 用尽，第 ${name} 步不等了"
            return 1
        fi
        cur=$(turn_marker)
        if [ "${cur:-0}" -gt "${prev:-0}" ]; then
            local seq=$((YA_LOG_SEQ + 1)) trace="$OUT/reply-trace-$((YA_LOG_SEQ + 1)).txt"
            : >"$trace"
            aui docdump '#ya-log' >>"$trace" 2>&1 || true
            local want
            want=$(reply_len_expected)
            echo "want=$want 零字=$(reply_is_zero && echo yes || echo no)" >>"$trace"
            if reply_is_zero; then
                CHAT_REPLY='（本轮无文字回复）'
            else
                for k in $(seq 1 20); do
                    if [ "${want:-0}" -gt 0 ]; then
                        CHAT_REPLY=$(aui ailast "$want" 2>"$OUT/.aui-err" || true)
                    else
                        CHAT_REPLY=$(reply_after 2>"$OUT/.aui-err" || true)
                    fi
                    if [ -n "${CHAT_REPLY// /}" ] && [ "${CHAT_REPLY}" != "（本轮无文字回复）" ]; then
                        break
                    fi
                    sleep 1
                done
            fi
            if [ -z "${CHAT_REPLY// /}" ]; then
                CHAT_REPLY=$(status_text_or_none)
            fi
            CHAT_SECONDS=$(( $(date +%s) - t0 ))
            YA_LOG_SEQ=$((YA_LOG_SEQ + 1))
            aui text '#ya-log' >"$OUT/ya-log-${YA_LOG_SEQ}.txt" 2>/dev/null || true
            note "    本轮用时 ${CHAT_SECONDS}s；回复：${CHAT_REPLY:0:100}"
            return 0
        fi
        sleep 2
        t=$((t + 2))
        st=$(aui text '#ya-status' 2>/dev/null || true)
    done
    CHAT_SECONDS=$(( $(date +%s) - t0 ))
    [ -z "${CHAT_REPLY// /}" ] && CHAT_REPLY=$(status_text_or_none)
    YA_LOG_SEQ=$((YA_LOG_SEQ + 1 ))
    aui text '#ya-log' >"$OUT/ya-log-${YA_LOG_SEQ}.txt" 2>/dev/null || true
    note "    诊断（超时）：AI 气泡 ${AI_BEFORE}→$(aui aicount 2>/dev/null || echo '?') 条；#ya-log 原文 ya-log-${YA_LOG_SEQ}.txt"
    [ -z "$soft" ] && fail "第 ${name} 步 ${CHAT_TIMEOUT}s 没等到本轮收尾（状态现为：${st:-空}）"
    return 1
}
ask_step() { # 步骤名 文本 [soft]
    local name="$1" text="$2" soft="${3:-}" prev_eng prev_turn prev_err
    prev_eng=$(eng_releases)
    prev_turn=$(turn_marker)
    prev_err=$(err_marker)
    if ! chat_send "$text"; then
        fail "第 ${name} 步：聊天面板没就绪，这一发丢了"
        return 2
    fi
    if wait_turn "$name" "$prev_turn" "$soft"; then
        if [ "$(err_marker)" -gt "${prev_err:-0}" ]; then
            CHAT_ERR=1
            wait_engine_free "$prev_eng" 150 || true
        else
            CHAT_ERR=0
        fi
        return 0
    fi
    wait_engine_free "$prev_eng" 150 || true
    return 1
}
log_reading() { # 步骤名 发送 回复 用时
    local reply="${3//$'\n'/ }"
    printf '%s | %s | %s | %s\n' "$1" "$2" "${reply:0:80}" "$4" | tee -a "$READINGS"
}
plan_present() { visible '#ya-plan'; }
visible() { # 元素真有尺寸（display:none 时 getBoxModel 的宽高是 0）
    local box w h
    box=$(aui box "$1" 2>/dev/null) || return 1
    read -r _ _ w h <<<"$box"
    [ -n "${w:-}" ] && [ "$w" -gt 0 ] && [ "${h:-0}" -gt 0 ]
}
# ------------------------------------------------------------ 动作计数（客户端日志）
count_log() { # 正则
    log_text 2>/dev/null | grep -ac -- "$1" || true
}
tool_ok() { log_text 2>/dev/null | grep -a "工具 $1 结束：成功" | wc -l | tr -d ' '; }
tool_call() { log_text 2>/dev/null | grep -ac '参谋调用工具 '"$1" || true; }
wait_plan_card() { # 步骤名 提交前计数 [超时秒]
    local name="$1" before="${2:-0}" to="${3:-90}" t=0
    while [ "$t" -lt "$to" ]; do
        if plan_present && [ "$(tool_call submit_plan)" -gt "$before" ]; then
            return 0
        fi
        sleep 2
        t=$((t + 2))
    done
    return 1
}

# ------------------------------------------------------------ 主流程
note '=== worldbox × AI 参谋 真开局 + 改城策 云端场景 ==='
note "seed=$SEED 世界=$WORLD 窗口 1280×800 预算 ${SCENE_BUDGET_SECONDS}s"
note "VB_RUN_LOG=$VB_RUN_LOG"
note ''

# 步骤 0：建世界 + 进沙盘（**不**走 setup three，这个场景要开真局）
note '--- 步骤 0：建世界 + 进沙盘 ---'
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
srv '/worldbox ui labels on'
note "  进世界后 sim info：$(log_text 2>/dev/null | grep -a '\[worldbox\] sim info:' | tail -1 | sed 's/^.*sim info: //')"
note ''

# 步骤 1：开真局 → 单人落子 → RUNNING
note '--- 步骤 1：开真局（game rule + game start + 单人落子） ---'
srv '/worldbox game rule wildAiPolities 3'
GAME_START_REPLY="$(srv '/worldbox game start')"
note "  game start 后 game status：$(printf '%s' "$GAME_START_REPLY" | tr '\n' ' ')"
log_text 2>/dev/null | grep -a '\[worldbox\] game status：' | tail -1 | sed 's/^/    日志: /' | tee -a "$READINGS"

PLACE_OK=0
PLACE_COORD=""
for xy in "512 512" "540 512" "484 512" "512 540" "512 484" "544 544" "480 480" "576 512" "448 512" "512 576" "448 448" "576 576"; do
    set -- $xy
    before=$(count_log '投部落成功')
    reply=$(vb_server_cmd "/execute as @a run worldbox game place $1 $2")
    log_reply "/execute as @a run worldbox game place $1 $2" "$reply"
    # 服务端「投部落成功」这条是异步落盘（run23 第一点 512,512 就成功，读早了却报「全被拦」），
    # 所以每个候选落子后最多轮询 12 秒等它出现，等到了才认。
    for _ in 1 2 3 4 5 6 7 8 9 10 11 12; do
        if [ "$(count_log '投部落成功')" -gt "$before" ]; then
            PLACE_OK=1
            PLACE_COORD="$1 $2"
            note "  落子成功：$1 $2"
            note "  落子日志 | $(log_text 2>/dev/null | grep -a '投部落成功' | tail -1)"
            break 2
        fi
        sleep 1
    done
done
note "  落子结果 | ${PLACE_COORD:-全部候选都被拦}（候选 12 个，512 中心起螺旋扩散；HTTP 回执是信封，成功与否看日志行）"
readcmd='/worldbox game status'
out="$(vb_server_cmd "$readcmd")"
log_reply "$readcmd" "$out"
# 判据 A2 要一条能机读的 game status 读数（同 ai-declare-confirm 的键名，别让判据自己从别处猜）
note "  [/worldbox game status] | $(printf '%s' "$out" | tr '\n' ' ')"
if ! wait_log '对局阶段 -> RUNNING' 60; then
    fail '选点后 60 秒还没看到「对局阶段 -> RUNNING」，阶段门没打开，后面的结论都不成立'
fi
note "  对局阶段日志 | $(log_text 2>/dev/null | grep -a '\[worldbox\] 对局阶段 -> ' | tail -1 | sed 's/^.*\] //')"
srv '/worldbox sim tick 1'
sleep 1
TARGET_ID=$(log_text 2>/dev/null | grep -a '\[worldbox\] sim city: #' | grep -a ' 国1 ' | head -1 \
    | sed -n 's/.*sim city: #\([0-9]*\) .*/\1/p')
TARGET_ID=${TARGET_ID:-1}
note "  目标城号 | #${TARGET_ID}（自己王国 #1 名下第一座城；沙盘开局城 id 不保证是 1）"
readcmd='/worldbox sim city list'
srv "$readcmd"
if ! POLICY_BEFORE_LINE=$(city_snapshot "$TARGET_ID" '' 15); then
    fail '改前 sim city list 没读到目标城的行（服务端没落盘或城号对不上）'
fi
POLICY_BEFORE=$(city_policy_of "$TARGET_ID")
note "  城策前读数（第 1 次 sim city list）| ${POLICY_BEFORE_LINE:-（没抠到）}"
note "  城策前 | ${POLICY_BEFORE:-（没抠到）}"
note "  RUNNING 后各城 |"
log_text 2>/dev/null | grep -a '\[worldbox\] sim city: #' | tail -8 | sed 's/^.*sim city: //' | sed 's/^/    /' | tee -a "$READINGS"
if [ "$POLICY_BEFORE" != '扩张' ]; then
    fail "改前 #${TARGET_ID} 的城策不是默认「扩张」（现在 ${POLICY_BEFORE:-没抠到}），默认城策不成立，后面不能算「变了」"
fi
note ''

# 步骤 2：开引擎 + 热身
note '--- 步骤 2：开真引擎 + 热身 ---'
start_engine || true
if ask_step '热身' '热身，一句话就行：你是谁？' soft && ! turn_bad; then
    note "  热身成功（回复：${CHAT_REPLY:0:60}）"
else
    note "  热身没拿到像样的回复（现为：${CHAT_REPLY:0:40}）—— 预期内；服务端已把首单算完，缓存热了"
fi
note ''

# 步骤 3：让参谋把 #1 城城策改成征兵（直接调 set_city_policy；交计划也接受，照样用快照读数验收）
note "--- 步骤 3：参谋改城策（#${TARGET_ID} → 征兵） ---"
SUBMIT_BEFORE=$(tool_call submit_plan)
CONFIRM_BEFORE=$(count_log '计划已确认')
note "  基准：set_city_policy 调用 $(tool_call set_city_policy) 次；「计划已确认」${CONFIRM_BEFORE} 行"
POLICY_PROMPT="现在对局已经 RUNNING，我的 #1 城（城号 ${TARGET_ID}）城策是默认「扩张」，我要全改成征兵。
请调用 set_city_policy 工具：cityIds 填 [${TARGET_ID}]，policy 填 muster（征兵），直接改，不要带条件、不要只写文字。
改完把服务端回执念给我。要是你更想交计划卡，就用 submit_plan 交一份「把 #${TARGET_ID} 城城策改成征兵」，我来点执行。
无论哪条路，最后都用 query_polity 或 query_world 查一次 #${TARGET_ID} 城的城策，把读到的原文发我。"
POLICY_PROMPT_HARD="上一步你没调用 set_city_policy。现在立刻调用 set_city_policy：cityIds 填 [${TARGET_ID}]，policy 填 muster（征兵）。必须调用工具，不要只用文字回答。"

POLICY_DONE=0
PLAN_ROUTE=0
CONFIRM_METHOD='（没交计划卡）'
if [ "$(elapsed_left)" -le 300 ]; then
    note '  [NOTE] 预算不足，跳过改城策这步'
else
    attempt=0
    while [ "$attempt" -lt 3 ]; do
        attempt=$((attempt + 1))
        if [ "$attempt" -eq 1 ]; then TEXT="$POLICY_PROMPT"; else TEXT="$POLICY_PROMPT_HARD"; note "  [RETRY] 第 3 步第 ${attempt} 次：换成点名工具的硬提示"; fi
        if ask_step "3 改城策($attempt)" "$TEXT" || true; then
            log_reading "3 改城策($attempt)" "$TEXT" "$CHAT_REPLY" "$CHAT_SECONDS"
        else
            log_reading "3 改城策($attempt)" "$TEXT" "${CHAT_REPLY:-（没等到本轮收尾）}" "$CHAT_SECONDS"
        fi
        # 计划卡路线：点了执行，服务端按暂存的参数执行（城策没有暂存态，点了也看不出变化，快照读数说了算）
        if wait_plan_card "3 改城策($attempt)" "$SUBMIT_BEFORE" 60; then
            PLAN_ROUTE=1
            note "  计划节点出现 | yes（第 3 步第 ${attempt} 次交计划卡）"
            aui text '#ya-plan-summary' 2>/dev/null | sed 's/^/    摘要: /' | tee -a "$READINGS"
            aui text '#ya-plan-steps' 2>/dev/null | sed 's/^/    步骤: /' | tee -a "$READINGS"
            aui text '#ya-plan-state' 2>/dev/null | sed 's/^/    状态: /' | tee -a "$READINGS"
            aui click '#ya-plan' >/dev/null 2>&1 || true
            t=0
            while [ "$t" -lt 40 ] && ! visible '#ya-detail-exec'; do sleep 1; t=$((t + 1)); done
            if visible '#ya-detail-exec'; then
                vb_shot "$OUT/02-plan-card.png" >/dev/null && note '  已拍 02-plan-card.png' || fail '02 截图失败'
                note "  #ya-detail-exec 位置 | $(aui box '#ya-detail-exec' 2>/dev/null)"
                if aui click '#ya-detail-exec' >/dev/null 2>&1; then
                    CONFIRM_METHOD='DOM.click #ya-detail-exec'
                else
                    note '  [NOTE] DOM.click #ya-detail-exec 报错（元素找不到/会话断了）'
                fi
            else
                note '  计划详情页没弹出来（#ya-detail-exec 不可见），跳过点确认'
                fail '计划详情页没弹出来，没能真点确认'
            fi
            wait_engine_free "$(eng_releases)" 120 || true
        else
            note "  [NOTE] ${attempt} 次没等到新增 submit_plan（直接调 set_city_policy 的路线不算慢）"
            wait_engine_free "$(eng_releases)" 60 || true
        fi
        # 改完之后必须有一条成功回执：直接调工具看工具回执，交计划看「已按计划执行」回执
        if [ "$(tool_ok set_city_policy)" -ge 1 ] || [ "$(count_log '已按计划执行')" -ge 1 ]; then
            POLICY_DONE=1
            break
        fi
        note "  [NOTE] 还没有 set_city_policy 成功回执 / 已按计划执行（工具成功 $(tool_ok set_city_policy) 次，已按计划执行 $(count_log '已按计划执行') 次）"
    done
fi
note "  set_city_policy 调用 | $(tool_call set_city_policy)"
note "  set_city_policy 成功回执 | $(tool_ok set_city_policy)"
note "  set_city_policy 失败回执 | $(count_log '工具 set_city_policy 结束：失败')"
note "  「已按计划执行」回执行数 | $(count_log '已按计划执行')"
note "  计划节点出现 | $([ "$PLAN_ROUTE" = 1 ] && echo yes || echo no)"
note "  点执行方式 | $CONFIRM_METHOD"
note '  参谋调用工具回执原文（set_city_policy / 计划 / query）：'
log_text 2>/dev/null | grep -a '工具 .* 结束：成功\|参谋调用工具\|已按计划执行\|计划已确认' | tail -12 \
    | sed 's/^/    /' | tee -a "$READINGS"
if [ "$POLICY_DONE" != 1 ]; then
    fail '参谋没把 set_city_policy 跑成功（既没有工具成功回执，也没有「已按计划执行」），城策没被改'
    log_text 2>/dev/null | grep -a '参谋调用工具\|工具 .* 结束' | tail -12 | sed 's/^/    /' | tee -a "$READINGS"
fi
note ''

# 步骤 4：改后再读一次快照（这才是「城策真变」的证据，不是模型嘴上说）
vb_shot "$OUT/01-chat-reply.png" >/dev/null && note '  已拍 01-chat-reply.png（改城策这轮问完的对话面板，只存盘不判像素）' || fail '01 截图失败'
note '--- 步骤 4：改后再读快照（sim city list） ---'
srv '/worldbox sim city list'
if ! POLICY_AFTER_LINE=$(city_snapshot "$TARGET_ID" '征兵' 20); then
    note '  [NOTE] 20 秒内城策还没读成「征兵」（服务端没落盘），按最后一行记，判据如实 FAIL'
fi
POLICY_AFTER=$(city_policy_of "$TARGET_ID")
vb_shot "$OUT/03-city-policy.png" >/dev/null && note '  已拍 03-city-policy.png（改后快照，只存盘不判像素）' || note '  [NOTE] 03 截图失败（只记不判，不影响结论）'
note "  城策后读数（第 2 次 sim city list）| ${POLICY_AFTER_LINE:-（没抠到）}"
note "  城策后 | ${POLICY_AFTER:-（没抠到）}"
note "  末态各城 |"
log_text 2>/dev/null | grep -a '\[worldbox\] sim city: #' | tail -8 | sed 's/^.*sim city: //' | sed 's/^/    /' | tee -a "$READINGS"
if [ "$POLICY_AFTER" != '征兵' ]; then
    fail "#${TARGET_ID} 的城策改后不是「征兵」（现在 ${POLICY_AFTER:-没抠到}），参谋嘴上说改好不算数——判据如实记 FAIL"
fi
# 顺手让模型再查一次当对照（读工具不算改状态，失败也不连坐主判据）
if [ "$(elapsed_left)" -gt 120 ] && [ "$(tool_call query_polity)" = 0 ] && [ "$(tool_call query_world)" = 0 ]; then
    if ask_step '对照查询' "用 query_polity 查 #${TARGET_ID} 的城策，把服务端回执原文发我。" soft; then
        log_reading '对照查询' 'query_polity' "$CHAT_REPLY" "$CHAT_SECONDS"
    fi
fi
note ''

# 收尾
note '--- 收尾原始读数 ---'
note "  引擎日志存在：$([ -f "$(eng_log_path)" ] && echo yes || echo no)；model loaded 命中：$(grep -ac 'model loaded\|llama_model_load' "$(eng_log_path)" 2>/dev/null || true)"
note "  stub-model 命中：$(count_log 'stub-model')"
note "  客户端日志「启动引擎」行：$(log_text 2>/dev/null | grep -a '启动引擎' | tail -1)"
note "  成功的工具调用（工具名 × 次数）：$(log_text 2>/dev/null | grep -a '工具 .* 结束：成功' | sed 's/^.*\] 工具 //; s/ 结束：成功.*//' | sort | uniq -c | tr '\n' ' ')"
note "  末态世界读数：$(sim_tick_text)"
note "  目标城号 | #${TARGET_ID}"
if [ -f "$(eng_log_path)" ]; then
    cp "$(eng_log_path)" "$OUT/llama-server.log" 2>/dev/null \
        && note "  引擎日志已拷进产物：$OUT/llama-server.log"
fi
note ''
note '--- 场景自检（判据脚本会复核这些） ---'
note "  失败步骤数 | $FAIL_COUNT"
note "  落子点 | ${PLACE_COORD:-（没有落子成功）}"
note "  城策前读数 | ${POLICY_BEFORE_LINE:-（没有）}"
note "  城策前 | ${POLICY_BEFORE:-（没抠到）}"
note "  城策后读数 | ${POLICY_AFTER_LINE:-（没有）}"
note "  城策后 | ${POLICY_AFTER:-（没抠到）}"
note "  场景结论 | $([ "$FAIL_COUNT" -gt 0 ] && echo "有 $FAIL_COUNT 个步骤 FAIL（结构判据见 gate.txt，gate 会退出 1）" || echo '所有关键步骤都跑完')"
note "=== 场景结束，总用时 $(( $(date +%s) - START_TS ))s ==="
exit 0
