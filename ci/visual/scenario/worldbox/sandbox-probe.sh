#!/usr/bin/env bash
# 沙盘结构性读数的公共层（Item 146 鼠标交接 / Item 138 右键拖拽 云端场景共用）。
#
# 只负责「把客户端摆到能读数的状态」：建世界 → 进沙盘 → 冻结时间天气 → 按**相机高度**切段
# → 读 /api/state 与 /worldbox view info。**这里一条断言都没有**，断言写在各场景脚本里，
# 结果落成一张 TSV（见 sp_check），由 *-gate.sh 读出来判红绿。
#
# 为什么不用 /worldbox view force 切段：那是调试用的强制档，渐变走完会清掉再按高度重算，
# 一清就可能来回翻一轮（多出两次交接），读数就不是「人类真的滚一下轮」的样子。
# 高度变了、状态机自己切，才是真路径。
set -uo pipefail
SP_HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=../../lib.sh
. "$SP_HERE/../../lib.sh"

# 日志：云端以控制台重定向（VB_RUN_LOG）为准，本机直跑退回 run/logs/latest.log。
# 两条都收 log4j 的 INFO（[worldbox] 行两处都在），谁在就用谁。
SP_LOG="${SP_LOG:-${VB_RUN_LOG:-${VB_RUN_DIR:-run}/logs/latest.log}}"
SP_OUT="${VB_OUT_DIR:-build/cloud-sandbox}"
mkdir -p "$SP_OUT" 2>/dev/null || true
# 断言原文落这里：判据脚本读同一份，artifact 里也留档
SP_RESULT="${SP_RESULT:-$SP_OUT/assertions.tsv}"
: >"$SP_RESULT"
SP_FAILS=0
SP_CHECKS=0

sp_srv() {
    local r
    r=$(vb_server_cmd "$1")
    printf '  > %s\n    <= %s\n' "$1" "${r:0:200}"
}

sp_cli() {
    local r
    r=$(vb_cmd "$1")
    printf '  > %s\n    <= %s\n' "$1" "${r:0:200}"
}

# ---------------------------------------------------------------- 日志读数
sp_log_lines() {
    local n
    n=$(wc -l <"$SP_LOG" 2>/dev/null)
    printf '%s' "${n:-0}"
}

sp_since() { tail -n +$(($1 + 1)) "$SP_LOG" 2>/dev/null; }

# sp_wait_line <mark> <正则> [超时秒] → 打印 mark 之后最后一条匹配行
sp_wait_line() {
    local mark="$1" pat="$2" limit="${3:-30}" waited=0 hit
    while :; do
        hit=$(sp_since "$mark" | grep -aE -- "$pat" | tail -1)
        if [ -n "$hit" ]; then
            printf '%s\n' "$hit"
            return 0
        fi
        [ "$waited" -ge "$limit" ] && return 1
        sleep 2
        waited=$((waited + 2))
    done
}

# sp_count <mark> <正则> → mark 之后匹配条数
sp_count() { sp_since "$1" | grep -acE -- "$2" || true; }

# ---------------------------------------------------------------- 状态读数
# /api/state 是脚手架自带的客户端状态，比抠日志稳：player 坐标、screen 名、
# screen.mouseGrabbed 都在里面（见 mc-ai-scaffold client/ClientState.java）。
sp_state() {
    local json kv
    json=$(vb_get /api/state) || {
        echo "  【失败】/api/state 没回" >&2
        return 1
    }
    kv=$(SP_JSON="$json" python3 - <<'PY'
import json
import os

d = json.loads(os.environ.get("SP_JSON") or "{}")
p = d.get("player") or {}
s = d.get("screen") or {}
print("ST_OK=%s" % ("true" if d.get("ok") else "false"))
print("ST_DIM=%s" % (p.get("dimension") or "null"))
print("ST_X=%s" % p.get("x", "nan"))
print("ST_Y=%s" % p.get("y", "nan"))
print("ST_Z=%s" % p.get("z", "nan"))
print("ST_YAW=%s" % p.get("yaw", "nan"))
print("ST_PITCH=%s" % p.get("pitch", "nan"))
print("ST_SCREEN=%s" % (s.get("name") or "null"))
print("ST_GRABBED=%s" % ("true" if s.get("mouseGrabbed") else "false"))
PY
) || return 1
    eval "$kv"
}

