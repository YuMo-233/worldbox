#!/usr/bin/env bash
# 通用层：起 / 停一个开发态客户端进程。不认模组、不认世界、不认场景。
#
# 用法：
#   ci/visual/client.sh start     起客户端并等 HTTP 接口就绪（DISPLAY 由 headless.sh 备好）
#   ci/visual/client.sh stop       收尾：杀掉本次新起的游戏 JVM 与 gradle 包装进程
#
# 可变项（环境变量）：
#   VB_GRADLE_TASK   默认 runClient
#   VB_CLIENT_ARGS   传给游戏的程序参数，默认 "--width 854 --height 480"
#   VB_RUN_LOG       客户端 stdout/stderr 落盘位置，默认 build/visual-client.log
#   VB_RUN_TIMEOUT   等接口就绪的上限秒数，默认 900
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=./lib.sh
. "$HERE/lib.sh"

VB_GRADLE_TASK="${VB_GRADLE_TASK:-runClient}"
VB_CLIENT_ARGS="${VB_CLIENT_ARGS:---width 854 --height 480}"
VB_RUN_LOG="${VB_RUN_LOG:-build/visual-client.log}"
VB_RUN_TIMEOUT="${VB_RUN_TIMEOUT:-900}"
VB_PIDFILE="${VB_PIDFILE:-build/visual-client.pid}"
VB_JAVA_BEFORE="${VB_JAVA_BEFORE:-build/java-before.txt}"

cmd_start() {
    mkdir -p "$(dirname "$VB_RUN_LOG")" "$(dirname "$VB_PIDFILE")" "$(dirname "$VB_JAVA_BEFORE")"
    # 记下启动前的 java 进程：之后「新冒出来的那些」才是本次的游戏 JVM。
    # （Gradle 守护进程在 build 阶段就已经在了，不能误杀它。）
    pgrep -x java | sort -n >"$VB_JAVA_BEFORE" || true
    echo "[vb] 启动前 java 进程：$(wc -l <"$VB_JAVA_BEFORE") 个"

    : >"$VB_RUN_LOG"
    # --args 是 Gradle JavaExec 的标准口子；MDG 的 runClient 任务直接继承。
    nohup ./gradlew "$VB_GRADLE_TASK" --console=plain --args="$VB_CLIENT_ARGS" \
        >>"$VB_RUN_LOG" 2>&1 &
    echo $! >"$VB_PIDFILE"
    echo "[vb] gradle 包装进程 pid=$(cat "$VB_PIDFILE")，日志 $VB_RUN_LOG"

    if vb_wait_client "$VB_RUN_TIMEOUT" "$VB_RUN_LOG"; then
        echo "[vb] HTTP 接口就绪：$(vb_get /api/health)"
        return 0
    fi
    echo "[vb] 【失败】客户端没起来，日志尾部：" >&2
    tail -n 120 "$VB_RUN_LOG" >&2 || true
    return 1
}

cmd_stop() {
    local i pid
    echo "== 收尾：停客户端 =="
    # 先掐本次新起的游戏 JVM（它才是吃内存的那个），再掐 gradle 包装进程
    for pid in $(pgrep -x java || true); do
        if ! grep -qx "$pid" "$VB_JAVA_BEFORE" 2>/dev/null; then
            echo "[vb] TERM 游戏 JVM $pid"
            kill -TERM "$pid" 2>/dev/null || true
        fi
    done
    if [ -f "$VB_PIDFILE" ]; then
        pid=$(cat "$VB_PIDFILE")
        kill -TERM "$pid" 2>/dev/null || true
    fi
    for ((i = 0; i < 30; i++)); do
        local alive=0
        for pid in $(pgrep -x java || true); do
            grep -qx "$pid" "$VB_JAVA_BEFORE" 2>/dev/null || alive=$((alive + 1))
        done
        [ "$alive" -eq 0 ] && break
        sleep 1
    done
    for pid in $(pgrep -x java || true); do
        if ! grep -qx "$pid" "$VB_JAVA_BEFORE" 2>/dev/null; then
            echo "[vb] KILL 残留 JVM $pid"
            kill -KILL "$pid" 2>/dev/null || true
        fi
    done
    if [ -n "${VB_XVFB_PID:-}" ]; then
        kill -TERM "$VB_XVFB_PID" 2>/dev/null || true
        echo "[vb] 停 Xvfb $VB_XVFB_PID"
    fi
    echo "[vb] 客户端已停；日志尾 40 行："
    tail -n 40 "$VB_RUN_LOG" 2>/dev/null || true
}

case "${1:-}" in
    start) cmd_start ;;
    stop) cmd_stop ;;
    *)
        echo "用法：$0 start|stop" >&2
        exit 2
        ;;
esac