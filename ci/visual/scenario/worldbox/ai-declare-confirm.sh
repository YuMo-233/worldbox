#!/usr/bin/env bash
# worldbox × AI 参谋「真开局 + 计划确认」云端场景：
# 真开局开到 RUNNING → 参谋交一份宣战计划卡 → DOM 真点「执行计划」→ 服务端真的进备战。
#
# 为什么另起一个场景，不复用 ai-advisor.sh：
#   ai-advisor.sh 跑的是沙盘（`/worldbox setup three` 建三座城），沙盘阶段恒为 IDLE，
#   而 `AiActionService.handle` 对 `phase() != GamePhase.RUNNING` 一律拒绝执行动作
#   （回「对局不在进行中（现在是 IDLE），参谋不能动手」）。要验证「参谋的宣战真的被执行了」，
#   必须先把真局开出来。这条场景就是那条链路的端到端证据：
#     /worldbox game start → 单人落子 → 自动 RUNNING → 推声望过宣战门槛 →
#     参谋 send_mail(declare_war) + submit_plan → 计划卡 → 真点执行 → 服务端 TENSION →
#     推到第 N 天真的开战。
#
# 判据只认服务端自己的公告与回执，不认客户端文案（见 ai-declare-confirm-gate.sh）：
#   - 客户端日志 `[worldbox] 对局阶段 -> RUNNING（速度 1×，野生 AI 3 个）`
#   - 客户端日志 `[worldbox] diplo: 📜 A 向 B 宣战，K 天后（第 N 天）开战`，K == 备战天数
#   - 同一条日志再推 K-1 天仍没有 `⚔ … 正式开战`、推到第 N 天出现
#     `[worldbox] diplo: ⚔ 第 N 天，A 与 B 的备战期结束，正式开战`
#     —— TENSION 的剩余天数没有任何命令能 dump（AdvisorContext.stanceText 对 TENSION 只给
#        「关系紧张」），「公告里的 K + 到第 N 天才转 WAR」就是剩余天数 == warPrepDays 的行为性证明。
#   - 客户端日志 `[worldbox] 计划已确认，按暂存的参数发出：<label>`：这条在点确认那一刻就有，
#     早于服务端公告，所以单独拿它不算数，必须配上面的公告 + 开战日。
#
# 不新增任何生产命令读面（G480 只许动 ci/visual 与 docs）：没有 `/worldbox` 命令能读 stance。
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

OUT="${VB_SHOT_DIR:-${VB_OUT_DIR:-build}/ai-declare-confirm}"
READINGS="${VB_OUT_DIR:-build}/ai-declare-confirm-readings.txt"
AUI_PY="$HERE/../../aui_dom.py"
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-ai-declare-confirm}"
CHAT_TIMEOUT=260          # 单步等客户端收尾上限（秒）；真 4B 在 4 vCPU 上 + 宣战这类工具调用
SCENE_BUDGET_SECONDS=2700 # 整场 45 分钟（含建世界、开引擎、推 50 天、两轮模型对话）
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
log_reply() { echo "> $1 => $2"; }
srv() { local r; r=$(vb_server_cmd "$1"); log_reply "$1" "$r"; }
cli() { local r; r=$(vb_cmd "$1"); log_reply "$1" "$r"; }
# 服务端指令 + 回执写进读数：game status / diplo 这些指令的**正文只落 LOGGER**，
# HTTP 只回一个 `{"ok":true,"result":"success (count=1): …"}` 信封（实测 2026-12-10 run 48439170493）。
# 所以第二个参数给日志标记：给了就取日志里最后一条匹配行当读数，否则退回 HTTP 回执。
readcmd() {
    local out mark="${2:-}"
    out="$(vb_server_cmd "$1" 2>&1)"
    log_reply "$1" "$out"
    if [ -n "$mark" ]; then
        out="$(log_text 2>/dev/null | grep -a -- "$mark" | tail -1)"
        [ -n "$out" ] || out="（日志里没有匹配「${mark}」的行，HTTP 只回了信封：$(printf '%s' "$out" | tr '\n' ' ')）"
    fi
    note "  [$1] | $(printf '%s' "$out" | tr '\n' ' ' | sed 's/  */ /g')"
}

