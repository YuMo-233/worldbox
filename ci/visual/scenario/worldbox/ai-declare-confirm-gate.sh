#!/usr/bin/env bash
# ai-declare-confirm-gate.sh —— worldbox × AI 参谋「真开局 + 计划确认」云端判据
#   段名：AI 参谋真引擎（云端）
#   对应场景：ci/visual/scenario/worldbox/ai-declare-confirm.sh
#   云端跑通、本机复验两条门禁：G476（云端跑通）/ G477（选点后 RUNNING）。
#   另外 G478（计划卡出现且未点时「计划已确认」零命中）、G479（点确认后回执 + 进备战含天数）、
#   G480（本轮 diff 只碰 ci/visual/** 与 docs/reports/**，不动 advisor/sim/net/game 生产代码）。
#
# 跑在 visual-shot.yml 的最后一步：客户端已经停了，只能读文件，不许再发指令。
# 输入：
#   $VB_OUT_DIR/ai-declare-confirm-readings.txt  场景脚本的读数
#   $VB_RUN_LOG                                  客户端日志（阶段 / 计划确认 / 公告）
#   $VB_RUN_DIR/yumoai-ai/logs/llama-server.log  llama.cpp 自己的引擎日志
#   $VB_SHOT_DIR/01-chat-reply.png / 02-plan-card.png
# 输出：$VB_OUT_DIR/ai-declare-confirm-gate.txt，任何一条 FAIL → 退出码 1。
# 自检：bash ci/visual/scenario/worldbox/ai-declare-confirm-gate-selftest.sh
#
# 判据只判结构事实，不判文采：真引擎在不在、计划卡出没出、点没点中、服务端进没进备战、
#   备战天数是不是规则里那个数、推到开战日那天是不是真的开战。一条都不看模型说了什么。
set -uo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
OUT="${VB_OUT_DIR:-build}"
SHOTS="${VB_SHOT_DIR:-$OUT/shots}"
READING="$OUT/ai-declare-confirm-readings.txt"
CLIENT_LOG="${VB_RUN_LOG:-$OUT/client.log}"
RUN_DIR="${VB_RUN_DIR:-run}"
ENGINE_LOG="$RUN_DIR/yumoai-ai/logs/llama-server.log"
RESULT="$OUT/ai-declare-confirm-gate.txt"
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

[ -f "$READING" ] && note "读数文件：$READING" || note "【注意】没有读数文件 $READING（场景脚本可能很早就挂了）"
[ -f "$CLIENT_LOG" ] && note "客户端日志：$CLIENT_LOG" || note "【注意】没有客户端日志 $CLIENT_LOG"
note ""

# ---------------------------------------------------------------- A1 真引擎
note '== A1 真引擎（真 llama-server + 真 GGUF，无 stub） =='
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
        ok "引擎日志里有模型加载行：$(printf '%s' "$load_line" | sed 's/^.*\(model loaded\|llama_model_load\).*/\1/')（$(basename "$ENGINE_LOG")）"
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

# ---------------------------------------------------------------- A2 真开局
note '== A2 真开局（选点后真的进 RUNNING，沙盘场景在这里恒 IDLE） =='
phase_line=$(clog '对局阶段 ->')
info "客户端日志阶段行：${phase_line:-（无）}"
if printf '%s' "$phase_line" | grep -q 'RUNNING'; then
    ok "对局阶段 -> RUNNING（不是沙盘 IDLE，参谋的动作门能放行）"
else
    bad "没有「对局阶段 -> RUNNING」：${phase_line:-（一条阶段行都没有）}"
fi
status_line=$(read_line '\[/worldbox game status\]')
info "game status 读数：${status_line:-（无）}"
if [ -n "$status_line" ]; then
    st=$(printf '%s' "$status_line" | grep -oE '阶段：[^第]*' | head -1)
    if printf '%s' "$st" | grep -q 'RUNNING\|进行中'; then
        ok "game status 阶段 = ${st:-（抠不到）}"
    else
        bad "game status 阶段不是进行中：$st"
    fi
else
    bad '没有「/worldbox game status」读数（场景没读到 game status）'
fi
declare_day=$(read_line '宣战前读数')
info "宣战前读数：${declare_day:-（无）}"
if [ -n "$declare_day" ]; then
    day=$(num_in "$(printf '%s' "$declare_day" | grep -oE '第 [0-9]+ 天' | head -1)")
    if [ -n "$day" ] && [ "$day" -ge 50 ]; then
        ok "宣战前已经推进到第 ${day} 天（够推 50 天把声望刷过门槛）"
    else
        bad "宣战前才第 ${day:-?} 天，推天这一步没走"
    fi
else
    bad '没有「宣战前读数」'
fi
note ''

