#!/usr/bin/env bash
# Item 248 云端场景：一局里两个联盟各自一种颜色（联盟色板独立于王国色）。
#
# 造一局「四个王国、两个互不相交的联盟（#1+#2 / #3+#4）」，同一机位拍三帧：
#   01-alliance-kingdom.png  默认图层（王国色）= 对照：四块各是政体自己的旗色
#   02-alliance-layer.png    联盟图层：左边两块同色（1 号盟），右边两块同色（2 号盟）
#   03-alliance-legend.png   联盟图层 + HUD：图例两行、两行颜色不同（G3 的主证据）
#
# 造局的三条硬约束（都是机制，不是口味）：
#   1. formAlliance 会复用已有联盟 —— 第二次 stance 只要共享一个成员，就只是并入老盟，
#      根本长不出第二个盟。所以必须造两对**完全不相交**的政体。
#   2. 一帧里要同时看见两个盟，四块就得摆紧凑：2 级城疆域半径 60，列距 180 / 行距 140。
#      像素艺术层的画面比相机投影整体偏一截（item218 云端实测约 120 像素），
#      取景留足边距，靠边那两块才不会被裁掉。
#   3. 相机守在 x≈512、z∈[282,742] 这条带里：出了带，贴边的疆域会被裁掉一半。
#
# 判据读客户端日志里的 `[map-layer]` 诊断行（渲染器重建疆域几何时打）与图例行（写完 DOM 后回读），
# 不靠肉眼；见 item248-alliances-gate.sh。图只存盘，不许 Read 回看。
#
# 用法：ci/visual/scenario/worldbox/item248-alliances.sh [语言标记] [输出目录]
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# set -u 撞到未定义变量会直接结束脚本，而 git-bash 下退出码看着跟正常结束一样：
# 挂个 trap 把出错的函数/行号打到 stderr，省一轮 8 分钟的云端排查。
trap 'echo "【场景中断】第 $LINENO 行：$BASH_COMMAND" >&2' ERR

# 只当库用：three-cities.sh 提供 lib.sh 的 HTTP 客户端与 srv / cli / tp / shot_valid /
# wait_in_sandbox / check_in_sandbox / dump_diag。
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-visual-spike}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/cloud-item248}"
mkdir -p "$OUT"

W="${VB_WINDOW_WIDTH:-854}"
H="${VB_WINDOW_HEIGHT:-480}"

CALIB="$OUT/item248-calib.txt"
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

echo "== 造第 4 个王国（丁国） =="
srv '/worldbox sim polity new 丁国'
sleep 2
log_lines 'sim polity new' | tail -2 | sed 's/^/    /'

# ---------------------------------------------------------------- 布局
# 四个政体两两结盟：#1+#2 = 1 号盟（左列），#3+#4 = 2 号盟（右列）。
# 2 级城（人口 120 → 疆域半径 60）：列距 180 让左右两块之间留 60 格空隙，
# 行距 140 让同列两块之间留 20 格空隙 —— 既互不重叠，又都落在画面正中。
# 机位 = 四块的中心 (512, 502)，四块合起来只占 300×260 格，
# 而俯瞰视野约 1006×564 格，哪怕画面整体偏 120 像素也不会裁到。
CX=512
CZ=502
COL=$((180 / 2))
ROW=$((140 / 2))
A_X=$((CX - COL)); A_Z=$((CZ - ROW))     # 国 #1  左上
B_X=$((CX - COL)); B_Z=$((CZ + ROW))     # 国 #2  左下
C_X=$((CX + COL)); C_Z=$((CZ - ROW))     # 国 #3  右上
D_X=$((CX + COL)); D_Z=$((CZ + ROW))     # 国 #4  右下
CAM_X=$CX
CAM_Z=$CZ
CITY_POP=120

echo "== 四座城的建城点（2 级城，人口 $CITY_POP，疆域半径 60） =="
echo "  1 号盟：#1 $A_X,$A_Z / #2 $B_X,$B_Z；2 号盟：#3 $C_X,$C_Z / #4 $D_X,$D_Z"
echo "  机位 $CAM_X 420 $CAM_Z（俯视 90°）"

