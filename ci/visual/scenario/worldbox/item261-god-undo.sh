#!/usr/bin/env bash
# Item 261 云端场景：破坏类二次确认 / 落点指示 / 撤销与铲平拉开 / 9 格热键位置固定。
#
# 只造局、落机位、发点击、取日志 —— 一条断言都不写，判据在 item261-god-undo-gate.sh。
#
# 场景顺序（门禁 V1~V5 都挂在这条时间线上）：
#   一、进世界 → 进沙盘 → 俯瞰段 → 冻结时间 → 拍初始图
#   二、读地形组那一排的命中框：铲平 / 撤销两个键的真实矩形（V5 的间距从这里量）
#   三、切灾害分类 → 选「放火」 → 光标移到空白带 → 第一次点世界（只该出确认条，不落地）
#   四、点确认键 → 火才落地（对比点击前后的回执条数与「已发」行）
#   五、再放一次火 → 点取消 → 世界不变（V2）
#   六、俯瞰段落点指示的读数（V3）与连用三个能力后的槽位映射（V4）
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
REPO=$(cd "$HERE/../../../.." && pwd)
# 客户端日志口径与 three-cities 一致（云端由工作流注入 VB_RUN_LOG）；集成服务端在客户端进程里。
VB_RUN_LOG="${VB_RUN_LOG:-$REPO/build/visual-client.log}"
# shellcheck source=../lib.sh
. "$HERE/../../lib.sh"
# 只当库用：拿 srv / cli / tp / shot / shot_valid / wait_in_sandbox
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item261-god-undo}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/cloud-item261}"
GATE_DIR="${VB_OUT_DIR:-$REPO/build/visual-item261}"
mkdir -p "$OUT" "$GATE_DIR"
B_LOG="$VB_RUN_LOG"
EVI="$GATE_DIR/item261-evidence.txt"
CLI_EVI="$GATE_DIR/item261-client.log"
RECT_SNAP="$GATE_DIR/item261-rect.txt"
: >"$EVI"
: >"$CLI_EVI"

note() { echo "$*" | tee -a "$EVI" >/dev/null; }

# 客户端日志（云上是 UTF-8，本机是 GBK，统一转 UTF-8 再读）
client_log() {
    [ -f "$B_LOG" ] || { echo; return; }
    if iconv -f UTF-8 -t UTF-8 "$B_LOG" >/dev/null 2>&1; then cat "$B_LOG"
    else iconv -f GBK -t UTF-8 "$B_LOG" 2>/dev/null || cat "$B_LOG"; fi
}
client_log_lines() { client_log | wc -l; }
server_log() { client_log; }
dump_since() { client_log | tail -n +$(( $1 + 1 )) | grep -aE '\[worldbox\]' >>"$2" || true; }
# 从第 N 行之后取第一条命中某个模式的日志正文（去掉前缀），没命中给空
line_after() { client_log | tail -n +$(( $1 + 1 )) | grep -a "$2" | tail -1 | sed 's/^.*\[worldbox\] //'; }
wait_for_log() { # <起始行> <模式> <最多等多少秒>
    local mark=$1 pattern=$2 budget=$3 i
    for i in $(seq 1 $(( budget * 10 ))); do
        client_log | tail -n +$(( mark + 1 )) | grep -aq "$pattern" && return 0
        sleep 0.1
    done
    return 1
}
# 一个 RECT 行里取某个字段（x / y / w / h）
rect_field() { printf '%s' "$1" | grep -oE " $2=[0-9.-]+" | head -1 | cut -d= -f2 | cut -d. -f1; }

# 把注入光标钉到世界空白点（面板格上的点击会把指针带到面板上，开火前必须挪回世界）
world_move() {
    vb_post /api/input/move "{\"x\":$MVX,\"y\":$MVY}" >/dev/null
    sleep 1
}

echo "== Item 261 场景：世界 $WORLD，种子 $SEED ==" | tee -a "$EVI"
echo "  客户端日志：$B_LOG" | tee -a "$EVI"
echo "  证据：$EVI" | tee -a "$EVI"
echo "" | tee -a "$EVI"

echo "== 建世界（创造，种子 $SEED）==" | tee -a "$EVI"
VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
    "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}"
echo
sleep 3
srv '/execute as @a run worldbox enter'
sleep 8
wait_in_sandbox || true
check_in_sandbox

