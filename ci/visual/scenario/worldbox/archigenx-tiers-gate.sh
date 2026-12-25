#!/usr/bin/env bash
# Item 530 判据入口：群系分桶 x 阶段双维（A 轴不同群系同 tier 模板互异 / B 轴同群系不同 tier 模板一致）。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "$HERE/../../lib.sh"
python3 "$HERE/archigenx-tiers-gate.py" "${VB_OUT_DIR:-build/cloud-archigenx-tiers}/readings.json"
