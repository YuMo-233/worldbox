#!/usr/bin/env bash
# Item 295 云端场景：上帝面板 5 条（近景回话 / 折叠 / 藏行阈值 / 6-chip 状态条 / HUD 字号档）。
#
# 判据只读产品自己打的读数（不读像素，图只存盘）：
#   [god-msg] / [god-fail] / [god-collapse] / [god-tap]  ← GodPanel 打的
#   HUD-FONT                                             ← AuiHud 打的（字号档 + 折行判定）
#   RECT-BEGIN … RECT                                   ← /worldbox ui rects 的几何读数
# 三档逻辑视口：
#   A 854x480 窗口 guiScale 1 → 逻辑 854x480（宽档大字）
#   B 1280x720 窗口 guiScale 2 → 逻辑 640x360（窄档，验收要的第二档）
#   C 854x480 窗口 guiScale 2 → 逻辑 427x240（真小视口：折行必须在这里开）
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_set_options_lang "$LANG_CODE"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh"

SEED="${VB_WORLD_SEED:-20261206}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/cloud-item295}"
RUN_DIR="${VB_RUN_DIR:-run}"
ROOT="${VB_OUT_DIR:-build}"
READINGS="$ROOT/item295-readings.txt"
LIB="${VB_LIB_DIR:-$HERE/../../}"
mkdir -p "$OUT" "$ROOT"
: >"$READINGS"

note() { echo "$*" | tee -a "$READINGS"; }

log_text() {
  if iconv -f UTF-8 -t UTF-8 "$VB_RUN_LOG" >/dev/null 2>&1; then tail -1500 "$VB_RUN_LOG"
  else tail -1500 "$VB_RUN_LOG" | iconv -f GBK -t UTF-8 -c 2>/dev/null || tail -1500 "$VB_RUN_LOG"; fi
}
# 同 log_text，但窗口更宽：HUD-FONT 每档只打一行，落在窄窗口外就丢掉（小视口档尤其容易丢）。
log_wide() {
  if iconv -f UTF-8 -t UTF-8 "$VB_RUN_LOG" >/dev/null 2>&1; then tail -8000 "$VB_RUN_LOG"
  else tail -8000 "$VB_RUN_LOG" | iconv -f GBK -t UTF-8 -c 2>/dev/null || tail -8000 "$VB_RUN_LOG"; fi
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
  if grep -q '^lang:' "$opt"; then sed -i -E "s/^lang:.*/lang:$1/" "$opt"; else printf 'lang:%s\n' "$1" >>"$opt"; fi
}

restart_for_window() { # <标签> <选项文件绝对路径> <物理宽> <物理高> <逻辑宽> <逻辑高>
  local tag="$1" opts="$2" phw="$3" phh="$4" gw="$5" gh="$6"
  unset VB_XVFB_PID
  bash "$LIB/client.sh" stop || true
  sleep 2
  cp "$opts" "$RUN_DIR/options.txt"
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
  srv '/op Alex'
  sleep 2
}

# ---- 读数抓取 -------------------------------------------------------------
rect_block() {
  log_text | awk '/RECT-BEGIN/{n=NR} {a[NR]=$0} END{if(n=="")n=1; for(i=n;i<=NR;i++) print a[i]}'
}

rect_of() { # <el 标签，如 #god-collapse> <文档片段>；输出 "cx cy"
  local line x y w h
  line=$(rect_block | grep -a " el=$1 " | grep -a "$2" | tail -1)
  [ -n "$line" ] || return 1
  x=$(printf '%s' "$line" | grep -oE ' x=[0-9.-]+' | head -1 | cut -d= -f2)
  y=$(printf '%s' "$line" | grep -oE ' y=[0-9.-]+' | head -1 | cut -d= -f2)
  w=$(printf '%s' "$line" | grep -oE ' w=[0-9.-]+' | head -1 | cut -d= -f2)
  h=$(printf '%s' "$line" | grep -oE ' h=[0-9.-]+' | head -1 | cut -d= -f2)
  awk -v x="$x" -v y="$y" -v w="$w" -v h="$h" 'BEGIN { printf "%d %d\n", int(x + w/2), int(y + h/2) }'
}

godtap() { # <el 标签> <文档片段> <标签名>
  local coords cx cy
  coords=$(rect_of "$1" "$2") || { note "  【失败】读不到 $1 的矩形（$3）"; return 1; }
  cx=$(printf '%s' "$coords" | cut -d' ' -f1)
  cy=$(printf '%s' "$coords" | cut -d' ' -f2)
  case "$cx:$cy" in 0:0) note "  【失败】$1 矩形是 (0,0)（$3）"; return 1 ;; esac
  cli "/worldbox view godtap $cx $cy"
}

rects() { # 发一次矩形探针，等新的 RECT-END 落进日志（云端软渲染帧慢，固定 sleep 不稳）
  local before after i
  before=$(log_text | grep -ac 'RECT-END' || true)
  vb_cmd '/worldbox ui rects' >/dev/null 2>&1 || true
  for i in 1 2 3 4 5 6 7 8 9 10; do
    sleep 0.5
    after=$(log_text | grep -ac 'RECT-END' || true)
    [ "${after:-0}" -gt "${before:-0}" ] && return 0
  done
  note "  【警告】RECT 探针 5 秒内没出新块"
  return 1
}