echo "== 开局、关选点（否则点击被放置预览吃掉）、冻结时间 ==" | tee -a "$EVI"
SEL_MARK=$(client_log_lines)
srv "/worldbox setup three $SEED" >/dev/null
sleep 3
srv '/worldbox setup go' >/dev/null
sleep 5
for _ in $(seq 1 30); do
    cli '/worldbox view place info' >/dev/null
    client_log | tail -n +$(( SEL_MARK + 1 )) | grep -aq '放置 选点=否' && break
    sleep 1
done
SEL_LINE=$(line_after "$SEL_MARK" '放置 选点=')
note "  选点开关：${SEL_LINE:-没读到}"

echo "== 落机位（俯瞰段正俯）、冻结、强制 OVERVIEW ==" | tee -a "$EVI"
tp 512 136 562 180 55
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'
srv '/worldbox sim speed 0'
sleep 6
shot_valid warmup.png
cli '/worldbox view force overview' >/dev/null
# Item 409：旧场景默认假设面板摊开；显式钉住，断言不放宽。
cli '/worldbox view godpin on' >/dev/null
for _ in $(seq 1 30); do
    client_log | grep -aq '操控 视角段=OVERVIEW' && break
    cli '/worldbox view info' >/dev/null
    sleep 1
done
VIEW_LINE=$(client_log | grep -a '操控 视角段=OVERVIEW' | tail -1 | sed 's/^.*\[worldbox\] //')
note "  视角段：${VIEW_LINE:-（没读到 OVERVIEW）}"
sleep 2

echo "== V5 前置：读地形组那一排的命中框（铲平 / 撤销）==" | tee -a "$EVI"
RECT_MARK=$(client_log_lines)
cli '/worldbox ui rects' >/dev/null
for _ in $(seq 1 20); do
    client_log | tail -n +$(( RECT_MARK + 1 )) | grep -aq 'RECT-END' && break
    sleep 1
done
client_log | tail -n +$(( RECT_MARK + 1 )) | grep -a 'RECT doc=' >"$RECT_SNAP" || true
# 地形那一组不一定默认展开：先点分类 tab 切到「地形」，再重读一遍命中框，
# 否则读到的是隐藏格（w=0），间距判据会假红。
SCULPT_CAT=$(grep -aF 'el=wb-god-cat:god-cat-terrain ' "$RECT_SNAP" | head -1)
if [ -n "${SCULPT_CAT:-}" ]; then
    SCX=$(rect_field "$SCULPT_CAT" x); SCY=$(rect_field "$SCULPT_CAT" y)
    SCW=$(rect_field "$SCULPT_CAT" w); SCH=$(rect_field "$SCULPT_CAT" h)
    if [ -n "${SCX:-}" ] && [ -n "${SCW:-}" ]; then
        vb_post /api/input/tap "{\"x\":$(( SCX + SCW / 2 )),\"y\":$(( SCY + SCH / 2 ))}" >/dev/null
        sleep 2
        RECT_MARK=$(client_log_lines)
        cli '/worldbox ui rects' >/dev/null
        for _ in $(seq 1 20); do
            client_log | tail -n +$(( RECT_MARK + 1 )) | grep -aq 'RECT-END' && break
            sleep 1
        done
        client_log | tail -n +$(( RECT_MARK + 1 )) | grep -a 'RECT doc=' >"$RECT_SNAP" || true
    fi
fi
FLATTEN_LINE=$(grep -aE 'el=wb-god-cell:god-cell-sculpt-flatten' "$RECT_SNAP" | head -1)
UNDO_LINE=$(grep -aE 'el=wb-god-cell:god-cell-sculpt-undo' "$RECT_SNAP" | head -1)
note "  铲平命中框：$(printf '%s' "${FLATTEN_LINE:-没读到}" | sed 's/^.*\[worldbox\] //')"
note "  撤销命中框：$(printf '%s' "${UNDO_LINE:-没读到}" | sed 's/^.*\[worldbox\] //')"
FX=$(rect_field "$FLATTEN_LINE" x); FW=$(rect_field "$FLATTEN_LINE" w)
FY=$(rect_field "$FLATTEN_LINE" y); FH=$(rect_field "$FLATTEN_LINE" h)
UX=$(rect_field "$UNDO_LINE" x); UW=$(rect_field "$UNDO_LINE" w)
UY=$(rect_field "$UNDO_LINE" y); UH=$(rect_field "$UNDO_LINE" h)
if [ -n "${FX:-}" ] && [ -n "${UX:-}" ]; then
    GAP=$(( UX - (FX + FW) ))
    note "  RECT 铲平=(x=${FX:-0},y=${FY:-0},${FW:-0}x${FH:-0}) 撤销=(x=${UX},y=${UY:-0},${UW:-0}x${UH:-0}) 水平净距=${GAP}px"
    echo "ITEM261_GAP=$GAP" | tee -a "$EVI"
