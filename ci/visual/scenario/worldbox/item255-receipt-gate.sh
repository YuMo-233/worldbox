#!/usr/bin/env bash
# Item 255 门禁：沙盘命令回执（成功 / 失败提示）。
#
# 回执是 GuiGraphics 直接画的，不在 AUI 的 DOM 里（/api/screen/state 读不到它），
# 所以只能数像素。判据全在 tools/item255_receipt.py，本脚本只负责「备齐帧 + 落盘 + 给判决」。
#
# 判据（阈值都在工具顶部，本脚本一个字不改、不放宽）：
#   1. 02 有白字：worldbox god on 的三行 sendSuccess 画出来了，且不是红字；
#   2. 04 有红字：一条 sendFailure 画出来了，而且明显比成功那条更红（肉眼可分）；
#   3. 三行堆叠：02 的文本行数明显多于 04，说明不是「只画最后一条」（MAX_VISIBLE=3）；
#   4. 到点消失：03 / 05 在 9 秒后回到基线（回执寿命 6 秒）。
# 场景里 HUD / panel / labels 全关：能拍到回执，本身就是「回执不挂在 hud 总开关下面」的证据。
#
# 环境：
#   VB_OUT_DIR   门禁输出目录（本脚本写 item255-receipt-gate.txt 与 item255-receipt-readings.json）
#   VB_SHOT_DIR  场景脚本的 $OUT。截图落在那里，**不是** VB_OUT_DIR——item188 踩过这个坑。
set +e

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
ROOT=$(cd "$HERE/../../../.." && pwd)
OUT_DIR="${VB_OUT_DIR:-$ROOT/build/visual}"
mkdir -p "$OUT_DIR"
OUT="$OUT_DIR/item255-receipt-gate.txt"
: >"$OUT"

SHOTS="${VB_SHOT_DIR:-$OUT_DIR/shots}"
code=0

echo "== Item 255 门禁：沙盘命令回执 ==" | tee -a "$OUT"
echo "   截图目录：$SHOTS" | tee -a "$OUT"
echo "   输出目录：$OUT_DIR" | tee -a "$OUT"
echo "" | tee -a "$OUT"

if [ ! -d "$SHOTS" ]; then
    echo "【红】截图目录不存在：$SHOTS" | tee -a "$OUT"
    exit 1
fi

echo "== 备料核对 ==" | tee -a "$OUT"
for pattern in '01-baseline-*.png' '02-success-*.png' '03-expired.png' '04-fail-*.png' '05-expired-fail.png'; do
    if compgen -G "$SHOTS/$pattern" >/dev/null; then
        echo "   [有] $pattern" | tee -a "$OUT"
    else
        echo "【红】缺 $SHOTS/$pattern" | tee -a "$OUT"
        code=1
    fi
done

if command -v python3 >/dev/null 2>&1; then
    PY=python3
elif command -v python >/dev/null 2>&1; then
    PY=python
else
    echo "【红】环境里没有 python3 / python，判据跑不了" | tee -a "$OUT"
    PY=
fi

if [ -z "$PY" ]; then
    verdict=RED
    echo "" | tee -a "$OUT"
    echo "verdict=$verdict" | tee -a "$OUT"
    exit 1
fi

if [ "${VB_SKIP_PIP:-0}" != "1" ]; then
    echo "" | tee -a "$OUT"
    echo "== 依赖（numpy / pillow）==" | tee -a "$OUT"
    "$PY" -m pip install --quiet --disable-pip-version-check numpy pillow 2>&1 | tail -3 | tee -a "$OUT"
fi

READINGS="$OUT_DIR/item255-receipt-readings.json"
echo "" | tee -a "$OUT"
echo "== 判据 ==" | tee -a "$OUT"
"$PY" "$ROOT/tools/item255_receipt.py" --shots "$SHOTS" --json "$READINGS" | tee -a "$OUT"
rc=${PIPESTATUS[0]}
[ "$rc" -ne 0 ] && code=1

verdict=RED
[ "$code" -eq 0 ] && verdict=GREEN

{
    echo ""
    echo "verdict=$verdict"
    [ -f "$READINGS" ] && echo "readings=$READINGS"
} | tee -a "$OUT"

SUMMARY="${GITHUB_STEP_SUMMARY:-}"
if [ -n "$SUMMARY" ] && [ -w "$SUMMARY" ]; then
    {
        echo ""
        echo "### Item 255 沙盘命令回执 verdict=$verdict"
        echo ""
        echo "~~~"
        cat "$OUT"
        echo "~~~"
    } >>"$SUMMARY"
fi

exit "$code"
