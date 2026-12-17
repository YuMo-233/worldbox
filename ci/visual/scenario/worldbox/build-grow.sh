#!/usr/bin/env bash
# Item 372 P2 云端场景：建城网格浮现 + 道路/围墙/房屋生长 + 旗帜摆动。
# 拍 14 秒连帧落盘（图不回看），每帧的 build-growth 判据读数进 readings.json，交给 build-grow-gate.sh。
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=../../lib.sh
. "$HERE/../../lib.sh"
OUT="${VB_OUT_DIR:-build/cloud-build-grow}"
SHOT_DIR="${VB_SHOT_DIR:-$OUT/shots}"
export VB_OUT_DIR="$OUT"
export VB_SHOT_DIR="$SHOT_DIR"
mkdir -p "$OUT" "$SHOT_DIR"

echo "== 0) 客户端就位 + 落城 + 连拍 =="
START=$(date -u +%s)
python3 tools/build_grow_scene.py --port "${VB_PORT:-25599}" 2>&1 | tee "$OUT/scene-run.txt"
RC=${PIPESTATUS[0]}
END=$(date -u +%s)
echo "build-grow 场景耗时 $((END - START))s，退出码 $RC"
{ echo "elapsed_seconds=$((END - START))"; echo "scene_exit=$RC"; } >>"$OUT/timing.txt"
if [ -f "$SHOT_DIR/readings.json" ]; then
    cp "$SHOT_DIR/readings.json" "$OUT/readings.json"
fi
ls -1 "$SHOT_DIR" | head -80
exit "$RC"
