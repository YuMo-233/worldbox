#!/usr/bin/env bash
# G115 中心渐变「卡点连拍」：发指令后盯客户端日志，等 `fade start` 那一行出现，立刻开始连拍。
#
#   tools/g115_fade_catch.sh <实例> <输出目录> <前缀> "<指令>" <日志文件> [帧数=8] [间隔ms=80]
#
# 为什么不用固定延时：进沙盘会先弹「正在下载地形」的加载画面，过渡要等它关掉才开始计时，
# 固定 120ms 连拍很可能全拍在加载画面上。盯着日志的 `fade start` 再拍，第一帧就落在
# progress≈0 的位置，6~8 张正好盖住 0.6 秒。
#
# 日志匹配串（同一个格式 ViewTransition 打的）：
#   [worldbox] fade start reason=DIMENSION duration=600ms texture=1920x991
set -u

GATE_ROOT="${GATE_ROOT:-C:/Users/Administrator/.orca/bots/bot/bin}"
MCADB="${MCADB:-D:/app/mc-ai-scaffold/bin/mcadb.cmd}"

if [ $# -lt 5 ]; then
    sed -n '2,13p' "$0"
    exit 1
fi

INSTANCE="$1"
OUTDIR="$2"
PREFIX="$3"
COMMAND="$4"
LOGFILE="$5"
COUNT="${6:-8}"
INTERVAL_MS="${7:-80}"

case "$COMMAND" in
    /*) ;;
    *) COMMAND="/$COMMAND" ;;
esac

mkdir -p "$OUTDIR"
LOG="$OUTDIR/$PREFIX-catch.log"
: > "$LOG"

now_ms() {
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

if [ ! -f "$LOGFILE" ]; then
    echo "日志不存在：$LOGFILE" >&2
    exit 2
fi

START_LINE=$(wc -l < "$LOGFILE")
shot "$OUTDIR/$PREFIX-1.png" "pre"

CMD_AT=$(now_ms)
"$MCADB" -s "$INSTANCE" command "$COMMAND" > /dev/null 2>&1
echo "command \"$COMMAND\" sent at t=$CMD_AT" | tee -a "$LOG"

# 等日志里出现 fade start（最多 20 秒），拿到那一刻的本地毫秒时间
DEADLINE=$((CMD_AT + 20000))
HIT=0
while [ "$(now_ms)" -lt "$DEADLINE" ]; do
    if tail -n +$((START_LINE + 1)) "$LOGFILE" | grep -q "fade start reason="; then
        HIT=$(now_ms)
        break
    fi
    sleep 0.05
done

if [ "$HIT" = "0" ]; then
    echo "!! 20 秒内没等到 fade start，按原计划照拍（拍到的很可能是过渡结束后的画面）" | tee -a "$LOG"
else
    echo "fade start detected at t=$HIT (command→detect $((HIT - CMD_AT))ms)" | tee -a "$LOG"
fi

i=2
while [ "$i" -le "$COUNT" ]; do
    shot "$OUTDIR/$PREFIX-$i.png" "frame$i"
    if [ "$i" -lt "$COUNT" ]; then
        sleep "$(awk -v ms="$INTERVAL_MS" 'BEGIN { printf "%.3f", ms / 1000 }')"
    fi
    i=$((i + 1))
done

END=$(now_ms)
echo "burst done: detect→last frame $((END - HIT))ms, total $((END - START))ms" | tee -a "$LOG"
tail -n +$((START_LINE + 1)) "$LOGFILE" | grep "\[worldbox\] fade" | sed 's/^/  log| /' | tee -a "$LOG"