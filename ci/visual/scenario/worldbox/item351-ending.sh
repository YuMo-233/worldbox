#!/usr/bin/env bash
# Item 304 云端场景：终局结算 / 成就 UI（两档逻辑视口各拍五态，四态 + 过期）。
#
# 判据不读像素，只读产品自己打的两路读数：
#   1. `/worldbox ending probe` 写进客户端日志的那 6 行（[worldbox] 终局结算探针 + 终局结算 / 成就列表 / 成就提示 / 结算数据 / 布局）；
#   2. 每帧一张整帧 PNG（只存盘，门禁按「文件在」核，不看图）。
#
# 为什么要两档：hud.css 之外的这份 ending.css 也走**逻辑**视口。
#   01 = 854x480 + guiScale 1 → 逻辑 854x480（宽档，居中栏 482 宽）
#   02 = 1280x720 + guiScale 2 → 逻辑 640x360（窄档，居中栏 268 宽，右栏只到 250 高）
# 坐标读数是 DOM.getBoundingClientRect 的口径（GUI 逻辑 px），门禁直接拿它跟视口比装不装得下。
#
# 五态（每档依次）：
#   clear → 无数据无夹具（三块全拆）
#   last  → 末国结算夹具（胜者 / 最后对手 / 天数 / 年表）
#   time  → 时限结算夹具（榜首分 + 积分榜 12 行只画 8 行 + 年表）
#   empty → 上屏但没数据（Item 304 的真实交付形态）
#   ach   → 成就列表夹具（5 行里 2 行达成、3 行置灰）
#   toast → 弹一条成就提示（6 秒寿命），之后再拍一次过期
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_set_options_lang "$LANG_CODE"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=../../lib.sh
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"
# 只当库用：cli / srv / tp / shot / shot_valid / wait_in_sandbox / check_in_sandbox
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh"

SEED="${VB_WORLD_SEED:-20261206}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/cloud-item351}"
RUN_DIR="${VB_RUN_DIR:-run}"
ROOT="${VB_OUT_DIR:-build}"
READINGS="$ROOT/item351-ending-readings.txt"
LIB="${VB_LIB_DIR:-$HERE/../../}"
mkdir -p "$OUT" "$ROOT"
: >"$READINGS"

note() { echo "$*" | tee -a "$READINGS"; }

log_text() {
  if iconv -f UTF-8 -t UTF-8 "$VB_RUN_LOG" >/dev/null 2>&1; then tail -1200 "$VB_RUN_LOG"
  else tail -1200 "$VB_RUN_LOG" | iconv -f GBK -t UTF-8 -c 2>/dev/null || tail -1200 "$VB_RUN_LOG"; fi
}

jget() {
  python3 - "$1" "$2" <<'PY' 2>/dev/null || true
import json, sys
try:
    node = json.loads(sys.argv[1])
except Exception:
    sys.exit(0)
for part in sys.argv[2].split('.'):
    if not isinstance(node, dict):
        sys.exit(0)
    node = node.get(part)
print('' if node is None else node)
PY
}

# 换窗口尺寸必须动两处（理由见 setup-panel-fit.sh 头注释）：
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
      *"window=$want"*"gui=${gw}x${gh} "*) note "  客户端窗口已是 $want、逻辑 ${gw}x${gh}（第 $i 次确认）"; return 0 ;;
    esac
  done
  note "  【警告】窗口/逻辑尺寸不是 $want / ${gw}x${gh}，最后一条：${line:-（没有 RECT-BEGIN）}"
  return 1
}

set_options_lang() { # <lang>
  local opt="$RUN_DIR/options.txt"
  mkdir -p "$RUN_DIR"
  [ -f "$opt" ] || cp "$HERE/options.txt" "$opt"
  if grep -q '^lang:' "$opt"; then sed -i -E "s/^lang:.*/lang:$1/" "$opt"; else printf 'lang:%s\n' "$1" >>"$opt"; fi
}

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
  bash "$LIB/client.sh" start | tee -a "$READINGS" || note "  【失败】$tag 客户端没起来"
  sleep 3
  vb_wait_client 600 "${VB_RUN_LOG}" || note "  【警告】$tag 客户端没等到就绪"
  wait_client_window "${phw}x${phh}" "$gw" "$gh" || true
}

