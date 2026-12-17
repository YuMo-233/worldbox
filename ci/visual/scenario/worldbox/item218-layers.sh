#!/usr/bin/env bash
# Item 218 云端场景：地图图层（王国色 / 联盟 / 战争）。
#
# 造一局「三个王国结盟，其中盟主又与第四个王国交战」，两对政体各拍两帧（同机位，世界冻结）：
#   01-alliance-kingdom.png  对准联盟那两块（#1、#3，都不是盟主），默认图层（王国色）= 改前产物
#   02-alliance-layer.png    同机位，联盟图层（#1、#3 同色）
#   03-war-kingdom.png       对准交战那两块（#2、#4），默认图层
#   04-war-layer.png         同机位，战争图层（#2 与 #4 两种战争色）
#
# 这两块为什么这么取（都是判据本身规定的，不是口味）：
#   1. 取样块不能是盟主：#2 发起联盟，盟色就取发起国的王国色（DiplomacyOffice 结盟那行），
#      所以盟主那块地在联盟图层下颜色分毫不变，判据「两块各自位移 ≥ DIFF_MIN」对它永远不成立。
#   2. 盟主必须落在交战对里：盟主的战争档颜色若不是战争色，就还是自己的王国色 = 盟色，
#      判据 0 的「战争档颜色落在联盟档色板里 = 两套图层互相污染」当场判红。
# 于是：#2 发起联盟（#1、#3 入盟，取样取 #1/#3），#2 与 #4 交战（取样取 #2/#4）。
# 为什么分两个机位：像素艺术层的画面比相机投影整体偏一截（云端实测约 120 像素），
# 四块疆域塞进同一帧时靠边那一对会被裁掉大半（实测联盟那对只剩 391 像素）。
#
# 判据读两类读数，都不靠肉眼：
#   1. 客户端日志里的图层诊断行 `[map-layer] mode=… colors=…`（渲染器重建疆域几何时打）；
#   2. 像素：tools/item218_layers.py 在「A/B/C/D 各自疆域区域」上采样平均色。
#      区域不是目测的：本脚本用客户端现成的 `/worldbox view picktest <屏幕像素>`
#      （屏幕 → 地面反解口）标定「屏幕像素 ↔ 世界坐标」，落在 $OUT/item218-calib.txt，
#      判据工具据此把疆域中心换算成屏幕方框。
#
# 图只存盘，不许 Read 回看；判据见 item218-layers-gate.sh。
#
# 用法：ci/visual/scenario/worldbox/item218-layers.sh [语言标记] [输出目录]
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# set -u 撞到未定义变量会直接结束脚本，而 git-bash 下退出码看着跟正常结束一样：
# 上一版就是这样「造完局就静默没影了」，日志里只有一行 `CAM_X: unbound variable`。
# 挂个 trap 把出错的函数/行号打到 stderr，省一轮 8 分钟的云端排查。
trap 'echo "【场景中断】第 $LINENO 行：$BASH_COMMAND" >&2' ERR

# 只当库用：three-cities.sh 提供 lib.sh 的 HTTP 客户端与 srv / cli / tp / shot_valid /
# wait_in_sandbox / check_in_sandbox / wait_plates_stable / dump_diag。
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-visual-spike}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/cloud-item218}"
mkdir -p "$OUT"

# 判据按 854×480 定采样框（options.txt 的 overrideWidth/Height 都是 0 = 自动档）。
W="${VB_WINDOW_WIDTH:-854}"
H="${VB_WINDOW_HEIGHT:-480}"
BOARD="${VB_BOARD_SIZE:-1024}"

CALIB="$OUT/item218-calib.txt"
: > "$CALIB"
consts() { printf '%s\n' "$*" >> "$CALIB"; }

CITY_LOG="${VB_RUN_LOG:-build/visual-client.log}"
# 客户端日志：云端 UTF-8，本机 Git Bash 是 GBK（先按 UTF-8 找，找不到再转码）。
log_lines() {
    local pattern="$1" log="$CITY_LOG"
    [ -f "$log" ] || return 0
    if grep -aq -- "$pattern" "$log"; then
        grep -a -- "$pattern" "$log"
    else
        grep -a 'worldbox\|WorldBoxMod' "$log" | iconv -f GBK -t UTF-8 -c | grep -a -- "$pattern"
    fi
}

