#!/usr/bin/env bash
# worldbox × AI 参谋「真引擎」云端场景：真 llama-server + 真 GGUF 模型，跑一轮玩家 ↔ 参谋对话。
#
# 照抄 context-source.sh 的骨架（起世界 → 冻结 → 开聊天面板 → AUI 填字发送 → 等回复 → 截图），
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

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"

OUT="${VB_SHOT_DIR:-${VB_OUT_DIR:-build}/ai-advisor}"
READINGS="${VB_OUT_DIR:-build}/ai-advisor-readings.txt"
AUI_PY="$HERE/../../aui_dom.py"
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-ai-advisor}"
CHAT_TIMEOUT=110          # 单步等客户端收尾上限（秒）；一次读超时 30s + 工具一轮 + 冷启动热身 85s 都得容得下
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

# 本轮回复正文：一次 aui_dom.py ai_reply 调用里同时试两种取法，并跨全部 active 文档取最全的一份
#   ① 气泡：`#ya-log .ya-msg.ya-ai` 里发送后新冒出来的最后一条（发送前用 aicount 数过）；
#   ② 整块文本切尾：`#ya-log` 的 textContent 里最后出现「我方原话」之后的部分。
# 为什么要跨文档：同一个 chat-screen.html 会开成 viewport 与 overlay 两份文档，
# 旧的 find() 只取 Target.list 里第一个命中的，读到哪份随文档顺序漂——run4/run5 就是
# 轮询时读到没画出来的那份（空）导致回复全空，隔十秒 dump 又读到另一份（有内容）。
reply_after() { # sent（stderr 交给调用方：轮询时要把 aui 的报错记进 trace）
    # 第三个参数起 = 按顺序发过的全部提示词：#ya-log 的 textContent 是纯拼接（不带分隔符），
    # 切完尾还得按「后面的提示词」截断，不然这一轮的回复会把下一轮的原话一起吞进来。
    aui ai_reply "$1" "${AI_BEFORE:-0}" ${ALL_PROMPTS[@]+"${ALL_PROMPTS[@]}"} || true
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
# 客户端每轮收尾打 `本轮回复 N 字`，N 是模型正文的准确字数；#ya-log 的回复永远排在最后，
# 于是「取尾部 N 个字符」= 与分隔符、半截渲染、多文档漂移全都无关的取法。
# 最新一条是「网络错误」或「本轮回复 0 字」（只交工具没正文）时返回 0，退回切尾法。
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
# 客户端最新一行是不是明说「本轮回复 0 字」——这一轮只有工具调用，模型没吐正文。
# 这种轮次没有回复可取：切尾兜底抓到的只会是事件文本或状态栏（run10 抓到事件行、
# run11 抓到「说完了。Enter 继续说。」），读数里直接写明「本轮无文字回复」更干净。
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
# 兜底时唯一还能读到的就是聊天框状态栏；它不是回复正文（「说完了。Enter 继续说。」这种），
# 记进读数只会误导判据，干脆写成和零字一样的话。
status_text_or_none() {
    local st
    st=$(aui text '#ya-status' 2>/dev/null || true)
    case "$st" in
        ''|*"Enter 继续说"*|*"说完了"*) echo '（本轮无文字回复）';;
        *) echo "$st";;
    esac
}

chat_send() {
    ctl_ai
    ensure_chat || return 1
    wait_idle 60
    # 发送前数一遍已有 AI 气泡：发送后新冒出来的才算本轮。
    # 数不出来（DOM 没开 / 读失败）就记成 999999 —— 让 ai_reply 只用「按我方原话切尾」，
    # 免得把上一轮的旧气泡当成本轮回复。
    AI_BEFORE=$(aui aicount 2>/dev/null || true)
    case "${AI_BEFORE:-}" in ''|*[!0-9]*) AI_BEFORE=999999;; esac
    AI_BEFORE=$(( ${AI_BEFORE:-0} + 0 ))
    local out val
    CHAT_TYPED="$1"
    out=$(aui fill '#ya-input' "$1" 2>/dev/null || true)
    # 以输入框回读的值为准：真被改写了，切尾也要按改写后的串切。
    val=$(printf '%s' "$out" | sed -n 's/^filled .* -> //p')
    if [ -n "$val" ]; then CHAT_SENT="$val"; else CHAT_SENT="$1"; fi
    ALL_PROMPTS+=("$CHAT_SENT")
    aui click '#ya-send'
    return 0
}

