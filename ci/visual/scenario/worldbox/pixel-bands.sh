#!/usr/bin/env bash
# worldbox 专属场景：Item 167 沙盒像素三档 + 回字细节留存（云端拍图）。
#
# 三档判据是正交视野半高 viewHalfHeight：近段 ≤240、中远段 ≤400、最远段 >400（切点照原版
# WorldBox，带 8% 迟滞）。机位按 vhh = (相机 y − 海平面) × tan(fov/2) 反推相机高度，
# 云端 spectator 实 fov 是 70 × 1.1 = 77°（LiveFov 抓的活值），tan(38.5°) ≈ 0.7954。
#
# 回字：远景地形来自生成器的密度函数（SandboxHeightmapFactory），/fill 动的是真方块、不进
# 高度图，能写高度图的**只有** `/worldbox sculpt`（SculptService 是唯一注册的 ColumnOverride）。
# 而 sculpt 的笔刷只有圆形（SculptPlan 的作用域就是 dx²+dz² ≤ r²），没有矩形刷，所以只能拼：
#   1. 底板：中心先抬到 95（单个 r=1 圆片，命令同步落完），再 `flatten` 半径 48 的圆盘——
#      flatten 把盘内每一列都设成圆心高度（SculptPlan FLATTEN -> centerTop），一次规划、
#      不依赖盘内旧高度，所以不会像「连抬三次」那样被分帧队列的旧高程带偏；
#   2. 环：在每个要挖的 LOD4 格原点上落一枚 **r=1** 的圆片下挖 32 格（95 -> 63 < 海平面 66）。
#      相邻格原点相距 4 > 2r+1 = 3，圆片足迹（±1）互不重叠 → 每列只挖一次。
#      上一轮用 r=4 圆片沿边密排，相邻圆片重叠，同一列被挖两次（95-32-32 = 31 被夹到 40），
#      这就是「环上最低 40」的来源；远端又因队列积压还没轮到，残留 95。
# 远景俯瞰的细层格宽是 4（ViewState.gridWidth()=4 → VoxelSurface.fineHeight 取格原点），
# 格原点都落在 4 的倍数上（fineX0 对齐 128），所以 HUI 取 4 的倍数、圆心逐个落在格原点上，
# 铺出来的环在渲染上正好是「2 格厚 = 8 块」的直边方框，四角也是方的（不再是圆角）。
#
# 回字几何（世界格，以 (HUI_X,HUI_Z) 为中心）：
#   外框 64×64 粗 8（环带 max(|dx|,|dz|) ∈ [24,32]）
#   中缝 8（[16,24]）、内框 32×32 粗 8（[8,16]）、中心 16×16 空（<8）。
# 换成 LOD4 格坐标（原点 = HUI + 4·i）：外环 max(|i|,|j|) ∈ {6,7}、中缝 {4,5}、
# 内环 {2,3}、中心 ≤1；要挖的格原点共 112 + 48 = 160 个。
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
# 远景俯瞰细层每 4 格取一次格原点（VoxelSurface.fineHeight → map.surfaceY(格原点)），
# 格原点都在 4 的倍数上。下挖用 r=1 的单格圆片（足迹 ±1）。
# 外环：NEAR 档建的是 LOD1 细网格（逐列读高度图），只挖格原点会留下 1/4 亮格，
#   方框判据的直边暗段覆盖率会掉到 0.75（<0.85）。所以外环用十字铺砌：
#   r=1 的十字（5 格）在 x+2z≡0 (mod 5) 的格点上恰好不重不漏铺满平面，
#   只保留十字与外环带相交的格点 → 外环每列恰好挖一次，三档都是实心 8 格宽环。
#   中缝格原点离外环带 ≥4 格，不会被十字足迹踩到。
# 内环：只挖 48 个格原点本身（相邻原点相距 4 > 2r+1=3，互不重叠）。
#   内环不做十字铺砌：内环外沿紧贴中缝格原点（相距仅 1 格），铺砌必然把中缝格原点挖掉，
#   中缝 8 格会缩成 4 格。内环在 NEAR 档因此是「3 暗 1 亮」的虚线环，MID/FAR 档仍是实心。
# 上一轮用 r=4 圆片沿边密排，相邻圆片重叠 → 同列被挖两次（95-32-32=31，夹到下限 40），
# 这就是「环上最低 40」的来源；远端点又因队列积压没轮到，残留 95。
STAMP_R=1
DIG_AMOUNT=32
DISC_R=48
RAISE_AMOUNT=32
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