# 城列表行：`[worldbox] sim city: #3 赤岩港 国2 @900,24 人口27 等级1 …` → `x z 国号 等级`
city_rows() {
    local from="${1:-0}"
    [ -f "$CITY_LOG" ] || return 0
    tail -n "+$((from + 1))" "$CITY_LOG" 2>/dev/null | grep -a 'sim city: #' | awk '
        {
            polity = 0; tier = 0; pos = "";
            for (i = 1; i <= NF; i++) {
                if ($i ~ /^国[0-9]+$/) { gsub(/[^0-9]/, "", $i); polity = $i + 0 }
                if ($i ~ /^等级[0-9]+$/) { t = $i; gsub(/[^0-9]/, "", t); tier = t + 0 }
                if ($i ~ /^@-?[0-9]+,-?[0-9]+$/) { pos = substr($i, 2) }
            }
            if (pos != "") { split(pos, xy, ","); print xy[1], xy[2], polity, tier }
        }'
}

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

echo "== 冻结世界（时间 / 天气 / 模拟速度 0：三帧之间只有图层在变） =="
srv '/gamemode spectator Dev'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'
srv '/worldbox sim speed 0'
srv '/worldbox ui hud off'
srv '/worldbox ui panel off'
srv '/worldbox ui labels off'
srv '/worldbox ui territory mode fill'
sleep 2

echo "== 三国开局（政体 #1 #2 #3，各有都城） =="
srv "/worldbox setup three $SEED"
# setup three 要现造三座城，云端实测会超过 scaffold 的 30 秒命令回执窗口，回包是
# {"ok":false,"error":"timeout"}（命令本身在服务端跑完了）。所以不看回包，改成轮询城数。
TRIES=0
while [ "$TRIES" -lt 12 ]; do
    srv '/worldbox sim city list'
    sleep 3
    CITY_COUNT=$(city_rows | wc -l)
    if [ "$CITY_COUNT" -ge 3 ]; then
        echo "  三国已就位（$CITY_COUNT 座城）"
        break
    fi
    TRIES=$((TRIES + 1))
    echo "  等三国开局：当前 $CITY_COUNT 座城（第 $TRIES 次）"
    sleep 5
done
srv '/worldbox sim tick 1'
sleep 3

echo "== 读开局三城的位置 =="
srv '/worldbox sim city list'
sleep 3
city_rows > "$OUT/city-pos-origin.txt"
echo "  读到 $(wc -l < "$OUT/city-pos-origin.txt") 座城："
head -20 "$OUT/city-pos-origin.txt" | sed 's/^/    /'

echo "== 造第 4 个王国（D） =="
srv '/worldbox sim polity new 丁国'
sleep 2
log_lines 'sim polity new' | tail -2 | sed 's/^/    /'

# 这里不再动态挑中心：机位必须落在「x≈512、z∈[282,742]」这条带里（见下面坐标那段注释），
# 位置是算好的，不由「离开局城最远」决定。
echo "== 四座城的目标坐标：联盟那对（#1/#3）$((512 - 110)),350 / $((512 + 110)),350；交战那对（#2/#4）$((512 - 110)),700 / $((512 + 110)),700 =="

