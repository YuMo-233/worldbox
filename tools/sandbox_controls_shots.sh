#!/bin/bash
# Item 64（沙盒鼠标操控）实机取证脚本：G71–G78 读数 + 8 张截图。
#
# 前提：本工区的客户端已经用 ./gradlew runClient 起好（端口 25614），
#       mcgate visual 槽在自己手上。脚本只用 127.0.0.1:25614 的 aiscaffold HTTP 口，
#       不碰别的工区、不杀别的 javaw。
#
# 用法：tools/sandbox_controls_shots.sh <step>
#   health | up | world | enter | basemouse | grab | wheel [up|down] [n] | sweep
#   dragpan | dragright | click5 | pitchtest | locktest | shot <name> | info | mouse | leave | all
set -u

PORT=${PORT:-25614}
API="http://127.0.0.1:$PORT/api"
SHOTS=${SHOTS:-docs/debug_shots}
LOG=${LOG:-run/logs/latest.log}
mkdir -p "$SHOTS" .tmp-gate

# call <function> <json-args>：aiscaffold 的函数调用口
call() {
    curl -s --ssl-no-revoke --max-time 20 -X POST -H "Content-Type: application/json" \
        -d "{\"name\":\"$1\",\"args\":${2:-{\}}}" "$API/call"
}
state() { curl -s --ssl-no-revoke --max-time 6 "$API/state"; }
health() { curl -s --ssl-no-revoke --max-time 6 "$API/health"; }

# 客户端指令：必须走 client.command（控制台的 tp / worldbox enter 会把玩家踢出沙盘）
cmd() { call client.command "{\"command\":$(_json "$1")}" >/dev/null; sleep 0.35; }

# 把字符串塞进 JSON（转义反斜杠和双引号）
_json() { printf '"%s"' "$(printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g')"; }

# 日志是 GBK，读中文前必须 iconv
logu() { iconv -f GBK -t UTF-8 -c "$LOG" 2>/dev/null; }
last() { logu | grep -a "$1" | tail -1; }
grep_n() { logu | grep -a "$1" | tail -"${2:-20}"; }

shot() {
    out="$SHOTS/$1"
    curl -s --ssl-no-revoke --max-time 60 -o "$out" "$API/screen/shot"
    if [ -s "$out" ]; then
        printf '  shot %s  %s bytes\n' "$out" "$(stat -c %s "$out")"
    else
        echo "  shot $out 失败（0 字节）" >&2
        return 1
    fi
}

wait_api() {
    for i in $(seq 1 "${1:-90}"); do
        health 2>/dev/null | grep -q '"ok":true' && { echo "api 就绪（${i}×2s）"; return 0; }
        sleep 2
    done
    echo "api 180 秒没起来" >&2
    return 1
}

# 等玩家真的落在 worldbox:sandbox 且高度图到位（目标格宽 V= 出现）
wait_sandbox() {
    for i in $(seq 1 90); do
        if state 2>/dev/null | grep -q 'worldbox:sandbox'; then
            cmd "/worldbox view info"
            if last "目标格宽 V=" | grep -q "目标格宽 V="; then
                echo "沙盘就绪（${i}×2s）"
                return 0
            fi
        fi
        sleep 2
    done
    echo "沙盘 180 秒没就绪" >&2
    return 1
}

# 把本工区客户端窗口拉到前台（GLFW 只在窗口 active 时才抓鼠标）
focus_client() {
    pid=$(powershell -NoProfile -Command "(Get-NetTCPConnection -LocalPort $PORT -State Listen -ErrorAction SilentlyContinue).OwningProcess" 2>/dev/null | tr -d '\r' | head -1)
    if [ -n "${pid:-}" ]; then
        powershell -NoProfile -ExecutionPolicy Bypass -File .tmp-gate/focus.ps1 -TargetPid "$pid" 2>/dev/null | sed 's/^/  /'
    else
        echo "  没找到占着 $PORT 的客户端，跳过拉前台" >&2
    fi
}

case "${1:-health}" in
health)
    wait_api "${2:-90}"
    health; echo; state | head -c 700; echo
    ;;
