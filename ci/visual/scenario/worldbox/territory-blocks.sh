#!/usr/bin/env bash
# worldbox / Item 166：疆域色块与边界改造的云端取图场景。
#
# 复用 three-cities.sh 的库层（建世界 / 进沙盘 / 冻结 / 拍图与重拍判据），
# 只在其上加「铺 25 城 + 各机位拍图」这一段。
#
# 出图清单（第 C 项验收证据，全部只存盘不 Read 回看）：
#   01-wide-ortho.png        俯瞰 25 城一整块（pixel on，走艺术填充路径）
#   02-teal-perspective.png  青色王国对比度（pixel on，透视近看）
#   03-sand-border.png       沙滩底色上的双层边界
#   04-snow-border.png       雪地底色上的双层边界
#   05-height-raw.png        高度口径 A（surfaceYAt，旧口径），同机位
#   06-height-rendered.png   高度口径 B（renderedTopYAt，默认），同机位
#   07-near3d-on.png         近景 3D 疆域开（只画 1 格宽边界线）
#   08-near3d-off.png        近景 3D 疆域关（同机位对照）
#   09-near3d-zoomout.png    近景 3D 拉远
#   10-march-white.png       行军虚线（纯白）
#
# 用法：ci/visual/scenario/worldbox/territory-blocks.sh [--scenes=a,b] [--points=沙X,沙Z,雪X,雪Z] [输出目录]
#   分组：wide teal border height near3d march（默认 all）；也可用环境变量 VB_SCENES。
#   改造前基线跑时只拍 "wide,teal,march"（高度口径开关在旧版不存在）。
#   --points 用首跑门禁打印的 SAND_CENTER/SNOW_CENTER 传给第二跑，沙/雪机位才准。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)

# 只当库用：three-cities.sh 在 VB_SCENE_LIB_ONLY=1 时只定义 helper 与机位常量就返回。
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-visual-spike}"
SCENES_ARG=""
POINTS_ARG=""
POSITIONAL=""
for arg in "$@"; do
    case "$arg" in
        --scenes=*) SCENES_ARG="${arg#*=}" ;;
        --points=*) POINTS_ARG="${arg#*=}" ;;
        *) POSITIONAL="$arg" ;;
    esac
done
[ -n "$SCENES_ARG" ] && VB_SCENES="$SCENES_ARG"
if [ -n "$POINTS_ARG" ]; then
    IFS=',' read -r SAND_X SAND_Z SNOW_X SNOW_Z <<<"$POINTS_ARG"
fi
OUT="${POSITIONAL:-${VB_SHOT_DIR:-docs/debug_shots/cloud-item166}}"
mkdir -p "$OUT"
# 沙/雪两底色的机位常量：首跑后由门禁脚本从 01 图里量出（见 tools/territory_blocks_gate.py
# 打印的 SAND_CENTER/SNOW_CENTER），跑第二遍时用 SAND_X/SAND_Z、SNOW_X/SNOW_Z 传进去。
SAND_X="${SAND_X:-0}"; SAND_Z="${SAND_Z:-0}"
SNOW_X="${SNOW_X:-0}"; SNOW_Z="${SNOW_Z:-0}"

want() { [[ "${VB_SCENES:-all}" == "all" || " ${VB_SCENES} " == *" $1 "* ]]; }
# 机位常量落盘给门禁脚本用（门禁按它把 01 图的像素反算成沙盘世界坐标）。
consts() { printf '%s=%s\n' "$1" "$2" >> "$OUT/scene-consts.txt"; }
: > "$OUT/scene-consts.txt"
# 像素层先切好再等一帧，否则拍到的是切换瞬间的残帧。
pixel_on() { srv '/worldbox pixel on'; sleep 4; }
pixel_off() { srv '/worldbox pixel off'; sleep 4; }

# 浮层全关 + 稳定帧拍照（沿用 three-cities 的干净帧判据，门禁只看这些帧）。
clean_shot() {
    local name="$1" group="$2"; shift 2
    [ -n "$group" ] || true
    tp "$@"
    sleep 8
    wait_plates_stable 120
    srv '/worldbox ui hud off'
    srv '/worldbox ui panel off'
    sleep 3
    shot_valid "$name"
    srv '/worldbox ui panel on'
    srv '/worldbox ui hud on'
    sleep 2
}

