#!/usr/bin/env bash
# Item 257 判据入口（visual.yml 的 gate_script 指向这里）。
# 场景：worldbox/wbov-overlay（g1 = 854×480 + guiScale 自动 2 → GUI 视口 427×240，
# 态 a 选中 city:1、态 b 无选中，各拍一张）。真正的判据在
# tools/overlay_audit/item257_gate.py，本脚本只拼产物路径。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
ROOT=$(cd "$HERE/../../../.." && pwd)

RECT_DIR="${VB_OUT_DIR:-build}/wbov"
SHOT_DIR="${VB_SHOT_DIR:-$RECT_DIR/shots}"

echo "== Item 257 判据：小视口整行 ==  rect=$RECT_DIR shots=$SHOT_DIR"
python3 "$ROOT/tools/overlay_audit/item257_gate.py" --rect-dir "$RECT_DIR" --shots "$SHOT_DIR"
