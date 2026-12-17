#!/usr/bin/env bash
# Item 372 判据入口：远景草色对齐真实草方块 + 群系染色生效。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "$HERE/../../lib.sh"
python3 "$HERE/far-tint-gate.py"
