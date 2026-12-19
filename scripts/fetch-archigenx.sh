#!/usr/bin/env bash
# 下载 ArchiGenX NeoForge 1.21.1 mod jar 到 libs/，锁版本 + SHA-256 校验，
# 再把 jar 里 ai/onnxruntime/ 开头的条目（类+native）整段剥掉，确定性重打包出
# *-stripped.jar 供构建使用（Item 442 A方案，见 scripts/repack_archigenx.py）。
#
# 用法：bash scripts/fetch-archigenx.sh
# 可重复跑：原 jar 已存在且 SHA-256 匹配就跳过下载；重打包每次都做（确定性，
# 同样输入同样输出），保证 stripped jar 一定与当前算法一致。
#
# 升版须知：改下面 JAR_NAME / URL / SHA256 / SIZE 四个常量，并同步
#   - src/main/templates/META-INF/neoforge.mods.toml 里 archigenx 的 versionRange
#   - build.gradle 里 archigenxJar / archigenxStrippedJar 的路径
#   - .github/workflows/build.yml 无需改（自动调本脚本）
# 严禁把 jar 提交进仓库（.gitignore 已忽略 libs/）。
set -euo pipefail

JAR_NAME="archigenx-1.7.0-release-mc1.21.1-neoforge.jar"
URL="https://mediafilez.forgecdn.net/files/10380/578/${JAR_NAME}"
# CurseForge 文件 id 10380578；forgecdn 直链。SHA-256 与大小双锁，防 CDN 换件 / 截断。
SHA256="b595a99f62fcd573015ce70996085f9705ac28c3b746d8cfab983c8c3a81c055"
SIZE=234198780

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LIBS="${ROOT}/libs"
DEST="${LIBS}/${JAR_NAME}"

mkdir -p "${LIBS}"

NEED_DOWNLOAD=1
if [ -f "${DEST}" ]; then
  ACTUAL="$(sha256sum "${DEST}" | awk '{print $1}')"
  if [ "${ACTUAL}" = "${SHA256}" ]; then
    echo "ArchiGenX 已就位且哈希匹配，跳过下载：${DEST}"
    NEED_DOWNLOAD=0
  else
    echo "ArchiGenX 已存在但哈希不符（${ACTUAL}），重新下载。" >&2
    rm -f "${DEST}"
  fi
fi

if [ "${NEED_DOWNLOAD}" = "1" ]; then
  echo "下载 ArchiGenX：${URL}"
  # -f 失败即非零退出；--retry 抗 CDN 抖动。runner 是 Linux，无需 --ssl-no-revoke。
  curl -fSL --retry 3 --retry-delay 2 -o "${DEST}.part" "${URL}"
  mv "${DEST}.part" "${DEST}"

  ACTUAL_SIZE="$(wc -c < "${DEST}" | tr -d ' ')"
  if [ "${ACTUAL_SIZE}" != "${SIZE}" ]; then
    echo "::error::ArchiGenX 大小不符：期望 ${SIZE}，实际 ${ACTUAL_SIZE}" >&2
    exit 1
  fi
  ACTUAL_SHA="$(sha256sum "${DEST}" | awk '{print $1}')"
  if [ "${ACTUAL_SHA}" != "${SHA256}" ]; then
    echo "::error::ArchiGenX SHA-256 不符：期望 ${SHA256}，实际 ${ACTUAL_SHA}" >&2
    exit 1
  fi
  echo "ArchiGenX 校验通过：size=${ACTUAL_SIZE} sha256=${ACTUAL_SHA}"
fi

# ---------------------------------------------------------------------------
# Item 442 A方案重打包：把 jar 里 ai/onnxruntime/ 开头的条目（类+native）整段剥掉，
# 产出 *-stripped.jar 供 build.gradle 的 compileOnly / localRuntime 使用。剥除后
# ArchiGenX 的 FQN 不变，JNI 符号 Java_ai_onnxruntime_* 与 yumoai 共享的 onnxruntime
# 天然对上（重定位方案已实测生成全挂，见 Item 442 与 PR #286）。
# 重打包确定性（按名排序 + 固定时间戳）与断言（产物无 ai/onnxruntime/ 条目、自有条目
# 数一致、两次重打包字节相同）全在 scripts/repack_archigenx.py 里，任一失败即红。
# ---------------------------------------------------------------------------
STRIPPED_DEST="${LIBS}/${JAR_NAME%.jar}-stripped.jar"
echo "重打包 ArchiGenX：剥除 ai/onnxruntime/ -> ${STRIPPED_DEST}"
python3 "${ROOT}/scripts/repack_archigenx.py" "${DEST}" "${STRIPPED_DEST}"
echo "ArchiGenX 重打包完成：${STRIPPED_DEST}"