# 玩家王国声望：`/worldbox diplo` 的正文只落日志（`[worldbox] diplo：外交办公室：你的国 #1 Dev 兵19 声望52；…`，全角冒号），
# HTTP 回执是信封，抠不到。
# 日志写入比 HTTP 回执晚（实测 2026-12-10 run 48462314358：回执先到，`外交办公室` 行晚约 1 秒才落盘），
# 读一次就定会抠空；这里轮询——每 1 秒看一次，最多 15 秒，等 `外交办公室…声望<数字>` 出现。
# 只认 $1 行之后的内容（默认从头），避免拿到上一次 diplo 的旧行。
renown_read() {
    local since="${1:-0}" line ren tries=0
    while :; do
        line=$(log_text 2>/dev/null | sed -n "$((since + 1)),\$p" | grep -a '外交办公室' | tail -1)
        ren=$(printf '%s' "$line" | grep -oE '声望[0-9]+' | head -1 | tr -dc '0-9')
        if [ -n "$ren" ]; then
            printf '%s' "$ren"
            return
        fi
        tries=$((tries + 1))
        [ "$tries" -ge 15 ] && return
        sleep 1
    done
}

# 发一条 diplo 再读回声望（结果写进全局 RENOWN）：先记日志行数，只认之后新落的行。
diplo_read() {
    local base line
    base=$(log_text 2>/dev/null | wc -l)
    log_reply '/execute as @a run worldbox diplo' "$(vb_server_cmd '/execute as @a run worldbox diplo')"
    RENOWN=$(renown_read "$base")
    line=$(log_text 2>/dev/null | sed -n "$((base + 1)),\$p" | grep -a '外交办公室' | tail -1)
    [ -n "$line" ] && note "  外交办公室日志 | $(printf '%s' "$line" | sed 's/^.*外交办公室/外交办公室/')"
    return 0
}
# 规则里的备战天数（`[worldbox] game rules：… 备战天数：5（3~7，…）`）。
rule_war_prep() {
    log_text 2>/dev/null | grep -a '\[worldbox\] game rules' | tail -1 \
        | grep -oE '备战天数：[0-9]+' | grep -oE '[0-9]+' | head -1
}

# ------------------------------------------------------------ 世界读数
sim_info_text() {
    log_text 2>/dev/null | grep -a '\[worldbox\] sim info:' | tail -1 | sed 's/^.*sim info: //'
}
sim_residents_text() {
    log_text 2>/dev/null | grep -a '\[worldbox\] sim residents:' | tail -1 | sed 's/^.*sim residents: //'
}
sim_cities_text() {
    log_text 2>/dev/null | grep -a '\[worldbox\] sim city:' | tail -8 | sed 's/^.*sim city: //'
}
# `/worldbox sim info` 只在第一次真的落日志（后面几次只回给指令发起者，不进 LOGGER），
# 所以「当前世界读数」一律取最近一条 `sim tick:` 行——那行自带「第D天（城X座，军Y支）」。
sim_tick_text() {
    log_text 2>/dev/null | grep -a '\[worldbox\] sim tick:' | tail -1 | sed 's/^.*sim tick: //'
}
# 当前模拟第几天：取最近一次 `sim info` / `sim tick` 日志里的「第 N 天」。
# `sim tick` 那行原文是 `推进 N 天 → 第M天（城…）`，正则只认带「第」的，不会把「推进 N 天」当成天。
sim_day() {
    local line day
    line=$(log_text 2>/dev/null | grep -a '\[worldbox\] sim info:\|\[worldbox\] sim tick:' | tail -1)
    day=$(printf '%s' "$line" | grep -oE '第[0-9]+天' | tail -1 | tr -dc '0-9')
    echo "${day:-0}"
}
# 把模拟推到第 target 天（暂停时也能推，`/worldbox sim tick` 走 SimHost.advance）。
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
        "⚙"*) return 0;;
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
    YA_LOG_SEQ=$((YA_LOG_SEQ + 1))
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

# 元素真有尺寸（display:none 时 getBoxModel 的宽高是 0）
visible() { # 选择器
    local box w h
    box=$(aui box "$1" 2>/dev/null) || return 1
    read -r _ _ w h <<<"$box"
    [ -n "${w:-}" ] && [ "$w" -gt 0 ] && [ "${h:-0}" -gt 0 ]
}

# ------------------------------------------------------------ 动作计数（客户端日志）
count_log() { # 正则
    log_text 2>/dev/null | grep -ac -- "$1" || true
}
tool_ok() { # 工具名
    log_text 2>/dev/null | grep -a "工具 $1 结束：成功" | wc -l | tr -d ' '
}
tool_call() { # 工具名
    log_text 2>/dev/null | grep -ac '参谋调用工具 '"$1" || true
}

