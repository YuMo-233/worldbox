#!/usr/bin/env bash
# photo-pin 场景的运行时准备：在 prep-stub.sh 的桩模型之上，补齐拍照链路要的两份配置。
#
# 为什么必须补：
#   1) yumoai 的 photoGuardMessage() 只看 [engine] mmproj 配置是否为空，空着一律拒绝拍照
#      （「当前模型看不了图（没有视觉投影文件），先在设置里配上再拍」）。
#      云端没有真视觉模型，所以把 mmproj 指到 prep-stub 造的空占位 stub.gguf 上——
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

mkdir -p "$VB_RUN_DIR/config"

# yumoai 客户端配置：桩模型 + 空 mmproj 占位 + 自动起引擎（YumoAiRuntime 只判 isRegularFile）。
cat > "$VB_RUN_DIR/config/yumoai-client.toml" <<'EOF'
# 云端 photo-pin 场景专用：引擎是 ci/visual/stub-model.py 冒充的 llama-server。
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