# flatten：把盘内每一列都设成圆心当前高度（SculptPlan FLATTEN -> centerTop），一次规划、
# 不看盘内旧高度，所以不会被分帧队列的旧高程带偏；半径 48 盖住 64×64 方框的角（45.25）。
FLATTEN_SYNTAX=""
sculpt_flatten() { # x z radius amount
    local reply=""
    if [ "$FLATTEN_SYNTAX" = plain ] || [ -z "$FLATTEN_SYNTAX" ]; then
        reply=$(vb_server_cmd "/worldbox sculpt at $1 $2 flatten $3 $4")
        case "$reply" in
            *'"ok":true'*) FLATTEN_SYNTAX=plain; return 0 ;;
        esac
        [ "$FLATTEN_SYNTAX" = plain ] && { echo "  【捏地形失败】flatten at $1 $2 r=$3 a=$4 => $reply" >&2; return 1; }
    fi
    # 子命令挂在 raise 底下的老树：`sculpt at x z raise flatten <r> <a>`
    reply=$(vb_server_cmd "/worldbox sculpt at $1 $2 raise flatten $3 $4")
    case "$reply" in
        *'"ok":true'*) FLATTEN_SYNTAX=nested; return 0 ;;
    esac
    echo "  【捏地形失败】flatten(嵌套) at $1 $2 r=$3 a=$4 => $reply" >&2
    return 1
}

# 服务端「重发高度图 seq=N」日志里的最大序号：finishForward 只在整个队列排空时触发，
# 所以 seq 前进 = 这一批捏地形真的铺完了、且新高度图已经广播给客户端。
sculpt_seq() {
    grep -a '重发高度图 seq=' "$LOG" 2>/dev/null |
        grep -ao 'seq=[0-9]*' | tail -1 | cut -d= -f2
}

