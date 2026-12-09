#!/usr/bin/env bash
# Item 175 阶段二的判据入口（visual.yml 的 gate_script 指向这里）。
# 真正的判据在 tools/overlay_audit/eventlog_gate.py；本脚本只负责把本轮语言和
# 产物路径拼出来——语言取 run/options.txt，和场景写进去的是同一份，避免两边各说各话。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
ROOT=$(cd "$HERE/../../../.." && pwd)

RUN_DIR="${VB_RUN_DIR:-run}"
RECT_DIR="${VB_OUT_DIR:-build}/eventlog"
SHOT_DIR="${VB_SHOT_DIR:-$RECT_DIR/shots}"
LANG_CODE=$(grep -m1 '^lang:' "$RUN_DIR/options.txt" 2>/dev/null | cut -d: -f2 | tr -d '[:space:]')

echo "== 事件日志判据：lang=${LANG_CODE:-空} rect=$RECT_DIR shots=$SHOT_DIR =="
python3 "$ROOT/tools/overlay_audit/eventlog_gate.py" \
    --rect-dir "$RECT_DIR" \
    --shots "$SHOT_DIR" \
    --lang "${LANG_CODE:-}"
