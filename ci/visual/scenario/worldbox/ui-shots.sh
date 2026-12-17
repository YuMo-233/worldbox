#!/usr/bin/env bash
# 云端界面截图：一次跑完设置页与聊天面板两组，图落 $VB_SHOT_DIR（默认 docs/debug_shots/ui-cloud/）。
#
# 顺序不能换（InjectionHooks 只有一个槽位：GameSetupScreen 一挂桥就抢走 yumoai 的点击桥，
# 聊天面板按钮此后点不动，只能重启客户端恢复；不许为此改产品代码）：
#   第一段（guiScale=auto，云端 854×480 下是 2）：进沙盘 → 桩模型 → V 开聊天 → 04
#                                              → Esc → J 开设置页 → 01
#   重启游戏进程（保留 Xvfb），run/options.txt 改 guiScale:1：
#        重进世界 → J 开设置页 → 02 → tap「开始对局」→ 03
#        → 命令口落子开局 → 12（状态条）→ 命令口结束 → J 展开高级 → 13（下一局入口）
#
# 每张图的判据都在 ui-gate.sh 里读游戏状态与请求日志，本脚本只负责拍与留读数。
#
# 纪律：tap 点不动先查坐标系（/api/input/tap 吃 GUI 缩放坐标），再点一次；两次都不行
#   就是产品 bug，照实记录、不改断言凑绿。
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=../../lib.sh
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-ui-cloud}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/ui-cloud}"
RUN_DIR="${VB_RUN_DIR:-run}"
RESULT="${VB_OUT_DIR:-build}/ui-shots-readings.txt"
# AUI 调试客户端：面板框读数走它（DOM.getBoxModel，不靠像素猜）
AUI_PY="$HERE/../../aui_dom.py"
# 第一段与第二段是两个客户端进程、日志各写一份：重启前把第一段日志留个底，门禁两段都读
SESSION1_LOG="${VB_OUT_DIR:-build}/ui-shots-session1.log"
mkdir -p "$OUT" "${VB_OUT_DIR:-build}"
: >"$RESULT"

# 开 yumoai 的 uirects 探针：聊天输入框 / 发送按钮的坐标只能从探针日志拿（产品没打固定日志）。
# 探针按游戏工作目录读 run/yumoai-debug-uirects.on，每 40 tick 打一份，两个客户端进程都能读到。
touch "$RUN_DIR/yumoai-debug-uirects.on"

note() { echo "$*" | tee -a "$RESULT"; }
cli() { local r; r=$(vb_cmd "$1"); note "> $1 => $r"; }
srv() { local r; r=$(vb_server_cmd "$1"); note "> $1 => $r"; }

# 聊天面板开没开只能问 AUI 的 DOM：#ya-send 是 chat-screen.html 独有的元素。
wait_aui_ready() { # 超时秒
  local timeout="${1:-45}" i
  for ((i = 0; i < timeout; i++)); do
    python3 "$AUI_PY" ready >/dev/null 2>&1 && return 0
    sleep 1
  done
  return 1
}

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
  if [ -z "${1:-}" ] || [ -z "${2:-}" ]; then
    echo "  【失败】tap $3 没有坐标（命中框日志里找不到）" | tee -a "$RESULT"
    return 1
  fi
  resp=$(vb_post /api/input/tap "{\"x\":$1,\"y\":$2}")
  echo "  tap $3 @($1,$2) 返回=$resp" | tee -a "$RESULT"
}
key() { local r; r=$(vb_post /api/input/key "{\"key\":\"$1\"}"); note "  key $1 返回=$r"; }
# 把界面关干净，停在世界画面（屏幕类读到 null）。对局进行中按 ESC，关闭一个面板后会停在
# 暂停界面（PauseScreen），再按一次才回到世界画面——多按几次把两种都收掉。
close_screens() {
  local i name
  for i in 1 2 3; do
    # /api/screen/state 的外层是 {"ok":true,"result":{...}}，名字在 result.name。
    # 原来写 screen.name 永远取到空串，close_screens 会直接 return，一个 ESC 都不按。
    name=$(jget "$(state_json)" result.name)
    [ -z "$name" ] && return 0
    note "  关界面：现在=$name，按 ESC"
    key ESC
    sleep 2
  done
  note "  【警告】界面没关干净，现在=$(jget "$(state_json)" result.name)"
}
# 等桩模型第 n 次文本回复落地（日志 reply=text 的行数）。yumoai 没有「回复完成」日志，
# 只能从请求次数反推：发一句带工具调用的消息会发两次请求（一次 tool_use、一次带 tool_result
# 的最终文字），所以「文本回复数到 2」= 自检 1 + 这句的最终回复 1 = 这句轮完了，才敢发下一句，
# 否则 sendFromInput 会回「上一句还没答完」直接把第二句吞掉。
wait_stub_text() { # 期望次数 超时秒
  local want=${1:-1} limit=$(( ${2:-30} * 2 )) n
  local log="${VB_OUT_DIR:-build}/stub-requests.log"
  while [ "$limit" -gt 0 ]; do
    [ -f "$log" ] && n=$(grep -ac 'reply=text' "$log") || n=0
    [ "$n" -ge "$want" ] && return 0
    sleep 0.5; limit=$((limit - 1))
  done
  note "  【警告】桩模型文本回复只等到 $(grep -ac 'reply=text' "${VB_OUT_DIR:-build}/stub-requests.log" 2>/dev/null || echo 0) 条，想要 $want"
  return 1
}

