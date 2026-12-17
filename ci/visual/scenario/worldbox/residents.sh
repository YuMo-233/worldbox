#!/usr/bin/env bash
# worldbox 专属场景：G211-3 居民真实体外观（云端拍图门禁的取证场景）。
#
# 验什么：`worldbox:human_resident / zombie_resident / skeleton_resident` 是**真实体**
# （extends PathfinderMob、走 `ResidentMobRenderer`），召唤出来后外观应当就是原版
# 玩家 / 僵尸 / 骷髅的模型与贴图（G211-3「外观沿用原版模型」）。
#
# 做法（和 terrain-occlusion.sh 同一套骨架，相机全程只 tp 一次）：
#   1. 进沙盘 → 冻模拟/时间/天气 → 关浮层 → 在 y=120 的空中搭一块 41×24 的石台 +
#      3 格厚的灰混凝土背墙（纯灰背墙 = 静态背景，判据用「同机位无实体帧」差分）；
#   2. 先拍无实体参照帧（背景/光照/阴影全都在，唯一变量就是「有没有实体」）；
#   3. 三条原版 /summon 召唤，三种族各站 x=798/800/802（间隔 2 格、yaw 0 面朝相机、
#      NoGravity 钉死，血量装备一律不碰），先拍「三者同框」，再逐一拍单人特写
#      （其余两个 tp 到画面外的空中，避免互相遮挡）；
#   4. 全程同一机位：799 121 807 yaw180 pitch10（离人约 7 格、俯 10°，哥们儿都看得清）。
#   5. 同一套图再拍一遍「关像素风」（/worldbox debug pixel off）——像素风合成 pass 在云端
#      llvmpipe 下写坏深度（G258 已记），实体走的是合成之前的老路径，这一组是
#      「模型本体到底画没画出来」的诊断对照，不是第二个交付口径。
#
# 结构读数：`/worldbox residents list` 会把每个真实体打成
#   `[worldbox] resident entity: #11001 human 城7 CITIZEN @798.0,120.0,800.0`
# 进客户端日志（WorldBoxCommands.residentsList 里 LOGGER.info）；mc.runCommand 只回
# ok/result、拿不到指令文本输出，所以读数从日志抓，原始行原样写进 g211-struct.txt。
# 另外 `/data get entity` 的 NBT 原文也抓一份（双保险，两条路互相印证）。
#
# 用法：ci/visual/scenario/worldbox/residents.sh [输出目录]
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# 复用 three-cities.sh 的 helper（srv/cli/shot_valid/tp/dump_diag/诊断…），
# VB_SCENE_LIB_ONLY=1 让它只定义函数、不跑自己的主流程。
export VB_SCENE_LIB_ONLY=1
# shellcheck source=three-cities.sh
. "$HERE/three-cities.sh"

OUT="${1:-${VB_SHOT_DIR:-docs/debug_shots/residents}}"
mkdir -p "$OUT"
STRUCT="${VB_OUT_DIR:-build}/g211-struct.txt"
mkdir -p "$(dirname "$STRUCT")"
: > "$STRUCT"
echo "== G211-3 居民外观场景：图写到 $OUT，结构读数写到 $STRUCT =="

# ---------------------------------------------------------------------------
# 场景几何（全部写死，云端每轮一模一样）
# ---------------------------------------------------------------------------
CAM_X=799; CAM_Y=121; CAM_Z=807; CAM_YAW=180; CAM_PITCH=10
STAGE_Y=120                 # 脚底所在的 y（台面顶 = 120）
WALL_Z=792                  # 背墙占 792..794，正面到相机 12 格
HUMAN_X=798; ZOMBIE_X=800; SKELETON_X=802
PARK_X=866; PARK_Y=140; PARK_Z=866   # 画外停机位：横向 60+ 格，正午影子也不会落回画面

# 一条服务端指令 + 从客户端日志抓**所有**含 ASCII 标记的回显行（多行用 ‖ 连起来存一行）。
# 日志里可能是 GBK（本机）或 UTF-8（云端），标记一律只用 ASCII，两种编码都能 grep 到。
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

# 同一条指令，但把 HTTP 回复的 JSON 原样存下来（mc.runCommand 回什么就存什么，
# 供判据看它有没有回指令的 result / 文本；云端不回文本时判据按「通道不可达」记）。
srv_json() { # <标签> <指令>
    local label="$1" cmd="$2" reply
    reply=$(vb_server_cmd "$cmd")
    printf '%s\t%s\n' "$label" "$reply" >>"$STRUCT"
    echo "  回执 ${label}: $reply"
}

