#!/usr/bin/env bash
# Item 428 探针版 prep：只做正常 prep-iris.sh。
# Item 522 返工：不再放 worldbox-postfx-probe.flag（那是链加载时读死的，关不掉）；
# 改由 tools/iris_scene.py 用客户端指令 `worldbox view probe on|off` 逐帧开关探针：
# 门禁图探针开（判据要 magenta_frac 0.15~0.40），成品交付图探针关（无紫块）。
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
bash "$HERE/prep-iris.sh"
echo "[prep-iris-probe] 探针改为场景里按帧开关（不再放标志文件）"