else
    note "  【失败】RECT 探针里没有铲平 / 撤销的命中框"
    echo "ITEM261_GAP=-1" | tee -a "$EVI"
fi
# 这一排的截图（V5 的像素证据：撤销已与前面三个分开）
shot_valid undo-row.png

echo "== 选「放火」：切灾害分类 → 点放火格 ==" | tee -a "$EVI"
RECT_MARK2=$(client_log_lines)
cli '/worldbox ui rects' >/dev/null
for _ in $(seq 1 20); do
    client_log | tail -n +$(( RECT_MARK2 + 1 )) | grep -aq 'RECT-END' && break
    sleep 1
done
CAT_LINE=$(client_log | tail -n +$(( RECT_MARK2 + 1 )) | grep -aE 'el=wb-god-cat:god-cat-disaster' | head -1)
CATX=$(rect_field "$CAT_LINE" x); CATY=$(rect_field "$CAT_LINE" y)
CATW=$(rect_field "$CAT_LINE" w); CATH=$(rect_field "$CAT_LINE" h)
if [ -n "${CATX:-}" ] && [ -n "${CATW:-}" ]; then
    vb_post /api/input/tap "{\"x\":$(( CATX + CATW / 2 )),\"y\":$(( CATY + CATH / 2 ))}" >/dev/null
    sleep 2
else
    note "  【警告】没读到灾害分类 tab 的命中框，直接找放火格"
fi
RECT_MARK3=$(client_log_lines)
cli '/worldbox ui rects' >/dev/null
for _ in $(seq 1 20); do
    client_log | tail -n +$(( RECT_MARK3 + 1 )) | grep -aq 'RECT-END' && break
    sleep 1
done
FIRE_LINE=$(client_log | tail -n +$(( RECT_MARK3 + 1 )) | grep -aE 'el=wb-god-cell:god-cell-disaster-fire' | grep -avE 'w=0(\.|\.0)? |h=0(\.|\.0)? ' | head -1)
RGX=$(rect_field "$FIRE_LINE" x); RGY=$(rect_field "$FIRE_LINE" y)
RGW=$(rect_field "$FIRE_LINE" w); RGH=$(rect_field "$FIRE_LINE" h)
if [ -z "${RGX:-}" ] || [ -z "${RGW:-}" ]; then
    note "  【失败】放火格没有非零面积命中框"
    echo "【红】拿不到放火格坐标，场景作废" | tee -a "$EVI"
    exit 1
fi
CELLX=$(( RGX + RGW / 2 )); CELLY=$(( RGY + RGH / 2 ))
note "  放火格中心 GUI=($CELLX,$CELLY)"
M_AIM=$(client_log_lines)
vb_post /api/input/tap "{\"x\":$CELLX,\"y\":$CELLY}" >/dev/null
wait_for_log "$M_AIM" '瞄准 进入' 10 || true
note "  瞄准进入：$(line_after "$M_AIM" '瞄准 进入')"
dump_since "$M_AIM" "$CLI_EVI"

echo "== 光标移到空白带 → 落点由客户端射线算（V3 的对照）==" | tee -a "$EVI"
ST=$(vb_get /api/screen/state 2>/dev/null || true)
SCALE=$(printf '%s' "$ST" | grep -oE '\"scale\":[0-9.]+' | head -1 | cut -d: -f2)
GUIW=$(printf '%s' "$ST" | grep -oE '\"width\":[0-9]+' | head -1 | cut -d: -f2)
GUIH=$(printf '%s' "$ST" | grep -oE '\"height\":[0-9]+' | head -1 | cut -d: -f2)
SCALE=${SCALE:-2}; GUIW=${GUIW:-427}; GUIH=${GUIH:-240}
# 世界点取屏幕正中偏上：俯瞰段上帝面板贴底、状态条在顶，正中一定压在世界上
TX=$(( GUIW / 2 )); TY=$(( GUIH / 2 - 30 ))
MVX=$(awk -v t="$TX" -v s="$SCALE" 'BEGIN { printf "%d", t * s }')
MVY=$(awk -v t="$TY" -v s="$SCALE" 'BEGIN { printf "%d", t * s }')
note "  世界点 GUI=($TX,$TY) 设备=($MVX,$MVY) 视口 ${GUIW}x${GUIH} scale=$SCALE"
M_MOVE=$(client_log_lines)
vb_post /api/input/move "{\"x\":$MVX,\"y\":$MVY}" >/dev/null
wait_for_log "$M_MOVE" '瞄准 光标=' 10 || true
note "  光标读数：$(line_after "$M_MOVE" '瞄准 光标=')"
dump_since "$M_MOVE" "$CLI_EVI"

