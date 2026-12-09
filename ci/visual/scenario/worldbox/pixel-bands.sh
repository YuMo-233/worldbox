#!/usr/bin/env bash
# worldbox 专属场景：Item 167 沙盒像素三档 + 回字细节留存（云端拍图）。
#
# 三档判据是正交视野半高 viewHalfHeight：近段 ≤240、中远段 ≤400、最远段 >400（切点照原版
# WorldBox，带 8% 迟滞）。机位按 vhh = (相机 y − 海平面) × tan(fov/2) 反推相机高度，
# 云端 spectator 实 fov 是 70 × 1.1 = 77°（LiveFov 抓的活值），tan(38.5°) ≈ 0.7954。
#
# 回字：远景地形来自生成器的密度函数（SandboxHeightmapFactory），/fill 动的是真方块、不进
# 高度图，能写高度图的**只有** `/worldbox sculpt`（SculptService 是唯一注册的 ColumnOverride）。
# 而 sculpt 的笔刷只有圆形（SculptPlan 的作用域就是 dx²+dz² ≤ r²），没有矩形/单格刷子，
# 所以方框回字只能用「半径 4 的圆片沿环心线密排」拼出来：
#   - 抬一块圆盘当底板（半径 48，盖住 64×64 方框的角 45.25），抬到 95 格 = TerrainPalette 的 SNOW；
#   - 沿两条方环的环心线每 4 格落一枚 r=4 的圆片下挖 32 格（到 63 格 < 海平面 66 = 水面色）。
# 圆心全部取 ≡2 (mod 4)：r=4 的圆片恰好覆盖 2×2 个 LOD4 采样原点（距离 2.83），而远景俯瞰
# 的细层格宽就是 4（ViewState.gridWidth()=4 → VoxelSurface.fineHeight 取格原点），所以铺出来
# 的环在渲染上正好是「2 格厚」的直边，不碰中缝/盘外（最近的采样原点距离 6）。
# 圆片串直线的边缘波纹 = 4−√15 ≈ 0.06 格，四角仍是半径 4 的圆角——这是圆形笔刷的硬限制，
# 报告里写明；判据按「方框」量（角点暗 / 中缝亮 / 四边贯通），圆弧环必然过不了。
#
# 回字几何（世界格，以 (HUI_X,HUI_Z) 为中心）：
#   外框 64×64 粗 8（环带 max(|dx|,|dz|) ∈ [24,32]）
#   中缝 8（[16,24]）、内框 32×32 粗 8（[8,16]）、中心 16×16 空（<8）。
#
# 机位：目标放画面中部偏上（相机 z = 目标 z + 0.2·vhh，yaw180 时屏幕上边 = −Z），
# 避开左下角 yumoai 的「引擎：未启动」HUD（用 `/yumoai hud off` 关掉，不改 yumoai 代码）。
# 城市坐标从 `/worldbox sim city list` 的日志里解析（setup three 用最远点采样，坐标随种子变）。
#
# 产物（进 artifact 与门禁）：
#   near/mid/far-vhhXXX-huizi-clean.png   回字区三档（既是档位图也是回字验收图）
#   near/mid/far-vhhXXX-city-clean.png    城市区三档（MID 看精灵在画、FAR 看精灵不在画）
#   pixel-readings.txt                     /worldbox view pixel 三机位读数原文
#   pixel-probes.txt                       捏完之后真方块探针（环带该是空气、中缝/中心该是实心）
#
# 用法：ci/visual/scenario/worldbox/pixel-bands.sh [输出目录]
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# 复用 three-cities.sh 的 helper（srv/cli/shot/shot_valid/tp/…），不跑它的主流程
export VB_SCENE_LIB_ONLY=1
# shellcheck source=three-cities.sh
. "$HERE/three-cities.sh"

