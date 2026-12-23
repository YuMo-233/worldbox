#!/usr/bin/env bash
# G211 纸片档门禁场景：俯瞰段居民。Item 526 起手搓纸片人形层（ResidentRenderer + sprite.vsh 的
# quad 纸片）已彻底删除：俯瞰段的人只由 FAR 像素点层 PixelDotLayer 画点、近处由真实体渲染器画，
# 本场景保留下来拍俯瞰全景 + 读 /worldbox view residents 的对账行，判据改为「纸片=0 且名册/实体在场」。
#
# 为什么单开一个场景而不并进 residents.sh：
#   residents.sh 的机位是 799 121 807 俯仰 10°（透视近景档），它取证的是实体外观；
#   俯瞰段（progress=1、正交、真方块层隐藏）要读的是另一套档位读数与机位。
#
# 几何（为什么人悬在 y=130）：
#   ① 俯瞰段要求相机离海平面 > 120 格（ViewState），本场景相机 y=190（海平面 66，相对 124）。
#   ② 实体层 ResidentEntityService 每秒按「玩家与实体 3D 距离 > 半径 64+4」回收，
#      人站地面（y≈70）离相机 120 格必被回收（上一轮实测日志 reason=despawn），
#      所以三只实体悬空在 y=130（离相机约 62 格，留 6 格余量）。
#   ③ 正交俯视（pitch 90）下屏幕位置只由 XZ 决定，纸片锚点用实体 y，悬空不影响投影；
#      实体加 Invisible:1b，关帧里连真身都没有，差分只有纸片。
#
# 判据：ci/visual/scenario/worldbox/residents-paper-gate.sh（纸片=0 + 名册/实体在场）
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
export VB_SCENE_LIB_ONLY=1
. "$HERE/three-cities.sh"

OUT="${1:-${VB_SHOT_DIR:-docs/debug_shots/residents-paper}}"
mkdir -p "$OUT"
STRUCT="${VB_OUT_DIR:-build}/g211-struct.txt"
mkdir -p "$(dirname "$STRUCT")"
: > "$STRUCT"

CAM_X=799; CAM_Y=190; CAM_Z=807; CAM_YAW=0; CAM_PITCH=90
STAGE_Y=130              # 实体悬空高度：离相机约 62 格，逃过 68 格回收
TAG=g211paper
HUMAN_X=787; ZOMBIE_X=799; SKELETON_X=811
PAPER_Z=807

# 只读「命令之后新增」的日志行：老日志里同样的 "has the following entity data" 会串行
# （上一轮 POS-* 全读到相机坐标就是这个坑）。
read_after() {  # read_after <label> <pat> <runner> <cmd>
    local label="$1" pat="$2" runner="$3" cmd="$4"
    local log="${VB_RUN_LOG:-build/visual-client.log}" before=0 hits=''
    [ -f "$log" ] && before=$(wc -l < "$log" 2>/dev/null || echo 0)
    "$runner" "$cmd"; sleep 2
    if [ -f "$log" ]; then
        hits=$(tail -n "+$((before + 1))" "$log" 2>/dev/null | grep -a -- "$pat" \
            | tr '\n' '\036' | sed 's/\x1e$//' | sed 's/\x1e/ ‖ /g')
    fi
    printf '%s\t%s\n' "$label" "${hits:-<MISSING>}" >> "$STRUCT"
    echo "  读数 ${label}: ${hits:-<MISSING>}"
}

srv_read() { read_after "$1" "$2" srv "$3"; }
cli_read() { read_after "$1" "$2" cli "$3"; }

srv_json() {  # 读数：把 vb_server_cmd 的 JSON 回执原文写进 STRUCT
    local label="$1" cmd="$2" reply
    reply=$(vb_server_cmd "$cmd")
    printf '%s\t%s\n' "$label" "$reply" >> "$STRUCT"
    echo "  回执 ${label}: $reply"
}

summon_one() {  # 三族各一只，悬空 NoGravity、隐身（画面上只留纸片）
    local race="$1" x="$2" id="$3"
    srv "/execute in worldbox:sandbox run summon worldbox:${race}_resident $x $STAGE_Y $PAPER_Z \
{Tags:[\"$TAG\"],residentId:$id,cityId:7,duty:\"CITIZEN\",raceKey:\"$race\",NoGravity:1b,Invisible:1b}"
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
srv '/gamerule randomTickSpeed 0'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run gamerule fallDamage false'
srv '/execute in worldbox:sandbox run gamerule doMobSpawning false'
srv '/execute in worldbox:sandbox run gamerule randomTickSpeed 0'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'
srv '/worldbox ui labels off'      # 关掉原版头顶名牌，差分只算纸片
srv '/worldbox ui hud off'
srv '/worldbox ui panel off'
cli '/worldbox view residents off' # 纸片关，先拍 off 底图
sleep 2

echo "== 相机拉到俯瞰档 =="
tp "$CAM_X" "$CAM_Y" "$CAM_Z" "$CAM_YAW" "$CAM_PITCH"
sleep 20                            # 等区块加载 + 视角状态机落定（400ms 停留 + 300ms 渐变）
cli '/worldbox view force overview' # 钉死俯瞰段（调试手段，换维度自动失效）
sleep 2
srv_read CAMERA-POS 'has the following entity data' '/data get entity @a[limit=1] Pos'
cli_read VIEW-STATE '视角状态' '/worldbox view info'
cli_read VIEW-PROJ '投影 ORTHO' '/worldbox view info'
cli_read VIEW-CTRL '操控 ' '/worldbox view info'

echo "== 摆三族居民（悬空 + 隐身）=="
summon_one human    "$HUMAN_X"    12001
summon_one zombie   "$ZOMBIE_X"   12002
summon_one skeleton "$SKELETON_X" 12003
sleep 3
srv_read POS-human    'has the following entity data' '/data get entity @e[type=worldbox:human_resident,tag='"$TAG"',limit=1] Pos'
srv_read POS-zombie   'has the following entity data' '/data get entity @e[type=worldbox:zombie_resident,tag='"$TAG"',limit=1] Pos'
srv_read POS-skeleton 'has the following entity data' '/data get entity @e[type=worldbox:skeleton_resident,tag='"$TAG"',limit=1] Pos'

echo "== 纸片 off（底图）=="
shot_valid 'paper-off.png'

echo "== 纸片 on =="
cli '/worldbox view residents on'
sleep 4
cli_read RESSTAT '居民 活跃=' '/worldbox view residents'
shot_valid 'paper-on.png'
sleep 2
shot_valid 'paper-on2.png'   # 阴性对照：什么都没改，再拍一张

echo "== 收尾读数 =="
cli_read VIEW-PROJ2 '投影 ORTHO' '/worldbox view info'
srv_read RESIDENTS 'resident entity' '/worldbox residents list'

echo "== 恢复浮层 =="
srv '/worldbox ui labels on'
srv '/worldbox ui hud on'
srv '/worldbox ui panel on'
echo "== 完成：图片 $OUT，读数 $STRUCT =="
