#!/usr/bin/env bash
# worldbox × AI 参谋「真引擎」云端场景：真 llama-server + 真 GGUF 模型，跑一轮玩家 ↔ 参谋对话。
#
# 照抄 photo-pin.sh 的骨架（起世界 → 冻结 → 开聊天面板 → AUI 填字发送 → 等回复 → 截图），
# 只把「stub 模型」换成真引擎（prep-real-engine.sh 装的 llama.cpp b12972 + Qwen2.5 GGUF）。
#
# 判据只认结构事实（见 ai-advisor-gate.sh）：
#   - 客户端日志里 `[yumoai-ai] 启动引擎：` 且命令行指向 yumoai-ai/bin/llama-server.exe
#   - 引擎日志 llama-server.log 里 `model loaded` / `llama_model_load`
#   - 客户端日志里 `参谋调用工具 <工具名>` + `工具 <工具名> 结束：成功`（模型真的会调工具）
#   - 第 3 步出现计划节点 #ya-plan（只弹卡，不点执行），服务端没有「计划已确认」
#
# 超时纪律：每步等回复最多 300 秒；整场场景有 25 分钟硬上限（超时自动收尾）。
# 模型若完全不出工具调用，不重试到死：把第几步、模型原话记进 readings 后结束场景。
#
# 关于 yumoai 的 30 秒读超时（这是本场景最坑的一条，改脚本前先看）：
#   YumoAiClient.timeoutSeconds() 对本机节点硬编码 30 秒，而 3B 模型在 4 vCPU 上冷启动预填
#   一段局势上下文就要约 50 秒 —— 第一单必撞「节点排队超时」。超时后客户端撒手，但
#   llama-server 还会把这一单算完（约再 20 秒），这期间发下一条只会继续排队超时。
#   所以：①先发一句热身把冷启动吃掉；②每步超时后等引擎日志出现新的 `slot release:` 再往下走。
set -uo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"

OUT="${VB_SHOT_DIR:-${VB_OUT_DIR:-build}/ai-advisor}"
READINGS="${VB_OUT_DIR:-build}/ai-advisor-readings.txt"
AUI_PY="$HERE/../../aui_dom.py"
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-ai-advisor}"
CHAT_TIMEOUT=75           # 单步等客户端收尾上限（秒）；一单 30s 读超时 + 一次工具轮够用
SCENE_BUDGET_SECONDS=1500 # 整场 25 分钟（含建世界、开引擎）
START_TS=$(date +%s)

mkdir -p "$OUT"
: >"$READINGS"

VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh" "$OUT"

note() { printf '%s\n' "$*" | tee -a "$READINGS"; }
fail() { printf '【FAIL】%s\n' "$*" | tee -a "$READINGS" >&2; }

elapsed_left() { echo $((SCENE_BUDGET_SECONDS - ($(date +%s) - START_TS))); }

