#!/usr/bin/env bash
# 云端界面截图：一次跑完设置页与聊天面板两组，图落 $VB_SHOT_DIR（默认 docs/debug_shots/ui-cloud/）。
#
# 顺序不能换（InjectionHooks 只有一个槽位：GameSetupScreen 一挂桥就抢走 yumoai 的点击桥，
# 聊天面板按钮此后点不动，只能重启客户端恢复；不许为此改产品代码）：
#   第一段（guiScale=auto，云端 854×480 下是 2）：进沙盘 → 桩模型 → V 开聊天 → 04
#                                              → Esc → J 开设置页 → 01
#   重启游戏进程（保留 Xvfb），run/options.txt 改 guiScale:1：
#        重进世界 → J 开设置页 → 02 → tap「开始对局」→ 03
#
# 每张图的判据都在 ui-gate.sh 里读游戏状态与请求日志，本脚本只负责拍与留读数。
#
# 纪律：tap 点不动先查坐标系（/api/input/tap 吃 GUI 缩放坐标），再点一次；两次都不行
#   就是产品 bug，照实记录、不改断言凑绿。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=../../lib.sh
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-ui-cloud}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/ui-cloud}"
RUN_DIR="${VB_RUN_DIR:-run}"
RESULT="${VB_OUT_DIR:-build}/ui-shots-readings.txt"
# 第一段与第二段是两个客户端进程、日志各写一份：重启前把第一段日志留个底，门禁两段都读
SESSION1_LOG="${VB_OUT_DIR:-build}/ui-shots-session1.log"
mkdir -p "$OUT" "${VB_OUT_DIR:-build}"
: >"$RESULT"

note() { echo "$*" | tee -a "$RESULT"; }
cli() { local r; r=$(vb_cmd "$1"); note "> $1 => $r"; }
srv() { local r; r=$(vb_server_cmd "$1"); note "> $1 => $r"; }

log_text() {
  if iconv -f UTF-8 -t UTF-8 "$VB_RUN_LOG" >/dev/null 2>&1; then cat "$VB_RUN_LOG"
  else iconv -f GBK -t UTF-8 "$VB_RUN_LOG" 2>/dev/null || cat "$VB_RUN_LOG"; fi
}
# 等日志里出现某行（默认 60 秒）；日志是追加重读到尾，够用
wait_log() { # pattern timeout
  local i=0 limit=$(( ${2:-60} * 2 ))
  while [ "$i" -lt "$limit" ]; do
    log_text | grep -aq "$1" && return 0
    sleep 0.5; i=$((i + 1))
  done
  return 1
}
shot() { vb_shot "$1" >/dev/null && note "  图 $1 ($(wc -c <"$1" 2>/dev/null || echo 0) 字节)"; }
state_json() { vb_get /api/screen/state; }
# 从 JSON 取一个扁平键（world.name / screen.scale / ...）；只认字符串与数字，够用
jget() { # json path
  python3 - "$1" "$2" <<'PY' 2>/dev/null || true
import json, sys
try:
    node = json.loads(sys.argv[1])
except Exception:
    sys.exit(0)
for part in sys.argv[2].split("."):
    if not isinstance(node, dict):
        sys.exit(0)
    node = node.get(part)
print("" if node is None else node)
PY
}

# 设置页按钮中心点：只认产品自己打的 hitbox 日志（GUI 坐标，可直接喂 tap）
# 脚手架 /api/input/tap 的 x/y 只收整数（小数会被拒：param y must be int, got number），
# 而命中框日志是一位小数（cx=128.0 / cy=46.5），这里四舍五入成整数再交出去。
hitbox() { # id -> "cx cy"（整数）
  local line cx cy
  line=$(log_text | grep -a "setup-hitbox $1 " | tail -1)
  [ -z "$line" ] && return 1
  cx=$(echo "$line" | grep -oE 'cx=[0-9.-]+' | cut -d= -f2)
  cy=$(echo "$line" | grep -oE 'cy=[0-9.-]+' | cut -d= -f2)
  [ -z "$cx" ] && return 1
  [ -z "$cy" ] && return 1
  awk -v x="$cx" -v y="$cy" 'BEGIN { printf "%d %d\n", int(x + 0.5), int(y + 0.5) }'
}
tap_at() { # x y label
  local resp
  resp=$(vb_post /api/input/tap "{\"x\":$1,\"y\":$2}")
  echo "  tap $3 @($1,$2) 返回=$resp" | tee -a "$RESULT"
}
key() { local r; r=$(vb_post /api/input/key "{\"key\":\"$1\"}"); note "  key $1 返回=$r"; }

# 服务端指令的文本输出脚手架不返回（只有 ok + count），真正的内容在产品日志里。
# 这一行是门禁读「阶段 chip 到底变没变」的唯一证据，必须原样落进读数文件。
phase_note() {
  local line
  line=$(log_text | grep -a '\[worldbox\] game status：' | tail -1 | sed 's/.*game status：//')
  note "  服务端阶段：${line:-（日志里没找到 game status）}"
}

