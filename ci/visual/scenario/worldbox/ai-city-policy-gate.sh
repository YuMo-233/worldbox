#!/usr/bin/env bash
# ai-city-policy-gate.sh —— worldbox × AI 参谋「真开局 + 改城策」云端判据
#   段名：AI 参谋真引擎（云端）
#   对应场景：ci/visual/scenario/worldbox/ai-city-policy.sh
#   云端跑通、本机复验两条门禁：G490（云端跑通）/ G491（选点后 RUNNING）。
#   G492（改前快照城策 == 默认扩张；改后快照 == 征兵，同一座城，快照不是模型嘴上的话）。
#   G493（set_city_policy 成功回执 ≥1，走计划卡路线看「已按计划执行」回执 ≥1）。
#   G494（本轮 diff 只碰 ci/visual/** 与 docs/reports/**；场景脚本自己从不调 /worldbox city policy）。
#
# 跑在 visual-shot.yml 的最后一步：客户端已经停了，只能读文件，不许再发指令。
# 输入：
#   $VB_OUT_DIR/ai-city-policy-readings.txt  场景脚本的读数
#   $VB_RUN_LOG                              客户端日志（阶段 / 工具回执）
#   $VB_RUN_DIR/yumoai-ai/logs/llama-server.log  llama.cpp 自己的引擎日志
#   $VB_SHOT_DIR/01-chat-reply.png / 02-plan-card.png / 03-city-policy.png
# 输出：$VB_OUT_DIR/ai-city-policy-gate.txt，任何一条 FAIL → 退出码 1。
# 自检：bash ci/visual/scenario/worldbox/ai-city-policy-gate-selftest.sh
set -uo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
OUT="${VB_OUT_DIR:-build}"
SHOTS="${VB_SHOT_DIR:-$OUT/shots}"
READING="$OUT/ai-city-policy-readings.txt"
CLIENT_LOG="${VB_RUN_LOG:-$OUT/client.log}"
RUN_DIR="${VB_RUN_DIR:-run}"
ENGINE_LOG="$RUN_DIR/yumoai-ai/logs/llama-server.log"
SCENE_SCRIPT="$HERE/ai-city-policy.sh"
RESULT="$OUT/ai-city-policy-gate.txt"
mkdir -p "$OUT"
: >"$RESULT"

PASSES=0
FAILS=0
note() { echo "$*" | tee -a "$RESULT"; }
ok()   { PASSES=$((PASSES + 1)); echo "  [PASS] $*" | tee -a "$RESULT"; }
bad()  { FAILS=$((FAILS + 1)); echo "  [FAIL] $*" | tee -a "$RESULT"; }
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
clog() { [ -f "$CLIENT_LOG" ] && grep -a -- "$1" "$CLIENT_LOG" | tail -1; }
num_in() { printf '%s' "${1:-}" | grep -oE '[0-9]+' | head -1; }
policy_of_line() { printf '%s' "$1" | sed -nE 's/.*策([^ ]*)$/\1/p'; }

[ -f "$READING" ] && note "读数文件：$READING" || note "【注意】没有读数文件 $READING（场景脚本可能很早就挂了）"
[ -f "$CLIENT_LOG" ] && note "客户端日志：$CLIENT_LOG" || note "【注意】没有客户端日志 $CLIENT_LOG"
note ""

# ---------------------------------------------------------------- A1 真引擎 (G490)
note '== A1 真引擎（G490：真 llama-server + 真 GGUF，无 stub） =='
engine_line=$(clog '启动引擎')
info "客户端日志「启动引擎」行：${engine_line:-（无）}"
if [ -z "$engine_line" ]; then
    bad '客户端日志里没有「启动引擎」—— 引擎没被客户端拉起来'
elif printf '%s' "$engine_line" | grep -q 'yumoai-ai/bin/llama-server\.exe'; then
    ok "启动引擎走的是 yumoai-ai/bin/llama-server.exe（shell 包装），不是别的引擎"
else
    bad "「启动引擎」行里没有 yumoai-ai/bin/llama-server.exe：$engine_line"
fi
if [ -f "$ENGINE_LOG" ]; then
    load_line=$(grep -a 'model loaded\|llama_model_load' "$ENGINE_LOG" 2>/dev/null | tail -1)
    if [ -n "$load_line" ]; then
        ok "引擎日志里有模型加载行：$(printf '%s' "$load_line" | sed -nE 's/.*(model loaded|llama_model_load).*/\1/p')（$(basename "$ENGINE_LOG")）"
    else
        bad "$ENGINE_LOG 存在但没有 model loaded / llama_model_load（GGUF 没真加载？)"
    fi
else
    bad "引擎日志不存在：$ENGINE_LOG"
