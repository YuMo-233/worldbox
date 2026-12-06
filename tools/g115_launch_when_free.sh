#!/usr/bin/env bash
# 等「visual 槽空 + 没有别的客户端 + 可用内存 ≥2GB」，条件一满足就立刻
# `mcadb launch`（抢在别的任务之前占住槽），启动结果写到日志。
#
#   tools/g115_launch_when_free.sh <工区目录> <端口=25641> <hold分钟=30> [最多等分钟=60]
#
# 退出码：0 = 客户端已起（日志里是 launch 的 JSON，含 serial/pid）
#         1 = 等超时（一直没等到条件）
#         2 = launch 反复失败（如退出码 6 别的客户端又抢了）
set -u

MCGATE="${MCGATE:-C:/Users/Administrator/.orca/bots/bot/bin/mcgate.cmd}"
MCADB="${MCADB:-D:/app/mc-ai-scaffold/bin/mcadb.cmd}"

if [ $# -lt 1 ]; then
    sed -n '2,10p' "$0"
    exit 1
fi

PROJECT="$1"
PORT="${2:-25641}"
HOLD="${3:-30}"
LIMIT_MIN="${4:-60}"
DEADLINE=$(( $(date +%s) + LIMIT_MIN * 60 ))
ATTEMPTS=0

while [ "$(date +%s)" -lt "$DEADLINE" ]; do
    out=$("$MCGATE" status 2>&1)
    slot=$(echo "$out" | grep -c "\[visual-1\] free")
    clients=$(echo "$out" | sed -n 's/^mc clients running: //p' | tr -d '\r')
    freegb=$(echo "$out" | sed -n 's/.*ram total=[0-9.]*GB free=\([0-9.]*\)GB.*/\1/p' | tr -d '\r')
    clients=${clients:-99}
    freegb=${freegb:-0}
    ok=$(awk -v s="$slot" -v c="$clients" -v f="$freegb" 'BEGIN { print (s >= 1 && c + 0 == 0 && f + 0 >= 2.0) ? 1 : 0 }')
    if [ "$ok" = "1" ]; then
        ATTEMPTS=$((ATTEMPTS + 1))
        echo "[$(date +%H:%M:%S)] 条件满足（slot_free=1 clients=0 ram_free=${freegb}GB），第 $ATTEMPTS 次 launch"
        "$MCADB" launch --project "$PROJECT" --port "$PORT" --hold "$HOLD" --timeout 240 --wait
        rc=$?
        if [ "$rc" -eq 0 ]; then
            echo "LAUNCHED at $(date +%H:%M:%S) (rc=0)"
            exit 0
        fi
        echo "[$(date +%H:%M:%S)] launch 失败 rc=$rc，等 20 秒重试"
        sleep 20
    else
        echo "[$(date +%H:%M:%S)] 等：slot_free=$slot clients=$clients ram_free=${freegb}GB"
        sleep 15
    fi
done

echo "TIMEOUT/FAILED at $(date +%H:%M:%S) attempts=$ATTEMPTS"
exit 1