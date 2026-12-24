#!/usr/bin/env bash
# Item 534 云端场景：群系×阶段嵌套对比。birch 群系建 tier1/2/4 三城（同群系跨阶段，模板恒为 birch），
# jungle 建 tier2 一城（同阶段不同群系，模板=jungle）。拍完把 readings.json 交给 archigenx-stages-gate.sh。
set -uo pipefail

. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "$HERE/../../lib.sh"
OUT="${VB_OUT_DIR:-build/cloud-archigenx-stages}"
SHOT_DIR="${VB_SHOT_DIR:-$OUT/shots}"
export VB_OUT_DIR="$OUT"
export VB_SHOT_DIR="$SHOT_DIR"
mkdir -p "$OUT" "$SHOT_DIR"
echo "== 0) 客户端就位 + 群系×阶段 4 城 + 8 张图 =="
START=$(date -u +%s)
python3 tools/archigenx_stages_scene.py 2>&1 | tee "$OUT/scene-run.txt"
RC=${PIPESTATUS[0]}
END=$(date -u +%s)
echo "archigenx-stages 场景耗时 $((END - START))s，退出码 $RC"
{ echo "elapsed_seconds=$((END - START))"; echo "scene_exit=$RC"; } >>"$OUT/timing.txt"
if [ -f "$SHOT_DIR/readings.json" ]; then cp "$SHOT_DIR/readings.json" "$OUT/readings.json"; fi
ls -1 "$SHOT_DIR" | head -40
exit "$RC"
