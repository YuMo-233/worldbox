#!/usr/bin/env bash
# worldbox 场景：Item 425 世界域边缘水幕瀑布（桌布垂落式薄层曲面）。
#
# 水幕挂在世界域四条边（z=lo/hi、x=lo/hi，棋盘外扩后的外边界）上，从海平面
# （seaLevel-0.5）向下坠 DROP_DEPTH 格，和盘外海环连续过渡。相机贴近世界域北边
# （z≈-512）内侧拍两张：俯瞰（倾斜向下，看幕带横过画面上方）+ 3D 近景（低机位正对北边幕，
# 看幕面竖纹与随落差变淡）。每条拍 off/on/flow-a/flow-b/off-end，flow 两张间隔 2s 看竖纹下滚。
#
# 用法：ci/visual/scenario/worldbox/waterfall.sh [输出目录]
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
OUT="${OUT_ARG:-${VB_SHOT_DIR:-docs/debug_shots/waterfall}}"
mkdir -p "$OUT"
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-waterfall}"
LOG="${VB_RUN_LOG:-build/visual-client.log}"

: >"$OUT/fx-readings.txt"

fx_enter_world "$WORLD" "$SEED"

# ---- 俯瞰机位：世界域北边内侧，倾斜向下看北边幕带横过画面上方 ----
OV_X=512
OV_Z=-440
VHH=220
OV_Y=$(vhh_to_y "$VHH")
echo "== 俯瞰机位 ($OV_X,$OV_Y,$OV_Z) yaw180 pitch70 vhh=$VHH =="
tp "$OV_X" "$OV_Y" "$OV_Z" 180 70
sleep 10
dump_diag '  机位'
cli '/worldbox view pixel'
sleep 1
grep -a '像素档位' "$LOG" | tail -1 | tee -a "$OUT/fx-readings.txt"
wait_server_idle || exit 1

fx_ui_hide

echo "== 俯瞰拍 off/on/flow-a/flow-b/off =="
fx_apply off '/worldbox view fx water waterfall off' '/worldbox view fx water waterfall-particles off'
sleep 12
shot_valid overview-off.png
fx_apply on '/worldbox view fx water waterfall on' '/worldbox view fx water waterfall-particles on'
sleep 12
shot_valid overview-on.png
fx_apply flow-a '/worldbox view fx water waterfall on' '/worldbox view fx water waterfall-particles on'
sleep 12
shot_valid overview-flow-a.png
sleep 2
fx_apply flow-b '/worldbox view fx water waterfall on' '/worldbox view fx water waterfall-particles on'
sleep 12
shot_valid overview-flow-b.png
fx_apply overview-off-end '/worldbox view fx water waterfall off' '/worldbox view fx water waterfall-particles off'
sleep 12
shot_valid overview-off-end.png

# ---- 3D 近景机位：低机位正对北边幕，看幕面竖纹与随落差变淡 ----
NEAR_X=512
NEAR_Z=-455
NEAR_Y=85
echo "== 近景机位 ($NEAR_X,$NEAR_Y,$NEAR_Z) yaw180 pitch12 =="
tp "$NEAR_X" "$NEAR_Y" "$NEAR_Z" 180 12
sleep 10
dump_diag '  机位'
wait_server_idle || exit 1

fx_ui_hide

echo "== 近景拍 off/on/flow-a/flow-b/off =="
fx_apply near-off '/worldbox view fx water waterfall off' '/worldbox view fx water waterfall-particles off'
sleep 12
shot_valid near-off.png
fx_apply near-on '/worldbox view fx water waterfall on' '/worldbox view fx water waterfall-particles on'
sleep 12
shot_valid near-on.png
fx_apply near-flow-a '/worldbox view fx water waterfall on' '/worldbox view fx water waterfall-particles on'
sleep 12
shot_valid near-flow-a.png
sleep 2
fx_apply near-flow-b '/worldbox view fx water waterfall on' '/worldbox view fx water waterfall-particles on'
sleep 12
shot_valid near-flow-b.png
fx_apply near-off-end '/worldbox view fx water waterfall off' '/worldbox view fx water waterfall-particles off'
sleep 12
shot_valid near-off-end.png

fx_ui_show
echo "== 场景结束，产物 =="
ls -l "$OUT"
