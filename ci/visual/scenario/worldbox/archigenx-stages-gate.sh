#!/usr/bin/env bash
# Item 534 判据入口：群系×阶段嵌套（同群系跨 tier 模板恒定+规模升 / 不同群系同 tier 模板异 / 木料可辨）。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "$HERE/../../lib.sh"
python3 "$HERE/archigenx-stages-gate.py"
