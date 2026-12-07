#!/bin/bash
# G210-6 / G210-7 / G210-8：居民三档取证。
#
# 前提：客户端已由 `mcadb.cmd launch --project <本工区> --port <端口>` 起好。
# 用法：tools/g210_residents_shots.sh [serial]      （默认 Dev）
#
# 干四件事：
#   1. 进沙盘 → /worldbox setup three + go 造三家城（每家 60 人）
#   2. 同一机位拍「居民关 / 居民开」两张，近景 / 中档 / 俯瞰各一对（G210-7）
#   3. 每对量 `/worldbox view residents` 的读数（G210-6），中档机位量 fps（G210-8）
#   4. 调 tools/g210_residents_measure.py 量差分像素
# 截图只落 docs/debug_shots/residents/（已 gitignore），脚本只打印读数与路径，不打开图。
#
# 进沙盘 / 等世界就绪 / 退出兜底这几个套路照抄 tools/view_shots.sh（那边踩过坑：
# 控制台执行 /worldbox enter 没有 source.getPlayer()，必须 /execute as 玩家；
# tp 必须走客户端 /tp @s，控制台 tp 会把玩家送出沙盘维度）。
set -u

SERIAL=${1:-${SERIAL:-Dev}}
if [ -f .tmp-mcadb-serial ]; then
    SERIAL=$(cat .tmp-mcadb-serial)
fi
ADB="D:/app/mc-ai-scaffold/bin/mcadb.cmd"
SHOTS=docs/debug_shots/residents
LOG=run/logs/latest.log
PLAYER=Dev

mkdir -p "$SHOTS"

adbc() { "$ADB" -s "$SERIAL" "$@"; }
ccmd() { timeout 20 adbc call client.command "{\"command\":\"$1\"}" >/dev/null 2>&1; }
scmd() { timeout 20 adbc call mc.runCommand "{\"command\":\"$1\"}" >/dev/null 2>&1; }
tp() { ccmd "/tp @s $1 $2 $3 ${4:-0} ${5:-0}"; }
shot() { timeout 30 adbc shot -o "$SHOTS/$1" >/dev/null 2>&1 && echo "  shot $SHOTS/$1"; }
logu() { iconv -f GBK -t UTF-8 -c "$LOG" 2>/dev/null; }
player_pos() {
    timeout 20 adbc status 2>/dev/null | python -c "import sys,json;p=json.load(sys.stdin)['player'];print('%d %d %d'%(p['x'],p['y'],p['z']))"
}
in_sandbox() { timeout 20 adbc status 2>/dev/null | tr -d '\r' | grep -q "worldbox:sandbox"; }

restore_on_exit() {
    ccmd "/worldbox view force auto"
    ccmd "/worldbox view residents on"
}
trap restore_on_exit EXIT

wait_world() {
    local i
    for i in $(seq 1 60); do
        if in_sandbox; then
            ccmd "/worldbox view info"
            sleep 0.5
            if logu | grep -a "视角状态：" | tail -1 | grep -q "目标格宽 V="; then
                echo "  沙盘就绪（探测 $i 次）"
                return 0
            fi
        fi
        sleep 2
    done
    echo "!! 世界 120 秒没就绪" >&2
    return 1
}

echo "== 0. 进沙盘 / 造三家城 =="
if ! in_sandbox; then
    scmd "/execute as $PLAYER at $PLAYER run worldbox enter"
fi
wait_world || exit 1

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
    echo "!! 没从日志里拿到城坐标，退出" >&2
    exit 1
fi
echo "  城坐标 x=$CX z=$CZ"

ccmd "/gamemode spectator"
sleep 1

# 先量地面高度：tp 到高空 → 切生存让它掉下来 → 读 y
ccmd "/gamemode survival"
tp "$((CX + 8))" 160 "$CZ" 90 20
sleep 4
read -r PX PY PZ <<< "$(player_pos)"
GROUND_Y=$PY
echo "  落地读数 y=$GROUND_Y"
ccmd "/gamemode spectator"
sleep 0.5

