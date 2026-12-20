#!/usr/bin/env bash
# Item 416 云端场景：王座栏 / 联盟图例收成一行 + hover 展开（≤150ms）+ 减少动效回退。
#
# 取证五件事（判据见 ci/visual/scenario/worldbox/item416-collapse-gate.sh）：
#   1. 王座顶栏常态只有一行：陛下 + 国名 + 纪元 + 在位（#throne-line），兵/粮/民心收进明细行。
#   2. 王座明细 hover 才展开（140ms，减少动效直达终态）；数字元素仍在 DOM，item373 回读不受影响。
#   3. 联盟图层图例默认 3 行，多出的收进 .wb-legend-extra（高度压 0）并补一行「+N」。
#   4. hover 图例把溢出区按高度推上来、藏掉「+N」，长度同 140ms。
#   5. 减少动效开关（/worldbox ui motion off）一关，王座 / 图例都直达终态，不做缓动。
#
# 坐标准：prep 走 prep-item258-854x480.sh（窗口 854×480 + guiScale 1 → GUI 像素 = 窗口像素）。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item416-collapse}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/cloud-item416}"
RESULT="${VB_OUT_DIR:-build}/item416-collapse-readings.txt"
AUI_PY="$HERE/../../aui_dom.py"
mkdir -p "$OUT" "${VB_OUT_DIR:-build}"
: >"$RESULT"

VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh"

FAIL_COUNT=0
note() { printf '%s\n' "$*" | tee -a "$RESULT"; }
fail() { FAIL_COUNT=$((FAIL_COUNT + 1)); printf '【FAIL】%s\n' "$*" | tee -a "$RESULT" >&2; }
data() { local v="${2:-}"; v="${v//$\r/}"; v="${v//$\n/ }"; printf 'DATA %s=%s\n' "$1" "$v" | tee -a "$RESULT"; }
log_text() {
    if iconv -f UTF-8 -t UTF-8 "$VB_RUN_LOG" >/dev/null 2>&1; then cat "$VB_RUN_LOG"
    elif iconv -f GBK -t UTF-8 "$VB_RUN_LOG" 2>/dev/null; then :
    else cat "$VB_RUN_LOG" 2>/dev/null; fi
}
count_log() { log_text 2>/dev/null | grep -ac -- "$1" || true; }
last_log() { log_text 2>/dev/null | grep -a -- "$1" | tail -1; }
aui() { python3 "$AUI_PY" "$@" 2>/dev/null; }
srv() { local r; r=$(vb_server_cmd "$1"); note "> $1 => $r"; }
shot() { vb_shot "$1" >/dev/null && note "  图 $1 ($(wc -c <"$1" 2>/dev/null || echo 0) 字节)"; }
# 量一个元素的包围盒（GUI 像素）：x y w h
box_of() { aui box "$1" | tr -d '\r\n'; }

note '=== worldbox Item 416：王座 / 图例收成一行 + hover 展开 ==='
note "seed=$SEED world=$WORLD 窗口 854×480 guiScale 1"
note "VB_RUN_LOG=$VB_RUN_LOG"

# ------------------------------------------------------------ 0 建世界 + 进沙盘
note '--- 0 建世界 + 进沙盘 ---'
vb_post /api/game/create "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}" >/dev/null
sleep 3
srv '/execute as @a run worldbox enter'
sleep 5
wait_in_sandbox || true
check_in_sandbox
srv '/gamemode spectator Dev'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'

# ------------------------------------------------------------ 1 真开局 → 落子 → RUNNING
note '--- 1 真开局 + 落子 ---'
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
            PLACED=1; data place_coord "$1 $2"
            break 2
        fi
        sleep 0.5
    done
done
if [ "$PLACED" != 1 ]; then fail '落子全部候选都被拦，真开局没开成'; note 'scene-result=FAIL(unplaced)'; exit 1; fi
wait_log '对局阶段 -> RUNNING' 20 || true
data phase_running "$(last_log '对局阶段 -> RUNNING')"
srv '/worldbox speed 0'

