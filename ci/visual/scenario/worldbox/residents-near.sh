#!/usr/bin/env bash
# worldbox 专属场景：Item 526 居民近景改由真实体渲染器接管（云端拍图取证）。
#
# 背景：快照层 ResidentRenderer 原先在近景手动拼 PlayerModel/VillagerModel 自绘，
# 造成「AI 城人全画成村民」与「Steve 贴图朝向错误」两个 bug。Item 526 删掉了近景自绘，
# 近景交给原版实体链（ResidentMobRenderer + ResidentHumanoidModel）。
#
# 本场景用 /worldbox setup three 造三座 AI 城（城里有名册居民），从日志里解析第一座城的坐标，
# 相机贴近城区拍近景，再拉到中景、远景各一张；每档打印 /worldbox view residents 的档位读数。
# 期望：近景必须等城里居民实体生成（实体>0）之后才拍，struct 记「近景拍摄时实体=N」作门禁硬判据；
# 画面里是正常的真实体（原版实体渲染器画的），而不是叠一层村民/PlayerModel。
#
# 用法：ci/visual/scenario/worldbox/residents-near.sh [lang]
# 注意：$1 是 visual.yml 传来的 lang（en_us|zh_cn），**不能当输出目录**——
# 那样图会落到 <repo>/zh_cn/ 下、artifact 上传不到（2026-12-09 实踩，见 three-cities.sh 头注）。
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
export VB_SCENE_LIB_ONLY=1
# shellcheck source=three-cities.sh
. "$HERE/three-cities.sh"

OUT="${VB_SHOT_DIR:-docs/debug_shots/residents-near}"
mkdir -p "$OUT"
STRUCT="${VB_OUT_DIR:-build}/residents-near-struct.txt"
mkdir -p "$(dirname "$STRUCT")"
: > "$STRUCT"
LOG="${VB_RUN_LOG:-build/visual-client.log}"
echo "== Item 526 居民近景场景：图写到 $OUT，读数写到 $STRUCT =="

# 只读「命令之后新增」的日志行：先记当前行数，命令后只 tail 新增段，避免读到上一档的旧行。
mark() { wc -l < "$LOG" 2>/dev/null || echo 0; }
after() { local from="$1"; shift; tail -n "+$((from + 1))" "$LOG" 2>/dev/null | grep -a -- "$@"; }

WORLD="${VB_WORLD_NAME:-visual-spike}"
SEED="${VB_WORLD_SEED:-20261206}"

# 建世界 -> 进沙盘 -> 冻结（与 three-cities.sh 主流程同口径；setup three 需要沙盘里的 sim 已起）。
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
echo "== 冻结世界（时间 / 天气 / 旁观） =="
srv '/gamemode spectator Dev'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'

# 三国开局：三座 AI 城（城里有名册居民）。
m=$(mark)
srv "/worldbox setup three $SEED"
srv '/worldbox sim tick 40'
sleep 3

