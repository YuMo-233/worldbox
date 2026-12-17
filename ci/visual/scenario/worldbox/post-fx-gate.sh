#!/usr/bin/env bash
# Item 372 P4 门禁壳：跑 post_fx_gate.py，打 verdict 行。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=../../lib.sh
. "$HERE/../../lib.sh"
OUT="${VB_OUT_DIR:-build/cloud-post-fx}"
export VB_SHOT_DIR="${VB_SHOT_DIR:-$OUT/shots}"
python3 "$HERE/post_fx_gate.py" 2>&1 | tee "$OUT/gate-run.txt"
RC=${PIPESTATUS[0]}
exit "$RC"