# 等计划卡出现（含 submit_plan 新增计数）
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
note '=== worldbox × AI 参谋 真开局 + 计划确认 云端场景 ==='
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
note "  进世界后 sim info：$(sim_info_text)"
note ''

# 步骤 1：开真局 → 单人落子 → 自动 RUNNING
note '--- 步骤 1：开真局（game rule + game start + 单人落子） ---'
srv '/worldbox game rule wildAiPolities 3'
srv '/worldbox game rule warPrepDays 5'
RULES_REPLY="$(srv '/worldbox game rules')"
note "  game rules 回执：$(printf '%s' "$RULES_REPLY" | tr '\n' ' ')"
WAR_PREP=$(rule_war_prep)
note "  备战天数读数：${WAR_PREP:-（没从日志里抠到）}"
srv '/worldbox game start'
sleep 2
GAME_START_REPLY="$(srv '/worldbox game status')"
note "  game start 后 game status：$(printf '%s' "$GAME_START_REPLY" | tr '\n' ' ')"
log_text 2>/dev/null | grep -a '\[worldbox\] game status：' | tail -1 | sed 's/^/    日志: /' | tee -a "$READINGS"

# 落子：候选点螺旋扩散，逐个试，遇到 `立起来了` 就成功（水/陡坡/太近会被 SetupSites 拦）
# 回执正文同样只在日志里（`[worldbox] 投部落成功：…`），所以用「日志行数有没有涨」判成功。
PLACE_OK=0
PLACE_COORD=""
for xy in "512 512" "540 512" "484 512" "512 540" "512 484" "544 544" "480 480" "576 512" "448 512" "512 576" "448 448" "576 576"; do
    set -- $xy
    before=$(count_log '投部落成功')
    reply=$(vb_server_cmd "/execute as @a run worldbox game place $1 $2")
    log_reply "/execute as @a run worldbox game place $1 $2" "$reply"
    if [ "$(count_log '投部落成功')" -gt "$before" ]; then
        PLACE_OK=1
        PLACE_COORD="$1 $2"
        note "  落子成功：$1 $2"
        note "  落子日志 | $(log_text 2>/dev/null | grep -a '投部落成功' | tail -1)"
        break
    fi
done
note "  落子结果 | ${PLACE_COORD:-全部候选都被拦}（候选 12 个，512 中心起螺旋扩散；HTTP 回执是信封，成功与否看日志行）"
readcmd '/worldbox game status' '\[worldbox\] game status：'
if ! wait_log '对局阶段 -> RUNNING' 60; then
    fail '选点后 60 秒还没看到「对局阶段 -> RUNNING」，阶段门没打开，后面的结论都不成立'
fi
note "  对局阶段日志 | $(log_text 2>/dev/null | grep -a '\[worldbox\] 对局阶段 -> ' | tail -1 | sed 's/^.*\] //')"
# beginRunning 才撒野生 AI 王国，城要 sim 走一天才铺上去：先推 1 天再读
srv '/worldbox sim tick 1'
sleep 1
readcmd '/worldbox game status' '\[worldbox\] game status：'
readcmd '/worldbox sim info' '模拟 第'
note '  RUNNING 后各城 |'
sim_cities_text | sed 's/^/    /' | tee -a "$READINGS"
note ''

# 步骤 2：推声望到宣战门槛（SimRules.WAR_RENOWN_MIN=50，每天 +1，初值 0）
note '--- 步骤 2：推 50 天把声望推到宣战门槛 ---'
srv '/worldbox sim speed 0'
REPLY_TICK50=$(vb_server_cmd '/worldbox sim tick 50')
log_reply '/worldbox sim tick 50' "$REPLY_TICK50"
DECLARE_DAY=$(sim_day)
note "  推 50 天后：$(sim_tick_text)（第 ${DECLARE_DAY} 天）"
note "  sim tick 日志：$(log_text 2>/dev/null | grep -a '\[worldbox\] sim tick:' | tail -1)"
diplo_read
note "  玩家王国声望读数：${RENOWN:-（没抠到）}"
RENOWN=${RENOWN:-0}   # 抠不到就当 0，别让后面的 `-lt` 变成算术错误
attempt=0
while [ "${RENOWN:-0}" -lt 50 ] && [ "$attempt" -lt 4 ]; do
    attempt=$((attempt + 1))
    extra=$(( 20 * attempt ))
    log_reply "/worldbox sim tick $extra" "$(vb_server_cmd "/worldbox sim tick $extra")"
    diplo_read
    RENOWN=${RENOWN:-0}
    note "  第 ${attempt} 次补推 ${extra} 天，声望：${RENOWN}，现为第 $(sim_day) 天"
