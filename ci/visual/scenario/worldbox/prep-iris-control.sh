#!/usr/bin/env bash
# Item 384 Phase D 控制帧准备：在 prep-iris.sh 之上把屏幕层领土关掉，回到旧世界层画法。
#
# 用途：跑「当前 master 实现（光影下黑线、无填色）」的对照帧，喂给 iris-control-gate.sh
# 证明新判据（国界采样区 / 领土填色）对旧实现判红。只改 config，不动代码。
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
VB_RUN_DIR="$(cd "${VB_RUN_DIR:-run}" 2>/dev/null && pwd || echo "${VB_RUN_DIR:-run}")"
export VB_RUN_DIR

bash "$HERE/prep-iris.sh"

mkdir -p "$VB_RUN_DIR/config"
CFG="$VB_RUN_DIR/config/worldbox-client.toml"
# Forge ModConfigSpec 的键 client.irisTerritoryScreenSpace 在 toml 里落在 [client] 表下；
# 缺失的键 Forge 会用默认值补，所以这里只钉我们要的开关（其余保持默认）。
cat > "$CFG" <<'EOF'
# Item 384 Phase D 控制帧：关掉屏幕层领土，回到旧世界层画法（光影下黑线、无填色）。
[client]
    irisTerritoryScreenSpace = false
EOF
echo "[prep-iris-control] 已写 $CFG："
cat "$CFG"
