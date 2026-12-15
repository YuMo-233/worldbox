#!/usr/bin/env bash
# 上帝面板场景的运行时准备：在 prep-yumoai.sh 的构建准备之上，补 AUI 外部调试服开关。
#
# 为什么必须补：上帝面板是 AUI 自绘文档（worldbox/hud/god.html），/api/screen/ui 只 walk 原版
# GuiEventListener，dump 出来 widgets 为空；点格子唯一正路是调试服的 DOM.click。
# 调试服由 apricityui_config.toml 的 [debug] remoteDebug 控制，云端没有这份配置就整条链路哑掉，
# 而 prep-yumoai.sh 不写它（只有 prep-photo.sh 写）。
#
# 窗口照 prep-photo.sh 放到 1280×800 / guiScale 2：面板按视口算尺寸，854×480 下面板被压小、
# 格子矩形容易挤在一起，点击落点不稳。
#
# 调用关系：visual.yml 的 prep_script 指向本脚本时，prep-yumoai 得自己跑（yumoai 要
# publishToMavenLocal，后面 ./gradlew runClient 才解析得到依赖）；已在（yumoai-src 目录）就跳过。
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
VB_RUN_DIR="$(cd "${VB_RUN_DIR:-run}" 2>/dev/null && pwd || echo "${VB_RUN_DIR:-run}")"
export VB_RUN_DIR

if [ -d yumoai-src ]; then
    echo "[prep-godpanel] yumoai-src 已在，跳过 prep-yumoai.sh"
else
    bash "$HERE/prep-yumoai.sh"
fi

bash "$HERE/prep-stub.sh"

OPTS="$VB_RUN_DIR/options.txt"
[ -f "$OPTS" ] || cp ci/visual/scenario/worldbox/options.txt "$OPTS"
sed -i -E 's/^guiScale:.*/guiScale:2/; s/^overrideWidth:.*/overrideWidth:1280/; s/^overrideHeight:.*/overrideHeight:800/' "$OPTS"
grep -q '^overrideWidth:' "$OPTS" || printf 'overrideWidth:1280\n' >>"$OPTS"
grep -q '^overrideHeight:' "$OPTS" || printf 'overrideHeight:800\n' >>"$OPTS"
FML_CFG="$VB_RUN_DIR/config/fml.toml"
if [ -f "$FML_CFG" ]; then
    sed -i -E 's/^earlyWindowWidth[[:space:]]*=.*/earlyWindowWidth = 1280/; s/^earlyWindowHeight[[:space:]]*=.*/earlyWindowHeight = 800/' "$FML_CFG"
    grep -q '^earlyWindowWidth' "$FML_CFG" || printf 'earlyWindowWidth = 1280\n' >>"$FML_CFG"
    grep -q '^earlyWindowHeight' "$FML_CFG" || printf 'earlyWindowHeight = 800\n' >>"$FML_CFG"
else
    mkdir -p "$(dirname "$FML_CFG")"
    printf 'earlyWindowWidth = 1280\nearlyWindowHeight = 800\n' >"$FML_CFG"
fi
echo "[prep-godpanel] 窗口 1280×800 / guiScale 2："
grep -E '^(guiScale|overrideWidth|overrideHeight):' "$OPTS" | sed 's/^/    /'
grep -E '^earlyWindow(Width|Height)' "$FML_CFG" | sed 's/^/    /'

mkdir -p "$VB_RUN_DIR/config"
# AUI 外部调试服：DOM.click / DOM.getBoxModel 是点 AUI 自绘格子的唯一正路。
cat > "$VB_RUN_DIR/config/apricityui_config.toml" <<'EOF'
[debug]
	remoteDebug = true
EOF
echo "[prep-godpanel] apricityui_config.toml 已写进 $VB_RUN_DIR/config："
cat "$VB_RUN_DIR/config/apricityui_config.toml"
