#!/usr/bin/env bash
# worldbox 专属场景：Item 167 沙盒像素三档 + 回字细节留存（云端拍图）。
#
# 三档判据是正交视野半高 viewHalfHeight：近段 ≤240、中远段 ≤400、最远段 >400（切点照原版
# WorldBox，带 8% 迟滞）。机位按 vhh = (相机 y − 海平面) × tan(fov/2) 反推相机高度，
# 云端 spectator 实 fov 是 70 × 1.1 = 77°（LiveFov 抓的活值），tan(38.5°) ≈ 0.7954。
#
# 回字细节：远景地形来自生成器的密度函数（SandboxHeightmapFactory），/fill 动的是真方块、
# 不进高度图，所以场景里用 `/worldbox sculpt` 捏：先把圆盘压平、整体抬高 32，再按回字
# 的两条方环下挖 32 格——抬的那座是浅色、挖出来的是海床/水面色，三档机位都该看得见。
# （工单写的是 /fill；与现有架构对不上，按「最小改动 + 能达成验收」改用捏地形，报告里写明。）
#
# 产物（进 artifact 与门禁）：
#   near/mid/far-vhhXXX-huizi-clean.png   回字区三档（既是档位图也是回字验收图）
#   near/mid/far-vhhXXX-city-clean.png    城市区三档（MID 看精灵在画、FAR 看精灵不在画）
#   pixel-readings.txt                     /worldbox view pixel 三机位读数原文
#
# 用法：ci/visual/scenario/worldbox/pixel-bands.sh [输出目录]
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# 复用 three-cities.sh 的 helper（srv/cli/shot/shot_valid/tp/…），不跑它的主流程
export VB_SCENE_LIB_ONLY=1
# shellcheck source=three-cities.sh
. "$HERE/three-cities.sh"

OUT="${1:-${VB_SHOT_DIR:-docs/debug_shots/pixel-bands}}"
mkdir -p "$OUT"
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-pixel-bands}"

# 海平面与活 fov：用来把 vhh 反推成相机 y（SandboxParams.SEA_LEVEL = 66，spectator 实 fov 77°）
SEA_LEVEL=66
TAN_HALF=0.7954
# 机位：回字区中心、城市区（沿用 three-cities 正交机位的水平坐标）
HUI_X=150
HUI_Z=150
CITY_X=650
CITY_Z=598

# ---- 回字几何（世界格，以 (HUI_X,HUI_Z) 为中心）----
# 外框方环：半边 28（外框 56 格）、环粗 8（环心 24、半径 4 的圆片串起来）
# 内框方环：半边 12（内框 24 格）、环粗 8（环心 8、半径 4 的圆片串起来）
# 两条环之间的留空 8 格、环心留空 8 格，中段抬高、环下挖。
RING_STAMP=4      # 单片半径（格）
OUTER_HALF=28
INNER_HALF=12

sculpt() { # x z mode radius amount
    local reply
    reply=$(srv "/worldbox sculpt at $1 $2 $3 $4 $5")
    case "$reply" in
        *捏不了* | *动不了* | *不在沙盘* | *没起来* | *失败*)
            echo "  【捏地形失败】at $1 $2 $3 $4 $5 => $reply" >&2
            ;;
    esac
}

# 沿一条边的中线铺圆片（中心间距 = 圆片直径，刚好接上不留缝），返回调用次数
ring_stamps() { # 半边 half 环心 offset
    local half="$1" offset="$2" t
    # 不用 seq -w：它会给正数补前导零（04/08），bash 算术会按八进制解析
    for ((t = -half; t <= half; t += RING_STAMP * 2)); do
        sculpt "$((HUI_X + t))" "$((HUI_Z + offset))" lower "$RING_STAMP" 32
        sculpt "$((HUI_X + t))" "$((HUI_Z - offset))" lower "$RING_STAMP" 32
        sculpt "$((HUI_X + offset))" "$((HUI_Z + t))" lower "$RING_STAMP" 32
        sculpt "$((HUI_X - offset))" "$((HUI_Z + t))" lower "$RING_STAMP" 32
        sleep 0.3
    done
}