wait_sculpt_seq() { # 起始序号 超时秒
    local base="${1:-0}" limit="${2:-240}" i now
    for ((i = 0; i < limit; i += 5)); do
        now=$(sculpt_seq)
        if [ -n "$now" ] && [ "$now" -gt "$base" ]; then
            echo "  heightmapSeq ${base} -> ${now}"
            return 0
        fi
        sleep 5
    done
    echo "  【警告】等 heightmapSeq 超过 $base 超时（${limit}s）" >&2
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
# 远景细层格原点都在 4 的倍数上（fineX0 对齐 128、格距 4），把中心对齐到 4 的倍数，
# 下挖笔刷圆心才能逐个落在格原点上（差 2 块就整列错过采样列）。
HUI_X=$(( HUI_X / 4 * 4 ))
HUI_Z=$(( HUI_Z / 4 * 4 ))

: >"$OUT/pixel-readings.txt"
: >"$OUT/pixel-probes.txt"

# 先把相机挪到回字中心再捏：捏地形是 level.setBlock，方块只写进**已加载**的区块。
# 站在棋盘中心（沙盘出生点，离回字 500+ 格）捏的话方块写了 but 无人加载 → setBlock 返回 false
# （日志只打 debug），只有 heightmap 的 overrides 生效 ⇒ 远景画得出环，真方块却还没挖。
# 上一轮就是这么被探针抓到的（16 个 air 探针全判 solid）。
echo "== 相机先挪到回字中心（让区块加载，捏方块才落得下去） =="
tp "$HUI_X" "$(vhh_to_y 320)" "$HUI_Z" 180 90
sleep 10

# 底板分两步：
#   1) 中心单格 raise 抬到 95（5 列、同步铺完、命令返回即落定）；
#      中心天然高度若更低就多抬几次，直到探针读到 95。
#   2) flatten 半径 48 的圆盘：plan 里 FLATTEN -> centerTop（= 圆心当前高度 95），
#      盘内每一列的目标都是 95，一次规划不看盘内旧高度 ⇒ 不会像「连抬三次」那样被
#      分帧队列的旧高程带偏，也不会留下 63/95 的补丁。
echo "== 抬底板：中心抬到 95，再 flatten 半径 $DISC_R 压平到 95 =="
for i in 1 2 3 4; do
    top=$(probe_top "$HUI_X" "$HUI_Z")
    echo "  中心顶高 = $top"
    [ "$top" = 95 ] && break
    echo "  raise $HUI_X $HUI_Z r=$STAMP_R a=$RAISE_AMOUNT"
    sculpt_raise "$HUI_X" "$HUI_Z" "$STAMP_R" "$RAISE_AMOUNT"
    sleep 3
done
seq_base=$(sculpt_seq)
echo "  flatten 半径 $DISC_R（中心顶高 $(probe_top "$HUI_X" "$HUI_Z")）→ 全图 95"
sculpt_flatten "$HUI_X" "$HUI_Z" "$DISC_R" "$RAISE_AMOUNT"
# 等 flatten 铺完并重发高度图（半径 48 ≈ 7238 列 × 55 格 = 40 万块，按 tick 分帧）
wait_sculpt_seq "${seq_base:-0}" 300

echo "== 挖方框回字：外环十字铺砌 + 内环逐格原点（r=$STAMP_R） =="
# 外环十字铺砌：中心格点满足 x+2z ≡ 0 (mod 5)，十字（中心±上下左右）不重不漏。
# 只收十字与外环带（block 坐标 -32..-25 / 24..31 的方环）相交的格点。
outer=0
for dx in $(seq -34 34); do
    for dz in $(seq -34 34); do
        rem=$(( (dx + 2 * dz) % 5 ))
        [ "$rem" -lt 0 ] && rem=$(( rem + 5 ))
        [ "$rem" -ne 0 ] && continue
        hit=0
        for off in "0 0" "1 0" "-1 0" "0 1" "0 -1"; do
            ox=$(( dx + ${off% *} ))
            oz=$(( dz + ${off#* } ))
            [ "$ox" -lt -32 ] || [ "$ox" -gt 31 ] && continue
            [ "$oz" -lt -32 ] || [ "$oz" -gt 31 ] && continue
            if { [ "$ox" -ge -32 ] && [ "$ox" -le -25 ]; } || { [ "$ox" -ge 24 ] && [ "$ox" -le 31 ]; } || \
               { [ "$oz" -ge -32 ] && [ "$oz" -le -25 ]; } || { [ "$oz" -ge 24 ] && [ "$oz" -le 31 ]; }; then
                hit=1
                break
            fi
        done
        [ "$hit" -ne 1 ] && continue
        sculpt_lower "$((HUI_X + dx))" "$((HUI_Z + dz))" "$STAMP_R" "$DIG_AMOUNT" || true
        outer=$((outer + 1))
        sleep 0.05
    done
done
# 内环：48 个格原点（cell 下标 i,j 任一 ∈ {-4,-3,2,3} 且都在 [-4,3] 内），只挖原点本身。
inner=0
for i in $(seq -4 3); do
    for j in $(seq -4 3); do
        ii=0
        jj=0
        case "$i" in -4 | -3 | 2 | 3) ii=1 ;; esac
        case "$j" in -4 | -3 | 2 | 3) jj=1 ;; esac
        [ "$ii" -eq 0 ] && [ "$jj" -eq 0 ] && continue
        sculpt_lower "$((HUI_X + 4 * i))" "$((HUI_Z + 4 * j))" "$STAMP_R" "$DIG_AMOUNT" || true
        inner=$((inner + 1))
        sleep 0.05
    done
done
if [ "$outer" -ne 448 ] || [ "$inner" -ne 48 ]; then
    echo "  【警告】笔刷数 外环=$outer（应 448） 内环=$inner（应 48）" >&2
else
    echo "  共发 $((outer + inner)) 枚单格圆片（外环十字 448 + 内环原点 48，每列恰好挖一次）"
fi
# 等下挖全部铺完并重发高度图（FIFO 队列，最后一枚 (28,28) 落定 = 前面全部落定）
seq_base=$(sculpt_seq)
wait_sculpt_seq "${seq_base:-0}" 300 || true
# 直接量最后落定的一列顶高，兜底确认（FIFO 下它 = 全部）
for i in 1 2 3 4 5 6; do
    top=$(probe_top "$((HUI_X + 28))" "$((HUI_Z + 28))")
    [ "$top" = 63 ] && break
    echo "  等回字落定：环角顶高 $top（期望 63），等 6 秒"
    sleep 6
done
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
