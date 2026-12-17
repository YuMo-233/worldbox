#!/usr/bin/env bash
# Item 372 P4 云端场景：同机位「平静帧 / 交战帧」两张图，判据交给 post-fx-gate.sh。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=../../lib.sh
. "$HERE/../../lib.sh"
OUT="${VB_OUT_DIR:-build/cloud-post-fx}"
SHOT_DIR="${VB_SHOT_DIR:-$OUT/shots}"
export VB_OUT_DIR="$OUT"
export VB_SHOT_DIR="$SHOT_DIR"
mkdir -p "$OUT" "$SHOT_DIR"
python3 -m pip install --quiet --disable-pip-version-check numpy pillow
python3 -c 'import numpy, PIL.Image; print("numpy %s / PIL %s" % (numpy.__version__, PIL.__version__))'
echo "== 0) 客户端就位 + 平静帧 + 交战帧 =="
START=$(date -u +%s)
python3 tools/post_fx_scene.py --port "${VB_PORT:-25599}" 2>&1 | tee "$OUT/scene-run.txt"
RC=${PIPESTATUS[0]}
END=$(date -u +%s)
echo "post-fx 场景耗时 $((END - START))s，退出码 $RC"
{ echo "elapsed_seconds=$((END - START))"; echo "scene_exit=$RC"; } >>"$OUT/timing.txt"
if [ -f "$SHOT_DIR/readings.json" ]; then cp "$SHOT_DIR/readings.json" "$OUT/readings.json"; fi
ls -1 "$SHOT_DIR" | head -40
exit "$RC"
