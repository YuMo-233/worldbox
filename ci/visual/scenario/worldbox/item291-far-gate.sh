#!/usr/bin/env bash
# Item 291 云端判据：远景颜色来自方块贴图平均色 + 原版 tint。
#
# 读数全部来自客户端日志的 [far-color] 行（场景落盘到 $SHOTS/far-color.txt），阈值写死在 tools/item291_far.py，
# 本脚本只负责确认这确实是远景正交帧、把读数喂给工具并汇总 verdict，绝不按结果放宽阈值。
set +e

mkdir -p "${VB_OUT_DIR}"
OUT="${VB_OUT_DIR}/item291-far-gate.txt"
: >"$OUT"
code=0
TOOL=tools/item291_far.py
SHOTS="${VB_SHOT_DIR:-${VB_OUT_DIR}/shots}"
LOG="${VB_RUN_LOG:-${VB_RUN_DIR:-run}/logs/latest.log}"

echo "== 0/2 确认这是远景正交帧 ==" | tee -a "$OUT"
if grep -aq "\[far-view\] mode=ortho" "$LOG" 2>/dev/null; then
    echo "  [far-view] mode=ortho 命中（远景正交帧）" | tee -a "$OUT"
else
    echo "  【红】日志里没有 [far-view] mode=ortho，无法确认是远景帧" | tee -a "$OUT"
    code=1
fi

echo "== 1/2 读取 [far-color] 读数 ==" | tee -a "$OUT"
COLOR_FILE="$SHOTS/far-color.txt"
if [ ! -s "$COLOR_FILE" ]; then
    echo "  【红】缺 $COLOR_FILE（场景没落盘客户端 [far-color] 行）" | tee -a "$OUT"
    code=1
else
    echo "  读数文件：$COLOR_FILE（$(wc -l <"$COLOR_FILE") 行）" | tee -a "$OUT"
fi

echo "== 2/2 对比原版参考色 ==" | tee -a "$OUT"
if [ -s "$COLOR_FILE" ]; then
    if command -v python3 >/dev/null 2>&1; then
        PY=python3
    else
        PY=python
    fi
    "$PY" "$TOOL" "$COLOR_FILE" 2>&1 | tee -a "$OUT"
    rc=${PIPESTATUS[0]}
    [ "$rc" -ne 0 ] && code=1
else
    echo "  跳过比对（没有读数文件）" | tee -a "$OUT"
    code=1
fi

echo "== 汇总 ==" | tee -a "$OUT"
if [ "$code" -eq 0 ]; then
    echo "verdict=PASS" | tee -a "$OUT"
else
    echo "verdict=FAIL" | tee -a "$OUT"
fi
exit "$code"
