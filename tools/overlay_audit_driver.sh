#!/bin/bash
# 覆盖层审计总控：取槽 → 三组「窗口×档位」取证 → 还槽。
#
# 用法：bash tools/overlay_audit_driver.sh [spec ...]
#   spec 形如 "1 1536x864"（默认就是工单要的三组：1536×864@1、1536×864@3、854×480@2）。
#
# 槽位纪律（工单硬约束）：
#   - 本机只有一个视觉槽：先 mcgate status 确认 visual-1 free 且可用内存 ≥2.6GB 才 acquire；
#   - 拿不到就等（默认每 60s 重查，最多 SLOT_WAIT_MIN 分钟），绝不 --force；
#   - hold=30 分钟，keepalive 每 60s 戳活动、每 10 分钟 renew；
#   - 完事 mcadb stop 关客户端再 release。
set -u

ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT" || exit 1
GATE="C:/Users/Administrator/.orca/bots/bot/bin/mcgate.cmd"
MCADB="D:/app/mc-ai-scaffold/bin/mcadb.cmd"
HOLDER=wb-overlay-audit
MIN_RAM_GB=${MIN_RAM_GB:-2.6}
SLOT_WAIT_MIN=${SLOT_WAIT_MIN:-40}

SPECS=("$@")
if [ ${#SPECS[@]} -eq 0 ]; then
    SPECS=("1 1536x864" "3 1536x864" "2 854x480")
fi

status() { "$GATE" status 2>&1 | tr -d '\r'; }
say() { echo "[driver] $*"; }

wait_slot() {
    local waited=0
    while :; do
        local out ram free
        out=$(status)
        ram=$(printf '%s\n' "$out" | grep -oE 'ram total=[0-9.]+GB free=[0-9.]+GB' | tail -1)
        free=$(printf '%s\n' "$ram" | sed -nE 's/.*free=([0-9.]+)GB/\1/p')
        if printf '%s\n' "$out" | grep -q '\[visual-1\] free' \
                && [ -n "${free:-}" ] \
                && awk -v f="$free" -v m="$MIN_RAM_GB" 'BEGIN{exit !(f>=m)}'; then
            say "槽可用：$ram"
            return 0
        fi
        if [ "$waited" -ge $((SLOT_WAIT_MIN * 60)) ]; then
            say "等槽超时（${SLOT_WAIT_MIN} 分钟）：$ram"
            return 1
        fi
        say "暂不可取（$ram），60s 后重查"
        sleep 60
        waited=$((waited + 60))
    done
}

say "== 0. 预检"
"$MCADB" stop >/dev/null 2>&1
sleep 2
wait_slot || exit 2

say "== 1. acquire（holder=$HOLDER kind=visual hold=30）"
if ! "$GATE" acquire --holder "$HOLDER" --kind visual --hold 30 --run-dir "$ROOT/run" --timeout 120 2>&1 | tr -d '\r' | tee /tmp/overlay-audit-acquire.txt; then
    say "acquire 失败"
    exit 3
fi

bash tools/overlay_audit_keepalive.sh 1800 &
KEEP=$!

# 残留客户端会让 mcadb launch 一直被拒（--no-gate 保不住槽，几分钟就被回收）。
for i in $(seq 1 20); do
    if status | grep -q 'mc clients running: 0'; then break; fi
    say "等待残留客户端退出（$i/20）"
    "$MCADB" stop >/dev/null 2>&1
    sleep 3
done
if ! status | grep -q 'mc clients running: 0'; then
    say "仍有残留客户端，放弃本轮（先手工关掉再跑）"
    exit 4
fi
cleanup() {
    kill "$KEEP" >/dev/null 2>&1
    say "== 清理：关客户端"
    "$MCADB" stop >/dev/null 2>&1
    for i in $(seq 1 30); do
        if status | grep -q 'mc clients running: 0'; then break; fi
        sleep 3
    done
    say "== release"
    "$GATE" release --holder "$HOLDER" 2>&1 | tr -d '\r'
}
trap cleanup EXIT INT TERM

say "== 2. 取证"
for spec in "${SPECS[@]}"; do
    scale=${spec%% *}
    window=${spec#* }
    say "---- guiScale=$scale window=$window"
    if ! bash tools/overlay_audit_matrix.sh "$scale" "$window"; then
        say "该组失败：$scale $window"
        exit 4
    fi
done
say "== 3. 全部完成"
