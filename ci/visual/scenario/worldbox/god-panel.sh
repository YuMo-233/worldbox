#!/usr/bin/env bash
# Item 200 云端场景：上帝面板的「有权限常驻 / 没权限不显示 / 点一下真放出灾」。
#
# 判据不读像素，只读游戏状态与日志（UI 交互逻辑档）：
#   - 面板显隐读 `/worldbox godpanel` 的日志读数（来源=AUI / 无）与 god-hitbox 命中框日志；
#   - 「点下去真放出灾」读产品自己打的 `[worldbox] god panel disaster.fire → ok=true …`
#     那一行（GodActionService 每条动作都打一行，消息里带「点着 N 格」）。
#
# 为什么要专用服务端 + 第二台客户端（而不是用 reusable workflow 起的那台单人客户端）：
#   单机单人机的房主**永远**有 op（`IntegratedServer` 的 owner 判定），而且集成服上
#   `/op` / `/deop` 根本没注册（云端实测回「Unknown or incomplete command」）——
#   于是「没权限」这个状态在单人客户端上**造不出来**。专用服务端（runServerMp）上
#   `/op Alex` 是注册好的，控制台（权限 4）能把它摘掉，A 端（单人 Dev）只当路人留在标题屏。
#
# 谁在哪：
#   服务端 = runServerMp，控制台 HTTP 25601，目录 run-server/
#   客户端 = runClient2，用户名 Alex，HTTP 25600，目录 run-client2/（quickPlay 直连）
#   A 端   = reusable workflow 起的那台（Dev，25599），不用
#
# 坐标：/api/input/tap 吃 GUI 缩放坐标（脚手架 CursorControl 那套才是物理像素），
#       god-hitbox 日志的 cx=/cy= 就是 GUI 坐标，中心直接喂 tap。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=../../lib.sh
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"

REPO="$(cd "$HERE/../../../.." && pwd)"
cd "$REPO"

SEED="${VB_WORLD_SEED:-20261206}"
A_PORT="${VB_PORT:-25599}"
B_PORT=25600
SRV_PORT=25601
OUT="${VB_SHOT_DIR:-docs/debug_shots/god-panel}"
ROOT="${VB_OUT_DIR:-build}"
RESULT="$ROOT/god-panel-readings.txt"
LOGDIR="$ROOT/god-panel-logs"
SRV_LOG="$LOGDIR/server.log"
B_LOG="$LOGDIR/client-b.log"
SERVER_LEVEL_LOG="$REPO/run-server/logs/latest.log"
STATS_PY="$HERE/../../png_stats.py"
CROP_PY="$HERE/../../crop_png.py"
GRADLE_EXTRA=(--console=plain --no-daemon -Dorg.gradle.jvmargs=-Xmx1024m)
mkdir -p "$OUT" "$ROOT" "$LOGDIR"
: >"$RESULT"

note() { echo "$*" | tee -a "$RESULT" >/dev/null; }

# ───────────────────────────── HTTP
h_get() { curl -sS --max-time "$VB_HTTP_TIMEOUT" "http://127.0.0.1:$1$2"; }
h_post() { curl -sS --max-time "$VB_HTTP_TIMEOUT" -H 'Content-Type: application/json' -X POST --data "$3" "http://127.0.0.1:$1$2"; }
# 客户端侧只读探针（/worldbox godpanel 是客户端命令，只能从客户端命令表走）
cli() { local r; r=$(h_post "$B_PORT" /api/clientcommand "{\"command\":\"$(vb_json_str "$1")\"}"); note "> [B] $1 => $r"; }
# 指令一律走专用服务端控制台（权限 4）
srv() { local r; r=$(h_post "$SRV_PORT" /api/call "{\"name\":\"mc.runCommand\",\"args\":{\"command\":\"$(vb_json_str "$1")\"}}"); note "> [S] $1 => $r"; }

