#!/usr/bin/env bash
# worldbox 场景：Item 426 世界域边缘瀑布的粒子层（海洋边缘翻腾白沫 / 落点水花 / 水雾 / 丝状水束）。
#
# 粒子挂在水幕上：白沫贴着肩口（海面翻过边缘的翻腾段）、水花与雾气在落点线、水束贴着幕面下坠。
# 主相机沿用 Item 426 打回后验证过的亮段机位：世界域北边外侧、y=16、抬头 43.2°，画面只留
# 幕的亮段 y17..66（幕底暗带 y2..6 与粒子暗竖条 y6..15 在取景之外），六帧非黑 ≥0.99：
# 双关基线 -> 只水幕（粒子关）-> 水幕+粒子 -> flow-a/flow-b（间隔 4s 看粒子在动）。
# 另加两张**全景英雄机位**（Item 426 立体瀑布验收）：相机拉远到 z=-594、抬头 10.6°，
# 把肩口白沫 -> 三层幕面 -> 落点水花/雾气整条瀑布收进取景，各拍一张「只水幕 / 双开」，
# 门禁拿这两帧的差分直接证明落点水花与雾气真的可见。拍完回主相机位补双关收尾帧。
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

# ---- 清掉建城选点态（Item 426 打回）：选点预览框会糊住近景中央，必须让近景只留瀑布本体。
# 走 setup diplo：它把会话设为 THREE 模式并推一份 off 网格，选点框随之消失，但不铺任何方块，
# 近景里不会透出城体（setup three 会建三座城，可能透过半透明幕面进入近景）。
echo "== 清选点态（setup diplo，seed $SEED，不铺方块） =="
srv "/worldbox setup diplo $SEED"   # 双引号：单引号会把 $SEED 变成字面量，setup diplo 报「应为长整型」没执行，选点框就留在画面上
sleep 8
wait_server_idle || true

# ---- 主相机位（亮段机位）：世界域北边外侧、抬高到 y=16、正对北边垂面 ----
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

echo "== 拍 双关 / 只水幕 / 水幕+粒子 / flow-a / flow-b ="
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

# ---- 全景英雄机位（Item 426 验收）：整条瀑布从肩口白沫到落点水花/雾气 ----
# 相机 (512,34,-594) 在世界域北边外侧更远处（距幕面 70 格）、朝 +z（yaw0）、抬头 10.6°：
# 画面约覆盖幕面 y0..68，肩口（y66）、幕面、落点线（y2）与外扩的扇开层都在取景内；
# 落点区背景是盘外暗虚空，雾气/水花粒子本身是亮色，门禁用「双开 vs 只水幕」差分证明其可见。
HERO_X=512
HERO_Y=34
HERO_Z=-594
echo "== 全景英雄机位 ($HERO_X,$HERO_Y,$HERO_Z) yaw0 pitch-10.6 ="
tp "$HERO_X" "$HERO_Y" "$HERO_Z" 0 -10.6
sleep 10
dump_diag '  英雄机位'
fx_apply p-hero-curtain '/worldbox view fx water waterfall on' '/worldbox view fx water waterfall-particles off'
sleep 12
# 英雄帧背景含盘外虚空，非黑天然低于 0.99：只拍不校验，比例记进日志，阈值由门禁实测后定。
shot p-hero-curtain.png
echo "  p-hero-curtain 非黑比例：$(frame_nonblack "$OUT/p-hero-curtain.png")"
fx_apply p-hero '/worldbox view fx water waterfall on' '/worldbox view fx water waterfall-particles on'
sleep 12
shot p-hero.png
echo "  p-hero 非黑比例：$(frame_nonblack "$OUT/p-hero.png")"
grep -a '瀑布粒子' "$LOG" | tail -1 | tee -a "$OUT/fx-readings.txt"

# ---- 回主相机位补双关收尾帧（与 p-off 同机位逐像素对照）----
tp "$NEAR_X" "$NEAR_Y" "$NEAR_Z" 0 -43.2
sleep 10
fx_apply p-off-end '/worldbox view fx water waterfall off' '/worldbox view fx water waterfall-particles off'
sleep 12
shot_valid p-off-end.png

fx_ui_show
echo "== 场景结束，产物 ="
ls -l "$OUT"
