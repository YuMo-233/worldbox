#!/usr/bin/env bash
# worldbox 专属场景：地形群系俯瞰组（Item 446，规格 Item 446 地形/群系重做）。
# 证明沙盘地形是多群系贴片（平原/森林/沙漠）+ 水体：俯瞰应看到至少三种群系色块与水，
# 而不是一片单色平面，也不该是天空/虚空帧。
#
# 判据在 terrain-biomes-gate.sh（png_stats：唯一颜色数 / 非黑比例 + 帧互异数）。
# 本脚本只负责：建世界、进沙盘、冻结时间天气、按固定机位拍俯瞰图。相机一次都不动地拍完一组。
#
# 用法：ci/visual/scenario/worldbox/terrain-biomes.sh [语言标记 en_us|zh_cn | 输出目录]
#   visual.yml 把 lang 当第一个场景参数传进来，$1 不能直接当输出目录——
#   否则图落到 <仓库>/zh_cn/ 下，门禁按 $VB_SHOT_DIR 找图必缺图（three-cities.sh 2026-09 实踩）。
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
OUT_ARG=""
case "${1:-}" in
    "") [ -n "${LANG_CODE:-}" ] || LANG_CODE="$(vb_lang_code)" ;;
    en_us|zh_cn) LANG_CODE="$1" ;;
    *) OUT_ARG="$1"; [ -n "${LANG_CODE:-}" ] || LANG_CODE="$(vb_lang_code)" ;;
esac
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# 复用 three-cities.sh 的 helper（srv/tp/shot_valid/wait_plates_stable/进沙盘…），
# VB_SCENE_LIB_ONLY=1 让它只定义函数、不跑自己的主流程。
export VB_SCENE_LIB_ONLY=1
# shellcheck source=three-cities.sh
. "$HERE/three-cities.sh"

OUT="${OUT_ARG:-${VB_SHOT_DIR:-docs/debug_shots/terrain-biomes}}"
mkdir -p "$OUT"

echo "== 建世界（种子 $SEED，创造） =="
VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
    "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}"
echo
sleep 3

echo "== 进沙盘维度 =="
srv '/execute as @a run worldbox enter'
sleep 5
wait_in_sandbox || true
check_in_sandbox

echo "== 冻结世界（hud/panel 全关，俯瞰图之间不再动） =="
srv '/gamemode spectator Dev'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'
srv '/worldbox ui hud off'
srv '/worldbox ui panel off'
sleep 2

# 俯瞰机位：y=170 俯视 pitch=75。九个机位覆盖 ±256 窗口，尽量把群系贴片与水体拍全。
shoot_overhead() { # name x z
    # 位置参数统一用 $1/$2/$3：本脚本只有 set -u 没有 -e，函数里引用不存在的
    # $name 会直接 unbound variable 崩掉（run 50586690359 实测），别引入未定义变量。
    echo "== $1：俯瞰 ($1 在 x=$2 z=$3，y=170 pitch=75) =="
    tp "$2" 170 "$3" 0 75
    sleep 10
    wait_plates_stable 60 || true
    # 落盘名必须带 .png：vb_shot 按传入名原样写，门禁按 ${name}.png 找图
    #   （run 50587640850 实锤：不带后缀九张全「缺图」RED）。three-cities.sh 同款惯例。
    shot_valid "$1.png"
    sleep 2
}

shoot_overhead biome-center 0 0
shoot_overhead biome-ne 150 150
shoot_overhead biome-nw -150 150
shoot_overhead biome-se 150 -150
shoot_overhead biome-sw -150 -150
shoot_overhead biome-n 0 200
shoot_overhead biome-s 0 -200
shoot_overhead biome-e 200 0
shoot_overhead biome-w -200 0

# 收尾：浮层开回去，客户端留给通用层停
srv '/worldbox ui hud on'
srv '/worldbox ui panel on'
echo "== 地形群系俯瞰组拍完了，图在 $OUT ="