# ───────────────────────────── 日志
# 客户端 B 的 stdout 落在 B_LOG；AUI / 面板这些**客户端侧**日志在这里。
client_log() {
  if iconv -f UTF-8 -t UTF-8 "$B_LOG" >/dev/null 2>&1; then cat "$B_LOG"
  else iconv -f GBK -t UTF-8 "$B_LOG" 2>/dev/null || cat "$B_LOG"; fi
}
# 服务端日志：GodActionService / DisasterService 这些**服务端侧**日志，还有城市坐标行。
# （单人服上服务端与客户端日志是同一个文件，专用服上分开，所以这里显式分开读。）
server_log() {
  if iconv -f UTF-8 -t UTF-8 "$SERVER_LEVEL_LOG" >/dev/null 2>&1; then cat "$SERVER_LEVEL_LOG"
  else iconv -f GBK -t UTF-8 "$SERVER_LEVEL_LOG" 2>/dev/null || cat "$SERVER_LEVEL_LOG"; fi
}
# 两边合并：判据里一半读客户端（面板），一半读服务端（动作与放灾），不要漏一边
any_log() { server_log; echo; client_log; }
# 读某一份日志，按需定 GBK/UTF-8
log_of() { # file
  if iconv -f UTF-8 -t UTF-8 "$1" >/dev/null 2>&1; then cat "$1"
  else iconv -f GBK -t UTF-8 "$1" 2>/dev/null || cat "$1"; fi
}
wait_log() { # pattern timeout秒 [file]
  local src="${3:-$B_LOG}" i=0 limit=$(( ${2:-60} * 2 ))
  while [ "$i" -lt "$limit" ]; do
    log_of "$src" | grep -aq "$1" && return 0
    sleep 0.5; i=$((i + 1))
  done
  return 1
}
# 等「两边任一份日志」出现某行（专用服上客户端与服务端日志分开放）
wait_any() { # pattern timeout秒
  local i=0 limit=$(( ${2:-60} * 2 ))
  while [ "$i" -lt "$limit" ]; do
    any_log | grep -aq "$1" && return 0
    sleep 0.5; i=$((i + 1))
  done
  return 1
}

# ───────────────────────────── 面板读数与命中框
god_info() {
  cli '/worldbox godpanel' >/dev/null
  sleep 0.8
  client_log | grep -a "上帝面板 来源=" | tail -1 | sed 's/^.*\[worldbox\] //'
}
god_hitbox() { # id -> "cx cy"
  local line cx cy
  line=$(client_log | grep -a "god-hitbox $1 " | tail -1)
  [ -z "$line" ] && return 1
  cx=$(echo "$line" | grep -oE 'cx=[0-9.-]+' | cut -d= -f2)
  cy=$(echo "$line" | grep -oE 'cy=[0-9.-]+' | cut -d= -f2)
  [ -z "$cx" ] && return 1
  [ -z "$cy" ] && return 1
  awk -v x="$cx" -v y="$cy" 'BEGIN { printf "%d %d\n", int(x + 0.5), int(y + 0.5) }'
}
tap_at() { # x y label
  local resp
  if [ -z "${1:-}" ] || [ -z "${2:-}" ]; then
    note "  【失败】tap $3 没有坐标（god-hitbox 日志里找不到）"; return 1
  fi
  resp=$(h_post "$B_PORT" /api/input/tap "{\"x\":$1,\"y\":$2}")
  note "  [B] tap $3 @($1,$2) 返回=$resp"
}
tap_elem() { # id label
  local cx cy
  if ! read -r cx cy <<<"$(god_hitbox "$1")"; then
    note "  【失败】日志里读不到 $1 的命中框（$2）"; return 1
  fi
  tap_at "$cx" "$cy" "$2"
}
gui_scale() {
  h_get "$B_PORT" /api/screen/state 2>/dev/null | grep -oE '"scale":[0-9.]+' | head -1 | cut -d: -f2
}
# 裁切放大一块：GUI 矩形 → 设备像素 → 特写 PNG（纯标准库，不引 PIL）
crop_closeup() { # tag png gui_x gui_y gui_w gui_h
  local tag="$1" png="$2" scale="${3:-2}"
  local x="$4" y="$5" w="$6" h="$7"
  if [ ! -f "$png" ]; then
    note "  【失败】$tag 原图缺（$png）"; return 1
  fi
  [ -f "$CROP_PY" ] || { note "  【跳过】$tag 特写：找不到裁切脚本 $CROP_PY"; return 0; }
  local out="$OUT/closeup-$tag.png"
  local dx dy dw dh
  read -r dx dy dw dh <<<"$(awk -v x="$x" -v y="$y" -v w="$w" -v h="$h" -v s="$scale" \
    'BEGIN { printf "%d %d %d %d", x*s, y*s, w*s, h*s }')"
  note "  $tag 特写：GUI ($x,$y,$w,$h) × guiScale=$scale → 设备 ($dx,$dy,$dw,$dh) ×3"
  if python3 "$CROP_PY" --in "$png" --out "$out" --rect "$dx,$dy,$dw,$dh" --scale 3 >>"$RESULT" 2>&1; then
    note "  $tag 特写 -> $out"
  else
    note "  【失败】$tag 特写裁切失败"
  fi
}
shot() { # 名字
  local png="$OUT/$1.png" nb=NA
  if curl -sS --max-time 120 -o "$png" "http://127.0.0.1:$B_PORT/api/screen/shot" && [ -s "$png" ]; then
    nb=$(python3 "$STATS_PY" "$png" 2>/dev/null | sed -n 's/.*nonblack=\([0-9.]*\).*/\1/p')
    note "  拍图 $1 → $png ($(wc -c <"$png")B, nonblack=${nb:-NA})"
  else
    note "  【失败】拍图 $1（B 端接口没应答）"
  fi
}

