#!/usr/bin/env bash
# worldbox 场景：Item 426 世界域边缘瀑布的粒子层（落点水花 / 水雾 / 丝状水束）。
#
# 粒子挂在水幕坠底（世界域四条边的落点线）上：水花向上溅、水雾弥漫、水束贴幕下坠。
# 相机用 425 验证过的 3D 近景机位（世界域北边内侧 512,85,-455 yaw180 pitch12），正对北边
# 落点线。拍六张：双关基线 -> 只水幕（粒子关）-> 水幕+粒子 -> flow-a/flow-b（间隔 2s 看
# 粒子在动）-> 双关收尾。只水幕帧与双开帧的差分就是粒子层自己，门禁拿它证明粒子真的可见。
#
# 用法：ci/visual/scenario/worldbox/waterfall-particles.sh [输出目录]
set -uo pipefail

. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
export VB_SCENE_LIB_ONLY=1
# shellcheck source=three-cities.sh
. "$HERE/three-cities.sh"
# shellcheck source=fx-common.sh
. "$HERE/fx-common.sh"

# visual.yml 把 lang 当第一个参数传进来（en_us|zh_cn）；别把它当输出目录。
OUT_ARG=""
case "${1:-}" in
    en_us|zh_cn) ;;
    "") ;;
    *) OUT_ARG="$1" ;;
esac
OUT="${OUT_ARG:-${VB_SHOT_DIR:-docs/debug_shots/waterfall-particles}}"
mkdir -p "$OUT"
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-waterfall-particles}"
LOG="${VB_RUN_LOG:-build/visual-client.log}"

: >"$OUT/fx-readings.txt"

fx_enter_world "$WORLD" "$SEED"

# ---- 3D 近景机位：世界域北边内侧，正对北边落点线 ----
NEAR_X=512
NEAR_Z=-455
NEAR_Y=85
echo "== 近景机位 ($NEAR_X,$NEAR_Y,$NEAR_Z) yaw180 pitch12 ="
tp "$NEAR_X" "$NEAR_Y" "$NEAR_Z" 180 12
sleep 10
dump_diag '  机位'
cli '/worldbox view pixel'
sleep 1
grep -a '像素档位' "$LOG" | tail -1 | tee -a "$OUT/fx-readings.txt"
wait_server_idle || exit 1

fx_ui_hide

echo "== 拍 双关 / 只水幕 / 水幕+粒子 / flow-a / flow-b / 双关收尾 ="
fx_apply p-off '/worldbox view fx water waterfall off' '/worldbox view fx water waterfall-particles off'
sleep 12
shot_valid p-off.png
fx_apply p-curtain '/worldbox view fx water waterfall on' '/worldbox view fx water waterfall-particles off'
sleep 12
shot_valid p-curtain.png
fx_apply p-on '/worldbox view fx water waterfall on' '/worldbox view fx water waterfall-particles on'
sleep 12
shot_valid p-on.png
grep -a '瀑布粒子' "$LOG" | tail -1 | tee -a "$OUT/fx-readings.txt"
fx_apply p-flow-a '/worldbox view fx water waterfall on' '/worldbox view fx water waterfall-particles on'
sleep 12
shot_valid p-flow-a.png
grep -a '瀑布粒子' "$LOG" | tail -1 | tee -a "$OUT/fx-readings.txt"
sleep 4
fx_apply p-flow-b '/worldbox view fx water waterfall on' '/worldbox view fx water waterfall-particles on'
sleep 12
shot_valid p-flow-b.png
grep -a '瀑布粒子' "$LOG" | tail -1 | tee -a "$OUT/fx-readings.txt"
fx_apply p-off-end '/worldbox view fx water waterfall off' '/worldbox view fx water waterfall-particles off'
sleep 12
shot_valid p-off-end.png

fx_ui_show
echo "== 场景结束，产物 ="
ls -l "$OUT"
