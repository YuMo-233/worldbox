#!/usr/bin/env bash
# worldbox 场景：Item 423 俯瞰相机视角倾角（同一机位拍「默认倾角」与「倾角 0」两张图）。
#
# 倾角 = 俯瞰正交相机在（锁 yaw + 正俯 90°）之上叠加的视角旋转（改 view matrix，不是 2D 图像旋转）：
#   sandbox.overviewTiltPitch 默认 15（抬头，pitch 90→75）
#   sandbox.overviewTiltYaw   默认 -10（从正上方往左 10°，yaw 180→170）
# 两角独立、支持热重载；倾角 0 时逐像素回到改动前。
#
# 机位：棋盘中心 (512,512)，vhh=160（NEAR 像素档；NEAR 是屏幕相对画布，倾角直接改 view matrix，最直观）。
# MID/FAR 的世界锁死画布对照见 overview-tilt-mid.sh / overview-tilt-far.sh。
# 相机会候选俯瞰（离海平面约 201 > 120），等 400ms 切 OVERVIEW + 300ms 渐变后拍。
#
# 产物：overview-tilt-default.png / overview-tilt-zero.png / tilt-readings.txt
# 用法：ci/visual/scenario/worldbox/overview-tilt.sh [输出目录]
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
OUT="${OUT_ARG:-${VB_SHOT_DIR:-docs/debug_shots/overview-tilt}}"
mkdir -p "$OUT"
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-overview-tilt}"
LOG="${VB_RUN_LOG:-build/visual-client.log}"
RUN_DIR="${VB_RUN_DIR:-run}"
CFG="$RUN_DIR/config/worldbox-common.toml"
VHH=160
CAM_X=512
CAM_Z=512
CAM_Y=$(vhh_to_y "$VHH")

# 把俯瞰视角倾角两项写成给定值（热重载；只改这两行，其余配置原样不动）。
set_tilt() { # pitch yaw
    local pitch="$1" yaw="$2"
    if [ ! -f "$CFG" ]; then
        echo "【配置缺失】$CFG（客户端起来之后才会有，重跑一次）" >&2
        return 1
    fi
    cp "$CFG" "$CFG.bak"
    # NeoForge 的 toml 按段写、键名是叶子名，必须用会分段定位的脚本改（直接 sed 平铺键会写进别的段）
    echo "  写 $CFG：overviewTiltPitch=$pitch overviewTiltYaw=$yaw"
    python3 "$HERE/set-tilt-config.py" "$CFG" "$pitch" "$yaw" "$OUT/tilt-readings.txt"
}

fx_enter_world "$WORLD" "$SEED"

echo "== 相机到棋盘中心 (512,$CAM_Y,512) yaw180 pitch90 vhh=$VHH =="
tp "$CAM_X" "$CAM_Y" "$CAM_Z" 180 90
sleep 12
dump_diag "  机位" | tee -a "$OUT/tilt-readings.txt"
cli "/worldbox view pixel"
sleep 1
grep -a "像素档位" "$LOG" | tail -1 | tee -a "$OUT/tilt-readings.txt"
wait_server_idle || exit 1

fx_ui_hide

echo "== 默认配置（应为 15 / -10） =="
grep -a "overviewTilt" "$CFG" | tee -a "$OUT/tilt-readings.txt"

echo "== 拍默认倾角（pitch 15 / yaw -10） =="
shot_valid overview-tilt-default.png

echo "== 热重载：倾角 0 / 0 =="
set_tilt 0.0 0.0 || exit 1

# 等热重载生效：NeoForge 的配置文件监视是轮询的（约 30 秒一次），这里最多等 120 秒，
# 判据是相机 trap 日志里出现 pitch 75.0→90.0（倾角从 15 回到 0）。
reload_ok=0
for i in $(seq 1 40); do
    if grep -aq "pitch 75.0→90.0" "$LOG"; then
        echo "  热重载生效（第 ${i} 次探测，约 $((i * 3)) 秒）" | tee -a "$OUT/tilt-readings.txt"
        reload_ok=1
        break
    fi
    sleep 3
done
if [ "$reload_ok" != 1 ]; then
    echo "  【警告】120 秒内没等到热重载生效（trap 日志里没有 pitch 75.0→90.0）" | tee -a "$OUT/tilt-readings.txt"
fi
grep -a "trap 俯瞰段" "$LOG" | tail -2 | tee -a "$OUT/tilt-readings.txt"
dump_diag "  热重载后" | tee -a "$OUT/tilt-readings.txt"

echo "== 拍倾角 0 =="
shot_valid overview-tilt-zero.png

fx_ui_show
echo "== 场景结束，产物 =="
ls -l "$OUT"