fi
stub_hits=0
for f in "$CLIENT_LOG" "$ENGINE_LOG" "$RUN_DIR"/yumoai-ai/logs/*.log; do
    [ -f "$f" ] || continue
    n=$(grep -ac 'stub-model' "$f" 2>/dev/null || true)
    stub_hits=$(( stub_hits + ${n:-0} ))
done
if [ "$stub_hits" = 0 ]; then
    ok '全部日志里 stub-model 零命中（真引擎没被桩顶替）'
else
    bad "日志里出现 stub-model 共 $stub_hits 次（桩顶替了真引擎）"
fi
note ''

# ---------------------------------------------------------------- A2 真开局 (G491)
note '== A2 真开局（G491：选点后真的进 RUNNING，沙盘场景在这里恒 IDLE） =='
phase_line=$(clog '对局阶段 ->')
info "客户端日志阶段行：${phase_line:-（无）}"
if printf '%s' "$phase_line" | grep -q 'RUNNING'; then
    ok "对局阶段 -> RUNNING（不是沙盘 IDLE，参谋 set_city_policy 的动作门能放行）"
else
    bad "没有「对局阶段 -> RUNNING」：${phase_line:-（一条阶段行都没有）}"
fi
info "game status 读数（场景读数文件）：$(read_line '\[/worldbox game status\]' | sed 's/^ *//')"
# 阶段判定不认读数文件的转述，只认客户端日志里服务端自己那条 game status 行（run23 就是读数键没对上而误红）
status_line=$(clog 'game status：' | tail -1)
info "客户端日志 game status 行：${status_line:-（无）}"
if [ -n "$status_line" ]; then
    st=$(printf '%s' "$status_line" | grep -oE '阶段：[^ ]*' | head -1)
    if printf '%s' "$st" | grep -q 'RUNNING\|进行中'; then
        ok "game status 阶段 = ${st:-（抠不到）}"
    else
        bad "game status 阶段不是进行中：${st:-（抠不到）}"
    fi
else
    bad '客户端日志里没有「game status：」行（场景没读到 game status）'
fi
id_line=$(read_line '目标城号')
target_id=$(num_in "$(printf '%s' "$id_line" | sed 's/.*| #//')")
info "目标城号：${id_line:-（无）}"
if [ -n "$target_id" ]; then
    ok "场景读到了目标城号 #${target_id}（城策前后两读都以它为准）"
else
    bad '没有目标城号读数（城策前后两读的城对不上）'
fi
note ''

# ---------------------------------------------------------------- A3 快照读数 (G492)
note '== A3 城策快照读数（G492：改前 == 扩张、改后 == 征兵，服务端 sim city list 行） =='
before_line=$(read_line '城策前读数')
info "城策前读数行：${before_line:-（无）}"
after_line=$(read_line '城策后读数')
info "城策后读数行：${after_line:-（无）}"
if [ -z "$before_line" ] || [ -z "$after_line" ]; then
    bad '没有城策前/后读数（两次 sim city list 都没读到目标城的行）'
else
    before_pol=$(policy_of_line "$before_line")
    after_pol=$(policy_of_line "$after_line")
    if [ -z "$before_pol" ] || [ -z "$after_pol" ]; then
        bad "城策前/后行里抠不到城策词（前=${before_pol:-空} 后=${after_pol:-空}）"
    else
        if [ "$before_pol" = "扩张" ]; then
            ok "改前 #${target_id} 城策 = 扩张（CityPolicy.DEFAULT，默认档）"
        else
            bad "改前 #${target_id} 城策 = ${before_pol}，不是默认「扩张」—— 「变成征兵」无从谈起"
        fi
        if [ "$after_pol" = "征兵" ]; then
            ok "改后 #${target_id} 城策 = 征兵（快照读数，不是模型嘴上说改好了）"
        else
            bad "改后 #${target_id} 城策 = ${after_pol}，不是「征兵」（模型嘴上说改好不算数，判据如实记 FAIL）"
        fi
        if [ "$before_pol" != "$after_pol" ]; then
            info "城策确实变了：${before_pol} → ${after_pol}"
        else
            bad "城策前后一样（都是 ${before_pol}）：快照里城策纹丝不动"
        fi
    fi
    # 交叉核对：读数文件里的那两行必须真的出现在客户端日志的 sim city 行里（场景不能自己编读数）
    before_core=$(printf '%s' "$before_line" | sed 's/.*| //')
    after_core=$(printf '%s' "$after_line" | sed 's/.*| //')
    if [ -f "$CLIENT_LOG" ] && [ -n "$before_core" ] && [ -n "$after_core" ]; then
        if grep -aF -- "$before_core" "$CLIENT_LOG" >/dev/null; then
            ok '城策前那一行确实来自服务端日志（sim city 行在客户端日志里找得到）'
        else
            bad '城策前读数在客户端日志里找不到对应行（读数来路不明）'
        fi
        if grep -aF -- "$after_core" "$CLIENT_LOG" >/dev/null; then
            ok '城策后那一行确实来自服务端日志（sim city 行在客户端日志里找得到）'
        else
            bad '城策后读数在客户端日志里找不到对应行（读数来路不明）'
        fi
    fi
fi
note ''

