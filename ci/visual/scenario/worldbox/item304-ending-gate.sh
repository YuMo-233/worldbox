#!/usr/bin/env bash
# Item 304 门禁：终局结算 / 成就 UI。
#
# 判据全在 tools/item304_ending_gate.py，本脚本只负责「找到读数 + 跑判据 + 打 verdict=」。
# 判据（每条都在工具顶部、阈值写在工具里，本脚本一个字不改）：
#   1. 无数据无夹具时三块一块都不画（空态不是异常，也不是报错）；
#   2. last_polity / time_up / empty 三种结算形态各画对（胜者对手天数 / 积分榜 8 行上限 / 空态文案）；
#   3. 成就列表 5 行 2 达成 3 置灰；
#   4. 成就提示弹出 + 6 秒后消失；
#   5. 两档逻辑视口（854x480 与 640x360）下，三块都装得下、居中栏不与右栏重叠、提示不压在面板上。
set +e
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
ROOT=$(cd "$HERE/../../../.." && pwd)
OUT_DIR="${VB_OUT_DIR:-$ROOT/build}"
mkdir -p "$OUT_DIR"
OUT="$OUT_DIR/item304-ending-gate.txt"
: >"$OUT"

SHOTS="${VB_SHOT_DIR:-$OUT_DIR/shots}"
READINGS="$OUT_DIR/item304-ending-readings.txt"
code=0

echo "== Item 304 门禁：终局结算 / 成就 UI ==" | tee -a "$OUT"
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

"$PY" "$ROOT/tools/item304_ending_gate.py" --readings "$READINGS" --shots "$SHOTS" | tee -a "$OUT"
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
        echo "### Item 304 终局结算 / 成就 UI verdict=$verdict"
        echo ""
        echo "~~~"
        cat "$OUT"
        echo "~~~"
    } >>"$SUMMARY"
fi

exit "$code"
