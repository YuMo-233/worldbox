#!/usr/bin/env bash
# Item 138 判据：右键拖 200 物理像素 → 相机 XZ 位移（真机 baseline 318.62 ±2%）。
# 断言由 sandbox-drag.sh 落成 drag-assertions.tsv，这里只判红绿。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
OUT="${VB_OUT_DIR:-build/cloud-sandbox}"
REQUIRED='00-sandbox:10-phase-overview:11-half-height:12-taken:13-displacement:14-before-coords:15b-world-per-pixel:16-after-coords:20-left-not-taken:21-left-no-move:22-left-state-still'
SP_GATE_FILE="$OUT/drag-assertions.tsv" \
    SP_GATE_RESULT="$OUT/drag-verdict.txt" \
    GATE_NAME='Item138 右键拖 200px 相机位移' \
    REQUIRED="$REQUIRED" \
    bash "$HERE/tsv-gate.sh"
