#!/usr/bin/env bash
# Item 295 门禁：上帝面板 HUD 五条（V1 近景失败回话+闪红 / V2 小视口折叠 / V3 藏行阈值按真实视口高 / V4 状态条 6 块全在视口内 / V5 字号档随视口）。
#
# 判据全在 tools/item295_gate.py，本脚本只负责「找到读数 + 跑判据 + 打 verdict=」。
set +e
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
ROOT=$(cd "$HERE/../../../.." && pwd)
OUT_DIR="${VB_OUT_DIR:-$ROOT/build}"
mkdir -p "$OUT_DIR"
OUT="$OUT_DIR/item295-gate.txt"
: >"$OUT"

SHOTS="${VB_SHOT_DIR:-$OUT_DIR/shots}"
READINGS="$OUT_DIR/item295-readings.txt"
code=0

echo "== Item 295 门禁：上帝面板 HUD ==" | tee -a "$OUT"
echo "   读数：$READINGS" | tee -a "$OUT"
echo "   截图目录：$SHOTS" | tee -a "$OUT"
echo "" | tee -a "$OUT"

if [ ! -f "$READINGS" ]; then
    echo "【红】读数文件不存在（场景脚本没跑起来）：$READINGS" | tee -a "$OUT"
    echo "" | tee -a "$OUT"
    echo "verdict=RED" | tee -a "$OUT"
    exit 1
fi

if command -v python3 >/dev/null 2>&1; then
    PY=python3
elif command -v python >/dev/null 2>&1; then
    PY=python
else
    echo "【红】环境里没有 python3 / python，判据跑不了" | tee -a "$OUT"
    echo "verdict=RED" | tee -a "$OUT"
    exit 1
fi

echo "== 判据 ==" | tee -a "$OUT"
if [ -d "$SHOTS" ]; then
    echo "   截图目录在" | tee -a "$OUT"
else
    echo "【红】截图目录不存在：$SHOTS（图只存盘不回看，但文件必须在）" | tee -a "$OUT"
    code=1
fi

"$PY" "$ROOT/tools/item295_gate.py" --readings "$READINGS" --shots "$SHOTS" | tee -a "$OUT"
rc=${PIPESTATUS[0]}
[ "$rc" -ne 0 ] && code=1

verdict=RED
[ "$code" -eq 0 ] && verdict=GREEN
{
    echo ""
    echo "verdict=$verdict"
} | tee -a "$OUT"

SUMMARY="${GITHUB_STEP_SUMMARY:-}"
if [ -n "$SUMMARY" ] && [ -w "$SUMMARY" ]; then
    {
        echo ""
        echo "### Item 295 上帝面板 HUD verdict=$verdict"
        echo ""
        echo "~~~"
        cat "$OUT"
        echo "~~~"
    } >>"$SUMMARY"
fi

exit "$code"