snap() { # <段名>
  {
    echo ""
    echo "### $1"
    log_text | grep -a -E '\[god-msg\]|\[god-fail\]|\[god-collapse\]|\[god-tap\]|god panel ' | tail -40
    log_wide | grep -a 'HUD-FONT' | tail -40
    echo "--- rects"
    rect_block | grep -a -E 'RECT-BEGIN|RECT-VIEW doc=worldbox/hud/(status|god|panel)\.html|el=wb-chip:|el=#god |el=#god-msg|el=wb-god-btn:god-collapse|el=wb-god-cell:god-cell-sculpt-(raise|undo)|el=#god-cats|el=#god-grid|el=#god-settings|el=#god-slot-|el=wb-row:sel-row|el=wb-sel-more:'
  } >> "$READINGS"
}

select_city() { # 用 TAB（客户端本地选中）逼出选中面板；等 sel-row 有尺寸才算就位
  local i
  for i in 1 2 3 4 5 6; do
    vb_post /api/input/key '{"key":"TAB"}' >/dev/null 2>&1 || true
    sleep 1.5
    rects
    if rect_block | grep -aE 'el=wb-row:sel-row-happiness .* w=[1-9]' >/dev/null; then
      note "  TAB 第 $i 次：选中面板就位（sel-row-happiness 有宽度）"
      return 0
    fi
  done
  note "  【警告】TAB 六次没把选中面板逼出来"
  return 1
}

