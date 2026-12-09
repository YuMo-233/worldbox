#!/usr/bin/env bash
# worldbox 专属场景：G330/G331 居民名牌（云端拍图门禁的取证场景）。
#
# 验什么：只有 KING / LEADER 该挂名牌，且名牌上是 ResidentNames 生成的确定性中文名；
# CITIZEN 头顶一个字都不挂。原版 `LivingEntityRenderer.shouldShowName` 会给 64 格内
# 所有活体画名牌，内容退化成类型 id（`entity.worldbox.human_resident` 裸翻译键）——
# 本场景就是抓这件事的两张对照图。
#
# 做法（与 residents.sh 同一套骨架，相机全程只 tp 一次）：
#   1. 进沙盘 → 冻模拟/时间/天气 → 关浮层 → y=120 空中搭 41×24 石台 + 3 格厚灰混凝土背墙；
#   2. 先拍无实体参照帧 names-bg.png（判据靠它与实体帧差分找人）；
#   3. 三条 /summon 召唤三个 CITIZEN，三种族各站 x=798/800/802（yaw 0 面朝相机、
#      NoGravity 钉死、带 residentName），同机位拍 names-citizen.png —— 头顶条带应无文字；
#   4. 清场后同样位置召唤三个 KING（同样带各自的确定性名字），拍 names-king.png ——
#      头顶条带应有白色字，且字宽只能是 2~3 个汉字，不可能是 30 字符的裸键。
#
# 名字与 residentId 一一对应（ResidentNames.name(20261206L, 7, serial) 的实算值）：
#   11001 human  = 粟桂玲
#   11002 zombie = 秦杰
#   11003 skeleton = 华梦晨
#
# 结构读数：/data get entity 的 duty/residentName 原文进 g333-struct.txt（日志 + JSON 双通道），
# 证明「实体身上确实带着这几个中文名」，像素判据再看「屏幕上画出来的东西」。
#
# 用法：ci/visual/scenario/worldbox/residents-names.sh [输出目录]
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
export VB_SCENE_LIB_ONLY=1
# shellcheck source=three-cities.sh
. "$HERE/three-cities.sh"

OUT="${1:-${VB_SHOT_DIR:-docs/debug_shots/residents-names}}"
mkdir -p "$OUT"
STRUCT="${VB_OUT_DIR:-build}/g333-struct.txt"
mkdir -p "$(dirname "$STRUCT")"
: > "$STRUCT"
echo "== G330/G331 居民名牌场景：图写到 $OUT，结构读数写到 $STRUCT =="

CAM_X=799; CAM_Y=121; CAM_Z=807; CAM_YAW=180; CAM_PITCH=10
STAGE_Y=120
WALL_Z=792
HUMAN_X=798; ZOMBIE_X=800; SKELETON_X=802
PARK_X=866; PARK_Y=140; PARK_Z=866

NAME_HUMAN='粟桂玲'
NAME_ZOMBIE='秦杰'
NAME_SKELETON='华梦晨'

# 一条服务端指令 + 从客户端日志抓含 ASCII 标记的回显行（与 residents.sh 同款）。
srv_read() { # <标签> <grep 模式> <指令>
    local label="$1" pat="$2" cmd="$3" log="${VB_RUN_LOG:-build/visual-client.log}" hits=''
    srv "$cmd"
    sleep 2
    if [ -f "$log" ]; then
        hits=$(grep -a -- "$pat" "$log" | tr '\n' '\036' | sed 's/\x1e$//' | sed 's/\x1e/ ‖ /g')
    fi
    printf '%s\t%s\n' "$label" "${hits:-<MISSING>}" >>"$STRUCT"
    echo "  读数 ${label}: ${hits:-<MISSING>}"
}

# 实体 NBT 全量回执：/data get entity 不给路径就是整串 NBT，能同时看到
# residentName（该有中文名）、duty、以及**没有 CustomName**（证明我们没走 setCustomName）。
srv_nbt() { # <标签> <实体选择器>
    local label="$1" sel="$2" reply
    reply=$(vb_server_cmd "/execute in worldbox:sandbox run data get entity $sel")
    printf '%s\t%s\n' "$label" "$reply" >>"$STRUCT"
    echo "  回执 ${label}: $reply"
}

srv_json() { # <标签> <指令>
    local label="$1" cmd="$2" reply
    reply=$(vb_server_cmd "$cmd")
    printf '%s\t%s\n' "$label" "$reply" >>"$STRUCT"
    echo "  回执 ${label}: $reply"
}

build_stage() {
    echo "== 搭台：台面 + 背墙 + 清场 =="
    srv_json 'FILL-FLOOR' "/execute in worldbox:sandbox run fill 780 119 $WALL_Z 820 119 815 stone"
    srv_json 'FILL-WALL' "/execute in worldbox:sandbox run fill 780 $STAGE_Y $WALL_Z 820 132 794 gray_concrete"
    srv_json 'FILL-CLEAR' "/execute in worldbox:sandbox run fill 780 $STAGE_Y 795 820 150 808 air"
    sleep 2
}

