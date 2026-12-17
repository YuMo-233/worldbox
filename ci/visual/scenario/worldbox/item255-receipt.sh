#!/usr/bin/env bash
# Item 255 云端场景：沙盘命令回执（玩家看得见的成功 / 失败提示）。
#
# 只造局、落机位、发指令、拍照，一条断言都没有——判据在 item255-receipt-gate.sh，
# 判据常量写在 tools/item255_receipt.py。
#
# 三件跟别的场景不一样的事：
#   一、回执只有 6 秒寿命（CommandReceiptLines.LIFETIME_MILLIS），而截图是异步的
#      （下一次客户端 tick 才回包），云端 llvmpipe 下还可能读到半帧。单张很可能拍到
#      「已经淡掉了」。所以每个回执时刻连拍三张（01 / 02 / 04），判据取变化量最大的
#      那张：不放松判据，只是保证「拍到的是那个瞬间」。过期帧（03 / 05）没有时效性，
#      单张就够。
#   二、HUD / panel / labels 全关。回执故意不挂在 hud 总开关下面（它画在 AUI 可用性
#      判断的早退之前），所以「HUD 全关还看得见回执」本身就是判据的一部分。
#   三、成功用 worldbox god on（一次打三行 sendSuccess，正好顶满 MAX_VISIBLE），
#      失败用 worldbox territory height bogus（服务端一条 sendFailure）。两条都走
#      execute as @a run——控制台自己发的回执不往客户端推，玩家才是执行源。
#
# 机位固定 (512,136,562) 朝北俯拍 55°，世界时间 / 天气 / 模拟全停：同机位差分里只剩回执。
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=../lib.sh
. "$HERE/../../lib.sh"
# 只当库用：拿 three-cities.sh 里的 srv / cli / tp / shot / shot_valid / wait_in_sandbox
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item255-receipt}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/cloud-item255}"
mkdir -p "$OUT"
echo "== 命令回执场景（Item 255）：世界 $WORLD，种子 $SEED，输出 $OUT =="

# burst <名字> — 连拍三张，间隔 1 秒，三张都在 6 秒寿命内。
burst() {
    local name="$1" i
    for i in 1 2 3; do
        shot "${name}-${i}.png"
        sleep 1
    done
}

echo "== 建世界（创造，种子 $SEED）=="
VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
    "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}"
echo
sleep 3

srv '/execute as @a run worldbox enter'
sleep 8
wait_in_sandbox || true
check_in_sandbox

echo "== 落机位（512,136,562 朝北俯拍 55°）=="
tp 512 136 562 180 55

echo "== 冻结（时间 / 天气 / 模拟全停，HUD 全关）=="
srv '/execute as @a run gamemode spectator @s'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'
srv '/worldbox sim speed 0'
srv '/worldbox ui hud off'
srv '/worldbox ui panel off'
srv '/worldbox ui labels off'
sleep 3

echo "== 热身：流式加载几十秒才画得完，先拍两张丢掉 =="
sleep 25
shot_valid "warmup-a.png"
sleep 8
shot_valid "warmup-b.png"

echo "== 01 基线：没有回执的画面（后面全跟它比）=="
burst 01-baseline

echo "== 02 成功回执：worldbox god on（三行 sendSuccess，白字）=="
srv '/execute as @a run worldbox god on'
sleep 2
burst 02-success

echo "== 03 过期：等 9 秒，回执应当已经淡没了 =="
sleep 9
shot_valid "03-expired.png"

echo "== 04 失败回执：worldbox territory height bogus（一条 sendFailure，红字）=="
srv '/execute as @a run worldbox territory height bogus'
sleep 2
burst 04-fail

echo "== 05 过期（失败那条也到点消失）=="
sleep 9
shot_valid "05-expired-fail.png"

echo "== 产物 =="
ls -l "$OUT"