# 把 vhh 变成相机 y：y = 海平面 + vhh / tan(fov/2)
vhh_to_y() { awk -v v="$1" -v s="$SEA_LEVEL" -v t="$TAN_HALF" 'BEGIN{printf "%d", s + v / t}'; }

read_pixel_line() {
    cli '/worldbox view pixel'
    sleep 1
    local log="${VB_RUN_LOG:-build/visual-client.log}"
    if [ ! -f "$log" ]; then
        echo '（客户端日志里还没有像素档位读数）'
        return 0
    fi
    grep -a '像素档位' "$log" | tail -1
}

# 把读数写进 pixel-readings.txt（门禁直接读这份，不碰运行期日志）
record_pixel_line() {
    local label="$1" line="$2"
    printf '%s\t%s\n' "$label" "$line" >>"$OUT/pixel-readings.txt"
    echo "  $label 读数：$line"
}

# 相机到位后等档位到期望值（档位状态机有迟滞，刚 tp 时还在上一档，要多给几帧）
wait_band() { # 期望档位子串
    local want="$1" line i
    for i in 1 2 3 4 5 6; do
        line=$(read_pixel_line)
        if printf '%s' "$line" | grep -q "$want"; then
            return 0
        fi
        echo "  还没到 $want（第 $i 次），等 6 秒"
        sleep 6
    done
    echo "  【警告】等不到 $want" >&2
    return 1
}

shoot_band() { # name camX camZ targetVhh expectedBand
    local name="$1" cx="$2" cz="$3" target="$4" want="$5" y line
    y=$(vhh_to_y "$target")
    echo "== $name：相机 ($cx, $y, $cz) yaw180 pitch90（目标 vhh=$target） =="
    tp "$cx" "$y" "$cz" 180 90
    sleep 8
    if wait_band "$want"; then
        line=$(read_pixel_line)
        record_pixel_line "$name" "$line"
    else
        record_pixel_line "$name" "$(read_pixel_line)"
    fi
    sleep 4
    srv '/worldbox ui hud off'
    srv '/worldbox ui panel off'
    sleep 4
    shot_valid "${name}-clean.png"
    srv '/worldbox ui hud on'
    srv '/worldbox ui panel on'
    sleep 2
}

echo "== 建世界（种子 $SEED，创造） =="
VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
    "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}"
echo
sleep 3

echo "== 进沙盘维度 + 冻结 =="
srv '/execute as @a run worldbox enter'
sleep 5
wait_in_sandbox || true
check_in_sandbox
srv '/gamemode spectator Dev'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'

echo "== 铺三城（中远段要有房子精灵、最远段要能看到它们消失） =="
srv "/worldbox setup three $SEED"
sleep 3
srv '/worldbox ui labels on'
sleep 2

echo "== 捏回字（$((OUTER_HALF * 2))×$((OUTER_HALF * 2)) 外框 + $((INNER_HALF * 2))×$((INNER_HALF * 2)) 内框） =="
: >"$OUT/pixel-readings.txt"
sculpt "$HUI_X" "$HUI_Z" flatten 56 0
sleep 2
sculpt "$HUI_X" "$HUI_Z" raise 56 32
sleep 2
ring_stamps "$OUTER_HALF" 24
ring_stamps "$INNER_HALF" 8
sleep 6
dump_diag '  捏完'

echo "== 档位三连（回字区） =="
shoot_band near-vhh150-huizi "$HUI_X" "$HUI_Z" 150 '近段'
shoot_band mid-vhh320-huizi "$HUI_X" "$HUI_Z" 320 '中远段'
shoot_band far-vhh600-huizi "$HUI_X" "$HUI_Z" 600 '最远段'

echo "== 档位三连（城市区，看精灵开关） =="
shoot_band near-vhh150-city "$CITY_X" "$CITY_Z" 150 '近段'
shoot_band mid-vhh320-city "$CITY_X" "$CITY_Z" 320 '中远段'
shoot_band far-vhh600-city "$CITY_X" "$CITY_Z" 600 '最远段'

echo "== 场景结束，产物 =="
ls -l "$OUT"
if [ -f "$RESAMPLE_FILE" ]; then
    echo "== 有效帧重拍记录 =="
    cat "$RESAMPLE_FILE"
fi