done
DECLARE_DAY=$(sim_day)
note "  宣战前读数：第 ${DECLARE_DAY} 天，声望 ${RENOWN:-未知}"
if [ "${RENOWN:-0}" -lt 50 ]; then
    fail "声望没到 50（现在 ${RENOWN:-未知}），宣战会被门槛拒掉，后面只能如实记 FAIL"
fi
note ''

# 步骤 3：开引擎 + 热身
note '--- 步骤 3：开真引擎 + 热身 ---'
start_engine || true
warm_engine_step() {
    note '--- 热身：吃掉冷启动（首请求几乎必撞 30s 本地读超时） ---'
    local t0
    t0=$(date +%s)
    if ask_step '热身' '热身，一句话就行：你是谁？' soft && ! turn_bad; then
        note "  热身成功（$(( $(date +%s) - t0 ))s，回复：${CHAT_REPLY:0:60}）"
    else
        note "  热身没拿到像样的回复（$(( $(date +%s) - t0 ))s，现为：${CHAT_REPLY:0:40}）—— 预期内；服务端已把首单算完，缓存热了"
    fi
}
warm_engine_step
note ''

# 步骤 4：让参谋交一份宣战计划卡（send_mail declare_war + submit_plan）
note '--- 步骤 4：参谋宣战 → 计划卡 ---'
SUBMIT_BEFORE=$(tool_call submit_plan)
MAIL_BEFORE=$(count_log '工具 send_mail 结束：成功')
CONFIRM_BEFORE=$(count_log '计划已确认')
note "  基准：submit_plan 调用 ${SUBMIT_BEFORE:-0} 次；send_mail 成功 ${MAIL_BEFORE:-0} 次；「计划已确认」${CONFIRM_BEFORE:-0} 行"

WAR_PROMPT='现在真开局已经进行中（RUNNING），宣战门槛是 50 声望，你现在够格。
目标：向一个外国王国宣战，立威。
请按这两步做，只用工具，不要自己带 confirmed 重发，也不要只写文字：
(1) 调用 send_mail 工具：toPolityId 填一个**外国**王国的 #号（用上下文里「各国：#N 名字」中不是（我）的那一行，别选自己的），kind 填 declare_war，text 填一句不超过 200 字的宣战理由；
(2) 调用 submit_plan 工具交计划：summary 填「向那个国宣战」，steps 填两条。
都做完再回我一句结论。'
WAR_PROMPT_HARD='上一步你没交计划。现在立刻调用 submit_plan 工具：summary 填「向外国宣战」，steps 填两条。
send_mail 也要真的调用：toPolityId 填上下文里「各国：#N」中不是（我）的那个外国，kind 填 declare_war，text 填理由。必须调用工具，不要只用文字回答。'

WAR_STAGED=0
if [ "$(elapsed_left)" -le 200 ]; then
    note '  [NOTE] 预算不足，跳过宣战这步'
