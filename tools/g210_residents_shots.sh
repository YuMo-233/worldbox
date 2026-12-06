#!/bin/bash
# G210-6 / G210-7 / G210-8：居民三档取证。
#
# 前提：客户端已由 `mcadb.cmd launch --project <本工区> --port <端口>` 起好、进了沙盘世界。
# 用法：tools/g210_residents_shots.sh [serial]
#
# 干三件事：
#   1. /worldbox setup three + go 造三家城（每家 60 人），拿第一座城的坐标
#   2. 同一机位拍「居民关 / 居民开」两张，近景 / 中档 / 俯瞰各一对
#   3. 每对都量 `/worldbox view residents` 的四档人数，并连拍 3 秒量 fps（G210-8）
# 截图只落 docs/debug_shots/residents/（已 gitignore），脚本只打印读数与路径，不打开图。
set -u

SERIAL=${1:-${SERIAL:-Dev}}
ADB="D:/app/mc-ai-scaffold/bin/mcadb.cmd"
SHOTS=docs/debug_shots/residents
LOG=run/logs/latest.log

mkdir -p "$SHOTS"

adbc() { "$ADB" -s "$SERIAL" "$@"; }
ccmd() { adbc call client.command "{\"command\":\"$1\"}" >/dev/null 2>&1; }
scmd() { adbc call mc.runCommand "{\"command\":\"$1\"}" >/dev/null 2>&1; }
shot() { adbc shot -o "$SHOTS/$1" >/dev/null 2>&1 && echo "  shot $SHOTS/$1"; }
logu() { iconv -f GBK -t UTF-8 -c "$LOG" 2>/dev/null; }
player_pos() {
    adbc status | python -c "import sys,json;p=json.load(sys.stdin)['player'];print('%d %d %d'%(p['x'],p['y'],p['z']))"
}
# 超时包一层：客户端没了也不至于卡死
ccmd_t() { timeout 10 "$ADB" -s "$SERIAL" call client.command "{\"command\":\"$1\"}" >/dev/null 2>&1 || true; }
restore_on_exit() {
    ccmd_t "/worldbox view force auto"
    ccmd_t "/worldbox view residents on"
}
trap restore_on_exit EXIT

echo "== 0. 造三家城 =="
scmd "/worldbox setup three"
sleep 2
scmd "/worldbox setup go"
sleep 3
scmd "/worldbox sim city list"
sleep 1
CITY_LINE=$(logu | grep -a "sim city:" | tail -3 | head -1)
echo "  $CITY_LINE"
CX=$(echo "$CITY_LINE" | sed -n 's/.*@\(-\{0,1\}[0-9]\{1,\}\),.*/\1/p')
CZ=$(echo "$CITY_LINE" | sed -n 's/.*@-\{0,1\}[0-9]\{1,\},\(-\{0,1\}[0-9]\{1,\}\).*/\1/p')
if [ -z "${CX:-}" ] || [ -z "${CZ:-}" ]; then
    echo "!! 没从日志里拿到城坐标，退出"; exit 1
fi
echo "  城坐标 x=$CX z=$CZ"

ccmd "/gamemode spectator"
sleep 1

# 先落到地面：tp 到高空，切生存让它掉下来，读一次 y
ccmd "/gamemode survival"
ccmd "/tp @s $((CX + 8)) 160 $CZ 90 20"
sleep 4
read -r PX PY PZ <<< "$(player_pos)"
GROUND_Y=$PY
echo "  落地读数 y=$GROUND_Y"
ccmd "/gamemode spectator"
sleep 0.5

stats_line() {
    ccmd "/worldbox view residents"
    sleep 0.4
    logu | grep -a "居民 活跃=" | tail -1
}
pair() {
    local kind=$1
    ccmd "/worldbox view residents off"
    sleep 0.8
    shot "res-$kind-off.png"
    ccmd "/worldbox view residents on"
    sleep 0.8
    shot "res-$kind-on.png"
    echo "  统计 $(stats_line)"
}

echo "== 1. 近景（贴地，城里）=="
for i in 1 2 3; do ccmd "/tp @s $((CX + 8)) $GROUND_Y $CZ 90 10"; sleep 0.05; done
sleep 1.2
ccmd "/worldbox view force near"
sleep 1.2
pair near

echo "== 2. 中档（高度 45，俯角 12）=="
for i in 1 2 3; do ccmd "/tp @s $((CX + 8)) $((GROUND_Y + 45)) $((CZ - 110)) 0 12"; sleep 0.05; done
sleep 1.5
pair mid

echo "== 3. 俯瞰（正交，pitch 90）=="
ccmd "/worldbox view force overview"
sleep 1.0
for i in 1 2 3; do ccmd "/tp @s $CX $((GROUND_Y + 220)) $CZ 0 90"; sleep 0.05; done
sleep 1.5
pair far

echo "== 4. 性能：中档机位连拍 3 秒（同机位，居民开）=="
ccmd "/worldbox view force auto"
for i in 1 2 3; do ccmd "/tp @s $((CX + 8)) $((GROUND_Y + 45)) $((CZ - 110)) 0 12"; sleep 0.05; done
sleep 1.5
: > /tmp/g210-fps.txt
for i in $(seq 1 6); do
    ccmd "/worldbox view info"
    sleep 0.5
done
logu | grep -a "性能 fps=" | tail -6 > /tmp/g210-fps.txt
echo "  fps 采样（每 0.5s 一次，连拍 3 秒）："
cat /tmp/g210-fps.txt | sed 's/^/    /'

echo "== 5. 量像素 =="
python tools/g210_residents_measure.py
