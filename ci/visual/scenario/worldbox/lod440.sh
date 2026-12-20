#!/usr/bin/env bash
# Item 440 云端场景：远景 LOD 接 Iris 光影（差分证据）。
# 先跑 prep-iris.sh（Iris + MakeUp 包 + 大渲染距离），再跑 tools/lod440_scene.py：
# 相机对准 region(0,0) 角落，拍 LOD 开/关/再开三张图，算 on 对 off 的像素差分，
# 把「关掉 LOD 就整块变样」的硬证据落 readings.json 交给 lod440-gate.sh 判。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "$HERE/../../lib.sh"
OUT="${VB_OUT_DIR:-build/cloud-iris}"
SHOT_DIR="${VB_SHOT_DIR:-$OUT/shots}"
export VB_OUT_DIR="$OUT"
export VB_SHOT_DIR="$SHOT_DIR"
mkdir -p "$OUT" "$SHOT_DIR"
echo "== 0) 客户端就位 + 进沙盘 + 对准角落差分三张图 =="
START=$(date -u +%s)
python3 tools/lod440_scene.py 2>&1 | tee "$OUT/scene-run.txt"
RC=${PIPESTATUS[0]}
END=$(date -u +%s)
echo "lod440 场景耗时 $((END - START))s，退出码 $RC"
{ echo "elapsed_seconds=$((END - START))"; echo "scene_exit=$RC"; } >>"$OUT/timing.txt"
if [ -f "$SHOT_DIR/readings.json" ]; then cp "$SHOT_DIR/readings.json" "$OUT/readings.json"; fi
ls -1 "$SHOT_DIR" | head -40
exit "$RC"