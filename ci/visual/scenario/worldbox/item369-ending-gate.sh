#!/usr/bin/env bash
# Item 369 门禁：成就弹条 + 终局结算统一到「A 晨光羊皮」，终局胜者做炫酷版 —— 打印 verdict=PASS/FAIL。
# 判据：tools/item369_ending_gate.py（静态 CSS/HTML/Java + 运行时探针读数 + 六张图）。
# 场景：worldbox/item351-ending + scenario_args="--states=last,ach,toast --suffix=-369"。
set -uo pipefail
ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/../../../.." && pwd)
READINGS="${1:-${VB_OUT_DIR:-$ROOT/build}/item369-ending-readings.txt}"
PY="${PYTHON:-python}"
cd "$ROOT"
$PY tools/item369_ending_gate.py --readings "$READINGS"
rc=$?
if [ "$rc" = "0" ]; then echo "verdict=PASS"; else echo "verdict=FAIL"; fi
exit $rc
