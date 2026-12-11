#!/usr/bin/env bash
# Item 218（地图上分不出联盟和战争 —— 加可切换的图层着色）的运行时准备。
#
# 【本脚本不造局，造局在场景脚本里】
#   本仓库的 prep_script 跑在**客户端起来之前**（reusable workflow 的顺序：prep →
#   ./gradlew runClient → 场景脚本），证据见 prep-yumoai.sh：它要把 yumoai 发布到 mavenLocal，
#   晚一步 gradle 就解析不到依赖。所以「建世界 / 结盟 / 宣战 / 落机位 / 登录」这些必须在
#   客户端活着之后做，只能在 item218-layers.sh 里。
#   本脚本只做两件事：把 yumoai 依赖发布好（否则 runClient 起不来）、把运行目录的 options 基线摆好。
#
# 调用关系：visual.yml 的 prep_script 指向本脚本时，它必须自己把 prep-yumoai 跑掉；
# 已经被 workflow 先跑过一轮时（yumoai-src 已在）就跳过，免得 git clone 撞目录。
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

if [ -d yumoai-src ]; then
    echo "[prep-item218] yumoai-src 已在，跳过 prep-yumoai.sh"
else
    bash "$HERE/prep-yumoai.sh"
fi

# options 基线（分辨率 854×480、guiScale 自动）：判据按 854×480 定采样框，跑之前先核一遍。
OPTS="${VB_RUN_DIR:-run}/options.txt"
if [ -f "$OPTS" ]; then
    echo "[prep-item218] options.txt 分辨率相关："
    grep -E '^(guiScale|overrideWidth|overrideHeight|renderDistance):' "$OPTS" | sed 's/^/    /' || true
    OVER_W=$(sed -nE 's/^overrideWidth:([0-9]+).*/\1/p' "$OPTS" | head -1)
    OVER_H=$(sed -nE 's/^overrideHeight:([0-9]+).*/\1/p' "$OPTS" | head -1)
    if [ "${OVER_W:-0}" != "0" ] || [ "${OVER_H:-0}" != "0" ]; then
        echo "[prep-item218] 【提示】overrideWidth/Height 不是 0（自动档）：判据假定 854×480，" \
             "若 workflow 改过窗口尺寸，判据会在尺寸检查那步直接报红。" >&2
    fi
else
    echo "[prep-item218] 【警告】没找到 $OPTS（prep-yumoai.sh 应该已经拷进去了）" >&2
fi

echo "[prep-item218] 完成：造局与拍图见 ci/visual/scenario/worldbox/item218-layers.sh"