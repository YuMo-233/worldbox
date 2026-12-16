#!/bin/bash
# 一次把 G19–G24 要的截图和日志全跑出来。前提：客户端已在 25605 端口跑起来。
# 用法： tools/ink_shots.sh
set -u

PORT=25605
WORLD="C:/Users/Administrator/orca/workspaces/小游戏mod/WorldBox-Ink-像素风"
SHOTS="$WORLD/docs/debug_shots"
LOG="$WORLD/run/logs/latest.log"
ADB="D:/app/mc-adb/bin/mcadb.cmd -s $PORT"

cmd() {  # cmd "/worldbox debug pixel off"
  $ADB call client.command "{\"command\":\"$1\"}" >/dev/null 2>&1
  sleep 0.4
}

tp() {   # tp 512.5 300 512.5 0 90
  cmd "/tp @s $1 $2 $3 $4 $5"
  sleep 0.8
}

shot() { # shot name.png
  $ADB shot -o "$SHOTS/$1" >/dev/null 2>&1
  echo "  shot $1 $?"
}

mkdir -p "$SHOTS"

echo "== 0. 重新进沙盘（顺便验证高度图重发）=="
cmd "/worldbox leave"
sleep 1.5
cmd "/worldbox enter"
sleep 3

echo "== 1. G19 日志 =="
grep -a "sandbox art" "$LOG" | tail -2

echo "== 2. G21/G20/G22 俯视机位：开 / 关 各一张 =="
tp 512.5 300 512.5 0 90
cmd "/worldbox debug pixel off"
sleep 1
shot g21_before.png
cmd "/worldbox debug pixel on"
sleep 1
shot g21_after.png

echo "== 3. 全开状态下的斜俯视（看抖动和交接）=="
tp 512.5 150 512.5 0 25
sleep 1
shot g22_slope.png
shot g24_f1.png
tp 512.5 135 512.5 0 30
shot g24_f2.png
tp 512.5 120 512.5 0 35
shot g24_f3.png

echo "== 4. G23 第一人称：开 / 关 各一张 =="
tp 512.5 90 512.5 0 0
cmd "/worldbox debug pixel off"
sleep 1
shot g23_before.png
cmd "/worldbox debug pixel on"
sleep 1
shot g23_after.png

echo "== 5. 收尾：把像素风留在开 ==="
cmd "/worldbox debug pixel on"
grep -a "sandbox art" "$LOG" | tail -1
echo "DONE"
