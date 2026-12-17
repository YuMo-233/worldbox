#!/usr/bin/env bash
# Item 372 P3 判据入口。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "$HERE/../../lib.sh"
python3 "$HERE/city-plan-gate.py"
