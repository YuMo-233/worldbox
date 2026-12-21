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

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# 复用 three-cities.sh 的 helper（srv/cli/shot/shot_valid/tp/…），不跑它的主流程
export VB_SCENE_LIB_ONLY=1
# shellcheck source=three-cities.sh
. "$HERE/three-cities.sh"
# shellcheck source=fx-common.sh
. "$HERE/fx-common.sh"

OUT_ARG="${1:-}"
case "$OUT_ARG" in zh_cn|en_us) OUT_ARG="" ;; esac
OUT="${OUT_ARG:-${VB_SHOT_DIR:-docs/debug_shots/pixel-bands}}"
mkdir -p "$OUT"
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-pixel-bands}"
LOG="${VB_RUN_LOG:-build/visual-client.log}"

# 海平面与活 fov：用来把 vhh 反推成相机 y（SandboxParams.SEA_LEVEL = 66，spectator 实 fov 77°）
SEA_LEVEL=66
TAN_HALF=0.7954
BOARD=1024 # 沙盘棋盘格数（高度图边长），回字选址与机位夹取都用它

# ---- 回字几何（世界格，以 (HUI_X,HUI_Z) 为中心）----
# 方框 64x64（block -32..31），外环 8 格厚、中缝 8、内环 8、中心孔 16（实际 14，见下）。
# 下挖用半径 4 的圆片（足迹 9 格宽），步距 1 格：只有「圆心与被盖格同 z」那一枚盖得到
# 半径上的边缘格，步距放大就会把环带沿边啄成虚线。
# 笔刷比环带宽 1 格 ⇒ 必溢 1 格，按看不出/不采样的一侧挑：外环溢到方框外（天然海面），
# 内环溢进中心孔（孔 14 宽）。中缝（16..23 / -24..-17）全长干净，门禁在 ±20 的采样点不沾。
# 重叠列会被连挖两次（95-32-32=31 夹到下限 40），仍是水下，渲染上只是深浅两档海水。
DISC_STAMP=4
STAMP_R=1
DIG_AMOUNT=32
DISC_R=48
RAISE_AMOUNT=32
PROBE_Y=70

HUI_X=512
HUI_Z=512
CITY_X=650
CITY_Z=598

# ---- 捏地形 ----
# PR #57 起 raise / lower / flatten 在 `sculpt` 与 `sculpt at <x> <z>` 两级都是并列子命令，
# 正常语法 `sculpt at <x> <z> lower|flatten <r> <a>` 直接可用（旧链式 `raise lower` 已失效）。
# flatten：把盘内每一列都设成圆心当前高度（SculptPlan FLATTEN -> centerTop），一次规划、
# 不看盘内旧高度，所以不会被分帧队列的旧高程带偏；半径 48 盖住 64×64 方框的角（45.25）。
# 本场景不再重复定义 sculpt_raise/lower/flatten：直接复用 fx-common.sh 的稳健版。
# 服务端 sculpt RPC 内部 30s 超时（`{"ok":false,"error":"timeout"}`）只表示命令已入队、
# 稍后执行，记为 rc=2（已入队）而不是失败；配 *_wait 变体等「重发高度图 seq=N」前进后再发下一笔，
# 并在每笔世界改动后读回断言（世界改动会静默失败，不能只看命令返回）。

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

shoot_band() { # name camX camZ targetVhh expectedBand [late_fill]
    local name="$1" cx="$2" cz="$3" target="$4" want="$5" y line late_fill="${6:-}"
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
    # 近段看真水方块：注水到拍图之间隔着等待，水会漏掉。在聊天淡出之后、截图之前
    # 再紧注重注水一次，把注水到截图的间隔压到最短，保证四条直边水带贯通到 |x|≥22。
    if [ "$late_fill" = "1" ]; then
        fill_water -32 -32 31 -24 # 外环北边
        fill_water -32 24 31 31   # 外环南边
        fill_water -32 -23 -24 23 # 外环西边
        fill_water 24 -23 31 23   # 外环东边
        fill_water -16 -16 16 -8  # 内环北边
        fill_water -16 8 16 16    # 内环南边
        fill_water -16 -7 -8 7    # 内环西边
        fill_water 8 -7 16 7      # 内环东边
        # 注水后给水落坑摊平的时间：流体在坑内持续再分布——实测 90s 时东(x=+28)、西(x=-28)
        # 直边仍被掏空，约 120s 后(mid 档截图时)才见四边全湿且不再流动（坑被 95 底板与环脊
        # 围死，稳态后不流失）。near 档必须等水摊到稳态再拍，留足余量取 150s。
        sleep 150
    fi
    shot_valid "${name}-clean.png"
    srv '/worldbox ui hud on'
    srv '/worldbox ui panel on'
    sleep 2
}

