#!/usr/bin/env bash
# Item 416 云端场景：王座栏 / 联盟图例收成一行 + hover 展开（≤150ms）+ 减少动效回退。
#
# 取证（判据见 item416-collapse-gate.sh）：
#   1. 王座顶栏常态一行（#throne-line：陛下 + 国名 + 纪元 + 在位）；兵/粮/民心收进 #throne-detail。
#   2. hover 王座 → #throne-detail 高度展开（HudReveal 140ms ≤150ms）；数字元素仍在 DOM（item373 兼容）。
#   3. 联盟图层图例默认 3 行（LEGEND_VISIBLE_ROWS=3），多的收进 .wb-legend-extra 并补「+N」。
#   4. hover 图例 → .wb-legend-extra 高度展开、藏掉「+N」。
#   5. /worldbox ui motion off → 王座 / 图例都直达终态（不做缓动）。
#
# 坐标准：prep-item258-854x480.sh（窗口 854×480 + guiScale 1 → GUI 像素 = 窗口像素）。
#
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
trap 'echo "【场景中断】第 $LINENO 行：$BASH_COMMAND" >&2' ERR

VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item416-collapse}"
OUT="${VB_SHOT_DIR:-${2:-docs/debug_shots/cloud-item416}}"
RESULT="${VB_OUT_DIR:-build}/item416-collapse-readings.txt"
AUI_PY="$HERE/../../aui_dom.py"
RUN_ABS="$(cd "${VB_OUT_DIR:-build}" && pwd)"
mkdir -p "$OUT" "$RUN_ABS"
: >"$RESULT"

CITY_LOG="${VB_RUN_LOG:-build/visual-client.log}"
# 日志按 UTF-8 读，读不通再按 GBK 转（云端 UTF-8、本机 Git Bash GBK）——与 item373 同一口径。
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
# 输出一行带 h=/x=/y=/w= 的包围盒（门禁按字段取）
box_line() {
    local tag="$1" b; b="$(box_of "$2")"
    local x y w h; set -- $b; x="${1:-0}"; y="${2:-0}"; w="${3:-0}"; h="${4:-0}"
    note "$tag x=$x y=$y w=$w h=$h"
}
box_of() { aui box "$1" | tr -d '\r\n'; }
move_to() { vb_cmd "/worldbox view ctlhover $1 $2" >/dev/null 2>&1 || true; }

echo "== 建世界（种子 $SEED，创造） =="
VB_HTTP_TIMEOUT=300 vb_post /api/game/create "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}" >/dev/null
sleep 3

echo "== 进沙盘 =="
srv '/execute as @a run worldbox enter'
sleep 5
wait_in_sandbox || true
check_in_sandbox
srv '/gamemode spectator Dev'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'

echo "== 真开局 + 落子（玩家王座 #1） =="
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
        if [ "$(count_log '投部落成功')" -gt "$before" ]; then PLACED=1; data place_coord "$1 $2"; break 2; fi
        sleep 0.5
    done
done
[ "$PLACED" = 1 ] || { fail '落子全部候选都被拦'; note 'scene-result=FAIL(unplaced)'; exit 1; }
wait_log '对局阶段 -> RUNNING' 20 || true
data phase_running "$(last_log '对局阶段 -> RUNNING')"
srv '/worldbox speed 0'

echo "== 造 8 个新王国（id 从日志抠，不写死） =="
IDS=''
for i in 1 2 3 4 5 6 7 8; do
    srv "/worldbox sim polity new 盟国$i"
    sleep 0.6
    # 回话形如「新建王国 #5 盟国1（旗色 #006600）」——只能从「新建王国 #N」里取 N，
    # 直接 grep '#[0-9]+' 会把旗色当成编号（第一次跑就是这么把 sim stance 打到 006600 上的）。
    id=$(last_log '\[worldbox\] sim polity new' | sed -nE 's/.*新建王国 #([0-9]+).*/\1/p' | tail -1)
    [ -n "$id" ] || fail "第 $i 个新王国没有解析到编号：$(last_log '\[worldbox\] sim polity new')"
    IDS="$IDS $id"
    note "  新王国 #$id"
done
set -- $IDS
if [ "$#" -lt 8 ]; then fail "新王国不足 8 个（$IDS）"; fi

echo "== 摆 4 条互不相交的盟（每盟一行 → 图例 4 行 > 3） =="
A=$1; B=$2; C=$3; D=$4; E=$5; F=$6; G=$7; Hh=$8
# 回话里 count=1 才算成了：count=0 说明编号不存在，图例就不会超过 3 行。
STANCE_OK=0
for pair in "$A $B" "$C $D" "$E $F" "$G $Hh"; do
    set -- $pair
    r=$(vb_server_cmd "/worldbox sim stance $1 $2 alliance")
    note "> sim stance $1 $2 alliance => $r"
    case "$r" in *'count=1'*) STANCE_OK=$((STANCE_OK + 1)) ;; esac
