#!/usr/bin/env bash
# Item 308 云端场景：色盲辅助线型（不靠色相、只靠线型分辨相邻疆域）。
#
# 造一局「两个联盟 + 一个独立王国」，两对相邻政体各拍两帧（同机位、世界冻结）：
#   01-north-aid-on.png   北对（#1 盟 A / #3 盟 B）：联盟图层 + 色盲辅助开
#   02-north-aid-off.png  同机位，色盲辅助关（对照：同像素位置没有线型图案）
#   03-south-aid-on.png   南对（#2 盟 A / #5 独立王国）：联盟图层 + 色盲辅助开
#   04-south-aid-off.png  同机位，色盲辅助关
#
# 为什么两对这么摆（判据要求的，不是口味）：
#   1. 判据 2 要「同联盟同线型」与「不同联盟 / 独立王国线型不同」同时可见：盟 A={#1,#2}、
#      盟 B={#3,#4}、#5 不入盟。北对取 #1 与 #3（盟 A vs 盟 B），南对取 #2 与 #5（盟 A vs 独立）。
#   2. 判据 1 / 5 要在灰度与三种色盲模拟下都还能分辨：靠的是疆域边界上那层近白 / 近黑的
#      线型图案（亮度差），与色相无关；同机位开 / 关两张的差分正好圈出图案像素。
#   3. 判据 4（关掉回到「无」）读日志里 `[colorblind] … line=none` 与图例 `line=none` 行。
#
# 图只存盘，不许 Read 回看；判据见 item308-gate.sh / tools/item308_colorblind.py。
#
# 用法：ci/visual/scenario/worldbox/item308.sh [语言标记] [输出目录]
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
trap 'echo "【场景中断】第 $LINENO 行：$BASH_COMMAND" >&2' ERR

VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-visual-colorblind}"
OUT="${VB_SHOT_DIR:-${2:-docs/debug_shots/cloud-item308}}"
mkdir -p "$OUT"
W="${VB_WINDOW_WIDTH:-854}"
H="${VB_WINDOW_HEIGHT:-480}"
CITY_LOG="${VB_RUN_LOG:-build/visual-client.log}"

# 日志按 UTF-8 找，找不到再按 GBK 转（云端 UTF-8、本机 Git Bash GBK）。
log_lines() {
    local pattern="$1" log="$CITY_LOG"
    [ -f "$log" ] || return 0
    if grep -aq -- "$pattern" "$log"; then
        grep -a -- "$pattern" "$log"
    else
        grep -a 'worldbox\|WorldBoxMod' "$log" | iconv -f GBK -t UTF-8 -c | grep -a -- "$pattern"
    fi
}

