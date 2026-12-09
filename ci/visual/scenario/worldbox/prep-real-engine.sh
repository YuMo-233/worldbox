#!/usr/bin/env bash
# worldbox × AI 参谋「真引擎」云端准备：真 llama-server + 真 GGUF 模型 + 真客户端。
#
# 与 prep-photo.sh 的差别：这里的 llama-server 不是 stub-model.py 冒充的，是
# llama.cpp b12972 的 ubuntu-x64 二进制；模型是 Qwen GGUF（真的会推理）——
# 本分支默认 Qwen3.5-4B-Instruct Q4_K_M（产品同尺寸），AI_ADVISOR_MODEL=3b/1.5b 可换。
#
# 调用关系：visual.yml 的 prep_script 指向本脚本时必须自己把 prep-yumoai.sh 跑掉
# （yumoai 要 publishToMavenLocal，后面 ./gradlew runClient 才解析得到）；已经被
# workflow 先跑过一轮时（yumoai-src 在）就跳过，免得 git clone 撞目录。
#
# 缓存说明：reusable workflow（visual-shot.yml@visual-v4）没有「模型/引擎下载」缓存输入，
# 本脚本用 `if [ -f ... ]` 做同 job 内短路；跨 run 的 actions/cache 需要给 reusable 加
# cache_paths 输入（跨仓改动，不在本工单范围）。实测下载耗时写进报告。
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
VB_RUN_DIR="$(cd "${VB_RUN_DIR:-run}" 2>/dev/null && pwd || echo "${VB_RUN_DIR:-run}")"
export VB_RUN_DIR

# ---------------------------------------------------------------- 1) yumoai 依赖
if [ -d yumoai-src ]; then
    echo "[prep-real-engine] yumoai-src 已在，跳过 prep-yumoai.sh"
else
    bash "$HERE/prep-yumoai.sh"
fi

HOME_DIR="$VB_RUN_DIR/yumoai-ai"
mkdir -p "$HOME_DIR/bin" "$HOME_DIR/models" "$HOME_DIR/logs"

# ---------------------------------------------------------------- 2) 引擎
# b12972 资产解压后是扁平布局（llama-server 与 lib*.so 同层），find 定位。
ENGINE_TAR="${TMPDIR:-/tmp}/llama-b12972-bin-ubuntu-x64.tar.gz"
ENGINE_URL="https://github.com/ggml-org/llama.cpp/releases/download/b12972/llama-b12972-bin-ubuntu-x64.tar.gz"

LLAMA_BIN="$(find "$HOME_DIR" -maxdepth 4 -type f -name llama-server 2>/dev/null | head -n 1 || true)"
if [ -z "$LLAMA_BIN" ]; then
    echo "[prep-real-engine] 下载引擎 $ENGINE_URL"
    curl -fsSL --retry 5 --retry-delay 2 -o "$ENGINE_TAR" "$ENGINE_URL"
    ls -l "$ENGINE_TAR"
    tar -xzf "$ENGINE_TAR" -C "$HOME_DIR"
    LLAMA_BIN="$(find "$HOME_DIR" -maxdepth 4 -type f -name llama-server | head -n 1)"
fi
[ -n "$LLAMA_BIN" ] || { echo "[prep-real-engine] 解压后找不到 llama-server" >&2; exit 1; }
chmod +x "$LLAMA_BIN"
ENGINE_DIR="$(cd "$(dirname "$LLAMA_BIN")" && pwd)"
echo "[prep-real-engine] llama-server: $LLAMA_BIN"

