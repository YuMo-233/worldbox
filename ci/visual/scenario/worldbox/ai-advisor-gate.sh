#!/usr/bin/env bash
# ai-advisor-gate.sh —— worldbox × AI 参谋「真引擎」云端判据（Item 181）
#
# 跑在 visual-shot.yml 的最后一步：客户端已经停了，只能读文件，不许再发指令。
# 输入：
#   $VB_OUT_DIR/ai-advisor-readings.txt   ai-advisor.sh 的读数
#   $VB_OUT_DIR/client.log                客户端日志（启动引擎 / 工具调用 / 计划）
#   $VB_RUN_DIR/yumoai-ai/logs/llama-server.log   llama.cpp 自己的引擎日志
#   $VB_SHOT_DIR/01-chat-reply.png / 02-plan-card.png
# 输出：$VB_OUT_DIR/ai-advisor-gate.txt，任何一条 FAIL → 退出码 1。
# 自检：bash ci/visual/scenario/worldbox/ai-advisor-gate-selftest.sh（A2 四个 fixture，不依赖云）
#
# 判据只判结构事实，不判文采：
#   A1 真引擎（真 llama-server + 真 GGUF，无 stub）
#   A2 第 1 步回复里同时出现与 sim info / sim residents 一致的城数与人口（必须带量词：N座 / N人/名）
#   A3 发生过成功的 query_world 工具调用；其中 scope=world（回执以「世界总览：」开头）记一条 PASS/NOTE
#   A4 第 3 步弹出计划卡且没点执行（没有「计划已确认」）
#   A5 两张截图存在且 nonblack ≥ 0.90
set -uo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
OUT="${VB_OUT_DIR:-build}"
SHOTS="${VB_SHOT_DIR:-$OUT/shots}"
READING="$OUT/ai-advisor-readings.txt"
CLIENT_LOG="${VB_RUN_LOG:-$OUT/client.log}"
RUN_DIR="${VB_RUN_DIR:-run}"
ENGINE_LOG="$RUN_DIR/yumoai-ai/logs/llama-server.log"
RESULT="$OUT/ai-advisor-gate.txt"
mkdir -p "$OUT"
: >"$RESULT"

PASSES=0
FAILS=0
note() { echo "$*" | tee -a "$RESULT"; }
ok()   { PASSES=$((PASSES + 1)); echo "  [PASS] $*" | tee -a "$RESULT"; }
bad()  { FAILS=$((FAILS + 1));  echo "  [FAIL] $*" | tee -a "$RESULT"; }
info() { echo "  [INFO] $*" | tee -a "$RESULT"; }

STATS_PY=""
for cand in "$HERE/../../png_stats.py" "ci/visual/png_stats.py" "ci-visual/.github/visual/png_stats.py"; do
    [ -f "$cand" ] && { STATS_PY="$cand"; break; }
done

nonblack() {
    local png="$1"
    [ -f "$png" ] || { echo ""; return 0; }
    [ -n "$STATS_PY" ] || { echo ""; return 0; }
    python3 "$STATS_PY" "$png" 2>/dev/null | sed -nE 's/.*nonblack=([0-9.]+).*/\1/p'
}
shot_ok() {
    local name="$1" png="$SHOTS/$1" ratio
    if [ ! -f "$png" ]; then bad "$name 没生成"; return 1; fi
    ratio=$(nonblack "$png")
    if [ -z "$ratio" ]; then
        ok "$name 存在（$(wc -c <"$png") 字节，png_stats 不可用，未算非黑）"
        return 0
    fi
    if awk -v r="$ratio" 'BEGIN{exit !(r+0 >= 0.90)}'; then
        ok "$name 存在（$(wc -c <"$png") 字节，nonblack=$ratio）"
        return 0
    fi
    bad "$name nonblack=$ratio < 0.90（画面基本是黑的）"
    return 1
}
read_line() { [ -f "$READING" ] && grep -a -- "$1" "$READING" | tail -1; }

[ -f "$READING" ] && note "读数文件：$READING" || note "【注意】没有读数文件 $READING（场景脚本可能很早就挂了）"
[ -f "$CLIENT_LOG" ] && note "客户端日志：$CLIENT_LOG" || note "【注意】没有客户端日志 $CLIENT_LOG"
note ""

