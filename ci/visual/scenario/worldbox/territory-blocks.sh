#!/usr/bin/env bash
# worldbox / Item 166：疆域色块与边界改造的云端取图场景。
#
# 复用 three-cities.sh 的库层（建世界 / 进沙盘 / 冻结 / 拍图与重拍判据），
# 只在其上加「铺城 + 捏沙/雪台面 + 各机位拍图」这一段。
#
# 出图清单（第 C 项验收证据，全部只存盘不 Read 回看）：
#   01-wide-ortho.png        俯瞰城群一整块（pixel on，走艺术填充路径）
#   02-teal-topdown.png      青色王国对比度（俯视青色王国的城）
#   03-sand-border.png       沙底色上的双层边界（沙台面用 /worldbox sculpt 捏出来）
#   04-snow-border.png       雪底色上的双层边界（同上）
#   05-height-raw.png        高度口径 A（surfaceYAt），同机位
#   06-height-rendered.png   高度口径 B（renderedTopYAt，默认），同机位
#   07-near3d-on.png         近景 3D 疆域开（只画 1 格宽边界线）
#   08-near3d-off.png        近景 3D 疆域关（同机位对照）
#   09-near3d-zoomout.png    近景 3D 拉远
#   10-march-white.png       行军虚线（纯白）
#   11-diagonal-closeup.png  斜线边界局部放大（像素俯视，双层边界；Item 166 转角断口的证据帧）
#   12-near3d-diagonal-on.png  近景 3D 平视斜线边界（疆域开，单层王国色线）
#   13-near3d-diagonal-off.png 同上，疆域关（同机位对照）
#
# 用法：ci/visual/scenario/worldbox/territory-blocks.sh [--scenes=a,b] [输出目录]
#   分组：wide teal border height near3d diag march（默认 all），也可用环境变量 VB_SCENES。
#   改造前基线跑时只拍 "wide,teal,border,march"（高度口径开关与近景只画线在旧版不存在）。
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)

# 只当库用：three-cities.sh 在 VB_SCENE_LIB_ONLY=1 时只定义 helper 与机位常量就返回。
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-visual-spike}"
SCENES_ARG=""
POSITIONAL=""
for arg in "$@"; do
    case "$arg" in
        --scenes=*) SCENES_ARG="${arg#*=}" ;;
        --points=*) : ;;   # 兼容旧调用：台面改成按锚城算，不再需要外部传机位
        en_us|zh_cn) : ;;  # workflow 把 lang 当第一个场景参数传进来，本场景不切语言
        *) POSITIONAL="$arg" ;;
    esac
done
[ -n "$SCENES_ARG" ] && VB_SCENES="$SCENES_ARG"
OUT="${POSITIONAL:-${VB_SHOT_DIR:-docs/debug_shots/cloud-item166}}"
mkdir -p "$OUT"

want() { [[ "${VB_SCENES:-all}" == "all" || " ${VB_SCENES} " == *" $1 "* ]]; }
# 机位/台面坐标落盘给门禁脚本用（门禁要靠它定位画面中心与台面底色）。
consts() { printf '%s=%s\n' "$1" "$2" >> "$OUT/scene-consts.txt"; }
: > "$OUT/scene-consts.txt"
# 像素层先切好再等一帧，否则拍到的是切换瞬间的残帧。
pixel_on() { srv '/worldbox debug pixel on'; sleep 4; }
pixel_off() { srv '/worldbox debug pixel off'; sleep 4; }

# 沙盘边长（SandboxParams.DEFAULT_SIZE = 1024）。补城与机位都在这个范围里算。
BOARD="${VB_BOARD_SIZE:-1024}"

# 沙/雪台面：用 /worldbox sculpt 把一片圆盘捏成「整片同高」，不依赖原地形高度：
#   raise 32 → 全部夹到上限 95 → 第一格空气 96 → above=30 → SNOW
#   再从 95 降 29 → 66 → 第一格空气 67 → above=1 → SAND
# 半径 30 的圆 2827 列，远低于 SculptService 单次 20000 列上限，一条指令一次做完。
make_patch() {
    local x="$1" z="$2" kind="$3"
    # raise 一次就能到顶（配置上限 95）；lower 走 3 段，单段 update 量小，避免服务端
    # mc.runCommand 的 10 秒超时（实测一次性 `lower 30 29` 在云端超时，沙台面就停在雪的
    # 高度上——像素调色板里沙/雪同槽，图上分不出，但读数会写成「沙」而实际是雪）。
    srv "/worldbox sculpt at $x $z raise 30 32"
    sleep 2
    if [ "$kind" = sand ]; then
        srv "/worldbox sculpt at $x $z lower 30 10"
        sleep 2
        srv "/worldbox sculpt at $x $z lower 30 10"
        sleep 2
        srv "/worldbox sculpt at $x $z lower 30 9"
        sleep 2
    fi
}