OUT="${1:-${VB_SHOT_DIR:-docs/debug_shots/pixel-bands}}"
mkdir -p "$OUT"
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-pixel-bands}"
LOG="${VB_RUN_LOG:-build/visual-client.log}"

# 海平面与活 fov：用来把 vhh 反推成相机 y（SandboxParams.SEA_LEVEL = 66，spectator 实 fov 77°）
SEA_LEVEL=66
TAN_HALF=0.7954
BOARD=1024 # 沙盘棋盘格数（高度图边长），回字选址与机位夹取都用它

# ---- 回字几何（世界格，以 (HUI_X,HUI_Z) 为中心）----
# 圆心全部 ≡2 (mod 4)，见文件头；半径 4 = 环厚 8 的一半。
STAMP_R=4
# 外环：环心 |c|=26 / −30（覆盖 LOD4 原点 24,28 / −32,−28），沿边每 4 格一枚
OUTER_CENTERS="-30 -26 -22 -18 -14 -10 -6 -2 2 6 10 14 18 22 26"
# 内环：环心 |c|=10 / −14（覆盖原点 8,12 / −16,−12）
INNER_CENTERS="-14 -10 -6 -2 2 6 10"
# 抬盘半径：盖住 64×64 方框的角（√(32²+32²)=45.25）
DISC_R=48
RAISE_AMOUNT=32
DIG_AMOUNT=32
# 探针高度：抬完顶面 95、挖完 ≤63，y=70 正好分得开
PROBE_Y=70

HUI_X=512
HUI_Z=512
CITY_X=650
CITY_Z=598

# ---- 捏地形（绕开 sculpt 子命令挂载 bug）----
# SandboxGodCommands.modeBranches() 把 lower/flatten 挂成了 raise 的子节点：
#   root = modeBranch(at, RAISE); root.then(modeBranch(at, LOWER)); root.then(modeBranch(at, FLATTEN))
# 所以能解析的只有 `/worldbox sculpt at x z raise <r> <a>`、`... raise lower <r> <a>`、
# `... raise flatten <r> <a>`。这里先按正常语法发 `lower`，解析失败再落到 `raise lower`，
# 产品代码修好/没修都能跑；探针会验挖方到底有没有生效。
LOWER_SYNTAX=""
sculpt_raise() { # x z radius amount
    local reply
    reply=$(vb_server_cmd "/worldbox sculpt at $1 $2 raise $3 $4")
    case "$reply" in
        *'"ok":true'*) return 0 ;;
    esac
    echo "  【捏地形失败】raise at $1 $2 r=$3 a=$4 => $reply" >&2
    return 1
}

sculpt_lower() { # x z radius amount
    local reply=""
    if [ "$LOWER_SYNTAX" = plain ] || [ -z "$LOWER_SYNTAX" ]; then
        reply=$(vb_server_cmd "/worldbox sculpt at $1 $2 lower $3 $4")
        case "$reply" in
            *'"ok":true'*) LOWER_SYNTAX=plain; return 0 ;;
        esac
        [ "$LOWER_SYNTAX" = plain ] && { echo "  【捏地形失败】lower at $1 $2 r=$3 a=$4 => $reply" >&2; return 1; }
    fi
    # 子命令挂在 raise 底下的老树：`sculpt at x z raise lower <r> <a>`
    reply=$(vb_server_cmd "/worldbox sculpt at $1 $2 raise lower $3 $4")
    case "$reply" in
        *'"ok":true'*) LOWER_SYNTAX=nested; return 0 ;;
    esac
    echo "  【捏地形失败】lower(嵌套) at $1 $2 r=$3 a=$4 => $reply" >&2
    return 1
}

block_is_air() { # x y z：该坐标命中 minecraft:air 即 true
    local reply
    reply=$(vb_server_cmd "/execute in worldbox:sandbox if block $1 $2 $3 minecraft:air")
    case "$reply" in
        *'"ok":true'*) return 0 ;;
    esac
    return 1
}

