#!/usr/bin/env bash
# Item 104 判据：读 war-visuals.sh 落下的 readings.json（g104 工具算好的 measured），
# 逐条打印五组 + 遮挡组的读数与判定。只读不算，阈值全在 tools/g104_war_gates.py 里。
# 退出码：0 全绿；1 有未通过/未判定项；2 readings.json 不存在（场景没跑完）。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
OUT="${VB_OUT_DIR:-build/cloud-war}"
mkdir -p "$OUT"
python3 "$HERE/../../../../tools/g104_cloud_gate.py"
