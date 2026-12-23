#!/usr/bin/env bash
# Item 529 判据入口：同群系不同阶段（tier1 vs tier3）+ 不同群系同阶段（birch/jungle/plains tier3）。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "$HERE/../../lib.sh"
python3 "$HERE/archigenx-529-gate.py"