probe_is_air() { # x z（y 固定 PROBE_Y）
    block_is_air "$1" "$PROBE_Y" "$2"
}

# 读一个列的真实顶高（真方块，逐格往下找第一个非空气）。
# 抬过的列（顶 95）两次探针就够；挖过的列从 63 往下扫，最多 32 次。
probe_top() { # x z -> 顶高（找不到打 0）
    local x="$1" z="$2" y
    if block_is_air "$x" 80 "$z"; then
        y=63
        while [ "$y" -ge 30 ]; do
            if ! block_is_air "$x" "$y" "$z"; then echo "$y"; return 0; fi
            y=$((y - 1))
        done
    else
        y=96
        while [ "$y" -ge 66 ]; do
            if ! block_is_air "$x" "$y" "$z"; then echo "$y"; return 0; fi
            y=$((y - 1))
        done
    fi
    echo 0
}

probe_is_snow() { # x z：y=90 命中雪块 = 顶面已经抬到 90 格以上
    local reply
    reply=$(vb_server_cmd "/execute in worldbox:sandbox if block $1 90 $2 minecraft:snow_block")
    case "$reply" in
        *'"ok":true'*) return 0 ;;
    esac
    return 1
}

PROBE_BAD=0
probe_report() { # 期望(air|solid) dx dz
    local want="$1" dx="$2" dz="$3" got flag
    if probe_is_air "$((HUI_X + dx))" "$((HUI_Z + dz))"; then got=air; else got=solid; fi
    if [ "$got" = "$want" ]; then flag=OK; else flag=MISMATCH; PROBE_BAD=$((PROBE_BAD + 1)); fi
    printf '%s\t期望=%s\t实际=%s\t中心偏移=(%d,%d)\t世界=(%d,%d)\n' \
        "$flag" "$want" "$got" "$dx" "$dz" "$((HUI_X + dx))" "$((HUI_Z + dz))" \
        >>"$OUT/pixel-probes.txt"
    if [ "$flag" = MISMATCH ]; then
        echo "  【探针不符】偏移 ($dx,$dz)：期望 $want 实际 $got" >&2
    fi
}

# 把 vhh 变成相机 y：y = 海平面 + vhh / tan(fov/2)
vhh_to_y() { awk -v v="$1" -v s="$SEA_LEVEL" -v t="$TAN_HALF" 'BEGIN{printf "%d", s + v / t}'; }

read_pixel_line() {
    cli '/worldbox view pixel'
    sleep 1
    if [ ! -f "$LOG" ]; then
        echo '（客户端日志里还没有像素档位读数）'
        return 0
    fi
    grep -a '像素档位' "$LOG" | tail -1
}

# 把读数写进 pixel-readings.txt（门禁直接读这份，不碰运行期日志）
record_pixel_line() {
    local label="$1" line="$2"
    printf '%s\t%s\n' "$label" "$line" >>"$OUT/pixel-readings.txt"
    echo "  $label 读数：$line"
}

# 相机到位后等档位到期望值（档位状态机有迟滞，刚 tp 时还在上一档，要多给几帧）
wait_band() { # 期望档位子串
    local want="$1" line i
    for i in 1 2 3 4 5 6; do
        line=$(read_pixel_line)
        if printf '%s' "$line" | grep -q "$want"; then
            return 0
        fi
        echo "  还没到 $want（第 $i 次），等 6 秒"
        sleep 6
    done
    echo "  【警告】等不到 $want" >&2
    return 1
}