# 浮层全关 + 稳定帧拍照（沿用 three-cities 的干净帧判据，门禁只看这些帧）。
clean_shot() {
    local name="$1" group="$2"; shift 2
    [ -n "$group" ] || true
    tp "$@"
    sleep 8
    wait_plates_stable 20
    srv '/worldbox ui hud off'
    srv '/worldbox ui panel off'
    sleep 3
    shot_valid "$name"
    srv '/worldbox ui panel on'
    srv '/worldbox ui hud on'
    sleep 2
}

# 建世界 -> 进沙盘 -> 冻结 -> 三城 -> 推进 -> 补城。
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

echo "== 冻结世界（时间 / 天气 / 旁观） =="
srv '/gamemode spectator Dev'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'

echo "== 铺场景：三城 -> 第 60 天 -> 补城 =="
srv "/worldbox setup three $SEED"
sleep 3
srv '/worldbox sim attack 1 2'
srv '/worldbox sim tick 40'
sleep 3
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'
srv '/worldbox ui labels on'
sleep 3

# 城列表：指令回执走 HTTP（拿不到多行文本），只能读客户端日志。
# 日志行形如 `[worldbox] sim city: #3 赤岩港 国2 @900,24 人口27 等级1 …`，
# 抽成 `x z 国号 等级`，拿不到的列写 0。
CITY_LOG="${VB_RUN_LOG:-build/visual-client.log}"
city_rows() {
    local log="$1" from="${2:-0}"
    [ -f "$log" ] || return 0
    tail -n "+$((from + 1))" "$log" | grep -a 'sim city: #' | awk '
        {
            polity = 0; tier = 0; pos = "";
            for (i = 1; i <= NF; i++) {
                # 国号/等级在日志里是连写的（`国1` `等级2`），先把非数字剥掉再比。
                if ($i ~ /^国[0-9]+$/) { gsub(/[^0-9]/, "", $i); polity = $i + 0 }
                if ($i ~ /^等级[0-9]+$/) { t = $i; gsub(/[^0-9]/, "", t); tier = t + 0 }
                if ($i ~ /^@-?[0-9]+,-?[0-9]+$/) { pos = substr($i, 2) }
            }
            if (pos != "") { split(pos, xy, ","); print xy[1], xy[2], polity, tier }
        }'
}
srv '/worldbox sim city list'
sleep 3
city_rows "$CITY_LOG" > "$OUT/city-pos.txt"
C1_X=$(awk 'NR==1{print $1}' "$OUT/city-pos.txt"); C1_Z=$(awk 'NR==1{print $2}' "$OUT/city-pos.txt")
C2_X=$(awk 'NR==2{print $1}' "$OUT/city-pos.txt"); C2_Z=$(awk 'NR==2{print $2}' "$OUT/city-pos.txt")
if [ -z "${C1_X:-}" ] || [ -z "${C2_X:-}" ]; then
    echo "  【警告】日志里没读到初始城坐标，机位退化到棋盘中心一带" >&2
    C1_X=480; C1_Z=768; C2_X=1000; C2_Z=24
fi
echo "  初始城：#1 ($C1_X,$C1_Z)  #2 ($C2_X,$C2_Z)  共 $(wc -l < "$OUT/city-pos.txt") 座"
cat "$OUT/city-pos.txt" | head -30

# 补城：以城#1 为锚，5×5 网格偏移（间距 90），落在棋盘内就建；失败的略过。
if want wide; then
    echo "== 补城（5×5 网格偏移，棋盘内的点逐座试建） =="
    OFFS='-180,-180 -90,-180 0,-180 90,-180 180,-180
