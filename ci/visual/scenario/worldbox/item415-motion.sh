#!/usr/bin/env bash
# Item 415 云端场景：王座明细 hover 展开的「正常动效 vs 减少动效」视觉对比取证。
#
# 取证（判据见 item415-motion-gate.sh）：
#   1. 正常模式（/worldbox ui motion on）：王座明细 hover 展开走 HudReveal 140ms（≤150ms）。
#      探针 motionhold mid 把进度钉在 0.5 → 拍到「展开中」中间帧，证明动效确有过渡而非瞬变。
#   2. 正常模式：motionhold off 后从 0.5 续跑到满态（展开完成）；移开指针自然收拢到 0。
#   3. 减少动效模式（/worldbox ui motion off）：同一次 hover + motionhold mid 请求下明细直接满态，
#      中间帧不存在——证明 0ms 直达终态回退；body 挂 wb-reduce-motion 类。
#
# 坐标准：prep-item258-854x480.sh（窗口 854×480 + guiScale 1 → GUI 像素 = 窗口像素）。
# 说明：AUI CSS transition 在本客户端不动，展开由 HudReveal 每 tick 写内联样式；140ms 过渡在
#   50ms/tick 下只有约 50ms 稳定窗口，外部精确命中不可靠，故用 motionhold 探针钉死中间帧。

set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"
. "$HERE/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
trap 'echo "【场景中断】第 $LINENO 行：$BASH_COMMAND" >&2' ERR

VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item415-motion}"
OUT="${VB_SHOT_DIR:-${2:-docs/debug_shots/cloud-item415}}"
RESULT="${VB_OUT_DIR:-build}/item415-motion-readings.txt"
AUI_PY="$HERE/../../aui_dom.py"
RUN_ABS="$(cd "${VB_OUT_DIR:-build}" && pwd)"
mkdir -p "$OUT" "$RUN_ABS"
: >"$RESULT"

CITY_LOG="${VB_RUN_LOG:-build/visual-client.log}"
# 日志按 UTF-8 读，读不通再按 GBK 转——与 item373 / item416 同一口径。
log_text() {
    [ -f "$CITY_LOG" ] || return 0
    if iconv -f UTF-8 -t UTF-8 "$CITY_LOG" >/dev/null 2>&1; then cat "$CITY_LOG"
    elif iconv -f GBK -t UTF-8 "$CITY_LOG" 2>/dev/null; then :
    else cat "$CITY_LOG" 2>/dev/null; fi
}
count_log() { log_text 2>/dev/null | grep -ac -- "$1" || true; }
last_log()  { log_text 2>/dev/null | grep -a -- "$1" | tail -1; }
wait_log()  { local pat="$1" to="${2:-60}" t=0; while [ "$t" -lt "$to" ]; do log_text 2>/dev/null | grep -aq -- "$pat" && return 0; sleep 1; t=$((t+1)); done; return 1; }
aui() { python3 "$AUI_PY" "$@" 2>/dev/null; }

note() { printf '%s\n' "$*" | tee -a "$RESULT"; }
fail() { printf '【FAIL】%s\n' "$*" | tee -a "$RESULT" >&2; }
data() { local v="${2:-}"; v="${v//$'\r'/}"; v="${v//$'\n'/ }"; printf 'DATA %s=%s\n' "$1" "$v" | tee -a "$RESULT"; }
box_line() {
    local tag="$1" b; b="$(box_of "$2")"
    local x y w h; set -- $b; x="${1:-0}"; y="${2:-0}"; w="${3:-0}"; h="${4:-0}"
    note "$tag x=$x y=$y w=$w h=$h"
}
box_of() { aui box "$1" | tr -d '\r\n'; }
move_to() { vb_cmd "/worldbox view ctlhover $1 $2" >/dev/null 2>&1 || true; }
# 王座顶栏中心 hover：#wb-throne 几何取中心、贴顶 8px（与 item416 同法）。
throne_hover() {
    local b; b="$(box_of '#wb-throne')"; [ -n "$b" ] || return 1
    set -- $b
    local hx hy
    hx=$(awk -v x="$1" -v w="$3" 'BEGIN{printf "%d", x+w/2}')
    hy=$(awk -v y="$2" -v h="$4" 'BEGIN{printf "%d", y+8}')
    move_to "$hx" "$hy"
}
throne_unhover() { vb_cmd "/worldbox view ctlhover off" >/dev/null 2>&1 || true; }
# body 类回读：减少动效模式应含 wb-reduce-motion（CSS 令牌归零挂在这个类上）。
body_reduce_present() { aui attrs 'body' 2>/dev/null | grep -o 'wb-reduce-motion' | head -1; }