CHAT_REPLY=""
CHAT_SENT=""
CHAT_TYPED=""
ALL_PROMPTS=()   # 按顺序发过的全部提示词（切回复时当截止符用）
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
        "⚙"*) return 0;;
        *"提交计划 · 成功"*) return 0;;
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
            # 客户端已经收尾；DOM 可能还没重画完，边轮询边取证（哪一次才读到内容、报的什么错）。
            local seq=$((YA_LOG_SEQ + 1)) trace="$OUT/reply-trace-$((YA_LOG_SEQ + 1)).txt"
            : >"$trace"
            aui docdump '#ya-log' >>"$trace" 2>&1 || true
            # 取到非空之后还要「连续两次一样」才认：渲染晚一拍时第一次可能只切到半截
            # （run6 第 1 步第一次只切出「27人」，两秒后才是完整的「18座 1027人」）。
            # 有准确字数（want）时走尾部 N 字：字数对上就认，不管切尾法切出什么。
            local want
            want=$(reply_len_expected)
            echo "want=$want 零字=$(reply_is_zero && echo yes || echo no)" >>"$trace"
            prev_reply=""
            if reply_is_zero; then
                # 客户端明说本轮 0 字 = 只交了工具、没有正文。别切尾兜底（会抓到事件文本/状态栏）。
                CHAT_REPLY='（本轮无文字回复）'
            else
                for k in $(seq 1 20); do
                    if [ "${want:-0}" -gt 0 ]; then
                        CHAT_REPLY=$(aui ailast "$want" 2>"$OUT/.aui-err" || true)
                        printf 'k=%s 尾部N法 回复=%s 字 want=%s err=%s\n' "$k" "${#CHAT_REPLY}" "$want" \
                            "$(head -c 120 "$OUT/.aui-err" 2>/dev/null | tr '\n' ' ')" >>"$trace"
                        if [ "${#CHAT_REPLY}" -ge $((want - 1)) ]; then
                            aui docdump '#ya-log' >>"$trace" 2>&1 || true
                            break
                        fi
                        sleep 2
                        continue
                    fi
                    CHAT_REPLY=$(reply_after "$CHAT_SENT" 2>"$OUT/.aui-err")
                    printf 'k=%s 回复=%s 字 稳定前=%s err=%s\n' "$k" "${#CHAT_REPLY}" \
                        "${#prev_reply}" "$(head -c 120 "$OUT/.aui-err" 2>/dev/null | tr '\n' ' ')" >>"$trace"
                    if [ -n "${CHAT_REPLY// /}" ] && [ "$CHAT_REPLY" = "$prev_reply" ]; then
                        aui docdump '#ya-log' >>"$trace" 2>&1 || true
                        break
                    fi
                    prev_reply="$CHAT_REPLY"
                    sleep 2
                done
            fi
            CHAT_SECONDS=$(( $(date +%s) - t0 ))
            if [ -z "${CHAT_REPLY// /}" ]; then
                CHAT_REPLY=$(status_text_or_none)
                aui docdump '#ya-log' >>"$trace" 2>&1 || true
            fi
            # 取证：把这一刻的 #ya-log 原文整块存盘（气泡 / 工具行 / 状态栏都在里面），
            # 回复取不到时不用再猜 DOM 长什么样。
            YA_LOG_SEQ=$seq
            aui text '#ya-log' >"$OUT/ya-log-${YA_LOG_SEQ}.txt" 2>/dev/null || true
            note "    诊断：fill 回读 ${#CHAT_SENT} 字（原话 ${#CHAT_TYPED} 字）；客户端报的本轮字数 ${want:-0}；AI 气泡 ${AI_BEFORE}→$(aui aicount 2>/dev/null || echo '?') 条；回复 ${#CHAT_REPLY} 字；DOM 取证 ya-log-${YA_LOG_SEQ}.txt / reply-trace-${YA_LOG_SEQ}.txt"
            return 0
        fi
        sleep 2
        t=$((t + 2))
    done
    CHAT_SECONDS=$(( $(date +%s) - t0 ))
    st=$(aui text '#ya-status' 2>/dev/null || true)
    CHAT_REPLY=$(reply_after "$CHAT_SENT" 2>/dev/null)
    [ -z "${CHAT_REPLY// /}" ] && CHAT_REPLY=$(status_text_or_none)
    YA_LOG_SEQ=$((YA_LOG_SEQ + 1))
    aui text '#ya-log' >"$OUT/ya-log-${YA_LOG_SEQ}.txt" 2>/dev/null || true
    note "    诊断（超时）：AI 气泡 ${AI_BEFORE}→$(aui aicount 2>/dev/null || echo '?') 条；#ya-log 原文 ya-log-${YA_LOG_SEQ}.txt"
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
# 提示词为什么这么写（坑都在这，改之前先看）：
#   ① **不许在提示词里写样例数字**：run6「答对 18座 1027人」其实是把样例原样抄了一遍，
#      run7/run8 抄一半就成了「3座 45人」「6座 345人」——样例比问题本身更影响 3B。
#   ② 上下文第 3 行已经是「世界：共 18 座城、1027 人、3 个国；我占 6 座、345 人」（PR #65 加的世界合计），
#      但 run11/run12 的 4B 不认它（见 ④），所以第 1 步改成让模型先用工具取数、再照抄工具给的数字。
#      run10 的 30座 是因为旧提示词让模型「把各国城数加起来」，3B 把世界 18 再加其它两国 5+7——
#      不是取数能力问题，是提示词诱导。
#   ③ 别让模型自己加：说清「照抄、别加减」，否则它会拿世界合计再叠一遍各国行。
#   ④ 点名 query_world(scope=world)：run11/run12 的 4B 不信注入的上下文，一口咬定「没看到世界：那一行、
#      没权限看存档」，三次重发 + 追问全是拒答。世界的数字得从工具里拿 —— query_world 加了 scope=world，
#      回执以「世界总览：」开头，既是数据来源，也是 gate 认「它真调了世界总览」的硬标志。
#   ⑤ 但仍要它「照抄」工具给的数字：说「相加」就又回到 run10 的 30 = 18+7+5。
STEP1_ASKED='现在世界上一共几座城、多少人？先用 query_world 工具查一次（scope 填 world），再把工具给出的数字照抄回来，回「N座M人」。不要自己相加，不要提交计划。'
STEP1_FOLLOWUP='调用 query_world 工具，scope 填 world，查全世界总览。把里面「共 N 座城、M 人」的数字原样回给我，只回「N座M人」，不要相加。'
# 「答对了」的口径：回复里得出现 sim info 的**城数**或 sim residents 的**人口**。
# 只认这两个数（工单 A2 原文）——军/国数字太小（1、3），run7 就是靠「3」假 PASS 的。
OK_NUMS=""
for v in \
    "$(printf '%s' "$INFO_BEFORE" | grep -oE '城[0-9]+座' | head -1 | grep -oE '[0-9]+')" \
    "$(printf '%s' "$RESIDENTS_BEFORE" | grep -oE '居民[0-9]+人' | head -1 | grep -oE '[0-9]+')"; do
    [ -n "$v" ] && OK_NUMS="$OK_NUMS $v"