else
    attempt=0
    while [ "$attempt" -lt 3 ]; do
        attempt=$((attempt + 1))
        if [ "$attempt" -eq 1 ]; then
            TEXT="$WAR_PROMPT"
        else
            TEXT="$WAR_PROMPT_HARD"
            note "  [RETRY] 第 4 步第 ${attempt} 次：换成点名工具的硬提示"
        fi
        SUBMIT_BEFORE=$(tool_call submit_plan)
        if ask_step "4 宣战($attempt)" "$TEXT" || true; then
            log_reading "4 宣战($attempt)" "$TEXT" "$CHAT_REPLY" "$CHAT_SECONDS"
        else
            log_reading "4 宣战($attempt)" "$TEXT" "${CHAT_REPLY:-（没等到本轮收尾）}" "$CHAT_SECONDS"
        fi
        if wait_plan_card "4 宣战($attempt)" "$SUBMIT_BEFORE" 90; then
            WAR_STAGED=1
            break
        fi
        note "  [NOTE] ${attempt} 次还没等到新增 submit_plan + 计划卡"
        wait_engine_free "$(eng_releases)" 60 || true
    done
    if [ "$WAR_STAGED" = 1 ]; then
        note "  计划节点出现 | yes"
        note "  submit_plan 次数 | ${SUBMIT_BEFORE:-0} → $(tool_call submit_plan)"
        note "  send_mail 成功 | $(tool_ok send_mail)"
        note "  send_mail 失败 | $(count_log '工具 send_mail 结束：失败')"
        aui text '#ya-plan-summary' 2>/dev/null | sed 's/^/    摘要: /' | tee -a "$READINGS"
        aui text '#ya-plan-steps' 2>/dev/null | sed 's/^/    步骤: /' | tee -a "$READINGS"
        aui text '#ya-plan-state' 2>/dev/null | sed 's/^/    状态: /' | tee -a "$READINGS"
        aui text '#ya-plan-risk' 2>/dev/null | sed 's/^/    风险: /' | tee -a "$READINGS"
        vb_shot "$OUT/01-chat-reply.png" >/dev/null && note '  已拍 01-chat-reply.png' || fail '01 截图失败'
    else
        note '  计划节点出现 | no'
        fail '等不到「新增 submit_plan + 计划卡」，宣战这一步没走通'
        log_text 2>/dev/null | grep -a '参谋调用工具\|submit_plan\|参谋交了一份计划\|工具 .* 结束' | tail -10 | sed 's/^/    /' | tee -a "$READINGS"
    fi
fi
note "  点确认前「计划已确认」行数 | $(count_log '计划已确认')"
note ''

# 步骤 5：真点确认（点开计划详情页 → 点「执行计划」）
note '--- 步骤 5：真点计划确认 ---'
confirmed_log() { count_log '计划已确认，按暂存的参数发出'; }
CONFIRM_BEFORE=$(confirmed_log)
CONFIRM_METHOD='（没点成）'
if plan_present; then
    aui click '#ya-plan' >/dev/null 2>&1 || true
    note '  已点 #ya-plan（整张卡是计划详情页的入口）'
    t=0
    while [ "$t" -lt 40 ] && ! visible '#ya-detail-exec'; do sleep 1; t=$((t + 1)); done
    if ! visible '#ya-detail-exec'; then
        note '  [NOTE] 点一次没开详情页，再点一次 #ya-plan'
        aui click '#ya-plan' >/dev/null 2>&1 || true
        t=0
        while [ "$t" -lt 20 ] && ! visible '#ya-detail-exec'; do sleep 1; t=$((t + 1)); done
    fi
    if visible '#ya-detail-exec'; then
        vb_shot "$OUT/02-plan-card.png" >/dev/null && note '  已拍 02-plan-card.png' || fail '02 截图失败'
        # 点之前服务端一条宣战公告都不该有（模型不能自己带 confirmed 绕过去）
        note "  点确认前宣战公告命中 | $(count_log '📜.*宣战')"
        aui text '#ya-detail-status' 2>/dev/null | sed 's/^/    详情状态: /' | tee -a "$READINGS"
        aui text '#ya-detail-summary' 2>/dev/null | sed 's/^/    详情摘要: /' | tee -a "$READINGS"
        note "  #ya-detail-exec 位置 | $(aui box '#ya-detail-exec' 2>/dev/null)"
        if aui click '#ya-detail-exec' >/dev/null 2>&1; then
            CONFIRM_METHOD='DOM.click #ya-detail-exec'
        else
            note '  [NOTE] DOM.click #ya-detail-exec 报错（元素找不到/会话断了）'
        fi
        note "  点确认方式 | $CONFIRM_METHOD"
    else
        note '  点确认方式 | 计划详情页没弹出来（#ya-detail-exec 不可见），跳过点确认'
        fail '计划详情页没弹出来，没能真点确认'
    fi
else
    note '  点确认方式 | 没有计划卡，跳过点确认'
    fail '计划卡都没出现，无法点确认'
fi
note ''

