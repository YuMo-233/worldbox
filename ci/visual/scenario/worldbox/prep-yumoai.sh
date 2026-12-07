#!/usr/bin/env bash
# worldbox 专属准备脚本：把 yumoai（下游依赖）发布到 mavenLocal，并把 options 基线放进运行目录。
# 被 .github/workflows/visual.yml 薄壳通过 mc-ai-scaffold reusable workflow 的 prep_script 调用。
# 工具层（aiscaffold jar）由 reusable workflow 自己构建并放进 $VB_RUN_DIR/mods。
set -euo pipefail

# yumoai 的 ref 由调用方钉死：worldbox 的 build.gradle 用的是哪个版本，这里就发布哪个。
# item 120 把依赖升到 1.1.3（build.gradle:198 + .github/workflows/build.yml 的 YUMOAI_REF），
# 但漏了本条视觉链路的钉子——不跟上就会在云端报「Could not find com.yumo233:yumoai:1.1.3」。
YUMOAI_REF="${YUMOAI_REF:-309026ef929cb8f9d0ef481811c2a340796cfdc8}"
YUMOAI_VERSION="${YUMOAI_VERSION:-1.1.3}"

echo "== 取 yumoai 源码 =="
git clone --quiet https://github.com/YuMo-233/yumoai.git yumoai-src
(cd yumoai-src && git checkout --quiet "$YUMOAI_REF" && chmod +x gradlew \
  && sed -i '/^org\.gradle\.java\.home=/d' gradle.properties \
  && ./gradlew publishToMavenLocal --console=plain)
ls -l "$HOME/.m2/repository/com/yumo233/yumoai/$YUMOAI_VERSION/"

echo "== 运行目录（options 基线）=="
mkdir -p "$VB_RUN_DIR/mods"
cp ci/visual/scenario/worldbox/options.txt "$VB_RUN_DIR/options.txt"
echo "run/mods："; ls -l "$VB_RUN_DIR/mods/"
echo "run/options.txt："
grep -E '^(guiScale|renderDistance|particles|lang):' "$VB_RUN_DIR/options.txt"