done
note "  第 1 步的合格数字（城数/人口）：${OK_NUMS:-（空）}"
step1_ok() { # 当前 CHAT_REPLY 里有没有和世界读数一致的城数 / 人口（整段数字相等才算，防 180 命中 18）
    local v tok
    if [ -z "${OK_NUMS// /}" ]; then
        case "$CHAT_REPLY" in *[0-9]*) return 0;; esac
        return 1
    fi
    for tok in $(printf '%s' "$CHAT_REPLY" | grep -oE '[0-9]+' 2>/dev/null); do
        for v in $OK_NUMS; do
            [ "$tok" = "$v" ] && return 0
        done
    done
    return 1
}
STEP1_BEST=""
STEP1_BEST_SEC=0
STEP1_TRIES=0
step1_ask() { # 步骤名 文本（答到读数上的回复优先留作最好的一次）
    CHAT_SENT="$2"
    ask_step "$1" "$2" || return 1
    turn_bad && return 1
    if step1_ok; then STEP1_BEST="$CHAT_REPLY"; STEP1_BEST_SEC=$CHAT_SECONDS; return 0; fi
    [ -z "$STEP1_BEST" ] && { STEP1_BEST="$CHAT_REPLY"; STEP1_BEST_SEC=$CHAT_SECONDS; }
    return 1
}
step1_best_ok() { # 拿最好的一次再去判：答到了就认
    local keep="$CHAT_REPLY"
    CHAT_REPLY="$STEP1_BEST"
    if step1_ok; then CHAT_REPLY="$keep"; return 0; fi
    CHAT_REPLY="$keep"
    return 1
}
for attempt in 1 2 3; do
    STEP1_TRIES=$attempt
    step1_ask '1 了解局' "$STEP1_ASKED" && break
    if [ "$attempt" -lt 3 ]; then
        note "  [RETRY] 第 1 步第 ${attempt} 次没答到世界读数上（现为：${CHAT_REPLY:0:40}），重发"
        sleep 3
    fi
