#!/usr/bin/env bash
# Item 384 Phase D 无光影回归场景：不装 Iris（旧路径），跑与 iris 相同的拍图。
#
# 用途：本工单对光影路径大改，但不能动无光影下的逐像素画面。这个场景把 Iris 从运行时准备里去掉
# （prep 用 prep-yumoai.sh，不跑 prep-iris.sh），让 IrisCompat.active() 恒 false —— 屏幕层不激活、
# 世界层画法与改动前一致。feat 与 master 各跑一遍、把两张图交给 tools/noshader_diff.py 逐像素比对。
# IRIS_WAIT_COMPAT_SECONDS=5：没装 Iris 就别等 [iris-compat] active=true，5s 后照样拍（gate 会判结构）。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "$HERE/../../lib.sh"
OUT="${VB_OUT_DIR:-build/cloud-noshader}"
SHOT_DIR="${VB_SHOT_DIR:-$OUT/shots}"
export VB_OUT_DIR="$OUT"
export VB_SHOT_DIR="$SHOT_DIR"
export IRIS_WAIT_COMPAT_SECONDS=5
export VB_TERRITORY_WAIT_SECONDS=0
mkdir -p "$OUT" "$SHOT_DIR"
echo "== 无光影回归拍图（不装 Iris） =="
START=$(date -u +%s)
python3 tools/iris_scene.py 2>&1 | tee "$OUT/scene-run.txt"
RC=${PIPESTATUS[0]}
END=$(date -u +%s)
echo "noshader 场景耗时 $((END - START))s，退出码 $RC"
{ echo "elapsed_seconds=$((END - START))"; echo "scene_exit=$RC"; } >>"$OUT/timing.txt"
if [ -f "$SHOT_DIR/readings.json" ]; then cp "$SHOT_DIR/readings.json" "$OUT/readings.json"; fi
ls -1 "$SHOT_DIR" | head -40
exit "$RC"