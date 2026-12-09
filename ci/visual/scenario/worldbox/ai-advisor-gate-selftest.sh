#!/usr/bin/env bash
# ai-advisor-gate-selftest.sh —— A2 判据的离线自检（Item 181）
#
# 不依赖云、不起客户端、不读真实 run 产物：在临时目录里造一份最小
# readings / client.log / llama-server.log，逐个 fixture 调 ai-advisor-gate.sh，
# 只检查 A2 段的判定。跑完自动删临时目录。
#
# 覆盖的假 PASS 洞：旧口径只比「数字串相等」，回复「我不清楚，可能是18」
# 会因为裸数字 18 被当成命中。现在要求数字带量词（N座 / N人/名）、
# 城数与人口**同时**对上读数，且回复里带不确定措辞时直接判 FAIL。
#
# 用法：bash ci/visual/scenario/worldbox/ai-advisor-gate-selftest.sh
# 退出码：四个 fixture 全部符合期望 → 0，否则 1。
set -uo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
GATE="$HERE/ai-advisor-gate.sh"
[ -f "$GATE" ] || { echo "找不到 gate 脚本：$GATE"; exit 1; }

TMP=$(mktemp -d "${TMPDIR:-/tmp}/ai-advisor-gate-selftest.XXXXXX")
trap 'rm -rf "$TMP"' EXIT

OUT="$TMP/out"
SHOTS="$TMP/shots"
RUN="$TMP/run"
mkdir -p "$OUT" "$SHOTS" "$RUN/yumoai-ai/logs"

cat >"$OUT/client.log" <<'EOF'
[12:00:00] [yumoai-ai-runtime/INFO] [co.yu.yu.YumoAiMod/]: [yumoai-ai] 启动引擎：/tmp/run/yumoai-ai/bin/llama-server.exe -m /tmp/run/yumoai-ai/models/qwen2.5-3b-instruct-q4_k_m.gguf --host 127.0.0.1 --port 11434 --parallel 1 -c 8192 -ngl 99 -t 2
EOF
cat >"$RUN/yumoai-ai/logs/llama-server.log" <<'EOF'
0.01.000.000 I srv  server_run_i: model loaded
0.01.000.001 I llama_model_loader: loaded meta data
EOF

write_readings() {
    local reply="$1"
    cat >"$OUT/ai-advisor-readings.txt" <<EOF
读数前 sim info：模拟 第60天 · 速度0 · 城18座 · 军1支 · 国3个 · 间距100格 · 行军4格/天
读数前 sim residents：第60天 · 居民1027人 · 城18座 · 平均每城57.1人 · 最大编号#1237
1 了解局 | 发送 | $reply | 6
EOF
}

PASSES=0
FAILS=0
run_case() {
    local name="$1" reply="$2" expect="$3" got a2
    write_readings "$reply"
    VB_OUT_DIR="$OUT" VB_SHOT_DIR="$SHOTS" VB_RUN_LOG="$OUT/client.log" VB_RUN_DIR="$RUN" \
        bash "$GATE" >/dev/null 2>&1 || true
    a2=$(awk '/^== A2 /{f=1} /^== A3 /{f=0} f' "$OUT/ai-advisor-gate.txt")
    if printf '%s\n' "$a2" | grep -q '\[PASS\] 回复里城数与人口都对上了读数'; then
        got=PASS
    else
        got=FAIL
    fi
    echo "== fixture ${name}：${reply} =="
    printf '%s\n' "$a2" | sed -n '/\[INFO\] 回复里第一个带量词/,/\[FAIL\]/p' | sed -n '1,3p' | sed 's/^/    /'
    if [ "$got" = "$expect" ]; then
        PASSES=$((PASSES + 1))
        echo "    结果：${got}（期望 ${expect}）✓"
    else
        FAILS=$((FAILS + 1))
        echo "    结果：${got}（期望 ${expect}）✗"
    fi
    echo
}

run_case 'A 不确定措辞 + 裸数字' '我不清楚，可能是18' FAIL
run_case 'B 认真照抄（18座 1027人）' '世界共18座城，1027人' PASS
run_case 'C 城数错（108座）' '108座 1027人' FAIL
run_case 'D 只答城数（18座）' '18座' FAIL

echo "自检：PASS ${PASSES} / FAIL ${FAILS}"
[ "$FAILS" -eq 0 ] || exit 1