# 元素中心点（GUI 坐标，整数）。优先读产品日志里的 cx/cy：
#   [worldbox] setup-hitbox / diplo-hitbox / chat-button 都带 cx= cy=
# 读不到再从 [yumoai-ai] uirects rect 行的 x/y/w/h 自己算中心（探针只给边界）。
element_center() { # 日志行过滤模式
  local line cx cy x y w h
  line=$(log_text | grep -a "$1" | tail -1)
  [ -z "$line" ] && return 1
  cx=$(echo "$line" | grep -oE 'cx=[0-9.-]+' | cut -d= -f2)
  cy=$(echo "$line" | grep -oE 'cy=[0-9.-]+' | cut -d= -f2)
  if [ -n "$cx" ] && [ -n "$cy" ]; then
    awk -v x="$cx" -v y="$cy" 'BEGIN { printf "%d %d\n", int(x + 0.5), int(y + 0.5) }'
    return 0
  fi
  x=$(echo "$line" | grep -oE ' x=[0-9.-]+' | head -1 | cut -d= -f2)
  y=$(echo "$line" | grep -oE ' y=[0-9.-]+' | head -1 | cut -d= -f2)
  w=$(echo "$line" | grep -oE ' w=[0-9.-]+' | head -1 | cut -d= -f2)
  h=$(echo "$line" | grep -oE ' h=[0-9.-]+' | head -1 | cut -d= -f2)
  if [ -n "$x" ] && [ -n "$y" ] && [ -n "$w" ] && [ -n "$h" ]; then
    awk -v x="$x" -v y="$y" -v w="$w" -v h="$h" \
      'BEGIN { printf "%d %d\n", int(x + w / 2 + 0.5), int(y + h / 2 + 0.5) }'
    return 0
  fi
  return 1
}
tap_elem() { # 日志行过滤模式 说明
  local cx cy
  if ! read -r cx cy <<<"$(element_center "$1")"; then
    note "  【失败】日志里读不到 $1 的中心点（$2）"; return 1
  fi
  tap_at "$cx" "$cy" "$2"
}
# 聊天面板：先点输入框拿焦点，再写文字、点发送；坐标全从 uirects 探针日志拿，不写死
focus_chat() { tap_elem 'sel=#ya-input' '输入框'; }
send_chat() { tap_elem 'sel=#ya-send' '发送'; }
type_chat() { # 文字
  # 参数名是 text 不是 value：InputInjector.textInternal 的 Param 名字就叫 text，
  # 传 value 会被 HTTP 层直接打回 missing required param: text（第一次跑就是这么空发的）。
  note "  输入「$1」返回=$(vb_post /api/input/text "$(printf '{"text":"%s"}' "$1")")"
}
# 外交面板的行是按 id 前缀找的：diplo-hitbox target-line-0 / ui-send
diplo_center() { tap_elem "diplo-hitbox $1" "$2"; }

