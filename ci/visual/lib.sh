#!/usr/bin/env bash
# 通用层：mc-ai-scaffold HTTP 客户端 + 分段计时。
#
# 这一层**不含任何本项目专属的东西**——没有 worldbox / 世界种子 / 门禁断言，
# 也不认具体哪个仓库。所有可变项走环境变量（VB_PORT / VB_BASE / 超时）。
# 将来整块搬到 mc-ai-scaffold（做成 reusable workflow 的动作脚本）时，
# 本文件可以原样带走。
#
# 用法：在别的脚本里 `. "$(dirname "$0")/lib.sh"`，调用者自己负责 set -euo pipefail。

# ---------------------------------------------------------------- HTTP 客户端
VB_PORT="${VB_PORT:-25599}"
VB_BASE="${VB_BASE:-http://127.0.0.1:${VB_PORT}}"
# 建世界最长 180 s（scaffold 侧的 CREATE_TIMEOUT_MS），HTTP 超时必须比它宽。
VB_HTTP_TIMEOUT="${VB_HTTP_TIMEOUT:-60}"

vb_curl() { curl -sS --max-time "$VB_HTTP_TIMEOUT" "$@"; }

# GET <path>
vb_get() { vb_curl "$VB_BASE$1"; }

# POST <path> <json-body>
vb_post() { vb_curl -H 'Content-Type: application/json' -X POST --data "$2" "$VB_BASE$1"; }

# 调 scaffold 注册函数：vb_call client.createWorld '{"name":"x","seed":"1"}'
vb_call() {
    local args="${2:-}"
    [ -n "$args" ] || args='{}'
    vb_post /api/call "{\"name\":\"$1\",\"args\":$args}"
}

# 发一条游戏指令（客户端指令优先，否则交服务端）。参数里带引号/空格也安全：
# JSON 转义交给 python3 的标准库，不吃 shell 的亏。
vb_cmd() {
    local body
    body=$(python3 -c 'import json,sys; print(json.dumps({"command": sys.argv[1]}))' "$1")
    vb_post /api/clientcommand "$body"
}

# 以**服务端控制台**身份（权限 4）执行一条指令：scaffold 的 mc.runCommand。
#
# 为什么要这个而不只用 vb_cmd：vb_cmd 走 /api/clientcommand，它先在客户端指令表里找，
# 找不到才转发服务端 —— 但只要指令的**第一个词**同时存在于客户端指令表（NeoForge 把
# 客户端 / 服务端两张表并给补全用），scaffold 就判「这是客户端指令」，直接回
# unknown_command，永远到不了服务端。worldbox 的客户端侧注册了 /worldbox view，
# 于是所有 /worldbox 服务端子指令都会被这条规则吃掉（实测：setup / sim / ui 全是
# unknown_command）。服务端指令一律走这里。
vb_server_cmd() {
    local args
    args=$(python3 -c 'import json,sys; print(json.dumps({"command": sys.argv[1]}))' "$1")
    vb_call mc.runCommand "$args"
}

# 拍一张整帧 PNG 到 <file>。只存盘，绝不回看。
vb_shot() { vb_curl --max-time 120 -o "$1" "$VB_BASE/api/screen/shot"; }

# 等 /api/health 报 client=true（客户端侧 scaffold 已起来）。
# vb_wait_client <超时秒> [日志文件]
vb_wait_client() {
    local limit="${1:-600}" log="${2:-}" i
    for ((i = 0; i < limit; i++)); do
        if vb_get /api/health 2>/dev/null | grep -q '"client":true'; then
            return 0
        fi
        # 客户端进程已经死了就别干等了
        if [ -n "$log" ] && [ -f "$log" ] && grep -qa -m1 -E 'Process .* finished with non-zero|BUILD FAILED' "$log"; then
            echo "[vb] 客户端进程已退出，看 $log" >&2
            return 1
        fi
        sleep 1
    done
    echo "[vb] 等客户端超时（${limit}s）" >&2
    return 1
}

# ---------------------------------------------------------------- 分段计时
# 只打「标记名 + 绝对毫秒」，谁开始谁结束由汇总阶段按标记名配对算，
# 这样跨 shell step 的分段（环境 / 构建、 客户端 / 拍图、 收尾）也能串起来。
VB_TIMING_FILE="${VB_TIMING_FILE:-${GITHUB_WORKSPACE:-$PWD}/build/visual-timing.tsv}"

vb_mark() {
    mkdir -p "$(dirname "$VB_TIMING_FILE")"
    printf '%s\t%s\n' "$1" "$(date +%s%3N)" >>"$VB_TIMING_FILE"
}

# 读标记表，按固定配对打印分段耗时（秒），并可选写进 $GITHUB_STEP_SUMMARY。
vb_timing_summary() {
    [ -f "$VB_TIMING_FILE" ] || { echo "(没有计时数据 $VB_TIMING_FILE)"; return 0; }
    awk -F'\t' '
        { t[$1] = $2 }
        # 两端标记都在才算得出耗时；缺一端就报「未测到」，不要把缺项当 0 算成天文数字
        function span(a, b) { return ((a in t) && (b in t)) ? (t[b] - t[a]) / 1000.0 : -1 }
        END {
            n = split("env build client shoot teardown total", names, " ")
            label["env"]      = "环境准备"
            label["build"]    = "构建"
            label["client"]   = "客户端启动"
            label["shoot"]    = "拍图"
            label["teardown"] = "收尾"
            label["total"]    = "一轮总耗时"
            d["env"]      = span("t0",           "env_end")
            d["build"]    = span("build_start",  "build_end")
            d["client"]   = span("client_start", "client_ready")
            d["shoot"]    = span("client_ready", "shoot_end")
            d["teardown"] = span("shoot_end",    "teardown_end")
            d["total"]    = span("t0",           "teardown_end")
            print "分段耗时（秒）"
            for (i = 1; i <= n; i++) {
                k = names[i]
                if (d[k] < 0) printf "  %-12s  未测到\n", label[k]
                else          printf "  %-12s  %6.1f\n", label[k], d[k]
            }
        }
    ' "$VB_TIMING_FILE" >"${VB_TIMING_FILE%.tsv}.txt"
    cat "${VB_TIMING_FILE%.tsv}.txt"

    if [ -n "${GITHUB_STEP_SUMMARY:-}" ] && [ -f "${VB_TIMING_FILE%.tsv}.txt" ]; then
        {
            echo '### 分段耗时'
            echo '```'
            cat "${VB_TIMING_FILE%.tsv}.txt"
            echo '```'
        } >>"$GITHUB_STEP_SUMMARY"
    fi
}
