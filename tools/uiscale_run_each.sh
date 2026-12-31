#!/bin/bash
# Item 117：6 组「档位 × 窗口」逐组各起一次客户端。
#
# 为什么要一组一启动：G180 要核对日志里「AUI HUD 页面已就绪…（视口 WxH）」的视口，
# 而这句话只在入场时打一次。窗口在入场后再 resize，这句话记的就是上一组的窗口尺寸。
# 所以每组都把窗口在入场前调好（matrix 脚本的 READY_BEFORE_JOIN 默认就是开）。
set -u
cd "$(dirname "$0")/.." || exit 1
# GROUPS 是 bash 的保留变量（用户组 ID 数组），拿它当变量名在 set -u 下会直接炸，所以叫 SPECS。
# 可以用 SPECS_OVERRIDE 只跑其中几组，例如：
#   SPECS_OVERRIDE="2 854x480|3 1536x864" bash tools/uiscale_run_each.sh
if [ -n "${SPECS_OVERRIDE:-}" ]; then
    IFS='|' read -r -a SPECS <<< "$SPECS_OVERRIDE"
else
    SPECS=("1 1536x864" "2 854x480" "2 1024x768" "2 1280x548" "2 1536x864" "3 1536x864")
fi

for spec in "${SPECS[@]}"; do
    set -- $spec
    echo "===== 组 s$1-$2 起跑 $(date +%H:%M:%S)"
    bash tools/uiscale_matrix.sh "$1" "$2" || echo "===== 组 s$1-$2 失败（退出码 $?）"
done

echo "===== 6 组跑完 $(date +%H:%M:%S)"
PYTHONIOENCODING=utf-8 python tools/uiscale_summary.py
