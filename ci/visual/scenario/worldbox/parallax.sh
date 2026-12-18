#!/usr/bin/env bash
# worldbox 场景：Item 384 Phase A 俯瞰高度视差（同一机位拍关 / 开两张图）。
#
# 机位：棋盘中心 (512,512)，yaw 180 / pitch 90，vhh=320（MID 档、整盘锁定画布 1024）。
# 地形：在屏幕四个已知位置各捏一个「深水盆 + 圆形平台」：
#   M8  左侧 (112,512)   顶 73 -> 顶点 y=74，Δh=8，屏幕半径 300px
#   M16 右侧 (912,512)   顶 81 -> 顶点 y=82，Δh=16，屏幕半径 300px
#   M24 右下 (845,733)   顶 89 -> 顶点 y=90，Δh=24，屏幕半径 300px
#   C0  中心 (512,512)   顶 89 -> Δh=24，屏幕半径 0
# 水盆底统一 57（水面下，深水色），平台半径 8 格、水盆半径 26 格（中心 20 格）。
#
# 产物：parallax-off.png / parallax-on.png / fx-readings.txt
# 用法：ci/visual/scenario/worldbox/parallax.sh [输出目录]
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
OUT="${OUT_ARG:-${VB_SHOT_DIR:-docs/debug_shots/parallax}}"
mkdir -p "$OUT"
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-parallax}"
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

# 1) 先把四个盆心压到 40，再抬到统一盆底 57（r=1 圆片同步落定）。
echo "== 设四个盆心到统一底面 57 =="
while read -r wx wz br; do
    [ -n "$wx" ] || continue
    sculpt_lower "$wx" "$wz" 1 32 || exit 1
    sleep 0.5
    sculpt_lower "$wx" "$wz" 1 32 || exit 1
    sleep 0.5
    sculpt_raise "$wx" "$wz" 1 17 || exit 1
    sleep 0.5
done <<'EOF'
112 512 26
912 512 26
845 733 26
512 512 20
EOF

# 2) flatten 四个水盆到 57（等队列排空，后面的 raise 才能读到 57）。
seq_base=$(sculpt_seq)
echo "== flatten 水盆（seq_base=${seq_base:-0}） =="
while read -r wx wz br; do
    [ -n "$wx" ] || continue
    sculpt_flatten "$wx" "$wz" "$br" 32 || exit 1
    sleep 0.2
done <<'EOF'
112 512 26
912 512 26
845 733 26
512 512 20
EOF
wait_sculpt_seq "${seq_base:-0}" 300 || exit 1
sleep 4

# 3) 在盆底 57 上抬出四个圆形平台（半径 8 格）。
seq_base=$(sculpt_seq)
echo "== 抬四个平台（seq_base=${seq_base:-0}） =="
while read -r wx wz amount; do
    [ -n "$wx" ] || continue
    sculpt_raise "$wx" "$wz" 8 "$amount" || exit 1
    sleep 0.2
done <<'EOF'
112 512 16
912 512 24
845 733 32
512 512 32
EOF
wait_sculpt_seq "${seq_base:-0}" 300 || exit 1
sleep 8

fx_ui_hide

echo "== 拍视差关 =="
fx_apply off '/worldbox view fx parallax off'
sleep 12
shot_valid parallax-off.png

echo "== 拍视差开（0.00088） =="
fx_apply on '/worldbox view fx parallax 0.00088'
sleep 12
shot_valid parallax-on.png

fx_ui_show
echo "== 场景结束，产物 =="
ls -l "$OUT"