city_rows() {
    # 只认最后一次 `sim city list`：累计日志每次列表都会把已有城全部再打一遍，
    # 只数行数的话，建城失败后下一次列表同样 after > before，会假判成功。
    [ -f "$CITY_LOG" ] || return 0
    local last_header
    last_header=$(grep -an 'sim city list ·' "$CITY_LOG" | tail -1 | cut -d: -f1)
    tail -n "+$(( ${last_header:-0} + 1 ))" "$CITY_LOG" 2>/dev/null | grep -a 'sim city: #' | awk '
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

echo "== 冻结世界（时间 / 天气 / 模拟速度 0：两帧之间只有色盲辅助开关在变） =="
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

echo "== 三国开局（政体 #1 #2 #3） =="
srv "/worldbox setup three $SEED"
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

echo "== 造第 4 / 第 5 个政体（#4 入盟 B，不建城；#5 独立王国，有城） =="
srv '/worldbox sim polity new 丁国'
sleep 2
srv '/worldbox sim polity new 戊国'
sleep 2

CX=512
NORTH_Z=350
SOUTH_Z=700
HALF=110
NX1=$((CX - HALF)); NZ1=$NORTH_Z
NX2=$((CX + HALF)); NZ2=$NORTH_Z
SX1=$((CX - HALF)); SZ1=$SOUTH_Z
SX2=$((CX + HALF)); SZ2=$SOUTH_Z
CAM_NORTH_X=$CX; CAM_NORTH_Z=$NORTH_Z
CAM_SOUTH_X=$CX; CAM_SOUTH_Z=$SOUTH_Z

echo "== 建 4 座 3 级城：北对 #1($NX1,$NZ1) / #3($NX2,$NZ2)；南对 #2($SX1,$SZ1) / #5($SX2,$SZ2) =="
MISSING=0
found_for() {
    local label="$1" polity="$2"; shift 2
    local cand fx fz
    for cand in "$@"; do
        fx="${cand%%,*}"; fz="${cand#*,}"
        srv "/worldbox sim city found $fx $fz $polity 200"
        sleep 2
        srv '/worldbox sim city list'
        sleep 2
        # 验证新城真的在请求坐标、请求政体名下：只数城数的话，
        # 「城已存在但不在这里」会被假判成功。
        if city_rows | awk -v fx="$fx" -v fz="$fz" -v p="$polity" \
                '$1 == fx && $2 == fz && $3 == p { ok = 1 } END { exit !ok }'; then
            echo "  $label：国$polity 城 ($fx,$fz) ✓"
            return 0
        fi
        echo "  $label：($fx,$fz) 没建成，换下一个候选"
    done
    echo "  【警告】$label：国$polity 所有候选点都建不成" >&2
    MISSING=$((MISSING + 1))
    return 1
}
found_for 北左 1 "$NX1,$NZ1" "$((NX1 - 40)),$NZ1" "$((NX1 + 40)),$NZ1"
found_for 北右 3 "$NX2,$NZ2" "$((NX2 - 40)),$NZ2" "$((NX2 + 40)),$NZ2"
found_for 南左 2 "$SX1,$SZ1" "$((SX1 - 40)),$SZ1" "$((SX1 + 40)),$SZ1"
found_for 南右 5 "$SX2,$SZ2" "$((SX2 - 40)),$SZ2" "$((SX2 + 40)),$SZ2"

echo "== 摆关系：盟 A = #2 发起（#1 入盟）；盟 B = #4 发起（#3 入盟）；#5 不入盟 =="
srv '/worldbox sim stance 2 1 alliance'
sleep 1
srv '/worldbox sim stance 4 3 alliance'
sleep 2
log_lines 'sim stance' | tail -4 | sed 's/^/    /'
srv '/worldbox sim tick 1'
sleep 3

echo "== 落机位（像素风开，疆域走艺术填充路径） =="
srv '/worldbox debug pixel on'
sleep 4
tp "$CAM_NORTH_X" 420 "$CAM_NORTH_Z" 0 90
sleep 10

refresh_view() {   # $1=x $2=z：来回挪 2 格让艺术缓冲按新机位重画
    srv "/execute as @a at @s run tp @s $(($1 + 2)) 420 $2 0 90"
    sleep 2
    srv "/execute as @a at @s run tp @s $1 420 $2 0 90"
    sleep 8
}

echo "== 北对：联盟图层 + 色盲辅助开 / 关（同机位） =="
cli '/worldbox view maplayer alliance'
cli '/worldbox view colorblind on'
refresh_view "$CAM_NORTH_X" "$CAM_NORTH_Z"
shot_valid 01-north-aid-on.png
cli '/worldbox view colorblind off'
refresh_view "$CAM_NORTH_X" "$CAM_NORTH_Z"
shot_valid 02-north-aid-off.png

echo "== 南对：联盟图层 + 色盲辅助开 / 关（同机位） =="
cli '/worldbox view colorblind on'
tp "$CAM_SOUTH_X" 420 "$CAM_SOUTH_Z" 0 90
sleep 8
refresh_view "$CAM_SOUTH_X" "$CAM_SOUTH_Z"
shot_valid 03-south-aid-on.png
cli '/worldbox view colorblind off'
refresh_view "$CAM_SOUTH_X" "$CAM_SOUTH_Z"
shot_valid 04-south-aid-off.png

echo "== 图例线型（HUD 开、联盟档、色盲辅助开 → 关） =="
srv '/worldbox ui hud on'
srv '/worldbox ui panel off'
srv '/worldbox ui labels off'
cli '/worldbox view maplayer alliance'
cli '/worldbox view colorblind on'
sleep 5
log_lines '\[map-layer\] legend' > "$OUT/legend-on.log" || true
tail -6 "$OUT/legend-on.log" | sed 's/^/    /'
cli '/worldbox view colorblind off'
sleep 5
log_lines '\[map-layer\] legend' > "$OUT/legend-off.log" || true
tail -6 "$OUT/legend-off.log" | sed 's/^/    /'

echo "== 色盲辅助探针留档（判据读这一行，不靠看图） =="
log_lines '\[colorblind\]' > "$OUT/colorblind.log" || true
tail -6 "$OUT/colorblind.log" | sed 's/^/    /'

# 收尾：线型开回、回到默认图层、HUD / 面板复原
cli '/worldbox view colorblind on'
cli '/worldbox view maplayer kingdom'
srv '/worldbox ui hud on'
srv '/worldbox ui panel on'
srv '/worldbox ui labels on'
srv '/worldbox sim speed 1'
echo
echo "== 场景结束：图与读数在 $OUT（缺城 $MISSING） =="
ls -1 "$OUT" | sed 's/^/    /'
