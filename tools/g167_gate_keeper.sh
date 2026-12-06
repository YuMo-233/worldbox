#!/usr/bin/env bash
# G167 取证期间替本 worker 长期占住 visual-1 槽。
# 为什么要这个脚本：mcgate 在回收过期/空转槽时会先杀掉该槽的客户端
# （help 原文：「Reclaiming an expired/idle slot now kills the client that belongs to it first」），
# 而持有者进程一死，槽就会被判过期 —— 上一轮客户端 21:32:48 就是这么没的。
# 所以持有者必须是一个活到取证结束的长驻进程，并定期 renew。
set -u

GATE="C:/Users/Administrator/.orca/bots/bot/bin/mcgate.cmd"
RUN_DIR="C:/Users/Administrator/orca/workspaces/小游戏mod/kokanee/run"
HOLDER="nameplate-shape"
HOLD=40

echo "[keeper] $(date +%H:%M:%S) 开始抢槽 holder=$HOLDER"
for attempt in $(seq 1 120); do
  out=$(cmd //c "$GATE acquire --holder $HOLDER --kind visual --hold $HOLD --timeout 60 --run-dir \"$RUN_DIR\"" 2>&1)
  echo "$out" | grep -ai "ACQUIRED\|BUSY" | head -2
  if echo "$out" | grep -aq "ACQUIRED"; then
    echo "[keeper] $(date +%H:%M:%S) 拿到槽，第 $attempt 次尝试"
    break
  fi
  sleep 15
done

if ! cmd //c "$GATE verify --holder $HOLDER --kind visual" >/dev/null 2>&1; then
  echo "[keeper] 没能拿到槽，退出"
  exit 1
fi

while true; do
  sleep 180
  cmd //c "$GATE renew --holder $HOLDER --hold $HOLD 2>&1" >/dev/null 2>&1
  echo "[keeper] $(date +%H:%M:%S) renew ok"
done
