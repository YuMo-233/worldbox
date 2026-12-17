#!/usr/bin/env bash
# Item 294 场景：正交段贴地光圈 / 居民固定尺寸 / 近景远处还有人。
#
# 两个机位一次跑完（一轮云端 7 分钟，能省就省）：
#   A 正交俯瞰 (512,190,512) pitch 90 —— 读「人在屏幕上的像素尺寸」「房子像素」「贴地光圈」。
#     三座城在 (480,768)/(1000,24)/(24,24)，正交视野只有 ±100 格，都框不进来，所以人的尺寸
#     靠机位下方摆三只悬空隐身实体来量（见 A 段）。
#   C 全盘俯瞰 (512,620,395) pitch 90 —— 正交半高 ≈390 格（中远档：世界锁死画布 + 精灵照画），
#     视野 z∈[≈0,≈790]、x∈[≈-180,≈1200]，三座城全在画面里：读「居民点成批（纸片≥20）」
#     「跨多座城」与像素差分里彼此分开的簇数。
#   B 近景 (512,110,812) yaw 180（面 -Z）pitch 40 —— 前方 54 格就是城1「银杉堡4」(480,768)，
#     它的名册居民离相机约 43–67 格：正好落在旧 6px 阈值（约 26 格）之外、2px 阈值内，
#     读「近景远处还有人」。纸片在低俯角下是贴地四边形，像素差分会混进云/水面，故用渲染器
#     逐人档位计数（DIST-B）证明，而不是差分连通域。
#
# 判据：ci/visual/scenario/worldbox/item294-gate.sh -> item294_gate.py
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
export VB_SCENE_LIB_ONLY=1
. "$HERE/three-cities.sh"

# visual.yml 把 lang 当 $1 传进来：它不能当输出目录（否则图落到 <repo>/zh_cn/，判据按
# VB_SHOT_DIR 找不到图）。照 three-cities.sh 的约定分开处理。
case "${1:-}" in
    "") ;;
    en_us|zh_cn) LANG_CODE="$1" ;;
    *) OUT_ARG="$1" ;;
esac
OUT="${OUT_ARG:-${VB_SHOT_DIR:-docs/debug_shots/item294}}"
mkdir -p "$OUT"
STRUCT="${VB_OUT_DIR:-build}/item294-struct.txt"
mkdir -p "$(dirname "$STRUCT")"
: > "$STRUCT"

# 正交机位压在地图中点 (512,512)：视野 ±100 格内没有城（三城都在 256 格外），
# 人的像素尺寸靠下方三只悬空隐身实体（12001/2/3）量，不依赖会偶发被回收的名册居民。
CAM_X=512; CAM_Y=190; CAM_Z=512; CAM_YAW=0; CAM_PITCH=90
# 近景机位站在 z=812 面 -Z（yaw 180）俯 40°，正对城1 (480,768)，居民约 43–67 格。
NEAR_X=512; NEAR_Y=110; NEAR_Z=812; NEAR_YAW=180; NEAR_PITCH=40
# 全盘俯瞰机位：正交半高 = (相机 y − 海平面 66) × tan(fov/2)，实测 fov=77（tan≈0.795），
# (470−66)×0.795 ≈ 321 → 中远档（240 < vhh ≤ 400，世界锁死画布 + 精灵照画），离档位切点留足余量。
# 相机摆在南边两座城的中间 (x=512, z=24)：视野 x∈[≈−60,≈1084]、z∈[≈−297,≈345]，
# 城 (24,24) 与城 (1000,24) 都在画面里（各留 35 格以上余量）。城1 (480,768) 在视口外，
# 由「整盘绘制清单」（DIST-C）覆盖。
BOARD_X=512; BOARD_Y=470; BOARD_Z=24; BOARD_YAW=0; BOARD_PITCH=90
# 悬空实体高度取 150：离正交相机约 42 格，离实体层 68 格回收线留足余量（y=130 时实测被回收）。
STAGE_Y=150
PAPER_Z=512
TAG=item294

read_after() {  # read_after <label> <pat> <runner> <cmd>
    local label="$1" pat="$2" runner="$3" cmd="$4"
    local log="${VB_RUN_LOG:-build/visual-client.log}" before=0 hits=''
    [ -f "$log" ] && before=$(wc -l < "$log" 2>/dev/null || echo 0)
    "$runner" "$cmd"; sleep 2
    if [ -f "$log" ]; then
        hits=$(tail -n "+$((before + 1))" "$log" 2>/dev/null | grep -a -- "$pat" \
            | tr '\n' '\036' | sed 's/\x1e$//' | sed 's/\x1e/ \xe2\x80\x96 /g')
    fi
    printf '%s\t%s\n' "$label" "${hits:-<MISSING>}" >> "$STRUCT"
    echo "  读数 ${label}: ${hits:-<MISSING>}"
}

srv_read() { read_after "$1" "$2" srv "$3"; }
cli_read() { read_after "$1" "$2" cli "$3"; }

