#!/usr/bin/env bash
# ai-declare-confirm-gate-selftest.sh —— 判据自检（不依赖云、不碰客户端）
#
# 用两套 fixture 喂 ai-declare-confirm-gate.sh：
#   green：全对 → 期望退出 0、零 [FAIL]
#   red  ：把「公告 K」与「推到开战日前一天命中 0」两处做坏 → 期望退出 1、至少一条 [FAIL]
# 这样云端一轮之前就能确认判据不是恒绿/恒红。
#
# 跑法：bash ci/visual/scenario/worldbox/ai-declare-confirm-gate-selftest.sh
set -uo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
GATE="$HERE/ai-declare-confirm-gate.sh"
ROOT="$HERE/../../../../.tmp-declare-gate-selftest"
rm -rf "$ROOT"
mkdir -p "$ROOT"
PASS=0
FAIL=0
say() { printf '%s\n' "$*"; }
ok()  { PASS=$((PASS + 1)); say "  [SELFTEST PASS] $*"; }
bad() { FAIL=$((FAIL + 1)); say "  [SELFTEST FAIL] $*"; }

write_fixture() { # 目录
    local d="$1"
    mkdir -p "$d/run/yumoai-ai/logs" "$d/shots"
    cat >"$d/ai-declare-confirm-readings.txt" <<'EOF'
=== worldbox × AI 参谋 真开局 + 计划确认 云端场景 ===
--- 步骤 1：开真局（game rule + game start + 单人落子） ---
  落子成功：512 512
  落子结果 | 512 512（候选 12 个，512 中心起螺旋扩散；HTTP 回执是信封，成功与否看日志行）
  落子日志 | [worldbox] 投部落成功：城 #1「Dev」立起来了 @512,512
  [/worldbox game status] | [worldbox] game status：阶段：RUNNING（进行中） 第 1 局 · 第 52 天 · 模拟速度 1×（规则全局速度 1×） 选点进度：已选 1/1 王国：4 个（野生 AI 3 个）
  对局阶段日志 | [worldbox] 对局阶段 -> RUNNING（速度 1×，野生 AI 3 个）
--- 步骤 2：推 50 天把声望推到宣战门槛 ---
  玩家王国声望读数：52
  外交办公室日志 | [worldbox] diplo：外交办公室：你的国 #1 Dev 兵30 声望52；信箱 0 封
  宣战前读数：第 50 天，声望 50
--- 步骤 4：参谋宣战 → 计划卡 ---
  计划节点出现 | yes
  submit_plan 次数 | 0 → 1
--- 步骤 5：真点计划确认 ---
  点确认前宣战公告命中 | 0
  点确认方式 | DOM.click #ya-detail-exec
--- 步骤 6：等「计划已确认」与服务端宣战公告 ---
  点确认后「计划已确认」行数 | 1（点之前 0）
--- 步骤 7：服务端备战断言（公告 K + 推到开战日） ---
  宣战公告 | [worldbox] diplo: 📜 #1 赤石堡 向 #2 黄沙联盟 宣战，5 天后（第 55 天）开战
  点确认时天数 | 第 50 天（公告排队的当天，TENSION 起点）
  公告 K（备战天数） | 5；公告 N（开战第几天） | 55；公告当天 | 第 50 天（点确认那天；刷公告时已是第 51 天）
  宣战当天校验 | 公告当天 50 + 备战 5 天 = 第 55 天，公告写的是第 55 天
  规则备战天数 | 5
  推到第 54 天（开战前一天）：「正式开战」命中 | 0
  推到第 55 天：「正式开战」命中 | 1
--- 场景自检（判据脚本会复核这些） ---
  失败步骤数 | 0
  落子点 | 512 512
  点确认方式 | DOM.click #ya-detail-exec
  场景结论 | 所有关键步骤都跑完
EOF
    cat >"$d/client.log" <<'EOF'
[Render thread/INFO] [worldbox]: [worldbox] [yumoai-ai] 启动引擎：/run/yumoai-ai/bin/llama-server.exe -m models/x.gguf --host 127.0.0.1
[Render thread/INFO] [worldbox]: [worldbox] 对局阶段 -> RUNNING（速度 1×，野生 AI 3 个）
[Render thread/INFO] [worldbox]: [worldbox] diplo: 📜 #1 赤石堡 向 #2 黄沙联盟 宣战，5 天后（第 55 天）开战
[Render thread/INFO] [worldbox]: [worldbox] diplo: ⚔ 第 55 天，#1 赤石堡 与 #2 黄沙联盟 的备战期结束，正式开战
EOF
    cat >"$d/run/yumoai-ai/logs/llama-server.log" <<'EOF'
llama_model_loader: loaded meta data
llama_model_load: model loaded
EOF
    : >"$d/shots/01-chat-reply.png"
    : >"$d/shots/02-plan-card.png"
}

run_gate() { # 目录
    local d="$1"
    VB_OUT_DIR="$d" VB_SHOT_DIR="$d/shots" VB_RUN_LOG="$d/client.log" VB_RUN_DIR="$d/run" \
        bash "$GATE" >"$d/gate-stdout.txt" 2>&1
    echo $?
}

