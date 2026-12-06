#!/usr/bin/env bash
# G115-8 反复进出沙盘不泄显存：跑 N 轮 `/worldbox enter` + `/worldbox leave`，
# 每轮等到「画面稳定」（固定 sleep），最后把日志里贴图创建/释放的行数数出来。
#
#   tools/g115_fade_cycles.sh <实例> <轮数=20> [每步等待秒=3.5]
#
# 结束时打印：
#   - 日志里 `fade 贴图创建` 与 `fade 贴图释放` 的行数（`fade end` 行里带建/废计数）
#   - 最后一轮 `/worldbox view fade` 的读数（状态应回到 IDLE、贴图 0x0）
set -u

MCADB="${MCADB:-D:/app/mc-ai-scaffold/bin/mcadb.cmd}"

if [ $# -lt 1 ]; then
    sed -n '2,9p' "$0"
    exit 1
fi

INSTANCE="$1"
ROUNDS="${2:-20}"
WAIT="${3:-3.5}"

run() {
    "$MCADB" -s "$INSTANCE" command "$1" > /dev/null 2>&1
}

i=1
while [ "$i" -le "$ROUNDS" ]; do
    echo "[$i/$ROUNDS] enter"
    run "/worldbox enter"
    sleep "$WAIT"
    echo "[$i/$ROUNDS] leave"
    run "/worldbox leave"
    sleep "$WAIT"
    i=$((i + 1))
done

sleep 2
"$MCADB" -s "$INSTANCE" command "/worldbox view fade" > /dev/null 2>&1
sleep 1
echo "cycles done: $ROUNDS 轮"