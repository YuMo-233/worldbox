#!/usr/bin/env bash
# Item 397 顶栏 chip 背景场景的运行时准备。
#
# 在 prep-yumoai.sh（构建 + yumoai publishToMavenLocal）之上只补两件事：
#   1) AUI 外部调试服开关（apricityui_config.toml [debug] remoteDebug=true）：
#      aui_dom.py / readings.py 读 status 页计算样式与包围盒的唯一正路。
#   2) guiScale=1：文档视口 = 窗口 854×480，门禁的像素采样按 854×480 标定。
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
VB_RUN_DIR="$(cd "${VB_RUN_DIR:-run}" 2>/dev/null && pwd || echo "${VB_RUN_DIR:-run}")"
export VB_RUN_DIR

if [ -d yumoai-src ]; then
    echo "[prep-item397] yumoai-src 已在，跳过 prep-yumoai.sh"
else
    bash "$HERE/prep-yumoai.sh"
fi

OPTS="$VB_RUN_DIR/options.txt"
[ -f "$OPTS" ] || cp ci/visual/scenario/worldbox/options.txt "$OPTS"
sed -i -E 's/^guiScale:.*/guiScale:1/' "$OPTS"
grep -q '^guiScale:' "$OPTS" || printf 'guiScale:1\n' >>"$OPTS"
echo "[prep-item397] options guiScale："
grep -E '^guiScale:' "$OPTS" | sed 's/^/    /'

mkdir -p "$VB_RUN_DIR/config"
cat > "$VB_RUN_DIR/config/apricityui_config.toml" <<'EOF'
[debug]
	remoteDebug = true
EOF
echo "[prep-item397] apricityui_config.toml 已写进 $VB_RUN_DIR/config："
cat "$VB_RUN_DIR/config/apricityui_config.toml"
