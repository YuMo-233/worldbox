#!/usr/bin/env bash
# Item 373 Phase 3 门禁：战略据点名册 —— 打印 verdict=PASS/FAIL。
# 判据：tools/item373_strategic_gate.py（读数 + 逐点名字/价值非空 + 静态语言键 + MapLayerMode 档）。
# 场景：ci/visual/scenario/worldbox/item373-strategic.sh。
set -uo pipefail
ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/../../../.." && pwd)
READINGS="${1:-${VB_OUT_DIR:-$ROOT/build}/item373-strategic-readings.txt}"
PY="${PYTHON:-python}"
cd "$ROOT"
$PY tools/item373_strategic_gate.py --readings "$READINGS"
rc=$?
if [ "$rc" = "0" ]; then echo "verdict=PASS"; else echo "verdict=FAIL"; fi
exit $rc
