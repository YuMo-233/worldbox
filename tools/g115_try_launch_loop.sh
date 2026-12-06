#!/usr/bin/env bash
# 反复尝试用 mcadb 起客户端：机器上有别的工人在抢客户端，靠 mcadb 自己的校验来协调。
#   - 每轮先看可用内存（<2GB 就不试，按工单规矩）
#   - 试 `mcadb launch ... --wait`；rc=0 收工；rc=4（槽被占）/rc=5（没就绪）/rc=6（已有别的客户端）都只等
#
#   tools/g115_try_launch_loop.sh <工区目录> <端口=25641> <hold分钟=30> <最多等分钟=90>
set -u

MCGATE="${MCGATE:-C:/Users/Administrator/.orca/bots/bot/bin/mcgate.cmd}"
MCADB="${MCADB:-D:/app/mc-ai-scaffold/bin/mcadb.cmd}"

PROJECT="$1"
PORT="${2:-25641}"
HOLD="${3:-30}"
LIMIT_MIN="${4:-90}"
DEADLINE=$(( $(date +%s) + LIMIT_MIN * 60 ))
ATTEMPT=0

while [ "$(date +%s)" -lt "$DEADLINE" ]; do
    freegb=$("$MCGATE" status 2>&1 | sed -n 's/.*ram total=[0-9.]*GB free=\([0-9.]*\)GB.*/\1/p' | tr -d '\r')
    freegb=${freegb:-0}
    enough=$(awk -v f="$freegb" 'BEGIN { print (f + 0 >= 2.0) ? 1 : 0 }')
    if [ "$enough" != "1" ]; then
        echo "[$(date +%H:%M:%S)] 内存不足（free=${freegb}GB<2GB），等"
        sleep 20
        continue
    fi
    ATTEMPT=$((ATTEMPT + 1))
    echo "[$(date +%H:%M:%S)] 第 $ATTEMPT 次尝试 launch（free=${freegb}GB）"
    out=$("$MCADB" launch --project "$PROJECT" --port "$PORT" --hold "$HOLD" --timeout 240 --wait 2>&1)
    rc=$?
    printf '%s\n' "$out" | sed 's/^/    /' | tail -6
    if [ "$rc" -eq 0 ]; then
        echo "LAUNCHED at $(date +%H:%M:%S)"
        exit 0
    fi
    echo "[$(date +%H:%M:%S)] rc=$rc，等 25 秒再试"
    sleep 25
done

echo "GIVE UP at $(date +%H:%M:%S) attempts=$ATTEMPT"
exit 1