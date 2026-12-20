#!/usr/bin/env bash
# worldbox 专属准备脚本：把 yumoai（下游依赖）发布到 mavenLocal，并把 options 基线放进运行目录。
# 被 .github/workflows/visual.yml 薄壳通过 mc-adb reusable workflow 的 prep_script 调用。
# 工具层（mcadb jar）由 reusable workflow 自己构建并放进 $VB_RUN_DIR/mods。
#
# 【防回归】本脚本的 yumoai 版本从 build.gradle 抠，**不要在这里写死**。
#   曾经这里硬写 1.1.2，build.gradle 升到 1.1.4 之后云端视觉每轮都挂在
#   「Could not find com.yumo233:yumoai:1.1.4」，而本地因为 ~/.m2 早就有 1.1.4 一直看不出来。
#   现在：版本 = build.gradle 的 implementation "com.yumo233:yumoai:X.Y.Z"（唯一事实源）；
#         ref  = .github/workflows/build.yml 的 YUMOAI_REF（CI 构建检出的同一个提交，不再各钉一份）。
#   两者都可被环境变量覆盖（薄壳可以传），对不上就大声失败，不许静默继续。
set -euo pipefail

# 【视觉构建前置】先把 ArchiGenX mod jar 下到 libs/：Item 442 起 build.gradle 的
#   relocateArchigenx 依赖 libs/archigenx-*.jar，缺了它任何 gradle 任务都会失败。
#   build.yml 在构建前会调 scripts/fetch-archigenx.sh，但 reusable visual-shot 的
#   构建步骤不会，所以要在这里补上（脚本幂等：jar 已存在且哈希匹配就跳过）。
bash scripts/fetch-archigenx.sh

# 版本号：从 build.gradle 抠（唯一事实源）。
YUMOAI_VERSION="${YUMOAI_VERSION:-$(grep -m1 -oE 'com\.yumo233:yumoai:[0-9]+\.[0-9]+\.[0-9]+' build.gradle 2>/dev/null | cut -d: -f3 || true)}"
if [ -z "${YUMOAI_VERSION:-}" ]; then
  echo "prep-yumoai: 没能从 build.gradle 抠出 yumoai 版本号（找不到 implementation \"com.yumo233:yumoai:X.Y.Z\"？）" >&2
  exit 1
fi

# ref：默认跟随 build.yml 的 YUMOAI_REF，保证「发布出来的版本」就是「CI 构建检出的版本」。
YUMOAI_REF="${YUMOAI_REF:-$(awk '/^[[:space:]]*YUMOAI_REF:/ {print $2; exit}' .github/workflows/build.yml 2>/dev/null || true)}"
if [ -z "${YUMOAI_REF:-}" ]; then
  echo "prep-yumoai: 没能从 .github/workflows/build.yml 读出 YUMOAI_REF，请显式传 YUMOAI_REF=<yumoai 提交 sha>" >&2
  exit 1
fi

echo "== 取 yumoai 源码 =="
echo "   ref=$YUMOAI_REF  version=$YUMOAI_VERSION"
git clone --quiet https://github.com/YuMo-233/yumoai.git yumoai-src
(cd yumoai-src && git checkout --quiet "$YUMOAI_REF")

# 检出后先核版本：ref 与 build.gradle 对不上就别浪费 5 分钟构建。
YUMOAI_SRC_VERSION="$(grep -m1 -oE '^mod_version=.*' yumoai-src/gradle.properties 2>/dev/null | cut -d= -f2 || true)"
if [ "$YUMOAI_SRC_VERSION" != "$YUMOAI_VERSION" ]; then
  echo "prep-yumoai: yumoai 版本对不上：build.gradle 要 $YUMOAI_VERSION，但 $YUMOAI_REF 的 gradle.properties 是 ${YUMOAI_SRC_VERSION:-空}。请把 .github/workflows/build.yml 的 YUMOAI_REF 换成发布 $YUMOAI_VERSION 的 yumoai 提交。" >&2
  exit 1
fi

(cd yumoai-src && chmod +x gradlew \
  && sed -i '/^org\.gradle\.java\.home=/d' gradle.properties \
  && ./gradlew publishToMavenLocal --console=plain)

# 发布完立刻校验：mavenLocal 里必须真有这个版本的 jar，没有就炸，不许让下游报另一句看不懂的错。
YUMOAI_M2="$HOME/.m2/repository/com/yumo233/yumoai/$YUMOAI_VERSION"
if ! ls -l "$YUMOAI_M2/"; then
  echo "prep-yumoai: yumoai 版本对不上：build.gradle 要 $YUMOAI_VERSION，但 $YUMOAI_M2 不存在" >&2
  exit 1
fi
if ! ls "$YUMOAI_M2"/*.jar >/dev/null 2>&1; then
  echo "prep-yumoai: yumoai 版本对不上：build.gradle 要 $YUMOAI_VERSION，但发布的不是这个版本" >&2
  exit 1
fi

# Item 442 P2：ArchiGenX 是房屋生成的硬依赖（CityLayout 每栋房都直接调 com.archigenx.gen.Generator）。
# 视觉 job 此前只准备 yumoai，libs/ 里的 ArchiGenX 从没拉过 → compileOnly 为空 →
# 编译期直接「package com.archigenx.gen does not exist」。这里和 build.yml 一样先跑 fetch 脚本，
# 再回读 stripped jar 的条目断言，绝不让「缺失/剥错」静默通过（Item 384 静默失败教训）。
echo "== 取 ArchiGenX（硬依赖）=="
bash scripts/fetch-archigenx.sh
ARCHGENX_STRIPPED="libs/archigenx-1.7.0-release-mc1.21.1-neoforge-stripped.jar"
if [ ! -s "${ARCHGENX_STRIPPED}" ]; then
  echo "prep-yumoai: ArchiGenX stripped jar 不存在或为空：${ARCHGENX_STRIPPED}" >&2
  exit 1
fi
python3 - "${ARCHGENX_STRIPPED}" <<'PY'
import sys
import zipfile

path = sys.argv[1]
names = zipfile.ZipFile(path).namelist()
if "com/archigenx/gen/Generator.class" not in names:
    print(f"prep-yumoai: stripped jar 缺 com/archigenx/gen/Generator.class：{path}", file=sys.stderr)
    sys.exit(1)
leftovers = [n for n in names if n.startswith("ai/onnxruntime/")]
if leftovers:
    print(f"prep-yumoai: stripped jar 仍含 {len(leftovers)} 个 ai/onnxruntime/ 条目", file=sys.stderr)
    sys.exit(1)
print(f"prep-yumoai: ArchiGenX stripped jar 就位 {len(names)} 条目 {path}")
PY
echo "== 运行目录（options 基线）=="
mkdir -p "$VB_RUN_DIR/mods"
cp ci/visual/scenario/worldbox/options.txt "$VB_RUN_DIR/options.txt"
echo "run/mods："; ls -l "$VB_RUN_DIR/mods/"
echo "run/options.txt："
grep -E '^(guiScale|renderDistance|particles|lang):' "$VB_RUN_DIR/options.txt"
