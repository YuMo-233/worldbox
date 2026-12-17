#!/usr/bin/env bash
# Item 298（指挥入口与文案）的云端取证场景：HUD 控制条 + 设置页两张读数卡。
#
# 只做两件事：点真按钮把产品日志逼出来、用 DOM 框/文本当支点。判据不读像素。
#
#   HUD 控制条（状态条下方，pointer-events:none，命中由 AuiHud 自算包围盒）
#     点击走 mcadb 的注入钩子（AiscaffoldBridge 挂在 HUD 侧，与上帝面板同一条路，返回 mode=hook），
#     坐标取 RECT 读数的格子中心；这一步不补发指令，状态变化全部来自那一次注入点击。
#     ctl-speed-8  → 日志「控制条 速度点击 目标=8」+ 状态条行「速度=8 倍」
#     ctl-year     → 日志「控制条 快进一年」，天数往前跳 360
#     ctl-dur      → 日志「时长 剩=… 总天=…」，设置页口径 20 年 = 7200 天（4× 约 60 分钟）
#   设置页两张新卡
#     #card-duration / #detail-duration / #duration-now：总时长与「还剩多少」
#     #card-aiWar：占位骨架（按钮置灰，不进可点清单）
#
# 坐标：prep 把 guiScale 钉成 1，RECT 里的坐标直接可以当 /api/input/tap 的坐标用。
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
WORLD="${VB_WORLD_NAME:-item298}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/item298}"
RESULT="${VB_OUT_DIR:-build}/item298-readings.txt"
RECT_RAW="${VB_OUT_DIR:-build}/item298-rects.txt"
AUI_PY="$HERE/../../aui_dom.py"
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
    log_text | grep -aE 'RECT-BEGIN|RECT doc=|RECT-END'
  } >>"$RECT_RAW"
  note "  RECT[$tag] 行 $(log_text | grep -ac 'RECT doc=' || true) 条，RECT-END=$found"
}

rect_of() { # el → "x y w h"
  local line
  line=$(log_text | grep -a 'RECT doc=' | grep -aF "el=$1 " | tail -1)
  [ -n "$line" ] || return 1
  echo "$line" | sed -n 's/.*x=\([-0-9.]*\) y=\([-0-9.]*\) w=\([-0-9.]*\) h=\([-0-9.]*\).*/\1 \2 \3 \4/p'
}

ctl_line() { # 一行：el=x y w h；命中失败也写一行，门禁算 FAIL
  local el="$1" r
  r=$(rect_of "$el") || { note "  ctl $el = 缺失（没这一格的 RECT 读数）"; return 1; }
  note "  ctl $el = $r"
}

tap_rect() { # el
  local el="$1" r
  # 记住选择器：下面 set -- $r 会把 $1 换成矩形的第一个数，日志里就认不出点的是哪一格了。
  r=$(rect_of "$el") || { note "  【跳过】$el 没有 RECT 读数，点不了"; return 1; }
  set -- $r
  local cx cy
  cx=$(python3 -c "print(round($1 + $3 / 2))")
  cy=$(python3 -c "print(round($2 + $4 / 2))")
  note "  tap $el@($cx,$cy)（rect=$r）=> $(vb_post /api/input/tap "{\"x\":$cx,\"y\":$cy}" 2>&1 | tr -d '\n')"
}

dom_box() { # <tag> <选择器>
  local tag="$1" selector="$2" out rc
  out=$(python3 "$AUI_PY" borderbox "$selector" 2>&1); rc=$?
  out=$(printf '%s' "$out" | tr '\n' ' ')
  case "$rc:$out" in
    0:*) note "  $tag 框 $selector $out" ;;
    *) note "  $tag 框 $selector 没抓到（退出码 $rc）：$out" ;;
  esac
}
dom_text() { # <tag> <选择器>
  local tag="$1" selector="$2" out rc
  out=$(python3 "$AUI_PY" text "$selector" 2>&1); rc=$?
  out=$(printf '%s' "$out" | tr '\n' ' ')
  case "$rc:$out" in
    0:*) note "  $tag 文本 $selector $out" ;;
    *) note "  $tag 文本 $selector 没读到（退出码 $rc）：$out" ;;
  esac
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
shot "$OUT/01-hud.png"

