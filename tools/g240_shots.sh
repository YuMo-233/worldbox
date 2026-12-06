#!/usr/bin/env bash
# G240–G244 取证：名牌高清化改后截图。
# 机位沿用 G167/G168 名牌形状那轮的坐标（560,90,640 yaw35 pitch25 / 正交 560,190,640 yaw0 pitch88），
# 目的：改后图能和 docs/debug_shots/nameplate-shape/ 里的改前图逐像素对照。
# 用法：bash tools/g240_shots.sh [serial]，输出 docs/debug_shots/nameplate-hd/
set -u
ROOT="C:/Users/Administrator/orca/workspaces/小游戏mod/geoduck"
M="/d/app/mc-ai-scaffold/bin/mcadb.cmd"
S="${1:-${MCADB_SERIAL:-Dev}}"
OUT="$ROOT/docs/debug_shots/nameplate-hd"
mkdir -p "$OUT"

PX=560; PY=90; PZ=640; PYAW=35; PPITCH=25
OX=560; OY=190; OZ=640; OYAW=0; OPITCH=88

ccmd() { "$M" -s "$S" call client.command "{\"command\":\"$1\"}" 2>&1 | grep -a '"ok"' | head -1; }
scmd() { "$M" -s "$S" call mc.runCommand "{\"command\":\"$1\"}" 2>&1 | grep -a '"result"' | head -1; }
shot() { "$M" -s "$S" shot -o "$OUT/$1" 2>&1 | tail -1; }
tp()   { ccmd "/tp @s $1 $2 $3 $4 $5" >/dev/null; sleep 2; }

echo "== 冻结世界（时间/天气/旁观，两张对照图除了名牌之外都不动） =="
scmd "/gamemode spectator $S"
scmd "/gamerule doDaylightCycle false"
scmd "/gamerule doWeatherCycle false"
scmd "/time set 6000"
scmd "/weather clear"
scmd "/worldbox ui labels on"
scmd "/worldbox view force auto"

echo "== 透视机位 ($PX,$PY,$PZ) yaw=$PYAW pitch=$PPITCH =="
tp "$PX" "$PY" "$PZ" "$PYAW" "$PPITCH"
shot "01-perspective.png"
scmd "/worldbox ui labels off" >/dev/null; sleep 1
shot "_01-labels-off.png"
scmd "/worldbox ui labels on" >/dev/null; sleep 1

echo "== 正交机位 ($OX,$OY,$OZ) yaw=$OYAW pitch=$OPITCH（这里有「视角被强制」提示行） =="
# 提示行只在 view 被 force 住时画（SandboxHud#renderForcedBanner），所以这张图必须先 force overview：
# 同一张图里既有正交名牌、又有提示行，G240 才能拿两者互相比像素密度。
scmd "/worldbox view force overview" >/dev/null
tp "$OX" "$OY" "$OZ" "$OYAW" "$OPITCH"
shot "02-ortho.png"
scmd "/worldbox view force auto" >/dev/null

echo "== 选中态（军牌 / 城牌） =="
tp "$PX" "$PY" "$PZ" "$PYAW" "$PPITCH"
scmd "/worldbox ui select army:1" >/dev/null; sleep 1
shot "03-army-selected.png"
scmd "/worldbox ui select city:1" >/dev/null; sleep 1
shot "04-city-selected.png"
scmd "/worldbox ui select none" >/dev/null

echo "== 远景精灵（G244：像素层不许被牵连） =="
tp "$OX" 400 "$OZ" "$OYAW" 90
shot "05-far-sprites.png"
shot "_05-far-sprites-again.png"

echo "== 屏幕读数 =="
"$M" -s "$S" call client.command '{"command":"/tp @s 560 90 640 35 25"}' >/dev/null 2>&1
echo "== 文件 =="
ls -la "$OUT" | grep -a png