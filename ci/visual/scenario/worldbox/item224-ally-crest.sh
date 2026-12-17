#!/usr/bin/env bash
# Item 224 画面验收场景：AI 盟国的纹章格画的是**它自己的王国色**。
#
# 造局（都是模拟器的正路，没有一句把关系硬塞进去）：
#   worldbox setup three <seed>                       借它算三组合法落点（planTriangle）
#   worldbox setup start                              清成空局、进选点模式
#   execute as Dev run worldbox game place x z        玩家政体（会绑 playerUuid）
#   worldbox sim polity new 甲国 / 乙国 + sim city found 两个 AI 政体（没有 playerUuid）
#   worldbox sim tick 60                              声望 +1/天 → 60，够结盟门槛
#   execute as Dev run worldbox diplo send ALLIANCE 2 玩家政体发结盟信
#   worldbox diplo respond <信> accept 2              控制台用 respond 的可选政体参数替甲国作答
# 最后一步是「AI 那边代为作答」：真人不在场，也不靠模拟器自己长出来。
#
# 拍三张（同机位、同一世界时间；03 是在结盟**之前**拍的，所以它是「联盟没形成」的对照）：
#   01-overview.png   玩家首都名牌全景（AI 盟国纹章格在牌上）
#   02-closeup.png    从 01 按诊断读数里的「首都牌面 / 盟友格位」裁出来的特写（只给人看）
#   03-noalliance.png 对照：同机位、同一世界时间，联盟还没形成
#
# 判据读日志两行，见 item224-ally-crest-gate.sh：
#   [nameplate] ally-cell polity=<盟国> crest=#RRGGBB kingdom=#RRGGBB plate=<本牌政体> self=#RRGGBB match=true
#   [alliance] formed a=<政体> b=<政体> via=<respond|ai> day=<n>
#
# 图只存盘，不许 Read 回看。
# 用法：ci/visual/scenario/worldbox/item224-ally-crest.sh [语言标记] [输出目录]
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# set -u 撞到未定义变量会静默结束脚本；挂 trap 把出错行打到 stderr，省一轮云端排查。
trap 'echo "【场景中断】第 $LINENO 行：$BASH_COMMAND" >&2' ERR

VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh" "${1:-zh_cn}"

SEED="${VB_WORLD_SEED:-20261206}"
# 场景里的唯一玩家（云端脚手架起的客户端就是 Dev）。
PLAYER_NAME="${VB_PLAYER_NAME:-Dev}"
WORLD="${VB_WORLD_NAME:-visual-item224}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/cloud-item224}"
mkdir -p "$OUT"

# 判据按 854×480 定采样框（options.txt 的 overrideWidth/Height 都是 0 = 自动档）。
W="${VB_WINDOW_WIDTH:-854}"
H="${VB_WINDOW_HEIGHT:-480}"

LOG="${VB_RUN_LOG:-build/visual-client.log}"
READINGS="$OUT/item224-readings.txt"
: > "$READINGS"
reading() { printf '%s\n' "$*" | tee -a "$READINGS"; }
note() { printf '%s\n' "$*" | tee -a "$READINGS"; }
step() { echo; echo "== $* ==" ; }

# 单机内建服下客户端日志就是服务端日志：世界侧（/worldbox）与渲染侧（名牌诊断）都在同一个 stdout。
# 客户端 stdout 在本机是 GBK、云端是 UTF-8，读中文一律先按 UTF-8 找、找不到再转码。
log_lines() {
    local pattern="$1"
    [ -f "$LOG" ] || return 0
    if grep -aq -- "$pattern" "$LOG"; then
        grep -a -- "$pattern" "$LOG"
    else
        grep -a 'worldbox\|WorldBoxMod' "$LOG" | iconv -f GBK -t UTF-8 -c | grep -a -- "$pattern"
    fi
}
last_line() { log_lines "$1" | tail -1; }

# 等到日志里出现某行（或超时）。$1 模式 $2 秒数
wait_in() {
    local pattern="$1" limit="${2:-120}" i=0
    while [ "$i" -lt "$limit" ]; do
        if log_lines "$pattern" | grep -aq .; then
            return 0
        fi
        sleep 2
        i=$((i + 2))
    done
    return 1
}