shoot_band() { # name camX camZ targetVhh expectedBand
    local name="$1" cx="$2" cz="$3" target="$4" want="$5" y line
    y=$(vhh_to_y "$target")
    echo "== $name：相机 ($cx, $y, $cz) yaw180 pitch90（目标 vhh=$target） =="
    tp "$cx" "$y" "$cz" 180 90
    sleep 8
    if wait_band "$want"; then
        line=$(read_pixel_line)
        record_pixel_line "$name" "$line"
    else
        record_pixel_line "$name" "$(read_pixel_line)"
    fi
    sleep 4
    srv '/worldbox ui hud off'
    srv '/worldbox ui panel off'
    # 聊天栏留言 10 秒才淡出，等够再拍，别把指令回显拍进去
    sleep 12
    shot_valid "${name}-clean.png"
    srv '/worldbox ui hud on'
    srv '/worldbox ui panel on'
    sleep 2
}

# 城市机位：城市放画面中部偏上（相机 z 往 +Z 挪 0.2·vhh，yaw180 时屏幕上方 = −Z）
city_cam() { # vhh
    local off
    off=$(awk -v v="$1" 'BEGIN{printf "%d", v * 0.2 + 0.5}')
    echo "$CITY_X $((CITY_Z + off))"
}

echo "== 建世界（种子 $SEED，创造） =="
VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
    "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}"
echo
sleep 3

echo "== 进沙盘维度 + 冻结 =="
srv '/execute as @a run worldbox enter'
sleep 5
wait_in_sandbox || true
check_in_sandbox
srv '/gamemode spectator Dev'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'

echo "== 关掉 yumoai 的黑横幅（客户端指令，不改 yumoai 代码） =="
cli '/yumoai hud off'
sleep 1

echo "== 铺三城 =="
srv "/worldbox setup three $SEED"
sleep 3
srv '/worldbox ui labels on'
sleep 2

# ---- 城市坐标：从服务端日志解析（setup three 是最远点采样，坐标随种子变）----
srv '/worldbox sim city list'
sleep 2
CITY_COORDS=$(grep -a 'sim city:' "$LOG" 2>/dev/null | grep -ao '@[0-9][0-9]*,[0-9][0-9]*' | sed 's/^@//' | sort -u)
echo "== 城市坐标（日志解析）：$(printf '%s' "$CITY_COORDS" | tr '\n' ' ')=="
if [ -n "$CITY_COORDS" ]; then
    CITY_X=$(printf '%s\n' "$CITY_COORDS" | head -1 | cut -d, -f1)
    CITY_Z=$(printf '%s\n' "$CITY_COORDS" | head -1 | cut -d, -f2)
else
    echo "  【警告】日志里没有 sim city 行，城市机位退回 ($CITY_X,$CITY_Z)" >&2
fi

