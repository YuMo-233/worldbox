#!/usr/bin/env bash
# Item 411 云端场景的运行时准备：yumoai 发到 mavenLocal（走仓库统一口径 prep-yumoai.sh）。
# 窗口 / guiScale / 语言两档由场景脚本自己按段落重写 options.txt 与 fml.toml（1920x1080 → 640x360）。
set -euo pipefail
HERE="ci/visual/scenario/worldbox"  # workflow 在仓库根调本脚本
if [ -d yumoai-src ]; then
    echo "[prep-item411] yumoai-src 已在，跳过 prep-yumoai.sh"
else
    bash "$HERE/prep-yumoai.sh"
fi
echo "[prep-item411] 完成；两档视口由 item411-fold 场景自己切"