# 等日志里**新出现**一行匹配：先记下此刻已有的匹配行数，再等行数涨上去。
# 比 wait_in 稳：wait_in 是「整窗重扫，窗口内没有就判超时」，信号恰好落在窗口
# 边界外（刚超时 3 秒才打出来）就会被误判成红；按行数增量判不会漏。
wait_new_line() {
    local pattern="$1" limit="${2:-120}" base hits i=0
    base=$(log_lines "$pattern" | grep -ac . || true)
    while [ "$i" -lt "$limit" ]; do
        hits=$(log_lines "$pattern" | grep -ac . || true)
        if [ "$hits" -gt "$base" ]; then
            return 0
        fi
        sleep 2
        i=$((i + 2))
    done
    return 1
}

# 等最后一条名牌诊断里真的出现「首都牌面 #i L,T WxH」矩形。
# 渲染器隔几秒才打一条，直接读 diag_tail 可能读到「本帧 0 块、牌面 无」的帧，
# 裁特写就没了依据——先把矩形等出来再裁。
wait_plate_rect() {
    local limit="${1:-120}" i=0
    while [ "$i" -lt "$limit" ]; do
        if diag_tail | sed -E 's/^.*worldbox 名牌诊断: //' \
            | sed -nE 's/.*首都牌面 #([0-9]+) ([0-9]+),([0-9]+) ([0-9]+)x([0-9]+).*/\1/p' \
            | grep -aq .; then
            return 0
        fi
        sleep 2
        i=$((i + 2))
    done
    return 1
}

# 像素艺术层会把画面整体偏一截（云端实测约 120 像素），机位挪完要先用 ±2 格“抖”一下
# 让渲染器重建一次画布，否则拍的还是上一张 canvas。
refresh_view() {   # $1=x $2=y $3=z
    srv "/execute as @a at @s run tp @s $(($1 + 2)) $2 $3 0 90" >/dev/null
    sleep 2
    srv "/execute as @a at @s run tp @s $1 $2 $3 0 90" >/dev/null
    sleep 8
}

# 机位钉住自检：tp 到位后停 12 秒再读一次相机坐标。旁观者钉得住；创造模式会自由落体，
# 这一步把它当场暴露出来，别等到拍完图才发现画面里没有牌。
# 不直接用 expect_camera：它遇到「诊断里没相机坐标」会返回 0（把读不到当通过），
# 而这里读不到恰恰是最该报红的情况。自己抽坐标，空就是红。
move_camera() {   # $1=x $2=y $3=z
    tp "$1" "$2" "$3" 0 90 || true
    refresh_view "$1" "$2" "$3"
    sleep 12
    local cam cy
    cam=$(diag_tail | sed -nE 's/.*相机 (-?[0-9]+)\/(-?[0-9]+)\/(-?[0-9]+).*/\1 \2 \3/p')
    if [ -z "$cam" ]; then
        reading "camera.fell=$1,$2,$3 -> 诊断里没有相机坐标"
        note "【红】诊断里读不到相机坐标，机位是否稳住无从判定"
        return 1
    fi
    cy=$(printf '%s' "$cam" | cut -d' ' -f2)
    local dy=$((cy - $2))
    [ "$dy" -lt 0 ] && dy=$((-dy))
    if [ "$dy" -le 6 ]; then
        reading "camera.held=$1,$2,$3 实测=$cam"
        return 0
    fi
    reading "camera.fell=$1,$2,$3 -> $(printf '%s' "$cam" | tr ' ' ',')"
    note "【红】机位没钉住：期望 y=$2，12 秒后实测 $cam（掉了 $dy 格），后面的画面拍不到牌"
    return 1
}

srv_rep() { vb_server_cmd "$1"; }

echo "== Item 224 场景：输出 $OUT =="

step "1 建世界 / 进沙盘维度 / 冻结时间与天气"
VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
    "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}" >/dev/null
sleep 3
srv '/execute as @a run worldbox enter'
sleep 5
wait_in_sandbox || true
check_in_sandbox || note "【警】没确认在沙盘维度里，继续"
srv '/gamemode creative Dev'
for g in doDaylightCycle doWeatherCycle; do srv "/execute in worldbox:sandbox run gamerule $g false" >/dev/null; done
srv '/execute in worldbox:sandbox run time set 6000' >/dev/null
srv '/execute in worldbox:sandbox run weather clear' >/dev/null