# ---------------------------------------------------------------- A3 门槛
note '== A3 声望门槛（SimRules.WAR_RENOWN_MIN=50，真开局声望是 0，必须靠推天刷上去） =='
renown_line=$(read_line '玩家王国声望读数')
info "声望读数行：${renown_line:-（无）}"
renown=$(num_in "$(printf '%s' "$renown_line" | sed 's/^.*声望读数：//')")
if [ -z "$renown" ]; then
    bad '没抠到玩家王国声望'
elif [ "$renown" -ge 50 ]; then
    ok "玩家王国声望 = ${renown} ≥ 50（宣战门槛），服务端不会把宣战打回来"
else
    bad "玩家王国声望 = ${renown} < 50，宣战会被门槛拒掉"
fi
after_line=$(read_line '第 .* 次补推')
info "补推读数：${after_line:-（没有补推，说明一次就够）}"
note ''

# ---------------------------------------------------------------- A4 计划卡 + 真点确认
note '== A4 计划卡出现、真点「执行计划」 =='
card_line=$(read_line '计划节点出现')
info "计划节点出现：${card_line:-（无）}"
if printf '%s' "$card_line" | grep -q 'yes'; then
    ok '第 3 步后计划卡出现（#ya-plan 有尺寸）'
else
    bad '计划卡没出现（第 3 步没走到 submit_plan + 计划卡）'
fi
sp_line=$(read_line 'submit_plan 次数')
info "submit_plan 计数：${sp_line:-（无）}"
if [ -n "$sp_line" ]; then
    a=$(printf '%s' "$sp_line" | sed -nE 's/.*\| ([0-9]+) → ([0-9]+).*/\1/p')
    b=$(printf '%s' "$sp_line" | sed -nE 's/.*\| ([0-9]+) → ([0-9]+).*/\2/p')
    if [ -n "$a" ] && [ -n "$b" ] && [ "$b" -gt "$a" ]; then
        ok "submit_plan 调用 ${a} → ${b}（模型真的调了交计划工具，不是只写文字）"
    else
        bad "submit_plan 没有新增（${a:-?} → ${b:-?}）：模型没交计划"
    fi
else
    bad '没有 submit_plan 计数读数'
fi
method_line=$(read_line '点确认方式')
info "点确认方式：${method_line:-（无）}"
if printf '%s' "$method_line" | grep -q 'DOM.click #ya-detail-exec\|tap('; then
    ok "真的点过「执行计划」：${method_line#*点确认方式 | }"
else
    bad "没有真点确认（${method_line:-没有点确认方式读数}）"
fi
before_conf=$(read_line '点确认前宣战公告命中')
info "点确认前宣战公告命中：${before_conf:-（无）}"
pre_war=$(num_in "$(printf '%s' "$before_conf" | grep -oE '[0-9]+')")
if ! printf '%s' "$card_line" | grep -q 'yes'; then
    bad '计划卡没出现，「没宣战」不能当成「没点就不发」的证据（这条判据只在计划卡真的出现时才有意义）'
elif [ -n "$pre_war" ] && [ "$pre_war" = 0 ]; then
    ok '点确认之前服务端一条宣战公告都没有（没点就不发，模型不能自己带 confirmed 绕过去）'
elif [ -z "$pre_war" ]; then
    bad '没有「点确认前宣战公告命中」读数'
else
    bad "点确认之前已经有 ${pre_war} 条宣战公告：没经玩家确认就宣战了"
fi
confirmed_line=$(read_line '点确认后「计划已确认」行数')
info "点确认后「计划已确认」：${confirmed_line:-（无）}"
now_conf=$(printf '%s' "$confirmed_line" | sed -nE 's/.*行数 \| ([0-9]+).*/\1/p')
pre_conf=$(printf '%s' "$confirmed_line" | sed -nE 's/.*（点之前 ([0-9]+)）.*/\1/p')
if [ -n "$now_conf" ] && [ -n "$pre_conf" ]; then
    if [ "$pre_conf" = 0 ]; then
        ok "「计划已确认」${pre_conf} → ${now_conf}（暂存路径：点确认那一刻就按暂存的参数发出）"
    else
        bad "点之前就有 ${pre_conf} 条「计划已确认」：确认动作被重复触发或计划卡自己点了"
    fi
else
    bad '没有「点确认后计划已确认」计数读数'
fi
note ''

# ---------------------------------------------------------------- A5 服务端进备战
note '== A5 服务端真的进备战（公告 K + 推到开战日行为验证） =='
decl_line=$(read_line '宣战公告')
info "宣战公告：${decl_line:-（无）}"
if [ -n "$decl_line" ] && ! printf '%s' "$decl_line" | grep -qE '没有|未抠出'; then
    ok "服务端公告：$(printf '%s' "$decl_line" | sed 's/^.*宣战公告 | //')"
else
    bad '日志里没有宣战公告（计划确认没有真的变成一次宣战）'