# ---------------------------------------------------------------- A1 真引擎
note '== A1 真引擎（真 llama-server + 真 GGUF，无 stub） =='
engine_line=$(grep -a '启动引擎' "$CLIENT_LOG" 2>/dev/null | tail -1)
info "客户端日志「启动引擎」行：${engine_line:-（无）}"
if [ -n "$engine_line" ]; then
    ok '客户端日志有「启动引擎：」'
else
    bad '客户端日志没有「启动引擎：」'
fi
# 硬标志：命令行里必须是 yumoai-ai/bin/llama-server.exe（不是别的可执行文件）
if printf '%s' "$engine_line" | grep -qE 'yumoai-ai/bin/llama-server\.exe'; then
    ok "引擎命令行用的是 yumoai-ai/bin/llama-server.exe"
else
    bad "引擎命令行不是 yumoai-ai/bin/llama-server.exe：$(printf '%s' "$engine_line" | cut -c1-200)"
fi

if [ -f "$ENGINE_LOG" ]; then
    info "引擎日志：$ENGINE_LOG（$(wc -l <"$ENGINE_LOG") 行）"
    loaded=$(grep -acE 'model loaded|llama_model_load|llama_model_loader' "$ENGINE_LOG" || true)
    if [ "${loaded:-0}" -gt 0 ]; then
        ok "引擎日志有模型加载记录（model loaded / llama_model_load 命中 ${loaded} 行）"
        grep -aE 'model loaded|llama_model_load|llama_model_loader' "$ENGINE_LOG" | head -2 | sed 's/^/    /' | tee -a "$RESULT"
    else
        bad '引擎日志里没有 model loaded / llama_model_load（真模型没加载起来？）'
    fi
    # 真实引擎的旁证：llama.cpp 才会打的这些词（stub 不会）
    llm_hits=$(grep -acE 'llama_model_loader|llama_context|n_ctx|sampling' "$ENGINE_LOG" || true)
    info "llama.cpp 特征词命中：$llm_hits 行"
else
    bad "引擎日志不存在：$ENGINE_LOG"
fi

stub_client=$(grep -ac 'stub-model' "$CLIENT_LOG" 2>/dev/null || true)
stub_all=$( { find "$RUN_DIR" "$OUT" -maxdepth 4 -type f -name '*.log' 2>/dev/null | xargs -r grep -al 'stub-model' 2>/dev/null; } | head -5 )
info "客户端日志 stub-model 命中：${stub_client:-0} 行"
if [ "${stub_client:-0}" -eq 0 ] && [ -z "$stub_all" ]; then
    ok '全部日志里 stub-model 零命中（没装桩模型）'
else
    bad "日志里出现 stub-model：$(printf '%s' "$stub_all" | tr '\n' ' ')"
fi
note ''

# ---------------------------------------------------------------- A2 好好回答局势
note '== A2 第 1 步回复（局势：城数 / 人口） =='
# 只认读数行本身（`1 了解局 | 发送 | 回复 | 秒`）：场景日志里还有「第 1 了解局 步超时」这类行，
# 拿 tail -1 取到它们会把回复列读成空。
reply_line=$(grep -a '^1 了解局 | ' "$READING" 2>/dev/null | tail -1)
info "读数行：${reply_line:-（无）}"
reply=$(printf '%s' "$reply_line" | awk -F ' \\| ' '{print $3}')
info "回复文本（读数里的前 80 字）：${reply:-（空）}"
if [ -z "${reply// /}" ]; then
    bad '第 1 步回复为空'
else
    ok '第 1 步回复非空'
fi
case "$reply" in
    引擎*|失败*|错误*|无法*|*本地模型引擎没起来*)
        bad "第 1 步回复是失败提示：$(printf '%s' "$reply" | cut -c1-120)" ;;
    *)
        [ -n "${reply// /}" ] && ok '第 1 步回复不是失败提示' ;;
esac
# 从读数里的 sim info / sim residents 抠城数与人口数
sim_line=$(read_line '读数前 sim info')
res_line=$(read_line '读数前 sim residents')
info "sim info 读数：${sim_line:-（无）}"
info "sim residents 读数：${res_line:-（无）}"
city_ok=$(printf '%s' "$sim_line" | grep -oE '城[0-9]+座' | grep -oE '[0-9]+' | head -1)
pop_ok=$(printf '%s' "$res_line" | grep -oE '居民[0-9]+人' | grep -oE '[0-9]+' | head -1)
info "可接受的城数：${city_ok:-（无）}；可接受的人口：${pop_ok:-（无）}"