# ───────────────────────────── 起进程 / 收尾
BEFORE="$REPO/build/java-before.txt"
kill_new_java() {
  for pid in $(pgrep -x java || true); do
    grep -qx "$pid" "$BEFORE" 2>/dev/null && continue
    kill -KILL "$pid" 2>/dev/null || true
  done
}
cleanup() {
  kill_new_java
  echo "[god-panel] 收尾：本场景起的 JVM 已清"
}
trap cleanup EXIT

# ───────────────────────────── 主流程
echo "== 起专用服务端（runServerMp） =="
: >"$SRV_LOG"
nohup ./gradlew runServerMp "${GRADLE_EXTRA[@]}" --project-cache-dir=build/.gpc-server >>"$SRV_LOG" 2>&1 &
SRV_GRADLE=$!
note "  服务端 gradle 包装 pid=$SRV_GRADLE"
for i in $(seq 1 90); do h_get "$SRV_PORT" /api/health | grep -q '"world":true' && break; sleep 2; done
note "  服务端 /api/health：$(h_get "$SRV_PORT" /api/health | head -c 200)"

echo "== 起客户端 B（runClient2，quickPlay 直连） =="
: >"$B_LOG"
nohup ./gradlew runClient2 "${GRADLE_EXTRA[@]}" --project-cache-dir=build/.gpc-client2 >>"$B_LOG" 2>&1 &
B_GRADLE=$!
note "  客户端 B gradle 包装 pid=$B_GRADLE"
for i in $(seq 1 120); do h_get "$B_PORT" /api/health | grep -q '"client":true' && break; sleep 2; done
note "  B 端 /api/health：$(h_get "$B_PORT" /api/health | head -c 200)"
if ! wait_log 'joined the game' 240 "$SERVER_LEVEL_LOG"; then
  note "  【警告】240 秒内没等到「Alex joined the game」，后面的画面/坐标可能不对"
fi
note "  B 端 Setting user：$(client_log | grep -a 'Setting user:' | tail -1)"

echo "== 进沙盘、造城、冻时间 =="
srv '/gamerule fallDamage false'
srv '/execute as @a at @s run worldbox enter'
sleep 12   # 相机过渡，不能省
srv "/worldbox setup three $SEED"
sleep 3
srv '/worldbox setup go'
sleep 8
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'

# 找一座城的位置：专门服的服务端日志里会有 `sim city: #N … @x,z`
echo "== 找一座城的位置 =="
srv '/worldbox sim city list' >/dev/null
sleep 2
CITY_LINE=$(server_log | grep -a "sim city: #" | tail -1)
note "  城行：$CITY_LINE"
CITY_X=$(echo "$CITY_LINE" | grep -oE '@[0-9-]+,[0-9-]+' | head -1 | tr -d '@' | cut -d, -f1)
CITY_Z=$(echo "$CITY_LINE" | grep -oE '@[0-9-]+,[0-9-]+' | head -1 | tr -d '@' | cut -d, -f2)
if [ -z "${CITY_X:-}" ] || [ -z "${CITY_Z:-}" ]; then
  note "  【失败】没读到城坐标，后面放火的落点不可控（先看上面的「城行」）"
else
  # A/B 对照的机位：站到城上方 130、俯角 55°、偏航 20° —— 画面里有地形 / 树 / 城 / 水，
  # 不是「垂直看一片草地」那种一片平色（实测垂直俯视时 unique 只有 494，被有效帧判据拦下）。
  srv "/execute as @a at @s run tp @s $CITY_X 130 $CITY_Z 20 55"
  sleep 3
  note "  B 端站到 ($CITY_X,130,$CITY_Z) 俯角 55°、偏航 20°（A/B 对照机位）"
fi

echo "== 断言 A：有权限时面板常驻显示（分类 + 能力按钮都在） =="
srv '/worldbox game rule godToolsEnabled false'
sleep 1
srv '/op Alex'
sleep 1
for i in $(seq 1 20); do
  client_log | grep -aq "god-hitbox cat-" && break
  sleep 1
