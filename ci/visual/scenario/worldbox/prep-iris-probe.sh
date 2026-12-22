#!/usr/bin/env bash
# Item 428 探针版 prep：只做正常 prep-iris.sh。
# Item 522 返工：探针仍由 worldbox-postfx-probe.flag 打开（PostFxLayer 现在每帧重读这个文件），
# 门禁图阶段 flag 在（判据要 magenta_frac 0.15~0.40），拍完成品图前由 tools/iris_scene.py 删掉 flag。
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
bash "$HERE/prep-iris.sh"
touch "${VB_RUN_DIR:-run}/worldbox-postfx-probe.flag"
echo "[prep-iris-probe] 探针 flag 已放上（场景拍完成品图前会删掉）"