note "== 1. HUD 控制条：读数 + 四类命中框都在 =="
dump_rects after-go
for el in \#ctl \#ctl-speed-0 \#ctl-speed-1 \#ctl-speed-2 \#ctl-speed-4 \#ctl-speed-8 \#ctl-year \#ctl-dur \#ctl-hint; do
  ctl_line "$el" || true
done
log_text | grep -aF '[worldbox] 时长' | tail -1 | sed 's/^/  时长行 /;s/$/\n/' | tr -d '\n' | tee -a "$RESULT"
note ""

note "== 2. 点 8×：速度真变了 =="
tap_rect '#ctl-speed-8' || true
sleep 3
log_text | grep -a '控制条 速度点击' | tail -1 | sed 's/^/  /;s/$/\n/' | tr -d '\n' | tee -a "$RESULT"
note ""
log_text | grep -aF '[worldbox] 状态条' | tail -1 | sed 's/^/  状态条 /;s/$/\n/' | tr -d '\n' | tee -a "$RESULT"
note ""
log_text | grep -aF '[worldbox] 时长' | tail -1 | sed 's/^/  时长行(8x) /;s/$/\n/' | tr -d '\n' | tee -a "$RESULT"
note ""
shot "$OUT/02-speed8.png"

note "== 3. 点 +1 年：天数往前跳 360 =="
log_text | grep -aF '[worldbox] 时长' | tail -1 | sed -n 's/.*当前天=\([0-9]*\).*/  快进前 天=\1/p' | tee -a "$RESULT"
tap_rect '#ctl-year' || true
# 跳年那 360 天是排队按 8× 速率推的（实测 15 秒只走完约 150 天），等它推完再读数；
# 这一步不补发跳年指令，天数变化全部来自那一次点击。
# 等完立刻点暂停：读数从此冻住，判据看到的差值不会因为读日志那一刻还在跑而多算。
sleep 40
tap_rect '#ctl-speed-0' || true
sleep 3
log_text | grep -a '控制条 速度点击' | tail -1 | sed 's/^/  /;s/$/\n/' | tr -d '\n' | tee -a "$RESULT"
note ""
log_text | grep -a '控制条 快进一年' | tail -1 | sed 's/^/  /;s/$/\n/' | tr -d '\n' | tee -a "$RESULT"
note ""
log_text | grep -aF '[worldbox] 时长' | tail -1 | sed -n 's/.*当前天=\([0-9]*\).*/  快进后 天=\1/p' | tee -a "$RESULT"
shot "$OUT/03-year.png"

note "== 4. 回到 4×（后面的设置页读数按 4× 折算） =="
tap_rect '#ctl-speed-4' || true
sleep 3

note "== 5. 设置页两张新卡（J 开页；DOM 框 + 文本，不认像素） =="
note "  投 J => $(vb_post /api/input/key '{"key":"J"}' 2>&1 | tr -d '\n')"
sleep 4
dom_box 01 '#setup'
dom_box 01d '#card-duration'
dom_box 01a '#card-aiWar'
dom_text 01t '#title-duration'
dom_text 01v '#detail-duration'
dom_text 01n '#duration-now'
dom_text 01w '#title-aiWar'
dom_text 01p '#detail-aiWar'
log_text | grep -aF '[worldbox] 时长卡' | tail -1 | sed 's/^/  /;s/$/\n/' | tr -d '\n' | tee -a "$RESULT"
note ""
log_text | grep -a 'setup-layout card-' | tail -4 | sed 's/^/  /;s/$/\n/' | tr -d '\n' | tee -a "$RESULT"
note ""
shot "$OUT/04-setup-cards.png"

note "== 附：整屏（人眼看观感，判据不读像素） =="
vb_post /api/input/key '{"key":"ESCAPE"}' >/dev/null 2>&1 || true
sleep 2
shot "$OUT/05-full.png"
note "读数落 $RESULT；RECT 落 $RECT_RAW"
