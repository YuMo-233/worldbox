#!/usr/bin/env bash
# worldbox 专属场景：G211-7 / G211-8 / G211-9 实体居民（云端拍图门禁的取证场景）。
#
# 三段，一段一台戏、机位各自写死：
#   ① G211-7 玩家皮肤：把**本机客户端玩家自己的 UUID** 塞进 human_resident 的 ownerUuid，
#      站背后拍一张 —— 渲染层拿这个 UUID 去 SkinManager 换皮（ResidentSkin），
#      所以画面里那个人应当就是玩家本人的皮肤，不是原版默认皮。
#      读数走客户端指令 `/worldbox debug skin <居民号>`：`skin=<path> real=true slim=<bool>`。
#   ② G211-8 盔甲槽：zombie_resident（duty=SOLDIER）走门禁那条
#      `item replace entity ... armor.head with minecraft:iron_helmet`，
#      拍「戴盔前 / 戴盔后 / 戴盔走两步」三张 —— 头盔必须画在**头上**（差分只落在头部带），
#      且换位置后不脱落。读数走 `data get entity ... ArmorItems` + `worldbox residents info`。
#   ③ G211-9 上限与回收：先给玩家建一座城（settle）好让 `/worldbox residents spawn 100`
#      有王国可用，再在玩家周围捏 70 个实体 —— 实体层每秒扫一次，超上限就把「离玩家最远」
#      的丢掉（reason=cap）；随后把玩家挪出回收半径，剩下的按 reason=despawn 全收走。
#      读数走计分板计数 + `/worldbox residents count`（`实体 N · 上限 C · 半径 R格 · 名册 M 人`）
#      与日志行 `[worldbox] 实体回收 residentId=<n> reason=<cap|despawn>`。
#
# 全程同一套搭台（41×24 石台 + 灰混凝土背墙，和 residents.sh 一模一样），时间/天气/浮层冻结，
# 模拟 `/worldbox sim speed 0` 冻住，`view residents off` 关掉模拟快照那层纸片人。
#
# 用法：ci/visual/scenario/worldbox/residents-entity.sh [输出目录]
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
export VB_SCENE_LIB_ONLY=1
# shellcheck source=three-cities.sh
. "$HERE/three-cities.sh"

OUT="${1:-${VB_SHOT_DIR:-docs/debug_shots/residents-entity}}"
mkdir -p "$OUT"
STRUCT="${VB_OUT_DIR:-build}/g211e-struct.txt"
mkdir -p "$(dirname "$STRUCT")"
: > "$STRUCT"
echo "== G211-7/8/9 实体居民场景：图写到 $OUT，读数写到 $STRUCT =="

# ---------------------------------------------------------------------------
# 场景几何（写死，与 residents_entity_gate.py 一一对应，改这里必须同步改判据）
# ---------------------------------------------------------------------------
CAM_X=799; CAM_Y=121; CAM_Z=807; CAM_YAW=180; CAM_PITCH=10
STAGE_Y=120
WALL_Z=792
SKIN_X=798; ARMOR_X=798; CAP_CENTER_X=798; CAP_CENTER_Z=800
FAR_X=870; FAR_Y=150; FAR_Z=870      # 回收用：离台面 ~100 格，远超回收半径（64+4）
FAR_YAW=135; FAR_PITCH=12            # 从东南高处回望台面（(870,870)→(798,800) 是西北向）
SETTLE_X=512; SETTLE_Y=70; SETTLE_Z=512   # 建城点：沙盘中心一带，离台面 ~390 格，不挡画面

SKIN_ID=11701
ARMOR_ID=11801
CAP_BASE_ID=11900
CAP_COUNT=70                 # > residentEntityCap 默认 64，多出来的按「远的先丢」回收
SKIN_OWNER_UUID=''           # 运行期从 /data get entity 读玩家 UUID 填进来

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

# 客户端指令的读数：走 /api/clientcommand，回显只在客户端日志里（`[worldbox] skin ...`）
cli_read() { # <标签> <grep 模式> <指令>
    local label="$1" pat="$2" cmd="$3" log="${VB_RUN_LOG:-build/visual-client.log}" hits=''
    cli "$cmd"
    sleep 2
    if [ -f "$log" ]; then
        hits=$(grep -a -- "$pat" "$log" | tr '\n' '\036' | sed 's/\x1e$//' | sed 's/\x1e/ ‖ /g')
    fi
    printf '%s\t%s\n' "$label" "${hits:-<MISSING>}" >>"$STRUCT"
    echo "  读数 ${label}: ${hits:-<MISSING>}"
}