up)
    # 起客户端：端口 25614、关掉暂停、日志留档
    if health 2>/dev/null | grep -q '"ok":true'; then
        echo "== 25614 上已经有客户端在跑，不重复启动"
        exit 0
    fi
    echo "== 起客户端"
    JAVA_TOOL_OPTIONS="-Xmx3G -Xms512M" \
        ./gradlew runClient --console=plain --no-daemon > .tmp-gate/client.log 2>&1 &
    wait_api 180
    ;;
world)
    echo "== 进世界 viewstate（已有存档就读，读不到再新开）"
    if state | grep -q '"world":true'; then
        echo "已有世界在跑，跳过建世界"
    else
        call client.enterWorld '{"world":"viewstate"}'
        sleep 4
        if ! state | grep -q '"world":true'; then
            echo "  没找到存档，新开一个"
            call client.createWorld '{"name":"viewstate","seed":"20260406","gamemode":"creative"}'
        fi
    fi
    sleep 3
    state | head -c 500; echo
    ;;
enter)
    # /worldbox enter 带权限树 host 门：client.command 跑会 unknown_command，
    # 必须再套一层 /execute as <玩家> at <玩家> run 走服务端身份。
    echo "== 进沙盘（/execute as … run worldbox enter）"
    if ! state 2>/dev/null | grep -q 'worldbox:sandbox'; then
        cmd "/execute as Dev at Dev run worldbox enter"
        sleep 2
    fi
    wait_sandbox
    cmd "/worldbox view force auto"
    cmd "/worldbox view info"
    last "视角状态："
    ;;
mouse)
    cmd "/worldbox view mouse"; sleep 0.3
    last "鼠标 grabbed="
    ;;
grab)
    echo "== G71 抓取拦截"
    cmd "/worldbox view mouse"; sleep 0.3
    echo "  进沙盘后: $(last '鼠标 grabbed=')"
    cmd "/worldbox view grab"; sleep 0.5
    echo "  调 grabMouse() 后: $(last '抓取测试')"
    cmd "/worldbox view mouse"; sleep 0.3
    echo "  再读一次: $(last '鼠标 grabbed=')"
    ;;
wheel)
    dir=${2:-up}
    n=${3:-5}
    echo "== G73/G74 滚轮 $dir ×$n"
    for i in $(seq 1 "$n"); do
        cmd "/worldbox view wheel $dir"
        sleep 0.4
        echo "  $(last '滚轮 dir=')"
    done
    sleep 1
    cmd "/worldbox view info"; sleep 0.4
    echo "  $(last '投影 PERSPECTIVE\|投影 ORTHO\|投影 BLEND')"
    echo "  $(last '性能 fps=')"
    ;;
sweep)
    # G74：一路滚到底（PERSPECTIVE weight=0）再一路滚回顶（ORTHO weight=1，fov 不变）
    echo "== G74 滚到底（下 ×72）"
    for i in $(seq 1 72); do cmd "/worldbox view wheel down"; done
    sleep 2.5
    cmd "/worldbox view info"; sleep 0.4
    echo "  底: $(last '滚轮 dir=')"
    echo "  底: $(last '投影 PERSPECTIVE\|投影 ORTHO\|投影 BLEND')"
    echo "  底: $(last '视角状态：')"
    echo "== G74 滚回顶（上 ×72）"
    for i in $(seq 1 72); do cmd "/worldbox view wheel up"; done
    sleep 2.5
    cmd "/worldbox view info"; sleep 0.4
    echo "  顶: $(last '滚轮 dir=')"
    echo "  顶: $(last '投影 PERSPECTIVE\|投影 ORTHO\|投影 BLEND')"
    echo "  顶: $(last '视角状态：')"
    echo "  顶: $(last '投影 ORTHO weight=')"
    ;;
dragpan)
    echo "== G75 左键横拖 200 px（平移只动 XZ、yaw 不变）"
    cmd "/worldbox view mouse"; sleep 0.3
    echo "  前: $(last '鼠标 grabbed=')"
    cmd "/worldbox view drag gesture left 200 0"; sleep 1.0
    echo "  动作: $(last '拖拽模拟')"
    cmd "/worldbox view mouse"; sleep 0.3
    echo "  后: $(last '鼠标 grabbed=')"
    ;;