-180,-90 -90,-90 0,-90 90,-90 180,-90
-180,0 -90,0 90,0 180,0
-180,90 -90,90 0,90 90,90 180,90
-180,180 -90,180 0,180 90,180 180,180'
    for off in $OFFS; do
        ox="${off%%,*}"; oz="${off#*,}"
        fx=$((C1_X + ox)); fz=$((C1_Z + oz))
        [ "$fx" -ge 0 ] && [ "$fz" -ge 0 ] && [ "$fx" -lt "$BOARD" ] && [ "$fz" -lt "$BOARD" ] || continue
        srv "/worldbox sim city found $fx $fz"
        sleep 1
    done
    LOG_BEFORE=$(wc -l < "$CITY_LOG" 2>/dev/null || echo 0)
    srv '/worldbox sim city list'
    sleep 3
    city_rows "$CITY_LOG" "$LOG_BEFORE" > "$OUT/city-pos-25.txt"
    echo "  补城后新增：$(wc -l < "$OUT/city-pos-25.txt") 座"
fi

echo "== 画面 01：俯瞰城群（艺术填充，正交） =="
if want wide; then
    W_X=$C1_X; W_Z=$C1_Z
    consts CAM_X "$W_X"; consts CAM_Z "$W_Z"; consts CAM_Y 420
    pixel_on
    # 差分对照帧要求两帧之间**只有**疆域在变：把模拟速度压到 0（行军单位、小人都不动），
    # 世界时间在场景里也已冻结。拍完 01b 再恢复 1 倍速。
    srv '/worldbox sim speed 0'
    sleep 2
    clean_shot 01-wide-ortho.png wide "$W_X" 420 "$W_Z" 135 89
    # 对照帧（同一机位）：把疆域画法关掉再拍一张，门禁用两张图的像素差分取
    # 「疆域掩膜」，比按色相猜颜色稳——像素视图把颜色吸附到调色板上，
    # 同一王国色压在沙/草/森林上会变成好几种色相，任何单一色相窗口都盖不全。
    srv '/worldbox ui hud off'
    srv '/worldbox ui panel off'
    srv '/worldbox ui territory mode off'
    # 艺术层的重建节流最长 5 秒（TerritoryArtLayer.rebuildIntervalMillis），关掉后等 12 秒
    # 再拍，否则拍到的还是带疆域的旧画布，差分直接作废。
    sleep 12
    shot_valid 01b-wide-off.png
    srv '/worldbox ui territory mode fill'
    srv '/worldbox ui panel on'
    srv '/worldbox ui hud on'
    srv '/worldbox sim speed 1'
    sleep 3
fi

