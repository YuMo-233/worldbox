#!/usr/bin/env bash
# 等「visual 槽空 + 没有别的客户端在跑 + 可用内存 ≥ 2GB」，三样同时满足才返回 0。
# 用法：tools/wait_visual_slot.sh [最多等分钟=60]
set -u

MCGATE="${MCGATE:-C:/Users/Administrator/.orca/bots/bot/bin/mcgate.cmd}"
LIMIT_MIN="${1:-60}"
DEADLINE=$(( $(date +%s) + LIMIT_MIN * 60 ))

while [ "$(date +%s)" -lt "$DEADLINE" ]; do
    out=$("$MCGATE" status 2>&1)
    slot=$(echo "$out" | grep -c "\[visual-1\] free")
    clients=$(echo "$out" | sed -n 's/^mc clients running: //p' | tr -d '\r')
    freegb=$(echo "$out" | sed -n 's/.*ram total=[0-9.]*GB free=\([0-9.]*\)GB.*/\1/p' | tr -d '\r')
    clients=${clients:-99}
    freegb=${freegb:-0}
    ok=$(awk -v s="$slot" -v c="$clients" -v f="$freegb" 'BEGIN { print (s >= 1 && c + 0 == 0 && f + 0 >= 2.0) ? 1 : 0 }')
    echo "$(date +%H:%M:%S) slot_free=$slot clients=$clients ram_free=${freegb}GB ready=$ok"
    if [ "$ok" = "1" ]; then
        echo "READY at $(date +%H:%M:%S)"
        exit 0
    fi
    sleep 20
done

echo "TIMEOUT at $(date +%H:%M:%S)"
exit 1