dragright)
    echo "== G76 右键横拖 200 px（ADR 0013 二次修订：也是平移，朝向一动不动）"
    cmd "/worldbox view mouse"; sleep 0.3
    echo "  前: $(last '鼠标 grabbed=')"
    cmd "/worldbox view drag gesture right 200 0"; sleep 1.0
    echo "  动作: $(last '拖拽模拟')"
    cmd "/worldbox view mouse"; sleep 0.3
    echo "  后: $(last '鼠标 grabbed=')"
    echo "== G76b 右键上下拖 200 px（同样只平移）"
    cmd "/worldbox view mouse"; sleep 0.3
    echo "  前: $(last '鼠标 grabbed=')"
    cmd "/worldbox view drag gesture right 0 200"; sleep 1.0
    cmd "/worldbox view mouse"; sleep 0.3
    echo "  后: $(last '鼠标 grabbed=')"
    ;;
click5)
    echo "== G77 连点 5 座城（先滚到正交俯瞰，坐标取自 /worldbox view candidates 的 screen=(x,y)）"
    for i in $(seq 1 6); do cmd "/worldbox view wheel up 6"; done
    sleep 2.5
    cmd "/worldbox view info"; sleep 0.4
    echo "  投影: $(last '投影 PERSPECTIVE\|投影 ORTHO\|投影 BLEND')"
    cmd "/worldbox view candidates"; sleep 0.8
    echo "  $(last '候选 共')"
    coords=$(logu | grep -a "候选 city:" | tail -10 | sed -n 's/.*候选 city:\([0-9]*\) screen=(\([0-9.]*\),\([0-9.]*\)).*/\1 \2 \3/p')
    echo "$coords" | sed 's/^/  候选 /'
    n=0
    while read -r id cx cz; do
        [ -z "${id:-}" ] && continue
        n=$((n+1))
        [ "$n" -gt 5 ] && break
        cmd "/worldbox view click $cx $cz"; sleep 0.6
        echo "  点城 #$id ($cx,$cz) → $(last '点击模拟 gui=')"
    done <<< "$coords"
    echo "== 左键拖 200 px 之后选中不许变"
    echo "  拖前: $(last '点击模拟 gui=')"
    cmd "/worldbox view drag gesture left 200 0"; sleep 1.2
    echo "  拖动作: $(last '拖拽模拟')"
    echo "  拖后仍无新的点选日志（拖拽不进 pickAt）：$(last '点击模拟 gui=')"
    echo "== 右键单击（位移 0 < 4 px）：交给原版使用物品，不进 pickAt"
    echo "  右键点前: $(last '点击模拟 gui=')"
    cmd "/worldbox view drag press right"; sleep 0.35
    cmd "/worldbox view drag release"; sleep 0.8
    echo "  右键松开: $(last '拖拽模拟 松开')"
    echo "  右键点后（选中不许变）: $(last '点击模拟 gui=')"
    cmd "/worldbox view mouse"; sleep 0.3
    echo "  右键点后鼠标仍自由: $(last '鼠标 grabbed=')"
    ;;
pitchtest)
    echo "== G78 俯瞰段写 pitch，下一帧必须被按回 90（ADR 0013 二次修订：近景段也锁）"
    cmd "/worldbox view info"; sleep 0.4
    echo "  $(last '投影 PERSPECTIVE\|投影 ORTHO\|投影 BLEND')"
    cmd "/worldbox view pitch 20"; sleep 0.3
    echo "  写入: $(last '俯仰写入')"
    for i in 1 2 3 4; do cmd "/worldbox view mouse"; sleep 0.4; done
    echo "  2 秒后: $(last '鼠标 grabbed=')"
    echo "== G78b 滚到近景再写 pitch：依旧必须被按回 90"
    for i in $(seq 1 24); do cmd "/worldbox view wheel down"; done
    sleep 2
    cmd "/worldbox view pitch 20"; sleep 0.5
    cmd "/worldbox view mouse"; sleep 0.3
    echo "  近景: $(last '鼠标 grabbed=')"
    ;;
locktest)
    echo "== G-lock 朝向锁死：写 yaw/pitch + 拖拽 + 滚轮，前后相机角必须完全一致"
    cmd "/worldbox view mouse"; sleep 0.3
    echo "  前: $(last '鼠标 grabbed=')"
    echo "  前 trap: $(last '沙盒相机 trap')"
    cmd "/worldbox view yaw 45"; sleep 0.3
    echo "  写 yaw: $(last '朝向写入')"
    cmd "/worldbox view pitch 20"; sleep 0.3
    echo "  写 pitch: $(last '俯仰写入')"
    cmd "/worldbox view drag gesture left 200 0"; sleep 0.6
    cmd "/worldbox view drag gesture right 0 200"; sleep 0.6
    cmd "/worldbox view wheel up 3"; sleep 0.8
    cmd "/worldbox view wheel down 3"; sleep 0.8
    cmd "/worldbox view mouse"; sleep 0.4
    echo "  后: $(last '鼠标 grabbed=')"
    echo "  后 trap: $(last '沙盒相机 trap')"
    ;;
