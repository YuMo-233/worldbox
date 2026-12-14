#!/usr/bin/env bash
# item 262（50 条 UI 小毛病打包）的云端取证场景：一次跑完能上云的几条判据。
#
# 能上云的只有「交互逻辑 / 几何尺寸」，观感（配色、居中）归本机人眼。所以本脚本只做两件事：
#   1. 按键 / 点击 / 指令驱动界面，把产品自己打的日志逼出来；
#   2. 用 /worldbox ui rects 的 RECT 读数当几何支点（不读像素）。
#
# item 对应：
#   item1 图层行走语言键      → grep "[map-layer] hud="，zh 必须还是「王国色（默认）」原字符
#   item2 暂停不重复说        → grep "[worldbox] 状态条"，暂停时 速度=已暂停 且阶段里没有「暂停」
#   item2 倒计时取整          → 同一行的 倒计时= 必须是整数（没有小数点）
#   item3 Tab 切城镜头跟过去  → grep "[worldbox] Tab 切城 镜头跟到"，玩家坐标 == 城坐标
#   item4 倍速芯片可点        → tap #chip-speed 中心 → grep "[worldbox] 倍速芯片点击"，速度真变了
#   item5 HUD 关掉给提示      → /worldbox ui hud off → grep "[worldbox] HUD 关掉 → 已提示怎么开回来"
#   item6 界面开着按键有反馈  → J 开设置页 → TAB → grep "[worldbox] 界面开着 键=258"
#   item7/8/9 尺寸与落点      → RECT 读数（缩放 1 下 GUI 坐标就是逻辑屏像素）
#
# 坐标：/api/input/tap 吃 GUI 缩放坐标。prep-item262.sh 把 guiScale 钉成 1，
# 所以 RECT 里的坐标可以直接当 tap 坐标用。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=../../lib.sh
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item262}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/item262}"
RESULT="${VB_OUT_DIR:-build}/item262-readings.txt"
RECT_RAW="${VB_OUT_DIR:-build}/item262-rects.txt"
mkdir -p "$OUT" "${VB_OUT_DIR:-build}"
: >"$RESULT"
: >"$RECT_RAW"

note() { echo "$*" | tee -a "$RESULT"; }
cli() { local r; r=$(vb_cmd "$1"); note "> $1 => $r"; }
srv() { local r; r=$(vb_server_cmd "$1"); note "> $1 => $r"; }
shot() { vb_shot "$1" >/dev/null && note "  图 $1 ($(wc -c <"$1" 2>/dev/null || echo 0) 字节)"; }

log_text() {
  if iconv -f UTF-8 -t UTF-8 "$VB_RUN_LOG" >/dev/null 2>&1; then cat "$VB_RUN_LOG"
  else iconv -f GBK -t UTF-8 "$VB_RUN_LOG" 2>/dev/null || cat "$VB_RUN_LOG"; fi
}
wait_log() { # pattern [秒]
  local i=0 limit=$(( ${2:-60} * 2 ))
  while [ "$i" -lt "$limit" ]; do
    log_text | grep -aq "$1" && return 0
    sleep 0.5; i=$((i + 1))
  done
  return 1
}

# RECT 探针：/worldbox ui rects 一次打一整套 RECT-BEGIN…RECT-END。
# 先走 cli（客户端指令表），不行再走 srv（服务端转发给玩家），跟 eventlog-i18n.sh 同一套路。
dump_rects() { # 标签
  local tag="$1" found=0 i
  cli '/worldbox ui rects' >/dev/null 2>&1 || true
  for ((i = 0; i < 20; i++)); do
    log_text | grep -aq 'RECT-END' && { found=1; break; }
    sleep 0.5
  done
  if [ "$found" -eq 0 ]; then
    srv '/worldbox ui rects' >/dev/null 2>&1 || true
    for ((i = 0; i < 20; i++)); do
      log_text | grep -aq 'RECT-END' && { found=1; break; }
      sleep 0.5
    done
  fi
  {
    echo "== RECT $tag =="
    log_text | grep -aE 'RECT-BEGIN|RECT-VIEW|RECT doc=|RECT-PLATES|RECT-END'
  } >>"$RECT_RAW"
  note "  RECT[$tag] 行 $(log_text | grep -ac 'RECT doc=' || true) 条，RECT-END=$found"
}