# 建世界 -> 进沙盘 -> 冻结 -> 三城 -> 推进 -> 补城凑 25 城。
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

echo "== 铺场景：三城 -> 第 60 天 -> 补城到 25 座左右 =="
srv "/worldbox setup three $SEED"
sleep 3
srv '/worldbox sim attack 1 2'
srv '/worldbox sim tick 40'
sleep 3
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'
srv '/worldbox ui labels on'
sleep 3

# 三座初始城的坐标：指令回执走 HTTP（拿不到多行文本），这里读客户端日志——
# SimHost 的 simCityList 会把每座城按 `[worldbox] sim city: #id 名 国n @x,z …` 抄进日志。
CITY_LOG="${VB_RUN_LOG:-build/visual-client.log}"
city_positions() {
    local log="$1"
    [ -f "$log" ] || return 0
    grep -a 'sim city: #' "$log" | tail -40 \
        | sed -nE 's/.*@(-?[0-9]+),(-?[0-9]+).*/\1 \2/p'
}
srv '/worldbox sim city list'
sleep 3
city_positions "$CITY_LOG" > "$OUT/city-pos.txt"
C1_X=$(awk 'NR==1{print $1}' "$OUT/city-pos.txt"); C1_Z=$(awk 'NR==1{print $2}' "$OUT/city-pos.txt")
C2_X=$(awk 'NR==2{print $1}' "$OUT/city-pos.txt"); C2_Z=$(awk 'NR==2{print $2}' "$OUT/city-pos.txt")
C3_X=$(awk 'NR==3{print $1}' "$OUT/city-pos.txt"); C3_Z=$(awk 'NR==3{print $2}' "$OUT/city-pos.txt")
if [ -z "${C1_X:-}" ] || [ -z "${C2_X:-}" ] || [ -z "${C3_X:-}" ]; then
    # 兜底：三城 setup 的世界中心大概在棋盘中央，机位退到中心 ±120，光照常拍不报错。
    echo "  【警告】日志里没读到三座初始城坐标，机位退化到棋盘中心" >&2
    C1_X=136; C1_Z=136; C2_X=376; C2_Z=376; C3_X=256; C3_Z=376
fi
echo "  初始城：#1 ($C1_X,$C1_Z)  #2 ($C2_X,$C2_Z)  #3 ($C3_X,$C3_Z)"

# 补城：以城#1 为锚，5×5 网格偏移，落在棋盘内就建；失败的略过，够 25 座即可。
if want wide; then
    echo "== 补城（5×5 网格偏移，棋盘内的点逐座试建） =="
    IFS=',' read -r -a OFFS <<'EOF'
-180,-180 -90,-180 0,-180 90,-180 180,-180
-180,-90 -90,-90 0,-90 90,-90 180,-90
-180,0 -90,0 90,0 180,0
-180,90 -90,90 0,90 90,90 180,90
-180,180 -90,180 0,180 90,180 180,180
EOF
    for off in "${OFFS[@]}"; do
        ox="${off%%,*}"; oz="${off#*,}"
        fx=$((C1_X + ox)); fz=$((C1_Z + oz))
        [ "$fx" -ge 0 ] && [ "$fz" -ge 0 ] && [ "$fx" -lt 512 ] && [ "$fz" -lt 512 ] || continue
        srv "/worldbox sim city found $fx $fz"
        sleep 1
    done
    LOG_BEFORE=$(wc -l < "$CITY_LOG" 2>/dev/null || echo 0)
    srv '/worldbox sim city list'
    sleep 3
    city_positions_since "$CITY_LOG" "$LOG_BEFORE" > "$OUT/city-pos-25.txt"
    echo "  建城后城数：$(wc -l < "$OUT/city-pos-25.txt") 座"
fi