build_stage() {
    echo "== 搭台：台面 + 背墙 + 清场 =="
    srv_json 'FILL-FLOOR' "/execute in worldbox:sandbox run fill 780 119 $WALL_Z 820 119 815 stone"
    srv_json 'FILL-WALL' "/execute in worldbox:sandbox run fill 780 $STAGE_Y $WALL_Z 820 132 794 gray_concrete"
    srv_json 'FILL-CLEAR' "/execute in worldbox:sandbox run fill 780 $STAGE_Y 795 820 150 808 air"
    sleep 2
}

# ---------------------------------------------------------------------------
# ① G211-7 玩家皮肤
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

echo "== 冻模拟 + 冻时间天气 + 关浮层 =="
srv '/worldbox sim speed 0'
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
srv_read 'CAMERA-POS' 'has the following entity data' '/data get entity @a[limit=1] Pos'
build_stage
sleep 5
dump_diag '  机位'

echo "== 参照帧：台上什么都没有 =="
shot_valid 'g211e-bg.png'

echo "== ① G211-7：玩家 UUID 塞进人形居民的 ownerUuid，站背后拍 =="
# 玩家 UUID：/data get entity 回的是 [I;a, b, c, d]，四段十进制 int，要拼成 8-4-4-4-12。
# 负数段必须先 & 0xFFFFFFFF 转无符号再打：bash 的 printf %08x 遇到负数会按 64 位补码
# 打出 16 位十六进制（实测 -167562164 → fffffffff603ff6c），拼出来的 UUID 是错的。
UUID_LOG="${VB_RUN_LOG:-build/visual-client.log}"
srv '/data get entity @a[limit=1] UUID'
sleep 2
UUID_RAW=$( { grep -a 'has the following entity data' "$UUID_LOG" 2>/dev/null || true; } | tail -1)
printf 'PLAYER-UUID-RAW\t%s\n' "$UUID_RAW" >>"$STRUCT"
UUID_PARTS=$(printf '%s' "$UUID_RAW" | sed -n 's/.*\[I;\(.*\)\].*/\1/p' | tr -d ' ')
if [ -n "$UUID_PARTS" ]; then
    # shellcheck disable=SC2086
    set -- $(printf '%s' "$UUID_PARTS" | tr ',' ' ')
    if [ "$#" -eq 4 ]; then
        # 4 个 int = 32 位十六进制，先打成长串再按 8-4-4-4-12 插横杠（printf 的占位符没法
        # 复用同一个数，%08x-%04x-%04x-%04x-%012x 少给一个参数会把第 5 段打成 000000000000）。
        UUID_HEX=$(printf '%08x%08x%08x%08x'             "$(( $1 & 0xFFFFFFFF ))" "$(( $2 & 0xFFFFFFFF ))"             "$(( $3 & 0xFFFFFFFF ))" "$(( $4 & 0xFFFFFFFF ))")
        SKIN_OWNER_UUID="${UUID_HEX:0:8}-${UUID_HEX:8:4}-${UUID_HEX:12:4}-${UUID_HEX:16:4}-${UUID_HEX:20:12}"
    fi
fi
printf 'PLAYER-UUID\t%s\n' "${SKIN_OWNER_UUID:-<MISSING>}" >>"$STRUCT"
echo "  玩家 UUID: ${SKIN_OWNER_UUID:-<MISSING>}"

