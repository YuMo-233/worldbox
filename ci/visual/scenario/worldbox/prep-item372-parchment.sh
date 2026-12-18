#!/usr/bin/env bash
# Item 372 顶栏羊皮纸场景的运行时准备。
#
# 在 prep-yumoai.sh（构建 + yumoai publishToMavenLocal）之上只补两件事：
#   1) AUI 外部调试服开关（apricityui_config.toml [debug] remoteDebug=true）：
#      aui_dom.py 读 status 页 body 类、计算背景色、.wb-status 包围盒的唯一正路；
#      默认 prep-yumoai.sh 不写这份配置，云端整条 DOM 读数链路会静默变空。
#   2) guiScale=1：文档视口 = 窗口 854×480，.wb-status 框宽才 ≈ 屏宽（门禁按 ≥800 判），
#      顶栏边条采样也按 854×480 标定。不照抄 prep-godpanel.sh 的 1280×800/guiScale 2。
#
# 调用关系：visual.yml 的 prep_script 指向本脚本时，prep-yumoai 得自己跑；已在则跳过。
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
VB_RUN_DIR="$(cd "${VB_RUN_DIR:-run}" 2>/dev/null && pwd || echo "${VB_RUN_DIR:-run}")"
export VB_RUN_DIR

if [ -d yumoai-src ]; then
    echo "[prep-item372] yumoai-src 已在，跳过 prep-yumoai.sh"
else
    bash "$HERE/prep-yumoai.sh"
fi

OPTS="$VB_RUN_DIR/options.txt"
[ -f "$OPTS" ] || cp ci/visual/scenario/worldbox/options.txt "$OPTS"
sed -i -E 's/^guiScale:.*/guiScale:1/' "$OPTS"
grep -q '^guiScale:' "$OPTS" || printf 'guiScale:1\n' >>"$OPTS"
echo "[prep-item372] options guiScale："
grep -E '^guiScale:' "$OPTS" | sed 's/^/    /'

mkdir -p "$VB_RUN_DIR/config"
cat > "$VB_RUN_DIR/config/apricityui_config.toml" <<'EOF'
[debug]
	remoteDebug = true
EOF
echo "[prep-item372] apricityui_config.toml 已写进 $VB_RUN_DIR/config："
cat "$VB_RUN_DIR/config/apricityui_config.toml"