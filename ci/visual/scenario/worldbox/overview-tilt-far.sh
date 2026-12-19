#!/usr/bin/env bash
# worldbox 场景：Item 437 最远段(FAR) 世界锁死画布在俯瞰倾角下的对照。
#
# FAR 像素档 vhh=436：世界锁死画布负责把屏幕像素按相机 yaw + pitch 映回地图。
# 默认配置 overviewTiltPitch=15 / overviewTiltYaw=-10 时，相机被 trap 到俯仰 75° / 偏航 170°；
# 热重载为 0 / 0 后回到正俯 90° / 180°，拍两张对照图检验画布随倾角映射（不错位、明显不同）。
#
# 产物：overview-tilt-far-default.png / overview-tilt-far-zero.png / tilt-readings.txt
# 用法：ci/visual/scenario/worldbox/overview-tilt-far.sh [输出目录]
set -uo pipefail

. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
export VB_SCENE_LIB_ONLY=1
# shellcheck source=three-cities.sh
. "$HERE/three-cities.sh"
# shellcheck source=fx-common.sh
. "$HERE/fx-common.sh"

OUT_ARG=""
case "${1:-}" in
    en_us|zh_cn) ;;
    "") ;;
    *) OUT_ARG="$1" ;;
esac
OUT="${OUT_ARG:-${VB_SHOT_DIR:-docs/debug_shots/overview-tilt-far}}"
mkdir -p "$OUT"
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-overview-tilt-far}"
LOG="${VB_RUN_LOG:-build/visual-client.log}"
RUN_DIR="${VB_RUN_DIR:-run}"
CFG="$RUN_DIR/config/worldbox-common.toml"
VHH=436
CAM_X=512
CAM_Z=512
CAM_Y=$(vhh_to_y "$VHH")
WANT_BAND='最远段(FAR)'
READINGS="$OUT/tilt-readings.txt"

set_tilt() { # pitch yaw
    local pitch="$1" yaw="$2"
    if [ ! -f "$CFG" ]; then
        echo "【配置缺失】$CFG（客户端起来之后才会有，重跑一次）" >&2
        return 1
    fi
    cp "$CFG" "$CFG.bak"
    echo "  写 $CFG：overviewTiltPitch=$pitch overviewTiltYaw=$yaw"
    python3 "$HERE/set-tilt-config.py" "$CFG" "$pitch" "$yaw" "$READINGS"
}

read_pixel_line() {
    cli '/worldbox view pixel'
    sleep 1
    if [ ! -f "$LOG" ]; then
        echo '（客户端日志里还没有像素档位读数）'
        return 0
    fi
    grep -a '像素档位' "$LOG" | tail -1
}

wait_band() { # 期望档位子串
    local want="$1" line i
    for i in 1 2 3 4 5 6; do
        line=$(read_pixel_line)
        if printf '%s' "$line" | grep -q "$want" && printf '%s' "$line" | grep -q '世界锁死=是'; then
            return 0
        fi
        echo "  还没到 $want（第 $i 次），等 6 秒"
        sleep 6
    done
    echo "  【警告】等不到 $want（含世界锁死=是）" >&2
    return 1
}

# 远景装饰层（网格/城牌）是异步刷的：没静止就拍，会把「半成品网格」算进两图差异。
# 项目口径：pending=0 且 busy=false 才允许截图（与 god-panel 场景同一套 far status）。
wait_far_idle() { # 超时秒
    local limit="${1:-180}" i before line pending busy
    for ((i = 0; i < limit; i += 3)); do
        before=$(wc -l < "$LOG" 2>/dev/null || echo 0)
        srv '/worldbox far status' >/dev/null 2>&1
        sleep 3
        line=$(tail -n +$((before + 1)) "$LOG" | grep -a '\[worldbox\] far status: ' | tail -1)
        pending=$(printf '%s' "$line" | grep -o '"pending":[^,}]*' | cut -d: -f2 | tr -d ' ')
        busy=$(printf '%s' "$line" | grep -o '"busy":[^,}]*' | cut -d: -f2 | tr -d ' ')
        if [ "$pending" = "0" ] && [ "$busy" = "false" ]; then
            echo "  远景静止：$line" | tee -a "$READINGS"
            return 0
        fi
    done
    echo "  【警告】${limit} 秒内等不到远景静止（最后：${line:-无}）" | tee -a "$READINGS"
    return 1
}