# duty 用 CITIZEN：Item 173 的名牌只给 KING/LEADER 挂，用 KING 会在头顶多一行名字牌，
# 这张帧要的是「干净剪影」用来量像素，名牌由 173 自己的 residents-names 场景取证。
srv "/execute in worldbox:sandbox run summon worldbox:human_resident $SKIN_X $STAGE_Y 800 {Tags:[\"g211e\",\"g211skin\"],residentId:$SKIN_ID,cityId:7,duty:\"CITIZEN\",raceKey:\"human\",ownerUuid:\"$SKIN_OWNER_UUID\",NoGravity:1b}"
# yaw180 = 面朝 -z，也就是**背对**相机（相机在 z=807 的正 +z 侧）——门禁要求「站背后拍」
srv "/execute in worldbox:sandbox run tp @e[tag=g211skin] $SKIN_X $STAGE_Y 800 180 0"
sleep 4
shot_valid 'g211e-skin-back.png'
# 再转过来拍一张正面（只做对照，判据不强制）
srv "/execute in worldbox:sandbox run tp @e[tag=g211skin] $SKIN_X $STAGE_Y 800 0 0"
sleep 3
shot_valid 'g211e-skin-front.png'
cli_read 'SKIN' '\[worldbox\] skin' "/worldbox debug skin $SKIN_ID"
# ownerUuid 走日志读：`data get <路径>` 的控制台回话是「… has the following entity data: "值"」，
# 不带键名；/api/servercommand 的回执只给 success 与命令回显，读不到值。
srv_read 'SKIN-DATA' 'has the following entity data: "' '/execute in worldbox:sandbox run data get entity @e[tag=g211skin,limit=1] ownerUuid'
srv '/execute in worldbox:sandbox run kill @e[tag=g211skin]'

# ---------------------------------------------------------------------------
# ② G211-8 盔甲槽
# ---------------------------------------------------------------------------
echo "== ② G211-8：战士居民戴铁头盔（戴前 / 戴后 / 走两步各一张） =="
srv "/execute in worldbox:sandbox run summon worldbox:zombie_resident $ARMOR_X $STAGE_Y 800 {Tags:[\"g211e\",\"g211armor\"],residentId:$ARMOR_ID,cityId:7,duty:\"SOLDIER\",raceKey:\"zombie\",NoGravity:1b}"
srv "/execute in worldbox:sandbox run tp @e[tag=g211armor] $ARMOR_X $STAGE_Y 800 0 0"
sleep 4
shot_valid 'g211e-armor-bare.png'
srv_json 'ARMOR-BEFORE' "/execute in worldbox:sandbox run data get entity @e[tag=g211armor,limit=1] ArmorItems"

srv '/execute in worldbox:sandbox run item replace entity @e[tag=g211armor,limit=1] armor.head with minecraft:iron_helmet'
sleep 3
srv_read 'ARMOR-AFTER' 'has the following entity data' '/execute in worldbox:sandbox run data get entity @e[tag=g211armor,limit=1] ArmorItems'
srv_read 'INFO-SOLDIER' '\[worldbox\] residents info:' '/execute in worldbox:sandbox run worldbox residents info '"$ARMOR_ID"
shot_valid 'g211e-armor-helmet.png'

# 走两步：换个位置再拍，头盔得跟着头走（差分仍只落在头部带）
srv "/execute in worldbox:sandbox run tp @e[tag=g211armor] $((ARMOR_X + 2)) $STAGE_Y 800 0 0"
sleep 3
shot_valid 'g211e-armor-walk.png'
srv '/execute in worldbox:sandbox run kill @e[tag=g211armor]'

# ---------------------------------------------------------------------------
# ③ G211-9 上限与回收
# ---------------------------------------------------------------------------
echo "== ③ G211-9：给玩家建城（让 spawn 有王国）→ 刷 100 人 → 周围捏 70 个实体压上限 =="
# settle 要求命令源是玩家（要 bindPlayerPolity 绑 UUID），所以 execute as @a at @s 转一手
srv_json 'SETTLE' "/execute in worldbox:sandbox as @a positioned $SETTLE_X $SETTLE_Y $SETTLE_Z run worldbox settle G211试验城"
sleep 2
srv_read 'SPAWN-100' '\[worldbox\] residents spawn:' '/execute in worldbox:sandbox as @a at @s run worldbox residents spawn 100'
sleep 3

# G211-5 的名册侧读数：打死一个真身，名册必须少一人（名册是权威，实体只是投影）。
# 这一步放在手捏 70 个 g211cap 之前，台上的居民全是刚刷的名册成员，选谁都是真身。
srv_read 'ROSTER-BEFORE' '\[worldbox\] residents count:' '/execute in worldbox:sandbox run worldbox residents count'
srv '/execute in worldbox:sandbox run execute as @e[type=#worldbox:residents,limit=1] run damage @s 40 minecraft:fall'
sleep 2
srv_read 'ROSTER-AFTER' '\[worldbox\] residents count:' '/execute in worldbox:sandbox run worldbox residents count'
srv_read 'DEATH-KILL' '居民死亡 residentId=' '/execute in worldbox:sandbox run worldbox residents count'

