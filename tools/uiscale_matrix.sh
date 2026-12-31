#!/bin/bash
# Item 117：一组「GUI 档位 × 若干窗口尺寸」的实机取证。
#
# 用法：bash tools/uiscale_matrix.sh <guiScale> <W>x<H> [<W>x<H> ...]
#   例：bash tools/uiscale_matrix.sh 2 1536x864 854x480 1024x768 1280x548
#
# 档位要重启客户端才生效，窗口尺寸不用，所以「一次启动跑同一个档位下的所有窗口」。
# 每个窗口做两状态取证：无选中 + 选中一座城，各跑一次 /worldbox ui rects 并截图。
# 截图只落盘不打开；rect 文本落到 docs/debug_shots/ui-scale/rects-s<档>-<W>x<H>-<状态>.txt。
set -u

SCALE=${1:?需要 guiScale}
shift
WINDOWS=("$@")
[ ${#WINDOWS[@]} -gt 0 ] || { echo "至少给一个 WxH"; exit 2; }
FIRST=${WINDOWS[0]}
FW=${FIRST%x*}
FH=${FIRST#*x}
# READY_BEFORE_JOIN=1（默认）：进程一起来就把窗口调到第一组的尺寸，再入场。
# 这样日志里「AUI HUD 页面已就绪…（视口 WxH）」记的就是本组的目标视口，G180 才能逐组核对。
READY_BEFORE_JOIN=${READY_BEFORE_JOIN:-1}

ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT" || exit 1
source tools/uiscale_client.sh
LOG=run/logs/latest.log
SHOTS=docs/debug_shots/ui-scale
mkdir -p "$SHOTS"

ccmd() { adbc call client.command "{\"command\":\"$1\"}" >/dev/null 2>&1; }
# 指令里可能有双引号（StringArgumentType.string 要求带引号，例 /worldbox ui select "city:1"），
# 先按 JSON 规则转义再塞进 {"command":...}
jsonesc() { local x=${1//\/\\}; printf '%s' "${x//\"/\\\"}"; }
scmd() { adbc call mc.runCommand "{\"command\":\"$(jsonesc "$1")\"}" >/dev/null 2>&1; }
say() { echo "[s${SCALE}] $*"; }

wait_api() {
    for i in $(seq 1 120); do
        if adbc status >/dev/null 2>&1; then return 0; fi
        sleep 2
    done
    say "API 没起来"
    return 1
}

# /worldbox enter 要玩家上下文，服务端控制台直接发会被拒（要玩家来执行），
# 所以一律走 execute as Dev at Dev；tp/gamemode 同理，不然会在主世界坐标系里执行。
wait_sandbox() {
    for i in $(seq 1 45); do
        if adbc status 2>/dev/null | tr -d '\r' | grep -q "worldbox:sandbox"; then return 0; fi
        scmd "/execute as Dev at Dev run worldbox enter"
        sleep 3
    done
    say "进不去沙盘"
    return 1
}

# 目标：让 MC 自己报告的窗口尺寸 == WxH（本机 DPI 125%，见 tools/uiscale_window.ps1）
resize_window() {
    local out
    out=$(powershell -NoProfile -File tools/uiscale_window.ps1 -ScreenWidth "$1" -ScreenHeight "$2" -ClientPid "$CLIENT_PID" 2>&1) || {
        say "resize 失败：$out"
        return 1
    }
    say "resize -> $out"
}

# 用字节偏移切日志：行数偏移在多字节 GBK 日志上不可靠
probe() {
    local tag=$1 state=$2
    local out="$SHOTS/rects-${tag}-${state}.txt"
    local before
    before=$(wc -c < "$LOG" 2>/dev/null || echo 0)
    ccmd "/worldbox ui rects"
    sleep 3
    tail -c +$((before + 1)) "$LOG" > "$SHOTS/.tail.tmp" 2>/dev/null
    iconv -f GBK -t UTF-8 -c "$SHOTS/.tail.tmp" 2>/dev/null | grep -a "RECT" > "$out"
    rm -f "$SHOTS/.tail.tmp"
    say "rects -> $out ($(grep -c '' "$out") 行)"
}

shot() {
    local tag=$1 state=$2
    if adbc shot -o "$SHOTS/${tag}-${state}.png" >/dev/null 2>&1; then
        say "shot $SHOTS/${tag}-${state}.png"
    else
        say "截图失败 ${tag}-${state}"
    fi
}

# --- 1. 改 options.txt 并用新档位重启 -----------------------------------------
# SKIP_LAUNCH=1：复用已在沙盘里的客户端（同档位换窗口尺寸时用，省一次重启）
# 手动启动且没有 mcadb 启动记录时，用 MCADB_PORT 指定客户端端口。
if [ "${SKIP_LAUNCH:-0}" = "1" ]; then
    say "跳过启动，复用当前客户端"
    select_client "${MCADB_PORT:-}" || exit 1
    wait_api || exit 1
    wait_sandbox || { say "当前客户端不在沙盘"; exit 1; }
    say "沙盘就绪"
else
stop_client || exit 1
mkdir -p run
python - "$SCALE" <<'PY'
import sys
scale = sys.argv[1]
path = "run/options.txt"
try:
    text = open(path, encoding="utf-8", errors="replace").read().splitlines()
except FileNotFoundError:
    text = []
kv = {}
for line in text:
    if ":" in line:
        k, v = line.split(":", 1)
        kv[k] = v
kv["fullscreen"] = "false"
kv["guiScale"] = scale
for k in ("overrideWidth", "overrideHeight"):
    kv.pop(k, None)
with open(path, "w", encoding="utf-8", newline="\n") as f:
    for k in kv:
        f.write(f"{k}:{kv[k]}\n")
PY
say "options.txt: $(grep -E '^(guiScale|fullscreen)' run/options.txt | tr '\n' ' ')"

launch_client || exit 1
wait_api || exit 1
say "API 就绪"
if [ "$READY_BEFORE_JOIN" = "1" ]; then
    resize_window "$FW" "$FH" || exit 1
    sleep 4
fi

# --- 2. 新世界 + 沙盘 ---------------------------------------------------------
WORLD="uiscale_s${SCALE}_${FW}x${FH}"
adbc call client.createWorld "{\"name\":\"$WORLD\",\"seed\":\"3600154337992885270\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}" >/dev/null 2>&1
sleep 30
# 入场会重新登记实例，刷新一次序列号。
select_client || exit 1
wait_sandbox || exit 1
say "沙盘就绪"

scmd "/worldbox setup three"
sleep 3
scmd "/worldbox setup go"
sleep 3
scmd "/worldbox sim tick 60"
sleep 3
scmd "/worldbox speed 0"
scmd "/gamerule doDaylightCycle false"
scmd "/gamerule doWeatherCycle false"
scmd "/time set noon"
scmd "/weather clear"
sleep 1
scmd "/execute as Dev at Dev run gamemode spectator"
scmd "/execute as Dev at Dev run tp @s 416 150 272 0 90"
scmd "/worldbox ui hud on"
scmd "/worldbox ui select none"
sleep 3
fi

# --- 3. 每个窗口尺寸两状态取证 ------------------------------------------------
for spec in "${WINDOWS[@]}"; do
    W=${spec%x*}
    H=${spec#*x}
    TAG="s${SCALE}-${W}x${H}"
    say "=== $TAG"
    if [ "$READY_BEFORE_JOIN" = "1" ] && [ "$spec" = "$FIRST" ]; then
        say "窗口已在入场前调好，跳过 resize"
    else
        resize_window "$W" "$H" || exit 1
        sleep 4
    fi
    scmd "/worldbox ui select none"
    sleep 2
    probe "$TAG" hud
    shot "$TAG" hud
    scmd '/worldbox ui select "city:1"'
    sleep 3
    probe "$TAG" sel
    shot "$TAG" sel
    iconv -f GBK -t UTF-8 -c "$LOG" 2>/dev/null | grep -aE "AUI HUD 页面已就绪|AUI 视口" > "$SHOTS/ready-${TAG}.txt" 2>/dev/null
    say "ready -> $SHOTS/ready-${TAG}.txt"
done

say "完成"
