#!/usr/bin/env bash
# worldbox 专属场景：A3 居民行为层（ADR 0023）云端出图取证。
#
# 三段，一段一台戏、机位各自写死，同机位同一世界时间：
#   ① 静止 vs 活着：台上并排两个居民，一个 NoAI 冻住（对照），一个跑行为层（活的）。
#      隔一段时间连拍两张 + 读两人 Pos —— 活的那个位置变了、冻的那个一格没动，
#      差分只落在活的那个身上，证明「位置真在变」。
#   ② IDLE 前后朝向：把居民关进 1×1 的坑里（走不动），只让它做 IDLE 的随机转身。
#      隔一段时间连拍两张 + 读 Rotation —— yaw 变了而位置没变，证明「不站桩」。
#   ③ 求职轨迹：一个平民（无工作、城里有空位）会触发「求职」往工作点走。
#      连拍三张 + 读三次 Pos —— 位置一路朝工作点挪，证明「求职不是摆设」。
#
# 全程：时间/天气冻结（同一世界时间），浮层全关，模拟**保持运行**（行为层要靠它跑）。
# 用法：ci/visual/scenario/worldbox/residents-behaviour.sh [输出目录]
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
export VB_SCENE_LIB_ONLY=1
# shellcheck source=three-cities.sh
. "$HERE/three-cities.sh"

# $1 是 visual.yml 传进来的语言标记（zh_cn / en_us），不是输出目录——three-cities.sh
# 已按同一约定把 OUT 定成 VB_SHOT_DIR。这里只在显式给了非语言参数时才改 OUT，
# 否则图会落到 <仓库>/zh_cn/ 下、产物上传拿不到 PNG（2026-12-11 实踩）。
if [ -n "${1:-}" ] && [ "$1" != "zh_cn" ] && [ "$1" != "en_us" ]; then
    OUT="$1"
fi
mkdir -p "$OUT"
STRUCT="${VB_OUT_DIR:-build}/a3-behaviour-struct.txt"
mkdir -p "$(dirname "$STRUCT")"
: > "$STRUCT"
echo "== A3 居民行为层场景：图写到 $OUT，读数写到 $STRUCT =="

# ---------------------------------------------------------------------------
# 场景几何（写死，与 a3_behaviour_gate.py 一一对应，改这里必须同步改判据）
# ---------------------------------------------------------------------------
# 台面放在沙盘中心一带的平地（512 盘中心 256、1024 盘中心 512，这里取 512 盘能用的 300,300）。
STAGE_X=300; STAGE_Z=300; STAGE_Y=72
CAM_X=300; CAM_Y=82; CAM_Z=318; CAM_YAW=180; CAM_PITCH=18   # 从 +z 侧俯看台面

# ① 静止 vs 活着：两个居民并排（x 差 3 格）
ALIVE_X=298; FROZEN_X=302; PAIR_Z=300
ALIVE_ID=20101; FROZEN_ID=20102
# ② IDLE 朝向：关进 1×1 坑，站坑底
IDLE_X=306; IDLE_Z=300
IDLE_ID=20201
# ③ 求职轨迹：平民，从台面一侧出发
WORK_X=292; WORK_Z=300
WORK_ID=20301

srv_read() { # <标签> <grep 模式> <指令>
    local label="$1" pat="$2" cmd="$3" log="${VB_RUN_LOG:-build/visual-client.log}" hits=''
    srv "$cmd"
    sleep 2
    if [ -f "$log" ]; then
        hits=$(grep -a -- "$pat" "$log" | tr '\n' '\036' | sed 's/\x1e$//' | sed 's/\x1e/ ‖ /g')
    fi
    printf '%s\t%s\n' "$label" "${hits:-<MISSING>}" >>"$STRUCT"
    echo "  读数 ${label}: ${hits:-<MISSING>}"
}

srv_json() { # <标签> <指令>
    local label="$1" cmd="$2" reply
    reply=$(vb_server_cmd "$cmd")
    printf '%s\t%s\n' "$label" "$reply" >>"$STRUCT"
    echo "  回执 ${label}: $reply"
}

