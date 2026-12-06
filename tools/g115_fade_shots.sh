#!/usr/bin/env bash
# G115 中心渐变连拍：先拍一张「旧画面」，发指令，再按固定间隔连拍，逐帧记毫秒时间戳。
#
#   tools/g115_fade_shots.sh <实例> <输出目录> <文件名前缀> "<指令>" [帧数=6] [间隔ms=120]
#
# 例：tools/g115_fade_shots.sh Dev docs/debug_shots/fade enter "/worldbox enter" 6 120
#     → enter-1.png（指令前）+ enter-2..6.png，另写 enter-shots.log（每帧本地毫秒时间戳与耗时）
#
# 实例用 `mcadb devices` 里的 ID（如 Dev）；指令不带前导斜杠也行，会被补上。
set -u

GATE_ROOT="${GATE_ROOT:-C:/Users/Administrator/.orca/bots/bot/bin}"
MCADB="${MCADB:-D:/app/mc-ai-scaffold/bin/mcadb.cmd}"

if [ $# -lt 4 ]; then
    sed -n '2,12p' "$0"
    exit 1
fi

INSTANCE="$1"
OUTDIR="$2"
PREFIX="$3"
COMMAND="$4"
COUNT="${5:-6}"
INTERVAL_MS="${6:-120}"

case "$COMMAND" in
    /*) ;;
    *) COMMAND="/$COMMAND" ;;
esac

mkdir -p "$OUTDIR"
LOG="$OUTDIR/$PREFIX-shots.log"
: > "$LOG"

now_ms() {
    # GNU date（Git Bash）支持 %3N；不支持时退回秒级
    date +%s%3N 2>/dev/null || echo "$(($(date +%s) * 1000))"
}

shot() {
    local path="$1" label="$2"
    local t0 t1
    t0=$(now_ms)
    "$MCADB" -s "$INSTANCE" shot -o "$path" > /dev/null 2>&1
    t1=$(now_ms)
    echo "$label t=$t1 took=$((t1 - t0))ms file=$path" | tee -a "$LOG"
}

START=$(now_ms)
shot "$OUTDIR/$PREFIX-1.png" "pre"

"$MCADB" -s "$INSTANCE" command "$COMMAND" > /dev/null 2>&1
CMD_AT=$(now_ms)
echo "command \"$COMMAND\" sent at t=$CMD_AT (pre-shot t=$START)" | tee -a "$LOG"

i=2
while [ "$i" -le "$COUNT" ]; do
    sleep "$(awk -v ms="$INTERVAL_MS" 'BEGIN { printf "%.3f", ms / 1000 }')"
    shot "$OUTDIR/$PREFIX-$i.png" "frame$i"
    i=$((i + 1))
done

END=$(now_ms)
echo "burst done: command→last frame $((END - CMD_AT))ms, total $((END - START))ms" | tee -a "$LOG"
