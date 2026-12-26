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
# 近景机位之前先把界面文字全关掉：HUD 提示会盖在画面上污染证据图（实测近景帧底角
# 能看到「不可建立：离城 100 格太近」这类红字，属于界面残留，不是世界内容）。
fx_ui_hide
# 盘内浅水盆 (796,632) 半径 26、盆口压到 y=64、水面 y=66。相机吊在**盆心正上方**——
# 早先版本把相机放在 (796,700,74) 拍成全黑帧：那里在盆地外、压在自然地形里；y=84 那版
# 又压在盆地边的树冠里，画面只剩树叶。y=130、俯角 70°：相机在树冠之上（树冠顶约 y=86），
# 射线在距中心约 23 格处落到水面 y=66，正落在半径 26 的盆内——画面就是湖面真水方块加盆沿。
tp 796 130 632 180 70
# tp 内部已发两次并做相机到位核对；这里再等 24s，让区块异步加载（约 50s 一轮）跑过再拍。
sleep 24
# 近景带天空，过不了 shot_valid 的「非黑 ≥ 0.99」门槛，所以只拍不校验；
# 证据图自己保证非黑比例 ≥ 0.9，低于 0.9 就重拍（黑帧多半是机位没入地形/树冠）。
# 比例走场景自带的 frame_nonblack（png_stats.py）：云端 runner 的 python3 没装 PIL，
# 早先版本内联 python3+PIL 直接 ModuleNotFoundError，比值取空、awk 报错、等于白重拍 3 次。
for i in 1 2 3; do
    shot water-near-lake.png
    ratio=$(frame_nonblack "$OUT/water-near-lake.png")
    echo "  water-near-lake 非黑比例 $ratio" | tee -a "$OUT/fx-readings.txt"
    awk "BEGIN{exit !($ratio < 0.9)}" || { echo "  重拍第 $i 次"; sleep 6; continue; }
    break
done
# 盘边边界盆 (0,512) 半径 25、盆口 y=64：棋盘左边界 x=0 就是「盘内浅水 → 盘外海环」的接缝。
# 早先机位 (60,74,512) 俯角 20° 只见水带贴在远天际线，证不出接缝；这次抬高到 y=150、
# 俯角 40° 让射线正好在 x=0 处落到水面 y=66——画面下沿是盘内浅水（边界盆），左外是
# 盘外海环真水方块，两者高度一致、颜色一致：接缝/漏天一眼可见。
tp 40 150 512 90 40
sleep 24
# 这张抬头朝海，画面上沿是盘外海环尽头之外的虚空（那不是坏帧：海环之外本就无方块），
# 所以门槛比湖那张放宽到 0.85——重拍只防「机位没入地形」这类真黑帧。
for i in 1 2 3; do
    shot water-near-sea.png
    ratio=$(frame_nonblack "$OUT/water-near-sea.png")
    echo "  water-near-sea 非黑比例 $ratio" | tee -a "$OUT/fx-readings.txt"
    awk "BEGIN{exit !($ratio < 0.85)}" || { echo "  重拍第 $i 次"; sleep 6; continue; }
    break
done

fx_ui_show
echo "== 场景结束，产物 =="
ls -l "$OUT"