# ---------------------------------------------------------------- A4 参谋动手 (G493)
note '== A4 参谋真的动手（G493：set_city_policy 成功回执 ≥1；走计划卡看「已按计划执行」） =='
sp_calls=$(read_line 'set_city_policy 调用')
sp_ok=$(read_line 'set_city_policy 成功回执')
sp_ok_n=$(num_in "$(printf '%s' "$sp_ok" | sed 's/.*| //')")
info "set_city_policy 调用行：${sp_calls:-（无）}"
info "set_city_policy 成功回执行数：${sp_ok_n:-（无）}"
exec_ok=$(read_line '「已按计划执行」回执行数')
exec_n=$(num_in "$(printf '%s' "$exec_ok" | sed 's/.*| //')")
info "「已按计划执行」行数：${exec_n:-（无）}"
card_line=$(read_line '计划节点出现')
info "计划节点出现：${card_line:-（无）}"
conf_line=$(read_line '点确认后「计划已确认」行数')
conf_n=$(num_in "$(printf '%s' "$conf_line" | sed -nE 's/.*行数 \| ([0-9]+).*/\1/p')")
conf_pre=$(num_in "$(printf '%s' "$conf_line" | sed -nE 's/.*（点之前 ([0-9]+)）.*/\1/p')")
info "「计划已确认」：${conf_n:-?}（点之前 ${conf_pre:-?}）"

if [ -n "$sp_ok_n" ] && [ "$sp_ok_n" -ge 1 ]; then
    # 成功回执必须说明改成了征兵，不能是「已把 1 座城改成守城」这种
    brief=$(clog '工具 set_city_policy 结束：成功')
    info "set_city_policy 最后一条成功回执：${brief:-（无）}"
    if printf '%s' "$brief" | grep -q '征兵'; then
        ok "set_city_policy 成功回执 ${sp_ok_n} 条，回执写的是改成征兵（服务端真执行过）"
    else
        bad "set_city_policy 成功回执 ${sp_ok_n} 条，但最后一条回执里没写征兵：${brief:-（无）}"
    fi
elif [ -n "$exec_n" ] && [ "$exec_n" -ge 1 ] && printf '%s' "$card_line" | grep -q 'yes'; then
    ok "走计划卡路线：计划节点出现 + 「已按计划执行」${exec_n} 条（点确认后服务端按暂存的参数执行）"
else
    bad "set_city_policy 没有成功回执（成功 ${sp_ok_n:-0} 条、「已按计划执行」${exec_n:-0} 条）—— 参谋没把这条工具跑成功"
fi
# 失败回执要记下来（判据不看它红，但要留原文给报告）
fail_line=$(read_line 'set_city_policy 失败回执')
fail_n=$(num_in "$(printf '%s' "$fail_line" | sed 's/.*| //')")
info "set_city_policy 失败回执：${fail_line:-（无）}"
if [ -n "$fail_n" ] && [ "$fail_n" -ge 1 ]; then
    info "（有 ${fail_n} 条失败回执，上面原文已留；主判据看成功回执与快照）"
fi
note ''

# ---------------------------------------------------------------- A5 截图 (G494 一部分)
note '== A5 截图（只判结构：存在 + nonblack ≥ 0.90） =='
shot_ok 01-chat-reply.png
if [ -f "$SHOTS/02-plan-card.png" ]; then
    info "02-plan-card.png 也在（$(wc -c <"$SHOTS/02-plan-card.png") 字节，nonblack=$(nonblack "$SHOTS/02-plan-card.png")），只记不判"
else
    info '02-plan-card.png 没生成（参谋没交计划卡，直接调 set_city_policy 的路线，只记不判）'
fi
shot_ok 03-city-policy.png
note ''

# ---------------------------------------------------------------- A6 没被手动改 (G494 一部分)
note '== A6 城策不是场景自己改的（G494：场景脚本不调 /worldbox city policy） =='
if [ -f "$SCENE_SCRIPT" ]; then
    # 去掉整行注释再查：场景头部注释里就写着「场景自己从不调用 /worldbox city policy」，不能自己咬自己
    if grep -avE '^[[:space:]]*#' "$SCENE_SCRIPT" | grep -a 'city policy' >/dev/null 2>&1; then
        bad "场景脚本里出现了 city policy（场景自己改了城策，这条验收作废）"
    else
        ok '场景脚本里零命中 `/worldbox city policy`：改城策只能出自参谋工具，不是场景手动改的'
    fi
else
    bad "找不到场景脚本 $SCENE_SCRIPT（没法核对它没手动改城策）"
fi
note ''

# ---------------------------------------------------------------- 摘要
note '== 摘要 =='
note "PASS ${PASSES} / FAIL ${FAILS}"
note "目标城号：#${target_id:-?}"
note "城策前：$(read_line '城策前读数' | sed 's/^.*| //')"
note "城策后：$(read_line '城策后读数' | sed 's/^.*| //')"
note "set_city_policy 成功回执：$(read_line 'set_city_policy 成功回执' | sed 's/^.*| //')"
note "计划卡：$(read_line '计划节点出现' | sed 's/^.*| //')；点执行方式：$(read_line '点执行方式' | sed 's/^.*| //')"
note "落子点：$(read_line '落子点' | sed 's/^.*| //')"
if [ "$FAILS" -gt 0 ]; then
    note "结论：FAIL ${FAILS} 条（结构判据没全过，见上面的 [FAIL] 行）"
    exit 1
fi
note '结论：PASS（结构判据全过）'
exit 0
