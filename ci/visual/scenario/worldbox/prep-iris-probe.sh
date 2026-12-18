#!/usr/bin/env bash
# Item 428 探针版 prep：正常 prep-iris.sh 之后再放一个标志文件，让 PostFxLayer 的 sandbox_fx 整屏染洋红，
# 用来实测「Iris 光影开启时我们的后处理链有没有真的画到屏上」。只存在于探针分支。
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
VB_RUN_DIR="$(cd "${VB_RUN_DIR:-run}" 2>/dev/null && pwd || echo "${VB_RUN_DIR:-run}")"
export VB_RUN_DIR
bash "$HERE/prep-iris.sh"
touch "$VB_RUN_DIR/worldbox-postfx-probe.flag"
# 探针实验：让 Iris 别把本模组自建的 ShaderInstance 遮罩掉（MixinShaderInstance.iris$shouldSkipThis）。
# 只为了量「遮罩前后远海 LOD 是否出现」，不是最终方案。
printf 'allowUnknownShaders=true\n' >> "$VB_RUN_DIR/config/iris.properties"
echo "[prep-iris-probe] 已放探针标志：$VB_RUN_DIR/worldbox-postfx-probe.flag"