done
if step1_best_ok; then
    note '  第 1 步已答到世界读数上'
elif [ "$(elapsed_left)" -gt 300 ]; then
    note '  [RETRY] 三次都答不到读数上，换最短的追问再试一次（读数行记作 1b 追问）'
    step1_ask '1b 追问' "$STEP1_FOLLOWUP" || true
fi
note "  第 1 步共发了 ${STEP1_TRIES} 次（外加追问的话读数行另有 1b 追问）"
if [ -n "$STEP1_BEST" ]; then CHAT_REPLY="$STEP1_BEST"; CHAT_SECONDS="$STEP1_BEST_SEC"; fi
log_reading '1 了解局' "$STEP1_ASKED" "$CHAT_REPLY" "$CHAT_SECONDS"
note '  本轮工具调用记录（客户端日志）：'
log_text 2>/dev/null | grep -a '参谋调用工具\|工具 .* 结束' | tail -6 | sed 's/^/    /' | tee -a "$READINGS"
# 世界总览的硬标志：query_world 的回执 brief 以「世界总览」开头（只有 scope=world 这条路会产出这段文本）
QW_WORLD_CALLS=$(log_text 2>/dev/null | grep -a '工具 query_world 结束：成功' | grep -ac '世界总览' || true)
note "  第 1 步 query_world(scope=world) 成功调用：${QW_WORLD_CALLS:-0} 次"
echo "1 了解局 query_world(scope=world) 成功调用 ${QW_WORLD_CALLS:-0} 次" >>"$READINGS"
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
    # 点名工具的写法有代价（每多一轮工具往返就多一次 30s 读超时的机会），但 run7 证明
    # 不点名时 3B 会"嘴上说改了"一次工具都不调（A3 直接红），两害相权取点名。
    # 「别交计划」得写上：run8 这句没写，模型改城策时自作主张交了一份计划卡，把第 3 步的卡片弄脏。
    CHAT_SENT="把编号 1 到 ${CITY_COUNT} 这 ${CITY_COUNT} 座城的策略改成征兵。必须调用 set_city_policy 工具（cityIds 填 1 到 ${CITY_COUNT}，policy 填 \"muster\"），别只说改好了，也别交计划。"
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
    # 3B 有时只用文字"汇报"而不真调工具（run5、run7 都是）：重试时把工具名和参数形状直接写进提示词。
    CHAT_SENT_HARD="现在调用 submit_plan 工具：summary 填「向${ENEMY}宣战」，steps 填三条。必须真的调用工具，别只用文字回答。"
    # 光有卡片不算数：run8 第 2 步模型就自作主张交了一份"改城策"的计划卡，第 3 步只回了一句话，
    # 卡片是上一步的残影 —— 判据记账，这里也必须等**新增**的 submit_plan 才算本步成功。
    submit_now() { log_text 2>/dev/null | grep -ac '参谋调用工具 submit_plan' || true; }
    attempt=0
    t=0
    while [ "$attempt" -lt 3 ]; do
        attempt=$((attempt + 1))
        if [ "$attempt" -eq 1 ]; then
            ask_step '3 宣战' "$CHAT_SENT" || true
            log_reading '3 宣战' "$CHAT_SENT" "$CHAT_REPLY" "$CHAT_SECONDS"
        else
            note "  [RETRY] 第 3 步第 ${attempt} 次：换成点名工具的硬提示"
            ask_step '3 宣战(重)' "$CHAT_SENT_HARD" || true
            log_reading "3 宣战(重$((attempt - 1)))" "$CHAT_SENT_HARD" "$CHAT_REPLY" "$CHAT_SECONDS"
        fi
        t=0
        while [ "$t" -le 40 ]; do
            [ "$(submit_now)" -gt "${SUBMIT_BEFORE:-0}" ] && plan_present && break
            sleep 2
            t=$((t + 2))
        done
        [ "$(submit_now)" -gt "${SUBMIT_BEFORE:-0}" ] && plan_present && break
        note "  [NOTE] 第 ${attempt} 次没交新计划（submit_plan ${SUBMIT_BEFORE:-0} → $(submit_now)）"
        [ "$(elapsed_left)" -le 180 ] && break
    done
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