info)
    cmd "/worldbox view info"; sleep 0.4
    last "视角状态："; last "投影 PERSPECTIVE\|投影 ORTHO\|投影 BLEND"; last "性能 fps="
    ;;
shot)
    shot "${2:?需要文件名}"
    ;;
shots8)
    # 工单 §7 的 8 张：只存盘，不许 Read 回看
    echo "== 截图 1/8 sandbox-mouse-1（俯瞰、鼠标自由、无准星、AUI HUD 在）"
    cmd "/worldbox view wheel up 40"; sleep 2.5
    cmd "/worldbox view info"; sleep 0.5
    echo "  $(last '投影 PERSPECTIVE\|投影 ORTHO\|投影 BLEND')"
    shot sandbox-mouse-1.png
    echo "== 截图 2/8 sandbox-wheel-low-1（滚到底的近景）"
    for i in $(seq 1 40); do cmd "/worldbox view wheel down"; done
    sleep 2.5
    cmd "/worldbox view info"; sleep 0.5
    echo "  $(last '投影 PERSPECTIVE\|投影 ORTHO\|投影 BLEND')"
    shot sandbox-wheel-low-1.png
    echo "== 截图 3/8 sandbox-wheel-high-1（滚回顶的全盘俯瞰）"
    for i in $(seq 1 40); do cmd "/worldbox view wheel up"; done
    sleep 2.5
    cmd "/worldbox view info"; sleep 0.5
    echo "  $(last '投影 PERSPECTIVE\|投影 ORTHO\|投影 BLEND')"
    shot sandbox-wheel-high-1.png
    echo "== 截图 4/8 sandbox-drag-pan-1（左键拖前）"
    cmd "/worldbox view mouse"; sleep 0.4
    echo "  $(last '鼠标 grabbed=')"
    shot sandbox-drag-pan-1.png
    cmd "/worldbox view drag gesture left 200 0"; sleep 1.5
    echo "== 截图 5/8 sandbox-drag-pan-2（左键拖后）"
    cmd "/worldbox view mouse"; sleep 0.4
    echo "  $(last '鼠标 grabbed=')"
    shot sandbox-drag-pan-2.png
    echo "== 截图 6/8 sandbox-drag-yaw-1（右键拖前）"
    cmd "/worldbox view mouse"; sleep 0.4
    echo "  $(last '鼠标 grabbed=')"
    shot sandbox-drag-yaw-1.png
    cmd "/worldbox view drag gesture right 200 0"; sleep 1.5
    echo "== 截图 7/8 sandbox-drag-yaw-2（右键拖后：ADR 0013 二次修订后也是平移、朝向不变）"
    cmd "/worldbox view mouse"; sleep 0.4
    echo "  $(last '鼠标 grabbed=')"
    shot sandbox-drag-yaw-2.png
    ;;
leave)
    echo "== 退出沙盘（鼠标必须被抓回来、准星回来）"
    # 先把窗口拉前台：GLFW 在非 active 窗口上不抓鼠标，leaveSandbox 也就抓不回来
    focus_client
    sleep 1
    cmd "/worldbox view mouse"; sleep 0.3
    echo "  退出前: $(last '鼠标 grabbed=')"
    cmd "/execute as Dev at Dev run worldbox leave"; sleep 3
    cmd "/worldbox view mouse"; sleep 0.5
    echo "  退出后: $(last '鼠标 grabbed=')"
    echo "  解锁日志: $(last '沙盒相机解锁')"
    echo "  还原朝向: $(last '沙盒相机还原朝向')"
    shot sandbox-exit-1.png
    ;;
focus)
    focus_client
    ;;
all)
    echo "全部步骤请逐个跑：enter → basemouse → grab → wheel → sweep → dragpan → dragright → click5 → pitchtest → locktest → shot …"
    ;;
*)
    echo "unknown step $1" >&2
    exit 2
    ;;
esac
