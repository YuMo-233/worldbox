#!/usr/bin/env bash
# G211 纸片档门禁场景：俯瞰段「同一批人显示成用皮肤渲染的纸片」。
#
# 为什么单开一个场景而不并进 residents.sh：
#   residents.sh 的机位是 799 121 807 俯仰 10°（透视近景档），它取证的是实体外观；
#   俯瞰段（progress=1、正交、真方块层隐藏）的居民是另一条渲染路径
#   —— ResidentRenderer + sprite.vsh，数据 = SimSnapshot 名册 ∪ 相机附近居民实体，
#   俯瞰段把 MinSpritePixels 打开把纸片放大到看得见。机位、要读的状态行、断言全都不一样，
#   混进一个脚本既脆又读不出「到底是哪条路径画出来的」。
#
# 画面：石台面上站三族居民（人 / 僵尸 / 骷髅），相机正上方俯视（yaw 0 pitch 90），
#   纸片 off / on 各一张做差分，on 连拍两张做阴性对照。
#   实体在 159 格外被原版 shouldRenderAtSqrDistance 剔除（人 115.2、僵尸 124.8、骷髅 127.4），
#   所以差分里只有纸片，不含真身。
#
# 判据：ci/visual/scenario/worldbox/residents-paper-gate.sh -> residents_paper_gate.py
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
export VB_SCENE_LIB_ONLY=1
. "$HERE/three-cities.sh"

OUT="${1:-${VB_SHOT_DIR:-docs/debug_shots/residents-paper}}"
mkdir -p "$OUT"
STRUCT="${VB_OUT_DIR:-build}/g211-struct.txt"
mkdir -p "$(dirname "$STRUCT")"
: > "$STRUCT"

# 俯瞰机位：y=280 离海平面约 214 格，viewHalfHeight = 214*tan(38.5°) ≈ 169 >> 120，
# ViewState 一定落在 OVERVIEW 段；pitch 90 被相机锁钉死（进段时那一帧的玩家 yaw）。
CAM_X=799; CAM_Y=280; CAM_Z=807; CAM_YAW=0; CAM_PITCH=90
STAGE_Y=120
FLOOR_X0=776; FLOOR_X1=822; FLOOR_Z0=788; FLOOR_Z1=828
CLEAR_X0=780; CLEAR_X1=818; CLEAR_Z0=794; CLEAR_Z1=830
TAG=g211paper
HUMAN_X=785; ZOMBIE_X=799; SKELETON_X=813
PAPER_Z=807

srv_read() {  # 读数：执行一条 srv 指令，2 秒后 grep 客户端日志写进 STRUCT
    local label="$1" pat="$2" cmd="$3" hits
    srv "$cmd"; sleep 2
    hits=$(grep -a -- "$pat" "${VB_RUN_LOG:-build/visual-client.log}" 2>/dev/null \
        | tr '\n' '\036' | sed 's/\x1e$//' | sed 's/\x1e/ ‖ /g')
    printf '%s\t%s\n' "$label" "${hits:-<MISSING>}" >> "$STRUCT"
    echo "  读数 ${label}: ${hits:-<MISSING>}"
}

srv_json() {  # 读数：把 vb_server_cmd 的 JSON 回执原文写进 STRUCT
    local label="$1" cmd="$2" reply
    reply=$(vb_server_cmd "$cmd")
    printf '%s\t%s\n' "$label" "$reply" >> "$STRUCT"
    echo "  回执 ${label}: $reply"
}

# 台子必须相机 tp 之后再 fill：fill 只认已加载区块，先 fill 会被 chunk 更新冲掉。
build_stage() {
    srv_json FILL-FLOOR "/execute in worldbox:sandbox run fill $FLOOR_X0 $STAGE_Y $FLOOR_Z0 $FLOOR_X1 $STAGE_Y $FLOOR_Z1 stone"
    # 清掉台面上方（含台面上方 20 格的空气，免得远山/树冠挡住纸片）
    for lo in 121 141 161 181; do
        srv_json FILL-CLEAR-$lo "/execute in worldbox:sandbox run fill $CLEAR_X0 $lo $CLEAR_Z0 $CLEAR_X1 $((lo+19)) $CLEAR_Z1 air"
    done
    sleep 4
}

summon_one() {  # 三族各一只，站台面，NoGravity 免得掉下去
    local race="$1" x="$2" id="$3"
    srv "/execute in worldbox:sandbox run summon worldbox:${race}_resident $x $STAGE_Y $PAPER_Z \
{Tags:[\"$TAG\"],residentId:$id,cityId:7,duty:\"CITIZEN\",raceKey:\"$race\",NoGravity:1b}"
    srv "/execute in worldbox:sandbox run tp @e[type=worldbox:${race}_resident,tag=$TAG] $x $STAGE_Y $PAPER_Z 0 0"
    sleep 1
}

echo "== 世界创建 =="
VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
    "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}"
sleep 3
echo "== 进入沙盘 =="
srv '/execute as @a run worldbox enter'
sleep 5
wait_in_sandbox || true
check_in_sandbox

echo "== 冻时间天气（门禁前置）=="
srv '/worldbox sim speed 0'
srv '/gamemode spectator Dev'
srv '/gamerule doDaylightCycle false'
srv '/gamerule fallDamage false'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run gamerule fallDamage false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/worldbox weather clear'
srv '/worldbox ui labels off'      # 关掉原版头顶名牌，差分只算纸片
srv '/worldbox ui hud off'
srv '/worldbox ui panel off'
cli '/worldbox view residents off' # 纸片关，先拍 off 底图
sleep 2

echo "== 相机拉到俯瞰档 =="
tp "$CAM_X" "$CAM_Y" "$CAM_Z" "$CAM_YAW" "$CAM_PITCH"
sleep 20
srv_read CAMERA-POS 'has the following entity data' '/data get entity @a[limit=1] Pos'
build_stage
sleep 6
srv_read VIEW-STATE '视角状态' '/worldbox view'
srv_read VIEW-PROJ '投影 ORTHO' '/worldbox view'
srv_read VIEW-CTRL '操控 ' '/worldbox view'

echo "== 摆三族居民 =="
summon_one human    "$HUMAN_X"    12001
summon_one zombie   "$ZOMBIE_X"   12002
summon_one skeleton "$SKELETON_X" 12003
sleep 6
srv_read POS-human    'has the following entity data' '/data get entity @e[type=worldbox:human_resident,tag='"$TAG"',limit=1] Pos'
srv_read POS-zombie   'has the following entity data' '/data get entity @e[type=worldbox:zombie_resident,tag='"$TAG"',limit=1] Pos'
srv_read POS-skeleton 'has the following entity data' '/data get entity @e[type=worldbox:skeleton_resident,tag='"$TAG"',limit=1] Pos'

echo "== 纸片 off（底图）=="
shot_valid 'paper-off.png'

echo "== 纸片 on =="
cli '/worldbox view residents on'
sleep 4
srv_read RESSTAT '居民 活跃=' '/worldbox view residents'
shot_valid 'paper-on.png'
sleep 2
shot_valid 'paper-on2.png'   # 阴性对照：什么都没改，再拍一张

echo "== 收尾读数 =="
srv_read VIEW-PROJ2 '投影 ORTHO' '/worldbox view'
srv_read RESIDENTS 'resident entity' '/worldbox residents list'

echo "== 恢复浮层 =="
srv '/worldbox ui labels on'
srv '/worldbox ui hud on'
srv '/worldbox ui panel on'
echo "== 完成：图片 $OUT，读数 $STRUCT =="
