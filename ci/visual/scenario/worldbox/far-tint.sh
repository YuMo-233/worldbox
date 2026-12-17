#!/usr/bin/env bash
# Item 372 云端场景：远景草地颜色对齐真实草方块 + 群系染色。
# 拍完把 readings.json（探针日志/区域平均 RGB/图像统计）交给 far-tint-gate.sh。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "$HERE/../../lib.sh"
OUT="${VB_OUT_DIR:-build/cloud-far-tint}"
SHOT_DIR="${VB_SHOT_DIR:-$OUT/shots}"
export VB_OUT_DIR="$OUT"
export VB_SHOT_DIR="$SHOT_DIR"
mkdir -p "$OUT" "$SHOT_DIR"
echo "== 0) 客户端就位 + 两块纯草斑块 + 沼泽群系 + 三张图 =="
START=$(date -u +%s)
python3 tools/far_tint_scene.py 2>&1 | tee "$OUT/scene-run.txt"
RC=${PIPESTATUS[0]}
END=$(date -u +%s)
echo "far-tint 场景耗时 $((END - START))s，退出码 $RC"
{ echo "elapsed_seconds=$((END - START))"; echo "scene_exit=$RC"; } >>"$OUT/timing.txt"
if [ -f "$SHOT_DIR/readings.json" ]; then cp "$SHOT_DIR/readings.json" "$OUT/readings.json"; fi
ls -1 "$SHOT_DIR" | head -40
exit "$RC"
