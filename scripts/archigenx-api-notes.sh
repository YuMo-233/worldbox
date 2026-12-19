#!/usr/bin/env bash
# 用 javap 把 ArchiGenX 关键类（com.archigenx.gen.*）的完整公开签名导出成 API 备忘录。
#
# 用法：bash scripts/archigenx-api-notes.sh
# 前提：jar 已由 scripts/fetch-archigenx.sh 下载到 libs/。本机不起 JVM，
#       交给 .github/workflows/archigenx-api.yml 在 runner 上跑。
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
JAR="${ROOT}/libs/archigenx-1.7.0-release-mc1.21.1-neoforge.jar"
OUT="${ROOT}/docs/reports/item-442-p0-api-notes.md"

[ -f "${JAR}" ] || { echo "缺少 jar：先跑 scripts/fetch-archigenx.sh" >&2; exit 1; }
mkdir -p "$(dirname "${OUT}")"

{
  echo "# Item 442 P0 — ArchiGenX API 备忘录"
  echo
  echo "> 由 scripts/archigenx-api-notes.sh 在 GitHub Actions 里用 javap 生成（本机不起 JVM，全部上 CI）。"
  echo "> jar：$(basename "${JAR}")，SHA-256 见 scripts/fetch-archigenx.sh。"
  echo "> 生成时间：$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  echo
  echo "P0 只验证「依赖能挂上、世界能跑、API 可调」。下列签名是 P1/P2 接入 com.archigenx.gen.* 时的依据，"
  echo "覆盖 Generator / Assembly / BuildingTemplate / TemplateLibrary 等关键类及其嵌套类。"
  echo

  # 枚举 com/archigenx/gen/ 下所有 class（含嵌套类），逐个 javap -public。
  CLASSES="$(jar tf "${JAR}" | grep -E '^com/archigenx/gen/.*\.class$' | sed -E 's#/#.#g; s#\.class$##' | sort -u)"
  for cls in ${CLASSES}; do
    echo "## ${cls}"
    echo
    echo '```java'
    javap -public -classpath "${JAR}" "${cls}" 2>&1 || echo "(javap 失败：${cls})"
    echo '```'
    echo
  done
} > "${OUT}"
echo "已写入 ${OUT}"
