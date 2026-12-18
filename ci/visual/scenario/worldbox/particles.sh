#!/usr/bin/env bash
# worldbox 场景：Item 384 Phase C 粒子层 + 体积光（同一机位逐项开 / 关对照）。
#
# 机位：棋盘中心 (512,512)，yaw 180 / pitch 90，vhh=320。
#   320*2*1.779 = 1138 格 > 1024 棋盘 → 左右各露出约 57 格盘外海，浪缘水花才有水面可点；
#   同时仍在世界锁死的俯瞰档（>240），sandbox_post 才有地图 uv，火花能按世界锚点定位。
# 场景：setup three 提供陆地 / 城市 / 海面，冻结时间 6000（昼）与天气，sim 0 倍速静止。
# 产物：particles-off.png + 各单开帧 + 交战白色暗角对照帧 + 全开帧 + 全关收尾帧 +
#       fx-readings.txt + perf.txt（frameMs 读数），判据交给 particles-gate.sh。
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
OUT="${OUT_ARG:-${VB_SHOT_DIR:-docs/debug_shots/particles}}"
mkdir -p "$OUT"
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-particles}"
LOG="${VB_RUN_LOG:-build/visual-client.log}"
VHH=320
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

echo "== 全关基线（Phase B 逐像素基线） =="
fx_apply base "/worldbox view fx particles water off" "/worldbox view fx particles dust off" "/worldbox view fx particles spark off" "/worldbox view fx rays off" "/worldbox view fx shock off"
sleep 6
shot_valid particles-off.png
perf_read off

echo "== 浪缘水花开 =="
fx_apply water "/worldbox view fx particles water on"
sleep 6
shot_valid particles-water-on.png
perf_read water

echo "== 浮尘微粒开 =="
fx_apply dust "/worldbox view fx particles water off" "/worldbox view fx particles dust on"
sleep 6
shot_valid particles-dust-on.png
perf_read dust

echo "== 交战命中火花开（在地图中心定格一簇） =="
fx_apply spark "/worldbox view fx particles dust off" "/worldbox view fx particles spark on" "/worldbox view fx particles spark burst 512 512"
sleep 6
shot_valid particles-spark-on.png
perf_read spark

echo "== 体积光开 =="
fx_apply rays "/worldbox view fx particles spark off" "/worldbox view fx rays on"
sleep 6
shot_valid particles-rays-on.png
perf_read rays

echo "== 交战白色暗角对照帧（只开 Shock，火花关：两个亮效要能分开看） =="
fx_apply shock "/worldbox view fx rays off" "/worldbox view fx shock on"
sleep 6
shot_valid particles-shock-on.png
perf_read shock

echo "== 全开 =="
fx_apply all "/worldbox view fx shock off" "/worldbox view fx particles water on" "/worldbox view fx particles dust on" "/worldbox view fx particles spark on" "/worldbox view fx rays on" "/worldbox view fx particles spark burst 512 512"
sleep 6
shot_valid particles-all-on.png
perf_read all

echo "== 全关收尾（逐个关回，必须与基线逐像素一致） =="
fx_apply end "/worldbox view fx particles water off" "/worldbox view fx particles dust off" "/worldbox view fx particles spark off" "/worldbox view fx rays off" "/worldbox view fx shock off"
sleep 4
shot_valid particles-off-end.png
perf_read off-end

fx_ui_show
echo "== 场景结束，产物 =="
ls -l "$OUT"