# 步骤 6：等服务端真的进备战
note '--- 步骤 6：等「计划已确认」与服务端宣战公告 ---'
if [ "${WAR_STAGED}" = 1 ]; then
    # 公告是在这一刻排队的，之后每次 sim tick 都会把天数 +1；天数必须以「点确认时」为准，
    # 否则拿刷公告那天去加 K 会整体差一天（判据会误红）。
    CONFIRM_DAY=$(sim_day)
    note "  点确认时天数 | 第 ${CONFIRM_DAY} 天（公告排队的当天，TENSION 起点）"
    TAP_TRIED=0
    t=0
    while [ "$t" -lt 120 ]; do
        if [ "$(confirmed_log)" -gt "${CONFIRM_BEFORE:-0}" ]; then break; fi
        if log_text 2>/dev/null | grep -aq '📜.*宣战'; then break; fi
        # DOM 点击要是没吃到（AUI 的 div 只认自己的命中测试），30 秒后用真鼠标补一次：
        # 只补「执行计划」按钮那一格，不点世界、不换断言。
        if [ "$t" -ge 30 ] && [ "$TAP_TRIED" = 0 ] && visible '#ya-detail-exec'; then
            TAP_TRIED=1
            read -r bx by bw bh <<<"$(aui box '#ya-detail-exec' 2>/dev/null)"
            if [ -n "${bw:-}" ]; then
                cx=$(( bx + bw / 2 )); cy=$(( by + bh / 2 ))
                note "  [FALLBACK] DOM.click 30s 没反应，改真鼠标 tap #ya-detail-exec 中心 ($cx,$cy)：$(vb_post /api/input/tap "{\"x\":$cx,\"y\":$cy}")"
                CONFIRM_METHOD="$CONFIRM_METHOD + tap($cx,$cy)"
            fi
        fi
        sleep 2
        t=$((t + 2))
    done
    note "  点确认后「计划已确认」行数 | $(count_log '计划已确认')（点之前 ${CONFIRM_BEFORE:-0}）"
    note "  其中暂存路径（按暂存的参数发出）| $(confirmed_log)"
    note "  其中兜底路径（没有暂存的动作）| $(count_log '没有暂存的动作')"
    note '  客户端日志「计划已确认」行原文：'
    log_text 2>/dev/null | grep -a '计划已确认' | tail -3 | sed 's/^/    /' | tee -a "$READINGS"
    note "  点确认方式 | $CONFIRM_METHOD"
    note "  「已按计划执行」回执行数 | $(count_log '已按计划执行')"
    if ! log_text 2>/dev/null | grep -aq '📜.*宣战'; then
        if [ "$(confirmed_log)" -le "${CONFIRM_BEFORE:-0}" ]; then
            # 计划没被确认（走了兜底路）：客户端会再发一轮让参谋带 confirmed 重走一遍
            note '  [NOTE] 120s 内既没有宣战公告、也没有「计划已确认」；客户端走了兜底（让参谋带 confirmed 重走一遍），再等一轮模型回复'
            prev_eng=$(eng_releases)
            prev_turn=$(turn_marker)
            if wait_turn '计划确认兜底' "$prev_turn" soft; then
                wait_engine_free "$prev_eng" 120 || true
            fi
            sleep 2
            note "  兜底后「计划已确认」行数 | $(confirmed_log)"
        else
            # 已确认、只是世界 speed 0 不 tick，📜 要等步骤 7 的 sim tick 1 才落日志，不是兜底
            note '  [NOTE] 「计划已确认」已命中、宣战公告还没落日志（世界 speed 0 不 tick，步骤 7 推 1 天时刷出），不再空等模型回复'
        fi
    fi
else
    note "  点确认后「计划已确认」行数 | $(confirmed_log)"
fi

# 步骤 7：服务端状态断言（公告 → 推到开战日）
note '--- 步骤 7：服务端备战断言（公告 K + 推到开战日） ---'
srv '/worldbox sim tick 1'
sleep 1
DECLARE_LINE=$(log_text 2>/dev/null | grep -a '\[worldbox\] diplo: 📜.*宣战' | tail -1 | sed 's/^.*diplo: //')
note "  宣战公告 | ${DECLARE_LINE:-（日志里没有 📜 宣战公告）}"
K=$(printf '%s' "$DECLARE_LINE" | grep -oE '宣战，[0-9]+ 天后' | grep -oE '[0-9]+' | head -1)
N=$(printf '%s' "$DECLARE_LINE" | grep -oE '第 [0-9]+ 天）开战' | grep -oE '[0-9]+' | head -1)
FLUSH_DAY=$(sim_day)
CONFIRM_DAY=${CONFIRM_DAY:-$((FLUSH_DAY - 1))}   # 兜底：公告没刷出来时按「刷公告前一天」算
note "  公告 K（备战天数） | ${K:-未知}；公告 N（开战第几天） | ${N:-未知}；公告当天 | 第 ${CONFIRM_DAY} 天（点确认那天；刷公告时已是第 ${FLUSH_DAY} 天）"
note "  宣战当天校验 | 公告当天 ${CONFIRM_DAY} + 备战 ${K:-?} 天 = 第 $(( CONFIRM_DAY + ${K:-0} )) 天，公告写的是第 ${N:-?} 天"
WAR_PREP_FROM_RULES=$(rule_war_prep)
note "  规则备战天数 | ${WAR_PREP_FROM_RULES:-未知}"