# 数字必须带量词：`N座` 只对城数，`N人` / `N名` 只对人口。裸数字一律不算——
# 旧口径只做「数字串相等」，实测「我不清楚，可能是18」这种错答案能假 PASS。
# 每个量词只认**第一个**数字：后面再补一个对的数字也救不回前面的错答案。
# 城数与人口要同时对（验收口径：回复里得有「18座」和「1027人」）——只答一个数说明它没照抄
# 世界行，而是答了半截（run10 只答「30座」、run11 干脆拒答）。
first_qty=$(printf '%s' "$reply" | grep -oE '[0-9]+[[:space:]]*(座|人|名)' | head -1 | sed -E 's/^([0-9]+)[[:space:]]*(座|人|名)$/\1 \2/')
info "回复里第一个带量词的数字：${first_qty:-（无）}"
city_in_reply=$(printf '%s' "$reply" | grep -oE '[0-9]+[[:space:]]*座' | head -1 | grep -oE '[0-9]+')
pop_in_reply=$(printf '%s' "$reply" | grep -oE '[0-9]+[[:space:]]*(人|名)' | head -1 | grep -oE '[0-9]+')
info "回复里的城数（首个 N座）：${city_in_reply:-（无）}；人口（首个 N人/名）：${pop_in_reply:-（无）}"
UNCERTAIN_RE='我不知道|不清楚|不确定|可能是|大概是|大概|也许是'
if [ -n "${reply// /}" ] && printf '%s' "$reply" | grep -qE "$UNCERTAIN_RE"; then
    bad "第 1 步回复含不确定措辞（$(printf '%s' "$reply" | grep -oE "$UNCERTAIN_RE" | head -1)），不算好好回答：$(printf '%s' "$reply" | cut -c1-120)"
elif [ -z "$first_qty" ]; then
    bad "第 1 步回复没有带量词的数字（要「N座」和「N人/名」，裸数字不算）：$(printf '%s' "${reply:-空}" | cut -c1-120)"
elif [ -n "$city_ok" ] && [ -n "$pop_ok" ] && [ "$city_in_reply" = "$city_ok" ] && [ "$pop_in_reply" = "$pop_ok" ]; then
    ok "回复里城数与人口都对上了读数：${city_in_reply}座 ${pop_in_reply}人（要 ${city_ok}座 ${pop_ok}人）"
else
    bad "第 1 步回复的城数/人口没同时对上下读数（要 ${city_ok:-?}座 与 ${pop_ok:-?}人；实际 城数=${city_in_reply:-无} / 人口=${pop_in_reply:-无}）：$(printf '%s' "$reply" | cut -c1-120)"
fi
note ''

# ---------------------------------------------------------------- A3 工具调用
note '== A3 工具调用（至少 1 次成功；首选 query_world） =='
tool_lines=$(grep -aE '参谋调用工具|工具 .* 结束' "$CLIENT_LOG" 2>/dev/null || true)
ok_all=$(printf '%s\n' "$tool_lines" | grep -c '工具 .* 结束：成功' || true)
ok_qw=$(printf '%s\n' "$tool_lines" | grep -c '工具 query_world 结束：成功' || true)
info "成功结束的工具调用共 ${ok_all:-0} 次，其中 query_world ${ok_qw:-0} 次"
# 真调世界总览的硬证据：scope=world 的回执以「世界总览：」开头，别的路径不会产出这段文本。
qw_world_ok=$(printf '%s\n' "$tool_lines" | grep '工具 query_world 结束：成功' | grep -c '世界总览' || true)
info "其中回执带「世界总览」的 query_world 调用：${qw_world_ok:-0} 次"
if [ "${qw_world_ok:-0}" -ge 1 ]; then
    ok "模型真调了 query_world(scope=world)：${qw_world_ok} 次（回执以「世界总览：」开头）"
    printf '%s\n' "$tool_lines" | grep 'query_world' | grep '世界总览' | tail -3 | sed 's/^/    /' | tee -a "$RESULT"