echo "== 0b. 落一座玩家王国（走 getInsecureSkin 那条皮肤路；被间距规则拒了也不影响后面）=="
ccmd "/worldbox settle 玩家城"
sleep 2
scmd "/worldbox sim city list"
sleep 1
LAST_CITY=$(logu | grep -a "sim city:" | tail -1)
echo "  最新城：$LAST_CITY"
read -r LCX LCZ <<< "$(printf '%s' "$LAST_CITY" | python -c "import sys,re;m=re.search(r'@(-?\\d+),(-?\\d+)',sys.stdin.read());print(m.group(1),m.group(2)) if m else print('')" 2>/dev/null)"
if [ -n "${LCX:-}" ] && [ -n "${LCZ:-}" ]; then
    CX=$LCX
    CZ=$LCZ
    echo "  改用最新城做机位：x=$CX z=$CZ"
fi

stats_line() {
    ccmd "/worldbox view residents"
    sleep 0.4
    logu | grep -a "居民 活跃=" | tail -1
}
# F1 藏掉 HUD：聊天里的命令回显会在「关/开」两张之间不一样，
# 会把差分测出来的像素判成一堆假人。藏掉之后两张只差人。
hide_hud() { timeout 20 adbc call client.key '{"key":"F1"}' >/dev/null 2>&1; sleep 0.3; }
show_hud() { timeout 20 adbc call client.key '{"key":"F1"}' >/dev/null 2>&1; sleep 0.3; }
pair() {
    local kind=$1
    ccmd "/worldbox view residents off"
    sleep 0.6
    hide_hud
    shot "res-$kind-off.png"
    show_hud
    ccmd "/worldbox view residents on"
    sleep 0.6
    hide_hud
    shot "res-$kind-on.png"
    show_hud
    echo "  统计 $(stats_line)"
}

echo "== 1. 近景（贴地站城外看进去）=="
tp "$((CX + 8))" "$((GROUND_Y + 2))" "$((CZ + 16))" 0 6
sleep 1.5
in_sandbox || { echo "!! 掉出沙盘" >&2; exit 1; }
ccmd "/worldbox view force near"
sleep 1.2
pair near

echo "== 2. 中档（高 45，俯角 12，退 110 格）=="
tp "$((CX + 8))" "$((GROUND_Y + 45))" "$((CZ - 110))" 0 12
sleep 1.5
in_sandbox || { echo "!! 掉出沙盘" >&2; exit 1; }
ccmd "/worldbox view force auto"
sleep 1.0
pair mid

echo "== 2b. 冻时间（防昼夜漂移污染 far 噪声基线）=="
scmd "/gamerule doDaylightCycle false"
sleep 0.4
scmd "/time set 6000"
sleep 0.4
scmd "/weather clear"
sleep 0.4
scmd "/gamerule doWeatherCycle false"
sleep 0.4
scmd "/gamerule randomTickSpeed 0"
sleep 0.4

echo "== 3. 俯瞰（正交，pitch 90）=="
ccmd "/worldbox view force overview"
tp "$CX" "$((GROUND_Y + 220))" "$CZ" 0 90
sleep 2.0
pair far

echo "== 4. 性能：中档机位 3 秒，居民关 vs 居民开 =="
ccmd "/worldbox view force auto"
tp "$((CX + 8))" "$((GROUND_Y + 45))" "$((CZ - 110))" 0 12
sleep 1.5
fps_pass() {
    local label=$1 i
    : > "/tmp/g210-fps-$label.txt"
    for i in $(seq 1 7); do
        ccmd "/worldbox view info"
        sleep 0.5
    done
    logu | grep -a "性能 fps=" | tail -7 > "/tmp/g210-fps-$label.txt"
}
ccmd "/worldbox view residents off"
sleep 0.8
fps_pass off
ccmd "/worldbox view residents on"
sleep 0.8
fps_pass on
echo "  居民关（≈合并前基线）："
sed 's/^/    /' "/tmp/g210-fps-off.txt"
echo "  居民开："
sed 's/^/    /' "/tmp/g210-fps-on.txt"

echo "== 5. 量像素 =="
export PYTHONIOENCODING=utf-8
python tools/g210_residents_measure.py