echo "== 画面 01：俯瞰 25 城整块（艺术填充，正交） =="
if want wide; then
    W_X=$((C1_X + 200)); W_Z=$((C1_Z + 200))
    consts CAM_X "$W_X"; consts CAM_Z "$W_Z"; consts CAM_Y 340
    pixel_on
    clean_shot 01-wide-ortho.png wide "$W_X" 340 "$W_Z" 135 89
fi

echo "== 画面 02：青色王国对比度（透视近看） =="
if want teal; then
    pixel_on
    T_X=$((C2_X + 45)); T_Z=$((C2_Z + 45))
    # yaw：看向城#2（MC 朝向 = (-sin yaw, cos yaw)，故 yaw = atan2(-(target-cam).x, (target-cam).z)），pitch 25 俯看
    T_YAW=$(awk -v dx=$((C2_X - T_X)) -v dz=$((C2_Z - T_Z)) 'BEGIN{print atan2(-dx, dz) * 57.29578}')
    clean_shot 02-teal-perspective.png teal "$T_X" 140 "$T_Z" "$T_YAW" 25
fi

echo "== 画面 03 / 04：沙 / 雪底色上的双层边界 =="
if want border; then
    pixel_on
    # 没量到坐标时退化到两城中点（首跑就是这一支，跑完看门禁打印的常量再改）。
    SX="${SAND_X}"; SZ="${SAND_Z}"
    if [ "$SX" = "0" ] && [ "$SZ" = "0" ]; then
        SX=$(( (C1_X + C2_X) / 2 )); SZ=$(( (C1_Z + C2_Z) / 2 ))
    fi
    NX="${SNOW_X}"; NZ="${SNOW_Z}"
    if [ "$NX" = "0" ] && [ "$NZ" = "0" ]; then
        NX=$(( (C2_X + C3_X) / 2 )); NZ=$(( (C2_Z + C3_Z) / 2 ))
    fi
    echo "  沙机位 ($SX,$SZ) / 雪机位 ($NX,$NZ)"
    clean_shot 03-sand-border.png border "$SX" 260 "$SZ" 135 89
    clean_shot 04-snow-border.png border "$NX" 260 "$NZ" 135 89
fi

echo "== 画面 05 / 06：高度口径 A/B（同机位，pixel on） =="
if want height; then
    pixel_on
    H_X=$((C1_X + 200)); H_Z=$((C1_Z + 200))
    # A：surfaceYAt（旧口径）；切完等重建再拍。
    srv '/worldbox territory height raw'
    sleep 6
    clean_shot 05-height-raw.png height "$H_X" 340 "$H_Z" 135 89
    # B：renderedTopYAt（默认口径）
    srv '/worldbox territory height rendered'
    sleep 6
    clean_shot 06-height-rendered.png height "$H_X" 340 "$H_Z" 135 89
fi

echo "== 画面 07 / 08 / 09：近景 3D 疆域（只画边界线） =="
if want near3d; then
    pixel_off
    M_X=$(( (C1_X + C2_X) / 2 )); M_Z=$(( (C1_Z + C2_Z) / 2 ))
    # 机位在中垂线外侧 32 格、高 110，抬头看向中点；pitch 30 俯看。
    DX=$((C2_X - C1_X)); DZ=$((C2_Z - C1_Z))
    NA_X=$((M_X - DZ * 32 / 64)); NA_Z=$((M_Z + DX * 32 / 64))
    N_YAW=$(awk -v dx=$((M_X - NA_X)) -v dz=$((M_Z - NA_Z)) 'BEGIN{print atan2(-dx, dz) * 57.29578}')
    srv '/worldbox ui territory mode fill'
    sleep 5
    clean_shot 07-near3d-on.png near3d "$NA_X" 110 "$NA_Z" "$N_YAW" 30
    srv '/worldbox ui territory mode off'
    sleep 5
    clean_shot 08-near3d-off.png near3d "$NA_X" 110 "$NA_Z" "$N_YAW" 30
    srv '/worldbox ui territory mode fill'
    sleep 5
    Z_X=$((NA_X + 130)); Z_Z=$((NA_Z + 130))
    clean_shot 09-near3d-zoomout.png near3d "$Z_X" 170 "$Z_Z" "$N_YAW" 25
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
