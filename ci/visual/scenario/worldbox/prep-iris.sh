#!/usr/bin/env bash
# Item 384 云端场景运行时准备：在 prep-yumoai.sh 之上只补 Iris + MakeUp 光影包。
#
# 为什么这么配：
#   - Iris 1.8.14-beta.1+1.21.1-neoforge 依赖 Sodium 0.8.13；Sodium 已由 build.gradle 的
#     clientAdditionalRuntimeClasspath 带进 dev 运行，所以这里只补 Iris 一个 jar。
#   - MakeUp-UltraFast-9.6b 是 CI 烟测首选：LGPL-3.0（可再分发）、默认开销最低，
#     适合 llvmpipe 软件渲染；Complementary 等更重的光影包留给本机验收。
#   - 不写 allowUnknownShaders：Plan A 不依赖「自建 shader 被遮罩」的 workaround，
#     光影下本模组自绘层直接退回原版渲染。
#
# 调用关系：visual.yml 的 prep_script 指向本脚本时，prep-yumoai.sh 得自己跑；已在则跳过。
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
VB_RUN_DIR="$(cd "${VB_RUN_DIR:-run}" 2>/dev/null && pwd || echo "${VB_RUN_DIR:-run}")"
export VB_RUN_DIR

if [ -d yumoai-src ]; then
    echo "[prep-iris] yumoai-src 已在，跳过 prep-yumoai.sh"
else
    bash "$HERE/prep-yumoai.sh"
fi

mkdir -p "$VB_RUN_DIR/mods" "$VB_RUN_DIR/shaderpacks" "$VB_RUN_DIR/config"

fetch() {
    local url="$1" dest="$2" tmp code size
    tmp="$dest.tmp"
    code=$(curl -sS -L --retry 3 --retry-delay 2 -o "$tmp" -w '%{http_code}' "$url")
    if [ "$code" != "200" ] || [ ! -s "$tmp" ]; then
        echo "[prep-iris] 下载失败：url=$url http=$code dest=$dest" >&2
        rm -f "$tmp"
        exit 1
    fi
    mv "$tmp" "$dest"
    size=$(wc -c <"$dest")
    echo "[prep-iris] 已装 $dest（$size bytes）"
}

fetch "https://cdn.modrinth.com/data/YL57xq9U/versions/KduFYu4t/iris-neoforge-1.8.14-beta.1%2Bmc1.21.1.jar" \
    "$VB_RUN_DIR/mods/iris-neoforge-1.8.14-beta.1+mc1.21.1.jar"
fetch "https://cdn.modrinth.com/data/izsIPI7a/versions/lmC9ppNR/MakeUp-UltraFast-9.6b.zip" \
    "$VB_RUN_DIR/shaderpacks/MakeUp-UltraFast-9.6b.zip"

# Plan A 关掉远景 LOD 后，Iris 俯瞰图只吃原版区块渲染距离。把 run/options.txt 的
# renderDistance 提到 20：中心地面距 Y=230 的俯瞰机位约 160 格，落在 20 格×16 半径与雾起始
# 距离（约 0.75×320=240）之内，避免再拍成灰雾空图。simulationDistance 保持 12。
IRIS_OPTS="${VB_RUN_DIR}/options.txt"
if [ ! -f "$IRIS_OPTS" ]; then
    mkdir -p "$VB_RUN_DIR"
    cp ci/visual/scenario/worldbox/options.txt "$IRIS_OPTS"
fi
sed -i -E 's/^renderDistance:[0-9]+/renderDistance:20/; s/^simulationDistance:[0-9]+/simulationDistance:12/' "$IRIS_OPTS"
echo "[prep-iris] 俯瞰机位需要的大渲染距离："
grep -E '^(guiScale|renderDistance|simulationDistance|particles|lang):' "$IRIS_OPTS" | sed 's/^/  /'

cat > "$VB_RUN_DIR/config/iris.properties" <<'EOF'
enableShaders=true
shaderPack=MakeUp-UltraFast-9.6b.zip
EOF
echo "[prep-iris] iris.properties："
cat "$VB_RUN_DIR/config/iris.properties"

echo "[prep-iris] mods："
ls -l "$VB_RUN_DIR/mods/"
echo "[prep-iris] shaderpacks："
ls -l "$VB_RUN_DIR/shaderpacks/"