# 双色边界专项：给国2 在城#1 斜向 100~130 格内补一座城，让近景斜线两侧分别是橙/青。
# 只建一座（候选点彼此都小于 settleMinDistance=100，其余会自然被拒），
# 放在 wide 补城之后，避免占掉 5×5 网格的点位。
if want near3d || want diag; then
    echo "== 补青绿近邻城（国2，2 级城贴国1 城，供双色边界判据） =="
    # 边界要两种颜色同时出现：新城建成 3 级（人口 200 → 疆域半径 90），
    # 与最近的国1 城（1 级，半径 40）相距 ≤130 才交叠——但 wide 的 5×5 网格间距 90，
    # 城#1 周围 104~135 的环全被网格城占住（settleMinDistance=100 会拒）。
    # 于是改到网格角点外侧：网格角 (C1±180,C1±180)，新城放在角外 85,85（=角点 120 格、
    # 斜向对得上），同时离其余网格城 >100；只建一座，候选点逐座试（水/坡会拒）。
    TEAL_OK=0
    for cand in "$((C1_X - 265)) $((C1_Z - 265))"                 "$((C1_X + 265)) $((C1_Z - 265))"                 "$((C1_X + 265)) $((C1_Z + 265))"                 "$((C1_X - 265)) $((C1_Z + 265))"; do
        set -- $cand; fx=$1; fz=$2
        [ "$fx" -ge 40 ] && [ "$fz" -ge 40 ] && [ "$fx" -lt "$((BOARD - 40))" ]             && [ "$fz" -lt "$((BOARD - 40))" ] || continue
        RESP=$(vb_server_cmd "/worldbox sim city found $fx $fz 2 200")
        log_reply "$RESP" "/worldbox sim city found $fx $fz 2 200"
        case "$RESP" in *'count=1'*) TEAL_OK=1; break ;; esac
        sleep 1
    done
    if [ "$TEAL_OK" -eq 0 ]; then
        echo "  【警告】国2 2 级近邻城没建成，12/13 会退化到单色边界" >&2
    fi
    LOG_BEFORE=$(wc -l < "$CITY_LOG" 2>/dev/null || echo 0)
    srv '/worldbox sim city list'
    sleep 3
    city_rows "$CITY_LOG" "$LOG_BEFORE" | awk '$3 == 2' >> "$OUT/city-pos-25.txt"
    # city-pos-25.txt 是全量城列表（sim city list 每轮打印所有城），里面有初始的远国2 城；
    # 「近邻」要按离城#1 最近挑，不能拿第一行。
    TEAL_NEAR=$(awk -v cx="$C1_X" -v cz="$C1_Z" '
        $3 == 2 {
            d = ($1 - cx) * ($1 - cx) + ($2 - cz) * ($2 - cz)
            if (best == "" || d < best) { best = d; bx = $1; bz = $2 }
        }
        END { if (bx != "") print bx, bz }' "$OUT/city-pos-25.txt")
    if [ -n "$TEAL_NEAR" ]; then
        set -- $TEAL_NEAR; echo "  国2 近邻城 ($1,$2)"
        consts TEAL_NEAR_X "$1"; consts TEAL_NEAR_Z "$2"
    else
        echo "  【警告】国2 近邻城没找到，12/13 会退化到单色边界" >&2
    fi
fi

echo "== 画面 02：青色王国（俯视青色王国的城） =="
if want teal; then
    pixel_on
    # 青色 = 国2（AI_COLORS[1] = #00A693）。挑国2 里离棋盘边最远的那座，帧内才不会一半是棋盘外的天空。
    TEAL=$(awk -v w="$BOARD" '
        $3 == 2 {
            mz = $2 < w - $2 ? $2 : w - $2
            mx = $1 < w - $1 ? $1 : w - $1
            key = mz * 1000 + mx
            if (key > best) { best = key; bx = $1; bz = $2 }
        }
        END { if (bx != "") print bx, bz }' "$OUT/city-pos.txt")
    if [ -z "$TEAL" ]; then TEAL="$C2_X $C2_Z"; echo "  【警告】没找到国2 的城，青绿机位退到城#2" >&2; fi
    set -- $TEAL; T_X=$1; T_Z=$2
    echo "  青绿机位：国2 城 ($T_X,$T_Z)"
    consts TEAL_X "$T_X"; consts TEAL_Z "$T_Z"
    clean_shot 02-teal-topdown.png teal "$T_X" 150 "$T_Z" 135 89
fi

echo "== 画面 03 / 04：沙 / 雪底色上的双层边界 =="
if want border; then
    pixel_on
    # 锚城 = 等级 ≥2 且离棋盘中心最近的城（等级 2 的疆域半径 60，边界圆正好落在台面里）。
    ANCHOR=$(awk -v cx=$((BOARD / 2)) -v cz=$((BOARD / 2)) '
        $4 >= 2 {
            d = ($1 - cx) ^ 2 + ($2 - cz) ^ 2
            if (best == "" || d < best) { best = d; bx = $1; bz = $2 }
        }
        END { if (bx != "") print bx, bz }' "$OUT/city-pos.txt")
    if [ -z "$ANCHOR" ]; then ANCHOR=$(awk 'NR==1{print $1, $2}' "$OUT/city-pos.txt"); fi
    if [ -z "$ANCHOR" ]; then ANCHOR="$C1_X $C1_Z"; fi
    set -- $ANCHOR; AX=$1; AZ=$2
    # 台面圆心在锚城正北/正南 45 格（＝与邻城的中点，两个方向的疆域边界都从这里过），
    # 半径 30 的圆离锚城 15~75 格，避开城内地块（半径约 12），边界圆（40 或 60）落在台面里。
    SX=$AX; SZ=$((AZ + 45))
    NX=$AX; NZ=$((AZ - 45))
    [ "$SZ" -lt "$BOARD" ] || SZ=$((AZ - 45))
    [ "$NZ" -ge 0 ] || NZ=$((AZ + 45))
    echo "  锚城 ($AX,$AZ) → 沙台面 ($SX,$SZ) / 雪台面 ($NX,$NZ)"
    consts PATCH_SAND_X "$SX"; consts PATCH_SAND_Z "$SZ"
    consts PATCH_SNOW_X "$NX"; consts PATCH_SNOW_Z "$NZ"
    make_patch "$SX" "$SZ" sand
    make_patch "$NX" "$NZ" snow
    sleep 4
    clean_shot 03-sand-border.png border "$SX" 170 "$SZ" 135 89
    clean_shot 04-snow-border.png border "$NX" 170 "$NZ" 135 89
fi

echo "== 画面 05 / 06：高度口径 A/B（同机位，pixel on） =="
if want height; then
    pixel_on
    H_X=$C1_X; H_Z=$C1_Z
    consts HEIGHT_CAM_X "$H_X"; consts HEIGHT_CAM_Z "$H_Z"
    # 两张图之间必须只有「高度口径」这一项在变：暂停模拟，否则小人位移会污染差分。
    srv '/worldbox sim speed 0'
    sleep 2
    # A：surfaceYAt（旧口径）；切完等重建再拍。
    srv '/worldbox territory height raw'
    sleep 6
    clean_shot 05-height-raw.png height "$H_X" 420 "$H_Z" 135 89
    # B：renderedTopYAt（默认口径）
    srv '/worldbox territory height rendered'
    sleep 6
    clean_shot 06-height-rendered.png height "$H_X" 420 "$H_Z" 135 89
    srv '/worldbox sim speed 1'
    sleep 2
fi

echo "== 画面 07 / 08 / 09：近景 3D 疆域（只画边界线） =="
if want near3d; then
    pixel_off
    # 近景 3D 机位放在锚城旁边、沿「锚城→城#2」连线的法线偏移 40 格：
    # 旧写法直接把偏移向量乘 0.5 没做归一化，偏移长度会跟两城距离成比例（907 格时偏出棋盘外）。
    DX=$((C2_X - C1_X)); DZ=$((C2_Z - C1_Z))
    DLEN=$(awk -v dx=$DX -v dz=$DZ 'BEGIN{d=sqrt(dx*dx+dz*dz); if(d<1) d=1; printf "%.4f", d}')
    NA_X=$(awk -v cx=$C1_X -v cz=$C1_Z -v dx=$DX -v dz=$DZ -v l=$DLEN 'BEGIN{printf "%d", cx - dz * 40 / l}')
    NA_Z=$(awk -v cx=$C1_X -v cz=$C1_Z -v dx=$DX -v dz=$DZ -v l=$DLEN 'BEGIN{printf "%d", cz + dx * 40 / l}')
    N_YAW=$(awk -v dx=$((C1_X - NA_X)) -v dz=$((C1_Z - NA_Z)) 'BEGIN{print atan2(-dx, dz) * 57.29578}')
    echo "  近景机位 ($NA_X,$NA_Z) 朝锚城 ($C1_X,$C1_Z)"
    consts NEAR_X "$NA_X"; consts NEAR_Z "$NA_Z"; consts NEAR_POLITY 1
    srv '/worldbox sim speed 0'
    sleep 2
    srv '/worldbox ui territory mode fill'
    sleep 5
    clean_shot 07-near3d-on.png near3d "$NA_X" 110 "$NA_Z" "$N_YAW" 30
    srv '/worldbox ui territory mode off'
    sleep 5
    clean_shot 08-near3d-off.png near3d "$NA_X" 110 "$NA_Z" "$N_YAW" 30
    srv '/worldbox ui territory mode fill'
    sleep 5
    Z_X=$((C1_X - 130)); Z_Z=$((C1_Z - 130))
    clean_shot 09-near3d-zoomout.png near3d "$Z_X" 170 "$Z_Z" "$N_YAW" 25
    srv '/worldbox sim speed 1'
fi

echo "== 画面 11 / 12 / 13：斜线边界局部（像素俯视 + 近景 3D 平视） =="
if want diag; then
    # 挑一对「斜向相邻」的城（两城连线与坐标轴都有足够分量 → 它们的垂直平分线边界
    # 是斜的），取中点当机位；没有这种对就退到锚城。
    # 斜线对要从全量城列表里挑（初始三城 + wide 补城 + 双色近邻城）；同一座城可能
    # 同时出现在两份文件里，先按「x z 国号 等级」去重。
    LIST="$OUT/city-pos-all.txt"
    cat "$OUT/city-pos.txt" "$OUT/city-pos-25.txt" 2>/dev/null | sort -u > "$LIST"
    [ -s "$LIST" ] || LIST="$OUT/city-pos.txt"
    PAIR=$(awk '
        { n++; x[n] = $1; z[n] = $2; p[n] = $3 }
        END {
            for (i = 1; i <= n; i++) for (j = i + 1; j <= n; j++) {
                dx = x[i] - x[j]; dz = z[i] - z[j];
                adx = dx < 0 ? -dx : dx; adz = dz < 0 ? -dz : dz;
                if (adx < 60 || adz < 60) continue;   # 只留斜向
                d = sqrt(dx * dx + dz * dz);
                # 优先挑「不同王国」的城对：12/13 要同时验两种颜色的线。
                if (p[i] != p[j] && (bestDiff == "" || d < bestDiff)) {
                    bestDiff = d; mxd = (x[i] + x[j]) / 2; mzd = (z[i] + z[j]) / 2;
                    axd = x[i]; azd = z[i]; bxd = x[j]; bzd = z[j]; apd = p[i]; bpd = p[j];
                }
                if (best == "" || d < best) {
                    best = d; mx = (x[i] + x[j]) / 2; mz = (z[i] + z[j]) / 2;
                    ax = x[i]; az = z[i]; bx = x[j]; bz = z[j]; ap = p[i]; bp = p[j];
                }
            }
            if (bestDiff != "") {
                ax = axd; az = azd; bx = bxd; bz = bzd; ap = apd; bp = bpd; mx = mxd; mz = mzd;
            }
            if (best != "") {
                dx = bx - ax; dz = bz - az; l = sqrt(dx * dx + dz * dz);
                printf "%d %d %.4f %.4f %d %d\n", mx, mz, dx / l, dz / l, ap, bp;
            }
        }' "$LIST")
    if [ -z "$PAIR" ]; then
        echo "  【警告】没找到斜向相邻的两座城，11~13 退到初始城机位" >&2
        PAIR="$C1_X $C1_Z 0 1 1 1"
    fi
    set -- $PAIR; D_X=$1; D_Z=$2; D_UX=$3; D_UZ=$4; D_POLA=$5; D_POLB=$6
    echo "  斜线边界中点 ($D_X,$D_Z) 两城连线方向 ($D_UX,$D_UZ)"
    consts DIAG_M_X "$D_X"; consts DIAG_M_Z "$D_Z"
    consts DIAG_POLITY_A "$D_POLA"; consts DIAG_POLITY_B "$D_POLB"
    # 11：像素俯视（艺术层双层边界）。高度 120 比 03/04 的 170 更近，格子更大，
    # 1.4 格宽的边界在画面里约 5 像素，台阶的每一级断口肉眼可查。
    pixel_on
    clean_shot 11-diagonal-closeup.png diag "$D_X" 120 "$D_Z" 135 89
    # 12 / 13：近景 3D 平视。相机站在边界一侧、沿两城连线望过去，斜线边界横贯画面，
    # 正是旧版「每级台阶点接触」最显眼的地方。
    pixel_off
    D_CX=$(awk -v mx="$D_X" -v ux="$D_UX" 'BEGIN{printf "%.0f", mx - ux * 45}')
    D_CZ=$(awk -v mz="$D_Z" -v uz="$D_UZ" 'BEGIN{printf "%.0f", mz - uz * 45}')
    D_YAW=$(awk -v dx=$((D_X - D_CX)) -v dz=$((D_Z - D_CZ)) 'BEGIN{print atan2(-dx, dz) * 57.29578}')
    consts DIAG_CAM_X "$D_CX"; consts DIAG_CAM_Z "$D_CZ"
    srv '/worldbox sim speed 0'
    sleep 2
    srv '/worldbox ui territory mode fill'
    sleep 5
    clean_shot 12-near3d-diagonal-on.png diag "$D_CX" 110 "$D_CZ" "$D_YAW" 30
    srv '/worldbox ui territory mode off'
    sleep 5
    clean_shot 13-near3d-diagonal-off.png diag "$D_CX" 110 "$D_CZ" "$D_YAW" 30
    srv '/worldbox ui territory mode fill'
    srv '/worldbox sim speed 1'
    sleep 2
fi

echo "== 画面 10：行军虚线（纯白） =="
if want march; then
    pixel_on
    clean_shot 10-march-white.png march "${PERSP[@]}"
fi

srv '/worldbox ui labels on'
srv '/worldbox ui hud on'
srv '/worldbox ui panel on'
dump_diag '  收尾'
echo "== 场景结束：图在 $OUT =="
