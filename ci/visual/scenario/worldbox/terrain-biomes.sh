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
# 先结束选点阶段（setup go → RUNNING）：选点中 SetupClientState.selecting() 为 true，
# PlacementOverlay 会铺满合法/非法网格并常驻底部提示条，污染俯瞰图（run 50959711336 实锤）。
# go 会把 sim speed 置 1，所以必须写在下面那条 sim speed 0 之前。
srv '/worldbox setup go'
sleep 3
srv '/worldbox sim speed 0'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'
# HUD/面板必须用 execute as Dev 关：控制台源只改到空玩家那份设置，Dev 自己的 HUD 不生效，
# 旧图（run 50649837485）九张全带 HUD/面板，门禁照样 GREEN 但证据不能用（2026-12-22 复查实锤）。
srv '/execute as Dev run worldbox ui hud off'
srv '/execute as Dev run worldbox ui panel off'
srv '/execute as Dev run worldbox ui labels off'
srv '/execute as Dev run worldbox ui territory off'
srv '/execute as Dev run worldbox ui armies off'
sleep 12

# 俯瞰机位：y=380 正俯 pitch=89（进 ORTHO 正交俯瞰档，和 three-cities 的 ORTHO 同款：
# 俯仰 ≥78° 才进 ORTHO、投影权重才到 1）。旧机位 y=170 pitch=75 还在透视过渡带，
# 斜视角下体素柱侧壁之间露出 1px 黑缝，九张 nonblack 只有 0.988~0.991（run 50959711336）。
# 棋盘中心是 (512,512)（SandboxParams：棋盘占 [0,1024)，中心 size/2），以它为原点取九点。
BOARD_C=512
shoot_overhead() { # name x z
    # 位置参数统一用 $1/$2/$3：本脚本只有 set -u 没有 -e，函数里引用不存在的
    # $name 会直接 unbound variable 崩掉（run 50586690359 实测），别引入未定义变量。
    echo "== $1：俯瞰 ($1 在 x=$2 z=$3，y=380 pitch=89) =="
    tp "$2" 380 "$3" 0 89
    sleep 12
    # 落盘名必须带 .png：vb_shot 按传入名原样写，门禁按 ${name}.png 找图
    #   （run 50587640850 实锤：不带后缀九张全「缺图」RED）。three-cities.sh 同款惯例。
    shot_valid "$1.png"
    sleep 2
}

shoot_overhead biome-center ${BOARD_C} ${BOARD_C}
shoot_overhead biome-ne $((BOARD_C + 150)) $((BOARD_C + 150))
shoot_overhead biome-nw $((BOARD_C - 150)) $((BOARD_C + 150))
shoot_overhead biome-se $((BOARD_C + 150)) $((BOARD_C - 150))
shoot_overhead biome-sw $((BOARD_C - 150)) $((BOARD_C - 150))
shoot_overhead biome-n ${BOARD_C} $((BOARD_C + 200))
shoot_overhead biome-s ${BOARD_C} $((BOARD_C - 200))
shoot_overhead biome-e $((BOARD_C + 200)) ${BOARD_C}
shoot_overhead biome-w $((BOARD_C - 200)) ${BOARD_C}

# 收尾：浮层开回去（同样 execute as Dev），客户端留给通用层停
srv '/execute as Dev run worldbox ui hud on'
srv '/execute as Dev run worldbox ui panel on'
srv '/execute as Dev run worldbox ui labels on'
srv '/execute as Dev run worldbox ui territory on'
srv '/execute as Dev run worldbox ui armies on'
echo "== 地形群系俯瞰组拍完了，图在 $OUT ="
