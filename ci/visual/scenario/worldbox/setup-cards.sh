#!/usr/bin/env bash
# 对局设置六卡卡头（标题 + 括号明细）的云端实拍：两组窗口，各拍「默认档 / 改动档」两张。
#
#   第一段 854×480（guiScale 自动 → 逻辑 427×240，9px 小档）
#       01 setup-cards-427x240-default.png   六卡默认值
#       02 setup-cards-427x240-changed.png   点掉 开局人口=10 / 这局打多久=0 / 野外部落=6 / 上帝工具=关
#   第二段 1536×864 + guiScale 2（逻辑 768×432，13px 大档；重启客户端）
#       03 setup-cards-1536x864-default.png
#       04 setup-cards-1536x864-changed.png
#
# 为什么是这两档：hud.css 的 `@media (min-height:300px)` 卡的是 **逻辑** 视口高，
# 427×240（<300）走 9px 卡名、768×432（≥300）走 13px 卡名 —— 两张图正好把两个字号档都拍全。
# 1536×864 + guiScale 3 是 512×288，仍是 9px 档，只是物理分辨率更高，不额外占一个重启周期。
#
# 读数（判据只认这些行，不读像素）：
#   `NN 语言 lang:zh_cn`                   run/options.txt 的语言行（判据要对上，四图都必须是中文）
#   `NN 视图 {json}`                       DOM 观感的旁证（明细文案本身走下面那几行）
#   `NN 面板框 / NN 卡头 框 <选择器> x y w h`  DOM.getBoxModel（GUI 逻辑 px）
#   `NN 文本 <选择器> <text>`              卡头 / 明细的 DOM 文本（判定细到底带没带值）
#   `setup-viewport vw= vh=`               产品日志里设置页自己的视口口径（与媒体查询同一个数）
#   `NN 窗口 WxH gui=… lang=…`             物理窗口尺寸（/worldbox ui rects 的 RECT-BEGIN）
#
# 纪律：dom_click 点不中就照实记录（退回 tap 一次），两次都不行就是产品 bug，不许改判据凑绿。
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_set_options_lang "$LANG_CODE"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=../../lib.sh
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-setup-cards}"
# 薄壳把 lang 当第一个场景参数传过来（en_us / zh_cn）。四张图以**中文**为准：
# 明细文案是中文，中文比英文宽，溢出风险全在中文这一侧，英文图证明不了要交的东西。
# 不传就默认 zh_cn。
LANG_ARG="${1:-}"
case "$LANG_ARG" in en_us|zh_cn) ;; *) LANG_ARG="" ;; esac
LANG_CODE="${LANG_ARG:-zh_cn}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/game-setup-cards}"
RUN_DIR="${VB_RUN_DIR:-run}"
RESULT="${VB_OUT_DIR:-build}/setup-cards-readings.txt"
AUI_PY="$HERE/../../aui_dom.py"
LIB="${VB_LIB_DIR:-$HERE/../../}"
# 第一段与第二段是两个客户端进程：重启前把第一段日志留底（判据两段都要读）
SESSION1_LOG="${VB_OUT_DIR:-build}/setup-cards-session1.log"
mkdir -p "$OUT" "${VB_OUT_DIR:-build}"
: >"$RESULT"

note() { echo "$*" | tee -a "$RESULT"; }
srv() { local r; r=$(vb_server_cmd "$1"); note "> $1 => $r"; }

log_text() {
  if iconv -f UTF-8 -t UTF-8 "$VB_RUN_LOG" >/dev/null 2>&1; then cat "$VB_RUN_LOG"
  else iconv -f GBK -t UTF-8 "$VB_RUN_LOG" 2>/dev/null || cat "$VB_RUN_LOG"; fi
}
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
key() { local r; r=$(vb_post /api/input/key "{\"key\":\"$1\"}"); note "  key $1 返回=$r"; }

