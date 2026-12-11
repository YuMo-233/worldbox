#!/usr/bin/env bash
# Item 218 云端场景：地图图层（王国色 / 联盟 / 战争）。
#
# 造一局「A、B 结盟，C、D 交战」，同一个机位分别拍三帧：
#   01-default.png   默认图层（王国色）—— 与改前逐像素一致的那一档，同时充当「改前产物」对照
#   02-alliance.png  联盟图层（A 与 B 同色）
#   03-war.png       战争图层（C 与 D 两种战争色，看得出互相交战）
# 四座城沿东西一排排开（A、B 在西、C、D 在东），都在机位正南正北方向上，避免艺术层的
# 竖直偏移把任何一块推出画面。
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
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)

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

# 采样用的四方形：找一块「离开局三城都远」的空地，四个政体各建一座城（人口 200 → 3 级城，
# 疆域半径 90；两两相距 220 > 2×90，四块疆域互不重叠，采样框不会串色）。
CENTER=$(awk -v board="$BOARD" -v existing_file="$OUT/city-pos-origin.txt" '
    BEGIN {
        n = 0;
        while ((getline line < existing_file) > 0) {
            split(line, f, " ");
            if (f[1] != "" && f[2] != "") { n++; ex[n] = f[1]; ez[n] = f[2] }
        }
        close(existing_file);
        best = -1; bx = board / 2; bz = board / 2;
        for (gx = 200; gx <= board - 200; gx += 64) {
            for (gz = 200; gz <= board - 200; gz += 64) {
                mind = 1e9;
                for (i = 1; i <= n; i++) {
                    dx = gx - ex[i]; dz = gz - ez[i];
                    d = sqrt(dx * dx + dz * dz);
                    if (d < mind) mind = d;
                }
                # 四座新城离中心 156 格（斜对角），要求离已有城 ≥ 260 才不会撞 settleMinDistance
                if (mind > best) { best = mind; bx = gx; bz = gz }
            }
        }
        printf "%d %d %d", bx, bz, best;
    }')
set -- $CENTER
CX=$1; CZ=$2; CLEAR=$3
echo "== 采样一排中心 ($CX,$CZ)，离最近的开局城 $CLEAR 格 =="
if [ "${CLEAR:-0}" -lt 300 ]; then
    echo "  【警告】空地不够大（$CLEAR < 300），建城可能被 settleMinDistance 拒 —— 判据会红，看下面回执" >&2
fi

# 采样用的四座城排成**东西一排、与机位同一 z**：
# 像素艺术层把棋盘画到屏幕上时整体比相机投影下移约 120 像素（云端实测：战争掩膜质心比
# 投影预测低 ~120 px），排成方阵时北面两块会被推出画面（联盟帧与默认帧逐像素相同，判据判红）。
# 同一 z、贴着画面竖直中线排开，四块疆域就都在视野里，也不受这个偏移影响。
# 间距 240 格 > 2×90（3 级城疆域半径 90），四块疆域互不重叠，掩膜不会连成一团。
CZ_ROW=$((CZ))
SPACING=240
AX=$((CX - 360)); AZ=$CZ_ROW
BX=$((CX - 120)); BZ=$CZ_ROW
CCX=$((CX + 120)); CCZ=$CZ_ROW
DX=$((CX + 360)); DZ=$CZ_ROW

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
found_for A 1 "$((CX - 360)),$CZ" "$((CX - 360)),$((CZ - 120))" "$((CX - 360)),$((CZ + 120))" \
    "$((CX - 300)),$CZ" "$((CX - 420)),$CZ"
found_for B 2 "$((CX - 120)),$CZ" "$((CX - 120)),$((CZ - 120))" "$((CX - 120)),$((CZ + 120))" \
    "$((CX - 60)),$CZ" "$((CX - 180)),$CZ"
found_for C 3 "$((CX + 120)),$CZ" "$((CX + 120)),$((CZ - 120))" "$((CX + 120)),$((CZ + 120))" \
    "$((CX + 60)),$CZ" "$((CX + 180)),$CZ"
found_for D 4 "$((CX + 360)),$CZ" "$((CX + 360)),$((CZ - 120))" "$((CX + 360)),$((CZ + 120))" \
    "$((CX + 300)),$CZ" "$((CX + 420)),$CZ"
AX=${CITY_X[1]:-0}; AZ=${CITY_Z[1]:-0}
BX=${CITY_X[2]:-0}; BZ=${CITY_Z[2]:-0}
CCX=${CITY_X[3]:-0}; CCZ=${CITY_Z[3]:-0}
DX=${CITY_X[4]:-0}; DZ=${CITY_Z[4]:-0}

echo "== 复核四座城都建成了 =="
LOG_BEFORE=$(wc -l < "$CITY_LOG" 2>/dev/null || echo 0)
srv '/worldbox sim city list'
sleep 3
city_rows "$LOG_BEFORE" > "$OUT/city-pos-all.txt"
echo "  四座城：A($AX,$AZ) B($BX,$BZ) C($CCX,$CCZ) D($DX,$DZ)；缺 $MISSING 座"

echo "== 摆关系：A(#1) 与 B(#2) 结盟；C(#3) 与 D(#4) 交战 =="
srv '/worldbox sim stance 1 2 alliance'
sleep 1
srv '/worldbox sim stance 3 4 war'
sleep 2
log_lines 'sim stance' | tail -2 | sed 's/^/    /'
log_lines 'diplomacy\|联盟' | tail -3 | sed 's/^/    /' || true

# 四座城的坐标进留档（判据不靠屏幕投影换算：它拿渲染器自己改动的像素当区域掩膜，
# 见 tools/item218_layers.py 顶部说明。这里只留住坐标，方便人核对画面）。
consts "CITY A $AX $AZ 1"
consts "CITY B $BX $BZ 2"
consts "CITY C $CCX $CCZ 3"
consts "CITY D $DX $DZ 4"
consts "CAMERA $CX 420 $CZ"
consts "WINDOW $W $H"
consts "MISSING_CITIES $MISSING"

echo "== 落机位：正俯视 $CX/420/$CZ（像素风开，疆域走艺术填充路径） =="
srv '/worldbox pixel on'
sleep 4
tp "$CX" 420 "$CZ" 135 89
# 等俯瞰段的区块/远景网格把这片地都流式加载完再拍（llvmpipe 下慢，短了会拍到半张地）。
# 这里不用 wait_plates_stable：它等的是名牌，而本场景拍图前名牌是关的。
sleep 12

# 切图层之后必须让艺术层真正重画一遍：只换图层时世界没动，实测拍到的还是上一档的画布
# （云端对比过：01 vs 02 只差 2000 来个像素=只换了边界线，01 vs 03 差 2.4 万像素=换了填充）。
# 挪一格相机再挪回来就把「视图变了」这件事交给渲染器，它会把艺术缓冲重画一遍。
refresh_view() {
    srv "/execute as @a at @s run tp @s $((CX + 2)) 420 $CZ 135 89"
    sleep 2
    srv "/execute as @a at @s run tp @s $CX 420 $CZ 135 89"
    sleep 8
}

consts "CAMERA $CX 420 $CZ"
consts "WINDOW $W $H"
consts "MISSING_CITIES $MISSING"

echo "== 画面 01：默认图层（王国色，与改前一致） =="
cli '/worldbox view maplayer kingdom'
refresh_view
shot_valid 01-default.png

echo "== 画面 02：联盟图层（A 与 B 同色） =="
cli '/worldbox view maplayer alliance'
refresh_view
shot_valid 02-alliance.png

echo "== 画面 03：战争图层（C 与 D 两种战争色） =="
cli '/worldbox view maplayer war'
refresh_view
shot_valid 03-war.png

echo "== 诊断行留档（判据读这一行对账） =="
log_lines '\[map-layer\]' > "$OUT/map-layer.log" || true
tail -6 "$OUT/map-layer.log" | sed 's/^/    /'

# 收尾：回到默认图层 + 浮层复原
cli '/worldbox view maplayer kingdom'
srv '/worldbox ui hud on'
srv '/worldbox ui panel on'
srv '/worldbox ui labels on'
srv '/worldbox sim speed 1'
echo
echo "== 场景结束：图与校准文件在 $OUT =="
ls -1 "$OUT" | sed 's/^/    /'