# 四座城摆成两对：北（z=350）是联盟那两块（左 #1、右 #3），南（z=700）是交战那两块（左 #2、右 #4）；
# 每对东西向并排、相距 220。边长 220 > 2×90（3 级城疆域半径 90），四块疆域互不重叠。
#
# 坐标为什么是这个数：像素艺术层在棋盘边缘会把视野裁掉一半（实测相机贴着北缘时，
# 那一对疆域只剩 400 来像素；贴着南缘时整块跑到画面右半边之外）。而棋盘 1024 格、
# 俯瞰视野约 1006×564 格，所以**相机必须落在 x≈512、z∈[282,742] 这一条带里**。
# 于是两个机位放在 z=350 与 z=700（都在带内），各自正对一对。
CX=512
ALLIANCE_Z=350
WAR_Z=700
HALF=110
AX=$((CX - HALF)); AZ=$ALLIANCE_Z
BX=$((CX + HALF)); BZ=$ALLIANCE_Z
CCX=$((CX - HALF)); CCZ=$WAR_Z
DX=$((CX + HALF)); DZ=$WAR_Z
CAM_ALLIANCE_X=$CX
CAM_ALLIANCE_Z=$ALLIANCE_Z
CAM_WAR_X=$CX
CAM_WAR_Z=$WAR_Z

echo "== 给四个政体各建一座 3 级城（人口 200，疆域半径 90） =="
MISSING=0
# 建城会被地形（水/陡坡）和 settleMinDistance 拒，所以每个政体给一串候选点逐个试，
# 建成再记实际坐标 —— 上一版写死一个点，(160,200) 直接没建成，联盟那一侧只剩一块地。
found_for() {   # $1 标签 $2 国号；后面是候选 "x,z" 列表
    local label="$1" polity="$2"; shift 2
    local cand fx fz before after
    for cand in "$@"; do
        fx="${cand%%,*}"; fz="${cand#*,}"
        before=$(city_rows | wc -l)
        srv "/worldbox sim city found $fx $fz $polity 200"
        sleep 2
        srv '/worldbox sim city list'
        sleep 2
        after=$(city_rows | wc -l)
        if [ "$after" -gt "$before" ]; then
            echo "  $label：国$polity 城 ($fx,$fz) ✓"
            CITY_X[$polity]=$fx
            CITY_Z[$polity]=$fz
            return 0
        fi
        echo "  $label：($fx,$fz) 没建成，换下一个候选"
    done
    echo "  【警告】$label：国$polity 所有候选点都建不成" >&2
    MISSING=$((MISSING + 1))
    return 1
}
declare -A CITY_X CITY_Z
found_for A 1 "$AX,$AZ" "$((AX - 40)),$AZ" "$((AX + 40)),$AZ" \
    "$AX,$((AZ - 40))" "$AX,$((AZ + 40))"
found_for B 3 "$BX,$BZ" "$((BX - 40)),$BZ" "$((BX + 40)),$BZ" \
    "$BX,$((BZ - 40))" "$BX,$((BZ + 40))"
found_for C 2 "$CCX,$CCZ" "$((CCX - 40)),$CCZ" "$((CCX + 40)),$CCZ" \
    "$CCX,$((CCZ - 40))" "$CCX,$((CCZ + 40))"
found_for D 4 "$DX,$DZ" "$((DX - 40)),$DZ" "$((DX + 40)),$DZ" \
    "$DX,$((DZ - 40))" "$DX,$((DZ + 40))"
AX=${CITY_X[1]:-0}; AZ=${CITY_Z[1]:-0}
BX=${CITY_X[3]:-0}; BZ=${CITY_Z[3]:-0}
CCX=${CITY_X[2]:-0}; CCZ=${CITY_Z[2]:-0}
DX=${CITY_X[4]:-0}; DZ=${CITY_Z[4]:-0}

echo "== 复核四座城都建成了 =="
LOG_BEFORE=$(wc -l < "$CITY_LOG" 2>/dev/null || echo 0)
srv '/worldbox sim city list'
sleep 3
city_rows "$LOG_BEFORE" > "$OUT/city-pos-all.txt"
echo "  四座城：A($AX,$AZ) B($BX,$BZ) C($CCX,$CCZ) D($DX,$DZ)；缺 $MISSING 座"

echo "== 摆关系：#2 发起联盟（#1、#3 入盟）；#2 与 #4 交战 =="
srv '/worldbox sim stance 2 1 alliance'
sleep 1
srv '/worldbox sim stance 2 3 alliance'
sleep 1
srv '/worldbox sim stance 2 4 war'
sleep 2
log_lines 'sim stance' | tail -3 | sed 's/^/    /'
log_lines 'diplomacy\|联盟' | tail -3 | sed 's/^/    /' || true

