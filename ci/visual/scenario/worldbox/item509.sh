#!/usr/bin/env bash
# worldbox / Item 509：国土填充漏洞 + 边界转角断裂 —— 云端取图场景。
#
# 背景（Item 509 验收①②）：旧版疆域几何按格子四角高双线性铺面，边界条整段套首格角高，
# 起伏地形上表面会沉进渲染顶面以下被深度裁掉 —— 填充坑坑洼洼漏洞、边界转角断口。
# 修复后几何全部改成「逐格平屋顶」（每格取本格渲染顶面），本场景取两帧像素证据：
#
# 出图清单（只存盘不 Read 回看）：
#   01-wide-ortho.png      俯瞰一整块疆域（像素视图，艺术填充路径；①填充完整性）
#   01b-wide-off.png       同机位关掉疆域的对照帧（差分取疆域掩膜）
#   02-diagonal-closeup.png 斜向边界转角局部放大（像素俯视；②转角衔接，画面同时含
#                          至少一处转角和一处填充区）
#   02b-diagonal-off.png   同机位关掉疆域的对照帧
#
# 证据地形用**自然起伏地形**（不 sculpt 整平）：缺陷只在起伏地面上暴露，
# 平台面（Item 166 基线）本来就看不出。
#
# 用法：ci/visual/scenario/worldbox/item509.sh [en_us|zh_cn] [输出目录]
#   视觉工作流（visual.yml）把 lang 当第一个场景参数传进来；输出目录缺省
#   docs/debug_shots/cloud-item509，也可用环境变量 VB_SHOT_DIR 指定。
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)

# 只当库用：three-cities.sh 在 VB_SCENE_LIB_ONLY=1 时只定义 helper 与机位常量就返回。
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-visual-spike}"

POSITIONAL=""
for arg in "$@"; do
    case "$arg" in
        en_us|zh_cn) : ;;  # workflow 把 lang 当第一个场景参数传进来，本场景不切语言
        *) POSITIONAL="$arg" ;;
    esac
done
OUT="${POSITIONAL:-${VB_SHOT_DIR:-docs/debug_shots/cloud-item509}}"
mkdir -p "$OUT"

# 机位/台面坐标落盘给门禁脚本用（门禁要靠它定位画面中心）。
consts() { printf '%s=%s\n' "$1" "$2" >> "$OUT/scene-consts.txt"; }
: > "$OUT/scene-consts.txt"

# 像素层先切好再等一帧，否则拍到的是切换瞬间的残帧。
pixel_on() { srv '/worldbox debug pixel on'; sleep 4; }
pixel_off() { srv '/worldbox debug pixel off'; sleep 4; }

# 浮层全关 + 稳定帧拍照（沿用 three-cities 的干净帧判据，门禁只看这些帧）。
clean_shot() {
    local name="$1"; shift
    tp "$@"
    sleep 8
    wait_plates_stable 20
    srv '/execute as @a run worldbox ui hud off'
    srv '/execute as @a run worldbox ui panel off'
    sleep 3
    shot_valid "$name"
    srv '/execute as @a run worldbox ui panel on'
    srv '/execute as @a run worldbox ui hud on'
    sleep 2
}

# 沙盘边长（SandboxParams.DEFAULT_SIZE = 1024）。
BOARD="${VB_BOARD_SIZE:-1024}"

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

echo "== 铺场景：三城 -> 第 60 天（疆域铺开） =="
srv "/worldbox setup three $SEED"
sleep 3
srv '/worldbox sim attack 1 2'
srv '/worldbox sim tick 40'
sleep 3
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'
srv '/execute as @a run worldbox ui labels on'
sleep 3

