#!/bin/bash
# Item 117：6 组「档位 × 窗口」逐组各起一次客户端。
#
# 为什么要一组一启动：G180 要核对日志里「AUI HUD 页面已就绪…（视口 WxH）」的视口，
# 而这句话只在入场时打一次。窗口在入场后再 resize，这句话记的就是上一组的窗口尺寸。
# 所以每组都把窗口在入场前调好（matrix 脚本的 READY_BEFORE_JOIN 默认就是开）。
set -u
cd "$(dirname "$0")/.." || exit 1
GATE="C:/Users/Administrator/.orca/bots/bot/bin/mcgate.cmd"

for spec in "1 1536x864" "2 854x480" "2 1024x768" "2 1280x548" "2 1536x864" "3 1536x864"; do
    set -- $spec
    echo "===== 组 s$1-$2 起跑 $(date +%H:%M:%S)"
    bash tools/uiscale_matrix.sh "$1" "$2" || echo "===== 组 s$1-$2 失败（退出码 $?）"
    $GATE renew --holder aui-scale-wb --hold 30 >/dev/null 2>&1
done

echo "===== 6 组跑完 $(date +%H:%M:%S)"
PYTHONIOENCODING=utf-8 python tools/uiscale_summary.py
