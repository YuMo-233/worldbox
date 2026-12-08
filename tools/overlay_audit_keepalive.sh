#!/bin/bash
# 覆盖层审计租约保活：60s 戳一次活动并续期（hold 仍按 30 分钟写死）。
# 用法：bash tools/overlay_audit_keepalive.sh <秒数>
# 进程被 kill 就停；父脚本退出时一并 kill。空闲 3 分钟会被回收，所以戳活动不能断。
set -u
ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT" || exit 1
GATE="C:/Users/Administrator/.orca/bots/bot/bin/mcgate.cmd"
HOLDER=wb-overlay-audit
DUR=${1:-1080}
start=$(date +%s)
while :; do
    now=$(date +%s)
    if [ $((now - start)) -ge "$DUR" ]; then
        break
    fi
    touch "$ROOT/run/aiscaffold-activity.txt"
    "$GATE" renew --holder "$HOLDER" --hold 30 >/dev/null 2>&1
    sleep 60
done
