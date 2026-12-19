#!/usr/bin/env bash
# worldbox 场景：Item 437 中远段(MID) 世界锁死画布在俯瞰倾角下的对照。
#
# MID 像素档 vhh=280：世界锁死画布负责把屏幕像素按相机 yaw + pitch 映回地图。
# 默认配置 overviewTiltPitch=15 / overviewTiltYaw=-10 时，相机被 trap 到俯仰 75° / 偏航 170°；
# 热重载为 0 / 0 后回到正俯 90° / 180°，拍两张对照图检验画布随倾角映射（不错位、明显不同）。
#
# 产物：overview-tilt-mid-default.png / overview-tilt-mid-zero.png / tilt-readings.txt
# 用法：ci/visual/scenario/worldbox/overview-tilt-mid.sh [输出目录]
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
OUT="${OUT_ARG:-${VB_SHOT_DIR:-docs/debug_shots/overview-tilt-mid}}"
mkdir -p "$OUT"
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-overview-tilt-mid}"
LOG="${VB_RUN_LOG:-build/visual-client.log}"
RUN_DIR="${VB_RUN_DIR:-run}"
CFG="$RUN_DIR/config/worldbox-common.toml"
VHH=280
CAM_X=512
CAM_Z=512
CAM_Y=$(vhh_to_y "$VHH")
WANT_BAND='中远段(MID)'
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

fx_enter_world "$WORLD" "$SEED"

# 远景装饰层（网格/城牌）是异步刷的：没静止就拍，会把「半成品网格」算进两图差异，
# 同参数一次 28 一次 23 的漂移就是这么来的。项目口径：pending=0 且 busy=false 才允许截图。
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

srv_ok() { # 同 srv，但**判成功**：mc.runCommand 成功回 {"ok":true,…}，失败是 ok:false / 空 / 错误体。
    # 「世界冻住了」这种判据前提必须走这条 —— 光打日志不看 ok，会把「/tick freeze 没生效」当成冻住了。
    local r
    r=$(vb_server_cmd "$1")
    echo "  > [ok?] $1  =>  $r"
    case "$r" in *'"ok":true'*) return 0 ;; esac
    return 1
}

# 冻世界 / 解冻：解冻要**确认**真解冻（回 ok=true），没回就重试三次。口径同 god-panel.sh。
freeze_world() {
    if srv_ok '/tick freeze'; then
        sleep 2
        echo "  冻结世界：tick=frozen" | tee -a "$READINGS"
        return 0
    fi
    echo "  【失败】冻结：/tick freeze 没回 ok，这一张不许当落定帧" | tee -a "$READINGS"
    return 1
}

thaw_world() {
    local i=0
    while [ "$i" -lt 3 ]; do
        if srv_ok '/tick unfreeze'; then
            sleep 1
            echo "  解冻世界：tick=unfrozen" | tee -a "$READINGS"
            return 0
        fi
        i=$((i + 1))
        sleep 1
    done
    echo "  【失败】解冻没确认（/tick unfreeze 三次都没回 ok）：世界可能还冻着" | tee -a "$READINGS"
    return 1
}

diff_mean() { # <a.png> <b.png> → stdout 只打纯数字；算不出来返回非零（原因走 stderr）
    local out
    # 用 $PY 而不是写死 python3：three-cities.sh 在 runner 上没有 python3 时会退回 python，
    # 写死 python3 会让每一轮都「算不出」，落定判据永远判不过（实测踩过：连拍 20 轮帧字节全同却测不出）。
    if ! out=$("$PY" "$STATS_PY" --diff "$1" "$2" 2>&1); then
        printf 'diff_mean 算不出（%s vs %s）：%s\n' "$1" "$2" "$(printf '%s' "$out" | head -1)" >&2
        return 1
    fi
    out=$(printf '%s' "$out" | sed -n 's/^mean_abs_diff=\([0-9.]*\).*/\1/p')
    case "$out" in
        ''|*[!0-9.]*) printf 'diff_mean 读数不可解析（%s）：%s\n' "$1 vs $2" "$out" >&2; return 1 ;;
    esac
    printf '%s' "$out"
}

# 连拍两张、两帧差 <=0.01 才算画面落定，落定那张才进门禁。
# 为什么这张图必须走这条：MID 档一格投影只有 0.853px，倾角带来的错位本来就小，
# 而世界没落定时的「半成品远景」噪声实测 mean_abs≈23（归一化 0.09），跟倾角信号同一量级 ——
# 不冻住不落定就拍，门禁量到的是噪声不是倾角。
shot_settled() { # 名字（带 .png 后缀；vb_shot 按给定的字面路径落盘，不会自己补后缀）
    local name="$1" stem="${1%.png}" i=0 d
    shot_valid "$stem-try0.png" || return 1
    while [ "$i" -lt 20 ]; do
        sleep 1
        shot_valid "$stem-try1.png" || return 1
        if d=$(diff_mean "$OUT/$stem-try0.png" "$OUT/$stem-try1.png") && \
           awk -v x="$d" 'BEGIN{exit !(x+0 <= 0.01)}'; then
            mv -f "$OUT/$stem-try1.png" "$OUT/$name"
            rm -f "$OUT/$stem-try0.png"
            echo "  落定 $name（连拍差 $d，第 $((i + 1)) 轮）" | tee -a "$READINGS"
            return 0
        fi
        mv -f "$OUT/$stem-try1.png" "$OUT/$stem-try0.png"
        i=$((i + 1))
    done
    echo "  【失败】$name 连拍 20 轮都没落定（最后一轮差 ${d:-测不出}），画面不可比，不进门禁" | tee -a "$READINGS"
    rm -f "$OUT/$stem-try0.png" "$OUT/$stem-try1.png"
    return 1
}

echo "== 相机到棋盘中心 (512,$CAM_Y,512) yaw180 pitch90 vhh=$VHH（MID） =="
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
freeze_world || exit 1
shot_settled overview-tilt-mid-default.png || { thaw_world; exit 1; }
thaw_world || exit 1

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
freeze_world || exit 1
shot_settled overview-tilt-mid-zero.png || { thaw_world; exit 1; }
thaw_world || exit 1

fx_ui_show
echo "== 场景结束，产物 =="
ls -l "$OUT"