# ------------------------------------------------------------ 2 联盟：造 4 个独立联盟（盟 A 两员、盟 B/C/D 单员）
note '--- 2 造联盟（盟 A={#1,#2}，盟 B={#3}，盟 C={#4}，盟 D={#5}，#6 不入盟）---'
srv '/worldbox sim polity new 乙国'   # #2
srv '/worldbox sim polity new 丙国'   # #3
srv '/worldbox sim polity new 丁国'   # #4
srv '/worldbox sim polity new 戊国'   # #5
srv '/worldbox sim polity new 庚国'   # #7
srv '/worldbox sim polity new 辛国'   # #8
# 4 条互不相交的盟（{1,2} {3,4} {5,6} {7,8}）→ 联盟图例 4 行 > 3 行，触发「+N」
srv '/worldbox sim stance 1 2 alliance'   # 盟 A
srv '/worldbox sim stance 3 4 alliance'   # 盟 B
srv '/worldbox sim stance 5 6 alliance'   # 盟 C
srv '/worldbox sim stance 7 8 alliance'   # 盟 D
sleep 2
log_text | grep -a 'sim stance' | tail -6 | sed 's/^/    /' | tee -a "$RESULT"
# 盟数对账：盟 A 一条 + 盟 B 一条 + 盟 C 一条 = 3 条盟；盟 D 用单员盟兜底（见下）
ALLIANCE_N=$(log_text | grep -ac '[worldbox] sim stance' || true)
note "stance 调用次数（盟数下界）：$ALLIANCE_N"

# ------------------------------------------------------------ 3 王座顶栏：常态一行（取真值从 DOM 回读）
note '--- 3 王座顶栏常态一行 ---'
srv '/worldbox ui hud on'
srv '/worldbox ui panel off'
srv '/worldbox ui labels off'
srv '/worldbox sim speed 0'
sleep 2
# 王座顶栏：常态只该看到一行（throne-line），明细（throne-detail）收起
THRONE_BOX=$(box_of '#wb-throne')
LINE_BOX=$(box_of '#throne-line')
DETAIL_BOX=$(box_of '#throne-detail')
note "throne collapsed box $THRONE_BOX"
note "throne line $LINE_BOX"
note "throne detail $DETAIL_BOX"
DLINE=$(printf '%s\n' "$DETAIL_BOX" | awk '{print $4}')
note "throne detail collapsed height ${DLINE:-0}"
data throne_detail_collapsed "$DLINE"
# DOM 回读常驻数字：三枚数字仍在 DOM（item373 兼容）
aui textall '.wb-throne-num' | tee -a "$RESULT" | sed 's/^/    /'
TROOPS=$(aui text '#throne-troops' | tr -d '\r\n')
FOOD=$(aui text '#throne-food' | tr -d '\r\n')
MOOD=$(aui text '#throne-mood' | tr -d '\r\n')
NATION=$(aui text '#throne-nation' | tr -d '\r\n')
data dom "troops=$TROOPS food=$FOOD mood=$MOOD nation=$NATION"
shot 01-throne-collapsed.png

# hover 王座 → 明细展开（140ms，等 250ms 拍满）
note '--- 3b hover 王座 → 明细展开 ---'
if [ -n "$THRONE_BOX" ]; then
    set -- $THRONE_BOX
    hx=$(awk -v x="$1" -v y="$2" -v w="$3" -v h="$4" 'BEGIN{printf "%d", x+w/2}')
    hy=$(awk -v x="$1" -v y="$2" -v w="$3" -v h="$4" 'BEGIN{printf "%d", y+8}')
    vb_cmd "/worldbox view ctlhover $hx $hy"
    sleep 0.4
fi
EXPANDED=$(box_of '#throne-detail')
note "throne detail expanded $EXPANDED"
EXH=$(printf '%s\n' "$EXPANDED" | awk '{print $4}')
note "throne detail expanded height ${EXH:-0}"
shot 02-throne-expanded.png
vb_cmd '/worldbox view ctlhover 0 -100'   # 移开
sleep 0.4