step "2 setup three 借它算合法落点（planTriangle），再从日志抠坐标"
srv "/worldbox setup three $SEED" >/dev/null
if wait_in 'setup three 完成' 240; then
    note "$(last_line 'setup three 完成')"
else
    note "【红】setup three 没完成（日志尾：$(tail -5 "$LOG" | tr '\n' ' ')）"
    exit 1
fi
COORDS=($(log_lines 'setup three：' | tail -3 | sed -n 's/.*@\([-0-9]*\),\([-0-9]*\).*/\1,\2/p'))
note "合法落点候选：${COORDS[*]:-（空）}"
if [ "${#COORDS[@]}" -lt 3 ]; then
    note "【红】落点少于 3 组，三个政体排不开"
    exit 1
fi

step "3 game start 清成空局并进选点阶段，玩家政体投部落"
# game start 内部就是 SetupService.start（startEmpty：清空模拟、速度 0、Manual 选点），
# 但它还会把 GamePhase 推到 PLACING —— game place 只认这个阶段。setup start 只重置
# SetupSession、不碰 GamePhase，直接用它再 place 会被「现在不是选点阶段（IDLE）」拒掉。
# 野外部落先压成 0：单人局全员落子立刻开跑，开跑时撒的野生政体不归本场景管，
# 它们会顶掉政体号、往画面里塞无关名牌。
srv '/worldbox game rule wildAiPolities 0' >/dev/null || true
srv '/worldbox game start' >/dev/null
if wait_in '对局阶段 -> PLACING' 120; then
    note "$(last_line '对局阶段 -> PLACING')"
else
    note "【红】game start 没进 PLACING（看上文 setup 回执）"
    exit 1
fi
sleep 2

