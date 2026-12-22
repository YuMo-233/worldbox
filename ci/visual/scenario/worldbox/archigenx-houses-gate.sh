#!/usr/bin/env bash
# Item 448 判据入口：ArchiGenX 房屋视觉证据（复用 city-plan 场景读数 + client.log 生成证据）。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
python3 "$HERE/archigenx-houses-gate.py"