run_segment() { # <标签> <选项文件绝对路径> <物理W> <物理H> <逻辑W> <逻辑H> <世界名> <轻重：full|lite>
  local tag="$1" opts="$2" phw="$3" phh="$4" gw="$5" gh="$6" world="$7" mode="${8:-full}"
  note "== $tag ${phw}x${phh} + guiScale → 逻辑 ${gw}x${gh} =="
  restart_for_window "$tag" "$opts" "$phw" "$phh" "$gw" "$gh"
  enter_sandbox "$world"
  sleep 5
  cli '/worldbox view force overview' >/dev/null 2>&1 || true
  # Item 409：旧场景默认假设面板摊开；显式钉住，断言不放宽。
  cli '/worldbox view godpin on' >/dev/null 2>&1 || true
  sleep 3
  select_city || true
  rects
  snap "$tag-base"
  SC=$(grep -E '^guiScale:' "$RUN_DIR/options.txt" 2>/dev/null | head -1 | cut -d: -f2 | tr -d '[:space:]')
  note "  $tag guiScale=${SC:-?} 逻辑=${gw}x${gh}"
  shot_valid "v4-status-$tag-base.png"

  note "== $tag V2：点 #god-collapse 收起来 =="
  godtap 'wb-god-btn:god-collapse' 'god.html' collapse || true
  sleep 1.5
  rects
  shot_valid "v2-$tag-collapsed.png"
  snap "$tag-collapse"
  godtap 'wb-god-btn:god-collapse' 'god.html' expand || true
  sleep 1.5
  if [ "$mode" = "lite" ]; then
    return 0
  fi

  note "== $tag V1：近景点「进攻」格进瞄准态，再切俯瞰按世界点开火 → 必然失败 =="
  srv '/worldbox sim city list' >/dev/null 2>&1 || true
  sleep 2
  CITY_LINE=$(log_text | grep -a "sim city: #" | tail -1)
  note "  城行：${CITY_LINE:-（没有 sim city 行）}"
  # 快捷栏顺序是「最近用过」动态排的，从面板 dump 的 ids= 里取 order.attack 的实际格号，别写死。
  # 面板 dump 的 ids= 后面还跟着其它字段，只取 ids= 这一段，再按逗号拆成逐格。
  SLOT_ORDER=$(log_wide | grep -a "上帝面板 " | tail -1 | grep -oE 'ids=[A-Za-z_.,]+' | tail -1 | sed 's/^ids=//')
  SLOT_IDX=-1
  i=0
  for a in ${SLOT_ORDER//,/ }; do
    if [ "$a" = "order.attack" ]; then SLOT_IDX=$i; break; fi
    i=$((i+1))
  done
  if [ "$SLOT_IDX" -lt 0 ]; then SLOT_IDX=6; note "  【警告】面板 dump 里没找到 order.attack，退回第 6 格"; fi
  note "  order.attack 在第 $SLOT_IDX 格（顺序：$SLOT_ORDER）"
  sleep 2
  cli '/worldbox view force near' >/dev/null 2>&1 || true
  sleep 4
  rects
  shot_valid "v1-$tag-before.png"
  snap "$tag-near-before"
  # Item 299 起，点快捷栏格只「进瞄准态」（GodPanel.tap → GodAim.arm），不执行动作；
  # 第二下再点同一格也只是重新 arm，等不到 [god-fail]。所以这里走 299 的真实开火路径：
  #   近景点一下 → [god-tap] full=0 且 armed → 切回俯瞰（debugTapButton 的手势门只在俯瞰放行）
  #   → 把注入光标钉到空白世界点 → /worldbox view aim tap 0 → GodAim.fire 按光标射线发包
  # 失败与落点无关：服务端 order.attack 按选中的城 #1（驻军 2 < 出兵下限 5）判，坐标只决定射线落点。
  note "  近景：点快捷栏第 $SLOT_IDX 格 order.attack 一下进瞄准态（本局城 #1 驻军只有 2，少于出兵下限 5 → 必然失败），再切俯瞰按世界点开火"
  godtap "#god-slot-$SLOT_IDX" 'god.html' slot6 || true
  sleep 1.2
  cli '/worldbox view force overview' >/dev/null 2>&1 || true
  # Item 409：旧场景默认假设面板摊开；显式钉住，断言不放宽。
  cli '/worldbox view godpin on' >/dev/null 2>&1 || true
  sleep 3
  # 落点候选：先按 HUD 矩形避开取一个空白点（同 god-aim.sh 的取法），再加几个固定候选兜底。
  rects
  PICK=$(rect_block | awk -v gw="$gw" -v gh="$gh" '
      / el=/ {
          x = -1; y = -1; bw = 0; bh = 0;
          for (i = 1; i <= NF; i++) {
              if ($i ~ /^x=/) x = substr($i, 3) + 0;
              else if ($i ~ /^y=/) y = substr($i, 3) + 0;
              else if ($i ~ /^w=/) bw = substr($i, 3) + 0;
              else if ($i ~ /^h=/) bh = substr($i, 3) + 0;
          }
          if (x < 0 || y < 0 || bw <= 0 || bh <= 0) next;
          n++; bx[n] = x; by[n] = y; bw_[n] = bw; bh_[n] = bh;
      }
      END {
          split("52 62 72 82 92 102 112", ys, " ");
          split("3 2 4 1 5", xs, " ");
          margin = 6;
          for (iy = 1; iy <= 7; iy++) {
              for (ix = 1; ix <= 5; ix++) {
                  px = gw * xs[ix] / 6 + 0;
                  py = ys[iy] + 0;
                  ok = 1;
                  for (i = 1; i <= n; i++) {
                      if (px >= bx[i] - margin && px <= bx[i] + bw_[i] + margin &&
                          py >= by[i] - margin && py <= by[i] + bh_[i] + margin) { ok = 0; break; }
                  }
                  if (ok) { printf "%d %d\n", px, py; exit; }
              }
          }
      }')
  CANDS=()
  [ -n "${PICK:-}" ] && CANDS+=("$PICK")
  CANDS+=("$((gw / 2)) $((gh / 2))" "$((gw / 2)) $((gh * 3 / 5))" "$((gw * 2 / 5)) $((gh / 2))" "$((gw * 3 / 5)) $((gh / 2))" "$((gw / 2)) $((gh * 2 / 5))")
  FIRE_BEFORE=$(log_text | grep -ac '瞄准 落点=.* 已发' || true)
  FIRED=0
  for P in "${CANDS[@]}"; do
    PX=${P%% *}
    PY=${P##* }
    cli "/worldbox view aim cursor $PX $PY" >/dev/null 2>&1 || true
    sleep 0.6
    cli "/worldbox view aim tap 0 $PX $PY" >/dev/null 2>&1 || true
    sleep 0.8
    FIRE_NOW=$(log_text | grep -ac '瞄准 落点=.* 已发' || true)
    if [ "${FIRE_NOW:-0}" -gt "${FIRE_BEFORE:-0}" ]; then
      FIRED=1
      note "  开火落点 GUI=($PX,$PY) 已发（aim tap 走 GodAim.fire 那条射线）"
      break
    fi
    note "  候选 ($PX,$PY) 射线没打到地面，换下一个"
  done
  [ "$FIRED" = "1" ] || note "  【失败】所有候选落点都没发出动作包（射线没打到地面）"
  cli '/worldbox view aim cursor off' >/dev/null 2>&1 || true
  sleep 0.4
  shot "v1-$tag-after.png"
  for i in $(seq 1 20); do
    sleep 1
    log_text | grep -aq "\[god-fail\] id=god-slot-$SLOT_IDX ticks=0" && break
  done
  snap "$tag-near-after"
}

# tier C 的 options 在运行时从 A 档改 guiScale（仓库里没有 854x480 + scale2 的副本）
sed -E 's/^guiScale:.*/guiScale:2/' "$HERE/options-854x480-scale1.txt" > "$ROOT/options-854x480-scale2.txt"

run_segment 854x480 "$HERE/options-854x480-scale1.txt" 854 480 854 480 "item295-a" full
run_segment 640x360 "$HERE/options-1280x720-scale2.txt" 1280 720 640 360 "item295-b" full
run_segment 427x240 "$ROOT/options-854x480-scale2.txt" 854 480 427 240 "item295-c" lite

note "== 产物 =="
ls -l "$OUT" | tee -a "$READINGS"
echo "读数：$READINGS"
exit 0