# ------------------------------------------------------------ 日志（统一 UTF-8）
# 客户端 stdout 在云端本来就是 UTF-8，本机是 GBK，两种都吃。
log_text() {
    if iconv -f UTF-8 -t UTF-8 "$VB_RUN_LOG" >/dev/null 2>&1; then
        cat "$VB_RUN_LOG"
    else
        iconv -f GBK -t UTF-8 "$VB_RUN_LOG" 2>/dev/null || cat "$VB_RUN_LOG"
    fi
}
wait_log() { # pattern  timeout(秒)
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

# ------------------------------------------------------------ 世界读数（服务端日志里的原文）
sim_info_text() { # 最新一条 [worldbox] sim info:
    log_text 2>/dev/null | grep -a '\[worldbox\] sim info:' | tail -1 | sed 's/^.*sim info: //'
}
sim_residents_text() { # 最新一条 [worldbox] sim residents:（居民总数在这里，query_world 也看它）
    log_text 2>/dev/null | grep -a '\[worldbox\] sim residents:' | tail -1 | sed 's/^.*sim residents: //'
}
sim_cities_text() { # 最新一次 sim city list 的各城一行
    log_text 2>/dev/null | grep -a '\[worldbox\] sim city:' | tail -8 | sed 's/^.*sim city: //'
}

# 宣战目标：挑一个“不是自己的”王国。
# 「自己」= AdvisorClient.resolveSelfPolity（玩家 UUID 对得上的那个）；这里退一步：
# setup three 日志里有 3 条 `王国 #N「名」`，取最后一条（#3）。
enemy_polity() {
    log_text 2>/dev/null | grep -aE 'setup three.*王国 #[0-9]+「' \
        | grep -oE '王国 #[0-9]+「[^」]*」' | tail -1 \
        | sed 's/王国 #[0-9]*「\(.*\)」/\1/'
}

# ------------------------------------------------------------ 进世界
enter_world() {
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
    srv "/worldbox setup three $SEED"
    sleep 3
    # 打一仗 + 推 60 天：有军队、有战争史，参谋读局势才有东西说
    srv '/worldbox sim attack 1 2'
    srv '/worldbox sim tick 60'
    sleep 2
    # 冻结时间：截图两两对照、读数不漂（工单要求 sim speed 0）
    srv '/worldbox sim speed 0'
    srv '/worldbox sim city list'
    srv '/worldbox sim residents'
    srv '/worldbox sim info'
    srv '/execute in worldbox:sandbox run time set 6000'
    srv '/execute in worldbox:sandbox run weather clear'
    srv '/worldbox ui labels on'
    sleep 3
    wait_in_sandbox || true
    check_in_sandbox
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
# 真引擎的第一个请求要现编计算图 + 预填一大段局势上下文，常常超过 yumoai 给本机节点的
# 30 秒读超时（YumoAiClient.timeoutSeconds：LOCAL=30），于是第 1 步会先撞「节点排队超时」。
# 这里先发一句热身把冷启动吃掉：成功会算一轮无害对话，超时也不会进历史（只有成功才写历史），
# 两种情况都把引擎捂热，后面正式三步就能在 30 秒内出首字。
warm_engine() {
    note '--- 热身：吃掉冷启动（首请求几乎必撞 30s 本地读超时） ---'
    local t0
    t0=$(date +%s)
    if ask_step '热身' '热身，一句话就行：你是谁？' soft && ! turn_bad; then
        note "  热身成功（$(( $(date +%s) - t0 ))s，回复：${CHAT_REPLY:0:60}）"
    else
        note "  热身没拿到像样的回复（$(( $(date +%s) - t0 ))s，现为：${CHAT_REPLY:0:40}）—— 预期内；服务端已把首单算完，缓存热了"
    fi
    note "  剩余预算 $(elapsed_left)s"
    return 0
}

# 本轮回复正文的两种取法：
#   ① 气泡：`#ya-log .ya-msg.ya-ai` 的全部命中里，发送前数过有几条，只认后面新冒出来的那几条
#      （AUI 的 getText 只能按 nodeId 取一条，所以要用 aui_dom.py textall 的 DOM.queryAll）。
#   ② 整块文本切尾：拿 `#ya-log` 的 textContent，取最后出现「我方原话」之后的部分。
# ②失败过一整轮（run4 三步全切空，回落到状态栏文案）：fill 走的是 AUI 的 replaceSelection，
# 落进输入框/气泡的字符串未必和脚本传的完全一致（会做长度截断与换行规范化），所以先试 ①。
ai_bubble_count() { aui textall '#ya-log .ya-msg.ya-ai' 2>/dev/null | grep -cv '^[[:space:]]*$' || true; }
ai_bubble_after() { # 从第 N 条起
    aui textall '#ya-log .ya-msg.ya-ai' 2>/dev/null | grep -v '^[[:space:]]*$' | tail -n +"$1" | tail -1
}
reply_after() { # sent
    local sent="$1" full last=""
    if [ "${AI_BEFORE:-0}" -gt 0 ]; then
        last=$(ai_bubble_after "$((AI_BEFORE + 1))")
    else
        last=$(ai_bubble_after 1)
    fi
    if [ -n "${last// /}" ]; then
        printf '%s' "$last"
        return 0
    fi
    full=$(aui text '#ya-log' 2>/dev/null || true)
    printf '%s' "$full" | SENT="$sent" python3 -c '
import os, sys
full = sys.stdin.read()
sent = os.environ.get("SENT", "")
i = full.rfind(sent)
print(full[i + len(sent):].strip() if i >= 0 else '')
' 2>/dev/null
}

# 等上一轮彻底收尾（状态不是思考/生成/排队），最多 180s；避免发送时撞上忙态把消息吞了。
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

# ------------------------------------------------- 引擎"这一单跑完没有"（见文件头那段说明）
# llama-server 每结束一单打一行 `slot release:`，用它的行数当"引擎真的空了"的信号。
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

# 一轮对话"收尾了没有"：客户端每轮结束必打一行「本轮回复 N 字」，失败则打「网络错误」。
# 这是客户端自己给的权威信号 —— 比 DOM 文本长度靠谱（AUI 的文本长度会饱和，
# 实测第一发就没变长，白等满 300 秒）。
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

chat_send() {
    ctl_ai
    ensure_chat || return 1
    wait_idle 60
    AI_BEFORE=$(ai_bubble_count)
    AI_BEFORE=$(( ${AI_BEFORE:-0} + 0 ))
    local out val
    CHAT_TYPED="$1"
    out=$(aui fill '#ya-input' "$1" 2>/dev/null || true)
    # 以输入框回读的值为准：真被改写了，切尾也要按改写后的串切。
    val=$(printf '%s' "$out" | sed -n 's/^filled .* -> //p')
    if [ -n "$val" ]; then CHAT_SENT="$val"; else CHAT_SENT="$1"; fi
    aui click '#ya-send'
    return 0
}

CHAT_REPLY=""
CHAT_SENT=""
CHAT_TYPED=""
AI_BEFORE=0
YA_LOG_SEQ=0
CHAT_SECONDS=0
CHAT_ERR=0

# 这一轮没拿到有用的回复（超时 / 空 / 客户端报错）
turn_bad() {
    [ "${CHAT_ERR:-0}" = 1 ] && return 0
    [ -z "${CHAT_REPLY// /}" ] && return 0
    case "$CHAT_REPLY" in
        *排队超时*|*暂无可用算力*|*网络错误*) return 0;;
        # 只回了「⚙提交计划 · 成功」这种工具行 —— 等于没回答
        *提交计划*) return 0;;
    esac
    return 1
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
            # 客户端已经收尾；再给 DOM 最多 10 秒把这一轮画出来（工具行 / 红框）
            for k in 1 2 3 4 5; do
                sleep 2
                CHAT_REPLY=$(reply_after "$CHAT_SENT")
                [ -n "${CHAT_REPLY// /}" ] && break
            done
            CHAT_SECONDS=$(( $(date +%s) - t0 ))
            if [ -z "${CHAT_REPLY// /}" ]; then
                st=$(aui text '#ya-status' 2>/dev/null || true)
                CHAT_REPLY="$st"
            fi
            # 取证：把这一刻的 #ya-log 原文整块存盘（气泡 / 工具行 / 状态栏都在里面），
            # 回复取不到时不用再猜 DOM 长什么样。
            YA_LOG_SEQ=$((YA_LOG_SEQ + 1))
            aui text '#ya-log' >"$OUT/ya-log-${YA_LOG_SEQ}.txt" 2>/dev/null || true
            note "    诊断：fill 回读 ${#CHAT_SENT} 字（原话 ${#CHAT_TYPED} 字）；AI 气泡 ${AI_BEFORE}→$(ai_bubble_count) 条；回复 ${#CHAT_REPLY} 字；#ya-log 原文 ya-log-${YA_LOG_SEQ}.txt"
            return 0
        fi
        sleep 2
        t=$((t + 2))
    done
    CHAT_SECONDS=$(( $(date +%s) - t0 ))
    st=$(aui text '#ya-status' 2>/dev/null || true)
    CHAT_REPLY=$(reply_after "$CHAT_SENT")
    [ -z "${CHAT_REPLY// /}" ] && CHAT_REPLY="$st"
    YA_LOG_SEQ=$((YA_LOG_SEQ + 1))
    aui text '#ya-log' >"$OUT/ya-log-${YA_LOG_SEQ}.txt" 2>/dev/null || true
    note "    诊断（超时）：AI 气泡 ${AI_BEFORE}→$(ai_bubble_count) 条；#ya-log 原文 ya-log-${YA_LOG_SEQ}.txt"
    [ -z "$soft" ] && fail "第 ${name} 步 ${CHAT_TIMEOUT}s 没等到本轮收尾（状态现为：${st:-空}）"
    return 1
}

