#!/usr/bin/env bash
# Item 373 Phase 2B 门禁：王座顶栏 + 加冕演出（≤3s）+ 胜仗战报 —— 打印 verdict=PASS/FAIL。
# 判据：tools/item373_royal_gate.py（读数 + DOM 回读 + 服务端城表重算 + 三张 PNG + 静态红线）。
# 场景：ci/visual/scenario/worldbox/item373-royal.sh。
set -uo pipefail
ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/../../../.." && pwd)
READINGS="${1:-${VB_OUT_DIR:-$ROOT/build}/item373-royal-readings.txt}"
PY="${PYTHON:-python}"
cd "$ROOT"
$PY tools/item373_royal_gate.py --readings "$READINGS"
rc=$?
if [ "$rc" = "0" ]; then echo "verdict=PASS"; else echo "verdict=FAIL"; fi
exit $rc