MISSING=0
# 建城会被地形（水/陡坡）和 settleMinDistance（默认 100 格）拒，所以每个政体给一串候选点逐个试，
# 建成再记实际坐标 —— 写死一个点会碰上「没建成」，那一侧就只剩一块地。
found_for() {   # $1 标签 $2 国号；后面是候选 "x,z" 列表
    local label="$1" polity="$2"; shift 2
    local cand fx fz before after
    for cand in "$@"; do
        fx="${cand%%,*}"; fz="${cand#*,}"
        before=$(city_rows | wc -l)
        srv "/worldbox sim city found $fx $fz $polity $CITY_POP"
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
found_for A 1 "$A_X,$A_Z" "$((A_X - 40)),$A_Z" "$((A_X + 40)),$A_Z" \
    "$A_X,$((A_Z - 40))" "$A_X,$((A_Z + 40))" "$((A_X - 70)),$A_Z"
found_for B 2 "$B_X,$B_Z" "$((B_X - 40)),$B_Z" "$((B_X + 40)),$B_Z" \
    "$B_X,$((B_Z - 40))" "$B_X,$((B_Z + 40))" "$((B_X - 70)),$B_Z"
found_for C 3 "$C_X,$C_Z" "$((C_X + 40)),$C_Z" "$((C_X - 40)),$C_Z" \
    "$C_X,$((C_Z - 40))" "$C_X,$((C_Z + 40))" "$((C_X + 70)),$C_Z"
found_for D 4 "$D_X,$D_Z" "$((D_X + 40)),$D_Z" "$((D_X - 40)),$D_Z" \
    "$D_X,$((D_Z - 40))" "$D_X,$((D_Z + 40))" "$((D_X + 70)),$D_Z"
AX=${CITY_X[1]:-0}; AZ=${CITY_Z[1]:-0}
BX=${CITY_X[2]:-0}; BZ=${CITY_Z[2]:-0}
CCX=${CITY_X[3]:-0}; CCZ=${CITY_Z[3]:-0}
DX=${CITY_X[4]:-0}; DZ=${CITY_Z[4]:-0}

echo "== 复核四座城都建成了 =="
LOG_BEFORE=$(wc -l < "$CITY_LOG" 2>/dev/null || echo 0)
srv '/worldbox sim city list'
sleep 3
city_rows "$LOG_BEFORE" > "$OUT/city-pos-all.txt"
echo "  四座新城：#1($AX,$AZ) #2($BX,$BZ) #3($CCX,$CCZ) #4($DX,$DZ)；缺 $MISSING 座"

# ---------------------------------------------------------------- 两个联盟
# 两对完全不相交，才会真的生出 1 号盟与 2 号盟（共享成员会被 formAlliance 并进老盟）。
echo "== 摆关系：#1 与 #2 结盟（1 号盟）；#3 与 #4 结盟（2 号盟） =="
srv '/worldbox sim stance 1 2 alliance'
sleep 2
srv '/worldbox sim stance 3 4 alliance'
sleep 2
log_lines 'sim stance' | tail -2 | sed 's/^/    /'
log_lines 'diplomacy\|联盟' | tail -3 | sed 's/^/    /' || true

consts "CITY #1 $AX $AZ 1"
consts "CITY #2 $BX $BZ 2"
consts "CITY #3 $CCX $CCZ 3"
consts "CITY #4 $DX $DZ 4"
consts "CAMERA $CAM_X 420 $CAM_Z"
consts "WINDOW $W $H"
consts "MISSING_CITIES $MISSING"

echo "== 落机位（像素风开，疆域走艺术填充路径） =="
srv '/worldbox debug pixel on'
sleep 4
tp "$CAM_X" 420 "$CAM_Z" 0 90
sleep 10

# 来回挪 2 格：让渲染器把艺术缓冲按新机位重画一遍（否则拍到的是上一个机位的画布）。
refresh_view() {   # $1=x $2=z
    srv "/execute as @a at @s run tp @s $(($1 + 2)) 420 $2 0 90"
    sleep 2
    srv "/execute as @a at @s run tp @s $1 420 $2 0 90"
    sleep 8
}

echo "== 同一机位：默认图层 / 联盟图层 =="
cli '/worldbox view maplayer kingdom'
refresh_view "$CAM_X" "$CAM_Z"
shot_valid 01-alliance-kingdom.png
cli '/worldbox view maplayer alliance'
refresh_view "$CAM_X" "$CAM_Z"
shot_valid 02-alliance-layer.png

echo "== 开 HUD：图例行（判据读日志，不读像素） =="
# HUD 关着时 AuiHud 每 tick 拆文档，图例行一行都打不出来，所以这一帧必须开 HUD。
# 面板与名牌仍关着，机位不动 —— 03 与 01/02 同机位，方便人眼对账。
srv '/worldbox ui hud on'
srv '/worldbox ui panel off'
srv '/worldbox ui labels off'
srv '/worldbox ui territory mode fill'
sleep 4
cli '/worldbox view maplayer alliance'
refresh_view "$CAM_X" "$CAM_Z"
shot_valid 03-alliance-legend.png

echo "== 诊断行留档（判据读这一行对账） =="
log_lines '\[map-layer\]' > "$OUT/map-layer.log" || true
tail -10 "$OUT/map-layer.log" | sed 's/^/    /'

# 服务端联盟名册：图例里的联盟名必须与它逐字对上（判据的独立来源）。
# 显式带王国号：控制台没有绑定玩家，走「普通玩家只看自己联盟」那条分支会直接返回失败。
# 名册**从客户端日志里抓**，不读 HTTP 回包：集成服务端与客户端同进程，指令回显就落在同一份
# stdout（client.log）里；而 scaffold 的 mc.runCommand 回包只有
# `{"ok":true,"result":"success (count=N): <指令原文>"}`，联盟名根本不在回包里。
vb_server_cmd '/worldbox diplo alliance list 1' >"$OUT/diplo-call.json" 2>&1 || true
sleep 2
log_lines '联盟 #' >"$OUT/diplo-roster.txt" || true
echo "  服务端联盟名册："
grep -a '联盟 #' "$OUT/diplo-roster.txt" | sed 's/^/    /' || echo "    （日志里没有联盟行）"

# 收尾：回到默认图层 + 浮层复原
cli '/worldbox view maplayer kingdom'
srv '/worldbox ui hud on'
srv '/worldbox ui panel on'
srv '/worldbox ui labels on'
srv '/worldbox sim speed 1'
echo
echo "== 场景结束：图与校准文件在 $OUT =="
ls -1 "$OUT" | sed 's/^/    /'
