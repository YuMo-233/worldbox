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

echo "== 逐点水盆：中心压 40 -> flatten；浅盆/边界盆再抬 64 =="
while read -r wx wz br rise; do
    [ -n "$wx" ] || continue
    echo "  水盆 ($wx,$wz) r=$br 抬 $rise"
    fx_goto "$wx" "$wz" || exit 1
    sculpt_lower_wait "$wx" "$wz" 1 32 || exit 1
    sculpt_lower_wait "$wx" "$wz" 1 32 || exit 1
    sculpt_flatten_wait "$wx" "$wz" "$br" 32 || exit 1
    if [ "$rise" -gt 0 ]; then
        sculpt_raise_wait "$wx" "$wz" "$br" "$rise" || exit 1
    fi
    sleep 2
done <<'EOF'
236 392 30 0
796 632 26 24
0 512 25 24
EOF

tp "$CAM_X" "$CAM_Y" "$CAM_Z" 180 90
sleep 75
wait_server_idle || exit 1

fx_ui_hide

echo "== 拍 water-off =="
fx_apply off '/worldbox view fx parallax off' '/worldbox view fx quality mid' \
    '/worldbox view fx lodwater off' \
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

# Item 705：近景段（3D、真方块可见）自绘 LOD 水在渲染距离内被整块挖掉，露出的必须是原版
# minecraft:water 方块。这里故意把 LodWater 开满 + 水效果全开：近景若还看见平涂色带或
# 波纹/泡沫，就说明挖除没生效。两张图只作证据，不进 water_fx_gate.py 的判据（判据不放宽）。
echo "== 近景：原版水方块（盘内湖 / 盘外海环）=="
fx_apply near '/worldbox view fx lodwater on' '/worldbox view fx water depth on' \
    '/worldbox view fx water ripple on' '/worldbox view fx water foam on'
# 盘内浅水盆 (796,632) 水面 y=66：相机吊到 y=74，朝北（yaw 180）俯角 22°。
tp 796 74 700 180 22
sleep 16
# 近景带天空（俯角 22°），过不了 shot_valid 的「非黑 ≥ 0.99」门槛，所以只拍不校验。
shot water-near-lake.png
# 盘边边界盆 (0,512) 贴着棋盘左边界：相机站在 x=60 朝西（yaw 90）俯角 20°，画面左侧就是盘外海环。
tp 60 74 512 90 20
sleep 16
shot water-near-sea.png

fx_ui_show
echo "== 场景结束，产物 =="
ls -l "$OUT"