# 只杀游戏进程，**不碰 Xvfb**（client.sh stop 会连 Xvfb 一起杀，第二段还要用），
# 也不碰 gradle daemon（杀掉第二段就得重新起守护进程，白等一分钟）。
is_daemon() { case "$(tr '\0' ' ' <"/proc/$1/cmdline" 2>/dev/null)" in *GradleDaemon*) return 0;; *) return 1;; esac; }
kill_outside_baseline() { # TERM|KILL
  local pid
  for pid in $(pgrep -x java || true); do
    grep -qx "$pid" build/java-before.txt 2>/dev/null && continue
    is_daemon "$pid" && continue
    [ "$1" = KILL ] && kill -KILL "$pid" 2>/dev/null || kill -TERM "$pid" 2>/dev/null || true
  done
}
stop_game() {
  if [ -f build/visual-client.pid ]; then kill -TERM "$(cat build/visual-client.pid)" 2>/dev/null || true; fi
  kill_outside_baseline TERM
  for _ in $(seq 1 40); do
    local alive=0 pid
    for pid in $(pgrep -x java || true); do
      grep -qx "$pid" build/java-before.txt 2>/dev/null && continue
      is_daemon "$pid" && continue
      alive=$((alive + 1))
    done
    [ "$alive" -eq 0 ] && break
    sleep 1
  done
  kill_outside_baseline KILL
  sleep 3
}

enter_sandbox() {
  local resp
  resp=$(VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
    "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}")
  CREATED_WORLD=$(jget "$resp" world)
  note "  建世界返回 world=$CREATED_WORLD"
  sleep 12
  srv '/gamerule fallDamage false'
  srv '/execute as @a at @s run worldbox enter'
  sleep 10   # 相机过渡，不能省
  srv '/worldbox setup start'
  sleep 2
  srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
  srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
  srv '/execute in worldbox:sandbox run time set 6000'
  srv '/execute in worldbox:sandbox run weather clear'
}

reenter_sandbox() {
  local world_name="$1"
  VB_HTTP_TIMEOUT=300 vb_post /api/game/enter "{\"world\":\"$world_name\"}" >/dev/null
  sleep 15
  srv '/execute as @a at @s run worldbox enter'
  sleep 10
  srv '/worldbox setup start'
  sleep 2
  srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
  srv '/execute in worldbox:sandbox run time set 6000'
}

# ------------------------------------------------------------------ 第一段
note "== 第一段：聊天面板 + 设置页（guiScale 自动） =="
bash "$HERE/prep-stub.sh" | tee -a "$RESULT"
enter_sandbox
note "  当前世界=${CREATED_WORLD:-未知}"

# 桩模型：/yumoai on 拉起 <run>/yumoai-ai/bin/llama-server.exe（prep-stub.sh 放的同名 shell 脚本）
cli '/yumoai on'
if wait_log '引擎就绪' 120; then note "  引擎就绪"; else note "  【警告】120 秒内没等到「引擎就绪」"; fi
cli '/yumoai status'

# 04 聊天面板：V 开聊天，等两个按钮注入完
key V
wait_log '聊天面板已注入' 60 || note "  【警告】没等到「聊天面板已注入」"
sleep 2
note "  screen=$(state_json)"
shot "$OUT/04-chat-buttons.png"
key ESC
sleep 2

# 01 设置页（当前缩放档）
key J
wait_log 'setup-hitbox ui-start' 60 || note "  【警告】没等到 setup-hitbox 日志"
sleep 2
note "  01 视图 $(state_json)"
shot "$OUT/01-setup-scale2.png"
key ESC
sleep 2

# ------------------------------------------------------------------ 第二段：缩放 1
note "== 第二段：guiScale:1 =="
stop_game
# 先停进程再改配置：MC 退出时会把内存里的 options 写回 options.txt，先改会被盖掉
OPTS="$RUN_DIR/options.txt"
if [ -f "$OPTS" ]; then
  sed -i 's/^guiScale:.*/guiScale:1/' "$OPTS"
  note "  options.txt: $(grep -a '^guiScale:' "$OPTS")"
else
  note "  【警告】找不到 $OPTS，缩放档可能不变"
fi
# client.sh start 会把 VB_RUN_LOG 截断重写；第一段（04/01 两张图）的证据先留底
if [ -f "$VB_RUN_LOG" ]; then cp "$VB_RUN_LOG" "$SESSION1_LOG"; note "  第一段日志留底 $SESSION1_LOG"; fi
bash "${VB_LIB_DIR:-$HERE/../../}/client.sh" start | tee -a "$RESULT" || note "  【失败】客户端没起来"
sleep 5
note "  重启后 $(state_json)"
reenter_sandbox "${CREATED_WORLD:-$WORLD}"
key J
wait_log 'setup-hitbox ui-start' 60 || note "  【警告】第二段没等到 setup-hitbox"
sleep 2
note "  02 视图 $(state_json)"
shot "$OUT/02-setup-scale1.png"

# 03 点「开始对局」：坐标从 hitbox 日志的 cx/cy 取，不写死
read -r SX SY <<<"$(hitbox ui-start || echo "")"
if [ -z "${SX:-}" ]; then
  note "  【失败】读不到 ui-start 的中心点"
else
  tap_at "$SX" "$SY" '开始对局'
  sleep 3
  srv '/worldbox game status'
  sleep 1
  phase_note
  note "  03 视图 $(state_json)"
  shot "$OUT/03-clicked-start.png"
fi

note "== 读数汇总 =="
cat "$RESULT"
exit 0