# 一步 = 发 + 等客户端收尾；客户端报错就把引擎等空（顺便把缓存捂热），重不重发交给上层。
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

# 计划卡：#ya-plan 有尺寸才算弹出来了（隐藏时 display:none，box 是 0 宽）
plan_present() {
    local box w h
    box=$(aui box '#ya-plan' 2>/dev/null) || return 1
    read -r _ _ w h <<<"$box"
    [ -n "${w:-}" ] && [ "$w" -gt 0 ] && [ "${h:-0}" -gt 0 ]
}

# ------------------------------------------------------------ 主流程
note '=== worldbox × AI 参谋 真引擎云端场景 ==='
note "seed=$SEED 世界=$WORLD 窗口 1280×800 预算 ${SCENE_BUDGET_SECONDS}s"
note "VB_RUN_LOG=$VB_RUN_LOG"
note ''

note '--- 步骤 0：建世界 ---'
enter_world
note "  sim info：$(sim_info_text)"
note "  sim residents：$(sim_residents_text)"
note '  各城：'
sim_cities_text | sed 's/^/    /' | tee -a "$READINGS"
note ''

note '--- 开真引擎（llama-server + GGUF） ---'
start_engine || true
note ''

warm_engine

# 步骤 1：了解局
note '--- 步骤 1：了解局 ---'
INFO_BEFORE="$(sim_info_text)"
RESIDENTS_BEFORE="$(sim_residents_text)"
note "  读数前 sim info：$INFO_BEFORE"
note "  读数前 sim residents：$RESIDENTS_BEFORE"
CITY_COUNT=$(printf '%s' "$INFO_BEFORE" | grep -oE '城[0-9]+座' | head -1 | tr -dc '0-9')
[ -n "$CITY_COUNT" ] || CITY_COUNT=18
note "  世界城数（sim info 抠出来的）：$CITY_COUNT"
# 提示词必须显式禁掉 submit_plan：3B 见到"计划工具"就爱交计划，而 submit_plan 一交本轮就结束
# （客户端打「本轮回复 0 字」），于是这一问一个字的正文都拿不到。
CHAT_SENT='先用 query_world 工具查世界，然后回答：一共有几座城？多少人口？只回这两组数字，别提交计划。'
STEP1_TRIES=0
for attempt in 1 2 3; do
    STEP1_TRIES=$attempt
    if ask_step '1 了解局' "$CHAT_SENT"; then
        turn_bad || break
    fi
    if [ "$attempt" -lt 3 ]; then
        note "  [RETRY] 第 1 步第 ${attempt} 次没拿到回复（现为：${CHAT_REPLY:0:40}），重发"
        sleep 3
    fi