# 面板布局框：连 ApricityUI 的外部调试协议读 DOM.getBoxModel（item 177：判「面板有没有被
# 视口切掉」只能看 DOM 框，不能靠像素猜）。读数单位 = GUI 逻辑 px，和「NN 视图」那行的
# width/height 同一坐标系（mode=gui 的文档 viewportScale 恒为 1，见 ci/visual/aui_dom.py 头注释）。
# 抓不到就写一行「没抓到」——门禁那边算 FAIL，不许静默跳过。
panel_box() { # <视图号> <选择器>  面板边框框（GUI 坐标），判据拿它判有没有出视口
  local view="$1" selector="$2" out rc
  # 云端判据脚本跑在客户端被杀之后，DOM 已经读不到了 —— 所以读数必须在场景里当场抓。
  out=$(python3 "$AUI_PY" borderbox "$selector" 2>&1); rc=$?
  out=$(printf '%s' "$out" | tr '\n' ' ')
  case "$rc:$out" in
    0:*) note "  $view 面板框 $out" ;;
    *) note "  $view 面板框 没抓到（$selector，退出码 $rc）：$out" ;;
  esac
}

# 任意元素的框（同一套 DOM.getBoxModel 协议）。标签带选择器，因为一个视图会抓好几个元素，
# 共用「面板框」那一行会被后写的覆盖掉。tag = 视图号 + 后缀（10 / 10t / 01b / 01r …）。
dom_box() { # <tag> <选择器>
  local tag="$1" selector="$2" out rc
  out=$(python3 "$AUI_PY" borderbox "$selector" 2>&1); rc=$?
  out=$(printf '%s' "$out" | tr '\n' ' ')
  case "$rc:$out" in
    0:*) note "  $tag 框 $selector $out" ;;
    *) note "  $tag 框 $selector 没抓到（退出码 $rc）：$out" ;;
  esac
}

# 点 DOM 元素（进程内造 MouseEvent，不用坐标）。设置页一挂就接管 yumoai 的点击桥，
# 按坐标 tap 在这儿不保险；DOM.click 只要元素可见且中心没被盖住就点得动。
dom_click() { # <说明> <选择器>
  local out rc
  out=$(python3 "$AUI_PY" click "$2" 2>&1); rc=$?
  note "  $1（退出码 $rc）：$(printf '%s' "$out" | tr '\n' ' ')"
  return "$rc"
}

# 元素文字（DOM.getText）。状态条上的天数 / 阶段 / 速度都是纯文本，判据解析这一行，
# 不去像素里认字。行格式 `<tag> 文本 <选择器> <text>`，读不到也写一行，门禁那边算 FAIL。
dom_text() { # <tag> <选择器>
  local tag="$1" selector="$2" out rc
  out=$(python3 "$AUI_PY" text "$selector" 2>&1); rc=$?
  out=$(printf '%s' "$out" | tr '\n' ' ')
  case "$rc:$out" in
    0:*) note "  $tag 文本 $selector $out" ;;
    *) note "  $tag 文本 $selector 没读到（退出码 $rc）：$out" ;;
  esac
}