set_fml_window() { # <w> <h>
    local w="$1" h="$2" cfg="$RUN_DIR/config/fml.toml"
    mkdir -p "$(dirname "$cfg")"
    if [ -f "$cfg" ]; then
        sed -i -E "s/^earlyWindowWidth[[:space:]]*=.*/earlyWindowWidth = $w/" "$cfg"
        sed -i -E "s/^earlyWindowHeight[[:space:]]*=.*/earlyWindowHeight = $h/" "$cfg"
        grep -q '^earlyWindowWidth' "$cfg" || printf 'earlyWindowWidth = %s\n' "$w" >>"$cfg"
        grep -q '^earlyWindowHeight' "$cfg" || printf 'earlyWindowHeight = %s\n' "$h" >>"$cfg"
    else
        printf 'earlyWindowWidth = %s\nearlyWindowHeight = %s\n' "$w" "$h" >"$cfg"
    fi
    echo "  fml.toml 窗口 $(grep -E '^(earlyWindowWidth|earlyWindowHeight)' "$cfg" | tr '\n' ' ')"
}
restart_client_for_window() {
    # 换窗口必须重启客户端；client.sh stop 会连 Xvfb 一起杀，所以先 unset。
    unset VB_XVFB_PID
    bash "$HERE/../../client.sh" stop || true
    sleep 2
    bash "$HERE/../../client.sh" start || echo "  【警告】客户端重启失败" >&2
    sleep 3
}
# FAR 档板宽占屏比受 854x480 窗口限制，抬到 854x720 让 1024 棋盘几乎占满，均值更稳。
set_fml_window 854 720
restart_client_for_window

fx_enter_world "$WORLD" "$SEED"

echo "== 相机到棋盘中心 (512,$CAM_Y,512) yaw180 pitch90 vhh=$VHH（FAR） =="
tp "$CAM_X" "$CAM_Y" "$CAM_Z" 180 90
sleep 12
wait_band "$WANT_BAND" || true
line=$(read_pixel_line)
printf '像素档位\t%s\n' "$line" | tee -a "$READINGS"
dump_diag "  机位" | tee -a "$READINGS"
wait_server_idle || exit 1

fx_ui_hide

echo "== 默认配置（应为 15 / -10） =="
grep -a "overviewTilt" "$CFG" | tee -a "$READINGS"

echo "== 拍默认倾角（pitch 15 / yaw -10） =="
wait_far_idle 180 || true
shot_valid overview-tilt-far-default.png

echo "== 热重载：倾角 0 / 0 =="
set_tilt 0.0 0.0 || exit 1

reload_ok=0
for i in $(seq 1 60); do
    if grep -aq "pitch 75.0→90.0" "$LOG"; then
        echo "  热重载生效（第 ${i} 次探测，约 $((i * 3)) 秒）" | tee -a "$READINGS"
        reload_ok=1
        break
    fi
    sleep 3
done
if [ "$reload_ok" != 1 ]; then
    echo "  【警告】180 秒内没等到热重载生效（trap 日志里没有 pitch 75.0→90.0）" | tee -a "$READINGS"
fi
wait_band "$WANT_BAND" || true
line=$(read_pixel_line)
printf '像素档位\t%s\n' "$line" | tee -a "$READINGS"
grep -a "trap 俯瞰段" "$LOG" | tail -2 | tee -a "$READINGS"
dump_diag "  热重载后" | tee -a "$READINGS"

echo "== 拍倾角 0 =="
wait_far_idle 180 || true
shot_valid overview-tilt-far-zero.png

fx_ui_show
echo "== 场景结束，产物 =="
ls -l "$OUT"
