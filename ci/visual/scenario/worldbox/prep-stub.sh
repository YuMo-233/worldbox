#!/usr/bin/env bash
# 云端桩模型安装：把 ci/visual/stub-model.py 伪装成 yumoai 要拉起来的 llama-server。
#
# yumoai 的 YumoAiRuntime 按固定布局找引擎：<home>/bin/llama-server.exe（Linux 上同名可执行脚本
# 就行）、<home>/models/*.gguf 取第一个。home 优先级是 env YUMOAI_AI_HOME > 配置 engine.dir >
# <gameDir>/yumoai-ai，gameDir 就是 VB_RUN_DIR。所以这里把桩写进后一条默认路径，
# 再放一个空 .gguf 占位（YumoAiRuntime 只查 isRegularFile，不读内容）。
#
# 不改 prep-yumoai.sh 的 ref/版本口径：那件事仍归它。本脚本只装桩。
set -euo pipefail

VB_RUN_DIR="$(cd "${VB_RUN_DIR:-run}" 2>/dev/null && pwd || echo "${VB_RUN_DIR:-run}")"
VB_OUT_DIR="${VB_OUT_DIR:-$PWD/build/visual-out}"

SRC="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/../../stub-model.py"
STUB_DIR="$VB_RUN_DIR/yumoai-ai"
BIN_DIR="$STUB_DIR/bin"
LOG_FILE="$VB_OUT_DIR/stub-requests.log"

mkdir -p "$BIN_DIR" "$STUB_DIR/models" "$VB_OUT_DIR"
cp "$SRC" "$STUB_DIR/stub-model.py"

cat > "$BIN_DIR/llama-server.exe" <<EOF
#!/bin/sh
# 桩模型入口：命令行参数（llama-server 的那堆）原样忽略，只认 --port。
export STUB_MODEL_LOG="$LOG_FILE"
exec python3 "$STUB_DIR/stub-model.py" "\$@"
EOF
chmod +x "$BIN_DIR/llama-server.exe"

# 空占位模型文件：YumoAiRuntime 只判 isRegularFile。
: > "$STUB_DIR/models/stub.gguf"

echo "[stub] 桩模型已装到 $STUB_DIR"
echo "[stub] 日志 $LOG_FILE（STUB_MODEL_LOG 由入口导出）"
