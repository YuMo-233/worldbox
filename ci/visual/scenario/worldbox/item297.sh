#!/usr/bin/env bash
# Item 297 场景：房人比例 / FAR 居民走像素管线 / 盘内盘外海断口。
#
# 三个机位一次跑完（一轮云端 7 分钟，能省就省）：
#   A 近景透视 (512,110,812) yaw 180 pitch 40 —— 正对城1 (480,768)。读 [scale] 近段变体
#     （房宽格数 + 比；近段像素宽度随距离变，比例只跟格数有关）。
#   B 中远正交 (480,470,768) pitch 90 —— 城1 正上方。vhh=(470-66)×0.795≈321 → 中远档。
#     读 [scale] 世界锁死变体（一格像素 / 房宽像素 / 人高像素 / 比）——判据 ① 的主读数。
#   C 最远正交 (512,700,300) pitch 90 —— vhh=(700-66)×0.795≈504 → 最远档（切点 400×1.08=432）。
#     视野 z∈[-204,804]：盘北缘 z=0 落在屏幕**自顶** 0.798H（≈y=383，自底是 0.202H）——
#     屏幕 y 向下增大、世界 z 向下减小，所以边界**上方**是盘内棋盘、**下方**是盘外「回」字海环。
#     判据 ③ 读边界上下两条带的平均色与抖动；居民点 / 城点（[pixel-far]）也在这帧读。
#
# 判据：ci/visual/scenario/worldbox/item297-gate.sh -> item297_gate.py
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
OUT="${OUT_ARG:-${VB_SHOT_DIR:-docs/debug_shots/item297}}"
mkdir -p "$OUT"
STRUCT="${VB_OUT_DIR:-build}/item297-struct.txt"
mkdir -p "$(dirname "$STRUCT")"
: > "$STRUCT"

# A 近景（透视）：正对城1，读比例读数的近段变体。
NEAR_X=512; NEAR_Y=110; NEAR_Z=812; NEAR_YAW=180; NEAR_PITCH=40
# B 中远正交：城1 正上方，vhh≈321 → 中远档（世界锁死画布 + 精灵照画）。
MID_X=480; MID_Y=470; MID_Z=768; MID_YAW=0; MID_PITCH=90
# C 最远正交：盘北缘入画，vhh≈504 → 最远档（精灵不画、平滑采样）。
#
# 方向映射（和 sandbox_post.fsh 的 WorldLocked 分支同一套，别在判据里另猜）：
#   屏幕上方向 = dirUp = (-sin yaw, cos yaw)，yaw=0 → 屏幕上 = 世界 +Z（南）。
#   相机在 z=300 俯视、vhh≈505.6 → 覆盖 z∈[-204,804]；北缘 z=0 落在
#   屏幕自顶 (300.5+505.6)/(2*505.6) ≈ 0.798H 处（盘外海环在边界**下方**）。
#   所以判据的 BOUNDARY_FRAC=0.798 是「自顶」口径；换成 yaw=180 会翻到 0.202H。
#   判据另有 ③-0 从实测 CAMERA-C + BAND-C 反推边界行做对账，两者对不上就判红。
FAR_X=512; FAR_Y=700; FAR_Z=300; FAR_YAW=0; FAR_PITCH=90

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

log_tail() {  # log_tail <label> <pat> <n>：只读日志尾巴（渲染器自己打的诊断行不会再打一次）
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

echo "== 再推 40 天模拟：把城往 3 级（人口≥200）推，房宽读数才有区分度 =="
srv '/worldbox sim tick 40'
sleep 6
srv_read ROSTER '名册 ' '/worldbox residents count'

echo "== A 近景：比例读数（近段变体）=="
cli '/worldbox view residents on'
tp "$NEAR_X" "$NEAR_Y" "$NEAR_Z" "$NEAR_YAW" "$NEAR_PITCH"
sleep 20
cli '/worldbox view force near'
sleep 3
srv_read CAMERA-A 'has the following entity data' '/data get entity @a[limit=1] Pos'
log_tail SCALE-A '\[scale\]' 2
sleep 2
shot_valid 'near.png'

echo "== B 中远正交：房宽像素比（世界锁死变体）=="
tp "$MID_X" "$MID_Y" "$MID_Z" "$MID_YAW" "$MID_PITCH"
sleep 18
cli '/worldbox view force overview'
sleep 3
srv_read CAMERA-B 'has the following entity data' '/data get entity @a[limit=1] Pos'
cli_read BAND-B '像素档位' '/worldbox view pixel'
log_tail SCALE-B '\[scale\]' 2
sleep 2
shot_valid 'mid.png'

echo "== C 最远：居民点/城点 + 盘内盘外海断口 =="
tp "$FAR_X" "$FAR_Y" "$FAR_Z" "$FAR_YAW" "$FAR_PITCH"
sleep 18
cli '/worldbox view force overview'
sleep 3
srv_read CAMERA-C 'has the following entity data' '/data get entity @a[limit=1] Pos'
# 判据要靠相机**实际 yaw** 决定海带方向（yaw=0 屏幕上 = +Z，北缘在自顶 0.798H；
# yaw=180 屏幕上 = -Z，北缘在自顶 0.202H）。这里把朝向一并读出来，别让判据猜。
srv_read ROT-C 'has the following entity data' '/data get entity @a[limit=1] Rotation'
cli_read BAND-C '像素档位' '/worldbox view pixel'
cli '/worldbox view residents off'
sleep 4
shot_valid 'far-off.png'
# 帧计数取证：far-off 前后各读一次 [pixel-far]，用「计数单调增」证明这段时间客户端一直在出帧。
# 判据**不**拿 far-on/far-on2 是否逐字节相同当更新凭据：模拟 / 时间 / 天气全冻住时，
# 正确的渲染两拍本就该完全相同，字节相同既证明不了画面是活的，也不该被判红。
log_tail PIXELFAR-OFF '\[pixel-far\]' 1
cli '/worldbox view residents on'
sleep 6
log_tail PIXELFAR-C '\[pixel-far\]' 2
log_tail SCALE-C '\[scale\]' 2
shot_valid 'far-on.png'
sleep 2
shot_valid 'far-on2.png'
log_tail PIXELFAR-C2 '\[pixel-far\]' 1

echo "== 收尾：恢复浮层 =="
srv '/worldbox ui labels on'
srv '/worldbox ui hud on'
srv '/worldbox ui panel on'
echo "== 完成：图片 $OUT，读数 $STRUCT =="
