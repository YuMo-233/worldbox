#!/usr/bin/env bash
# Item 372 P2 判据入口：读 build-grow 场景的 readings.json，判网格浮现与生长顺序。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=../../lib.sh
. "$HERE/../../lib.sh"
python3 "$HERE/build-grow-gate.py"