# 任意元素的框（DOM.getBoxModel border 框，GUI 逻辑 px）。抓不到也写一行，门禁那边算 FAIL。
dom_box() { # <tag> <选择器>
  local tag="$1" selector="$2" out rc
  out=$(python3 "$AUI_PY" borderbox "$selector" 2>&1); rc=$?
  out=$(printf '%s' "$out" | tr '\n' ' ')
  case "$rc:$out" in
    0:*) note "  $tag 框 $selector $out" ;;
    *) note "  $tag 框 $selector 没抓到（退出码 $rc）：$out" ;;
  esac
}
# 元素文字（DOM.getText）：`<tag> 文本 <选择器> <text>`
dom_text() { # <tag> <选择器>
  local tag="$1" selector="$2" out rc
  out=$(python3 "$AUI_PY" text "$selector" 2>&1); rc=$?
  out=$(printf '%s' "$out" | tr '\n' ' ')
  case "$rc:$out" in
    0:*) note "  $tag 文本 $selector $out" ;;
    *) note "  $tag 文本 $selector 没读到（退出码 $rc）：$out" ;;
  esac
}
# 点 DOM 元素（进程内造 MouseEvent，不用坐标）。设置页是真 ApricityScreen、
# 会把 yumoai 的点击桥抢走，坐标 tap 在这儿不保险；DOM.click 只要元素可见就点得动。
dom_click() { # <说明> <选择器>
  local out rc
  out=$(python3 "$AUI_PY" click "$2" 2>&1); rc=$?
  note "  $1（退出码 $rc）：$(printf '%s' "$out" | tr '\n' ' ')"
  return "$rc"
}

# 设置页自己的视口口径（与 hud.css 的 @media 判据同一个数：媒体查询看的就是它）
setup_viewport() { # <tag>
  local line
  line=$(log_text | grep -a 'setup-viewport vw=' | tail -1 | sed 's/.*setup-viewport //')
  note "  $1 设置页视口 ${line:-（日志里没有 setup-viewport，页面没画出来）}"
}
# 物理窗口尺寸 + 缩放档：只认产品自己打的 RECT-BEGIN 行
window_line() { # <tag>
  local line
  line=$(log_text | grep -a 'RECT-BEGIN' | tail -1 | sed 's/.*RECT-BEGIN //')
  note "  $1 窗口 ${line:-（日志里没有 RECT-BEGIN）}"
}
# 六张卡的卡头读数：标题文本、明细文本、卡头框、明细框
dump_cards() { # <视图号前缀>
  local tag="$1" f
for f in worldSize startPopulation maxGameDays globalSpeed wildAiPolities godToolsEnabled; do
    dom_text "${tag}t" "#title-$f"
    dom_text "${tag}d" "#detail-$f"
    dom_box "${tag}h-$f" "#title-$f"
    dom_box "${tag}b-$f" "#detail-$f"
  done
}

