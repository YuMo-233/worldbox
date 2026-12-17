#!/usr/bin/env bash
# Item 351 门禁：终局 / 成就 / 成就弹条三屏（A 晨光羊皮 token 版）—— 打印 verdict=PASS/FAIL。
set -uo pipefail
ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/../../../.." && pwd)
READINGS="${1:-${VB_OUT_DIR:-$ROOT/build}/item351-ending-readings.txt}"
PY="${PYTHON:-python}"
cd "$ROOT"
# 机械判据（静态 CSS/HTML + 探针读数），python 侧打印每条，返回非 0 即 FAIL。
$PY tools/item351_ending_gate.py --readings "$READINGS"
rc=$?
if [ "$rc" = "0" ]; then echo "verdict=PASS"; else echo "verdict=FAIL"; fi
exit $rc