fi
k_line=$(read_line '公告 K（备战天数）')
info "公告 K：${k_line:-（无）}"
k=$(printf '%s' "$k_line" | sed -nE 's/.*备战天数） \| ([0-9]+).*/\1/p')
rule_prep=$(num_in "$(read_line '规则备战天数' | sed 's/^.*| //')")
if [ -n "$k" ] && [ "$k" -gt 0 ]; then
    ok "公告 K = ${k} 天（备战期长度）"
    if [ -n "$rule_prep" ]; then
        if [ "$k" = "$rule_prep" ]; then
            ok "K == 规则里的备战天数（${rule_prep}）：公告用的是 warPrepDays，不是写死的数"
        else
            bad "公告 K=${k} 但规则备战天数=${rule_prep}，两个数对不上"
        fi
    else
        bad '没抠到规则备战天数，无法交叉核对 K'
    fi
else
    bad "公告里没抠出备战天数 K（${k_line:-没有该行}）"
fi
check_line=$(read_line '宣战当天校验')
info "宣战当天校验：${check_line:-（无）}"
m=$(num_in "$(printf '%s' "$check_line" | grep -oE '= 第 [0-9]+ 天' | grep -oE '[0-9]+')")
n=$(num_in "$(printf '%s' "$decl_line" | grep -oE '第 [0-9]+ 天）开战' | grep -oE '[0-9]+')")
if [ -n "$m" ] && [ -n "$n" ]; then
    if [ "$m" = "$n" ]; then
        ok "公告当天 + K = 第 ${m} 天 == 公告说的开战第 ${n} 天（TENSION 剩余天数 == warPrepDays）"
    else
        bad "公告当天 + K = 第 ${m} 天，但公告写的是第 ${n} 天，对不上"
    fi
else
    bad '没抠到「公告当天 + K = 第 N 天」这条校验（公告格式跟预期不一样）'
fi
day1=$(read_line '推到第 .* 天（开战前一天）')
day2=$(read_line '推到第 .* 天：「正式开战」命中')
info "开战前一天读数：${day1:-（无）}"
info "开战当天读数：${day2:-（无）}"
w1=$(num_in "$(printf '%s' "$day1" | grep -oE '命中 \| [0-9]+' | grep -oE '[0-9]+')")
w2=$(num_in "$(printf '%s' "$day2" | grep -oE '命中 \| [0-9]+' | grep -oE '[0-9]+')")
if [ -z "$w1" ] || [ -z "$w2" ]; then
    bad '没读到推到开战日前/当天的「正式开战」命中数'
elif [ "$w1" = 0 ] && [ "$w2" -ge 1 ]; then
    ok "推到第 $(( ${n:-?} - 1 )) 天「正式开战」0 次、推到第 ${n:-?} 天 ≥1 次（剩余天数行为正确，不是提前开战）"
else
    bad "开战前一天命中 ${w1:-?} 次、开战当天命中 ${w2:-?} 次（应该是 0 然后 ≥1）"
fi
war_line=$(clog 'diplo: ⚔')
info "开战公告：${war_line:-（无）}"
if [ -n "$war_line" ]; then
    ok "服务端开战公告：$(printf '%s' "$war_line" | sed 's/^.*diplo: //')"
else
    bad '没有「⚔ … 正式开战」公告'
fi
note ''

# ---------------------------------------------------------------- A6 截图
note '== A6 截图（只判结构：存在 + nonblack ≥ 0.90） =='
shot_ok 01-chat-reply.png
shot_ok 02-plan-card.png
if [ -f "$SHOTS/03-war-start.png" ]; then
    info "03-war-start.png 也在（$(wc -c <"$SHOTS/03-war-start.png") 字节，nonblack=$(nonblack "$SHOTS/03-war-start.png")），只记不判"
else
    info '03-war-start.png 没生成（只记不判）'
fi
note ''

# ---------------------------------------------------------------- 摘要
note '== 摘要 =='
note "PASS ${PASSES} / FAIL ${FAILS}"
note "场景结论行：$(read_line '场景结论' | sed 's/^.*场景结论 | //')"
note "失败步骤数：$(read_line '失败步骤数' | sed 's/^.*失败步骤数 | //')"
note "落子点：$(read_line '落子点' | sed 's/^.*落子点 | //')"
note "点确认方式：$(read_line '点确认方式' | sed 's/^.*点确认方式 | //')"
note "开战日读数：$(read_line '推到第 .* 天（开战前一天）' | sed 's/^.*| //') → $(read_line '推到第 .* 天：「正式开战」命中' | sed 's/^.*| //')"
if [ "$FAILS" -gt 0 ]; then
    note "结论：FAIL ${FAILS} 条（结构判据没全过，见上面的 [FAIL] 行）"
    exit 1
fi
note '结论：PASS（结构判据全过）'
exit 0
