#!/usr/bin/env bash
# Item 384 云端场景：Iris 光影兼容（Plan A）结构烟测。
# 拍两张图（沙盘俯瞰远景区 + 近景 LOD 覆盖区），图只落盘不回看；
# 客户端日志（[iris-compat] 状态行 + 光影包使用行）与两张图交给 iris-gate.sh 判。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "$HERE/../../lib.sh"
OUT="${VB_OUT_DIR:-build/cloud-iris}"
SHOT_DIR="${VB_SHOT_DIR:-$OUT/shots}"
export VB_OUT_DIR="$OUT"
export VB_SHOT_DIR="$SHOT_DIR"
mkdir -p "$OUT" "$SHOT_DIR"
echo "== 0) 客户端就位 + 进沙盘 + 俯瞰/近景两张图 =="
START=$(date -u +%s)
python3 tools/iris_scene.py 2>&1 | tee "$OUT/scene-run.txt"
RC=${PIPESTATUS[0]}
END=$(date -u +%s)
echo "iris 场景耗时 $((END - START))s，退出码 $RC"
{ echo "elapsed_seconds=$((END - START))"; echo "scene_exit=$RC"; } >>"$OUT/timing.txt"
if [ -f "$SHOT_DIR/readings.json" ]; then cp "$SHOT_DIR/readings.json" "$OUT/readings.json"; fi
ls -1 "$SHOT_DIR" | head -40
exit "$RC"