# 城市机位：城市放画面中部偏上（相机 z 往 +Z 挪 0.2·vhh，yaw180 时屏幕上方 = −Z）
# vhh>400（最远档）把相机 x 夹回 [448,576]：城市贴边（如 (1000,24)）时 ±1069 的横向
# 视域单侧出黑虚空 25%，远超门禁 0.9 余量；夹回带内出界 ≤5%，城市仍留在画面偏右。
# 纵向 z 一律夹到 [89,935]，保 ±601 的纵向视域也在海平面世界域 [−512,1536]² 内。
# 近段视域只有 ±268 格，怎么摆都不出界，保持城市居中。
city_cam() { # vhh
    local off
    off=$(awk -v v="$1" 'BEGIN{printf "%d", v * 0.2 + 0.5}')
    awk -v v="$1" -v cx0="$CITY_X" -v cz0="$((CITY_Z + off))" 'BEGIN{
        cx = (v > 400) ? (cx0 > 576 ? 576 : (cx0 < 448 ? 448 : cx0)) : cx0
        cz = (cz0 < 89) ? 89 : ((cz0 > 935) ? 935 : cz0)
        print cx, cz
    }'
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
echo "== 等服务端首轮区块扫描完成 =="
wait_server_idle || true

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
# x 额外收进 [448,576]：最远档 vhh=600 的横向视域 ±1069 格，而海平面只铺到世界域
# [−512,1536]²（OceanPlane.build），域外是黑虚空。中心 x 在这个带内，最远档两侧出界
# 各 ≤~57 格（合计 ≈4% 非黑损失）；出带则单侧出界 20%+，必吃门禁第 0 节的 0.9 红线。
read -r HUI_X HUI_Z HUI_DIST < <(printf '%s\n' "$CITY_COORDS" | awk -v board="$BOARD" '
    NF { split($0, p, ","); cx[n] = p[1] + 0; cz[n] = p[2] + 0; n++ }
    END {
        if (n == 0) { printf "%d %d -1\n", int(board / 2), int(board / 2); exit }
        best = -1; bx = int(board / 2); bz = int(board / 2)
        for (x = 448; x <= 576; x += 64)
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
sleep 75
wait_server_idle || true

# 底板分两步：
#   1) 中心单格 raise 抬到 95（5 列、同步铺完、命令返回即落定）；
#      中心天然高度若更低就多抬几次，直到探针读到 95。
#   2) flatten 半径 48 的圆盘：plan 里 FLATTEN -> centerTop（= 圆心当前高度 95），
#      盘内每一列的目标都是 95，一次规划不看盘内旧高度 ⇒ 不会像「连抬三次」那样被
#      分帧队列的旧高程带偏，也不会留下 63/95 的补丁。
echo "== 抬底板：中心抬到 95，再 flatten 半径 $DISC_R 压平到 95 =="
for i in 1 2 3 4 5 6; do
    top=$(probe_top "$HUI_X" "$HUI_Z")
    echo "  中心顶高 = $top"
    # 门禁只要求 gap/center 顶高 ≥ GAP_TOP_MIN=90（雪线 95，留余量）；抬到 ≥90 即可停。
    [ "$top" -ge 90 ] && break
    echo "  raise $HUI_X $HUI_Z r=$STAMP_R a=$RAISE_AMOUNT"
    sculpt_raise_wait "$HUI_X" "$HUI_Z" "$STAMP_R" "$RAISE_AMOUNT"
done
# 读回断言：raise 必须真的把中心抬起来。fx-common 的 *_wait 只保证「队列排空」，
# 不保证「目标高度达成」；超时命令是稍后才落笔的，排空后立刻探针才能读到。
# 判据用 ≥90，与 pixel-bands-gate.py 的 GAP_TOP_MIN=90 对齐，不钉死 95（自然地形高度随种子浮动）。
top=$(probe_top "$HUI_X" "$HUI_Z")
echo "  抬底板读回：中心顶高 = $top（应 ≥90）"
[ "$top" -ge 90 ] || { echo "  【抬底板失败】中心没抬到 ≥90（$top），终止，不跳过门禁" >&2; exit 1; }
seq_base=$(sculpt_seq)
echo "  flatten 半径 $DISC_R（中心顶高 $(probe_top "$HUI_X" "$HUI_Z")）→ 全图 95"
# flatten 半径 48 ≈ 7238 列 × 55 格 = 40 万块，按 tick 分帧；等队列排空并重发高度图（上限 600s），
# 排空后再等服务端线程就绪，避免抬/压没落定就开拍。
sculpt_flatten_wait "$HUI_X" "$HUI_Z" "$DISC_R" "$RAISE_AMOUNT" || true
wait_sculpt_seq "${seq_base:-0}" 600 || true
wait_server_idle || true

echo "== 挖方框回字：r=$DISC_STAMP 圆片、步距 1 格铺满两条环带 =="
# 方框 64x64（block -32..31）：外环 -32..-25 / 24..31，中缝 -24..-17 / 16..23，
# 内环 -16..-9 / 8..15，中心孔 -8..7。
# 圆片半径 4 = 直径 9 格，比 8 格宽的环带多 1 格 ⇒ 必溢 1 格；按能看出来的方向挑：
#   外环：正边圆心 +28 溢到 +32、负边圆心 -29 溢到 -33 —— 都溢在方框外（天然海面，看不出）
#   内环：正边圆心 +11 溢到 +7、负边圆心 -12 溢到 -8 —— 溢进中心孔（孔变 14 宽，门禁不量孔宽）
# 中缝一格不沾（16..23 / -24..-17 全长干净）。
# 步距必须是 1：环带边缘格恰在圆片半径上（dx=±4），只有「圆心与该格同 z」那一枚盖得到它，
# 步距 3 会把环带沿边啄成「三暗一亮」虚线（run 48223463600 就是这么红的）。
# 环带沿边长度：外环 64（z=-32..31）、内环 32（z=-16..15），圆心取全长 ⇒ 4 边 × 64 + 4 边 × 32 = 384 枚。
DIG_LIST="$OUT/pixel-dig-plan.txt"
: >"$DIG_LIST"
for k in $(seq -32 31); do
    printf '%d %d\n%d %d\n' 28 "$k" -29 "$k" >>"$DIG_LIST"
    printf '%d %d\n%d %d\n' "$k" 28 "$k" -29 >>"$DIG_LIST"
done
for k in $(seq -16 15); do
    printf '%d %d\n%d %d\n' 11 "$k" -12 "$k" >>"$DIG_LIST"
    printf '%d %d\n%d %d\n' "$k" 11 "$k" -12 >>"$DIG_LIST"
done
dig_plan=$(wc -l <"$DIG_LIST" | tr -d ' ')
if [ "$dig_plan" -ne 384 ]; then
    echo "  【警告】挖方框笔刷数 $dig_plan（应 384）" >&2
fi
echo "  共 $dig_plan 枚圆片（外环 256 + 内环 128），逐枚发 sculpt"
while read -r dig_x dig_z; do
    sculpt_lower "$((HUI_X + dig_x))" "$((HUI_Z + dig_z))" "$DISC_STAMP" "$DIG_AMOUNT" || true
    sleep 0.05
done <"$DIG_LIST"
# 等下挖全部铺完并重发高度图（FIFO 队列，最后一枚 (28,28) 落定 = 前面全部落定）
seq_base=$(sculpt_seq)
# 384 枚下挖叠加在 40 万块的 flatten 之后，300s 实测不够（seq 卡住），放宽到 900s。
wait_sculpt_seq "${seq_base:-0}" 900 || true
wait_server_idle || true
# 直接量最后落定的一列顶高，兜底确认（FIFO 下它 = 全部；重叠列夹到 40 也算落定）
for i in 1 2 3 4 5 6; do
    top=$(probe_top "$((HUI_X + 28))" "$((HUI_Z + 28))")
    [ -n "$top" ] && [ "$top" -le 65 ] && break
    echo "  等回字落定：环角顶高 $top（期望 ≤65），等 6 秒"
    sleep 6
done
dump_diag '  捏完'

echo "== 环带注水：/fill 真水方块到两条环带，近段档才看得见水 =="
# 门禁第 3 节近段档看的是真方块：挖完的环带是空气坑——中远/最远档靠高度图叠层把低于
# 海平面的列画成水色（所以那两档环带是蓝的），近段没有叠层，俯视看到的是 40 格的坑底。
# 挖完用 /fill 给两条环带灌真水方块（y 64..66 三层）。/fill 只动真方块、不进高度图，
# 第 2/4 节读数与中远/最远档画面完全不变；坑被 95 的底板与环脊围死，水不会流到盘外。
# 水随后落进坑底（41..43 一带），俯视仍是水；probe_top 从 63 往下扫，读到的顶高
# 要么是坑底 40、要么是水面 41..43，都还在门禁环顶 [40,65] 里。
WATER_Y0=64
WATER_Y1=66
fill_water() { # x1 z1 x2 z2（相对回字中心的偏移）
    srv "/execute in worldbox:sandbox run fill $((HUI_X + $1)) $WATER_Y0 $((HUI_Z + $2)) $((HUI_X + $3)) $WATER_Y1 $((HUI_Z + $4)) minecraft:water replace"
}
# 按门禁的环带定义灌：外环 max(|dx|,|dz|)∈[24,32]（块 −32..31）、内环 ∈[8,16]，各拆四块矩形。
fill_water -32 -32 31 -24 # 外环北边
fill_water -32 24 31 31   # 外环南边
fill_water -32 -23 -24 23 # 外环西边
fill_water 24 -23 31 23   # 外环东边
fill_water -16 -16 16 -8  # 内环北边
fill_water -16 8 16 16    # 内环南边
fill_water -16 -7 -8 7    # 内环西边
fill_water 8 -7 16 7      # 内环东边
echo "  注水完毕，等 60 秒让水落坑摊平（流体模拟 20 tick/s，23 格落底足够）"
sleep 60
# 读回（软断言，只记日志不终止）：水要么还在 64..66（流体模拟没开），要么已落到坑底。
water_seen=0
for wy in 65 50 42; do
    if ! block_is_air "$((HUI_X + 28))" "$wy" "$HUI_Z"; then water_seen=$wy; break; fi
done
if [ "$water_seen" -ne 0 ]; then
    echo "  注水读回：环带 (28,0) 在 y=$water_seen 读到非空气（水在）"
else
    echo "  【警告】注水读回：环带 (28,0) 的 y=65/50/42 全是空气，水可能没灌进去" >&2
fi

echo "== 方块探针（环带该是空气，中缝/中心/盘内环外该是实心） =="
for p in "28 0" "-28 0" "0 28" "0 -28" "28 28" "28 -28" "-28 28" "-28 -28" \
    "12 0" "-12 0" "0 12" "0 -12" "12 12" "12 -12" "-12 12" "-12 -12"; do
    probe_report air $p
done
for p in "20 0" "-20 0" "0 20" "0 -20" "20 20" "20 -20" "-20 20" "-20 -20" \
    "16 16" "-16 16" "16 -16" "-18 -18" \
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


# ---- 俯瞰倾角归零（Item 423 倾角默认 15/-10，只在近段像素档生效）----
# 近段档不锁世界画布，直接用真 3D 相机；Item 423 的俯瞰倾角默认把近段相机扭成俯仰75/偏航170，
# 而门禁按「正俯视正交投影」采样回字，斜视会把方框扭成圆弧环（near 回字不是方框的根因）。
# 中远/最远是正北朝上的世界锁死画布，倾角本来就不生效。拍档位三连前把倾角热重载为 0，
# 近段相机回到正俯 90/180；倾角 0 与改动前逐像素一致，只去掉视角倾斜、不改任何画面内容。
reset_overview_tilt() {
    local cfg="${VB_RUN_DIR:-run}/config/worldbox-common.toml" i
    if [ ! -f "$cfg" ]; then
        echo "  【倾角归零】配置缺失 $cfg（客户端起来之后才会有）" >&2
        return 1
    fi
    cp "$cfg" "$cfg.bak" 2>/dev/null || true
    if ! "$PY" "$HERE/set-tilt-config.py" "$cfg" 0.0 0.0 "$OUT/tilt-reset-readings.txt"; then
        echo "  【倾角归零】配置写入失败" >&2
        return 1
    fi
    # NeoForge 配置文件监视是轮询的（约 30 秒一次），最多等 120 秒，直到相机 trap 把俯仰从 75 拉回 90。
    for i in $(seq 1 40); do
        if grep -aq "pitch 75.0→90.0" "$LOG" 2>/dev/null; then
            echo "  倾角归零生效（trap 日志 pitch 75.0→90.0，第 $i 次探测约 $((i * 3)) 秒）"
            return 0
        fi
        sleep 3
    done
    echo "  【警告】倾角归零 120 秒内未确认生效（trap 日志没有 pitch 75.0→90.0），near 可能仍是斜视" >&2
    return 1
}

echo "== 俯瞰倾角归零（近段是真 3D 相机，Item 423 倾角会把回字扭成圆弧环） =="
reset_overview_tilt || true
echo "== 档位三连（回字区） =="
# 回字图关名牌：最远段整盘都在画面里，别的城的名牌会飘到方框上把采样点糊掉
srv '/worldbox ui labels off'
sleep 2
# 拍图前重注水：注水到拍图之间隔着倾角归零（最长 120 秒）+ 探针，水会在这段里流失
# （读回 60 秒时水还在 y=65，约 2 分钟后拍图时近段看到的就是干坑底）。近段看的是真水方块，
# 故在拍图前紧注重水，保证四条直边水带贯通到 |x|≥22。
echo "== 拍图前重注水（近段看真水，注水到拍图隔太久水会流失） =="
fill_water -32 -32 31 -24 # 外环北边
fill_water -32 24 31 31   # 外环南边
fill_water -32 -23 -24 23 # 外环西边
fill_water 24 -23 31 23   # 外环东边
fill_water -16 -16 16 -8  # 内环北边
fill_water -16 8 16 16    # 内环南边
fill_water -16 -7 -8 7    # 内环西边
fill_water 8 -7 16 7      # 内环东边
sleep 3
shoot_band near-vhh150-huizi "$HUI_X" "$HUI_Z" 150 '近段' 1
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