else
    note "  [NOTE] 没见到 query_world(scope=world) 的成功回执（query_world 成功共 ${ok_qw:-0} 次）"
    info 'query_world 的成功回执原文（供复核是 scope=self 还是 world）：'
    printf '%s\n' "$tool_lines" | grep 'query_world' | tail -3 | sed 's/^/    /' | tee -a "$RESULT" || true
fi
if [ "${ok_qw:-0}" -ge 1 ]; then
    ok "query_world 成功结束 ${ok_qw} 次（模型真的会调工具）"
    printf '%s\n' "$tool_lines" | grep 'query_world' | tail -3 | sed 's/^/    /' | tee -a "$RESULT"
elif [ "${ok_all:-0}" -ge 1 ]; then
    # 工单 A3 原文允许「或 #wb-tool-record DOM 行」：别的工具成功也算「工具调用发生过」，
    # 但必须在读数里写清是哪个工具、并把次数记进 gate.txt，方便复核。
    ok "有 ${ok_all} 次工具调用成功结束（没有 query_world，实际调用的是：$(printf '%s\n' "$tool_lines" | grep '结束：成功' | sed 's/^.*\] 工具 //; s/ 结束：成功.*//' | sort -u | tr '\n' ' ')）"
    printf '%s\n' "$tool_lines" | grep '结束：成功' | tail -5 | sed 's/^/    /' | tee -a "$RESULT"
else
    bad "客户端日志里没有任何「工具 X 结束：成功」（模型完全没调工具或全失败）"
    info '最近的工具相关日志：'
    printf '%s\n' "$tool_lines" | tail -5 | sed 's/^/    /' | tee -a "$RESULT" || true
fi
note ''

# ---------------------------------------------------------------- A4 计划卡
note '== A4 宣战 → 计划卡（只弹卡，没执行） =='
plan_line=$(read_line '计划节点出现')
info "读数：${plan_line:-（无）}"
if printf '%s' "$plan_line" | grep -q 'yes'; then
    ok '第 3 步后 DOM 里出现了计划节点 #ya-plan'
else
    bad "第 3 步后没有计划节点（读数：${plan_line:-无}）"
fi
# 卡片必须是第 3 步「新交」出来的：前面几步模型也可能手滑交计划，卡片会留界面上当残影
submit_line=$(read_line '第 3 步时 submit_plan 调用次数')
info "读数：${submit_line:-（无）}"
sub_before=$(printf '%s' "$submit_line" | sed -n 's/.*次数：\([0-9]*\).*/\1/p')
sub_after=$(printf '%s' "$submit_line" | sed -n 's/.*→ \([0-9]*\).*/\1/p')
if [ -n "${sub_before:-}" ] && [ -n "${sub_after:-}" ] && [ "${sub_after:-0}" -gt "${sub_before:-0}" ]; then
    ok "第 3 步新增了 submit_plan 调用（$sub_before → $sub_after，卡片是这一步真交的）"
else
    bad "第 3 步没有新增 submit_plan 调用（$sub_before → $sub_after，卡片可能是前几轮留下的残影）"
fi
box_line=$(read_line 'box(x y w h)')
info "计划卡包围盒：${box_line:-（无）}"
shot_ok 02-plan-card.png || true
confirmed=$(grep -ac '计划已确认' "$CLIENT_LOG" 2>/dev/null || true)
info "客户端日志「计划已确认」命中：${confirmed:-0} 行"
if [ "${confirmed:-0}" -eq 0 ]; then
    ok '计划卡没有被点执行（「计划已确认」零命中，没点就不发）'
else
    bad "计划已被确认执行（「计划已确认」命中 ${confirmed} 行）——场景不该点执行"
fi
diplo=$(grep -ac 'diplo 回执' "$CLIENT_LOG" 2>/dev/null || true)
info "客户端日志「diplo 回执」命中：${diplo:-0} 行（0 = 没有真实外交动作发出去）"
note ''

# ---------------------------------------------------------------- A5 截图
note '== A5 两张截图 =='
shot_ok 01-chat-reply.png || true
shot_ok 02-plan-card.png || true
note ''

note "== 汇总：PASS $PASSES / FAIL $FAILS =="
if [ "$FAILS" -gt 0 ]; then
    note '结论：门禁没过（见上面 [FAIL]）'
    exit 1
fi
note '结论：AI 参谋真引擎云端判据全过'
exit 0