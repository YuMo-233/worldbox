#!/usr/bin/env bash
# Item 529 云端场景：两组对比图。
# 组 A（同群系不同阶段）：plains tier1（pop 20）vs plains tier3（pop 500）。
# 组 B（不同群系同阶段）：tier3（pop 500）plains vs birch_forest vs jungle。
# 拍完把 readings.json（tier/群系模板/首栋/近景木料分类）交给 archigenx-529-gate.sh。
set -uo pipefail

. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "$HERE/../../lib.sh"
OUT="${VB_OUT_DIR:-build/cloud-archigenx-529}"
SHOT_DIR="${VB_SHOT_DIR:-$OUT/shots}"
export VB_OUT_DIR="$OUT"
export VB_SHOT_DIR="$SHOT_DIR"
mkdir -p "$OUT" "$SHOT_DIR"
echo "== 0) 客户端就位 + 两组对比图（4 城）=="
START=$(date -u +%s)
python3 tools/archigenx_529_scene.py 2>&1 | tee "$OUT/scene-run.txt"
RC=${PIPESTATUS[0]}
END=$(date -u +%s)
echo "archigenx-529 场景耗时 $((END - START))s，退出码 $RC"
{ echo "elapsed_seconds=$((END - START))"; echo "scene_exit=$RC"; } >>$OUT/timing.txt
if [ -f "$SHOT_DIR/readings.json" ]; then cp "$SHOT_DIR/readings.json" "$OUT/readings.json"; fi
ls -1 "$SHOT_DIR" | head -40
exit "$RC"