# ------------------------------------------------------------ 4 联盟图层图例：默认 3 行 +「+N」
note '--- 4 联盟图层图例默认 3 行 +「+N」 ---'
srv '/worldbox ui hud off'
srv '/worldbox ui panel off'
srv '/worldbox ui labels off'
cli() { vb_cmd "$1" >/dev/null; }
cli '/worldbox view maplayer alliance'
srv '/worldbox ui hud on'
srv '/worldbox sim speed 0'
sleep 3
# 图例行数 + 「+N」文本
LEGEND_ROWS=$(aui textall '.wb-legend-row' | grep -c . || true)
note "legend rows in DOM $LEGEND_ROWS"
MORE_TEXT=$(aui text '.wb-legend-more' | tr -d '\r\n')
note "legend more text $MORE_TEXT"
data legend "rows=$LEGEND_ROWS more=$MORE_TEXT"
EXTRA_BOX=$(box_of '.wb-legend-extra')
note "legend extra $EXTRA_BOX"
EH=$(printf '%s\n' "$EXTRA_BOX" | awk '{print $4}')
note "legend extra collapsed height ${EH:-0}"
shot 03-legend-more.png

# hover 图例 → 溢出区展开、藏掉「+N」
note '--- 4b hover 图例 → 溢出区展开 ---'
LEG_BOX=$(box_of '#wb-layer-legend')
if [ -n "$LEG_BOX" ]; then
    set -- $LEG_BOX
    lx=$(awk -v x="$1" -v y="$2" -v w="$3" -v h="$4" 'BEGIN{printf "%d", x+w/2}')
    ly=$(awk -v x="$1" -v y="$2" -v w="$3" -v h="$4" 'BEGIN{printf "%d", y+h-6}')
    vb_cmd "/worldbox view ctlhover $lx $ly"
    sleep 0.4
fi
EXTRA_EXP=$(box_of '.wb-legend-extra')
note "legend expanded $EXTRA_EXP"
EH2=$(printf '%s\n' "$EXTRA_EXP" | awk '{print $4}')
note "legend expanded height ${EH2:-0}"
MORE_TEXT2=$(aui text '.wb-legend-more' | tr -d '\r\n')
note "legend more text (hover) $MORE_TEXT2"
shot 04-legend-expanded.png
vb_cmd '/worldbox view ctlhover 0 -100'
sleep 0.4

# ------------------------------------------------------------ 5 减少动效回退（直达终态）
note '--- 5 减少动效回退 ---'
srv '/worldbox ui motion off'
srv '/worldbox sim speed 0'
srv '/worldbox ui hud on'
sleep 2
# 王座 hover：motion off 时一帧到终态（高度≈自然高度）
if [ -n "$THRONE_BOX" ]; then
    set -- $THRONE_BOX
    hx=$(awk -v x="$1" -v y="$2" -v w="$3" -v h="$4" 'BEGIN{printf "%d", x+w/2}')
    hy=$(awk -v y="$2" -v h="$4" 'BEGIN{printf "%d", y+8}')
    vb_cmd "/worldbox view ctlhover $hx $hy"
    sleep 0.15
fi
MOFF=$(box_of '#throne-detail')
MOH=$(printf '%s\n' "$MOFF" | awk '{print $4}')
note "motion-off throne detail height ${MOH:-0}"
data motion_off "throne_detail=$MOH"
shot 05-motion-off.png
vb_cmd '/worldbox view ctlhover 0 -100'

# 收尾：图例收行、图层回默认、HUD / 面板复原
cli '/worldbox view maplayer kingdom'
srv '/worldbox ui hud on'
srv '/worldbox ui panel on'
srv '/worldbox ui labels on'
srv '/worldbox ui motion on'
srv '/worldbox sim speed 1'

if [ "$FAIL_COUNT" -eq 0 ]; then note 'scene-result=PASS'; else note "scene-result=FAIL($FAIL_COUNT)"; fi
note "== 场景结束：图与读数在 $OUT =="
ls -1 "$OUT" | sed 's/^/    /'
