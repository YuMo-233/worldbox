#!/usr/bin/env bash
# worldbox 专属场景：Item 526 居民近景修复（云端拍图取证）。
#
# 修复前：ResidentRenderer 近景自绘 PlayerModel/VillagerModel（静态 pose、FULL_BRIGHT、
#         手算朝向），AI 城居民被画成诡异村民、玩家城贴图方向跑偏，且与真实体渲染器对不上。
# 修复后：近景交由真实体渲染器（原版实体链，1:1 姿势/贴图/光照）绘制；本层只留中/远纸片
#         与档位统计。本场景拍四张：01 玩家城近景（Steve 皮肤方向）、02 AI 城近景（不再出村民）、
#         03 中景、04 远景（纸片档），每张后打印 /worldbox view residents 的档位读数。
#
# 用法：ci/visual/scenario/worldbox/residents-near.sh [输出目录]
set -uo pipefail

. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
export VB_SCENE_LIB_ONLY=1
. "$HERE/three-cities.sh"

OUT="${1:-${VB_SHOT_DIR:-docs/debug_shots/residents-near}}"
mkdir -p "$OUT"
STRUCT="${VB_OUT_DIR:-build}/g526-struct.txt"
mkdir -p "$(dirname "$STRUCT")"
: > "$STRUCT"
echo "== Item 526 居民近景场景：图写到 $OUT，读数写到 $STRUCT =="

read_after() {
    local label="$1" pat="$2" runner="$3" cmd="$4"
    local log="${VB_RUN_LOG:-build/visual-client.log}" before=0 hits=''
    [ -f "$log" ] && before=$(wc -l < "$log" 2>/dev/null || echo 0)
    "$runner" "$cmd"
    sleep 2
    if [ -f "$log" ]; then
        hits=$(tail -n "+$((before + 1))" "$log" 2>/dev/null | grep -a -- "$pat" | head -3)
    fi
    echo "$label|$hits" >> "$STRUCT"
    echo "  读数 $label: ${hits:-<MISSING>}"
}
cli_read() { read_after "$1" "$2" cli "$3"; }
srv_read() { read_after "$1" "$2" srv "$3"; }

cam_xyz() {
    local line
    line=$(diag_tail | grep -oE '相机 -?[0-9]+/-?[0-9]+/-?[0-9]+' | tail -1 | sed 's#相机 ##' | tr '/' ' ')
    [ -n "$line" ] || return 1
    set -- $line
    echo "$1 $2 $3"
}

echo "== 世界创建 =="
JSON='{"name":"'"$WORLD"'","seed":"'"$SEED"'","gamemode":"creative","worldType":"normal"}'
VB_HTTP_TIMEOUT=300 vb_post /api/game/create "$JSON"
sleep 3
echo "== 进入沙盘 =="
srv '/execute as @a run worldbox enter'
sleep 5
wait_in_sandbox || true
check_in_sandbox
echo "== 冻结世界 =="
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run gamerule fallDamage false'
srv '/execute in worldbox:sandbox run gamerule randomTickSpeed 0'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'
srv '/gamemode spectator Dev'
srv '/worldbox sim speed 0'
sleep 2
echo "== 三国开局 -> 第 60 天（城 1=玩家城，2/3=AI 城） =="
srv "/worldbox setup three $SEED"
sleep 3
srv '/worldbox sim tick 40'
sleep 3
cli '/worldbox view residents on'
sleep 2

echo "== 画面 01：玩家城近景（Steve 皮肤方向） =="
srv '/worldbox travel city 1'
sleep 3
CAM=$(cam_xyz) || CAM="500 70 500"
set -- $CAM
CX=$1; CY=$2; CZ=$3
srv "/execute as @a at @s run tp @s $CX $CY $CZ 180 8"
sleep 4
cli_read "档位-近景-玩家城" '居民 活跃' '/worldbox view residents'
shot_valid 01-near-player-city.png

echo "== 画面 02：AI 城近景（不再出诡异村民） =="
srv '/worldbox travel city 2'
sleep 3
CAM=$(cam_xyz) || CAM="500 70 500"
set -- $CAM
CX=$1; CY=$2; CZ=$3
srv "/execute as @a at @s run tp @s $CX $CY $CZ 180 8"
sleep 4
cli_read "档位-近景-AI城" '居民 活跃' '/worldbox view residents'
shot_valid 02-near-ai-city.png

echo "== 画面 03：中景（纸片档） =="
srv '/worldbox travel city 1'
sleep 3
CAM=$(cam_xyz) || CAM="500 70 500"
set -- $CAM
CX=$1; CY=$2; CZ=$3
MX=$((CX + 100)); MY=$((CY + 10)); MZ=$((CZ + 100))
tp "$MX" "$MY" "$MZ" 135 10
sleep 4
cli_read "档位-中景" '居民 活跃' '/worldbox view residents'
shot_valid 03-mid.png

echo "== 画面 04：远景（纸片档） =="
FX=$((CX + 250)); FY=$((CY + 20)); FZ=$((CZ + 250))
tp "$FX" "$FY" "$FZ" 135 10
sleep 4
cli_read "档位-远景" '居民 活跃' '/worldbox view residents'
shot_valid 04-far.png

echo "== 名册 =="
srv_read "名册" '实体' '/worldbox residents count'
dump_diag '  收尾'
echo "== Item 526 场景完成 =="
