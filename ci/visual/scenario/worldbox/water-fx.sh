#!/usr/bin/env bash
# worldbox 场景：Item 384 Phase A 水体基础着色（波纹高光 / 深浅分档 / 岸线泡沫）。
#
# 机位同 parallax：棋盘中心 (512,512)，vhh=320，俯瞰。捏三块确定深度的水：
#   深水盆 中心 (236,392) 半径 30，底面 40（水面深 25 格 -> 深档）
#   浅水盆 中心 (796,632) 半径 26，顶面 64（水面深 1 格 -> 浅档 + 岸线）
#   边界盆 中心 (0,512)   半径 25，顶面 64（紧贴棋盘左边界，浅档，验证与盘外海环衔接）
# 拍五张：water-off / water-depth / water-ripple / water-foam / water-on。
# 用法：ci/visual/scenario/worldbox/water-fx.sh [输出目录]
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
OUT="${OUT_ARG:-${VB_SHOT_DIR:-docs/debug_shots/water-fx}}"
mkdir -p "$OUT"
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-water-fx}"
LOG="${VB_RUN_LOG:-build/visual-client.log}"
VHH=320
CAM_X=512
CAM_Z=512
CAM_Y=$(vhh_to_y "$VHH")

: >"$OUT/fx-readings.txt"

fx_enter_world "$WORLD" "$SEED"

echo "== 相机到棋盘中心 (512,$CAM_Y,512) yaw180 pitch90 vhh=$VHH =="
tp "$CAM_X" "$CAM_Y" "$CAM_Z" 180 90
sleep 10
dump_diag '  机位'
cli '/worldbox view pixel'
sleep 1
grep -a '像素档位' "$LOG" | tail -1 | tee -a "$OUT/fx-readings.txt"
wait_server_idle || exit 1

echo "== 逐点压水盆中心到 40 并 flatten 到底面 40 =="
seq_base=$(sculpt_seq)
while read -r wx wz br; do
    [ -n "$wx" ] || continue
    echo "  水盆 ($wx,$wz) r=$br"
    fx_goto "$wx" "$wz" || exit 1
    sculpt_lower "$wx" "$wz" 1 32 || exit 1
    sleep 0.5
    sculpt_lower "$wx" "$wz" 1 32 || exit 1
    sleep 0.5
    sculpt_flatten "$wx" "$wz" "$br" 32 || exit 1
    sleep 0.2
done <<'EOF'
236 392 30
796 632 26
0 512 25
EOF
wait_sculpt_seq "${seq_base:-0}" 300 || exit 1
sleep 4

seq_base=$(sculpt_seq)
echo "== 逐点把浅水盆 / 边界盆抬到 64（seq_base=${seq_base:-0}） =="
fx_goto 796 632 || exit 1
sculpt_raise 796 632 26 24 || exit 1
sleep 0.2
fx_goto 0 512 || exit 1
sculpt_raise 0 512 25 24 || exit 1
wait_sculpt_seq "${seq_base:-0}" 300 || exit 1
sleep 4

tp "$CAM_X" "$CAM_Y" "$CAM_Z" 180 90
sleep 10
wait_server_idle || exit 1

fx_ui_hide

echo "== 拍 water-off =="
fx_apply off '/worldbox view fx parallax off' '/worldbox view fx quality mid' \
    '/worldbox view fx water ripple off' '/worldbox view fx water depth off' '/worldbox view fx water foam off'
sleep 12
shot_valid water-off.png

echo "== 拍 water-depth =="
fx_apply depth '/worldbox view fx water depth on'
sleep 12
shot_valid water-depth.png

echo "== 拍 water-ripple =="
fx_apply ripple '/worldbox view fx water depth off' '/worldbox view fx water ripple on'
sleep 12
shot_valid water-ripple.png

echo "== 拍 water-foam =="
fx_apply foam '/worldbox view fx water ripple off' '/worldbox view fx quality high' \
    '/worldbox view fx water depth on' '/worldbox view fx water foam on'
sleep 12
shot_valid water-foam.png

echo "== 拍 water-on =="
fx_apply on '/worldbox view fx water ripple on'
sleep 12
shot_valid water-on.png

fx_ui_show
echo "== 场景结束，产物 =="
ls -l "$OUT"