rect_of() { # el → "x y w h"
  local line
  line=$(log_text | grep -a 'RECT doc=' | grep -aF "el=$1 " | tail -1)
  [ -n "$line" ] || return 1
  echo "$line" | sed -n 's/.*x=\([-0-9.]*\) y=\([-0-9.]*\) w=\([-0-9.]*\) h=\([-0-9.]*\).*/\1 \2 \3 \4/p'
}
tap_rect() { # el
  local r
  r=$(rect_of "$1") || { note "  【跳过】$1 没有 RECT 读数，点不了"; return 1; }
  set -- $r
  local cx cy
  cx=$(python3 -c "print(round($1 + $3 / 2))")
  cy=$(python3 -c "print(round($2 + $4 / 2))")
  note "  tap $el@($cx,$cy)（rect=$r）=> $(vb_post /api/input/tap "{\"x\":$cx,\"y\":$cy}" 2>&1 | tr -d '\n')"
}

note "== 0. 开一局三人沙盘（缩放 1，语言 = ${1:-默认}） =="
vb_wait_client 120 >/dev/null 2>&1 || note "  【警告】等客户端超时"
VB_HTTP_TIMEOUT=300 vb_post /api/game/create "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}" >/dev/null 2>&1 || true
sleep 2
srv '/execute as @a at @s run worldbox enter'
srv '/worldbox setup start'
srv "/worldbox setup three $SEED"
srv '/worldbox setup go'
srv '/execute as @a at @s run tp @s ~ ~10 ~ 0 30'
sleep 3
srv '/worldbox game status'
shot "$OUT/10-hud.png"

note "== 1. 图层行文案（item1）+ 状态条（item2） =="
dump_rects after-go

note "== 2. 暂停 / 恢复：状态条不重复说暂停、倒计时取整（item2） =="
srv '/worldbox speed 0'
sleep 2
shot "$OUT/11-paused.png"
srv '/worldbox speed 2'

note "== 3. Tab 切城，镜头跟过去（item3） =="
vb_post /api/input/key '{"key":"TAB"}' >/dev/null 2>&1 || note "  【注意】TAB 注入失败"
sleep 2
vb_post /api/input/key '{"key":"TAB"}' >/dev/null 2>&1 || true
sleep 2
shot "$OUT/12-tab-camera.png"

note "== 4. 倍速芯片可点（item4） =="
dump_rects before-tap
tap_rect '#chip-speed' || true
sleep 2
dump_rects after-tap
shot "$OUT/13-speed-tap.png"

note "== 5. HUD 关掉给一行怎么开回来（item5） =="
srv '/worldbox ui hud off'
sleep 2
shot "$OUT/14-hud-off.png"
srv '/worldbox ui hud on'
sleep 2

note "== 6. 界面开着时按键有反馈（item6） =="
vb_post /api/input/key '{"key":"J"}' >/dev/null 2>&1 || true
sleep 3
shot "$OUT/15-setup-screen.png"
vb_post /api/input/key '{"key":"TAB"}' >/dev/null 2>&1 || true
sleep 2
vb_post /api/input/key '{"key":"ESCAPE"}' >/dev/null 2>&1 || true
sleep 2

note "== 7/8. 缩放 1 下的尺寸与放置框落点（item7/8） =="
srv '/worldbox view place aui on'
srv '/worldbox view place click 0 0'
sleep 2
srv '/worldbox view place info'
dump_rects place-open
shot "$OUT/16-place-confirm.png"
srv '/worldbox view place cancel'
sleep 1

note "== 附：整屏（人眼看观感，判据不读像素） =="
shot "$OUT/17-full.png"
note "读数落 $RESULT；RECT 落 $RECT_RAW"