# ---------------------------------------------------------------- 3) 模型
# 4B 是主选（产品同尺寸，第三方 apache-2.0 转换）；3B / 1.5B 留作慢机退路。
MODEL_SIZE="${AI_ADVISOR_MODEL:-4b}"
case "$MODEL_SIZE" in
    3b)
        MODEL_FILE="qwen2.5-3b-instruct-q4_k_m.gguf"
        MODEL_URL="https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_k_m.gguf"
        ;;
    4b)
        # 产品模型同尺寸（Qwen3.5-4B）的公开 Q4_K_M 转换；Qwen 官方没发 GGUF，
        # 这份是 openresearchtools 的 apache-2.0 转换（2 708 804 384 字节）。
        MODEL_FILE="qwen3.5-4b-instruct-Q4_K_M.gguf"
        MODEL_URL="https://huggingface.co/openresearchtools/Qwen3.5-4B-Instruct-GGUF/resolve/main/qwen3.5-4b-instruct-Q4_K_M.gguf"
        MODEL_MIRROR="https://hf-mirror.com/openresearchtools/Qwen3.5-4B-Instruct-GGUF/resolve/main/qwen3.5-4b-instruct-Q4_K_M.gguf"
        ;;
    1.5b)
        MODEL_FILE="qwen2.5-1.5b-instruct-q4_k_m.gguf"
        MODEL_URL="https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf"
        ;;
    *)
        echo "[prep-real-engine] AI_ADVISOR_MODEL 只认 3b / 4b / 1.5b，收到 $MODEL_SIZE" >&2
        exit 1
        ;;
esac
MODEL_PATH="$HOME_DIR/models/$MODEL_FILE"
if [ ! -f "$MODEL_PATH" ]; then
    echo "[prep-real-engine] 下载模型 $MODEL_URL"
    if ! curl -fsSL --retry 5 --retry-delay 2 -C - -o "$MODEL_PATH" "$MODEL_URL"; then
        # 线上 HF 偶发被挡；镜像同文件（非官方转换才有镜像地址）。
        echo "[prep-real-engine] 线上 HF 下载失败，改用镜像 $MODEL_MIRROR"
        rm -f "$MODEL_PATH"
        curl -fsSL --retry 5 --retry-delay 2 -C - -o "$MODEL_PATH" "${MODEL_MIRROR:-$MODEL_URL}"
    fi
fi
ls -l "$MODEL_PATH"

# 模型目录里只留一个 .gguf：YumoAiRuntime 的 modelFile="" 取 models/ 里第一个，
# 多个 gguf 会取错（比如上一轮留下的占位/别的尺寸）。
find "$HOME_DIR/models" -maxdepth 1 -name '*.gguf' ! -name "$MODEL_FILE" -delete

# ---------------------------------------------------------------- 4) 包装脚本
# yumoai 的 EnginePaths 把可执行文件名写死成 llama-server.exe，Linux 上同名脚本即可。
cat > "$HOME_DIR/bin/llama-server.exe" <<EOF
#!/usr/bin/env bash
# yumoai 真引擎入口：转给解压出来的 llama-server，并带上同层的动态库。
export LD_LIBRARY_PATH="$ENGINE_DIR:$ENGINE_DIR/lib:\${LD_LIBRARY_PATH:-}"
exec "$LLAMA_BIN" "\$@"
EOF
chmod +x "$HOME_DIR/bin/llama-server.exe"

# ---------------------------------------------------------------- 5) 窗口与客户端配置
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
echo "[prep-real-engine] 窗口 1280×800 / guiScale 2"
grep -E '^(guiScale|overrideWidth|overrideHeight):' "$OPTS" | sed 's/^/    /'

mkdir -p "$VB_RUN_DIR/config"
cat > "$VB_RUN_DIR/config/yumoai-client.toml" <<'EOF'
# 云端 AI 参谋专用：引擎是 llama.cpp b12972 的真 llama-server，模型是 Qwen GGUF。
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
	mmproj = ""
	idleMinutes = 30
EOF

# AUI 外部调试服：DOM 客户端要用（/api/screen/ui 看不到 AUI 文档）。
cat > "$VB_RUN_DIR/config/apricityui_config.toml" <<'EOF'
[debug]
	remoteDebug = true
EOF

echo "[prep-real-engine] yumoai-client.toml / apricityui_config.toml 已写入 $VB_RUN_DIR/config"
echo "[prep-real-engine] 引擎目录：$ENGINE_DIR"
echo "[prep-real-engine] 模型：$MODEL_PATH（$(stat -c%s "$MODEL_PATH" 2>/dev/null || echo '?') B）"