log_tail() {  # log_tail <label> <pat> <n>：只读日志尾巴（精灵诊断由渲染器自己打，不会再打一次）
    local label="$1" pat="$2" n="${3:-3}" hits=''
    local log="${VB_RUN_LOG:-build/visual-client.log}"
    [ -f "$log" ] && hits=$(grep -a -- "$pat" "$log" | tail -n "$n" | tr '\n' '\036' \
        | sed 's/\x1e$//' | sed 's/\x1e/ \xe2\x80\x96 /g')
    printf '%s\t%s\n' "$label" "${hits:-<MISSING>}" >> "$STRUCT"
    echo "  读数 ${label}: ${hits:-<MISSING>}"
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

echo "== 铺场景：三城（18 城 + 名册居民）=="
srv "/worldbox setup three $SEED"
srv '/worldbox sim tick 40'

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
srv '/worldbox ui labels off'
srv '/worldbox ui hud off'
srv '/worldbox ui panel off'
sleep 2

echo "== 名册居民（setup three 三城自带，不另刷）=="
# setup three 只建 AI 王国、不把玩家绑进任何王国，residents spawn 会被拒（你还没有王国）；
# 近景机位正对的城1 名册 191 人，够当「远处还有人」的样本，所以不从指令刷人。
srv '/worldbox sim tick 20'
sleep 6
srv_read ROSTER '名册 ' '/worldbox residents count'

echo "== B 近景：远处那批人还画不画 =="
# 先拍近景：名册要等模拟铺开（上一轮直接拍正交时 活跃=0）。
cli '/worldbox view residents off'
sleep 2
tp "$NEAR_X" "$NEAR_Y" "$NEAR_Z" "$NEAR_YAW" "$NEAR_PITCH"
sleep 20
cli '/worldbox view force near'
sleep 3
srv_read CAMERA-B 'has the following entity data' '/data get entity @a[limit=1] Pos'
cli_read PROJ-B '视角状态' '/worldbox view info'
sleep 2
shot_valid 'near-off.png'
cli '/worldbox view residents on'
sleep 4
cli_read RES-B '居民 活跃=' '/worldbox view residents'
cli_read DIST-B '居民距离' '/worldbox view residents'
shot_valid 'near-on.png'
sleep 2
shot_valid 'near-on2.png'
log_tail SPRITE-B '每格' 3

echo "== A 正交俯瞰：贴地光圈 + 固定尺寸 =="
cli '/worldbox view residents off'
sleep 2
tp "$CAM_X" "$CAM_Y" "$CAM_Z" "$CAM_YAW" "$CAM_PITCH"
sleep 18
cli '/worldbox view force overview'
sleep 3
srv_read CAMERA-A 'has the following entity data' '/data get entity @a[limit=1] Pos'
cli_read PROJ-A '投影 ORTHO' '/worldbox view info'
cli_read STATE-A '视角状态' '/worldbox view info'
# 正交视野只有 ±100 格，视野内没有城（三城都在 256 格外）；按纸片门禁的办法在机位下方摆三只
# 悬空隐身实体（y=150，离相机约 40 格，逃过 68 格回收线），差分出来正好量人的像素尺寸。
for spec in 'human 500 12001' 'zombie 512 12002' 'skeleton 524 12003'; do
    set -- $spec
    srv "/execute in worldbox:sandbox run summon worldbox:$1_resident $2 $STAGE_Y $PAPER_Z {Tags:[\"$TAG\"],residentId:$3,cityId:7,duty:\"CITIZEN\",raceKey:\"$1\",NoGravity:1b,Invisible:1b}"
    srv "/execute in worldbox:sandbox run tp @e[type=worldbox:$1_resident,tag=$TAG] $2 $STAGE_Y $PAPER_Z 0 0"
sleep 1
done
sleep 3
shot_valid 'ortho-off.png'
cli '/worldbox view residents on'
sleep 4
cli_read RES-A '居民 活跃=' '/worldbox view residents'
shot_valid 'ortho-on.png'
sleep 2
shot_valid 'ortho-on2.png'
log_tail SPRITE-A '每格' 3

echo "== C 全盘俯瞰：居民点成批 + 跨多座城 =="
# A 段机位视野只有 ±100 格、看不到城（那是为了量人的像素尺寸）；这一段把镜头拉到中远档，
# 三座城全在画面里，才谈得上「成批居民点」。数据侧是快照里补的全盘抽样（SimSyncService），
# 像素侧是 board on/off 差分里彼此分开的簇。
cli '/worldbox view residents off'
sleep 2
tp "$BOARD_X" "$BOARD_Y" "$BOARD_Z" "$BOARD_YAW" "$BOARD_PITCH"
sleep 18
cli '/worldbox view force overview'
sleep 3
srv_read CAMERA-C 'has the following entity data' '/data get entity @a[limit=1] Pos'
cli_read PROJ-C '投影 ORTHO' '/worldbox view info'
cli_read STATE-C '视角状态' '/worldbox view info'
# 档位读数出自 /worldbox view pixel（/worldbox view info 不打这一行 —— 上一轮就是命令名写错，BAND-C 读成 <MISSING>）。
cli_read BAND-C '像素档位' '/worldbox view pixel'
sleep 2
shot_valid 'board-off.png'
cli '/worldbox view residents on'
sleep 4
cli_read RES-C '居民 活跃=' '/worldbox view residents'
cli_read DIST-C '居民分布' '/worldbox view residents'
shot_valid 'board-on.png'
sleep 2
shot_valid 'board-on2.png'

echo "== 收尾：恢复浮层 =="
srv '/worldbox ui labels on'
srv '/worldbox ui hud on'
srv '/worldbox ui panel on'
echo "== 完成：图片 $OUT，读数 $STRUCT =="
