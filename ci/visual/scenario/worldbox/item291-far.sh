#!/usr/bin/env bash
# Item 291 云端场景：远景（沙盒俯视）的颜色来自方块贴图平均色 + 原版 tint。
#
# 只造局、落机位、拍照、把客户端打出来的 [far-color] 行落盘；一条断言都没有，
# 判据在 item291-far-gate.sh（读 far-color.txt，对比原版草/叶/水参考色）。
#
# 机位与 item225-far 一致：相机在目标正上方、离地 430、pitch 89，落在 OVERVIEW 段（正交远景），
# 画的是远景体素网格、不是近景真方块。诊断行 [far-view] mode=ortho 是「这确实是远景帧」的证据。
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "$HERE/../../lib.sh"
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item291-far}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/cloud-item291}"
mkdir -p "$OUT"
echo "== 远景贴图平均色场景（Item 291）：世界 $WORLD，种子 $SEED，输出 $OUT =="

LOG="${VB_RUN_LOG:-${VB_RUN_DIR:-run}/logs/latest.log}"

# ---------------------------------------------------------------- 造局
echo "== 建世界（创造，种子 $SEED）=="
VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
    "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}"
echo
sleep 3

srv_until_ok() {  # srv_until_ok <指令> [最多试几次]
    local cmd="$1" tries="${2:-20}" i reply
    for ((i = 0; i < tries; i++)); do
        reply=$(vb_server_cmd "$cmd")
        case "$reply" in
            *'"ok":true'*) log_reply "$reply" "$cmd"; return 0 ;;
        esac
        echo "  【等服端】$cmd => $reply（第 $((i + 1)) 次，等 3 秒重试）"
        sleep 3
    done
    log_reply "$reply" "$cmd"
    return 1
}

echo "== 等服端就绪 =="
srv_until_ok '/execute in worldbox:sandbox run time query gametime' 30 \
    || echo "  【警告】探活一直没 ok，继续（后面每条指令自己重试）"

echo "== 进沙盘维度 =="
srv_until_ok '/execute as @a run worldbox enter' 10
sleep 5
wait_in_sandbox || true
check_in_sandbox

echo "== 冻结（时间 / 天气 / HUD 全关，画面只剩地形）=="
srv_until_ok '/execute as @a run gamemode spectator @s' 10
srv_until_ok '/execute in worldbox:sandbox run gamerule doDaylightCycle false' 10
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'
srv '/worldbox ui hud off'
srv '/worldbox ui panel off'
srv '/worldbox ui labels off'
sleep 3

echo "== 三国开局（给出城色块，远景里能看到草地 / 森林 / 水面）=="
VB_HTTP_TIMEOUT=600 srv "/worldbox setup three $SEED"
sleep 5
srv '/worldbox build flush 64'
sleep 5
srv '/worldbox sim speed 0'
sleep 2

# ---------------------------------------------------------------- 机位（远景 / 正交，世界锁死）
CAM_Y=430
aim_far_camera() {  # aim_far_camera <落点X> <落点Z>
    local x=$1 z=$2
    tp "$x" "$CAM_Y" "$z" 180 89
    dump_diag '  远景机位'
}
settle_at() {  # settle_at <落点X> <落点Z>
    aim_far_camera "$1" "$2"
    sleep 20
    shot_valid "warmup-a.png"
    sleep 10
    shot_valid "warmup-b.png"
    sleep 5
}

# 等 [far-color] 行出来（客户端第一帧远景渲染时算一次并打日志）
wait_far_color() {  # wait_far_color [最多试几次]
    local tries="${1:-20}" i n
    for ((i = 0; i < tries; i++)); do
        n=$(grep -ac "\[far-color\]" "$LOG" 2>/dev/null || true)
        n=${n:-0}
        if [ "$n" -ge 7 ]; then
            echo "  [far-color] 已就绪（$n 行）"
            return 0
        fi
        echo "  等 [far-color]：当前 $n 行（第 $((i + 1)) 次，等 3 秒）"
        sleep 3
    done
    echo "  【警告】[far-color] 没等齐，继续落盘（判据会判红）"
    return 1
}

echo "== 远景机位：正上方俯瞰开阔地 (512,512) =="
settle_at 512 512
shot_valid "overview.png"
wait_far_color || true

# 把客户端打出来的 [far-color] 行原样落盘，判据只读这份（不依赖日志混杂格式）
# 可能有多次重建（F3+T 重载资源会置脏重算），判据工具按每个方块取最后一条，tail 只限制体积。
# 顺带把「重建」头行也留一份，证明这段读数是重建后那一批算出来的。
grep -a "\[far-color\]" "$LOG" 2>/dev/null | tail -n 200 >"$OUT/far-color.txt" || true

# 时间线小记：行号单调，能证明读数发生在截图之前
lines=$(wc -l <"$LOG" 2>/dev/null) || lines=0
printf 'lines=%s time=%s\n' "$lines" "$(date +%H:%M:%S)" >"$OUT/shot-overview.txt"

echo "== 产物 =="
ls -l "$OUT"

echo "== [far-color] 读数 =="
cat "$OUT/far-color.txt" 2>/dev/null || true