DEV_XYZ=""
for cand in "${COORDS[@]}"; do
    X=${cand%%,*}; Z=${cand#*,}
    srv "/execute as $PLAYER_NAME run worldbox game place $X $Z" >/dev/null || true
    if wait_in "投部落成功：$PLAYER_NAME" 30; then
        DEV_XYZ="$X $Z"
        break
    fi
    note "  落点 $X,$Z 被拒：$(last_line "投部落被拒：$PLAYER_NAME")"
    sleep 2
done
# 单人局全员落子会把 GamePhase 推到 RUNNING、把速度开回 1×；
# 本场景要的是「固定时刻的固定画面」，落完就冻住，时间只由后面的 sim tick 推。
srv '/worldbox sim speed 0' >/dev/null || true
if [ -z "$DEV_XYZ" ]; then
    note "【红】玩家政体没落下城（候选：${COORDS[*]}）"
    exit 1
fi
DEV_PLACE=$(last_line "投部落成功：$PLAYER_NAME")
DEV_POLITY=$(printf '%s' "$DEV_PLACE" | sed -n 's/.*王国 #\([0-9][0-9]*\).*/\1/p')
DEV_CITY=$(printf '%s' "$DEV_PLACE" | sed -n 's/.*城 #\([0-9][0-9]*\).*/\1/p')
reading "place.dev=${DEV_PLACE:-NA}"
reading "polity.dev=#${DEV_POLITY:-NA} city.dev=#${DEV_CITY:-NA} at=${DEV_XYZ/ /,}"
DX=${DEV_XYZ%% *}; DZ=${DEV_XYZ##* }
if [ -z "$DEV_POLITY" ]; then
    note "【红】没从投部落回执里抠出王国号：$DEV_PLACE"
    exit 1
fi
DEV_NAME=$(printf '%s' "$DEV_PLACE" | sed -n 's/.*王国 #[0-9]*「\([^」]*\)」.*/\1/p')
reading "name.dev=${DEV_NAME:-NA}"

# 落子完成后切旁观者：开跑时 GameService 会把选点阶段存的模式还原成创造并关掉飞行，
# 高空机位会自由落体（云端实测：tp 到 y=760 后 8 秒就掉到地面），所有名牌被距离剔除，
# 既拍不到牌也等不到 ally-cell。旁观者无碰撞无摔伤，机位钉得住。
# 注意：god() 先取 source.getPlayer()，控制台执行会回「这条指令要玩家来执行」并静默返回 0，
# 拒绝信息不进客户端日志、回执又被 >/dev/null 吞掉——这就是上一轮机位落体的根。
# 先用 execute as 把执行源换成本地玩家，再无条件补一条 /gamemode spectator：
# 两条都能把玩家切成旁观者，后者是原生指令必定生效，且重复执行无副作用。
srv "/execute as $PLAYER_NAME run worldbox god on" >/dev/null || true
srv "/gamemode spectator $PLAYER_NAME" >/dev/null || true
note "  已切旁观者（上帝视角 / spectator），是否真钉住由后面的 move_camera 复核"

step "4 两个 AI 政体（无 playerUuid）各建一座城"
# 建 polity：回复里带王国号就用它，没带就按顺序兜底（空局后是 #1 玩家、#2、#3）。
REP=$(srv_rep '/worldbox sim polity new 甲国')
note "  甲国 => $(printf '%s' "$REP" | tr -d '\n' | cut -c1-200)"
AI1_POLITY=$(printf '%s' "$REP" | sed -n 's/.*王国[^0-9]*\([0-9][0-9]*\).*/\1/p' | head -1)
[ -n "$AI1_POLITY" ] || AI1_POLITY=2
REP=$(srv_rep '/worldbox sim polity new 乙国')
note "  乙国 => $(printf '%s' "$REP" | tr -d '\n' | cut -c1-200)"
AI2_POLITY=$(printf '%s' "$REP" | sed -n 's/.*王国[^0-9]*\([0-9][0-9]*\).*/\1/p' | head -1)
[ -n "$AI2_POLITY" ] || AI2_POLITY=3
found_city() {
    local x="$1" z="$2" polity="$3" pop="$4" i
    srv "/worldbox sim city found $x $z $polity $pop" >/dev/null || true
    for i in $(seq 1 30); do
        if last_line 'sim city found' | grep -qF '建城成功'; then
            return 0
        fi
        sleep 2
    done
    return 1
}

reading "polity.ai1=#${AI1_POLITY} polity.ai2=#${AI2_POLITY}"
if [ "$AI1_POLITY" = "$AI2_POLITY" ] || [ "$AI1_POLITY" = "$DEV_POLITY" ]; then
    note "【红】政体号撞了：玩家 #$DEV_POLITY / 甲 #$AI1_POLITY / 乙 #$AI2_POLITY"
    exit 1
fi

REST=()
for cand in "${COORDS[@]}"; do
    [ "$cand" = "${DEV_XYZ/ /,}" ] || REST+=("$cand")
done
if [ "${#REST[@]}" -lt 2 ]; then
    note "【红】扣掉玩家那组后只剩 ${#REST[@]} 组合法落点，两个 AI 排不开"
    exit 1
fi
AI1_XYZ="${REST[0]//,/ }"
AI2_XYZ="${REST[1]//,/ }"
if found_city $AI1_XYZ "$AI1_POLITY" 200; then
    reading "city.ai1=${REST[0]}"; note "  甲国城 @${REST[0]}"
else
    note "【红】甲国城没建成 @${REST[0]}"
fi
if found_city $AI2_XYZ "$AI2_POLITY" 200; then
    reading "city.ai2=${REST[1]}"; note "  乙国城 @${REST[1]}"
else
    note "【红】乙国城没建成 @${REST[1]}"
fi

step "5 sim tick 60 攒声望（结盟门槛 60，+1/天），之后冻住"
srv '/worldbox sim tick 60' >/dev/null
if wait_in 'sim tick: 推进 60 天' 600; then
    note "$(last_line 'sim tick: 推进 60 天')"
else
    note "【警】60 天没推完（继续拍，结盟那步可能被声望门槛拒）"
fi
srv '/worldbox sim speed 0' >/dev/null

# 一张宽景：把玩家首都和甲国首都都框进来。它的用处不是给人看，是让诊断里的「王国色」集合
# 同时包含两个政体的色——判据 3 拿它证明「格子用的色是服务端下发过的王国色」。
step "5b 宽景（两个政体都在画面里）"
WX=$(( (DX + ${AI1_XYZ%% *}) / 2 ))
WZ=$(( (DZ + ${AI1_XYZ##* }) / 2 ))
move_camera "$WX" 760 "$WZ" || note "【红】宽景机位没钉住"
wait_plates_stable 90 || note "【警】宽景名牌没稳定"
wait_plate_rect 60 || note "【警】宽景里没有首都牌面矩形"
shot_valid 00-wide.png
reading "wide.camera=$WX,760,$WZ plates=$(diag_tail | sed -E 's/.*本帧画 ([0-9]+) 块.*/\1/')"
reading "wide.colors=$(diag_tail | sed -nE 's/.*王国色 ([^ ]*).*/\1/p')"

step "6 结盟**之前**拍对照帧（同机位、同一世界时间）"
move_camera "$DX" 420 "$DZ" || note "【红】对照帧机位没钉住"
wait_plates_stable || note "【警】名牌没稳定"
wait_plate_rect 60 || note "【警】对照帧里没有首都牌面矩形"
shot_valid 03-noalliance.png

step "7 玩家政体发结盟信，控制台用 respond 替甲国作答"
MAIL=""
for attempt in 1 2 3; do
    rep=$(srv_rep "/execute as $PLAYER_NAME run worldbox diplo send ALLIANCE $AI1_POLITY")
    note "  发信第 $attempt 次 => $(printf '%s' "$rep" | tr -d '\n' | cut -c1-200)"
    # 信号不在这道 HTTP 回执里，它在服务端日志里（[worldbox] diplo 回执（成功）：… 递了结盟信 #N）。
    # 只能读日志：信已经发出去后再发，回执只回「已经有一封结盟信在路上，等对方答复」，信号永远抠不出来。
    MAIL=$(wait_in '递了结盟信' 30 && last_line '递了结盟信' \
        | sed -n 's/.*结盟信 #\([0-9][0-9]*\).*/\1/p')
    [ -n "$MAIL" ] && break
    srv '/worldbox sim speed 0' >/dev/null
    sleep 5
done
if [ -z "$MAIL" ]; then
    note "【红】结盟信没发出去（声望不够 / 政体号不对），对照帧已留档"
    exit 1
fi
reading "mail.alliance=#${MAIL}"
rep=$(srv_rep "/worldbox diplo respond $MAIL accept $AI1_POLITY")
note "  respond accept $AI1_POLITY => $(printf '%s' "$rep" | tr -d '\n' | cut -c1-200)"
if wait_in '\[alliance\] formed' 60; then
    note "$(last_line '\[alliance\] formed')"
else
    note "【红】日志里没有 [alliance] formed"
fi
srv '/worldbox sim speed 0' >/dev/null

step "8 等客户端把盟国纹章格画出来，同机位重拍 + 裁特写"
# 顺序不能反：ally-cell 是渲染器在**画出盟国纹章格的那一帧**才打的，机位没摆对之前
# 干等必然落空（云端实测：旧机位空等 180 秒判超时，超时后 3 秒信号才出现）。
# 先摆相机，再按「行数增量」等新出现的 ally-cell 行。
move_camera "$DX" 420 "$DZ" || note "【红】结盟帧机位没钉住"
wait_plates_stable || note "【警】名牌没稳定"
wait_plate_rect 120 || note "【警】诊断里始终没有首都牌面矩形"
if wait_new_line '\[nameplate\] ally-cell' 240; then
    note "$(last_line '\[nameplate\] ally-cell')"
else
    note "【红】客户端没打 [nameplate] ally-cell"
fi
shot_valid 01-overview.png

# 特写：从最后一条诊断里取「首都牌面」矩形与「盟友格位」逐格矩形，
# 裁成一条「名牌 + 纹章格」的长条再放大——只给人看，不参与断言。
wait_plate_rect 60 || note "【警】特写前诊断里没有首都牌面矩形"

diag=$(diag_tail | sed -E 's/^.*worldbox 名牌诊断: //')
plate=$(printf '%s' "$diag" | sed -nE 's/.*首都牌面 #([0-9]+) ([0-9]+),([0-9]+) ([0-9]+)x([0-9]+).*/\1 \2 \3 \4 \5/p')
# 牌面矩形是特写的唯一产地；上一次没抽到就当红报出来，不能静默跳过——
# 跳过就等于特写不落盘，而「缺图」比「图错了」更容易被漏看。
if [ -z "$plate" ]; then
    note "【红】诊断里没有首都牌面矩形，特写无从裁起（02-closeup.png 不会落盘）"
else
    set -- $plate
    IDX=$1; PL=$2; PT=$3; PW=$4; PH=$5

    # 诊断里的坐标是 **GUI 单位**，截图是设备像素。漏了这一步就会裁到别的地形上：
    # 本轮实测 GUI×2，按原值裁 123,98,141,44 里纹章色像素 = 0（那片根本没有牌）。
    GS=$(printf '%s' "$diag" | sed -nE 's/.*GUI×([0-9]+).*/\1/p')
    GS=${GS:-1}

    # 盟友格位是一行里连着写的：#0=… #1=… #5=174,115,11|185,115,11
    # 不能写 `盟友格位 #$IDX=`（#5= 前面还跟着 #0~#4），抽不到就会静默走回退值。
    slot_all=$(printf '%s' "$diag" | sed -nE 's/.*盟友格位 ([^，]*).*/\1/p')
    slots=""
    for tok in $slot_all; do
        case "$tok" in
            "#$IDX="*) slots="${tok#*=}"; break ;;
        esac
    done

    # 裁图范围 = 牌面矩形 ∪ 所有盟友格，再留边，全部乘 GUI 缩放换成设备像素
    X0=$(( (PL - 8) * GS ))
    X1=$(( (PL + PW + 8) * GS ))
    Y0=$(( (PT - 16) * GS ))
    Y1=$(( (PT + PH + 16) * GS ))
    if [ -n "$slots" ]; then
        for pr in $(printf '%s' "$slots" | tr '|' ' '); do
            sx=${pr%%[,]*}; rest=${pr#*,}; sy=${rest%%,*}; ss=${rest##*,}
            [ $((sx * GS)) -lt "$X0" ] && X0=$(( (sx - 8) * GS ))
            [ $((sy * GS)) -lt "$Y0" ] && Y0=$(( (sy - 16) * GS ))
            [ $(((sx + ss) * GS)) -gt "$X1" ] && X1=$(( (sx + ss + 8) * GS ))
            [ $(((sy + ss) * GS)) -gt "$Y1" ] && Y1=$(( (sy + ss + 16) * GS ))
        done
    fi
    [ "$X0" -lt 0 ] && X0=0
    [ "$Y0" -lt 0 ] && Y0=0
    [ "$X1" -gt "$W" ] && X1=$W
    [ "$Y1" -gt "$H" ] && Y1=$H
    CW=$((X1 - X0)); CH=$((Y1 - Y0))
    reading "closeup.rect=$X0,$Y0,$CW,$CH plate=#$IDX slots=${slots:-无} gui=${GS}x"
    reading "closeup.allys=$(printf '%s' "$diag" | sed -nE 's/.*盟友格样 ([^，]*).*/\1/p')"

    # 注意不能写成 `if python3 … | sed`：那样判的是 sed 的退出码，裁图失败也会报「已裁」。
    python3 ci/visual/crop_png.py --in "$OUT/01-overview.png" --out "$OUT/02-closeup.png" \
        --rect "$X0,$Y0,$CW,$CH" --scale 4 2>&1 | sed 's/^/  /'
    if [ -s "$OUT/02-closeup.png" ]; then
        note "  特写已裁：$OUT/02-closeup.png（$(wc -c <"$OUT/02-closeup.png") 字节，rect=$X0,$Y0,$CW,$CH）"
    else
        note "【红】裁特写失败：02-closeup.png 不存在或 0 字节（rect=$X0,$Y0,$CW,$CH）"
    fi
fi

step "9 诊断行留档"
log_lines '\[nameplate\] ally-cell' > "$OUT/ally-cell.log" || true
log_lines '\[alliance\] formed' > "$OUT/alliance.log" || true
log_lines '王国色' | tail -1 > "$OUT/polity-colors.log" || true
wc -l "$OUT"/ally-cell.log "$OUT"/alliance.log 2>/dev/null | sed 's/^/    /'

# 收尾：浮层复原、模拟速度回到 1（下一段场景要用）
srv '/worldbox ui hud on' >/dev/null
srv '/worldbox ui panel on' >/dev/null
srv '/worldbox ui labels on' >/dev/null
srv '/worldbox sim speed 1' >/dev/null
echo
echo "== 场景结束：图与读数在 $OUT =="
ls -1 "$OUT" | sed 's/^/    /'