enter_sandbox() { # <世界名>
  local name="$1" resp
  resp=$(VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
    "{\"name\":\"$name\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}")
  note "  建世界 $name 返回 world=$(jget "$resp" world)"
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
# 改动档：点四张非地图锁卡（worldSize/worldSeed 开局后服务端拒改，点了也不会变）。
# 每一张都照实记退出码：点不动是产品 bug，判据那边会红，这里不许改判据凑绿。
change_cards() { # <视图号前缀>
  local tag="$1"
  dom_click "$tag 开局人口=10" '#preset-startPopulation-10' || note "  【警告】点不动 startPopulation=10"
  sleep 2
dom_click "$tag 这局打多久=0（不限时）" '#preset-maxGameDays-0' || note "  【警告】点不动 maxGameDays=0"
  sleep 2
  dom_click "$tag 野外部落=6" '#preset-wildAiPolities-6' || note "  【警告】点不动 wildAiPolities=6"
  sleep 2
  dom_click "$tag 上帝工具=关" '#preset-godToolsEnabled-false' || note "  【警告】点不动 godToolsEnabled=false"
}
open_setup() { # <说明>
  key J
  if ! wait_log 'setup-hitbox ui-start' 60; then
    note "  【警告】按 J 没等到设置页（$1）"
    return 1
  fi
  # 卡头明细是 Java 每 tick 按当前值写进 DOM 的，等两帧再读，免得读到空 span
  sleep 3
  note "  $1 视图 $(state_json)"
  return 0
}
stop_game() { # 只杀游戏进程，不碰 Xvfb（第二段还要用）
  if [ -f build/visual-client.pid ]; then kill -TERM "$(cat build/visual-client.pid)" 2>/dev/null || true; fi
  local pid
  for pid in $(pgrep -x java || true); do
    grep -qx "$pid" build/java-before.txt 2>/dev/null && continue
    case "$(tr '\0' ' ' <"/proc/$pid/cmdline" 2>/dev/null)" in *GradleDaemon*) continue;; esac
    kill -TERM "$pid" 2>/dev/null || true
  done
  sleep 8
  for pid in $(pgrep -x java || true); do
    grep -qx "$pid" build/java-before.txt 2>/dev/null && continue
    case "$(tr '\0' ' ' <"/proc/$pid/cmdline" 2>/dev/null)" in *GradleDaemon*) continue;; esac
    kill -KILL "$pid" 2>/dev/null || true
  done
  sleep 2
}
# 换窗口尺寸必须动两处（理由见 wbov-overlay.sh 头注释：NeoForge 的早期显示窗先于 MC 建窗）：
#   ① run/options.txt 的 guiScale / overrideWidth / overrideHeight
#   ② run/config/fml.toml 的 earlyWindowWidth / earlyWindowHeight
set_fml_window() { # <w> <h>
  local cfg="$RUN_DIR/config/fml.toml"
  mkdir -p "$RUN_DIR/config"
  if [ -f "$cfg" ]; then
    sed -i -E "s/^earlyWindowWidth[[:space:]]*=.*/earlyWindowWidth = $1/" "$cfg"
    sed -i -E "s/^earlyWindowHeight[[:space:]]*=.*/earlyWindowHeight = $2/" "$cfg"
    grep -q '^earlyWindowWidth' "$cfg" || printf 'earlyWindowWidth = %s\n' "$1" >>"$cfg"
    grep -q '^earlyWindowHeight' "$cfg" || printf 'earlyWindowHeight = %s\n' "$2" >>"$cfg"
  else
    printf 'earlyWindowWidth = %s\nearlyWindowHeight = %s\n' "$1" "$2" >"$cfg"
  fi
}
wait_client_window() { # <WxH> <逻辑宽> <逻辑高>
  local want="$1" gw="$2" gh="$3" i line
  for i in $(seq 1 15); do
    vb_cmd '/worldbox ui rects' >/dev/null 2>&1 || true
    sleep 2
    line=$(log_text | grep -a 'RECT-BEGIN' | tail -1)
    case "$line" in
      *"window=$want"*"gui=${gw}x${gh} "*)
        note "  客户端窗口已是 $want、逻辑 ${gw}x${gh}（第 $i 次确认）"
        return 0 ;;
    esac
  done
  note "  【警告】窗口/逻辑尺寸不是 $want / ${gw}x${gh}，最后一条：${line:-（没有 RECT-BEGIN）}"
  return 1
}

# 改 run/options.txt 的 lang 行（MC 只在启动时读一次，改完必须重启客户端）
set_options_lang() { # <lang>
  local opt="$RUN_DIR/options.txt"
  mkdir -p "$RUN_DIR"
  [ -f "$opt" ] || cp "$HERE/options.txt" "$opt"
  if grep -q '^lang:' "$opt"; then
    sed -i -E "s/^lang:.*/lang:$1/" "$opt"
  else
    printf 'lang:%s\n' "$1" >>"$opt"
  fi
}
# 重启客户端。client.sh stop 在 VB_XVFB_PID 非空时会把 Xvfb 一起杀掉，重启前必须先 unset。
restart_client() {
  unset VB_XVFB_PID
  bash "$LIB/client.sh" stop || true
  sleep 2
  bash "$LIB/client.sh" start | tee -a "$RESULT" || note "  【失败】客户端重启失败"
  sleep 3
  vb_wait_client 600 "${VB_RUN_LOG}" || note "  【警告】重启后客户端没等到就绪"
}
lang_line() { note "  $1 语言 $(grep -m1 '^lang:' "$RUN_DIR/options.txt" 2>/dev/null || echo '（options.txt 里没有 lang 行）')"; }