echo "== 建世界（种子 $SEED，创造） =="
VB_HTTP_TIMEOUT=300 vb_post /api/game/create "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}" >/dev/null
sleep 3

echo "== 进沙盘 =="
srv '/execute as @a run worldbox enter'
sleep 5
wait_in_sandbox || true
check_in_sandbox srv '/gamemode spectator Dev'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'

echo "== 真开局 + 落子（玩家王座） =="
srv '/worldbox game rule wildAiPolities 3'
srv '/worldbox game rule aiCanDeclareWarOnPlayer false'
srv '/worldbox game start'
PLACED=0
for xy in "512 512" "540 512" "484 512" "512 540" "512 484" "544 544" "480 480" "576 512" "448 512" "512 576" "448 448" "576 576"; do
    set -- $xy
    before=$(count_log '投部落成功')
    reply=$(vb_server_cmd "/execute as @a run worldbox game place $1 $2")
    note "> game place $1 $2 => $reply"
    for _ in $(seq 1 24); do
        if [ "$(count_log '投部落成功')" -gt "$before" ]; then
            PLACED=1; data place_coord "$1 $2"; break 2
        fi
        sleep 0.5
    done
done
[ "$PLACED" = 1 ] || { fail '落子全部候选都被拦'; note 'scene-result=FAIL(unplaced)'; exit 1; }
wait_log '对局阶段 -> RUNNING' 20 || true
data phase_running "$(last_log '对局阶段 -> RUNNING')"
srv '/worldbox speed 0'

echo "== HUD 准备：只留王座栏，面板/标签关掉，速度归零 =="
srv '/worldbox ui hud on'
srv '/worldbox ui panel off'
srv '/worldbox ui labels off'
srv '/worldbox sim speed 0'
srv '/worldbox sim tick 1'
cli '/worldbox ui motion on'
cli '/worldbox ui motionhold off'
sleep 2
data body_class_normal "$(body_reduce_present)"

# ------------------------------------------------------------ 正常模式
echo "== 正常模式：收起态（不 hover） =="
throne_unhover
sleep 0.5
box_line 'normal collapsed' '#throne-detail'
shot_valid 01-normal-collapsed.png

echo "== 正常模式：展开中（motionhold mid = 0.5） =="
cli '/worldbox ui motionhold mid'
throne_hover
sleep 0.6
box_line 'normal mid' '#throne-detail'
shot_valid 02-normal-mid.png

echo "== 正常模式：展开完成（解除冻结，从 0.5 续跑到满态） =="
cli '/worldbox ui motionhold off'
sleep 0.8
box_line 'normal expanded' '#throne-detail'
shot_valid 03-normal-expanded.png
throne_unhover
sleep 0.5

# ------------------------------------------------------------ 减少动效模式
echo "== 减少动效：同一次 hover + motionhold mid 直达满态 =="
cli '/worldbox ui motion off'
srv '/worldbox sim tick 1'
sleep 1
data body_class_reduced "$(body_reduce_present)"
cli '/worldbox ui motionhold mid'
throne_hover
sleep 0.6
box_line 'reduced hover' '#throne-detail'
shot_valid 04-reduced-hover.png

echo "== 减少动效：移开指针直达 0（无中间帧） =="
throne_unhover
sleep 0.6
box_line 'reduced collapsed' '#throne-detail'
shot_valid 05-reduced-collapsed.png

# 收尾：动效 / 探针 / HUD 复原
cli '/worldbox ui motionhold off'
cli '/worldbox ui motion on'
srv '/worldbox ui hud on'
srv '/worldbox ui panel on'
srv '/worldbox ui labels on'
srv '/worldbox sim speed 1'

note "== 场景结束：图与读数在 $OUT =="
ls -1 "$OUT" | sed 's/^/    /'