# 70 个实体，围着台面撒开（间距 3 格，横向 ±12 格），tag=g211cap 便于计数
i=0
while [ "$i" -lt "$CAP_COUNT" ]; do
    dx=$(( (i % 9) * 3 - 12 ))
    dz=$(( (i / 9) * 3 - 9 ))
    srv "/execute in worldbox:sandbox run summon worldbox:human_resident $((CAP_CENTER_X + dx)) $STAGE_Y $((CAP_CENTER_Z + dz)) {Tags:[\"g211e\",\"g211cap\"],residentId:$((CAP_BASE_ID + i)),cityId:7,duty:\"CITIZEN\",raceKey:\"human\",NoGravity:1b}"
    i=$((i + 1))
done
echo "  等实体层扫一轮（3 s）"
sleep 3
srv '/scoreboard objectives remove g211cap'
srv '/scoreboard objectives add g211cap dummy'
srv '/execute in worldbox:sandbox run execute as @e[tag=g211cap] run scoreboard players add #g211cap g211cap 1'
srv_read 'CAP-COUNT' '#g211cap has' '/scoreboard players get #g211cap g211cap'
srv_read 'RESIDENTS-COUNT-A' '\[worldbox\] residents count:' '/execute in worldbox:sandbox run worldbox residents count'
srv_read 'RECYCLE-CAP' '实体回收 residentId=.* reason=cap' '/execute in worldbox:sandbox run worldbox residents count'

# G211-10 的 tick 读数：64 个实体都在场时读 NeoForge 的 /neoforge tps
# （每维一行「<维>: <tps> TPS (<ms> ms/tick)」）。云端跑软件渲染，拍照本身会拖住服务端，
# 所以这里的读数只当参考；G211-10 的硬断言在 GameTest（g211_tick_budget_with_64_entities）里量。
srv_read 'TPS-SANDBOX' 'worldbox:sandbox:' '/neoforge tps'
# Can't keep up! 命中次数（云端渲染/截图会造成停顿，只作诊断）
KEEPUP=$( { grep -ac "Can't keep up" "$UUID_LOG" 2>/dev/null || true; } )
printf 'KEEPUP	%s
' "${KEEPUP:-0}" >>"$STRUCT"
srv_read 'KEEPUP-READ' 'Can.t keep up' '/neoforge tps'
# 台面还在、人还有（图只做存档，判据不拿它算数）
shot_valid 'g211e-cap.png'

echo "== ③ 回收：把玩家挪出台面 140 格，等实体层把远处的全收走 =="
tp "$FAR_X" "$FAR_Y" "$FAR_Z" "$FAR_YAW" "$FAR_PITCH"
printf 'CAMERA-WANT-FAR\t%s %s %s %s %s\n' "$FAR_X" "$FAR_Y" "$FAR_Z" "$CAM_YAW" "$CAM_PITCH" >>"$STRUCT"
sleep 25
srv_read 'CAMERA-POS-FAR' 'has the following entity data' '/data get entity @a[limit=1] Pos'
srv_read 'RESIDENTS-COUNT-B' '\[worldbox\] residents count:' '/execute in worldbox:sandbox run worldbox residents count'
srv_read 'RECYCLE-DESPAWN' '实体回收 residentId=.* reason=despawn' '/execute in worldbox:sandbox run worldbox residents count'
srv '/scoreboard players set #g211capleft g211cap 0'
srv '/execute in worldbox:sandbox run execute as @e[tag=g211cap] run scoreboard players add #g211capleft g211cap 1'
srv_read 'CAP-LEFT' '#g211capleft has' '/scoreboard players get #g211capleft g211cap'
shot_valid 'g211e-recycle.png'

# 收尾：浮层开回去（客户端留给通用层停）
srv '/worldbox ui labels on'
srv '/worldbox ui hud on'
srv '/worldbox ui panel on'
echo "== 实体居民场景拍完了，图在 $OUT，读数在 $STRUCT =="