done
GOD_A=$(god_info)
note "  A 段面板读数：$GOD_A"
CATN=$(client_log | grep -aoE 'god-hitbox cat-[a-z]+ ' | sort -u | wc -l | tr -d ' ')
CELLN=$(client_log | grep -ac 'god-hitbox god-cell-')
note "  A 段命中框：不同分类 tab $CATN 个、能力按钮 $CELLN 条"
if printf '%s' "$GOD_A" | grep -q "来源=AUI"; then
  note "PASS A 有权限时面板在场（来源=AUI）"
else
  note "FAIL A 有权限时面板不在场（读数为 $GOD_A）"
fi
if [ "$CATN" -ge 4 ] 2>/dev/null; then
  note "PASS A 四个分类 tab 都有命中框（$CATN ≥ 4）"
else
  note "FAIL A 分类 tab 命中框不足（实得 $CATN，期望 ≥ 4）"
fi
if [ "$CELLN" -ge 1 ] 2>/dev/null; then
  note "PASS A 当前分类的能力按钮有命中框（$CELLN ≥ 1）"
else
  note "FAIL A 能力按钮命中框不足（实得 $CELLN，期望 ≥ 1）"
fi
shot "god-panel-allowed"
A_RECT=$(client_log | grep -a "上帝面板 来源=AUI" | tail -1 | grep -oE '根rect=\([0-9.]+,[0-9.]+,[0-9.]+,[0-9.]+\)' | head -1 | tr -dc '0-9.,')
note "  A 段根矩形：$A_RECT"
if [ -n "$A_RECT" ]; then
  read -r RX RY RW RH <<<"$(echo "$A_RECT" | tr ',' ' ')"
  crop_closeup god-panel-allowed "$OUT/god-panel-allowed.png" "$(gui_scale)" "$RX" "$RY" "$RW" "$RH"
fi

echo "== 断言 B：没权限时整块不显示（同一机位对照） =="
A_MARK=$(client_log | wc -l)
srv '/deop Alex'
sleep 1
GOD_B=$(god_info)
note "  B 段面板读数：$GOD_B"
if printf '%s' "$GOD_B" | grep -q "来源=无"; then
  note "PASS B 没权限时面板读数是「来源=无」（文档被拆掉，不是画一块空的）"
else
  note "FAIL B 没权限时面板还在（读数为 $GOD_B）"
fi
NEWBOX=$(client_log | tail -n +"$A_MARK" | grep -ac 'god-hitbox ')
note "  B 段新打出的命中框条数 = $NEWBOX（应为 0）"
DETACH=$(client_log | tail -n +"$A_MARK" | grep -ac '上帝面板已拆下')
note "  B 段「已拆下」日志条数 = $DETACH"
shot "god-panel-denied"

echo "== 断言 C：从面板点一下真的放出了灾 =="
# 放火要点在有料的地方：先站到城正上方垂直下看，pick 一定落在这座城上（城是干的实心方块）
srv "/execute as @a at @s run tp @s $CITY_X 120 $CITY_Z 0 90"
sleep 2
srv '/op Alex'
sleep 1
GOD_C=$(god_info)
note "  C 段面板读数：$GOD_C"
tap_elem "cat-disaster" "灾害 tab"
sleep 1
note "  C 段灾害分类下的能力命中框：$(client_log | grep -a 'god-hitbox god-cell-disaster-fire ' | tail -1)"
tap_elem "god-cell-disaster-fire" "放火按钮"
wait_any 'god panel disaster.fire' 60 || note "  【提示】60 秒内没等到面板放火的回执行（下面直接读回执，读到就算）"
FIRE_LINE=$(any_log | grep -a 'god panel disaster.fire' | tail -1 | sed 's/^.*\[worldbox\] //')
note "  面板放火回执：$FIRE_LINE"
note "  服务端放火日志：$(server_log | grep -a 'disaster fire:' | tail -1 | sed 's/^.*\[worldbox\] //')"
FIRE_N=$(echo "$FIRE_LINE" | grep -oE '点着 [0-9]+ 格' | grep -oE '[0-9]+' | head -1)
if printf '%s' "$FIRE_LINE" | grep -q 'ok=true'; then
  note "PASS C 面板点一下回执 ok=true（消息：$FIRE_LINE）"
else
  note "FAIL C 面板点一下没放出火（回执：$FIRE_LINE）"
fi
if [ "${FIRE_N:-0}" -gt 0 ] 2>/dev/null; then
  note "PASS C 这次真的点着了 $FIRE_N 格（> 0）"
else
  note "FAIL C 点着的格数不是正数（实得 ${FIRE_N:-空}）"
fi
shot "god-panel-fire"

echo "== 读数汇总 =="
cat "$RESULT"
exit 0