# 读一个实体的 Pos（三格浮点），写进 struct 并回显。
read_pos() { # <标签> <tag>
    local label="$1" tag="$2" log="${VB_RUN_LOG:-build/visual-client.log}" hits=''
    srv "/execute in worldbox:sandbox run data get entity @e[tag=$tag,limit=1] Pos"
    sleep 2
    if [ -f "$log" ]; then
        hits=$(grep -a 'has the following entity data' "$log" | tail -1)
    fi
    printf '%s\t%s\n' "$label" "${hits:-<MISSING>}" >>"$STRUCT"
    echo "  ${label}: ${hits:-<MISSING>}"
}

# 读一个实体的 Rotation（yaw pitch），写进 struct 并回显。
read_rot() { # <标签> <tag>
    local label="$1" tag="$2" log="${VB_RUN_LOG:-build/visual-client.log}" hits=''
    srv "/execute in worldbox:sandbox run data get entity @e[tag=$tag,limit=1] Rotation"
    sleep 2
    if [ -f "$log" ]; then
        hits=$(grep -a 'has the following entity data' "$log" | tail -1)
    fi
    printf '%s\t%s\n' "$label" "${hits:-<MISSING>}" >>"$STRUCT"
    echo "  ${label}: ${hits:-<MISSING>}"
}

build_stage() {
    echo "== 搭台：石台 + 背墙 + 清场 =="
    srv_json 'FILL-FLOOR' "/execute in worldbox:sandbox run fill $((STAGE_X-16)) $((STAGE_Y-1)) $((STAGE_Z-10)) $((STAGE_X+16)) $((STAGE_Y-1)) $((STAGE_Z+10)) stone"
    srv_json 'FILL-WALL' "/execute in worldbox:sandbox run fill $((STAGE_X-16)) $STAGE_Y $((STAGE_Z-10)) $((STAGE_X+16)) $((STAGE_Y+8)) $((STAGE_Z-9)) gray_concrete"
    srv_json 'FILL-CLEAR' "/execute in worldbox:sandbox run fill $((STAGE_X-16)) $STAGE_Y $((STAGE_Z-8)) $((STAGE_X+16)) $((STAGE_Y+8)) $((STAGE_Z+10)) air"
    sleep 2
}

# ---------------------------------------------------------------------------
# 建世界 + 进沙盘 + 冻时间天气 + 关浮层（模拟保持运行）
# ---------------------------------------------------------------------------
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

echo "== 冻时间天气 + 关浮层（模拟保持运行） =="
srv '/gamemode spectator Dev'
srv '/gamerule doDaylightCycle false'
srv '/gamerule fallDamage false'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run gamerule fallDamage false'
srv '/execute in worldbox:sandbox run gamerule doMobSpawning false'
srv '/execute in worldbox:sandbox run gamerule randomTickSpeed 0'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'
srv '/worldbox ui labels off'
srv '/worldbox ui hud off'
srv '/worldbox ui panel off'
cli '/worldbox view residents off'

echo "== 定机位 → 等区块加载 → 搭台 =="
tp "$CAM_X" "$CAM_Y" "$CAM_Z" "$CAM_YAW" "$CAM_PITCH"
printf 'CAMERA-WANT\t%s %s %s %s %s\n' "$CAM_X" "$CAM_Y" "$CAM_Z" "$CAM_YAW" "$CAM_PITCH" >>"$STRUCT"
sleep 20
build_stage
sleep 5
dump_diag '  机位'
srv_read 'CAMERA-POS' 'has the following entity data' '/data get entity @a[limit=1] Pos'

echo "== 在台面中心建一座城（让居民有家点/工作点/食物点） =="
srv "/execute in worldbox:sandbox as @a positioned $STAGE_X $STAGE_Y $STAGE_Z run worldbox sim city found $STAGE_X $STAGE_Z 20"
sleep 2
CITY_LOG="${VB_RUN_LOG:-build/visual-client.log}"
CITY_ID=$( { grep -a 'sim city found' "$CITY_LOG" 2>/dev/null || true; } | tail -1 | sed -nE 's/.*#([0-9]+).*/\1/p')
CITY_ID="${CITY_ID:-1}"
printf 'CITY-ID\t%s\n' "$CITY_ID" >>"$STRUCT"
echo "  城 id: $CITY_ID"