enter_sandbox() { # <世界名>
  local name="$1" resp
  resp=$(VB_HTTP_TIMEOUT=300 vb_post /api/game/create "{\"name\":\"$name\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}")
  note "  建世界 $name 返回 world=$(jget "$resp" world)"
  sleep 12
  srv '/gamerule fallDamage false'
  srv '/execute as @a at @s run worldbox enter'
  sleep 10
  wait_in_sandbox || true
  check_in_sandbox
  srv '/execute as @a run gamemode spectator @s'
  srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
  srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
  srv '/execute in worldbox:sandbox run time set 6000'
  srv '/execute in worldbox:sandbox run weather clear'
  srv '/worldbox sim speed 0'
}

# 打一次探针：客户端日志里 6 行（标记 + 三块读数 + 结算数据 + 布局）落到读数文件。
# 布局那行是四块（结算 / 日志 / 成就 / 提示）加快捷栏的真矩形，门禁拿它自己算相交。
probe() { # <标签> <态>
  local tag="$1" state="$2" text
  vb_cmd '/worldbox ending probe' >/dev/null 2>&1 || true
  sleep 2
  text=$(log_text | grep -a '终局结算探针' -A5 | tail -6)
  { echo "### $tag $state"; printf '%s\n' "$text"; } >>"$READINGS"
  echo "  [$tag/$state] $(printf '%s' "$text" | sed -n 2p | cut -c1-150)"
}

snap() { # <标签> <态>
  probe "$1" "$2"
  shot_valid "$1-$2.png"
}

# 只跑指定的几个态（Item 369 复用本场景：`VB_ENDING_STATES=last,ach,toast` 只拍三张图）。
# 夹具命令照旧全跑（无副作用、顺序固定），只挑要落盘的探针与截图 —— 不为「另一套三屏」再抄一份脚本。
STATES="${VB_ENDING_STATES:-clear,last,time,empty,ach,toast,expired}"
# 世界名后缀：同一台机器接连跑两个工单时别落到同一个世界（会重置，读数里还看得见旧夹具）。
SUFFIX="${VB_ENDING_SUFFIX:-}"
# 也认命令行参数（云端 visual.yml 只能传 scenario_args，env 传不进来）：
#   --states=last,ach,toast  --suffix=-369
for arg in "$@"; do
  case "$arg" in
    --states=*) STATES="${arg#--states=}" ;;
    --suffix=*) SUFFIX="${arg#--suffix=}" ;;
  esac
done
pick() {  # 本脚本里已有同名变量 $want（窗口尺寸），函数另起名字，别撞
  case ",$STATES," in *",$1,"*) return 0;; esac
  return 1
}

run_segment() { # <标签> <选项文件> <物理W> <物理H> <逻辑W> <逻辑H> <世界名>
  local tag="$1" opts="$2" phw="$3" phh="$4" gw="$5" gh="$6" world="$7"
  note "== $tag ${phw}x${phh} + guiScale → 逻辑 ${gw}x${gh} =="
  restart_for_window "$tag" "$opts" "$phw" "$phh" "$gw" "$gh"
  enter_sandbox "$world"
  sleep 5

  note "== $tag 01 clear：清掉一切（三块都不该在）=="
  cli '/worldbox achievements auto' || true
  cli '/worldbox ending preview clear' || true
  sleep 2
  if pick clear; then snap "$tag" clear; fi

  note "== $tag 02 last：末国结算夹具 =="
  cli '/worldbox ending preview last_polity' || true
  sleep 2
  if pick last; then snap "$tag" last; fi

  note "== $tag 03 time：时限结算夹具 =="
  cli '/worldbox ending preview time_up' || true
  sleep 2
  if pick time; then snap "$tag" time; fi

  note "== $tag 04 empty：上屏但没数据 =="
  cli '/worldbox ending preview empty' || true
  sleep 2
  if pick empty; then snap "$tag" empty; fi

  note "== $tag 05 ach：成就列表夹具（2/5 达成）=="
  cli '/worldbox achievements demo' || true
  sleep 2
  if pick ach; then snap "$tag" ach; fi

  note "== $tag 06 toast：弹一条没弹过的成就 + 拿弹过的再试一次（该被去重挡下）=="
  cli '/worldbox achievements toast war_victor' || true
  cli '/worldbox achievements toast great_city' || true
  sleep 1
  if pick toast; then snap "$tag" toast; fi

  note "== $tag 07 expired：等 8 秒，提示该到点消失 =="
  sleep 8
  if pick expired; then probe "$tag" expired; fi

  cli '/worldbox ending clear' || true
  sleep 1
}

run_segment 01 options-854x480-scale1.txt 854 480 854 480 "item351-ending-01${SUFFIX}"
run_segment 02 options-1280x720-scale2.txt 1280 720 640 360 "item351-ending-02${SUFFIX}"

note "== 产物 =="
ls -l "$OUT" | tee -a "$READINGS"
echo "读数：$READINGS"
exit 0
