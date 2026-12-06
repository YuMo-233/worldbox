#!/usr/bin/env bash
# G167/G168 取证：同一机位拍「名牌开 / 名牌关」对照组 + 选中态截图。
# 用法：bash tools/g167_shots.sh <perspective-x> <y> <z> <yaw> <pitch> <ortho-x> <oy> <oz> <yaw2> <pitch2>
set -u
cd "C:/Users/Administrator/orca/workspaces/小游戏mod/kokanee" || exit 1

M="/d/app/mc-ai-scaffold/bin/mcadb.cmd"
S="${MCADB_SERIAL:-Dev}"
OUT="docs/debug_shots/nameplate-shape"
mkdir -p "$OUT"

PX=${1:-560}; PY=${2:-90};  PZ=${3:-640}; PYAW=${4:-35}; PPITCH=${5:-25}
OX=${6:-560}; OY=${7:-190}; OZ=${8:-640}; OYAW=${9:-0};  OPITCH=${10:-88}

ccmd() { "$M" -s "$S" call client.command "{\"command\":\"$1\"}" 2>&1 | grep -a '"ok"' | head -1; }
scmd() { "$M" -s "$S" call mc.runCommand "{\"command\":\"$1\"}" 2>&1 | grep -a '"result"' | head -1; }
shot() { "$M" -s "$S" shot -o "$OUT/$1" 2>&1 | tail -1; }
tp()   { ccmd "/tp @s $1 $2 $3 $4 $5" >/dev/null; sleep 2; }

echo "== 冻结世界（时间/天气/旁观，避免两张对照图除了名牌之外还在动） =="
scmd "/gamemode spectator Dev"
scmd "/gamerule doDaylightCycle false"
scmd "/gamerule doWeatherCycle false"
scmd "/time set 6000"
scmd "/weather clear"
scmd "/worldbox ui labels on"

echo "== 透视机位 ($PX,$PY,$PZ) yaw=$PYAW pitch=$PPITCH =="
tp "$PX" "$PY" "$PZ" "$PYAW" "$PPITCH"
shot "_01_on.png"
scmd "/worldbox ui labels off" >/dev/null; sleep 1
shot "_01_off.png"
scmd "/worldbox ui labels on" >/dev/null; sleep 1
shot "01-city-and-army-perspective.png"

echo "== 正交机位 ($OX,$OY,$OZ) yaw=$OYAW pitch=$OPITCH =="
tp "$OX" "$OY" "$OZ" "$OYAW" "$OPITCH"
shot "_02_on.png"
scmd "/worldbox ui labels off" >/dev/null; sleep 1
shot "_02_off.png"
scmd "/worldbox ui labels on" >/dev/null; sleep 1
shot "02-city-and-army-ortho.png"

echo "== 选中态 =="
tp "$PX" "$PY" "$PZ" "$PYAW" "$PPITCH"
scmd "/worldbox ui select army:1"
sleep 1
shot "03-army-selected.png"
scmd "/worldbox ui select city:1"
sleep 1
shot "04-city-selected.png"
scmd "/worldbox ui select none"
ccmd "/tp @s $PX $PY $PZ $PYAW $PPITCH" >/dev/null

echo "== 文件 =="
ls -la "$OUT" | grep -a png