# /worldbox view info 两行（投影 / 操控）解析成 SP_* 全局量。
# 视角段用模组自己的 describe()：OVERVIEW / NEAR / OVERVIEW(渐变中) / OUTSIDE。
sp_info() {
    local mark ctrl proj kv
    mark=$(sp_log_lines)
    vb_cmd '/worldbox view info' >/dev/null 2>&1
    ctrl=$(sp_wait_line "$mark" '\[worldbox\] 操控 ' 30) || {
        echo "  【失败】/worldbox view info 没回「操控」行（客户端没响应？）" >&2
        return 1
    }
    proj=$(sp_wait_line "$mark" '\[worldbox\] 投影 ' 30) || proj=''
    SP_CTRL_RAW="$ctrl"
    SP_PROJ_RAW="$proj"
    kv=$(SP_C="$ctrl" SP_P="$proj" python3 - <<'PY'
import os
import re

c = os.environ.get("SP_C", "")
p = os.environ.get("SP_P", "")


def g(pat, s, d="?"):
    m = re.search(pat, s)
    return m.group(1) if m else d


rows = {
    "SP_PHASE": g(r"视角段=(\S+)", c),
    "SP_CAMY": g(r"相机高度=(-?[\d.]+)", c, "nan"),
    "SP_REL": g(r"离海平面=(-?[\d.]+)", c, "nan"),
    "SP_GRAB": g(r"鼠标grab=(\S+)", c),
    "SP_LOCKYAW": g(r"锁yaw=(\S+)", c),
    "SP_GESTURE": g(r"手势=(\S+)", c),
    "SP_HALF": g(r"halfHeight=(-?[\d.]+)", p, "nan"),
    "SP_FOV": g(r"fov=([\d.]+)", p, "nan"),
    "SP_ACTIVE": g(r"active=(\w+)", p),
    "SP_PROJ": g(r"投影 (\w+)", p),
}
for k, v in rows.items():
    print("%s=%s" % (k, v))
PY
)
    eval "$kv"
    # 海平面 = 相机高度 - 离海平面（模组自己算的，比常量稳）
    SP_SEA=$(awk -v a="$SP_CAMY" -v b="$SP_REL" 'BEGIN{
        if (a == "nan" || b == "nan") print "66"; else printf "%.3f", a - b }')
}

sp_show() {
    printf '  读数：视角段=%s 相机高度=%s 离海平面=%s 鼠标grab=%s | halfHeight=%s fov=%s active=%s | state: dim=%s grab=%s screen=%s\n' \
        "$SP_PHASE" "$SP_CAMY" "$SP_REL" "$SP_GRAB" "${SP_HALF:-?}" "${SP_FOV:-?}" "${SP_ACTIVE:-?}" \
        "${ST_DIM:-?}" "${ST_GRABBED:-?}" "${ST_SCREEN:-?}"
}

# ---------------------------------------------------------------- 世界
sp_wait_sandbox() {
    local tries=0 i
    while [ "$tries" -lt 3 ]; do
        for i in 1 2 3 4 5 6; do
            if sp_state && [ "$ST_DIM" = "worldbox:sandbox" ]; then
                echo "  已在沙盘维度（玩家 $ST_X/$ST_Y/$ST_Z）"
                return 0
            fi
            sleep 5
        done
        tries=$((tries + 1))
        echo "  【重试 $tries】玩家仍在 ${ST_DIM:-未知}，补发 worldbox enter" >&2
        sp_srv '/execute as @a run worldbox enter'
        sleep 3
    done
    echo "  【失败】三轮补发后仍不在沙盘维度" >&2
    return 1
}