# 服务端指令的文本输出脚手架不返回（只有 ok + count），真正的内容在产品日志里。
# 这一行是门禁读「阶段 chip 到底变没变」的唯一证据，必须原样落进读数文件。
# 带上视图号（03 / 12 / 13）：一篇读数里好几处都读阶段，门禁只认自己那一行，不许取 tail。
phase_note() { # [视图号]
  local tag="${1:-}" line
  line=$(log_text | grep -a '\[worldbox\] game status：' | tail -1 | sed 's/.*game status：//')
  note "  ${tag:+$tag }服务端阶段：${line:-（日志里没找到 game status）}"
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

reenter_sandbox() { # 世界名 [nostart]
  local world_name="$1"
  VB_HTTP_TIMEOUT=300 vb_post /api/game/enter "{\"world\":\"$world_name\"}" >/dev/null
  sleep 15
  srv '/execute as @a at @s run worldbox enter'
  sleep 10
  # nostart：留给 02/03 那一段——要拍到「等待开局 → 选点中」的真跳变，
  # 先在 IDLE 停住，等 tap「开始对局」由产品自己发 setup start。
  if [ "${2:-}" != "nostart" ]; then
    srv '/worldbox setup start'
    sleep 2
  fi
  srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
  srv '/execute in worldbox:sandbox run time set 6000'
}

# ------------------------------------------------------------------ 第一段
note "== 第一段：聊天 / 参谋 / 外交 / 设置页（guiScale 自动） =="
bash "$HERE/prep-stub.sh" | tee -a "$RESULT"
enter_sandbox
note "  当前世界=${CREATED_WORLD:-未知}"

# 三国开局并跑起来：参谋的五个工具只在「对局在跑」时注册，外交面板也要有王国和信件才有内容
srv "/worldbox setup three $SEED"
sleep 3
srv '/worldbox setup go'
sleep 8
srv '/worldbox game status'
phase_note

# 外交面板按「玩家 UUID → 王国」查数据（DiplomacyService.payloadFor → sim.playerPolityId(uuid)），
# 而 setup three 只造三个 AI 王国、不绑玩家，面板会显示「没有对局」且目标行为空。
# 用上帝工具 settle 让玩家挂上一个王国：ensurePlayerPolity 在建城之前就跑完，就算城没落成，
# 玩家也已经绑上了（后面 10/11 要的只有这个绑定）。先让玩家低头看脚下，pick 才落得到地面。
srv '/execute as @a at @s run tp @s ~ ~ ~2 0 90'
sleep 1
srv '/execute as @a at @s run worldbox settle 我的第一座城'
wait_log '玩家还没有王国' 30 || note "  【警告】没等到「玩家还没有王国」——外交面板可能还是没有归属"
sleep 2

# 桩模型：/yumoai on 拉起 <run>/yumoai-ai/bin/llama-server.exe（prep-stub.sh 放的同名 shell 脚本）
cli '/yumoai on'
if wait_log '引擎就绪' 120; then note "  引擎就绪"; else note "  【警告】120 秒内没等到「引擎就绪」"; fi
cli '/yumoai status'

# 04 聊天面板：V 开聊天，等 yumoai 自己的面板铺完（#ya-send 存在 = 面板开了）。
# Item 191 起 worldbox 不再往输入行里注入「标点」「拍照」按钮，拍照按钮是 yumoai 自带的 #ya-photo。
# 拍图前先把镜头抬平：上面 settle 让玩家低头 90° 看脚下，画面里只剩一两块地面材质，
# 「有效帧」判据（unique ≥ 800）就挂在这一点背景细节上——2026-12-09 白天那次掉到 661 假红
# （夜里那次 1102 侥幸过线）。站高 10 格、低头 30°，天空 + 地平线 + 地形都在画面里。
# 只动场景镜头，不碰产品；世界已关掉摔落伤害，凭空站立不会死。
srv '/execute as @a at @s run tp @s ~ ~10 ~ 0 30'
sleep 2
key V
wait_aui_ready 60 || note "  【警告】60 秒内聊天面板没开（#ya-send 不在 DOM 里）"
sleep 3   # 留够 20 tick，让 yumoai 的自愈把注入桥抢回来
note "  04 视图 $(state_json)"
shot "$OUT/04-chat-buttons.png"

# 08 工具记录：发一句 → 桩模型回一次 query_world → 客户端回 tool_result → 桩模型回最终文字
focus_chat
type_chat '现在世界什么情况'
send_chat
wait_log '参谋调用工具' 90 || note "  【警告】没等到「参谋调用工具」"
# 工具记录行出现 ≠ 这一轮答完：还要等桩模型把带 tool_result 的最终文字回完，
# 否则下一句会被「上一句还没答完」吞掉（09 就拍成空聊天面板）。
wait_stub_text 2 40 || true
sleep 3
note "  08 视图 $(state_json)"
shot "$OUT/08-tool-record.png"

# 09 计划卡：再发一句带「计划」的，桩模型回 submit_plan（三段中文，不出现工具名）
focus_chat
type_chat '帮我计划一下接下来怎么打'
send_chat
wait_log '参谋交了一份计划' 90 || note "  【警告】没等到「参谋交了一份计划」"
sleep 3
note "  09 视图 $(state_json)"
shot "$OUT/09-plan-card.png"
key ESC
sleep 2

# 10 外交面板：按产品的默认键 B（item174 起默认键从 L 改成 B）。旧版客户端按 B 没反应时
# 再试 L / K 兜底，别写死单键。
key B
if ! wait_log 'diplo-hitbox' 20; then
  note "  【提示】按 B 没开面板，再试 L 一次"
  key L
  if ! wait_log 'diplo-hitbox' 20; then
    note "  【提示】按 L 也没开，再试 K 一次"
    key K
    wait_log 'diplo-hitbox' 40 || note "  【警告】没等到 diplo-hitbox 日志"
  fi
fi
sleep 3
note "  10 视图 $(state_json)"
shot "$OUT/10-diplomacy-panel.png"
panel_box 10 '#diplomacy'
# 写信区事项选信器第一格（item 259 起八种事项各占一格，点一下就选中，不再循环切换）。
# item 177 的教训仍在：.wb-btn-mini 里多词标签不许折行、不许撑出面板。
dom_box 10t '#type-row-0'

# 11 二次确认：点一个对象行把编号填进输入框，再点「发信」——默认事项是宣战，第一下只变红
diplo_center 'target-line-' '对象行'
sleep 1
diplo_center 'ui-send' '发信（第一次）'
sleep 2
note "  11 视图 $(state_json)"
shot "$OUT/11-diplomacy-confirm.png"
panel_box 11 '#diplomacy'
# 确认态的发送按钮：标签是整句「Click again to confirm …」，写死 44px 会被截成「onfirm de」
dom_box 11s '#ui-send'
# 只让 close_screens 按 ESC：它先读 screen 再决定按不按。
# 之前这里先无条件按一次 ESC，屏已经关着时会新开 PauseScreen，紧跟着的 close_screens
# 又在同一帧读到 null、没把它关掉，最后 J 落到暂停菜单上，01 拍成 PauseScreen。
close_screens

# 01 设置页（当前缩放档）——设置页一挂桥就抢走 yumoai 的点击桥，所以放第一段最后
key J
wait_log 'setup-hitbox ui-start' 60 || note "  【警告】没等到 setup-hitbox 日志"
sleep 2
note "  01 视图 $(state_json)"
shot "$OUT/01-setup-scale2.png"

# 01b 窄视口（427 逻辑 px）下展开高级设置：item 177 的「孤括号」就出在这里——规则行只占
# 面板一半宽（≈188px），「世界大小：1024（128~2048，开局后锁死）」差一个全角「）」放不下，
# 括号被挤到第二行。01 现在默认只有六张预设卡（规则行在折叠区里），所以证据要单拍一张。
# 判据读 #rule-line-0 的框高：一行 13px、折行就是 26px，不用看像素。
if dom_click '01b 展开高级' '#ui-advanced-toggle'; then
  sleep 2
  note "  01b 视图 $(state_json)"
  shot "$OUT/01b-setup-advanced-scale2.png"
  dom_box 01bp '#setup'
  dom_box 01r '#rule-line-0'
  dom_click '01b 收起高级' '#ui-advanced-toggle' || note "  【警告】收不回去也没关系，下面 ESC 会关屏"
  sleep 2
else
  note "  【失败】点不开「高级设置」（01b 没拍）"
fi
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
# client.sh start 会把 VB_RUN_LOG 截断重写；第一段的证据先留底
if [ -f "$VB_RUN_LOG" ]; then cp "$VB_RUN_LOG" "$SESSION1_LOG"; note "  第一段日志留底 $SESSION1_LOG"; fi
bash "${VB_LIB_DIR:-$HERE/../../}/client.sh" start | tee -a "$RESULT" || note "  【失败】客户端没起来"
sleep 5
note "  重启后 $(state_json)"
reenter_sandbox "${CREATED_WORLD:-$WORLD}" nostart
key J
wait_log 'setup-hitbox ui-start' 60 || note "  【警告】第二段没等到 setup-hitbox"
sleep 2
note "  02 视图 $(state_json)"
shot "$OUT/02-setup-scale1.png"

# 02b 高级设置折叠展开：点「高级设置 ▾」→ 十项输入出现，拍一张判「不出屏」；
# 拍完再点一次收起，接着点「开始对局」，保证 03 看到的还是简单档。
read -r AX AY <<<"$(hitbox ui-advanced-toggle || echo "")"
if [ -z "${AX:-}" ]; then
  note "  【失败】读不到 ui-advanced-toggle 的中心点"
else
  tap_at "$AX" "$AY" '高级设置'
  sleep 2
  note "  02b 视图 $(state_json)"
  shot "$OUT/02b-setup-advanced.png"
  read -r AX AY <<<"$(hitbox ui-advanced-toggle || echo "")"
  if [ -n "${AX:-}" ]; then
    tap_at "$AX" "$AY" '收起高级'
    sleep 2
  fi
fi

# 03 点「开始对局」：坐标从 hitbox 日志的 cx/cy 取，不写死
read -r SX SY <<<"$(hitbox ui-start || echo "")"
if [ -z "${SX:-}" ]; then
  note "  【失败】读不到 ui-start 的中心点"
else
  tap_at "$SX" "$SY" '开始对局'
  sleep 3
  srv '/worldbox game status'
  sleep 1
  phase_note 03
  note "  03 视图 $(state_json)"
  shot "$OUT/03-clicked-start.png"
fi

# ------------------------------------------------------------------ 12 开局后的状态条
# 用服务端命令口替玩家落子：单人局只有一个人，落完一个点 GameService 自己 beginRunning。
# 不走鼠标——选点确认是 AUI 叠层，tap 落到哪一格由相机决定，取证要的是「开局后这屏」。
# placeHere 读「玩家脚下这一格」，而概览传送把玩家放在棋盘中心（世界大小会变，中心跟着变，
# 所以不写死坐标），先按脚下落；中心是水/陡坡会被拒，就相对挪 32 格再落（原版 tp 认相对坐标）。
# 成功与否只认日志 `[worldbox] 对局阶段 -> RUNNING`（指令回包只有 ok + count，不带文案）。
running() { log_text | grep -aq '\[worldbox\] 对局阶段 -> RUNNING'; }
CX=0
CZ=0
PLACE_TRY=0
for OFF in "0 0" "32 0" "0 32" "-32 0" "0 -32" "32 32" "-32 32" "-32 -32" "32 -32"; do
  read -r TX TZ <<<"$OFF"
  DX=$((TX - CX))
  DZ=$((TZ - CZ))
  if [ "$DX" -ne 0 ] || [ "$DZ" -ne 0 ]; then
    srv "/execute as @a at @s run tp @s ~$DX ~ ~$DZ"
    sleep 1
  fi
  CX=$TX
  CZ=$TZ
  PLACE_TRY=$((PLACE_TRY + 1))
  srv '/execute as @a at @s run worldbox game place'
  sleep 1
  if running; then break; fi
done
if running; then
  note "  12 第 $PLACE_TRY 次落子后开跑"
else
  note "  【失败】九次落子都没开跑（日志里找「投部落被拒」看是水还是陡坡）"
fi
wait_log '对局阶段 -> RUNNING' 10 || true
# 状态条只在没有界面挡着时才画：03 点完开始，设置页可能还挂着，先关干净再拍。
close_screens
# 再等状态条真的刷出文字（快照 + 一天一跳），读得到 #day 才算画出来
DAY=""
for _ in 1 2 3 4 5 6 7 8; do
  DAY=$(python3 "$AUI_PY" text '#day' 2>/dev/null | tr -d '[:space:]')
  [ -n "$DAY" ] && break
  sleep 2
done
note "  12 状态条天数=${DAY:-（没读到）}"
srv '/worldbox game status'
sleep 1
phase_note 12
note "  12 视图 $(state_json)"
dom_box 12 '#status'
dom_text 12 '#day'
dom_text 12p '#phase'
dom_text 12s '#speed'
shot "$OUT/12-game-running.png"

# ------------------------------------------------------------------ 13 结束后的下一局入口
# `/worldbox game end` 只把阶段推到 ENDED，不动玩家；「下一局」按钮在设置页的高级折叠区里
# （#ui-next 在 #ui-advanced 内），要先展开才看得见——判据看它的 DOM 框在不在视口内。
srv '/worldbox game end'
sleep 2
srv '/worldbox game status'
sleep 1
phase_note 13
key J
for _ in 1 2 3 4 5 6 7 8 9 10; do
  [ "$(jget "$(state_json)" result.name)" = "GameSetupScreen" ] && break
  sleep 1
done
sleep 2
dom_click '13 展开高级' '#ui-advanced-toggle' || note "  【警告】13 点不开高级设置"
sleep 2
note "  13 视图 $(state_json)"
dom_box 13 '#ui-next'
dom_text 13u '#ui-status'
shot "$OUT/13-game-ended.png"
close_screens

note "== 读数汇总 =="
cat "$RESULT"
exit 0
