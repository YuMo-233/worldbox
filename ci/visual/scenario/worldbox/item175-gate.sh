#!/usr/bin/env bash
# Item 175 的判据入口（visual.yml 的 gate_script 指向这里）。
# 两条判据都跑：
#   ① tools/overlay_audit/item175_gate.py  —— 名牌层是不是在所有 AUI 面板之下（本轮新加）；
#   ② tools/overlay_audit/eventlog_gate.py —— 原有的事件日志换行 / 左锚点 / 金色，语义一字未改。
# 语言取 run/options.txt，和场景写进去的是同一份，避免两边各说各话。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
ROOT=$(cd "$HERE/../../../.." && pwd)

RUN_DIR="${VB_RUN_DIR:-run}"
RECT_DIR="${VB_OUT_DIR:-build}/eventlog"
SHOT_DIR="${VB_SHOT_DIR:-$RECT_DIR/shots}"
LANG_CODE=$(grep -m1 '^lang:' "$RUN_DIR/options.txt" 2>/dev/null | cut -d: -f2 | tr -d '[:space:]')

wpath() {
    case "$1" in
        /*) if command -v cygpath >/dev/null 2>&1; then cygpath -w "$1"; else printf '%s' "$1"; fi ;;
        *) printf '%s' "$1" ;;
    esac
}

echo "== Item 175 层级判据：lang=${LANG_CODE:-空} rect=$RECT_DIR shots=$SHOT_DIR =="
python3 "$(wpath "$ROOT/tools/overlay_audit/item175_gate.py")" \
    --rects "$(wpath "$RECT_DIR/g1.txt")" \
    --aim "$(wpath "$RECT_DIR/item175-g1.json")" \
    --diag "$(wpath "$RECT_DIR/item175-g1-nopanel-diag.txt")" \
    --diag-on "$(wpath "$RECT_DIR/item175-g1-on-diag.txt")" \
    --shots "$(wpath "$SHOT_DIR")"
LAYER_RC=$?

echo
echo "== 事件日志判据（原有） =="
python3 "$(wpath "$ROOT/tools/overlay_audit/eventlog_gate.py")" \
    --rect-dir "$(wpath "$RECT_DIR")" \
    --shots "$(wpath "$SHOT_DIR")" \
    --lang "${LANG_CODE:-}"
LOG_RC=$?

echo
echo "verdict=$([ "$LAYER_RC" -eq 0 ] && [ "$LOG_RC" -eq 0 ] && echo True || echo False)"
[ "$LAYER_RC" -eq 0 ] && [ "$LOG_RC" -eq 0 ]
