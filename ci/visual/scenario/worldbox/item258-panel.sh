#!/usr/bin/env bash
# item 258 云端取证场景：默认城市面板的四行决策指标（幸福 / 科技 / 等级 / 疆域）+ 行首 PNG 图标。
#
# 能上云的只有「几何 + 元素存在 + 图标加载成功」；配色观感归本机人眼。所以本脚本只做三件事：
#   1. 起一局三人沙盘、选一座城，把面板逼出来；
#   2. /worldbox ui panelscroll 把面板滚到底（预算只装得下 4 条行，四行在折线以下），
#      产品自己打 PANEL-SCROLL / PANEL-ROW / PANEL-ICON 读数；
#   3. /worldbox ui rects 打一整套 RECT，再拍一张整屏图存盘（判据不读像素）。
#
# 窗口与 GUI 档位由 prep-item258-*.sh 钉死：854×480@guiScale1 与 1280×720@guiScale1，
# 两者逻辑高 480 / 720 都 ≥ 400，不会命中「小视口折叠档」（否则四行会被折进 +N 角标）。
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
WORLD="${VB_WORLD_NAME:-item258}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/item258}"
RESULT="${VB_OUT_DIR:-build}/item258-readings.txt"
RECT_RAW="${VB_OUT_DIR:-build}/item258-rects.txt"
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

# RECT 探针：/worldbox ui rects 一次打一整套 RECT-BEGIN…RECT-END。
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
    log_text | grep -aE 'RECT-BEGIN|RECT-VIEW|RECT doc=|RECT-END'
  } >>"$RECT_RAW"
  note "  RECT[$tag] 已落 $RECT_RAW（RECT-END=$found）"
}

note "== 0. 开一局三人沙盘（窗口与 GUI 档位由 prep 钉死） =="
vb_wait_client 120 >/dev/null 2>&1 || note "  【警告】等客户端超时"
VB_HTTP_TIMEOUT=300 vb_post /api/game/create "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}" >/dev/null 2>&1 || true
sleep 2
srv '/execute as @a at @s run worldbox enter'
srv '/worldbox setup start'
srv "/worldbox setup three $SEED"
srv '/worldbox setup go'
srv '/execute as @a at @s run tp @s ~ ~10 ~ 0 30'
sleep 8
shot "$OUT/10-hud.png"

note "== 1. 切到城市，把面板逼出来 =="
# 为什么用 TAB 而不是 /worldbox ui select：后者是服务端指令，走 console 执行时回执是
# 「command timed out after 10s」，选中的城市快照没送到面板，四行全是占位「-」、行盒 0×0。
# TAB 走客户端 SimClientState.select（纯本地切换，下一帧面板就刷新），item262 也用它。
vb_post /api/input/key '{"key":"TAB"}' >/dev/null 2>&1 || note "  【注意】TAB 注入失败"
sleep 2
vb_post /api/input/key '{"key":"TAB"}' >/dev/null 2>&1 || true
sleep 2
# 等面板真拿到城市数据：sel-row 行盒宽度 > 0 才算选中（否则是空面板 0×0）。
ready=0
for ((i = 0; i < 20; i++)); do
  cli '/worldbox ui rects' >/dev/null 2>&1 || true
  if log_text | grep -aE 'el=wb-row:sel-row-happiness .* w=[1-9]' >/dev/null; then
    ready=1
    break
  fi
  # 没就位就再 TAB 一下换下一座城（最多补两次，别乱跳太远）
  if [ "$i" -eq 4 ] || [ "$i" -eq 9 ]; then
    vb_post /api/input/key '{"key":"TAB"}' >/dev/null 2>&1 || true
  fi
  sleep 1
done
note "  面板就绪=$ready（1=sel-row 有尺寸）"
sleep 1
shot "$OUT/20-panel-top.png"

note "== 2. 面板滚到底（四行决策指标在折线以下），产品打 PANEL-* 读数 =="
cli '/worldbox ui panelscroll'
sleep 2
log_text | grep -aE "PANEL-SCROLL|PANEL-ROW|PANEL-ICON" | tee -a "$RESULT"

note "== 3. 几何读数 + 整屏图（判据不读像素） =="
dump_rects after-scroll
shot "$OUT/30-panel-bottom.png"

note "读数落 $RESULT；RECT 落 $RECT_RAW"
