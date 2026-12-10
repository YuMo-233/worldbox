#!/usr/bin/env bash
# ai-city-policy-gate-selftest.sh —— 城策判据自检（不依赖云、不碰客户端）
#
# 用五套 fixture 喂 ai-city-policy-gate.sh：
#   green      全对（直接调 set_city_policy，快照 扩张 → 征兵）        → 期望退出 0、零 [FAIL]
#   plan       走计划卡路线（set_city_policy 成功回执 0、「已按计划执行」≥1，快照 征兵）→ 期望退出 0
#   nomutate   模型嘴上说改了、快照没变（改后还是 扩张，工具成功回执 0）  → 期望退出 1，不许假 PASS
#   stuboridle 沙盘 IDLE + 桩顶替引擎（真开局没进 RUNNING、stub-model 命中） → 期望退出 1
#   fabricated 读数捏造（快照行在客户端日志里找不到）                    → 期望退出 1
# 这样云端一轮之前就能确认判据不是恒绿/恒红。
#
# 跑法：bash ci/visual/scenario/worldbox/ai-city-policy-gate-selftest.sh
set -uo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
GATE="$HERE/ai-city-policy-gate.sh"
SCENE="$HERE/ai-city-policy.sh"
ROOT="$HERE/../../../.tmp-city-policy-gate-selftest"
rm -rf "$ROOT"; mkdir -p "$ROOT"
PASS=0
FAIL=0
say() { printf '%s\n' "$*"; }
ok()  { PASS=$((PASS + 1)); say "  [SELFTEST PASS] $*"; }
bad() { FAIL=$((FAIL + 1)); say "  [SELFTEST FAIL] $*"; }

CITY_BEFORE='#1 晨风 国1 @512,512 人口60 等级1 粮120 幸福70 科技1 兵4 墙5 策扩张'
CITY_AFTER='#1 晨风 国1 @512,512 人口60 等级1 粮120 幸福70 科技1 兵4 墙5 策征兵'

write_fixture() { # 目录
    local d="$1"
    mkdir -p "$d/run/yumoai-ai/logs" "$d/shots"
    cat >"$d/ai-city-policy-readings.txt" <<EOF
=== worldbox × AI 参谋 真开局 + 改城策 云端场景 ===
--- 步骤 1：开真局（game rule + game start + 单人落子） ---
  落子成功：512 512
  落子结果 | 512 512（候选 12 个，512 中心起螺旋扩散；HTTP 回执是信封，成功与否看日志行）
  对局阶段日志 | [worldbox] 对局阶段 -> RUNNING（速度 1×，野生 AI 3 个）
  [/worldbox game status] | [worldbox] game status：阶段：RUNNING（进行中） 第 1 局 · 第 1 天 · 模拟速度 1×（规则全局速度 1×） 选点进度：已选 1/1 王国：4 个（野生 AI 3 个）
  目标城号 | #1（自己王国 #1 名下第一座城）
  城策前读数（第 1 次 sim city list）| ${CITY_BEFORE}
  城策前 | 扩张
--- 步骤 3：参谋改城策（#1 → 征兵） ---
  计划节点出现 | no
  点执行方式 | （没交计划卡）
  set_city_policy 调用 | 1
  set_city_policy 成功回执 | 1
  set_city_policy 失败回执 | 0
  「已按计划执行」回执行数 | 0
  参谋调用工具回执原文（set_city_policy / 计划 / query）：
    已把 1 座城改成征兵：#1
--- 步骤 4：改后再读快照（sim city list） ---
  城策后读数（第 2 次 sim city list）| ${CITY_AFTER}
  城策后 | 征兵
--- 收尾原始读数 ---
  失败步骤数 | 0
  落子点 | 512 512
  城策前读数 | ${CITY_BEFORE}
  城策后读数 | ${CITY_AFTER}
  场景结论 | 所有关键步骤都跑完
EOF
    cat >"$d/client.log" <<EOF
[Render thread/INFO] [worldbox]: [worldbox] [yumoai-ai] 启动引擎：/run/yumoai-ai/bin/llama-server.exe -m models/qwen3.5-4b-instruct-Q4_K_M.gguf
[Render thread/INFO] [worldbox]: [worldbox] 对局阶段 -> RUNNING（速度 1×，野生 AI 3 个）
[Render thread/INFO] [worldbox]: [worldbox] game status：阶段：RUNNING（进行中） 第 1 局 · 第 1 天 · 模拟速度 1× 选点进度：已选 1/1 王国：4 个（野生 AI 3 个） 规则：warPrepDays=5
[Render thread/INFO] [worldbox]: [worldbox] sim city: ${CITY_BEFORE}
[Render thread/INFO] [worldbox]: [worldbox] 参谋调用工具 set_city_policy（{"cityIds":[1],"policy":"muster"}）
[Render thread/INFO] [worldbox]: [worldbox] 工具 set_city_policy 结束：成功（已把 1 座城改成征兵：#1）
[Render thread/INFO] [worldbox]: [worldbox] sim city: ${CITY_AFTER}
EOF
    cat >"$d/run/yumoai-ai/logs/llama-server.log" <<'EOF'
llama_model_loader: loaded meta data
llama_model_load: model loaded
EOF
    : >"$d/shots/01-chat-reply.png"
    : >"$d/shots/03-city-policy.png"
}