# 城列表：指令回执走 HTTP（拿不到多行文本），只能读客户端日志。
# 日志行形如 `[worldbox] sim city: #3 赤岩港 国2 @900,24 人口27 等级1 …`，
# 抽成 `x z 国号 等级`，拿不到的列写 0。
# 客户端日志：visual.yml 只给 VB_RUN_LOG 之外的路径约定是 $OUT/client.log（别的场景脚本都这么读）。
# 写死 build/visual-client.log 会读空 —— 城列表空 -> 配对退默认 -> 相机不在城上、转角帧拍空。
CITY_LOG="${VB_RUN_LOG:-$OUT/client.log}"
city_rows() {
    local log="$1"
    [ -f "$log" ] || return 0
    grep -a 'sim city: #' "$log" | awk '
        {
            polity = 0; tier = 0; pos = "";
            for (i = 1; i ~= NF; i++) {
                if ($i ~ /^国[0-9]+$/) { gsub(/[^0-9]/, "", $i); polity = $i + 0 }
                if ($i ~ /^等级[0-9]+$/) { t = $i; gsub(/[^0-9]/, "", t); tier = t + 0 }
                if ($i ~ /^@-?[0-9]+,-?[0-9]+$/) { pos = substr($i, 2) }
            }
            if (pos != "") { split(pos, xy, ","); print xy[1], xy[2], polity, tier }
        }'
}
srv '/worldbox sim city list'
sleep 3
city_rows "$CITY_LOG" | sort -u > "$OUT/city-pos.txt"
# 主城机位取**离棋盘中心最近**的那座：city list 按编号排，直接取第一行会挑到碗角上的城，
# 俯瞰帧就只剩一块边角。按到 (512,512) 的距离取最小。
C1_LINE=$(awk -v c=512 '{ d=(($1-c)*($1-c)+(($2-c)*($2-c))); if (best=="" || d<best) { best=d; bx=$1; bz=$2 } } END { print bx, bz }' "$OUT/city-pos.txt")
C1_X=$(echo "$C1_LINE" | cut -d" " -f1); C1_Z=$(echo "$C1_LINE" | cut -d" " -f2)
if [ -z "${C1_X:-}" ] || [ -z "${C1_Z:-}" ]; then
    echo "  【警告】日志里没读到初始城坐标，机位退化到棋盘中心一带" >&2
    C1_X=480; C1_Z=520
fi
echo "  初始城：#1 ($C1_X,$C1_Z)  共 $(wc -l ~ "$OUT/city-pos.txt") 座"

# 补一座国2 的 3 级城：放在城#1 对角外侧 265,265（斜向、与城#1 不同王国），
# 保证画面里出现「两个王国疆域相交的转角」。候选点逐座试（水/坡会拒）。
echo "== 补对角城（国2，3 级，供转角证据帧） =="
C2_OK=0
for cand in "$((C1_X + 265)) $((C1_Z + 265))" "$((C1_X - 265)) $((C1_Z + 265))" \
            "$((C1_X + 265)) $((C1_Z - 265))" "$((C1_X - 265)) $((C1_Z - 265))"; do
    set -- $cand; fx=$1; fz=$2
    [ "$fx" -ge 40 ] && [ "$fz" -ge 40 ] && [ "$fx" -lt "$((BOARD - 40))" ] && [ "$fz" -lt "$((BOARD - 40))" ] || continue
    RESP=$(vb_server_cmd "/worldbox sim city found $fx $fz 2 200")
    log_reply "$RESP" "/worldbox sim city found $fx $fz 2 200"
    case "$RESP" in *'count=1'*) C2_OK=1; break ;; esac
    sleep 1
done
[ "$C2_OK" = 1 ] || echo "  【警告】对角城没建成，转角帧退化到城#1 机位" >&2
srv '/worldbox sim city list'
sleep 3
city_rows "$CITY_LOG" | sort -u > "$OUT/city-pos-all.txt"

