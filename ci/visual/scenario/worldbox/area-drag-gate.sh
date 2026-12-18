#!/usr/bin/env bash
# Item 403 Phase 5 门禁：读 area-drag.sh 落下的断言表，红绿只看 PASS/FAIL 与必需项是否齐全。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
OUT="${VB_OUT_DIR:-build/visual-item403}"
REQUIRED='00-overview:01-baseline-clear:02-start-accepted:03-drag-begin:04-preview-shot:05-finish-log:06-finish-box:07-info-matches:08-context:09-cancel-log:10-cancel-keeps-area:11-cancel-no-write:12-end-change'
SP_GATE_FILE="$OUT/area-drag-assertions.tsv" \
    SP_GATE_RESULT="$OUT/area-drag-verdict.txt" \
    GATE_NAME='Item403 Phase5 圈地拖拽 UI' \
    REQUIRED="$REQUIRED" \
    bash "$HERE/tsv-gate.sh"
rc=$?
echo "GATE_RESULT=$OUT/area-drag-verdict.txt"
exit "$rc"