echo "== V1-a 第一次点世界：只出确认条，不执行 ==" | tee -a "$EVI"
M_CLICK1=$(client_log_lines)
RECEIPT_BEFORE=$(server_log | grep -ac '→ ok=' || true)
vb_post /api/input/tap "{\"x\":$TX,\"y\":$TY}" >/dev/null
wait_for_log "$M_CLICK1" '确认 请求' 10 || true
REQ_LINE=$(line_after "$M_CLICK1" '确认 请求')
note "  确认请求：${REQ_LINE:-没读到}"
wait_for_log "$M_CLICK1" '确认 待确认' 10 || true
CONFIRM_BAR=$(line_after "$M_CLICK1" '确认 待确认')
note "  确认条：${CONFIRM_BAR:-没读到}"
FIRED_AFTER_FIRST=$(client_log | tail -n +$(( M_CLICK1 + 1 )) | grep -ac '已发' || true)
RECEIPT_AFTER_FIRST=$(server_log | grep -ac '→ ok=' || true)
note "  第一次点击后：已发行=$FIRED_AFTER_FIRST 回执=$RECEIPT_AFTER_FIRST（点前 $RECEIPT_BEFORE，两者都该不变）"
echo "ITEM261_FIRED_AFTER_FIRST=$FIRED_AFTER_FIRST" | tee -a "$EVI"
echo "ITEM261_RECEIPT_BEFORE=$RECEIPT_BEFORE" | tee -a "$EVI"
echo "ITEM261_RECEIPT_AFTER_FIRST=$RECEIPT_AFTER_FIRST" | tee -a "$EVI"
dump_since "$M_CLICK1" "$CLI_EVI"
shot_valid confirm-bar.png

echo "== V1-b 点确认键：火才落地 ==" | tee -a "$EVI"
OKRECT=$(printf '%s' "$CONFIRM_BAR" | grep -oE '确认rect=\([0-9.,-]+\)' | head -1 | sed 's/确认rect=//')
OKX=$(printf '%s' "$OKRECT" | tr -d '()' | cut -d, -f1 | cut -d. -f1)
OKY=$(printf '%s' "$OKRECT" | tr -d '()' | cut -d, -f2 | cut -d. -f1)
OKW=$(printf '%s' "$OKRECT" | tr -d '()' | cut -d, -f3 | cut -d. -f1)
OKH=$(printf '%s' "$OKRECT" | tr -d '()' | cut -d, -f4 | cut -d. -f1)
OKCX=$(( ${OKX:--1} + ${OKW:-0} / 2 )); OKCY=$(( ${OKY:--1} + ${OKH:-0} / 2 ))
note "  确认键中心 GUI=($OKCX,$OKCY)（矩形 ${OKRECT:-没读到}）"
if [ "${OKX:--1}" -lt 0 ]; then
    note "  【失败】确认条没打出确认键矩形，场景作废"
    echo "【红】确认键矩形缺失" | tee -a "$EVI"
    exit 1
fi
M_CONFIRM=$(client_log_lines)
vb_post /api/input/tap "{\"x\":$OKCX,\"y\":$OKCY}" >/dev/null
wait_for_log "$M_CONFIRM" '确认 执行' 10 || true
note "  确认执行：$(line_after "$M_CONFIRM" '确认 执行')"
wait_for_log "$M_CONFIRM" '已发' 10 || true
note "  已发：$(line_after "$M_CONFIRM" '已发')"
sleep 3
RECEIPT_AFTER_CONFIRM=$(server_log | grep -ac '→ ok=' || true)
note "  确认后回执=$RECEIPT_AFTER_CONFIRM（应比点之前多 1）"
echo "ITEM261_RECEIPT_AFTER_CONFIRM=$RECEIPT_AFTER_CONFIRM" | tee -a "$EVI"
dump_since "$M_CONFIRM" "$CLI_EVI"
shot_valid after-fire.png