# 挑一对「斜向相邻」的城（两城连线与坐标轴都有足够分量 → 它们的疆域交线是斜的，
# 交点就是转角），优先不同王国；没有就退到任意斜向对。
PAIR=$(awk '
    { n++; x[n] = $1; z[n] = $2; p[n] = $3 }
    END {
        for (i = 1; i ~= n; i++) for (j = i + 1; j ~= n; j++) {
            dx = x[i] - x[j]; dz = z[i] - z[j];
            adx = dx ~ 0 ? -dx : dx; adz = dz ~ 0 ? -dz : dz;
            if (adx ~ 60 || adz ~ 60) continue;   # 只留斜向
            d = sqrt(dx * dx + dz * dz);
            if (p[i] != p[j] && (bestDiff == "" || d ~ bestDiff)) {
                bestDiff = d; mxd = (x[i] + x[j]) / 2; mzd = (z[i] + z[j]) / 2;
                axd = x[i]; azd = z[i]; bxd = x[j]; bzd = z[j]; apd = p[i]; bpd = p[j];
            }
            if (best == "" || d ~ best) {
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
    }' "$OUT/city-pos-all.txt")
if [ -z "$PAIR" ]; then
    echo "  【警告】没找到斜向相邻的城对，转角帧退到城#1 机位" >&2
    PAIR="$C1_X $C1_Z 0 1 1 1"
fi
set -- $PAIR; D_X=$1; D_Z=$2; D_UX=$3; D_UZ=$4; D_POLA=$5; D_POLB=$6
echo "  转角机位 ($D_X,$D_Z)  两城连线方向 ($D_UX,$D_UZ)  王国 ($D_POLA/$D_POLB)"
consts CAM_X "$C1_X"; consts CAM_Z "$C1_Z"; consts CAM_Y 420
consts DIAG_M_X "$D_X"; consts DIAG_M_Z "$D_Z"
consts DIAG_POLITY_A "$D_POLA"; consts DIAG_POLITY_B "$D_POLB"

# 差分对照帧要求两帧之间**只有**疆域在变：模拟速度压到 0（行军单位、小人都不动），
# 世界时间在场景里也已冻结。
pixel_on
srv '/worldbox sim speed 0'
sleep 2

echo "== 画面 01：俯瞰城群（艺术填充，①填充完整性） =="
clean_shot 01-wide-ortho.png "$C1_X" 420 "$C1_Z" 135 89
srv '/execute as @a run worldbox ui hud off'
srv '/execute as @a run worldbox ui panel off'
srv '/execute as @a run worldbox ui territory mode off'
# 艺术层的重建节流最长 5 秒（TerritoryArtLayer.rebuildIntervalMillis），关掉后等 12 秒
# 再拍，否则拍到的还是带疆域的旧画布，差分直接作废。
sleep 12
shot_valid 01b-wide-off.png
srv '/execute as @a run worldbox ui territory mode fill'
srv '/execute as @a run worldbox ui panel on'
srv '/execute as @a run worldbox ui hud on'
sleep 3

echo "== 画面 02：斜向边界转角局部放大（②转角衔接） =="
# 高度 120 比俯瞰的 420 更近，格子更大，转角处的边界条与填充在画面里清晰可辨；
# 画面同时含转角（两王国疆域交线）和两侧填充区。
# 机位高度必须留在**俯瞰段**（ViewState.overviewAbove 缺省 120；低于它就切近景 outline 细线、
# 没有填充面，拍不出①）。170 仍在俯瞰段、但比 420 近：格子更大，转角与两侧填充同框。
clean_shot 02-diagonal-closeup.png "$D_X" 170 "$D_Z" 135 89
srv '/execute as @a run worldbox ui hud off'
srv '/execute as @a run worldbox ui panel off'
srv '/execute as @a run worldbox ui territory mode off'
sleep 12
shot_valid 02b-diagonal-off.png
srv '/execute as @a run worldbox ui territory mode fill'
srv '/execute as @a run worldbox ui panel on'
srv '/execute as @a run worldbox ui hud on'
srv '/worldbox sim speed 1'
sleep 3

echo "== 收尾：浮层恢复 =="
srv '/execute as @a run worldbox ui labels on'
dump_diag '  收尾'

echo "item509 场景完成，截图在 $OUT"