# ---------------------------------------------------------------------------
# ① 静止 vs 活着
# ---------------------------------------------------------------------------
echo "== ① 静止 vs 活着：冻一个（NoAI）+ 活一个，隔时连拍两张 =="
# 活的：正常居民，跑行为层（会随机移动）。
srv "/execute in worldbox:sandbox run summon worldbox:human_resident $ALIVE_X $STAGE_Y $PAIR_Z {Tags:[\"a3\",\"a3alive\"],residentId:$ALIVE_ID,cityId:$CITY_ID,duty:\"CITIZEN\",raceKey:\"human\"}"
# 冻的：NoAI 关掉一切 AI，一格不动，作对照。
srv "/execute in worldbox:sandbox run summon worldbox:human_resident $FROZEN_X $STAGE_Y $PAIR_Z {Tags:[\"a3\",\"a3frozen\"],residentId:$FROZEN_ID,cityId:$CITY_ID,duty:\"CITIZEN\",raceKey:\"human\",NoAI:1b}"
sleep 4
read_pos 'PAIR-ALIVE-POS-A' a3alive
read_pos 'PAIR-FROZEN-POS-A' a3frozen
shot_valid 'a3-pair-before.png'
echo "  等行为层跑一会儿（~12 s）"
sleep 12
read_pos 'PAIR-ALIVE-POS-B' a3alive
read_pos 'PAIR-FROZEN-POS-B' a3frozen
shot_valid 'a3-pair-after.png'
srv '/execute in worldbox:sandbox run kill @e[tag=a3alive]'
srv '/execute in worldbox:sandbox run kill @e[tag=a3frozen]'

# ---------------------------------------------------------------------------
# ② IDLE 前后朝向（关进 1×1 坑，只转身不位移）
# ---------------------------------------------------------------------------
echo "== ② IDLE 朝向：关进 1×1 坑，隔时连拍两张 + 读 Rotation =="
# 坑：四周砌墙，坑底站人。走不动 → 只剩 IDLE 的随机转身。
srv_json 'PIT-WALLS' "/execute in worldbox:sandbox run fill $((IDLE_X-1)) $STAGE_Y $((IDLE_Z-1)) $((IDLE_X+1)) $((STAGE_Y+2)) $((IDLE_Z+1)) stone hollow"
srv_json 'PIT-CLEAR' "/execute in worldbox:sandbox run fill $IDLE_X $STAGE_Y $IDLE_Z $IDLE_X $((STAGE_Y+2)) $IDLE_Z air"
srv "/execute in worldbox:sandbox run summon worldbox:human_resident $IDLE_X $STAGE_Y $IDLE_Z {Tags:[\"a3\",\"a3idle\"],residentId:$IDLE_ID,cityId:$CITY_ID,duty:\"CITIZEN\",raceKey:\"human\",NoGravity:1b}"
sleep 4
read_rot 'IDLE-ROT-A' a3idle
read_pos 'IDLE-POS-A' a3idle
shot_valid 'a3-idle-before.png'
echo "  等 IDLE 转身（~12 s）"
sleep 12
read_rot 'IDLE-ROT-B' a3idle
read_pos 'IDLE-POS-B' a3idle
shot_valid 'a3-idle-after.png'
srv '/execute in worldbox:sandbox run kill @e[tag=a3idle]'

# ---------------------------------------------------------------------------
# ③ 求职轨迹（平民往工作点走）
# ---------------------------------------------------------------------------
echo "== ③ 求职轨迹：平民从台面一侧出发，连拍三张 + 读三次 Pos =="
srv "/execute in worldbox:sandbox run summon worldbox:human_resident $WORK_X $STAGE_Y $WORK_Z {Tags:[\"a3\",\"a3work\"],residentId:$WORK_ID,cityId:$CITY_ID,duty:\"CITIZEN\",raceKey:\"human\"}"
sleep 4
read_pos 'WORK-POS-0' a3work
shot_valid 'a3-work-t0.png'
echo "  等求职行为走一段（~8 s）"
sleep 8
read_pos 'WORK-POS-1' a3work
shot_valid 'a3-work-t1.png'
echo "  再走一段（~8 s）"
sleep 8
read_pos 'WORK-POS-2' a3work
shot_valid 'a3-work-t2.png'
srv '/execute in worldbox:sandbox run kill @e[tag=a3work]'

# 收尾：浮层开回去
srv '/worldbox ui labels on'
srv '/worldbox ui hud on'
srv '/worldbox ui panel on'
echo "== A3 行为层场景拍完了，图在 $OUT，读数在 $STRUCT =="