echo "== V2 再放一次火 → 点取消 → 世界不变 ==" | tee -a "$EVI"
M_AIM2=$(client_log_lines)
vb_post /api/input/tap "{\"x\":$CELLX,\"y\":$CELLY}" >/dev/null
wait_for_log "$M_AIM2" '瞄准 进入' 10 || true
world_move
M_CLICK2=$(client_log_lines)
vb_post /api/input/tap "{\"x\":$TX,\"y\":$TY}" >/dev/null
wait_for_log "$M_CLICK2" '确认 待确认' 10 || true
BAR2=$(line_after "$M_CLICK2" '确认 待确认')
note "  第二次确认条：${BAR2:-没读到}"
CANRECT=$(printf '%s' "$BAR2" | grep -oE '取消rect=\([0-9.,-]+\)' | head -1 | sed 's/取消rect=//')
CNX=$(printf '%s' "$CANRECT" | tr -d '()' | cut -d, -f1 | cut -d. -f1)
CNY=$(printf '%s' "$CANRECT" | tr -d '()' | cut -d, -f2 | cut -d. -f1)
CNW=$(printf '%s' "$CANRECT" | tr -d '()' | cut -d, -f3 | cut -d. -f1)
CNH=$(printf '%s' "$CANRECT" | tr -d '()' | cut -d, -f4 | cut -d. -f1)
CNCX=$(( ${CNX:--1} + ${CNW:-0} / 2 )); CNCY=$(( ${CNY:--1} + ${CNH:-0} / 2 ))
M_CANCEL=$(client_log_lines)
vb_post /api/input/tap "{\"x\":$CNCX,\"y\":$CNCY}" >/dev/null
wait_for_log "$M_CANCEL" '确认 取消' 10 || true
note "  取消：$(line_after "$M_CANCEL" '确认 取消')"
sleep 3
FIRED_AFTER_CANCEL=$(client_log | tail -n +$(( M_CANCEL + 1 )) | grep -ac '已发' || true)
RECEIPT_AFTER_CANCEL=$(server_log | grep -ac '→ ok=' || true)
note "  取消后：已发行=$FIRED_AFTER_CANCEL 回执=$RECEIPT_AFTER_CANCEL（都该与取消前相同）"
echo "ITEM261_FIRED_AFTER_CANCEL=$FIRED_AFTER_CANCEL" | tee -a "$EVI"
echo "ITEM261_RECEIPT_AFTER_CANCEL=$RECEIPT_AFTER_CANCEL" | tee -a "$EVI"
dump_since "$M_CANCEL" "$CLI_EVI"

echo "== V3 俯瞰段落点指示（读数对比瞄准射线）==" | tee -a "$EVI"
M_LAND=$(client_log_lines)
sleep 2
LAND_LINE=$(line_after "$M_LAND" '落点指示 格=')
note "  落点指示：${LAND_LINE:-没读到}"
printf '%s\n' "${LAND_LINE:-}" | tee -a "$EVI" >/dev/null
printf '%s\n' "${LAND_LINE:-}" >>"$GATE_DIR/item261-landing.log"
# 交叉对账：拿「指示画在屏幕哪」反过来问一条光标射线（/worldbox view picktest）打到的地面格是哪个。
# 两条路径完全独立（一条是 player.pick 的视线落点，一条是 ScreenRay 的屏幕射线），
# 对得上才说明「画在屏幕 (Sx,Sy) 的那个框，就是 pick() 的目标格」——不是只画了个圈。
SCREENPART=$(printf '%s' "${LAND_LINE:-}" | grep -oE '屏幕=\([0-9,-]+\)' | head -1 | sed 's/屏幕=//' | tr -d '()')
LSX=$(printf '%s' "$SCREENPART" | cut -d, -f1)
LSY=$(printf '%s' "$SCREENPART" | cut -d, -f2)
LSX=${LSX:-$TX}; LSY=${LSY:-$TY}
# picktest 跟 GodAim / GodLanding 同一个口径：ScreenRay 收的是 GUI 坐标（缩放后），不是设备像素。
# 之前乘了 SCALE 换算成设备像素，射线整条偏到画面右下，对账自然对不上（云端实测差 (102,57) 格）。
DSX=$LSX
DSY=$LSY
note "  指示屏幕=($LSX,$LSY) → picktest GUI=($DSX,$DSY)"
M_PICK=$(client_log_lines)
cli "/worldbox view picktest $DSX $DSY" >/dev/null
wait_for_log "$M_PICK" '点选测试' 10 || true
PICK_LINE=$(line_after "$M_PICK" '点选测试')
note "  射线对账：${PICK_LINE:-没读到}"
printf '%s\n' "${PICK_LINE:-}" >>"$GATE_DIR/item261-landing.log"
dump_since "$M_LAND" "$CLI_EVI"
shot_valid landing.png

