#!/usr/bin/env bash
# Item 530 云端场景：群系分桶 x 阶段（tier）双维验证。
#  A 轴「不同群系同阶段」：birch_forest / jungle / desert 三城，同 tier3（pop=500），
#    证明不同群系桶选到不同模板（birch / jungle / sand）；
#  B 轴「同群系不同阶段」：birch_forest 两城 tier2（pop=120）与 tier4（pop=900），
#    证明同群系桶模板不变、规模随 tier 变。
# 拍完把 readings.json（桶/模板/seed/木料统计/图像统计）交给 archigenx-tiers-gate.sh。
set -uo pipefail

. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "$HERE/../../lib.sh"
OUT="${VB_OUT_DIR:-build/cloud-archigenx-tiers}"
SHOT_DIR="${VB_SHOT_DIR:-$OUT/shots}"
export VB_OUT_DIR="$OUT"
export VB_SHOT_DIR="$SHOT_DIR"
mkdir -p "$OUT" "$SHOT_DIR"
echo "== 0) 客户端就位 + 双维五城 + 近景 =="
START=$(date -u +%s)
python3 tools/archigenx_tiers_scene.py 2>&1 | tee "$OUT/scene-run.txt"
RC=${PIPESTATUS[0]}
END=$(date -u +%s)
echo "archigenx-tiers 场景耗时 $((END - START))s，退出码 $RC"
{ echo "elapsed_seconds=$((END - START))"; echo "scene_exit=$RC"; } >>$OUT/timing.txt
if [ -f "$SHOT_DIR/readings.json" ]; then cp "$SHOT_DIR/readings.json" "$OUT/readings.json"; fi
ls -1 "$SHOT_DIR" | head -60
exit "$RC"