run_gate() { # 目录
    local d="$1"
    VB_OUT_DIR="$d" VB_SHOT_DIR="$d/shots" VB_RUN_LOG="$d/client.log" VB_RUN_DIR="$d/run" \
        bash "$GATE" >"$d/gate-stdout.txt" 2>&1
    echo $?
}
check() { # 目录 期望码 最少 FAIL 数
    local d="$1" want="$2" minfail="$3" label="$4" g rc nfail
    g="$d/ai-city-policy-gate.txt"
    rc=$(run_gate "$d")
    nfail=$(grep -ac '\[FAIL\]' "$g" 2>/dev/null || true)
    if [ "$rc" = "$want" ] && [ "${nfail:-0}" -ge "$minfail" ]; then
        ok "${label}：退出码 ${rc}、[FAIL] ${nfail} 条"
    else
        bad "${label}：期望退出码 ${want} 且至少 ${minfail} 条 FAIL，实际 rc=${rc}、FAIL ${nfail:-?} 条"
        tail -20 "$g" | sed 's/^/      /'
    fi
}

say '== fixture 1：直接调 set_city_policy，快照 扩张 → 征兵 → 期望 PASS =='
write_fixture "$ROOT/green"
check "$ROOT/green" 0 0 'green 全绿'

say '== fixture 2：交计划卡、点了执行，set_city_policy 成功回执 0 → 期望 PASS（走计划路线） =='
write_fixture "$ROOT/plan"
R="$ROOT/plan/ai-city-policy-readings.txt"
sed -i 's/  计划节点出现 | no/  计划节点出现 | yes/' "$R"
sed -i 's/  点执行方式 | （没交计划卡）/  点执行方式 | DOM.click #ya-detail-exec/' "$R"
sed -i 's/  set_city_policy 成功回执 | 1/  set_city_policy 成功回执 | 0/' "$R"
sed -i 's/  set_city_policy 调用 | 1/  set_city_policy 调用 | 1（走计划卡，点了执行后才真跑）/' "$R"
sed -i 's/  「已按计划执行」回执行数 | 0/  「已按计划执行」回执行数 | 1/' "$R"
cat >>"$ROOT/plan/client.log" <<EOF
[Render thread/INFO] [worldbox]: [worldbox] 已按计划执行：对 1 座城改成征兵
EOF
check "$ROOT/plan" 0 0 'plan 计划卡路线'

say '== fixture 3：模型嘴上说改了、快照还是扩张、工具成功回执 0 → 期望 FAIL，不许假 PASS =='
write_fixture "$ROOT/nomutate"
R="$ROOT/nomutate/ai-city-policy-readings.txt"
sed -i 's/  城策后 | 征兵/  城策后 | 扩张（模型说改了，快照没变）/' "$R"
python - "$R" "$CITY_BEFORE" <<'PY'
import sys
p,before=sys.argv[1],sys.argv[2]
s=open(p,encoding='utf-8').read()
s=s.replace('  城策后读数 | #1 晨风 国1 @512,512 人口60 等级1 粮120 幸福70 科技1 兵4 墙5 策征兵','  城策后读数 | '+before,1)
open(p,'w',encoding='utf-8').write(s)
PY
sed -i 's/  set_city_policy 成功回执 | 1/  set_city_policy 成功回执 | 0/' "$R"
sed -i 's/  set_city_policy 失败回执 | 0/  set_city_policy 失败回执 | 1/' "$R"
sed -i 's/  失败步骤数 | 0/  失败步骤数 | 1/' "$R"
sed -i 's#^  场景结论 | .*#  场景结论 | 有 1 个步骤 FAIL#' "$R"
check "$ROOT/nomutate" 1 2 'nomutate 快照没变'

say '== fixture 4：沙盘 IDLE + 桩顶替引擎（真开局没进 RUNNING）→ 期望 FAIL =='
write_fixture "$ROOT/stuboridle"
cat >>"$ROOT/stuboridle/client.log" <<'EOF'
[Render thread/INFO] [worldbox]: [worldbox] 对局阶段 -> IDLE（沙盘，模型被 phase 校验拒）
[Render thread/INFO] [worldbox]: [worldbox] 启动引擎：stub-model（桩，没加载真 GGUF）
EOF
sed -i 's/\[worldbox\] 对局阶段 -> RUNNING（速度 1×，野生 AI 3 个）/[worldbox] 对局阶段 -> IDLE（沙盘）/' "$ROOT/stuboridle/client.log"
check "$ROOT/stuboridle" 1 2 'stuboridle 沙盘 + 桩'

say '== fixture 5：读数来路不明（快照行在客户端日志里找不到）→ 期望 FAIL =='
write_fixture "$ROOT/fabricated"
python - "$ROOT/fabricated/ai-city-policy-readings.txt" <<'PY'
import sys
p=sys.argv[1]
s=open(p,encoding='utf-8').read()
s=s.replace('  城策后读数 | #1 晨风 国1 @512,512 人口60 等级1 粮120 幸福70 科技1 兵4 墙5 策征兵','  城策后读数 | #9 幻影城 国9 @1,1 策征兵',1)
open(p,'w',encoding='utf-8').write(s)
PY
check "$ROOT/fabricated" 1 1 'fabricated 读数编造'

say ''
say '== 场景脚本自身的硬规矩（A6 会复核） =='
if grep -avE '^[[:space:]]*#' "$SCENE" | grep -a 'city policy' >/dev/null 2>&1; then
    bad "场景脚本里出现了 city policy（场景自己改城策，这条验收作废）"
else
    ok '场景脚本零命中 city policy（改城策只能出自参谋工具）'
fi
if grep -aq 'sim city list' "$SCENE"; then
    ok '场景脚本用 `/worldbox sim city list` 读快照（服务端快照，不依赖模型愿不愿意查）'
else
    bad '场景脚本没读 sim city list（「城策真变」拿什么验收）'
fi

say ''
say "自检结果：PASS ${PASS} / FAIL ${FAIL}"
[ "$FAIL" = 0 ] || exit 1
exit 0
