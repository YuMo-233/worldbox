#!/usr/bin/env bash
# Item 217 云端场景：灾害画面表现（大面积「烧黑 / 病斑 / 建筑消失」）。
#
# 只造局、落机位、放灾、拍照，<b>一条断言都没有</b>——判据在 item217-disaster-gate.sh，
# 判据常量写在 tools/item217_disaster.py。
#
# 机位：相机永远在「目标城正南 50 格、离地 136」处，朝北俯拍 55°（同一机位参数，随城平移）。
# 三种灾各用一座城（`setup three` 的三国开局给三座城），灾前灾后各拍一帧，配对差分。
#
# 为什么一灾一座城：灾害的痕迹是<b>写进方块</b>的（焦黑地表留着不还原），同一块地放完
# 火再放瘟疫，地面已经不是草皮、瘟疫染不上去。三座城 = 三对互不污染的灾前灾后。
set -uo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=../lib.sh
. "$HERE/../../lib.sh"
# 只当库用：拿 three-cities.sh 里的 srv / cli / tp / shot_valid / wait_in_sandbox
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item217-disaster}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/cloud-item217}"
mkdir -p "$OUT"
echo "== 灾害画面场景（Item 217）：世界 $WORLD，种子 $SEED，输出 $OUT =="

LOG="${VB_RUN_LOG:-${VB_RUN_DIR:-run}/logs/latest.log}"
if ! grep -aq 'setup three 完成' "$LOG" 2>/dev/null; then
    echo "  客户端日志还没有 setup 行（$LOG），先用占位值兜底"
fi

# ---------------------------------------------------------------- 造局
echo "== 建世界（创造，种子 $SEED）=="
VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
    "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}"
echo
sleep 3

echo "== 进沙盘维度 =="
srv '/execute as @a run worldbox enter'
sleep 5
wait_in_sandbox || true
check_in_sandbox

echo "== 冻结（时间 / 天气 / HUD 全关，差分成纯地形变化）=="
srv '/execute as @a run gamemode spectator @s'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'
srv '/worldbox ui hud off'
srv '/worldbox ui panel off'
srv '/worldbox ui labels off'
sleep 3

echo "== 三国开局：一座灾用一座城（同种子同坐标，机位随城平移）=="
srv "/worldbox setup three $SEED"
sleep 5
srv '/worldbox build flush 64'
sleep 5
srv '/worldbox sim speed 0'
sleep 2

# 读三座城的坐标：setup 每座城打一行
#   [worldbox] setup three：王国 #1「甲」城 #1「城名」@512,512 人口 60 tier 1
CITY_X=()
CITY_Z=()
while IFS= read -r line; do
    if [[ "$line" =~ 城\ #([0-9]+)「[^」]*」@(-?[0-9]+),(-?[0-9]+) ]]; then
        id=${BASH_REMATCH[1]}
        x=${BASH_REMATCH[2]}
        z=${BASH_REMATCH[3]}
        CITY_X[id]=$x
        CITY_Z[id]=$z
    fi
done < <(grep -a 'setup three' "$LOG" 2>/dev/null | tail -8)

if [ -z "${CITY_X[1]:-}" ] || [ -z "${CITY_X[2]:-}" ] || [ -z "${CITY_X[3]:-}" ]; then
    echo "【失败】没从日志里读到三座城坐标（$LOG）" >&2
    grep -a 'setup three' "$LOG" 2>/dev/null | tail -8 >&2
    exit 1
fi
for i in 1 2 3; do
    echo "  城 #$i：(${CITY_X[$i]}, ${CITY_Z[$i]})"
done

# ---------------------------------------------------------------- 机位
# 相机在目标城正南 50 格、离地 136（< 沙盘近景上限 146，保证画的是真方块），朝北俯拍 55°。
aim_camera() {  # aim_camera <城X> <城Z>
    local x=$1 z=$2
    local cam_y=136
    local cam_z=$((z + 50))
    # 正北看 = yaw 180（MC 的 yaw 0 朝 +Z，90 朝 -X，180 朝 -Z）
    tp "$x" "$cam_y" "$cam_z" 180 55
    dump_diag '  机位'
}

# 等地震排空：quakePending 归 0 为止（最多 240 s）
wait_quake() {
    local tries=0 reply
    while [ "$tries" -lt 120 ]; do
        reply=$(vb_server_cmd '/worldbox disaster status' || true)
        if printf '%s' "$reply" | grep -q 'quakePending=0'; then
            echo "  地震队列已排空（第 $((tries * 2)) s）"
            return 0
        fi
        tries=$((tries + 1))
        sleep 2
    done
    echo "  【警告】240 s 后地震队列还没空：$(printf '%s' "$reply" | head -c 120)" >&2
}

# 灾前拍两帧（第二帧只等 3 s，不发任何指令）量「同状态两帧差多少」= 噪声基线；
# 灾后同样拍两帧。判据要求基线远低于灾后读数，否则没法说「这是灾变的、不是云在飘」。
disaster_pair() {  # <标签> <fire|plague|quake> <城X> <城Z> <半径> [强度]
    local tag=$1 kind=$2 x=$3 z=$4 radius=$5 strength=${6:-}
    echo "== $tag（$kind @($x,$z) 半径 $radius）=="
    aim_camera "$x" "$z"
    sleep 8
    shot_valid "${tag}-before.png"
    sleep 3
    shot_valid "${tag}-before-dup.png"

    if [ -n "$strength" ]; then
        srv "/worldbox disaster at $x $z $kind $radius $strength"
    else
        srv "/worldbox disaster at $x $z $kind $radius"
    fi
    # 地震的队列跨 tick 排空；火 / 瘟疫的方块痕迹当帧就落，留点等烟散
    if [ "$kind" = "quake" ]; then
        wait_quake
    fi
    sleep 6
    shot_valid "${tag}-after.png"
    sleep 3
    shot_valid "${tag}-after-dup.png"
    echo
}

# 半径 40：把城（tier1 半径 10 / tier2 16）整座盖住，受影响区域在画面里成片
disaster_pair "01-fire"    fire    "${CITY_X[1]}" "${CITY_Z[1]}" 40
disaster_pair "02-plague"  plague  "${CITY_X[2]}" "${CITY_Z[2]}" 40
disaster_pair "03-quake"   quake   "${CITY_X[3]}" "${CITY_Z[3]}" 40 3

echo "== 产物 =="
ls -l "$OUT"
