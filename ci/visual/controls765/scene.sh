#!/usr/bin/env bash
# 765 专用云端场景。只创建一次临时世界，再调用现有控制复验脚本。
set -euo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
SCENES=$(cd "$HERE/../scenario/worldbox" && pwd)
REPO=$(cd "$HERE/../../.." && pwd)
TIER="${2:-A}"
LANG_CODE="${1:-zh_cn}"
VB_RUN_LOG="${VB_RUN_LOG:-$REPO/ci-visual-out/controls765/client.log}"
VB_OUT_DIR="${VB_OUT_DIR:-$REPO/ci-visual-out/controls765}"
export VB_RUN_LOG VB_OUT_DIR

. "$SCENES/lang.sh"
. "$SCENES/../../lib.sh"
VB_SCENE_LIB_ONLY=1 . "$SCENES/three-cities.sh"
vb_apply_scene_lang "$LANG_CODE"

mkdir -p "$VB_OUT_DIR"
note() { printf '%s\n' "$*" | tee -a "$VB_OUT_DIR/controls765-evidence.txt"; }
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="controls765-${LANG_CODE}-${TIER}"

note "== 765 设置页实拍 ${LANG_CODE}/${TIER} =="
vb_post /api/input/key '{"key":"J"}' >/dev/null
for _ in $(seq 1 60); do
    if grep -aq 'setup-hitbox ui-advanced-toggle' "$VB_RUN_LOG" 2>/dev/null; then break; fi
    sleep 1
done
grep -aq "setup-hitbox ui-advanced-toggle" "$VB_RUN_LOG"
python3 -B -X utf8 tools/item765_controls.py setup --tier "$TIER" --lang "$LANG_CODE" --port "${VB_PORT:-25599}" --log "$VB_RUN_LOG"
vb_post /api/input/key '{"key":"ESC"}' >/dev/null
sleep 3

note "== 765 运行态隔离世界 ${LANG_CODE}/${TIER} seed=${SEED} =="
VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
    "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}" >/dev/null
sleep 3
srv '/execute as @a run worldbox enter' >/dev/null
sleep 8
wait_in_sandbox || true
check_in_sandbox
srv "/worldbox setup three $SEED" >/dev/null
sleep 3
srv '/worldbox setup go' >/dev/null
sleep 5
tp 512 136 562 180 55
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false' >/dev/null
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false' >/dev/null
srv '/execute in worldbox:sandbox run time set 6000' >/dev/null
srv '/execute in worldbox:sandbox run weather clear' >/dev/null
srv '/worldbox sim speed 0' >/dev/null
sleep 5
cli '/worldbox view force overview' >/dev/null
cli '/worldbox view godpin on' >/dev/null
sleep 3

python3 -B -X utf8 tools/item765_controls.py live --tier "$TIER" --lang "$LANG_CODE" --port "${VB_PORT:-25599}" --log "$VB_RUN_LOG"

SHA=$(git rev-parse HEAD)
SRC="docs/debug_shots/765/$SHA/$LANG_CODE/$TIER"
DST="$VB_OUT_DIR/shots/controls765/$LANG_CODE/$TIER"
mkdir -p "$DST"
cp -a "$SRC/." "$DST/"
cp -f "$VB_RUN_LOG" "$VB_OUT_DIR/controls765-client.log" 2>/dev/null || true
note "真实截图目录=$DST"
