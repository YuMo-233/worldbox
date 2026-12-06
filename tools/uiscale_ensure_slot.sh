#!/bin/bash
# Item 117：开跑前确保视觉槽在我手上，并且立刻把活动时间戳写热（防 4 分钟空闲回收）。
set -u
cd "$(dirname "$0")/.." || exit 1
GATE="D:/app/mc-ai-scaffold/bin/mcgate.cmd"
HOLDER="aui-scale-wb"
if $GATE status 2>&1 | tr -d '\r' | grep -q "holder=$HOLDER"; then
    echo "[slot $(date +%H:%M:%S)] 槽已在我手上"
else
    echo "[slot $(date +%H:%M:%S)] 槽不在手上，去 acquire（可能排队）"
    $GATE acquire --holder "$HOLDER" --kind visual --hold 120 \
        --run-dir "$(pwd)/run" --no-idle-check --timeout 1800 2>&1 | tr -d '\r' | tail -2
fi
printf '%s' "$(date +%s%3N)" > run/aiscaffold-activity.txt 2>/dev/null
if $GATE status 2>&1 | tr -d '\r' | grep -q "holder=$HOLDER"; then
    echo "[slot $(date +%H:%M:%S)] OK"
    exit 0
fi
echo "[slot $(date +%H:%M:%S)] 仍然拿不到槽"
exit 1