# ---------------------------------------------------------------------------
# 搭台：石台 + 灰混凝土背墙（都在 y=120 的空中，不挖山、不改地形，全天空光照）
#   台面 41×24 顶面 y=120；背墙 41 宽 × 13 高（120..132）× 3 厚，正面 z=795
#   为什么 41 宽：相机 fov≈70（纵向），12 格外画面半宽 ≈ 12*tan(51°) ≈ 15 格
#   为什么灰混凝土：不是背景色，和三种族贴图任一通道都差 ≥54（详见报告阈值表）
# ---------------------------------------------------------------------------
build_stage() {
    echo "== 搭台：台面 + 背墙 + 清场 =="
    # /fill 只认「已加载的区块」：玩家还在沙盘出生点时这里会回 "That position is not loaded"
    # 而一块都不放（run 48091632789 就是这么翻的车）。所以本函数必须在相机 tp 之后调，
    # 三条回执都原样记进读数（FILL-*），判据 S0 用 client.log 里有没有 "not loaded" 复核。
    srv_json 'FILL-FLOOR' "/execute in worldbox:sandbox run fill 780 119 $WALL_Z 820 119 815 stone"
    srv_json 'FILL-WALL' "/execute in worldbox:sandbox run fill 780 $STAGE_Y $WALL_Z 820 132 794 gray_concrete"
    # 相机与背墙之间整片清成空气：沙盘这一带本来就有地形（海平面 66 上下起伏），
    # 万一某处土坎比台面高，会挡在墙前面把实体糊住。清到 150 顶
    # （41×31×14 = 17794 块，仍在上限 32768 内），清完画面里没有会动的元素。
    srv_json 'FILL-CLEAR' "/execute in worldbox:sandbox run fill 780 $STAGE_Y 795 820 150 808 air"
    sleep 2
}

# ---------------------------------------------------------------------------
# 召唤 + 钉位（三种族各一条原版 /summon，血量/装备一律不动）
# ---------------------------------------------------------------------------
summon_one() { # <种族> <x> <residentId>
    srv "/execute in worldbox:sandbox run summon worldbox:$1_resident $2 $STAGE_Y 800 {Tags:[\"g211\"],residentId:$3,cityId:7,duty:\"CITIZEN\",raceKey:\"$1\",NoGravity:1b}"
}
place_one() { # <种族> <x>
    srv "/execute in worldbox:sandbox run tp @e[type=worldbox:$1_resident,tag=g211] $2 $STAGE_Y 800 0 0"
}
park_one() { # <种族>
    srv "/execute in worldbox:sandbox run tp @e[type=worldbox:$1_resident,tag=g211] $PARK_X $PARK_Y $PARK_Z 0 0"
}

# 单人特写：其余两个去画外，目标站回自己的 x
shoot_single() { # <种族> <x>
    local race="$1" x="$2" other
    for other in human zombie skeleton; do
        [ "$other" = "$race" ] && continue
        park_one "$other"
    done
    place_one "$race" "$x"
    sleep 4
    shot_valid "g211-$race.png"
}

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
# 关掉 A2 的模拟居民绘制（那是 sim 快照画的纸片/近景模型，和真实体不是一回事），
# 免得把「快照里的人」算进像素团。真实体走原版实体渲染，不受这条影响。
cli '/worldbox view residents off'

echo "== 定机位 → 等区块加载 → 搭台（顺序不能反：/fill 只认已加载区块） =="
# 相机高度 121（< 海平面 66 + 80 → 近景段），离人 7 格、俯 10°，全程只 tp 这一次
tp "$CAM_X" "$CAM_Y" "$CAM_Z" "$CAM_YAW" "$CAM_PITCH"
printf 'CAMERA-WANT\t%s %s %s %s %s\n' "$CAM_X" "$CAM_Y" "$CAM_Z" "$CAM_YAW" "$CAM_PITCH" >>"$STRUCT"
echo "  期望机位（场景写死的参考值，不是测量值）：$CAM_X $CAM_Y $CAM_Z yaw$CAM_YAW pitch$CAM_PITCH"
echo "  等区块流式加载（20 s）"
sleep 20
# 真·相机读数：玩家自己被 tp 后的实体坐标（旁观者相机就挂在玩家身上），
# 走 /data get 而不是「名牌诊断」——诊断行在近景段不刷新（run1 就停在 tp 前的 513/42/513）。
# 选择器必须带 limit=1：裸 @a 在多玩家时回 "Only one entity is allowed"，run2 就是这么失败的。
srv_read 'CAMERA-POS' 'has the following entity data' '/data get entity @a[limit=1] Pos'
build_stage
sleep 5
dump_diag '  机位'

echo "== 参照帧：台上什么都没有（背景/光照/阴影都在） =="
shot_valid 'g211-bg.png'

