#!/bin/bash
# Item 117：6 组「档位 × 窗口」逐组各起一次客户端。
#
# 为什么要一组一启动：G180 要核对日志里「AUI HUD 页面已就绪…（视口 WxH）」的视口，
# 而这句话只在入场时打一次。窗口在入场后再 resize，这句话记的就是上一组的窗口尺寸。
# 所以每组都把窗口在入场前调好（matrix 脚本的 READY_BEFORE_JOIN 默认就是开）。
#
# 2026-12-07 加的护栏（第一次跑全组时 6 组全废的教训）：
#   - 每组启动前 `uiscale_ensure_slot.sh` 确认视觉槽还在我手上，不在就重新 acquire；
#   - 全程后台跑 `uiscale_keepalive.sh` 刷 `run/aiscaffold-activity.txt`，
#     否则冷启动那几分钟没有 aiscaffold 请求，mcgate 会按 4 分钟空闲把槽回收给别人；
#   - 起客户端前等 `mc clients running: 0`，免得撞上别人没退干净的进程。
set -u
cd "$(dirname "$0")/.." || exit 1
GATE="D:/app/mc-ai-scaffold/bin/mcgate.cmd"
# GROUPS 是 bash 的保留变量（用户组 ID 数组），拿它当变量名在 set -u 下会直接炸，所以叫 SPECS。
# 可以用 SPECS_OVERRIDE 只跑其中几组，例如：
#   SPECS_OVERRIDE="2 854x480|3 1536x864" bash tools/uiscale_run_each.sh
if [ -n "${SPECS_OVERRIDE:-}" ]; then
    IFS='|' read -r -a SPECS <<< "$SPECS_OVERRIDE"
else
    SPECS=("1 1536x864" "2 854x480" "2 1024x768" "2 1280x548" "2 1536x864" "3 1536x864")
fi
EST_MIN="${KEEPALIVE_MIN:-90}"

bash tools/uiscale_keepalive.sh "$EST_MIN" > .tmp-uiscale/keepalive.log 2>&1 &
KEEP=$!
trap 'kill $KEEP 2>/dev/null' EXIT
echo "===== keepalive pid=$KEEP，预计 ${EST_MIN} 分钟 $(date +%H:%M:%S)"

wait_no_client() {
    # 槽在我手上时，正在跑的那个客户端就是我上一组留下的（matrix 进来第一件事就是 mcadb stop），
    # 不用等它——否则每组都要白等 10 分钟。
    if $GATE status 2>&1 | tr -d '' | grep -q "holder=aui-scale-wb .*client=[0-9].*(alive)"; then
        echo "----- 槽在我手上、客户端是我自己的，直接进下一组"
        return 0
    fi
    for i in $(seq 1 40); do
        cnt=$($GATE status 2>&1 | tr -d '\r' | sed -n 's/^mc clients running: *//p')
        [ "${cnt:-1}" = "0" ] && return 0
        echo "----- 还有 $cnt 个 MC 客户端在跑，等 15s（第 $i 次）"
        sleep 15
    done
    return 1
}

for spec in "${SPECS[@]}"; do
    set -- $spec
    echo "===== 组 s$1-$2 起跑 $(date +%H:%M:%S)"
    bash tools/uiscale_ensure_slot.sh || { echo "===== 组 s$1-$2 拿不到槽，跳过"; continue; }
    wait_no_client || echo "----- 仍有客户端在跑，照样试一次"
    bash tools/uiscale_matrix.sh "$1" "$2" || echo "===== 组 s$1-$2 失败（退出码 $?）"
    $GATE renew --holder aui-scale-wb --hold 90 >/dev/null 2>&1
    printf '%s' "$(date +%s%3N)" > run/aiscaffold-activity.txt 2>/dev/null
done

echo "===== 6 组跑完 $(date +%H:%M:%S)"
PYTHONIOENCODING=utf-8 python tools/uiscale_summary.py
