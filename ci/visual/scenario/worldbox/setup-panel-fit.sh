#!/usr/bin/env bash
# 设置面板在**逻辑屏幕**里装得下的云端实拍：三个逻辑视口，各拍一张。
#
#   01 setup-panel-fit-854x480-scale1.png   854×480 + guiScale 1 → 逻辑 854×480（GUI 缩放 1 档）
#   02 setup-panel-fit-1280x720-scale2.png 1280×720 + guiScale 2 → 逻辑 640×360（新 411px 高度档）
#   03 setup-panel-fit-1536x864-scale2.png 1536×864 + guiScale 2 → 逻辑 768×432（新 459px 高度档）
#
# 为什么是这三档：hud.css 的 @media 判据是**逻辑**视口。
#   01 是 GUI 缩放 1（逻辑 854×480）——走 Item 544 新增的 460~559px 高度档（宽 580、高上限 380）。
#   02/03 是 GUI 缩放 2，分别落进新增的 411px / 459px 两个高度档，正是 260 修的那两处。
# 1280×720、1366×768 这类缩放 2 的窗口在缩放 1 下不会命中，必须在缩放 2 下单独拍。
#
# 读数（判据只认这些行，不读像素）：
#   `NN 语言 lang:zh_cn`                  run/options.txt 的语言行（三图都必须是中文）
#   `NN 设置页视口 vw= vh=`               产品日志里设置页自己的视口口径（与媒体查询同一个数）
#   `NN 窗口 WxH gui=… lang=…`             物理窗口尺寸（/worldbox ui rects 的 RECT-BEGIN）
#   `NN 框 #setup x y w h`              DOM.getBoxModel（GUI 逻辑 px）
#   `NN 框 #ui-cards x y w h`             六卡容器框（旁证）
#
# 纪律：dom_click 点不中就照实记录，点不动是产品 bug，不许改判据凑绿。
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
WORLD="${VB_WORLD_NAME:-setup-panel-fit}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/game-setup-panel-fit}"
RUN_DIR="${VB_RUN_DIR:-run}"
RESULT="${VB_OUT_DIR:-build}/setup-panel-fit-readings.txt"
AUI_PY="$HERE/../../aui_dom.py"
LIB="${VB_LIB_DIR:-$HERE/../../}"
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
    sleep 0.5; i=$(( i + 1 ))
  done
  return 1
}
shot() { vb_shot "$1" >/dev/null && note "  图 $1 ($(wc -c <"$1" 2>/dev/null || echo 0) 字节)"; }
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
  if [ -z "$line" ]; then
    note "  $1 窗口 （日志里没有 RECT-BEGIN）"
    return 0
  fi
  # 产品打的是 guiScale=2 window=1280x720 gui=640x360 lang=zh_cn；
  # 判据整行只认 window=… gui=…，缩放和语言各自另起一行，这里先把这两段剥掉。
  note "  $1 缩放 $(printf '%s' "$line" | grep -oE 'guiScale=[0-9]+' | head -1)"
  line=$(printf '%s' "$line" | sed -E 's/^guiScale=[0-9]+ +//; s/ +lang=[A-Za-z_]+$//')
  note "  $1 窗口 $line"
}

enter_sandbox() { # <世界名>
  local name="$1" resp
  resp=$(VB_HTTP_TIMEOUT=300 vb_post /api/game/create     "{\"name\":\"$name\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}")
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

open_setup() { # <说明>
  key J
  if ! wait_log 'setup-hitbox ui-start' 60; then
    note "  【警告】按 J 没等到设置页（$1）"
    return 1
  fi
  sleep 3
  note "  $1 视图 $(vb_get /api/screen/state)"
  return 0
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

lang_line() { note "  $1 语言 $(grep -m1 '^lang:' "$RUN_DIR/options.txt" 2>/dev/null || echo '（options.txt 里没有 lang 行）')"; }

# 换一套窗口配置并重启客户端。client.sh stop 在 VB_XVFB_PID 非空时会把 Xvfb 一起杀掉，
# 重启前必须先 unset，否则下一段没显示器。
restart_for_window() { # <标签> <选项文件> <物理宽> <物理高> <逻辑宽> <逻辑高>
  local tag="$1" opts="$2" phw="$3" phh="$4" gw="$5" gh="$6"
  unset VB_XVFB_PID
  bash "$LIB/client.sh" stop || true
  sleep 2
  cp "$HERE/$opts" "$RUN_DIR/options.txt"
  set_options_lang "$LANG_CODE"
  note "  $tag options.txt $(grep -E '^(guiScale|overrideWidth|overrideHeight)' "$RUN_DIR/options.txt" | tr '\n' ' ')"
  set_fml_window "$phw" "$phh"
  note "  $tag fml.toml $(grep -E '^(earlyWindowWidth|earlyWindowHeight)' "$RUN_DIR/config/fml.toml" | tr '\n' ' ')"
  bash "$LIB/client.sh" start | tee -a "$RESULT" || note "  【失败】$tag 客户端没起来"
  sleep 3
  vb_wait_client 600 "${VB_RUN_LOG}" || note "  【警告】$tag 客户端没等到就绪"
  wait_client_window "${phw}x${phh}" "$gw" "$gh" || true
}

run_segment() { # <tag> <选项文件> <物理W> <物理H> <逻辑W> <逻辑H> <世界名> <截图名>
  local tag="$1" opts="$2" phw="$3" phh="$4" gw="$5" gh="$6" world="$7" png="$8"
  note "== $tag ${phw}x${phh} + guiScale → 逻辑 ${gw}x${gh} =="
  restart_for_window "$tag" "$opts" "$phw" "$phh" "$gw" "$gh"
  enter_sandbox "$world"
  if open_setup "$tag"; then
    vb_cmd '/worldbox ui rects' >/dev/null 2>&1 || true
    vb_cmd '/worldbox ui rects' >/dev/null 2>&1 || true
    lang_line "$tag"
    setup_viewport "$tag"
    window_line "$tag"
    dom_box "$tag" '#setup'
    dom_box "$tag" '#ui-cards'
    dom_box "$tag" '#ui-advanced-toggle'
    shot "$OUT/$png"
  else
    note "  【失败】$tag 设置页没打开，$png 没拍"
  fi
}

# ------------------------------------------------------------------ 01：GUI 缩放 1
run_segment 01 options-854x480-scale1.txt 854 480 854 480 "$WORLD-g1" 01-setup-panel-fit-854x480-scale1.png
# ------------------------------------------------------------------ 02：新 411px 高度档
run_segment 02 options-1280x720-scale2.txt 1280 720 640 360 "$WORLD-g2" 02-setup-panel-fit-1280x720-scale2.png
# ------------------------------------------------------------------ 03：新 459px 高度档
run_segment 03 options-1536x864-scale2.txt 1536 864 768 432 "$WORLD-g3" 03-setup-panel-fit-1536x864-scale2.png

note "== 读数汇总 =="
cat "$RESULT"
exit 0
