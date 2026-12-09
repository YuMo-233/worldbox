#!/usr/bin/env bash
# Item 146 判据：俯瞰 ⇄ 近景 鼠标交接（云端结构性读数）。
# 断言由 sandbox-mouse.sh 落成 mouse-assertions.tsv，这里只判红绿，不放宽任何条件。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
OUT="${VB_OUT_DIR:-build/cloud-sandbox}"
REQUIRED='00-sandbox:10-phase-overview:11-grab-overview:12-release-once:13-no-grab-while-overview:14-no-poll-release:20-phase-near:21-grab-near:22-grab-once:23-no-poll-grab:30-phase-overview-2:31-grab-overview-2:32-release-twice:33-grab-unchanged:40-phase-near-2:41-grab-near-2:42-grab-seconds-2:43-release-unchanged:51-screen-opened:52-screen-closed:53-grab-after-close:54-phase-still-near:55-no-handoff-on-screen'
SP_GATE_FILE="$OUT/mouse-assertions.tsv" \
    SP_GATE_RESULT="$OUT/mouse-verdict.txt" \
    GATE_NAME='Item146 鼠标交接' \
    REQUIRED="$REQUIRED" \
    bash "$HERE/tsv-gate.sh"
