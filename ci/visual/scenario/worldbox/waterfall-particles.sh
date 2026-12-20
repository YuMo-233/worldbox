#!/usr/bin/env bash
# worldbox 场景：Item 426 世界域边缘瀑布的粒子层（落点水花 / 水雾 / 丝状水束）。
#
# 粒子挂在水幕坠底（世界域四条边的落点线）上：水花向上溅、水雾弥漫、水束贴幕下坠。
# 相机放在世界域北边**外侧**、抬高到 y=16、正对北边垂面（Item 426 打回后改的机位）：
# 幕挂在盘外 z=-524，竖直段 y 54..2、肩口 y 54..66；盘内往北看会被海面和盘边岩壁挡住（上一版 512,85,-455
# yaw180 pitch12 的失败现场）。上一版贴盘底 y=0 的机位把幕底暗带（y2..6）和粒子暗竖条（y6..15）拍进画面、
# 非黑掉到 0.69；改为抬高 16 格、抬头 43.2°：画面底行落在幕 y≈17，顶行落在肩口 y66，把这两段暗区移出取景，画面只留
# 幕的亮段 y17..66，六帧非黑抬到 ≥0.99。拍六张：双关基线 -> 只水幕（粒子关）
# -> 水幕+粒子 -> flow-a/flow-b（间隔 4s 看粒子在动）-> 双关收尾。只水幕帧与双开帧的差分就是粒子层自己，
# 门禁拿它证明粒子真的可见。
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

# ---- 3D 近景机位：世界域北边外侧、抬高到 y=16、正对北边垂面 ----
# 幕面 z=-524（worldMinBlock - SHOULDER_RADIUS），竖直段 y 54..2，肩口 y 54..66 贴着盘边。
# 相机 (0,16,-534) 距幕面 10 格、抬到 y=16、朝 +z（yaw0）、抬头 43.2°（pitch-43.2）：画面底行
# 射线在幕面 z=-524 处 y≈17，顶行射线 y≈66（肩口）；幕底暗带 y2..6 与粒子暗竖条 y6..15
# 都在画面之外，取景只留幕的亮段 y17..66，肩口以上不出现在画面内。
NEAR_X=0
NEAR_Y=16
NEAR_Z=-534
echo "== 近景机位 ($NEAR_X,$NEAR_Y,$NEAR_Z) yaw0 pitch-43.2 ="
tp "$NEAR_X" "$NEAR_Y" "$NEAR_Z" 0 -43.2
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
