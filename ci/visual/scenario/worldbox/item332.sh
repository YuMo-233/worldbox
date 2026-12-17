#!/usr/bin/env bash
# Item 332 云端场景：远景树精灵必须画「世界里真实存在的树」。
#
# 只造局、落机位、发读数指令、拍照，不做断言 —— 判据在 item332-gate.sh，
# 阈值常量写在 tools/item332_gate.py。
#
# 取样区不写死坐标：服务端 /worldbox trees region <forest|open|city> 按当前高度图色号选窗，
# 从日志抓 [trees-region] 行拿坐标；每个区先 tp 过去等区块生成 + 树表同步，再分别数：
#   服务端 [trees-real]   = 直接扫世界方块得到的树干列
#   客户端 [trees-sprite] = 客户端真实树位置表里矩形内的树点数
# 两者应当一致（同一份真实树数据），而不是旧版按调色板撒出来的几千棵假树。
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=../lib.sh
. "$HERE/../../lib.sh"
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item332-trees}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/cloud-item332}"
mkdir -p "$OUT"
echo "== 远景树精灵场景（Item 332）：世界 $WORLD，种子 $SEED，输出 $OUT =="

LOG="${VB_RUN_LOG:-${VB_RUN_DIR:-run}/logs/latest.log}"

echo "== 建世界（创造，种子 $SEED）=="
VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
    "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}"
echo
sleep 3

srv_until_ok() {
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

echo "== 冻结（时间 / 天气 / HUD 全关）=="
srv_until_ok '/execute as @a run gamemode spectator @s' 10
srv_until_ok '/execute in worldbox:sandbox run gamerule doDaylightCycle false' 10
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'
srv '/worldbox ui hud off'
srv '/worldbox ui panel off'
srv '/worldbox ui labels off'
sleep 3

echo "== 三国开局（同 item225，建城落方块后树表按真实世界重扫）=="
VB_HTTP_TIMEOUT=600 srv "/worldbox setup three $SEED"
sleep 5
srv '/worldbox build flush 64'
sleep 5
srv '/worldbox sim speed 0'
sleep 2

echo "== 让服务端按高度图选三个取样区 =="
for kind in forest open city; do
    srv "/worldbox trees region $kind"
    sleep 2
done
sleep 2

region_of() {  # region_of <kind> → "x0 z0 x1 z1"
    grep -a "\[trees-region\] kind=$1 " "$LOG" 2>/dev/null | tail -1 \
        | sed -nE 's/.*x0=([0-9]+) z0=([0-9]+) x1=([0-9]+) z1=([0-9]+).*/\1 \2 \3 \4/p'
}

for kind in forest open city; do
    read -r X0 Z0 X1 Z1 <<<"$(region_of "$kind")" || true
    if [ -z "${X0:-}" ]; then
        echo "【失败】日志里没有 [trees-region] kind=$kind（$LOG）" >&2
        grep -a 'trees-region' "$LOG" 2>/dev/null | tail -10 >&2
        exit 1
    fi
    CX=$(( (X0 + X1) / 2 ))
    CZ=$(( (Z0 + Z1) / 2 ))
    echo "== 取样区 $kind：($X0,$Z0)~($X1,$Z1)，tp 到 ($CX,430,$CZ) 等区块与树表 =="
    tp "$CX" 430 "$CZ" 180 89
    sleep 25
    srv "/worldbox trees count $kind $X0 $Z0 $X1 $Z1"
    sleep 1
    cli "/worldbox view trees count $kind $X0 $Z0 $X1 $Z1"
    sleep 3
    shot_valid "item332-$kind.png"
done

echo "== 已加载区块的整表读数（不扫全盘，避免加载未生成区块）=="
srv '/worldbox trees total all'
sleep 1
cli '/worldbox view trees'
sleep 3

READ="${VB_OUT_DIR:-build}/item332-readings.txt"
mkdir -p "$(dirname "$READ")"
grep -aE '\[trees-(region|real|sprite|index)\]' "$LOG" >"$READ" 2>/dev/null || true
echo "== 读数落盘：$READ =="
cat "$READ"