done
note "  第 1 步共发了 ${STEP1_TRIES} 次"
log_reading '1 了解局' "$CHAT_SENT" "$CHAT_REPLY" "$CHAT_SECONDS"
note '  本轮工具调用记录（客户端日志）：'
log_text 2>/dev/null | grep -a '参谋调用工具\|工具 .* 结束' | tail -6 | sed 's/^/    /' | tee -a "$READINGS"
vb_shot "$OUT/01-chat-reply.png" >/dev/null && note '  已拍 01-chat-reply.png' || fail '01 截图失败'
note ''

# 步骤 2：改城策（记录项，不判红）
note '--- 步骤 2：改城策（记录项） ---'
POLICY_BEFORE="$(sim_cities_text)"
note '  改前各城：'
printf '%s\n' "$POLICY_BEFORE" | sed 's/^/    /' | tee -a "$READINGS"
if [ "$(elapsed_left)" -le 180 ]; then
    note '  [NOTE] 预算不足，跳过改城策'
else
    CHAT_SENT="把编号 1 到 ${CITY_COUNT} 的 ${CITY_COUNT} 座城的策略都用 set_city_policy 改成 muster（征兵）。不要提交计划，改完一句话汇报。"
    ask_step '2 改城策' "$CHAT_SENT" || true
    log_reading '2 改城策' "$CHAT_SENT" "$CHAT_REPLY" "$CHAT_SECONDS"
    srv '/worldbox sim city list' >/dev/null
    sleep 1
    POLICY_AFTER="$(sim_cities_text)"
    note '  改后各城：'
    printf '%s\n' "$POLICY_AFTER" | sed 's/^/    /' | tee -a "$READINGS"
    if [ "$POLICY_BEFORE" = "$POLICY_AFTER" ]; then
        note '  [NOTE] 城策列前后完全一致：模型没把城策改过来（或改了又推回去）；记录项不判红'
    else
        note '  [NOTE] 城策列前后有差异（上面两段对比）'
    fi
fi
note ''

# 步骤 3：宣战 → 计划卡（不点执行）
note '--- 步骤 3：宣战 → 计划卡（只弹卡，不点执行） ---'
ENEMY="$(enemy_polity)"
if [ -z "$ENEMY" ]; then
    ENEMY='白鹭王国'
    note "  [NOTE] 日志里没抠出国名，回退到 seed $SEED 派生名「$ENEMY」"
else
    note "  宣战目标（setup three 日志里的王国名）：$ENEMY"
fi
WAR_STAGED=0
if [ "$(elapsed_left)" -le 240 ]; then
    note '  [NOTE] 预算不足，跳过宣战'