# ------------------------------------------------------------------ 第一段：427×240（9px 小档）
note "== 第一段：854×480（guiScale 自动，逻辑 427×240，9px 小档；语言 $LANG_CODE） =="
# 语言要重启才生效：先落 options.txt 再重启，第一段就是中文。
cp "$HERE/options.txt" "$RUN_DIR/options.txt"
set_options_lang "$LANG_CODE"
restart_client
lang_line 01
wait_client_window 854x480 427 240 || true
enter_sandbox "$WORLD"
if open_setup 01; then
  setup_viewport 01
  window_line 01
  dom_box 01 '#setup'
  dom_box 01c '#ui-cards'
  dump_cards 01
  shot "$OUT/01-setup-cards-427x240-default.png"
  # 改动档：点四张**非地图锁**卡（地图两项 worldSize/worldSeed 开局后由服务端拒改，
  # 点了也不会变，只会把判据弄假）→ 开局人口 10、这局打多久 0（不限时）、野外部落 6、上帝工具 关（默认本来就是开）。
  # 点完立刻重读，证明明细跟值走。
  change_cards 01
  sleep 3
  note "  02 视图 $(state_json)"
  setup_viewport 02
  # 面板框两档都要读：判据按实测面板宽反算一张卡的可用宽，改档没有面板读数就没法判溢出
  dom_box 02 '#setup'
  dom_box 02c '#ui-cards'
  dump_cards 02
  # 状态行：最后一次点的是「上帝工具=关」，消息要写成人话（`已改：上帝工具 = 关`），
  # 不许把 godToolsEnabled / false 这种机器写法糊给玩家看。
  dom_text 02m '#ui-msg'
  shot "$OUT/02-setup-cards-427x240-changed.png"
  key ESC
  sleep 2
else
  note "  【失败】第一段设置页没打开，01/02 没拍"
fi

# ------------------------------------------------------------------ 第二段：768×432（13px 大档）
note "== 第二段：1536×864 + guiScale 2（逻辑 768×432，13px 大档；语言 $LANG_CODE） =="
# client.sh stop 会在 VB_XVFB_PID 非空时把 Xvfb 一起杀掉，那样第二段就没显示器了
unset VB_XVFB_PID
bash "$LIB/client.sh" stop || true
sleep 2
cp "$HERE/options-1536x864-scale2.txt" "$RUN_DIR/options.txt"
set_options_lang "$LANG_CODE"
note "  options.txt：$(grep -E '^(guiScale|overrideWidth|overrideHeight|fullscreen):' "$RUN_DIR/options.txt" | tr '\n' ' ')"
set_fml_window 1536 864
note "  fml.toml：$(grep -E '^earlyWindow(Width|Height)' "$RUN_DIR/config/fml.toml" | tr '\n' ' ')"
bash "$LIB/client.sh" start | tee -a "$RESULT" || note "  【失败】第二段客户端没起来"
sleep 3
vb_wait_client 600 "${VB_RUN_LOG}" || note "  【警告】第二段客户端没等到就绪"
wait_client_window 1536x864 768 432 || true
lang_line 03
# 重启是全新客户端进程，直接重进老世界有翻车面（多世界切换的回包不一定稳）；
# 另建一个同名后缀的世界，只多 30 秒，把失败面砍掉。
enter_sandbox "$WORLD-g2"
if open_setup 03; then
  setup_viewport 03
  window_line 03
  dom_box 03 '#setup'
  dom_box 03c '#ui-cards'
  dump_cards 03
  shot "$OUT/03-setup-cards-1536x864-default.png"
  change_cards 03
  sleep 3
    note "  04 视图 $(state_json)"
  setup_viewport 04
  dom_box 04 '#setup'
  dom_box 04c '#ui-cards'
  dump_cards 04
  dom_text 04m '#ui-msg'
  shot "$OUT/04-setup-cards-1536x864-changed.png"
else
  note "  【失败】第二段设置页没打开，03/04 没拍"
fi

note "== 读数汇总 =="
cat "$RESULT"
exit 0
