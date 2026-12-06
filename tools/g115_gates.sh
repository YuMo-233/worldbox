#!/usr/bin/env bash
# G115-4~8 实机门禁总驱动。客户端已经在世界里时用，一次跑一个门禁。
#
#   tools/g115_gates.sh diag  <实例>                                  # 只打诊断行 + 当前界面
#   tools/g115_gates.sh idle  <实例>                                  # G115-7：静止连拍 3 张
#   tools/g115_gates.sh phase <实例> <near|overview>                   # G115-6：视角段切换连拍 5 张
#   tools/g115_gates.sh dim   <实例> <enter|leave> [帧数=6] [间隔ms=120] # G115-4/5：连拍 + 收尾帧
#   tools/g115_gates.sh cycles <实例> [轮数=20]                        # G115-8：反复进出
#
# 截图目录默认 docs/debug_shots/fade/，可用 OUTDIR 覆盖；日志默认 run/logs/latest.log，可用 LOGFILE 覆盖。
set -u

# Git Bash 会把 "/worldbox ..." 当成路径改写成 "C:/Program Files/Git/worldbox ..."，
# 指令就发不出去了（客户端只会回 unknown_command）。必须关掉 MSYS 的路径转换。
export MSYS_NO_PATHCONV=1

MCADB="${MCADB:-D:/app/mc-ai-scaffold/bin/mcadb.cmd}"
OUTDIR="${OUTDIR:-docs/debug_shots/fade}"
LOGFILE="${LOGFILE:-run/logs/latest.log}"

if [ $# -lt 2 ]; then
    sed -n '2,12p' "$0"
    exit 1
fi

MODE="$1"
INST="$2"

mkdir -p "$OUTDIR"

now_ms() { date +%s%3N 2>/dev/null || echo "$(($(date +%s) * 1000))"; }

LAST_TOOK=0
# 截图直接打 HTTP：mcadb.cmd 每张要 0.7 秒（PowerShell 启动开销），120ms 的连拍节奏根本跟不上；
# curl 打 /api/screen/shot 只要 ~95ms，一帧一张够用。端口默认 25641（本工区 aiscaffold 配置）。
PORT="${PORT:-25641}"
shot() {
    local path="$1" label="$2" t0 t1 size
    rm -f "$path"
    t0=$(now_ms)
    curl.exe -s -S --max-time 10 --ssl-no-revoke -o "$path" "http://127.0.0.1:$PORT/api/screen/shot" > /dev/null 2>&1
    t1=$(now_ms)
    LAST_TOOK=$((t1 - t0))
    size=$(stat -c %s "$path" 2>/dev/null || echo 0)
    echo "$label t=$t1 took=${LAST_TOOK}ms bytes=$size file=$path"
}

# /worldbox enter|leave 这类服务端指令走不了 /api/clientcommand：那个接口先查「指令表第一个词」，
# 客户端指令表里没有 worldbox 的服务端子节点就直接回 unknown_command（不是权限问题）。
# 所以改走聊天栏注入：先 /api/input/text 打字（没界面时它自己按 T 开聊天栏），再按 ENTER 提交。
chat_command() {
    curl.exe -s -S --max-time 10 --ssl-no-revoke -X POST "http://127.0.0.1:$PORT/api/input/text" \
        -H "Content-Type: application/json" \
        -d "{\"text\":\"$1\"}" > /dev/null 2>&1
    sleep 0.05
    curl.exe -s -S --max-time 10 --ssl-no-revoke -X POST "http://127.0.0.1:$PORT/api/input/key" \
        -H "Content-Type: application/json" \
        -d '{"key":"ENTER"}' > /dev/null 2>&1
}

# 优先直通；直通说 unknown_command 就落回聊天栏（服务端指令）
send() {
    local out
    out=$(curl.exe -s -S --max-time 10 --ssl-no-revoke -X POST "http://127.0.0.1:$PORT/api/clientcommand" \
        -H "Content-Type: application/json" \
        -d "{\"command\":\"$1\"}" 2>/dev/null | tr -d '\r')
    case "$out" in
        *unknown_command*|"") chat_command "$1" ;;
    esac
}