# ---- 回字选址：离所有城市最远的候选点（64 格网格），避免 cityGuard 把环带挡掉 ----
read -r HUI_X HUI_Z HUI_DIST < <(printf '%s\n' "$CITY_COORDS" | awk -v board="$BOARD" '
    NF { split($0, p, ","); cx[n] = p[1] + 0; cz[n] = p[2] + 0; n++ }
    END {
        if (n == 0) { printf "%d %d -1\n", int(board / 2), int(board / 2); exit }
        best = -1; bx = int(board / 2); bz = int(board / 2)
        for (x = 128; x <= board - 128; x += 64)
            for (z = 128; z <= board - 128; z += 64) {
                mind = 1e18
                for (i = 0; i < n; i++) {
                    dx = x - cx[i]; dz = z - cz[i]; d = dx * dx + dz * dz
                    if (d < mind) mind = d
                }
                mind = sqrt(mind)
                if (mind > best) { best = mind; bx = x; bz = z }
            }
        printf "%d %d %d\n", bx, bz, best
    }')
echo "== 回字中心 ($HUI_X,$HUI_Z)，离最近城市 $HUI_DIST 格；城市机位 ($CITY_X,$CITY_Z) =="

: >"$OUT/pixel-readings.txt"
: >"$OUT/pixel-probes.txt"

# 先把相机挪到回字中心再捏：捏地形是 level.setBlock，方块只写进**已加载**的区块。
# 站在棋盘中心（沙盘出生点，离回字 500+ 格）捏的话方块写了 but 无人加载 → setBlock 返回 false
# （日志只打 debug），只有 heightmap 的 overrides 生效 ⇒ 远景画得出环，真方块却还没挖。
# 上一轮就是这么被探针抓到的（16 个 air 探针全判 solid）。
echo "== 相机先挪到回字中心（让区块加载，捏方块才落得下去） =="
tp "$HUI_X" "$(vhh_to_y 320)" "$HUI_Z" 180 90
sleep 10

echo "== 抬底板：半径 $DISC_R 的圆盘，最多抬 3 次到雪线（95 格） =="
for i in 1 2 3; do
    echo "  第 $i 次 raise $DISC_R $RAISE_AMOUNT @ ($HUI_X,$HUI_Z)"
    sculpt_raise "$HUI_X" "$HUI_Z" "$DISC_R" "$RAISE_AMOUNT"
    # 队列按 tick 分帧铺，等它铺完再发下一条，否则下一条会按旧高度算、叠不上去
    sleep 6
    if probe_is_snow "$HUI_X" "$HUI_Z" && probe_is_snow "$((HUI_X + 40))" "$HUI_Z"; then
        echo "  底板已到雪线（中心与 (+40,0) 都是 y=90 雪块）"
        break
    fi
done

echo "== 挖方框回字：外环 4 条边 × 15 枚 + 内环 4 条边 × 7 枚，半径 $STAMP_R 下挖 $DIG_AMOUNT =="
stamps=0
for c in $OUTER_CENTERS; do
    sculpt_lower "$((HUI_X + c))" "$((HUI_Z + 26))" "$STAMP_R" "$DIG_AMOUNT" # 上边（z 原点 24,28）
    sculpt_lower "$((HUI_X + c))" "$((HUI_Z - 30))" "$STAMP_R" "$DIG_AMOUNT" # 下边（z 原点 −32,−28）
    sculpt_lower "$((HUI_X + 26))" "$((HUI_Z + c))" "$STAMP_R" "$DIG_AMOUNT" # 右边（x 原点 24,28）
    sculpt_lower "$((HUI_X - 30))" "$((HUI_Z + c))" "$STAMP_R" "$DIG_AMOUNT" # 左边（x 原点 −32,−28）
    stamps=$((stamps + 4))
    sleep 0.15
done
for c in $INNER_CENTERS; do
    sculpt_lower "$((HUI_X + c))" "$((HUI_Z + 10))" "$STAMP_R" "$DIG_AMOUNT"  # 上内边（z 原点 8,12）
    sculpt_lower "$((HUI_X + c))" "$((HUI_Z - 14))" "$STAMP_R" "$DIG_AMOUNT"  # 下内边（z 原点 −16,−12）
    sculpt_lower "$((HUI_X + 10))" "$((HUI_Z + c))" "$STAMP_R" "$DIG_AMOUNT"  # 右内边（x 原点 8,12）
    sculpt_lower "$((HUI_X - 14))" "$((HUI_Z + c))" "$STAMP_R" "$DIG_AMOUNT"  # 左内边（x 原点 −16,−12）
    stamps=$((stamps + 4))
    sleep 0.15
done
echo "  共发 $stamps 枚圆片"
# 等最后一批铺完 + 高度图重发到客户端（每 tick 20000 块上限，88 枚 ×49 列 ×32 格很快）
sleep 10
dump_diag '  捏完'

echo "== 方块探针（环带该是空气，中缝/中心/盘内环外该是实心） =="
for p in "28 0" "-28 0" "0 28" "0 -28" "28 28" "28 -28" "-28 28" "-28 -28" \
    "12 0" "-12 0" "0 12" "0 -12" "12 12" "12 -12" "-12 12" "-12 -12"; do
    probe_report air $p
done
for p in "20 0" "-20 0" "0 20" "0 -20" "20 20" "20 -20" "-20 20" "-20 -20" \
    "16 16" "-16 16" "16 -16" "-16 -16" \
    "0 0" "4 0" "-4 0" "0 4" "0 -4" \
    "40 0" "-40 0" "0 40" "0 -40"; do
    probe_report solid $p
done
if [ "$PROBE_BAD" -ne 0 ]; then
    echo "  【警告】$PROBE_BAD 个探针不符，见 $OUT/pixel-probes.txt（图照拍，判据照跑）" >&2
else
    echo "  探针全对"
fi

# 探针全对之后，用方块真实顶高再探一轮：读每一列的最高固体方块。
# 不在“环/缺口”期望表里猜，直接量：ring 期望 63（挖 32），gap/center 期望 95（抬到雪线）。
echo "== 方块顶高（真方块，逐列读） =="
: >"$OUT/pixel-heights.txt"
for p in "28 0" "-28 0" "0 28" "0 -28" "28 28" "28 -28" "-28 28" "-28 -28"; do
    set -- $p
    top=$(probe_top "$((HUI_X + $1))" "$((HUI_Z + $2))")
    printf 'ring\t%d\t%d\t%s\n' "$1" "$2" "$top" >>"$OUT/pixel-heights.txt"
done
for p in "20 0" "-20 0" "0 20" "0 -20" "0 0" "4 0" "-4 0" "0 4" "0 -4" "40 0" "-40 0" "0 40" "0 -40"; do
    set -- $p
    top=$(probe_top "$((HUI_X + $1))" "$((HUI_Z + $2))")
    printf 'gap\t%d\t%d\t%s\n' "$1" "$2" "$top" >>"$OUT/pixel-heights.txt"
done
# 外沿自然地形（不参与环/缺口判定，只记录对照）。
top=$(probe_top "$((HUI_X + 60))" "$HUI_Z")
printf 'outside\t60\t0\t%s\n' "$top" >>"$OUT/pixel-heights.txt"
cat "$OUT/pixel-heights.txt"
# 高度图重发回执：证明 sculpt 的 overrides 真的重新广播给了客户端（远景与方块同源）
grep -a '重发高度图' "$LOG" 2>/dev/null | tail -5 >"$OUT/pixel-heightmap-resend.txt" || true
[ -s "$OUT/pixel-heightmap-resend.txt" ] && cat "$OUT/pixel-heightmap-resend.txt"

echo "== 档位三连（回字区） =="
# 回字图关名牌：最远段整盘都在画面里，别的城的名牌会飘到方框上把采样点糊掉
srv '/worldbox ui labels off'
sleep 2
shoot_band near-vhh150-huizi "$HUI_X" "$HUI_Z" 150 '近段'
shoot_band mid-vhh320-huizi "$HUI_X" "$HUI_Z" 320 '中远段'
shoot_band far-vhh600-huizi "$HUI_X" "$HUI_Z" 600 '最远段'

echo "== 档位三连（城市区，看精灵开关；城市放画面中部偏上，避开左下 HUD） =="
srv '/worldbox ui labels on'
sleep 2
read -r CITY_CAM_X CITY_CAM_Z < <(city_cam 150)
shoot_band near-vhh150-city "$CITY_CAM_X" "$CITY_CAM_Z" 150 '近段'
read -r CITY_CAM_X CITY_CAM_Z < <(city_cam 320)
shoot_band mid-vhh320-city "$CITY_CAM_X" "$CITY_CAM_Z" 320 '中远段'
read -r CITY_CAM_X CITY_CAM_Z < <(city_cam 600)
shoot_band far-vhh600-city "$CITY_CAM_X" "$CITY_CAM_Z" 600 '最远段'

echo "== 场景结束，产物 =="
ls -l "$OUT"
if [ -f "$RESAMPLE_FILE" ]; then
    echo "== 有效帧重拍记录 =="
    cat "$RESAMPLE_FILE"
fi