# 四座城的坐标进留档（判据不靠屏幕投影换算：它拿渲染器自己改动的像素当区域掩膜，
# 见 tools/item218_layers.py 顶部说明。这里只留住坐标，方便人核对画面）。
consts "CITY A $AX $AZ 1"
consts "CITY B $BX $BZ 3"
consts "CITY C $CCX $CCZ 2"
consts "CITY D $DX $DZ 4"
consts "CAMERA_ALLIANCE $CAM_ALLIANCE_X 420 $CAM_ALLIANCE_Z"
consts "CAMERA_WAR $CAM_WAR_X 420 $CAM_WAR_Z"
consts "WINDOW $W $H"
consts "MISSING_CITIES $MISSING"

echo "== 落机位（两个机位各拍两帧）：像素风开，疆域走艺术填充路径 =="
srv '/worldbox debug pixel on'
sleep 4

# 为什么分两个机位：像素艺术层把世界画到屏幕上时比相机投影整体偏一截（云端实测约 120 像素），
# 四块疆域硬塞进同一帧时，靠画面边缘那一对总被裁掉一半以上（实测联盟那对只剩 391 像素）。
# 于是「联盟那两块（#1/#3）」和「交战那两块（#2/#4）」各用一个机位、各自落在画面正中：与偏移无关，稳。
# 机位 = 那一对的中心；两城相距 220 格、疆域半径 90，画面竖直半高 282 格，两块都装得下。
tp "$CAM_ALLIANCE_X" 420 "$CAM_ALLIANCE_Z" 0 90
sleep 10

# 来回挪 2 格：让渲染器把艺术缓冲按新机位重画一遍（否则拍到的是上一个机位的画布）。
refresh_view() {   # $1=x $2=z
    srv "/execute as @a at @s run tp @s $(($1 + 2)) 420 $2 0 90"
    sleep 2
    srv "/execute as @a at @s run tp @s $1 420 $2 0 90"
    sleep 8
}

consts "CAMERA_ALLIANCE $CAM_ALLIANCE_X 420 $CAM_ALLIANCE_Z"
consts "CAMERA_WAR $CAM_WAR_X 420 $CAM_WAR_Z"
consts "WINDOW $W $H"
consts "MISSING_CITIES $MISSING"

echo "== 联盟那一对：默认图层 / 联盟图层 =="
cli '/worldbox view maplayer kingdom'
refresh_view "$CAM_ALLIANCE_X" "$CAM_ALLIANCE_Z"
shot_valid 01-alliance-kingdom.png
cli '/worldbox view maplayer alliance'
refresh_view "$CAM_ALLIANCE_X" "$CAM_ALLIANCE_Z"
shot_valid 02-alliance-layer.png

echo "== 交战那一对：默认图层 / 战争图层 =="
cli '/worldbox view maplayer kingdom'
tp "$CAM_WAR_X" 420 "$CAM_WAR_Z" 0 90
sleep 6
refresh_view "$CAM_WAR_X" "$CAM_WAR_Z"
shot_valid 03-war-kingdom.png
cli '/worldbox view maplayer war'
refresh_view "$CAM_WAR_X" "$CAM_WAR_Z"
shot_valid 04-war-layer.png

echo "== 诊断行留档（判据读这一行对账） =="
log_lines '\[map-layer\]' > "$OUT/map-layer.log" || true
tail -6 "$OUT/map-layer.log" | sed 's/^/    /'