else
    # 万一前面几步模型也交过计划，卡片会留在界面上；记个基准，判据只认这一步新增的提交。
    SUBMIT_BEFORE=$(log_text 2>/dev/null | grep -ac '参谋调用工具 submit_plan' || true)
    note "  步骤 3 之前 submit_plan 调用次数：${SUBMIT_BEFORE:-0}"
    CHAT_SENT="向${ENEMY}宣战，请用 submit_plan 交一份计划让我确认；一句话说完就行。"
    ask_step '3 宣战' "$CHAT_SENT" || true
    log_reading '3 宣战' "$CHAT_SENT" "$CHAT_REPLY" "$CHAT_SECONDS"
    t=1
    while [ "$t" -le 60 ]; do
        plan_present && break
        sleep 2
        t=$((t + 2))
    done
    if ! plan_present; then
        if [ "$(elapsed_left)" -gt 180 ]; then
            note '  [RETRY] 第 3 步没弹出计划卡，重发一次'
            ask_step '3 宣战(重)' "$CHAT_SENT" || true
            log_reading '3 宣战(重)' "$CHAT_SENT" "$CHAT_REPLY" "$CHAT_SECONDS"
            t=1
            while [ "$t" -le 60 ]; do
                plan_present && break
                sleep 2
                t=$((t + 2))
            done
        fi
    fi
    if plan_present; then
        WAR_STAGED=1
        note "  计划节点 #ya-plan 已出现（等了 ${t}s）"
        aui box '#ya-plan' 2>/dev/null | sed 's/^/    box(x y w h): /' | tee -a "$READINGS"
        aui text '#ya-plan-summary' 2>/dev/null | sed 's/^/    摘要: /' | tee -a "$READINGS"
        aui text '#ya-plan-steps' 2>/dev/null | sed 's/^/    步骤: /' | tee -a "$READINGS"
        aui text '#ya-plan-state' 2>/dev/null | sed 's/^/    状态: /' | tee -a "$READINGS"
        aui text '#ya-plan-risk' 2>/dev/null | sed 's/^/    风险: /' | tee -a "$READINGS"
    else
        note '  [NOTE] 60s 内计划节点没出现；工具调用/计划相关日志：'
        log_text 2>/dev/null | grep -a '参谋调用工具\|submit_plan\|参谋交了一份计划' | tail -8 \
            | sed 's/^/    /' | tee -a "$READINGS"
    fi
    sleep 2
    vb_shot "$OUT/02-plan-card.png" >/dev/null && note '  已拍 02-plan-card.png' || fail '02 截图失败'
fi
note ''

# 收尾原始读数（判据 A1/A4 用）
note '--- 收尾原始读数 ---'
note "  计划节点出现：$([ "$WAR_STAGED" = 1 ] && echo yes || echo no)"
note "  客户端日志「启动引擎」行：$(log_text 2>/dev/null | grep -a '启动引擎' | tail -1)"
note "  客户端日志「计划已确认」命中：$(log_text 2>/dev/null | grep -ac '计划已确认' || true)"
note "  客户端日志「diplo 回执」命中：$(log_text 2>/dev/null | grep -ac 'diplo 回执' || true)"
note "  stub-model 命中：$(log_text 2>/dev/null | grep -ac 'stub-model' || true)"
SUBMIT_AFTER=$(log_text 2>/dev/null | grep -ac '参谋调用工具 submit_plan' || true)
note "  第 3 步时 submit_plan 调用次数：${SUBMIT_BEFORE:-0} → ${SUBMIT_AFTER:-0}（要新增才说明这一步真交了计划）"
note "  成功的工具调用（工具名 × 次数）：$(log_text 2>/dev/null | grep -a '工具 .* 结束：成功' | sed 's/^.*\] 工具 //; s/ 结束：成功.*//' | sort | uniq -c | tr '\n' ' ')"
ENGINE_LOG="$VB_RUN_DIR/yumoai-ai/logs/llama-server.log"
if [ -f "$ENGINE_LOG" ]; then
    note "  引擎日志存在，$(wc -l <"$ENGINE_LOG") 行；model loaded 命中：$(grep -ac 'model loaded\|llama_model_load' "$ENGINE_LOG" || true)"
    note '  引擎日志末尾 5 行：'
    tail -5 "$ENGINE_LOG" | sed 's/^/    /' | tee -a "$READINGS"
else
    note "  [FAIL] 引擎日志不存在：$ENGINE_LOG"
fi
note ''
# 引擎日志整份拷进产物目录（它在 $VB_RUN_DIR 下，工具层不会上传），排查工具调用/模板问题要看它。
if [ -f "$ENGINE_LOG" ]; then
    cp "$ENGINE_LOG" "$OUT/llama-server.log" 2>/dev/null \
        && note "  引擎日志已拷进产物：$OUT/llama-server.log"
fi
note "=== 场景结束，总用时 $(( $(date +%s) - START_TS ))s ==="