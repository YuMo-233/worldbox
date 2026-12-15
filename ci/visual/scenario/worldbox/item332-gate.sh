#!/usr/bin/env bash
# Item 332 云端判据：远景树精灵点数 == 世界真实树干列数（逐区相对误差 <= 10%，空地基本为 0）。
# 判据常量与判红逻辑都在 tools/item332_gate.py，本脚本只负责取读数文件并跑它，绝不放宽阈值。
set +e

mkdir -p "${VB_OUT_DIR}"
OUT="${VB_OUT_DIR}/item332-gate.txt"
: >"$OUT"
LOG="${VB_RUN_LOG:-${VB_RUN_DIR:-run}/logs/latest.log}"
READ="${VB_OUT_DIR}/item332-readings.txt"

if [ ! -s "$READ" ]; then
    grep -aE '\[trees-(region|real|sprite|index)\]' "$LOG" >"$READ" 2>/dev/null
fi

echo "== Item 332 判据：读 $READ ==" | tee -a "$OUT"
python3 tools/item332_gate.py "$READ" 2>&1 | tee -a "$OUT"
rc=${PIPESTATUS[0]}
echo "gate_exit=$rc" | tee -a "$OUT"
exit "$rc"