# 建世界 + 进沙盘 + 冻结。不给玩家名写死：一律 execute as @a，云端/本机都对得上。
sp_setup_world() {
    local world="$1" seed="$2"
    echo "== 建世界（$world，种子 $seed） =="
    VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
        "{\"name\":\"$world\",\"seed\":\"$seed\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}"
    echo
    sleep 3
    sp_srv '/execute as @a run worldbox enter'
    sleep 5
    sp_wait_sandbox || true
    echo "== 冻结（旁观 + 时间 + 天气 + 模拟速度 0） =="
    sp_srv '/execute as @a run gamemode spectator @s'
    sp_srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
    sp_srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
    sp_srv '/execute in worldbox:sandbox run time set 6000'
    sp_srv '/execute in worldbox:sandbox run weather clear'
    sp_srv '/worldbox sim speed 0'
    sleep 2
}

# 记一个水平锚点：之后所有 tp 只改高度，XZ 一律钉回这里，
# 免得「拖动 200 像素」的位移被别的东西掺进 XZ。
sp_anchor() {
    sp_state || return 1
    ANCHOR_X="$ST_X"
    ANCHOR_Z="$ST_Z"
    echo "  锚点 XZ=($ANCHOR_X, $ANCHOR_Z)"
}

# sp_tp_height <离海平面高度> [yaw] [pitch]
sp_tp_height() {
    local rel="$1" yaw="${2:-0}" pitch="${3:-90}" y
    y=$(awk -v s="$SP_SEA" -v h="$rel" 'BEGIN{printf "%.3f", s + h}')
    # 发两次：俯瞰段的相机锁会把 pitch 钉回 90，第一次可能被吃掉（G168 踩过）
    sp_srv "/execute as @a at @s run tp @s $ANCHOR_X $y $ANCHOR_Z $yaw $pitch"
    sleep 1
    sp_srv "/execute as @a at @s run tp @s $ANCHOR_X $y $ANCHOR_Z $yaw $pitch"
}

# sp_wait_phase <NEAR|OVERVIEW> [超时秒]：等到状态机自己切过去（渐变中不算到位）
sp_wait_phase() {
    local want="$1" limit="${2:-60}" waited=0
    while [ "$waited" -lt "$limit" ]; do
        if sp_info; then
            case "$SP_PHASE" in
                *渐变中*) ;;
                "$want")
                    sp_show
                    return 0
                    ;;
            esac
        fi
        sleep 2
        waited=$((waited + 2))
    done
    echo "  【失败】等了 ${limit}s 没到 $want（最后 ${SP_PHASE:-?}）" >&2
    return 1
}

# ---------------------------------------------------------------- 断言
# sp_check <编号> <期望> <实测> <PASS|FAIL> [备注]
sp_check() {
    local id="$1" want="$2" got="$3" verdict="$4" note="${5:-}"
    SP_CHECKS=$((SP_CHECKS + 1))
    [ "$verdict" = "FAIL" ] && SP_FAILS=$((SP_FAILS + 1))
    printf '%s\t期望 %s\t实测 %s\t%s\t%s\n' "$id" "$want" "$got" "$verdict" "$note" >>"$SP_RESULT"
    printf '  [%s] %s：期望 %s，实测 %s%s\n' "$verdict" "$id" "$want" "$got" "${note:+（$note）}"
}

sp_summary() {
    echo
    echo "== 断言汇总：$((SP_CHECKS - SP_FAILS))/$SP_CHECKS 通过（失败 $SP_FAILS） =="
    cat "$SP_RESULT"
    if [ -n "${GITHUB_STEP_SUMMARY:-}" ] && [ -f "$SP_RESULT" ]; then
        {
            echo "### 断言原文（$(basename "$SP_RESULT")）"
            echo '```'
            cat "$SP_RESULT"
            echo '```'
        } >>"$GITHUB_STEP_SUMMARY"
    fi
}
