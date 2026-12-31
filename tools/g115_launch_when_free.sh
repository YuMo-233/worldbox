#!/usr/bin/env bash
# 启动指定工区的 G115 客户端，等待 mcadb 确认就绪。
set -u

MCADB="${MCADB:-D:/app/mc-adb/bin/mcadb.cmd}"

if [ $# -lt 1 ] || [ $# -gt 2 ]; then
    echo "用法：$0 <工区目录> [端口=25641]" >&2
    exit 1
fi

PROJECT="$1"
PORT="${2:-25641}"

echo "[$(date +%H:%M:%S)] 启动 $PROJECT（端口 $PORT）"
if "$MCADB" launch --project "$PROJECT" --port "$PORT" --timeout 240 --show-window; then
    echo "LAUNCHED at $(date +%H:%M:%S) (rc=0)"
else
    exit "$?"
fi