# 发指令并把返回原文打出来（诊断行靠它取证）
send_out() {
    echo "--- $1"
    local out
    out=$(curl.exe -s -S --max-time 10 --ssl-no-revoke -X POST "http://127.0.0.1:$PORT/api/clientcommand" \
        -H "Content-Type: application/json" \
        -d "{\"command\":\"$1\"}" 2>&1 | tr -d '\r')
    echo "$out"
    case "$out" in
        *unknown_command*) echo "（客户端指令表里没有，改走聊天栏注入）"; chat_command "$1" ;;
    esac
}

# MC 的 latest.log 在这台机器上是 GBK 写的，脚本里的中文 pattern 是 UTF-8。
# 凡是要匹配中文日志行，先过一遍 iconv；iconv 不可用就退回原文（英文 pattern 仍能命中）。
log_tail_utf8() {
    local base="$1"
    tail -n +$((base + 1)) "$LOGFILE" 2>/dev/null | tr -d '\r' \
        | { iconv -f GBK -t UTF-8 2>/dev/null || cat; }
}

# 等日志里出现第 n 行之后的 "fade start"，最多等 $2 毫秒
wait_fade_start() {
    local base="$1" limit_ms="$2" waited=0
    while [ "$waited" -lt "$limit_ms" ]; do
        local total
        total=$(wc -l < "$LOGFILE" 2>/dev/null || echo 0)
        if [ "$total" -gt "$base" ]; then
            if tail -n $((total - base)) "$LOGFILE" 2>/dev/null | grep -q "fade start"; then
                echo "fade start 出现在 t=$(now_ms)"
                return 0
            fi
        fi
        sleep 0.03
        waited=$((waited + 30))
    done
    echo "等 fade start 超时（${limit_ms}ms）"
    return 1
}

case "$MODE" in
diag)
    # 只打诊断行（/worldbox view fade）与当前界面，用来记录「过渡结束时状态回到 IDLE」
    send_out "/worldbox view fade"
    echo "--- /api/screen/ui"
    "$MCADB" -s "$INST" ui 2>&1 | tr -d '\r' | head -20
    ;;
idle)
    # G115-7：什么都不按，连拍 3 张。顺带确认这段时间没有任何 fade 日志（不该过渡时不过渡）。
    # 世界里的云、水、草都会自己动，静止三张也可能有像素差；先在 tick 层冻住再拍，
    # 冻不住（命令不可用）就照常拍，报告里如实写。
    BASE=$(wc -l < "$LOGFILE" 2>/dev/null || echo 0)
    echo "--- /tick freeze"
    "$MCADB" -s "$INST" command "/tick freeze" 2>&1 | tr -d '\r' | tail -3
    sleep 0.3
    for i in 1 2 3; do
        shot "$OUTDIR/idle-$i.png" "idle$i"
        sleep 0.25
    done
    echo "--- /tick unfreeze"
    "$MCADB" -s "$INST" command "/tick unfreeze" 2>&1 | tr -d '\r' | tail -3
    echo "--- 这三张期间新增的 fade 日志（应为空）"
    log_tail_utf8 "$BASE" | grep "fade" || echo "（无）"
    ;;
phase)
    # G115-6：视角段切换连拍 5 张。
    # 工单写的是「俯瞰滚轮降到近景」，但 aiscaffold 没有滚轮注入端点。滚轮在这个模组里唯一的作用
    # 就是改相机高度、让 ViewState 按高度换 phase，所以这里有两种等价触发手段：
    #   tp    —— 首选：/tp 把相机挪到高/低两档，走完整的 dwell 400ms → beginFade 自动通路
    #   force —— 备选：/worldbox view force 走同一条 beginFade → transitionGeneration++ 通路
    #            （ViewState.java:156-163），立刻开始不等 400ms
    # 报告里要写明实际用的是哪一种。
    TARGET="${3:?需要 near 或 overview}"
    HOW="${4:-tp}"
    BASE=$(wc -l < "$LOGFILE" 2>/dev/null || echo 0)
    # 过渡前的旧画面参考帧（此时还是原来那个视角段）
    shot "$OUTDIR/phase-pre.png" "phase-pre"
    if [ "$HOW" = "tp" ]; then
        # 沙盘海平面 y=66：y=200 → 相对 134 → 俯瞰；y=70 → 相对 4 → 近景
        if [ "$TARGET" = "overview" ]; then HEIGHT=200; else HEIGHT=70; fi
        send "/worldbox view force auto"
        send "/tp @s ~ $HEIGHT ~"
        echo "tp 到 y=$HEIGHT（$TARGET）at t=$(now_ms)"
    else
        send "/worldbox view force $TARGET"
    fi
    # 视角段过渡只有 300ms：盯日志的 fade start，抢在 progress 还小的时候开拍
    wait_fade_start "$BASE" 6000 || echo "没等到 fade start（视角段没触发过渡？）"
    COUNT=5
    i=1
    while [ "$i" -le "$COUNT" ]; do
        shot "$OUTDIR/phase-$i.png" "phase$i"
        i=$((i + 1))
    done
    sleep 1.5
    shot "$OUTDIR/phase-post.png" "phase-post"
    # 收尾：清掉 forced，别把整个世界留在强制视角里
    send "/worldbox view force auto"
    echo "phase 连拍完成（5 张 + 过渡前参考帧 + 收尾帧，触发方式=$HOW）。日志基线行=$BASE"
    echo "--- 本轮新增的 fade 日志"
    log_tail_utf8 "$BASE" | grep "fade" || echo "（无）"
    ;;
