#!/usr/bin/env bash
# Item 540 判据入口：tier1/tier4 铺满 + 门口朝路近景非空帧。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "$HERE/../../lib.sh"
python3 "$HERE/archigenx-door-facing-gate.py"