done
data alliances_formed "$STANCE_OK"
[ "$STANCE_OK" -eq 4 ] || fail "只摆成 $STANCE_OK/4 条盟，图例不会超过 3 行"
srv '/worldbox sim tick 1'
sleep 3
log_text | grep -a 'sim stance' | tail -4 | sed 's/^/    /' | tee -a "$RESULT"

# ------------------------------------------------------------ 1 王座顶栏：常态一行
echo "== 1 王座顶栏常态一行 =="
srv '/worldbox ui hud on'
srv '/worldbox ui panel off'
srv '/worldbox ui labels off'
srv '/worldbox sim speed 0'
srv '/worldbox sim tick 1'
sleep 2
box_line 'throne collapsed box' '#wb-throne'
box_line 'throne detail collapsed' '#throne-detail'
DL=$(box_of '#throne-detail' | awk '{print $4}')
note "throne detail collapsed height h=${DL:-0}"
data dom "troops=$(aui text '#throne-troops' | tr -d '\r\n') food=$(aui text '#throne-food' | tr -d '\r\n') mood=$(aui text '#throne-mood' | tr -d '\r\n') nation=$(aui text '#throne-nation' | tr -d '\r\n')"
data throne_num_count "$(aui textall '.wb-throne-num' | grep -c . || true)"
shot_valid 01-throne-collapsed.png

# hover 王座 → 明细展开（140ms，等 300ms 拍满）
echo "== 1b hover 王座 → 明细展开 =="
THRONE=$(box_of '#wb-throne')
if [ -n "$THRONE" ]; then
    set -- $THRONE
    hx=$(awk -v x="$1" -v w="$3" 'BEGIN{printf "%d", x+w/2}')
    hy=$(awk -v y="$2" -v h="$4" 'BEGIN{printf "%d", y+8}')
    move_to "$hx" "$hy"
    sleep 0.4
fi
box_line 'throne detail expanded' '#throne-detail'
EX=$(box_of '#throne-detail' | awk '{print $4}')
note "throne detail expanded height h=${EX:-0}"
shot_valid 02-throne-expanded.png
cli '/worldbox view ctlhover off'
sleep 0.4

# ------------------------------------------------------------ 2 联盟图层图例：默认 3 行 +N
echo "== 2 联盟图层图例默认 3 行 +N =="
srv '/worldbox ui hud off'
srv '/worldbox ui panel off'
srv '/worldbox ui labels off'
cli '/worldbox view maplayer alliance'
srv '/worldbox ui hud on'
srv '/worldbox sim speed 0'
srv '/worldbox sim tick 1'
sleep 3
data legend_rows "$(aui textall '.wb-legend-row' | grep -c . || true)"
data legend_more_text "$(aui text '.wb-legend-more' | tr -d '\r\n')"
box_line 'legend extra collapsed' '.wb-legend-extra'
note "legend more text text=$(aui text '.wb-legend-more' | tr -d '\r\n')"
shot_valid 03-legend-more.png

# hover 图例 → 溢出区展开、藏掉 +N
echo "== 2b hover 图例 → 溢出区展开 =="
LEG=$(box_of '#wb-layer-legend')
if [ -n "$LEG" ]; then
    set -- $LEG
    lx=$(awk -v x="$1" -v w="$3" 'BEGIN{printf "%d", x+w/2}')
    ly=$(awk -v y="$2" -v h="$4" 'BEGIN{printf "%d", y+h-6}')
    move_to "$lx" "$ly"
    sleep 0.4
fi
box_line 'legend extra expanded' '.wb-legend-extra'
note "legend expanded height h=$(box_of '.wb-legend-extra' | awk '{print $4}')"
note "legend more text (hover) text=$(aui text '.wb-legend-more' | tr -d '\r\n')"
shot_valid 04-legend-expanded.png
cli '/worldbox view ctlhover off'
sleep 0.4

# ------------------------------------------------------------ 3 减少动效回退（直达终态）
echo "== 3 减少动效回退 =="
cli '/worldbox ui motion off'
srv '/worldbox sim speed 0'
srv '/worldbox ui hud on'
srv '/worldbox sim tick 1'
sleep 2
if [ -n "$THRONE" ]; then
    set -- $THRONE
    move_to "$(awk -v x="$1" -v w="$3" 'BEGIN{printf "%d", x+w/2}')" "$(awk -v y="$2" -v h="$4" 'BEGIN{printf "%d", y+8}')"
    sleep 0.2
fi
box_line 'throne detail motion-off' '#throne-detail'
note "motion-off throne height h=$(box_of '#throne-detail' | awk '{print $4}')"
data motion_off "throne=$(box_of '#throne-detail' | awk '{print $4}')"
shot_valid 05-motion-off.png
cli '/worldbox view ctlhover off'

# 收尾：图层回默认、HUD / 动效复原
cli '/worldbox view maplayer kingdom'
cli '/worldbox ui motion on'
srv '/worldbox ui hud on'
srv '/worldbox ui panel on'
srv '/worldbox ui labels on'
srv '/worldbox sim speed 1'

note "== 场景结束：图与读数在 $OUT =="
ls -1 "$OUT" | sed 's/^/    /'
