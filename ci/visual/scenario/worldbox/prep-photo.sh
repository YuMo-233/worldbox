#!/usr/bin/env bash
# 拍照场景（yumoai 自带拍照模式）的运行时准备：在 prep-stub.sh 的桩模型之上，补齐拍照链路要的两份配置。
#
# 为什么必须补：
#   1) [engine] mmproj 空着时 yumoai 不拦拍照，而是**降级**：截图照常落盘、聊天栏照常出照片气泡，
#      但送给模型的那一轮里没有图片，只有「当前模型看不了图」的说明（yumoai 1.1.9 起）。
#      桩模型靠「这一轮带 image 块」区分拍照轮，所以得把 mmproj 指到 prep-stub 造的空占位 stub.gguf 上——
#      resolveMmproj 对纯文件名只在 models/ 里找文件、不读内容，桩模型也原样忽略 --mmproj。
#   2) AUI 的外部调试服（DOM.click/DOM.getBoxModel）由 [debug] remoteDebug 控制，
#      dev runClient 默认开，但这里显式写死，免得以后默认值改动把场景弄哑。
#
# 本脚本不碰 prep-yumoai.sh 的版本/ref 口径（仍归它），只管运行时文件。
# 调用关系：visual.yml 的 prep_script 指向本脚本时必须自己把 prep-yumoai 跑掉
# （yumoai 要 publishToMavenLocal，后面 ./gradlew runClient 才解析得到依赖）；
# 已经被 workflow 先跑过一轮时（yumoai-src 在）就跳过，免得 git clone 撞目录。
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
VB_RUN_DIR="$(cd "${VB_RUN_DIR:-run}" 2>/dev/null && pwd || echo "${VB_RUN_DIR:-run}")"
export VB_RUN_DIR

if [ -d yumoai-src ]; then
    echo "[prep-photo] yumoai-src 已在，跳过 prep-yumoai.sh"
else
    bash "$HERE/prep-yumoai.sh"
fi

bash "$HERE/prep-stub.sh"

# 窗口与 GUI 档位：yumoai 1.1.7 的聊天面板走覆盖层预算，小视口（GUI < 512×300）会把面板压成
# modal-tiny 200×128。云端默认 854×480 + guiScale 2 正好是 427×240 → 日志区只剩 ~32 GUI 高，
# 照片行整行被裁出可视区，03 拍不到照片。这里换成 1280×800 + guiScale 2（GUI 640×400，非小视口），
# 面板回到 modal-full 360×250，照片与说明条都能完整露出来。
# 换窗口要同时动两个口子：options.txt 管 MC 自己，fml.toml 的 earlyWindow* 管 NeoForge 早期显示窗，
# 只写 options 会被早期窗尺寸盖掉（实测见 wbov-overlay.sh 的 set_fml_window）。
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
echo "[prep-photo] 窗口 1280×800 / guiScale 2（GUI 640×400，非小视口）："
grep -E '^(guiScale|overrideWidth|overrideHeight):' "$OPTS" | sed 's/^/    /'
grep -E '^earlyWindow(Width|Height)' "$FML_CFG" | sed 's/^/    /'

mkdir -p "$VB_RUN_DIR/config"

# yumoai 客户端配置：桩模型 + 空 mmproj 占位 + 自动起引擎（YumoAiRuntime 只判 isRegularFile）。
cat > "$VB_RUN_DIR/config/yumoai-client.toml" <<'EOF'
# 云端拍照场景专用：引擎是 ci/visual/stub-model.py 冒充的 llama-server。
[hud]
	enabled = true
	anchor = "BOTTOM_LEFT"
	offsetX = 10
	offsetY = 10

[engine]
	port = 11434
	autoStart = true
	modelFile = ""
	dir = "yumoai-ai"
	mmproj = "stub.gguf"
	idleMinutes = 10
EOF

# AUI 外部调试服：DOM.click 是点 AUI 自绘按钮的唯一正路（/api/screen/ui 看不到 AUI 文档）。
cat > "$VB_RUN_DIR/config/apricityui_config.toml" <<'EOF'
[debug]
	remoteDebug = true
EOF

echo "[prep-photo] yumoai-client.toml 与 apricityui_config.toml 已写进 $VB_RUN_DIR/config"
cat "$VB_RUN_DIR/config/yumoai-client.toml"
