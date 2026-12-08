#!/bin/bash
# 覆盖层审计：一个「GUI 档位 × 一个窗口尺寸」的实机取证（工单 wb-overlay-audit）。
#
# 用法：bash tools/overlay_audit_matrix.sh <guiScale> <W>x<H>
#   档位要重启客户端才生效，窗口尺寸不用，所以一次启动只跑一个窗口。
# 每窗口三张图 + 两份 rects：
#   -hud.png  无选中（状态条 + 信息面板 + 事件日志）
#   -sel.png  选中 city:1（含右侧选中面板）
#   -off.png  hud off + panel off（纯地形参照，同机位）
# rects 文本落 docs/debug_shots/overlay-audit/rects-s<档>-<W>x<H>-<状态>.txt；
# 截图只落盘不打开、不 Read。
set -u

SCALE=${1:?需要 guiScale}
WINDOW=${2:?需要 WxH}
W=${WINDOW%x*}
H=${WINDOW#*x}

ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT" || exit 1
ADB="D:/app/mc-ai-scaffold/bin/mcadb.cmd -s Dev"
MCADB="D:/app/mc-ai-scaffold/bin/mcadb.cmd"
GATE="C:/Users/Administrator/.orca/bots/bot/bin/mcgate.cmd"
HOLDER=wb-overlay-audit
LOG=run/logs/latest.log
SHOTS=docs/debug_shots/overlay-audit
mkdir -p "$SHOTS"

adbc() { $ADB "$@"; }
ccmd() { adbc call client.command "{\"command\":\"$1\"}" >/dev/null 2>&1; }
jsonesc() { local x=${1//\/\\}; printf '%s' "${x//\"/\\\"}"; }
scmd() { adbc call mc.runCommand "{\"command\":\"$(jsonesc "$1")\"}" >/dev/null 2>&1; }
say() { echo "[s${SCALE}-${W}x${H}] $*"; }

wait_api() {
    for i in $(seq 1 120); do
        if adbc status >/dev/null 2>&1; then return 0; fi
        sleep 2
    done
    say "API 没起来"
    return 1
}

wait_sandbox() {
    for i in $(seq 1 45); do
        if adbc status 2>/dev/null | tr -d '\r' | grep -q "worldbox:sandbox"; then return 0; fi
        scmd "/execute as Dev at Dev run worldbox enter"
        sleep 3
    done
    say "进不去沙盘"
    return 1
}

resize_window() {
    local out
    out=$(powershell -NoProfile -File tools/uiscale_window.ps1 -ScreenWidth "$1" -ScreenHeight "$2" 2>&1 | tr -d '\r')
    say "resize -> $out"
}

# 字节偏移切日志：行数偏移在多字节 GBK 日志上不可靠
probe() {
    local state=$1
    local out="$SHOTS/rects-s${SCALE}-${W}x${H}-${state}.txt"
    local before attempt lines
    local need=12
    [ "$state" = "hud" ] && need=8
    for attempt in 1 2 3; do
        before=$(wc -c < "$LOG" 2>/dev/null || echo 0)
        ccmd "/worldbox ui rects"
        sleep 3
        tail -c +$((before + 1)) "$LOG" > "$SHOTS/.tail.tmp" 2>/dev/null
        iconv -f GBK -t UTF-8 -c "$SHOTS/.tail.tmp" 2>/dev/null | grep -a "RECT" > "$out"
        rm -f "$SHOTS/.tail.tmp"
        lines=$(grep -c '' "$out")
        if [ "$lines" -ge "$need" ]; then break; fi
        say "rects 不完整（第 $attempt 次，${lines} 行），2s 后重试"
        sleep 2
    done
    say "rects -> $out ($(grep -c '' "$out") 行)"
}

shot() {
    local state=$1
    if adbc shot -o "$SHOTS/s${SCALE}-${W}x${H}-${state}.png" >/dev/null 2>&1; then
        say "shot $SHOTS/s${SCALE}-${W}x${H}-${state}.png"
    else
        say "截图失败 $state"
    fi
}

# --- 1. 改 options.txt 并用新档位重启 -----------------------------------------
$MCADB stop --project "$ROOT" --keep-gate >/dev/null 2>&1
sleep 3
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

for attempt in $(seq 1 40); do
    out=$($MCADB launch --project "$ROOT" --no-gate --gate-holder "$HOLDER" --port 25733 --hold 120 2>&1)
    if printf '%s' "$out" | grep -q '"ok"'; then
        say "launch ok ($attempt)"
        break
    fi
    say "launch 被拒（第 $attempt 次）：$(printf '%s' "$out" | tr '\n' ' ' | tail -c 160)"
    if [ "$attempt" = "40" ]; then say "launch 放弃"; exit 1; fi
    $GATE renew --holder "$HOLDER" --hold 90 >/dev/null 2>&1
    sleep 15
done
wait_api || exit 1
say "API 就绪"
resize_window "$W" "$H"
sleep 4

# --- 2. 新世界 + 沙盘 ---------------------------------------------------------
WORLD="overlay_s${SCALE}_${W}x${H}"
adbc call client.createWorld "{\"name\":\"$WORLD\",\"seed\":\"3600154337992885270\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}" >/dev/null 2>&1
sleep 30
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
scmd "/worldbox ui panel on"
scmd "/worldbox ui select none"
sleep 4
resize_window "$W" "$H"
sleep 6

# --- 3. 三状态取证 -----------------------------------------------------------
say "=== s${SCALE}-${W}x${H} hud"
probe hud
shot hud
say "=== s${SCALE}-${W}x${H} sel"
scmd '/worldbox ui select "city:1"'
sleep 5
probe sel
shot sel
say "=== s${SCALE}-${W}x${H} off"
scmd "/worldbox ui select none"
scmd "/worldbox ui hud off"
scmd "/worldbox ui panel off"
sleep 3
shot off
# 还原，供下一组（如果复用客户端）
scmd "/worldbox ui hud on"
scmd "/worldbox ui panel on"
sleep 2
iconv -f GBK -t UTF-8 -c "$LOG" 2>/dev/null | grep -aE "AUI HUD 页面已就绪|AUI 视口" > "$SHOTS/ready-s${SCALE}-${W}x${H}.txt" 2>/dev/null
say "ready -> $SHOTS/ready-s${SCALE}-${W}x${H}.txt"
$GATE renew --holder "$HOLDER" --hold 90 >/dev/null 2>&1
say "完成"
