#!/usr/bin/env bash
# worldbox 专属场景：Item 526 居民近景改由真实体渲染器接管（云端拍图取证）。
#
# 背景：快照层 ResidentRenderer 原先在近景手动拼 PlayerModel/VillagerModel 自绘，
# 造成「AI 城人全画成村民」与「Steve 贴图朝向错误」两个 bug。Item 526 删掉了近景自绘，
# 近景交给原版实体链（ResidentMobRenderer + ResidentHumanoidModel）。
#
# 本场景用 /worldbox setup three 造三座 AI 城（城里有名册居民），从日志里解析第一座城的坐标，
# 相机贴近城区拍近景，再拉到中景、远景各一张；每档打印 /worldbox view residents 的档位读数。
# 期望：近景档 近景>0（居民在 96 格内），画面里是正常的真实体，而不是叠一层村民/PlayerModel。
#
# 用法：ci/visual/scenario/worldbox/residents-near.sh [输出目录]
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
export VB_SCENE_LIB_ONLY=1
# shellcheck source=three-cities.sh
. "$HERE/three-cities.sh"

OUT="${1:-${VB_SHOT_DIR:-docs/debug_shots/residents-near}}"
mkdir -p "$OUT"
STRUCT="${VB_OUT_DIR:-build}/residents-near-struct.txt"
mkdir -p "$(dirname "$STRUCT")"
: > "$STRUCT"
echo "== Item 526 居民近景场景：图写到 $OUT，读数写到 $STRUCT =="

WORLD="${VB_WORLD_NAME:-visual-spike}"
SEED="${VB_WORLD_SEED:-20261206}"
stage_tag="residents-near"

assert_scene "Item 526 近景=真实体"
srv "/worldbox setup three $SEED"
srv "/worldbox sim tick 40"

# 解析 setup three 日志里的第一座城坐标：`... 3 城 城名#id(x,z) ...`。
HIT=$(diag_lines "setup three 完成" | head -1)
COORD=$(printf "%s" "$HIT" | grep -oaE "\(-?[0-9]+,-?[0-9]+\)" | head -1)
AI_X=${COORD#(}; AI_X=${AI_X%,*}
AI_Z=${COORD#*,}; AI_Z=${AI_Z%)}
if [ -z "${AI_X:-}" ] || [ -z "${AI_Z:-}" ]; then
    echo "[526] 城坐标解析失败，日志行：$HIT" >&2
    exit 1
fi
echo "[526] 第一座城坐标：($AI_X, $AI_Z)"

# 相机：近景贴到城东南 20 格、抬到 105 格俯视城区；中景 80 格；远景 200 格。
NEAR_X=$((AI_X + 20)); NEAR_Y=105; NEAR_Z=$((AI_Z + 20)); NEAR_YAW=135; NEAR_PITCH=35
MID_X=$((AI_X + 80)); MID_Y=125; MID_Z=$((AI_Z + 80)); MID_YAW=135; MID_PITCH=28
FAR_X=$((AI_X + 200)); FAR_Y=170; FAR_Z=$((AI_Z + 200)); FAR_YAW=135; FAR_PITCH=25

# 确保快照层开着（默认 on，这里显式写一遍防上次会话残留 off）。
srv "/worldbox view residents on"

shot_tier() { # <档位名> <x> <y> <z> <yaw> <pitch>
    local name="$1" x="$2" y="$3" z="$4" yaw="$5" pitch="$6"
    tp "$x" "$y" "$z" "$yaw" "$pitch"
    wait_in_sandbox
    cli "worldbox view residents"
    sleep 1
    printf "档位-%s\t" "$name" >> "$STRUCT"
    diag_lines "[worldbox] 居民 " >> "$STRUCT"
    shot "$name"
}

shot_tier "近景" "$NEAR_X" "$NEAR_Y" "$NEAR_Z" "$NEAR_YAW" "$NEAR_PITCH"
shot_tier "中景" "$MID_X" "$MID_Y" "$MID_Z" "$MID_YAW" "$MID_PITCH"
shot_tier "远景" "$FAR_X" "$FAR_Y" "$FAR_Z" "$FAR_YAW" "$FAR_PITCH"

# 实体层读数：实体 N · 上限 C · 半径 R格 · 名册 M 人。
printf "名册\t" >> "$STRUCT"
diag_lines "residents count" >> "$STRUCT"

echo "== Item 526 场景完成：$(ls "$OUT"/*.png 2>/dev/null | wc -l) 张图 =="

