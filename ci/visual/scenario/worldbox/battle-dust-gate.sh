#!/usr/bin/env bash
# Item 372 P1 判据：读 battle-dust 场景落下的 readings.json 与同机位两帧，判「扬尘/血迹」是否出现。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=../../lib.sh
. "$HERE/../../lib.sh"
python3 "$HERE/battle-dust-gate.py"