# 解析 setup three 日志里的第一座城坐标：`... 3 城 城名#id(x,z) ...`。
HIT=$(after "$m" 'setup three 完成' | head -1)
COORD=$(printf "%s" "$HIT" | grep -oaE "\(-?[0-9]+,-?[0-9]+\)" | head -1)
AI_X=${COORD#(}; AI_X=${AI_X%,*}
AI_Z=${COORD#*,}; AI_Z=${AI_Z%)}
if [ -z "${AI_X:-}" ] || [ -z "${AI_Z:-}" ]; then
    echo "[526] 城坐标解析失败，日志行：${HIT:-<无>}" >&2
    exit 1
fi
echo "[526] 第一座城坐标：($AI_X, $AI_Z)"

# 确保快照层开着（默认 on，这里显式写一遍防上次会话残留 off）。
srv '/worldbox view residents on'
sleep 2

shot_tier() { # <档位名> <dx> <dy> <dz> <yaw> <pitch>
    local name="$1" dx="$2" dy="$3" dz="$4" yaw="$5" pitch="$6" m e
    tp "$((AI_X + dx))" "$dy" "$((AI_Z + dz))" "$yaw" "$pitch"
    wait_in_sandbox
    sleep 3
    m=$(mark)
    srv '/worldbox residents count'
    sleep 2
    e=$(after "$m" 'residents count' | head -1 | grep -oaE '实体 [0-9]+' | head -1 | cut -d' ' -f2)
    printf '%s拍摄时实体=%s\n' "$name" "${e:-0}" >> "$STRUCT"
    cli '/worldbox view residents'
    sleep 2
    printf "档位-%s\t" "$name" >> "$STRUCT"
    after "$m" '居民 活跃=' | head -1 >> "$STRUCT"
    shot_valid "residents-near-$name.png"
}

# 三档机位：近景贴城 20 格俯视、中景 80 格、远景 200 格。
# travel city 把人送到城中心并把该区块加载出来（tp 到未加载区块会被拒），
# 再把相机压到贴近居民的高度（地面 y≈42，相机 y=50 俯视，居民在 96 格近景半径内）。
# 注意：travel city 要玩家当执行者（源码里取 source.getPlayer()），控制台直发会被
# 「这条指令要玩家来执行」静默挡掉——HTTP 照样回 ok:true 但 count=0，相机钉在出生点
# （run 51010263542 实测）。所以用 execute as @a 包一层，发完用名牌诊断的相机 x/z 核对
# 是否真的到了城中心，没到就用实测可靠的 tp 补送。
srv '/execute as @a run worldbox travel city 1'
sleep 4

city_center_reached() {
    # 相机 x/z 落在城中心 ±12 格内算到位；y 不核对（travel 的俯瞰落点高度随地形变）。
    local cam cx cz dx dz
    cam=$(diag_tail | sed -nE 's/.*相机 (-?[0-9]+)\/(-?[0-9]+)\/(-?[0-9]+).*/\1 \2 \3/p')
    [ -n "$cam" ] || return 1
    set -- $cam
    cx=$1; cz=$3
    dx=$(( cx > AI_X ? cx - AI_X : AI_X - cx ))
    dz=$(( cz > AI_Z ? cz - AI_Z : AI_Z - cz ))
    echo "  城中心核对：相机 x=$cx z=$cz（城 $AI_X,$AI_Z，容差 12）"
    [ "$dx" -le 12 ] && [ "$dz" -le 12 ]
}
city_center_reached || echo "  [526] travel 没把人送到城中心 x/z（下面的 tp 会补送）" >&2

# travel 的落点是旁观俯瞰高度（+30，本城实测比地面高 70 格左右），但实体回收走的是
# 3D 距离（nearestPlayerDistSq > (半径+4)² 就回收）：悬在高空时实体一生成就被回收，
# run 51015531743 实测 75 行实体生成、residents count 却恒为 0。所以等待位必须压到
# 贴近地面——(AI_X+8, 50, AI_Z+8) 与近景档同位，run 50997725732 里这个高度实体能生成
# 也能留住。等实体期间相机就停在这个城边机位，不动。
tp "$((AI_X + 8))" 50 "$((AI_Z + 8))" 135 35

# 近景拍前先等实体生成（run 50997725732 根因）：近景档读数 07:17:39，实体生成 07:17:55 才出现，
# 近景图拍在实体存在之前，画面里一个居民都没有，证据等于空。这里轮询 /worldbox residents count，
# 实体>0 才继续；超时（120 秒）把读到的实体数原样写进 struct 并明确报失败，不静默拍空图。
# 等待期间玩家停在上方 tp 的城边机位，相机不动、不 tp。
echo "== 等城区居民实体生成（近景拍摄前置）=="
WAIT_END=$(( $(date +%s) + 120 ))
ENT=0
while :; do
    wm=$(mark)
    srv '/worldbox residents count'
    sleep 2
    ENT=$(after "$wm" 'residents count' | head -1 | grep -oaE '实体 [0-9]+' | head -1 | cut -d' ' -f2)
    ENT=${ENT:-0}
    LEFT=$(( WAIT_END - $(date +%s) ))
    echo "[526] 实体读数=$ENT（距超时 ${LEFT}s，>0 才继续）"
    [ "$ENT" -gt 0 ] && break
    [ "$LEFT" -le 0 ] && break
    sleep 5
done
if [ "$ENT" -le 0 ]; then
    printf '近景等待超时\t实体 %s · 120 秒内实体未生成，拒拍空图，场景判失败\n' "$ENT" >> "$STRUCT"
    echo "[526] ✗ 实体生成超时：120 秒后仍实体=$ENT，拒拍空图" >&2
    exit 1
fi
echo "[526] 实体已生成：$ENT，先拍特写档（真实体渲染器近景证据），再拍近/中/远三档"

# ---- 特写档：把相机推进居民实体的近景半径内，取「近景由真实体渲染器 1:1 画」的直接证据 ----
# 近景半径 = min(96 格, 艺术像素焦距 × 1.8 / 24 px)，由艺术缓冲分辨率决定（854×480、
# 像素档 1 时约 25 格，像素档 4 时约 5.6 格）。原三档的城边机位离居民 11 格以上，再叠上
# 相机 8 格高度差，三维距离超过近景半径，于是三档读数全是「跳过 / 纸片」、近景档 = 0：
# 近景档人数一个都不落在实体半径内，纸片也不被剔除，画面里就没有真实体的像素。
# 特写档直接读 residents list 里第一位居民的脚下坐标，相机放到 +3/+2 格、平视略俯：
# 距离 ~4 格必然落进近景半径（px 远大于 24 艺术像素），纸片档按「水平距离 < 近景半径」剔除，
# 画面里出现的人全部由 ResidentMobRenderer 经原版 LivingEntityRenderer 链画出来。
# 先冻住模拟（speed 0）：居民不再走动，相机到位后拍的还是读数时那一位。
srv '/worldbox sim speed 0'
sleep 3
m=$(mark)
srv '/worldbox residents list'
sleep 2
REP=$(after "$m" 'resident entity' | head -1)
if [ -z "${REP:-}" ]; then
    printf '特写档\t未读到居民实体坐标，拒拍空图，场景判失败\n' >> "$STRUCT"
    echo "[526] ✗ 特写档：residents list 没有居民实体行，拒拍空图" >&2
    exit 1
fi
RCOORD=$(printf "%s" "$REP" | grep -oaE '@-?[0-9]+(\.[0-9]+)?,-?[0-9]+(\.[0-9]+)?,-?[0-9]+(\.[0-9]+)?' | head -1)
RX=$(printf "%s" "$RCOORD" | tr -d '@' | cut -d, -f1)
RY=$(printf "%s" "$RCOORD" | tr -d '@' | cut -d, -f2)
RZ=$(printf "%s" "$RCOORD" | tr -d '@' | cut -d, -f3)
CX=$(awk -v x="$RX" 'BEGIN{printf "%d", x+3}')
CY=$(awk -v y="$RY" 'BEGIN{printf "%d", y+2}')
CZ=$(awk -v z="$RZ" 'BEGIN{printf "%d", z+3}')
echo "[526] 特写机位：居民 ($RX, $RY, $RZ) → 相机 ($CX, $CY, $CZ)，yaw135 pitch-8"
tp "$CX" "$CY" "$CZ" 135 -8
wait_in_sandbox
sleep 3
m=$(mark)
srv '/worldbox residents count'
sleep 2
CE=$(after "$m" 'residents count' | head -1 | grep -oaE '实体 [0-9]+' | head -1 | cut -d' ' -f2)
CE=${CE:-0}
printf '特写拍摄时实体=%s\n' "$CE" >> "$STRUCT"
if [ "$CE" -le 0 ]; then
    printf '特写档\t实体 %s，拒拍空图，场景判失败\n' "$CE" >> "$STRUCT"
    echo "[526] ✗ 特写档：相机到位后实体=0，拒拍空图" >&2
    exit 1
fi
cli '/worldbox view residents'
sleep 2
printf '档位-特写\t' >> "$STRUCT"
after "$m" '居民 活跃=' | head -1 >> "$STRUCT"
NEAR=$(after "$m" '居民 活跃=' | head -1 | grep -oaE '近景=[0-9]+' | head -1 | cut -d= -f2)
if [ "${NEAR:-0}" -le 0 ] 2>/dev/null; then
    printf '特写档\t近景档人数为 0，近景没落进实体半径，拒拍，场景判失败\n' >> "$STRUCT"
    echo "[526] ✗ 特写档：近景档人数=${NEAR:-?}（应 >0），相机没落进近景半径，拒拍" >&2
    exit 1
fi
echo "[526] 特写档：拍摄时实体=$CE，近景档人数=$NEAR（真实体渲染器接管）"
shot_valid "residents-near-特写.png"

shot_tier "近景" 8 50 8 135 35
shot_tier "中景" 40 60 40 135 28
shot_tier "远景" 100 90 100 135 25

# 实体层读数：实体 N · 上限 C · 半径 R格 · 名册 M 人。
m=$(mark)
srv '/worldbox residents count'
sleep 2
printf "名册\t" >> "$STRUCT"
after "$m" '实体 ' | head -1 >> "$STRUCT"

dump_diag '  收尾'
echo "== Item 526 场景完成：$(ls "$OUT"/*.png 2>/dev/null | wc -l) 张图 =="
