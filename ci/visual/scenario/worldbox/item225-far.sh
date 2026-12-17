#!/usr/bin/env bash
# Item 225 云端场景：远景（沙盒俯视）能看出灾害痕迹 —— 焦黑 / 病斑进远景调色板。
#
# 只造局、落机位、放灾、拍照，<b>一条断言都没有</b>——判据在 item225-far-gate.sh，
# 判据常量写在 tools/item225_far.py。
#
# 机位是<b>远景 / 正交</b>（沙盒俯视，玩法里最常看的那层）：相机在目标城正上方、离地很高、
# 近乎正俯（pitch 89），落在 ViewState 的 OVERVIEW 段（cameraY > sea+120），画的是远景体素网格、
# 不是近景真方块。诊断行 [far-view] mode=ortho 会打出来，判据靠它确认「这确实是远景帧」。
#
# 一灾一座城（同 217）：灾害痕迹写进方块、留着不还原，同一块地放完火再放瘟疫，地面已经不是草皮、
# 瘟疫染不上去。火用城 #1、瘟疫用城 #2。地震那组只拍灾前/灾后并注明「远景无建筑」（见报告）。
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=../lib.sh
. "$HERE/../../lib.sh"
# 只当库用：拿 three-cities.sh 里的 srv / cli / tp / shot_valid / wait_in_sandbox
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item225-far}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/cloud-item225}"
mkdir -p "$OUT"
echo "== 远景灾害场景（Item 225）：世界 $WORLD，种子 $SEED，输出 $OUT =="

LOG="${VB_RUN_LOG:-${VB_RUN_DIR:-run}/logs/latest.log}"
if ! grep -aq 'setup three 完成' "$LOG" 2>/dev/null; then
    echo "  客户端日志还没有 setup 行（$LOG），先用占位值兜底"
fi

# ---------------------------------------------------------------- 造局
echo "== 建世界（创造，种子 $SEED）=="
VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
    "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}"
echo
sleep 3

# 服端就绪判定：建世界后服务端可能还没起来，这时发指令会回 {"ok":false,"error":"timeout"}
# （首轮实测 worldbox enter / gamemode / gamerule 三条都超时）。先用一条无害指令探活，
# 探到 ok:true 再往下走，别靠固定 sleep 硬等。
srv_until_ok() {  # srv_until_ok <指令> [最多试几次]
    local cmd="$1" tries="${2:-20}" i reply
    for ((i = 0; i < tries; i++)); do
        reply=$(vb_server_cmd "$cmd")
        case "$reply" in
            *'"ok":true'*) log_reply "$reply" "$cmd"; return 0 ;;
        esac
        echo "  【等服端】$cmd => $reply（第 $((i + 1)) 次，等 3 秒重试）"
        sleep 3
    done
    log_reply "$reply" "$cmd"
    return 1
}

echo "== 等服端就绪 =="
srv_until_ok '/execute in worldbox:sandbox run time query gametime' 30 \
    || echo "  【警告】探活一直没 ok，继续（后面每条指令自己重试）"

echo "== 进沙盘维度 =="
srv_until_ok '/execute as @a run worldbox enter' 10
sleep 5
wait_in_sandbox || true
check_in_sandbox

echo "== 冻结（时间 / 天气 / HUD 全关，差分成纯地形变化）=="
srv_until_ok '/execute as @a run gamemode spectator @s' 10
srv_until_ok '/execute in worldbox:sandbox run gamerule doDaylightCycle false' 10
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'
srv '/worldbox ui hud off'
srv '/worldbox ui panel off'
srv '/worldbox ui labels off'
sleep 3

echo "== 三国开局：一座灾用一座城（同种子同坐标，机位随城平移）=="
VB_HTTP_TIMEOUT=600 srv "/worldbox setup three $SEED"
sleep 5
srv '/worldbox build flush 64'
sleep 5
srv '/worldbox sim speed 0'
sleep 2