# ---------------------------------------------------------------- X 键循环 + HUD 常驻行 + 联盟图例
# 这三条判据（判据 5/6/7）读客户端日志里的 `[map-layer] key=X / hud= / legend=`，**不读像素**：
# 判据要的是「按键真的在循环」和「HUD 行逐字等于该图层的 label()」、图例名与服务端名册逐字对上。
# 开 HUD 才能跑：HUD 关着时 AuiHud 每 tick 拆文档，图例行一行都打不出来。面板与名牌仍关着，
# 机位回到联盟那一对，让 05/06 与 01/02 同机位，方便人眼对账。
echo "== X 键循环 + HUD 常驻行 + 联盟图例（判据读日志，不读像素） =="
srv '/worldbox ui hud on'
srv '/worldbox ui panel off'
srv '/worldbox ui labels off'
srv '/worldbox ui territory mode fill'
sleep 4
# 先复位到 kingdom：X 从 kingdom 起 → alliance → war → kingdom，三下要从一个档开始才谈得上顺序
cli '/worldbox view maplayer kingdom'
sleep 4
tp "$CAM_ALLIANCE_X" 420 "$CAM_ALLIANCE_Z" 0 90
sleep 8
refresh_view "$CAM_ALLIANCE_X" "$CAM_ALLIANCE_Z"

# 服务端联盟名册：图例里的联盟名必须与它逐字对上（判据 7 的独立来源，见 tools/item218_layers.py）。
# 显式带 #2：控制台没有绑定玩家，走「普通玩家只看自己联盟」那条分支会直接返回失败。
# 名册**从客户端日志里抓**，不读 HTTP 回包：集成服务端与客户端同进程，指令的回显就落在同一份
# stdout（client.log）里；而 scaffold 的 mc.runCommand 回包只有
# `{"ok":true,"result":"success (count=N): <指令原文>"}`，联盟名根本不在回包里
#（实测回包：`success (count=1): worldbox diplo alliance list 2`）。
# 所以这一步先真的把指令跑掉，再把日志里的 `联盟 #<id> <名字>` 行落成名册文件给判据对账。
vb_server_cmd '/worldbox diplo alliance list 2' >"$OUT/diplo-call.json" 2>&1 || true
sleep 2
log_lines '联盟 #' >"$OUT/diplo-roster.txt" || true
echo "  服务端联盟名册："
grep -a '联盟 #' "$OUT/diplo-roster.txt" | sed 's/^/    /' || echo "    （日志里没有联盟行）"

# 日志里每多一行 `key=X`，就是客户端真的把这一次按下消费掉了（快照重发/渲染重建都会晚一帧，
# 所以按一下之后轮询行数，不靠固定 sleep —— 固定 sleep 在云端会漏判，上一轮 241 栽在这上面）。
count_key_presses() { { log_lines '\[map-layer\] key=X' || true; } | wc -l; }

press_x() { # $1=这一下应该切到的图层（alliance / war / kingdom） $2=等待秒数
    local want="$1" limit="${2:-40}" before after i
    before=$(count_key_presses)
    # 与 item216 的 key B 同一个通道：/api/input/key，已实测能落到 KeyMapping
    vb_post /api/input/key '{"key":"X"}' > /dev/null
    for ((i = 0; i < limit; i++)); do
        after=$(count_key_presses)
        if [ "$after" -gt "$before" ]; then
            break
        fi
        sleep 1
    done
    if [ "$after" -le "$before" ]; then
        echo "  【警告】按 X 后日志里没有多出 key=X 行（想要 mode=$want）：按键没落到客户端" >&2
        return 1
    fi
    # 等 HUD 行与图例按这一档对账完：AuiHud 每 tick 与快照对账一次，留三秒足够
    sleep 3
    echo "  按下 X（日志第 $((before + 1)) 行）→ $want，行数 $before -> $after"
}

press_x alliance || true
shot_valid 05-alliance-layer-hud.png
press_x war || true
shot_valid 06-war-layer-hud.png
press_x kingdom || true

echo "== 图例与 HUD 行读数留档（判据读这一节对账） =="
log_lines '\[map-layer\]' > "$OUT/map-layer-keys.log" || true
tail -14 "$OUT/map-layer-keys.log" | sed 's/^/    /'

# 收尾：回到默认图层 + 浮层复原
cli '/worldbox view maplayer kingdom'
srv '/worldbox ui hud on'
srv '/worldbox ui panel on'
srv '/worldbox ui labels on'
srv '/worldbox sim speed 1'
echo
echo "== 场景结束：图与校准文件在 $OUT =="
ls -1 "$OUT" | sed 's/^/    /'