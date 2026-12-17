#!/usr/bin/env bash
# worldbox 专属场景：野兽层（Item 211 / ADR 0024 验收第 8 条）。
#
# 要证明的两件事：
#   ① 羊与狼确实在世界里 —— 同一机位、同一世界时间的「野兽在 / 野兽不在」差分；
#   ② 它们的位置在变 —— 同一机位再推 5 天，两张「野兽在」之间的差分明显大于同状态连拍的噪声底。
#
# 四张图（相机一次都不动、时间天气冻结在沙盘维度）：
#   beasts-on.png        野兽在（A 图）
#   beasts-on-dup.png    隔 3 s 连拍 —— 量同状态噪声底
#   beasts-on-moved.png  推 5 天后再拍 —— 位置在变的证据
#   beasts-off.png       把野兽全杀掉之后（B 图，差分底图）
#
# 判据在 creatures-gate.sh，本脚本只负责把图拍对。
#
# 用法：ci/visual/scenario/worldbox/creatures.sh [输出目录]
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# 复用 three-cities.sh 的 helper（srv / cli / shot / shot_valid / tp / wait_in_sandbox / 诊断…），
# VB_SCENE_LIB_ONLY=1 让它只定义函数、不跑自己的主流程（terrain-occlusion.sh 同一套用法）。
export VB_SCENE_LIB_ONLY=1
# shellcheck source=three-cities.sh
. "$HERE/three-cities.sh"

OUT="${VB_SHOT_DIR:-docs/debug_shots/creatures}"
# visual.yml 把 `lang` 输入当场景参数传进来（$1 可能是 en_us / zh_cn），
# **不能直接当输出目录**：那样图会落到 <仓库>/en_us/ 下，判据脚本按 VB_SHOT_DIR 找图会
# 「缺对照组」、产物上传也拿不到 PNG（three-cities.sh 头部记过这个坑）。
OUT_ARG=""
case "${1:-}" in
    "") ;;
    en_us|zh_cn) ;;
    *) OUT_ARG="$1" ;;
esac
OUT="${OUT_ARG:-$OUT}"
mkdir -p "$OUT"

# 机位：沿用 09 贴地低机位那一带（朝城#1 方向），俯仰稍抬，好让地面上的羊狼落在画面里。
CAM=(700 88 620 56 8)
# 一次放多少：羊 10 只、狼 2 只。数量不多但足够在差分里看出轮廓。
SHEEP=10
WOLVES=2
# 全杀时扫的编号上界。多扫几个无妨：不存在的编号只会回一行「野兽表里没有 #x」。
KILL_SWEEP=24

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

echo "== 铺场景：三国开局（城#1 有驻军，狼会被它打） =="
srv "/worldbox setup three $SEED"
sleep 3
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'
srv '/worldbox ui labels on'
sleep 2

echo "== 机位 =="
tp "${CAM[@]}"
sleep 8

echo "== 放野兽（用玩家自己的位置放，免得落在水里） =="
srv "/execute as @a at @s run worldbox sim creatures spawn sheep $SHEEP"
srv "/execute as @a at @s run worldbox sim creatures spawn wolf $WOLVES"
sleep 2
# 让它们动一轮再拍第一张，避免拍到「刚落地还没动」的状态。
srv '/worldbox sim tick 2'
srv '/execute in worldbox:sandbox run time set 6000'
sleep 2
srv '/worldbox sim creatures'

echo "== 关浮层，拍干净帧 =="
srv '/worldbox ui hud off'
srv '/worldbox ui panel off'
sleep 4
shot_valid beasts-on.png
sleep 3
shot_valid beasts-on-dup.png

echo "== 推 5 天：同机位再拍一张，看位置有没有变 =="
srv '/worldbox sim tick 5'
srv '/execute in worldbox:sandbox run time set 6000'
sleep 2
# 把读数落盘给判据用：判据要能看见「同屏真身几个」，
# 否则「真身 0、画面却因为城建推进而变」会被当成野兽差分成 GREEN（2026-12-11 实踩）。
READOUT="${VB_OUT_DIR:-build}/creatures-readout.txt"
mkdir -p "$(dirname "$READOUT")"
{
    srv '/worldbox sim creatures'
} 2>&1 | tee -a "$READOUT"
echo "  （读数已写入 $READOUT）"
sleep 3
shot_valid beasts-on-moved.png

echo "== 把野兽全杀掉，拍差分底图 =="
for id in $(seq 1 "$KILL_SWEEP"); do
    srv "/worldbox sim creatures kill $id"
done
sleep 2
srv '/worldbox sim creatures'
sleep 3
shot_valid beasts-off.png

echo "== 场景结束，产物 =="
ls -l "$OUT"

if [ -f "$RESAMPLE_FILE" ]; then
    echo "== 有效帧重拍记录 =="
    cat "$RESAMPLE_FILE"
fi
