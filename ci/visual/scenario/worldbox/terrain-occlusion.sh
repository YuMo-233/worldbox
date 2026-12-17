#!/usr/bin/env bash
# worldbox 专属场景：地形遮挡组（Item 143，规格 specs/cloud-scene-occlusion.md）。
# 证明「名牌永远画最上层」：地形把牌背后那一片挡住了，牌还是整块在。
#
# 做法（主控点头）：同一机位先拍无遮挡参照，再用 /fill 造一道石山脊拍遮挡组，
# 最后把山脊填回 air。**相机一次都不动**，牌的宽高才可与参照比（≤10%），
# 自检差异也真来自遮挡物本身，不是换了机位。
#
# 每个机位四张（与规格一致）：
#   <name>-occluded-on.png   山脊在、名牌开  —— 交付图：地形挡住但牌完整
#   <name>-occluded-off.png  山脊在、名牌关  —— 自检 B 图
#   <name>-clean-on.png      无山脊、名牌开  —— 参照 A 图（同机位）
#   <name>-clean-off.png     无山脊、名牌关  —— 自检 A 图
# hud/panel 全程关；时间天气冻结在沙盘维度；四张之间不动相机、不动时间。
# 机位起点用 three-cities 的 09 贴地低机位（700 88 620 yaw56 pitch8，朝银杉堡4 @480,768）。
#
# 用法：ci/visual/scenario/worldbox/terrain-occlusion.sh [输出目录]
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# 复用 three-cities.sh 的 helper（srv/tp/shot_valid/wait_plates_stable/诊断…），
# VB_SCENE_LIB_ONLY=1 让它只定义函数、不跑自己的主流程。
export VB_SCENE_LIB_ONLY=1
# shellcheck source=three-cities.sh
. "$HERE/three-cities.sh"

OUT="${1:-${VB_SHOT_DIR:-docs/debug_shots/terrain-occlusion}}"
mkdir -p "$OUT"

# ---------------------------------------------------------------------------
# 山脊：25×25×25 = 15625 块，一次 /fill 放得下（上限 32768）。
# 山脊只活在两次拍摄之间，拍完就填回 air，不污染后续机位。
# ---------------------------------------------------------------------------
RIDGE_HALF=12
RIDGE_DEPTH=24
ridge_fill() { # cx cz top material
    local cx="$1" cz="$2" top="$3" mat="$4"
    srv "/execute in worldbox:sandbox run fill $((cx - RIDGE_HALF)) $((top - RIDGE_DEPTH)) $((cz - RIDGE_HALF)) $((cx + RIDGE_HALF)) $top $((cz + RIDGE_HALF)) $mat"
}
ridge_build() { ridge_fill "$1" "$2" "$3" stone; }
ridge_clear() { ridge_fill "$1" "$2" "$3" air; }

# ---------------------------------------------------------------------------
# 一个机位 = 四张图。name 后依次是 相机五元组、山脊中心 cx cz、山脊顶 y。
# ---------------------------------------------------------------------------
shoot_variant() {
    local name="$1" cam_x="$2" cam_y="$3" cam_z="$4" yaw="$5" pitch="$6" cx="$7" cz="$8" top="$9"
    echo "== $name：机位 $cam_x $cam_y $cam_z yaw$yaw pitch$pitch，山脊 ($cx,$cz) 顶 y=$top =="
    tp "$cam_x" "$cam_y" "$cam_z" "$yaw" "$pitch"
    sleep 12
    wait_plates_stable 180 || true
    dump_diag '  参照前'

    # —— 参照组（无山脊）——
    shot_valid "${name}-clean-on.png"
    srv '/worldbox ui labels off'
    sleep 2
    shot_valid "${name}-clean-off.png"
    srv '/worldbox ui labels on'
    sleep 2

    # —— 遮挡组（山脊在，相机不动）——
    ridge_build "$cx" "$cz" "$top"
    sleep 5
    wait_plates_stable 60 || true
    shot_valid "${name}-occluded-on.png"
    srv '/worldbox ui labels off'
    sleep 2
    shot_valid "${name}-occluded-off.png"
    srv '/worldbox ui labels on'
    sleep 2

    # 收尾：山脊填回 air，别给下一个机位留地形
    ridge_clear "$cx" "$cz" "$top"
    sleep 3
    echo
}

# ---------------------------------------------------------------------------
# 主流程：建世界 → 进沙盘 → 冻结 → 铺三城 → 关浮层 → 逐机位拍
# ---------------------------------------------------------------------------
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

echo "== 冻结世界 + 关浮层（hud/panel 全关，四张图之间不再动） =="
srv '/gamemode spectator Dev'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'

echo "== 铺场景：三城 -> 第 60 天 =="
srv "/worldbox setup three $SEED"
sleep 3
srv '/worldbox sim attack 1 2'
srv '/worldbox sim tick 40'
sleep 5
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'
srv '/worldbox ui labels on'
srv '/worldbox ui hud off'
srv '/worldbox ui panel off'
sleep 2

# 机位 A：09 贴地低机位原样（700 88 620 yaw56 pitch8）。
# 山脊放在视线 40 格处（667,642）：顶 y=84 时按几何估算山脊线切在牌面下半部。
shoot_variant a-ridge-mid 700 88 620 56 8 667 642 84
# 机位 A 加一档更高的山脊：顶 y=86，牌背后整片都是山脊（遮挡更狠的对照）。
shoot_variant a-ridge-high 700 88 620 56 8 667 642 86
# 机位 B：同城、更近一点（640 84 660），山脊在 30 格处（615,677），顶 y=82。
shoot_variant b-ridge 640 84 660 56 8 615 677 82

# 收尾：浮层开回去，客户端留给通用层停
srv '/worldbox ui hud on'
srv '/worldbox ui panel on'
echo "== 地形遮挡组拍完了，图在 $OUT =="