# 读三座城的坐标：setup 每座城打一行
#   [worldbox] setup three：王国 #1「甲」城 #1「城名」@512,512 人口 60 tier 1
CITY_X=()
CITY_Z=()
while IFS= read -r line; do
    if [[ "$line" =~ 城\ #([0-9]+)「[^」]*」@(-?[0-9]+),(-?[0-9]+) ]]; then
        id=${BASH_REMATCH[1]}
        x=${BASH_REMATCH[2]}
        z=${BASH_REMATCH[3]}
        CITY_X[id]=$x
        CITY_Z[id]=$z
    fi
done < <(grep -a 'setup three' "$LOG" 2>/dev/null | tail -8)

if [ -z "${CITY_X[1]:-}" ] || [ -z "${CITY_X[2]:-}" ] || [ -z "${CITY_X[3]:-}" ]; then
    echo "【失败】没从日志里读到三座城坐标（$LOG）" >&2
    grep -a 'setup three' "$LOG" 2>/dev/null | tail -8 >&2
    exit 1
fi
for i in 1 2 3; do
    echo "  城 #$i：(${CITY_X[$i]}, ${CITY_Z[$i]})"
done

# ---------------------------------------------------------------- 机位（远景 / 正交，世界锁死）
# 相机在目标落点正上方、离地 CAM_Y、近乎正俯（pitch 89）。
# CAM_Y 选 430：sea=66 时 cameraY-sea=364 > overviewAbove(120)，落在 OVERVIEW 段（正交远景）；
# 正交视野半高 = 364 × tan(35°) ≈ 255 格 > PixelBand.midMax(240) ⇒ 像素档位进 MID（**世界锁死画布**）。
# 为什么必须世界锁死：NEAR 档画布是「屏幕分辨率 / 缩放」，远景网格一重建（灾害换料后重发高度图会重建）
# 整幅的 bayer 抖动就整体错位，before/after 全屏都在飘（首轮实测：左缘对照 0.12~0.16，过不了 0.10）。
# 世界锁死画布宽高 = 地图格数、抖动锚在世界坐标上，重建前后同一块地抖出同样的格 → 稳定。
# 430 是「刚好进 MID 且留 15 格余量」：再低（<409）会掉回 NEAR，再高灾变圆盘在画面里太小。
CAM_Y=430
aim_far_camera() {  # aim_far_camera <落点X> <落点Z>
    local x=$1 z=$2
    # 正北看 = yaw 180；pitch 89 近乎正俯（90 会被相机锁钉死，89 稳）
    tp "$x" "$CAM_Y" "$z" 180 89
    dump_diag '  远景机位'
}

# 落机位后先「热身」：连拍两张丢掉。llvmpipe 下区块/远景网格是流式加载的，机位一挪要几十秒才画全。
settle_at() {  # settle_at <城X> <城Z>
    aim_far_camera "$1" "$2"
    sleep 20
    shot_valid "warmup-a.png"
    sleep 10
    shot_valid "warmup-b.png"
    sleep 5
}

# 把「此刻日志写到第几行 + 本地时刻」落成一份小记，紧跟在截图之前调。
# 判据里没法用文件 mtime（云端产物拷回来就成新的了），也跨不了两本日志的时钟；
# 但同一本 client.log 的行号是单调的，用它就能证明「某条刷新日志发生在截图之前、又在放灾之后」。
shot_timeline() {  # shot_timeline <标签>
    local tag=$1 lines
    lines=$(wc -l <"$LOG" 2>/dev/null) || lines=0
    printf 'lines=%s time=%s\n' "$lines" "$(date +%H:%M:%S)" >"$OUT/shot-$tag.txt"
}


# 灾害圆心夹到盘内（同 217：setup three 有两座城落在角上，半径 40 的圆盘会有四分之一落到盘外）。
BOARD=1024
clamp_center() {  # clamp_center <中心> <半径> → 夹进 [半径+4, 边长-半径-4]
    local value=$1 radius=$2
    local low=$((radius + 4))
    local high=$((BOARD - radius - 4))
    if [ "$value" -lt "$low" ]; then value=$low; fi
    if [ "$value" -gt "$high" ]; then value=$high; fi
    echo "$value"
}

disaster_pair() {  # <标签> <fire|plague|quake> <城X> <城Z> <半径> [强度]
    local tag=$1 kind=$2 x=$3 z=$4 radius=$5 strength=${6:-}
    x=$(clamp_center "$x" "$radius")
    z=$(clamp_center "$z" "$radius")
    echo "== $tag（$kind @($x,$z) 半径 $radius，圆心已夹到盘内）=="
    settle_at "$x" "$z"
    # 告诉客户端「要标注的灾害区域」，渲染器每帧把它投影成屏幕矩形打 [disaster-region] 行，
    # 判据读 screen_rect 当采样区（不再写死坐标）。灾前灾后各设一次（相机没动，矩形一样）。
    cli "/worldbox view disaster-region $x $z $radius $kind" >/dev/null
    shot_valid "${tag}-before.png"
    # 把这一对的 [disaster-region] 行（含 screen_rect 与 模式）当场落到文件里，判据读它当采样区。
    # 不能事后从整份日志 tail -1：相机一挪、旧区域没清，就会被新机位重新投影，最后一条往往
    # 属于下一对灾（实测：fire 的 tail 是 403,-21，plague 是 196,401，全错位）。
    grep -aoE "\[disaster-region\] kind=$kind [^\"]*模式=[^ ]+" "$LOG" 2>/dev/null | tail -1 \
        >"$OUT/region-$kind.txt"
    sleep 8
    shot_valid "${tag}-before-dup.png"

    if [ -n "$strength" ]; then
        srv "/worldbox disaster at $x $z $kind $radius $strength"
        sleep 60
    else
        srv "/worldbox disaster at $x $z $kind $radius"
        sleep 6
    fi
    shot_timeline "$tag"
    shot_valid "${tag}-after.png"
    sleep 8
    shot_valid "${tag}-after-dup.png"
    # 清掉区域标注：不清的话下一对挪相机时，这个旧区域会被新机位重新投影，污染日志里的
    # [disaster-region] 行（判据若回退读日志 tail 就会拿到错位的矩形）。
    cli "/worldbox view disaster-region clear" >/dev/null
    echo
}

# 对照：同一套远景相机 / 同一套等待，但**不放假灾**。这块地离三座城都在 500 格开外。
control_pair() {
    echo "== 04-control（不放灾，只等同样长的时间）=="
    settle_at 512 200
    shot_valid "04-control-before.png"
    sleep 14
    shot_valid "04-control-after.png"
    echo
}

# 火：落点放在**开阔地、远离城市精灵**。远景会把城画成色块 + 旗子 + 浮空数字，落点压在城上，
# 焦黑环会被名牌和屋顶盖住、远景看不出来（首轮实测：圆心在城上，采样区全是城贴图）。
# 盘心 (512,512) 离三座城都 ≥250 格，是开阔地。
FIRE_X=512;   FIRE_Z=512
# 瘟疫：**必须落在有城的落点**——瘟疫是「让城里的人感染」，圆心没城 / 城里没人就播不下去
# （首轮实测：落点放开阔地，日志「没有城 / 城里没人，瘟疫播不下去」，一格病斑都没染）。
# 所以瘟疫用城 #1 的坐标（setup 读出来的），相机跟到城上；病斑环在城色块外圈仍可见。
PLAGUE_X="${CITY_X[1]}"; PLAGUE_Z="${CITY_Z[1]}"

# 半径 60：MID 档一格≈0.94 屏幕像素，半径 60 的圆盘直径≈113 屏幕像素，圆盘够大、中心成片，
# 采样框紧贴圆盘时受灾区占满采样框（半径 40 时圆盘只有 75 像素，边缘抖动占比太高、读数被稀释）。
disaster_pair "01-fire"    fire    "$FIRE_X"   "$FIRE_Z"   60
disaster_pair "02-plague"  plague  "$PLAGUE_X" "$PLAGUE_Z" 60
# 地震：远景本来就不画建筑（ADR 0002：远景只有色块+旗子+数字，房子看不见），
# 所以「建筑移除」在远景不可见。这里只拍灾前/灾后存盘作证据，判据不拿它当焦黑/病斑那一档。
disaster_pair "03-quake"   quake   700 512 60 3
control_pair

echo "== 产物 =="
ls -l "$OUT"
