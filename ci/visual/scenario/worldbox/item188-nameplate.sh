#!/usr/bin/env bash
# item 188：城市名牌头像 + 距离淡出 —— 云端拍图（**改前 / 改后共用同一套脚本**）。
#
# 为什么要单独一份：three-cities.sh 是 item 168/184 的通用画面契约（四张一组的断言帧），
# 改它会动既有门禁的机位与产物名；这份只拍 item 188 要证明的五件事：
#
#   01-near     城#1 约 41 格 —— 头像（皮肤头）+ 皇冠角标，alpha 1.00
#   02-closeup  城#1 约 26 格 —— 同上的放大特写（判据脚本按这块牌裁出来放大存盘）
#   03-mid      城#1 约 139 格 —— 中途档，alpha 约 0.40（近 60 / 远 160 线性）
#   04-far      城#1 约 265 格 —— 最虚档，alpha 压到 0.25，牌还在（不消失）
#   05-ortho    沙盘俯瞰 —— **正交段恒 1.00，不做任何透明度衰减**（m00065 主人口径）
#
# 每帧拍「名牌开 / 名牌关」两张：差分图给像素判据，同帧的诊断行给透明度对账。
# 每帧的诊断行落进 `$OUT/item188-diag.tsv`（两列：帧名 \t 诊断行），
# 由 tools/item188_diag_readings.py 核对「最虚 == 按配置算出来的 alpha（乘上正交权重）」。
#
# 复用 three-cities.sh 的 helper：VB_SCENE_LIB_ONLY=1 source 它，它在主流程前就返回，
# 只留下 srv/cli/shot/shot_valid/tp/expect_camera/check_mode/wait_plates_stable/diag_* 这些函数，
# 以及 SEED / WORLD / OUT 与机位常量。
#
# 用法：ci/visual/scenario/worldbox/item188-nameplate.sh [语言标记 en_us|zh_cn]
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=three-cities.sh
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh" "${1:-zh_cn}"

DIAG_TSV="$OUT/item188-diag.tsv"
: >"$DIAG_TSV"

diag_raw() { diag_tail | sed -E 's/^.*worldbox 名牌诊断: //'; }

record_diag() {
    local name="$1" line
    line=$(diag_raw)
    if [ -z "$line" ]; then
        echo "  【警告】日志里没有名牌诊断，$name 无法对账" >&2
        return 1
    fi
    printf '%s\t%s\n' "$name" "$line" >> "$DIAG_TSV"
    echo "  $name 诊断：$(printf '%s' "$line" | cut -c1-220)"
}

# 从诊断行的「牌面 #i 城|军 左/上 宽x高〔首〕」段里挑一块牌，输出 "x,y,w,h,#i"。
# 判据脚本拿它当 --box 去裁像素：差分只给形状，认不出哪块是首都 / 哪块是军牌。
pick_plate() {  # pick_plate <诊断行> <城|军> <首|普通>
    "$PY" -c '
import re, sys
line, want_kind, want_cap = sys.argv[1], sys.argv[2], sys.argv[3]
pat = re.compile(r"#(\d+) (城|军) (-?\d+)/(-?\d+) (\d+)x(\d+)( 首)?")
for m in pat.finditer(line):
    if m.group(2) != want_kind:
        continue
    if (want_cap == "首") != bool(m.group(7)):
        continue
    print("%s,%s,%s,%s" % (m.group(3), m.group(4), m.group(5), m.group(6)))
    sys.exit(0)
sys.exit(1)
' "$1" "$2" "$3"
}

frame() {  # frame <帧名> <x> <y> <z> <yaw> <pitch>
    local name="$1"; shift
    echo "== $name：相机 $* =="
    tp "$@"
    sleep 12
    wait_plates_stable 180 || true
    check_mode "$WANT_MODE"
    sleep 4
    shot_valid "${name}-on.png" || true
    record_diag "$name" || true
    local line
    line=$(diag_raw)
    echo "  取牌（判据脚本按这些矩形裁像素）：首都城牌=$(pick_plate "$line" 城 首 || echo 无)" \
         "军牌=$(pick_plate "$line" 军 普通 || echo 无)" \
         "普通城牌=$(pick_plate "$line" 城 普通 || echo 无)"
    srv '/worldbox ui labels off'
    sleep 2
    shot_valid "${name}-off.png" || true
    srv '/worldbox ui labels on'
    sleep 2
    echo
}

echo "== 建世界（种子 $SEED，创造） =="
# 建世界最长 180 s（scaffold 侧 CREATE_TIMEOUT_MS），HTTP 超时放宽到 300 s
VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
    "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}"
echo
sleep 3

echo "== 进沙盘维度 =="
# /worldbox enter 的 source 必须是玩家；scaffold 的 client.command 只发客户端指令表，
# 所以用 execute as @a 把控制台的执行源换成本地玩家。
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

echo "== 铺场景：三城 -> 第 60 天（18 城 + 军队#1） =="
# 不改这一段：与 three-cities.sh 同一个世界，改前改后可比。18 城保证帧里既有首都也有普通城。
srv "/worldbox setup three $SEED"
sleep 3
srv '/worldbox sim attack 1 2'
srv '/worldbox sim tick 40'
sleep 3
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'
srv '/worldbox ui labels on'
# 浮层全关：像素判据只认干净帧（GATES G258 同口径：hud / panel 在 llvmpipe 下会糊在牌上）
srv '/worldbox ui hud off'
srv '/worldbox ui panel off'
sleep 3
wait_in_sandbox || true
check_in_sandbox

# 机位：城#1 在 (480, 768)。yaw = atan2(-dx, dz)（0=+Z 南，90=-X 西），与 /tp 同一套口径。
#   near:     dx=-40, dz= 10 -> 76°   d≈41 格
#   closeup:  dx=-25, dz= -7 -> 106°  d≈26 格
#   mid:      dx=-135,dz= 35 -> 75°   d≈139 格
#   far:      dx=-220,dz=148 -> 56°   d≈265 格
WANT_MODE=PERSPECTIVE frame 01-near     520 100 758  76 14
WANT_MODE=PERSPECTIVE frame 02-closeup  505 100 775 106 20
WANT_MODE=PERSPECTIVE frame 03-mid      615 100 733  75  5
WANT_MODE=PERSPECTIVE frame 04-far      700  88 620  56  8
WANT_MODE=ORTHO       frame 05-ortho    650 400 598 135 89

echo "== 各帧诊断（帧名 / 诊断行） =="
if [ -f "$DIAG_TSV" ]; then
    cat "$DIAG_TSV"
fi

echo "== 场景结束，产物 =="
ls -l "$OUT"

if [ -f "$RESAMPLE_FILE" ]; then
    echo "== 有效帧重拍记录（帧 / 第几次拿到干净帧 / 非黑比例） =="
    cat "$RESAMPLE_FILE"
    if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
        {
            echo '### item188 有效帧重拍'
            echo '| 帧 | 第几次拿到干净帧 | 非黑比例 |'
            echo '| --- | --- | --- |'
            awk -F'\t' '{printf "| %s | %s | %s |\n", $1, $2, $3}' "$RESAMPLE_FILE"
        } >> "$GITHUB_STEP_SUMMARY"
    fi
fi