# 召唤一个居民：带 tag、钉在台面、无重力、yaw 0 面朝相机，并带上确定性中文名。
summon_one() { # <tag> <种族> <x> <residentId> <duty> <名字>
    srv "/execute in worldbox:sandbox run summon worldbox:$2_resident $3 $STAGE_Y 800 {Tags:[\"$1\"],residentId:$4,cityId:7,duty:\"$5\",raceKey:\"$2\",residentName:\"$6\",NoGravity:1b}"
}

place_one() { # <tag> <种族> <x>
    srv "/execute in worldbox:sandbox run tp @e[type=worldbox:$2_resident,tag=$1] $3 $STAGE_Y 800 0 0"
}

park_all() { # <tag>
    srv "/execute in worldbox:sandbox run tp @e[tag=$1] $PARK_X $PARK_Y $PARK_Z 0 0"
}

kill_all() { # <tag>
    srv "/execute in worldbox:sandbox run kill @e[tag=$1]"
}

# 三个槽位的 x / 种族 / id / 名字（顺序固定：human, zombie, skeleton）
slot_race()   { case "$1" in human) echo human ;; zombie) echo zombie ;; *) echo skeleton ;; esac; }
slot_x()      { case "$1" in human) echo "$HUMAN_X" ;; zombie) echo "$ZOMBIE_X" ;; *) echo "$SKELETON_X" ;; esac; }
slot_id()     { case "$1" in human) echo 11001 ;; zombie) echo 11002 ;; *) echo 11003 ;; esac; }
slot_name()   { case "$1" in human) echo "$NAME_HUMAN" ;; zombie) echo "$NAME_ZOMBIE" ;; *) echo "$NAME_SKELETON" ;; esac; }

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

echo "== 冻模拟 + 冻时间天气 + 关浮层 =="
srv '/worldbox sim speed 0'
srv '/gamemode spectator Dev'
srv '/gamerule doDaylightCycle false'
srv '/gamerule fallDamage false'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run gamerule fallDamage false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'
srv '/worldbox ui labels off'
srv '/worldbox ui hud off'
srv '/worldbox ui panel off'
# 停掉模拟层快照居民绘制，画面里只剩真实体（与 residents.sh 同口径）
cli '/worldbox view residents off'

echo "== 定机位 → 等区块加载 → 搭台 =="
tp "$CAM_X" "$CAM_Y" "$CAM_Z" "$CAM_YAW" "$CAM_PITCH"
printf 'CAMERA-WANT\t%s %s %s %s %s\n' "$CAM_X" "$CAM_Y" "$CAM_Z" "$CAM_YAW" "$CAM_PITCH" >>"$STRUCT"
echo "  等区块流式加载（20 s）"
sleep 20
srv_read 'CAMERA-POS' 'has the following entity data' '/data get entity @a[limit=1] Pos'
build_stage
sleep 5
dump_diag '  机位'

echo "== 无实体参照帧（判据靠它差分找人与名牌） =="
shot_valid 'names-bg.png'

# ---------------------------------------------------------------------------
# 第一组：三个 CITIZEN —— 头顶一个字都不该有
# ---------------------------------------------------------------------------
echo "== 第一组：三个 CITIZEN（带名字，但不该挂名牌） =="
for race in human zombie skeleton; do
    summon_one g333c "$(slot_race "$race")" "$(slot_x "$race")" "$(slot_id "$race")" CITIZEN "$(slot_name "$race")"
done
sleep 2
for race in human zombie skeleton; do
    place_one g333c "$(slot_race "$race")" "$(slot_x "$race")"
done
sleep 6
shot_valid 'names-citizen.png'
for race in human zombie skeleton; do
    srv_nbt "CITIZEN-$race" "@e[type=worldbox:${race}_resident,tag=g333c,limit=1]"
done
kill_all g333c
sleep 2

# ---------------------------------------------------------------------------
# 第二组：三个 KING —— 头顶该有各自的确定性中文名
# ---------------------------------------------------------------------------
echo "== 第二组：三个 KING（同样位置，同样名字，该挂名牌） =="
for race in human zombie skeleton; do
    summon_one g333k "$(slot_race "$race")" "$(slot_x "$race")" "$(slot_id "$race")" KING "$(slot_name "$race")"
done
sleep 2
for race in human zombie skeleton; do
    place_one g333k "$(slot_race "$race")" "$(slot_x "$race")"
done
sleep 6
shot_valid 'names-king.png'
for race in human zombie skeleton; do
    srv_nbt "KING-$race" "@e[type=worldbox:${race}_resident,tag=g333k,limit=1]"
done
srv_read 'KING-LIST' '\[worldbox\] resident entity:' '/execute in worldbox:sandbox run worldbox residents list'
park_all g333k

echo "== 收尾：浮层开回去（客户端留给通用层停） =="
srv '/worldbox ui labels on'
srv '/worldbox ui hud on'
srv '/worldbox ui panel on'
echo "== 居民名牌场景拍完了，图在 $OUT，读数在 $STRUCT =="