dim)
    ACTION="${3:?需要 enter 或 leave}"
    # COUNT 是最后一个文件名序号：prefix-1（过渡前）已经拍过，循环补 prefix-2..prefix-COUNT，
    # 所以总数正好是 COUNT 张（默认 6 = 工单要求的「前 1 张 + 之后 5 张」）。
    COUNT="${4:-6}"
    INTERVAL_MS="${5:-120}"
    if [ "$ACTION" = "enter" ]; then CMD="/worldbox enter"; PREFIX=enter; else CMD="/worldbox leave"; PREFIX=leave; fi

    BASE=$(wc -l < "$LOGFILE" 2>/dev/null || echo 0)
    shot "$OUTDIR/$PREFIX-1.png" "pre"
    send "$CMD"
    echo "command $CMD sent at t=$(now_ms)"
    if wait_fade_start "$BASE" 8000; then
        i=2
        while [ "$i" -le "$COUNT" ]; do
            # 帧间隔按 INTERVAL_MS 摊开（上一张的拍摄耗时本身也算在里面）
            if [ "$i" -gt 2 ]; then
                sleep "$(awk -v ms="$INTERVAL_MS" -v took="$LAST_TOOK" \
                    'BEGIN { d = (ms - took) / 1000; if (d > 0) printf "%.3f", d; else printf "0" }')"
            fi
            shot "$OUTDIR/$PREFIX-$i.png" "frame$i"
            i=$((i + 1))
        done
        sleep 1.5
        shot "$OUTDIR/$PREFIX-post.png" "post"
    else
        echo "没等到 fade start，画面可能没过渡；补拍 post"
        sleep 1.5
        shot "$OUTDIR/$PREFIX-post.png" "post"
    fi
    echo "--- 本轮新增的 fade 日志"
    log_tail_utf8 "$BASE" | grep "fade" || echo "（无）"
    ;;
cycles)
    ROUNDS="${3:-20}"
    BASE=$(wc -l < "$LOGFILE" 2>/dev/null || echo 0)
    i=1
    while [ "$i" -le "$ROUNDS" ]; do
        send "/worldbox enter"
        sleep 3.2
        send "/worldbox leave"
        sleep 3.2
        echo "cycle $i/$ROUNDS done at $(date +%H:%M:%S)"
        i=$((i + 1))
    done
    sleep 1.0
    send_out "/worldbox view fade"
    # 贴图建/废配对（只统计本轮新增的日志行）
    echo "--- 本轮 fade 日志计数"
    tail -n +$((BASE + 1)) "$LOGFILE" 2>/dev/null | tr -d '\r' \
        | { iconv -f GBK -t UTF-8 2>/dev/null || cat; } \
        | grep -o "fade 贴图创建\|fade start reason=dimension\|fade start reason=view\|fade end reason=[^ ]*" \
        | sort | uniq -c
    echo "--- 本轮 GL 报错（应为空）"
    tail -n +$((BASE + 1)) "$LOGFILE" 2>/dev/null | tr -d '\r' \
        | { iconv -f GBK -t UTF-8 2>/dev/null || cat; } \
        | grep -i "GL_INVALID\|OpenGL error\|fade 抓帧抛异常\|fade 贴图释放失败" || echo "（无）"
    ;;
*)
    echo "未知模式: $MODE" >&2
    exit 1
    ;;
esac