echo "== 召唤三种族（原版 /summon，间隔 2 格，yaw 0 面朝相机） =="
summon_one human "$HUMAN_X" 11001
summon_one zombie "$ZOMBIE_X" 11002
summon_one skeleton "$SKELETON_X" 11003
sleep 2
for race in human zombie skeleton; do
    case "$race" in
        human) x=$HUMAN_X ;;
        zombie) x=$ZOMBIE_X ;;
        skeleton) x=$SKELETON_X ;;
    esac
    place_one "$race" "$x"
done
sleep 6
echo "== 三者同框 =="
shot_valid 'g211-three.png'

echo "== 单人特写（其余两个去画外，机位不动） =="
shoot_single human "$HUMAN_X"
shoot_single zombie "$ZOMBIE_X"
shoot_single skeleton "$SKELETON_X"

echo "== 结构读数（真实体四字段 + 计数 + 位置） =="
# 把三个人都摆回原位，读数才和同框图对得上
for race in human zombie skeleton; do
    case "$race" in
        human) x=$HUMAN_X ;;
        zombie) x=$ZOMBIE_X ;;
        skeleton) x=$SKELETON_X ;;
    esac
    place_one "$race" "$x"
done
sleep 3
srv_read 'RESIDENTS' '\[worldbox\] resident entity:' '/execute in worldbox:sandbox run worldbox residents list'
srv_read 'LIST-HEAD' '\[worldbox\] residents list:' '/execute in worldbox:sandbox run worldbox residents list'
# 四字段的第二条证据通道：/data get entity 的 NBT 原文（日志里抓不到时由 JSON 回执兜底）
for race in human zombie skeleton; do
    srv_read "DATA-$race" 'has the following entity data' \
        "/execute in worldbox:sandbox run data get entity @e[type=worldbox:${race}_resident,tag=g211,limit=1]"
    srv_json "DATAJ-$race" \
        "/execute in worldbox:sandbox run data get entity @e[type=worldbox:${race}_resident,tag=g211,limit=1] residentId"
    srv_json "DATAJC-$race" \
        "/execute in worldbox:sandbox run data get entity @e[type=worldbox:${race}_resident,tag=g211,limit=1] cityId"
    srv_json "DATAJR-$race" \
        "/execute in worldbox:sandbox run data get entity @e[type=worldbox:${race}_resident,tag=g211,limit=1] raceKey"
    srv_json "DATAJD-$race" \
        "/execute in worldbox:sandbox run data get entity @e[type=worldbox:${race}_resident,tag=g211,limit=1] duty"
done
# 计数：把 @e[tag=g211] 逐个 +1 记进计分板假名玩家，再读出来（/execute if entity 只回 1，不带计数）
srv '/scoreboard objectives remove g211count'
srv '/scoreboard objectives add g211count dummy'
srv '/execute in worldbox:sandbox run execute as @e[tag=g211] run scoreboard players add #g211 g211count 1'
srv_read 'COUNT' '#g211 has' '/scoreboard players get #g211 g211count'

# ---------------------------------------------------------------------------
# 第二组：关像素风（诊断对照）。像素风合成 pass 在 llvmpipe 下写坏深度，
# 这组用来区分「模型没画」和「画了又被合成 pass 盖掉」。
# ---------------------------------------------------------------------------
echo "== 第二组：/worldbox debug pixel off =="
# 先把人都收走，重拍一张无实体参照帧（这组的背景是「真·沙盘透视画面」，不是像素风合成）
for race in human zombie skeleton; do park_one "$race"; done
srv '/worldbox debug pixel off'
sleep 3
shot_valid 'g211-bg-pixoff.png'
shot_single_pixoff() {
    local race="$1" x="$2" other
    for other in human zombie skeleton; do
        [ "$other" = "$race" ] && continue
        park_one "$other"
    done
    place_one "$race" "$x"
    sleep 4
    shot_valid "g211-$race-pixoff.png"
}
for race in human zombie skeleton; do
    case "$race" in
        human) x=$HUMAN_X ;;
        zombie) x=$ZOMBIE_X ;;
        skeleton) x=$SKELETON_X ;;
    esac
    place_one "$race" "$x"
done
sleep 6
shot_valid 'g211-three-pixoff.png'
shot_single_pixoff human "$HUMAN_X"
shot_single_pixoff zombie "$ZOMBIE_X"
shot_single_pixoff skeleton "$SKELETON_X"
srv '/worldbox debug pixel on'

# 收尾：浮层开回去（客户端留给通用层停）
srv '/worldbox ui labels on'
srv '/worldbox ui hud on'
srv '/worldbox ui panel on'
echo "== 居民外观场景拍完了，图在 $OUT，读数在 $STRUCT =="