echo "== V4 连用三个不同能力后读槽位映射 ==" | tee -a "$EVI"
SLOTS_INIT=$(client_log | grep -a '槽位映射=' | tail -1 | sed 's/^.*槽位映射=//')
note "  用之前槽位映射：${SLOTS_INIT:-没读到}"
echo "ITEM261_SLOTS_INIT=${SLOTS_INIT:-}" | tee -a "$EVI"
# 三个不同能力都走完整流程（放火 / 瘟疫 / 地震），每个都：选中 → 点世界 → 点确认
use_disaster() { # <能力格的 el 后缀> <名字，只用于日志>
    local suffix=$1 label=$2 mark rect x y w h cx cy bar okrect okx oky okw okh
    mark=$(client_log_lines)
    cli '/worldbox ui rects' >/dev/null
    for _ in $(seq 1 20); do
        client_log | tail -n +$(( mark + 1 )) | grep -aq 'RECT-END' && break
        sleep 1
    done
    rect=$(client_log | tail -n +$(( mark + 1 )) | grep -aE "el=wb-god-cell:god-cell-$suffix" | grep -avE 'w=0(\.|\.0)? |h=0(\.|\.0)? ' | head -1)
    x=$(rect_field "$rect" x); y=$(rect_field "$rect" y)
    w=$(rect_field "$rect" w); h=$(rect_field "$rect" h)
    if [ -z "${x:-}" ] || [ -z "${w:-}" ]; then
        note "  【警告】$label 格没命中框，这一步跳过"
        return 1
    fi
    cx=$(( x + w / 2 )); cy=$(( y + h / 2 ))
    vb_post /api/input/tap "{\"x\":$cx,\"y\":$cy}" >/dev/null
    sleep 2
    world_move
    vb_post /api/input/tap "{\"x\":$TX,\"y\":$TY}" >/dev/null
    sleep 2
    bar=$(client_log | grep -a '确认 待确认' | tail -1 | sed 's/^.*\[worldbox\] //')
    okrect=$(printf '%s' "$bar" | grep -oE '确认rect=\([0-9.,-]+\)' | head -1 | sed 's/确认rect=//')
    okx=$(printf '%s' "$okrect" | tr -d '()' | cut -d, -f1 | cut -d. -f1)
    oky=$(printf '%s' "$okrect" | tr -d '()' | cut -d, -f2 | cut -d. -f1)
    okw=$(printf '%s' "$okrect" | tr -d '()' | cut -d, -f3 | cut -d. -f1)
    okh=$(printf '%s' "$okrect" | tr -d '()' | cut -d, -f4 | cut -d. -f1)
    if [ -z "${okx:-}" ]; then
        note "  【警告】$label 没出确认条"
        return 1
    fi
    vb_post /api/input/tap "{\"x\":$(( okx + ${okw:-0} / 2 )),\"y\":$(( oky + ${okh:-0} / 2 ))}" >/dev/null
    sleep 2
    note "  $label：$(client_log | grep -a '确认 执行' | tail -1 | sed 's/^.*\[worldbox\] //')"
    return 0
}
use_disaster 'disaster-fire' '放火' || true
use_disaster 'disaster-plague' '瘟疫' || true
use_disaster 'disaster-quake' '地震' || true
sleep 2
SLOTS_AFTER=$(client_log | grep -a '槽位映射=' | tail -1 | sed 's/^.*槽位映射=//')
note "  用之后槽位映射：${SLOTS_AFTER:-没读到}"
echo "ITEM261_SLOTS_AFTER=${SLOTS_AFTER:-}" | tee -a "$EVI"
dump_since "$M_LAND" "$CLI_EVI"
shot_valid final.png

echo "== 证据 ==" | tee -a "$EVI"
ls -l "$EVI" "$CLI_EVI" "$RECT_SNAP" | tee -a "$EVI"