say '== fixture 1：全对 → 期望 PASS =='
write_fixture "$ROOT/green"
rc=$(run_gate "$ROOT/green")
nfail=$(grep -ac '\[FAIL\]' "$ROOT/green/ai-declare-confirm-gate.txt" 2>/dev/null || true)
if [ "$rc" = 0 ] && [ "${nfail:-0}" = 0 ]; then
    ok "退出码 0，无 [FAIL]（PASS 行 $(grep -ac '\[PASS\]' "$ROOT/green/ai-declare-confirm-gate.txt" 2>/dev/null) 条）"
else
    bad "期望退出 0 且无 FAIL，实际 rc=$rc，FAIL ${nfail:-?} 条"
    grep -a '\[FAIL\]' "$ROOT/green/ai-declare-confirm-gate.txt" | sed 's/^/      /'
fi

say '== fixture 2：K 与开战日做坏、声望不足、计划没点 → 期望 FAIL =='
write_fixture "$ROOT/red"
sed -i "s/公告 K（备战天数） | 5；/公告 K（备战天数） | 9；/" "$ROOT/red/ai-declare-confirm-readings.txt"
sed -i 's/推到第 54 天（开战前一天）：「正式开战」命中 | 0/推到第 54 天（开战前一天）：「正式开战」命中 | 1/' "$ROOT/red/ai-declare-confirm-readings.txt"
sed -i 's/玩家王国声望读数：52/玩家王国声望读数：40/' "$ROOT/red/ai-declare-confirm-readings.txt"
sed -i 's/  点确认方式 | DOM.click #ya-detail-exec/  点确认方式 | 计划详情页没弹出来/' "$ROOT/red/ai-declare-confirm-readings.txt"
rc=$(run_gate "$ROOT/red")
nfail=$(grep -ac '\[FAIL\]' "$ROOT/red/ai-declare-confirm-gate.txt" 2>/dev/null || true)
if [ "$rc" = 1 ] && [ "${nfail:-0}" -ge 3 ]; then
    ok "退出码 1，[FAIL] ${nfail} 条（声望/K/点确认/开战日都被抓到）"
else
    bad "期望退出 1 且至少 3 条 FAIL，实际 rc=$rc，FAIL ${nfail:-?} 条"
    sed 's/^/      /' "$ROOT/red/ai-declare-confirm-gate.txt" | tail -20
fi

say '== fixture 3：run20 的现场（模型被 30 秒读超时掐死 → 没计划卡、没宣战公告）→ 期望 FAIL，且不许出现假 PASS =='
write_fixture "$ROOT/nocard"
R="$ROOT/nocard/ai-declare-confirm-readings.txt"
sed -i 's/  计划节点出现 | yes/  计划节点出现 | no/' "$R"
sed -i 's/  submit_plan 次数 | 0 → 1/  submit_plan 次数 | 0 → 0/' "$R"
sed -i 's/  点确认方式 | DOM.click #ya-detail-exec/  点确认方式 | （没点成）/' "$R"
sed -i 's/  点确认后「计划已确认」行数 | 1（点之前 0）/  点确认后「计划已确认」行数 | 0/' "$R"
sed -i 's#^  宣战公告 | .*#  宣战公告 | （没有宣战公告）#' "$R"
sed -i 's/  公告 K（备战天数） | 5；公告 N（开战第几天） | 55；公告当天 | 第 50 天（点确认那天；刷公告时已是第 51 天）/  公告 K（备战天数） | 未知；公告 N（开战第几天） | 未知；公告当天 | 第 51 天（点确认那天；刷公告时已是第 52 天）/' "$R"
sed -i 's#^  宣战当天校验 | .*#  宣战当天校验 | 公告当天 51 + 备战 天 = 第 天，公告写的是第 天#' "$R"
sed -i 's#^  推到第 54 天（开战前一天）：「正式开战」命中 | 0#  推到第 51 天（开战前一天）：「正式开战」命中 | 0#' "$R"
sed -i 's#^  推到第 55 天：「正式开战」命中 | 1#  推到第 51 天：「正式开战」命中 | 0#' "$R"
G="$ROOT/nocard/ai-declare-confirm-gate.txt"
rc=$(run_gate "$ROOT/nocard")
nfail=$(grep -ac '\[FAIL\]' "$G" 2>/dev/null || true)
if [ "$rc" = 1 ] && [ "${nfail:-0}" -ge 6 ]; then
    ok "退出码 1，[FAIL] ${nfail} 条（计划卡/点确认/公告/K/开战日全被抓到）"
else
    bad "期望退出 1 且至少 6 条 FAIL，实际 rc=$rc，FAIL ${nfail:-?} 条"
    tail -20 "$G" | sed 's/^/      /'
fi
fake=$(grep -a '\[PASS\]' "$G" 2>/dev/null | grep -acE '服务端公告|公告 K = |点确认之前服务端一条宣战公告都没有' || true)
if [ "${fake:-0}" = 0 ]; then
    ok '没有假 PASS：没有公告时不会「服务端公告」PASS，K 未知时不会从整行瞎抓数字，没计划卡时不会拿「没宣战」当证据'
else
    bad "出现 ${fake} 条假 PASS（run20 的三个判据 bug 回来了）"
    grep -a '\[PASS\]' "$G" | grep -aE '服务端公告|公告 K = |点确认之前服务端一条宣战公告都没有' | sed 's/^/      /'
fi

say ''
say "自检结果：PASS ${PASS} / FAIL ${FAIL}"
[ "$FAIL" = 0 ] || exit 1
exit 0