if [ -n "${N:-}" ] && [ -n "${K:-}" ]; then
    # 推到 N-1：不该有「正式开战」
    tick_to $((N - 1))
    sleep 1
    note "  推到第 $(sim_day) 天（开战前一天）：「正式开战」命中 | $(count_log '正式开战')"
    tick_to "$N"
    sleep 1
    note "  推到第 $(sim_day) 天：「正式开战」命中 | $(count_log '正式开战')"
    note "  正式开战公告 | $(log_text 2>/dev/null | grep -a '\[worldbox\] diplo: ⚔' | tail -1 | sed 's/^.*diplo: //')"
    readcmd '/worldbox sim info' '模拟 第'
    readcmd '/execute as @a run worldbox diplo inbox' 'diplo inbox'
    # view 是客户端命令树（ViewCommands），服务端指令口会回 unknown_command
    cli '/worldbox view war'
    note "  [$ cli /worldbox view war] | $(vb_cmd '/worldbox view war' 2>&1 | tr '\n' ' ' | sed 's/  */ /g')"
    vb_shot "$OUT/03-war-start.png" >/dev/null && note '  已拍 03-war-start.png' || note '  [NOTE] 03 截图失败'
else
    note '  [NOTE] 公告没抠出 K/N，跳过开战日行为验证（不编造读数）'
    fail '宣战公告里没抠出备战天数 K 与开战日 N，备战断言没有依据'
fi
note ''

# 收尾原始读数
note '--- 收尾原始读数 ---'
note "  客户端日志「启动引擎」行：$(log_text 2>/dev/null | grep -a '启动引擎' | tail -1)"
note "  引擎日志存在：$([ -f "$(eng_log_path)" ] && echo yes || echo no)；model loaded 命中：$(grep -ac 'model loaded\|llama_model_load' "$(eng_log_path)" 2>/dev/null || true)"
note "  stub-model 命中：$(count_log 'stub-model')"
note "  成功的工具调用（工具名 × 次数）：$(log_text 2>/dev/null | grep -a '工具 .* 结束：成功' | sed 's/^.*\] 工具 //; s/ 结束：成功.*//' | sort | uniq -c | tr '\n' ' ')"
note "  「对局阶段 -> RUNNING」行：$(log_text 2>/dev/null | grep -a '\[worldbox\] 对局阶段 -> ' | tail -1)"
note "  末态世界读数：$(sim_tick_text)"
if [ -f "$(eng_log_path)" ]; then
    cp "$(eng_log_path)" "$OUT/llama-server.log" 2>/dev/null \
        && note "  引擎日志已拷进产物：$OUT/llama-server.log"
fi
note ''
note '--- 场景自检（判据脚本会复核这些） ---'
note "  失败步骤数 | $FAIL_COUNT"
note "  落子点 | ${PLACE_COORD:-（没有落子成功）}"
note "  宣战公告 | ${DECLARE_LINE:-（没有宣战公告）}"
note "  计划卡读数 | $(grep -a '计划节点出现' "$READINGS" | tail -1)"
note "  K | ${K:-未抠出}；N | ${N:-未抠出}"
note "=== 场景结束，总用时 $(( $(date +%s) - START_TS ))s ==="
if [ "$FAIL_COUNT" -gt 0 ]; then
    note "场景结论 | 有 $FAIL_COUNT 个步骤 FAIL（结构判据见 gate.txt，gate 会退出 1）"
else
    note '场景结论 | 所有关键步骤都跑完'
fi
# 场景本身永远退出 0：判据由 gate 脚本做，它挂了会退出 1 让 run 变红。
# 场景里硬失败时上面的 note 已记原因，gate 也会因为读不到证据而 FAIL。
exit 0
