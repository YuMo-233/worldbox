#!/usr/bin/env bash
# worldbox 场景：Item 384 Phase B 大气 + 后处理（同一机位逐项开/关对照）。
#
# 机位：棋盘中心 (512,512)，yaw 180 / pitch 90，vhh=270（>240 进 MID 档才会世界锁死 → 云影 uniform 才会上传；
# 同时 270*2*1.779=960 < 1024，棋盘仍铺满整个屏幕，画面非黑 1.0）。
# 场景：setup three 提供陆地 / 城市 / 海面，冻结时间 6000（昼）与天气，sim 0 倍速静止。
# 产物：atmos-off.png + 各效果开图 + fx-readings.txt + perf.txt（frameMs 读数）。
set -uo pipefail
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
export VB_SCENE_LIB_ONLY=1
. "$HERE/three-cities.sh"
. "$HERE/fx-common.sh"
OUT_ARG=""
case "${1:-}" in
    en_us|zh_cn) ;;
    "") ;;
    *) OUT_ARG="$1" ;;
esac
OUT="${OUT_ARG:-${VB_SHOT_DIR:-docs/debug_shots/atmos}}"
mkdir -p "$OUT"
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-atmos}"
LOG="${VB_RUN_LOG:-build/visual-client.log}"
VHH=270
CAM_X=512
CAM_Z=512
CAM_Y=$(vhh_to_y "$VHH")
: >"$OUT/fx-readings.txt"
: >"$OUT/perf.txt"

fx_enter_world "$WORLD" "$SEED"

echo "== 铺场景：三城（提供陆地 / 城市 / 海面） =="
srv "/worldbox setup three $SEED"
sleep 5
srv "/worldbox sim speed 0"
srv "/execute in worldbox:sandbox run time set 6000"
sleep 2
wait_server_idle || exit 1

echo "== 相机到棋盘中心 (512,$CAM_Y,512) yaw180 pitch90 vhh=$VHH =="
tp "$CAM_X" "$CAM_Y" "$CAM_Z" 180 90
sleep 45
wait_server_idle || exit 1
fx_ui_hide

perf_read() {
    local label="$1" i line
    for i in 1 2 3; do
        cli "/worldbox view info"
        sleep 2
        line=$(grep -a "frameMs=" "$LOG" 2>/dev/null | tail -1)
        echo "$label|$line" >>"$OUT/perf.txt"
    done
}

echo "== 全关基线 =="
fx_apply base "/worldbox view fx atmos haze off" "/worldbox view fx atmos cloud off" "/worldbox view fx atmos tint off" "/worldbox view fx post tonemap off" "/worldbox view fx post dof off"
sleep 6
shot_valid atmos-off.png
perf_read off

echo "== 云影开 =="
fx_apply cloud "/worldbox view fx atmos cloud on"
sleep 6
shot_valid atmos-cloud-on.png
perf_read cloud

echo "== 晨昏色调开 =="
fx_apply tint "/worldbox view fx atmos tint on" "/worldbox view fx atmos cloud off"
sleep 6
shot_valid atmos-tint-on.png
perf_read tint

echo "== 距离雾开 =="
fx_apply haze "/worldbox view fx atmos tint off" "/worldbox view fx atmos haze on"
sleep 6
shot_valid atmos-haze-on.png
perf_read haze

echo "== 高光软压缩开 =="
fx_apply tonemap "/worldbox view fx atmos haze off" "/worldbox view fx post tonemap on"
sleep 6
shot_valid atmos-tonemap-on.png
perf_read tonemap

echo "== 移轴景深开 =="
fx_apply dof "/worldbox view fx post tonemap off" "/worldbox view fx post dof on"
sleep 6
shot_valid atmos-dof-on.png
perf_read dof

echo "== 全关收尾 =="
fx_apply end "/worldbox view fx post dof off"
sleep 4
shot_valid atmos-off-end.png
perf_read off-end

fx_ui_show
echo "== 场景结束，产物 =="
ls -l "$OUT"