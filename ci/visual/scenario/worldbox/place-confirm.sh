#!/usr/bin/env bash
# Item 140 云端场景：放置确认/取消按钮点得中（属「UI 交互逻辑」档，断言全读游戏状态，不读像素）。
#
# 序列（spec: cloud-scene-place-confirm.md）：
#   进世界 → 进沙盘（等相机过渡，2 秒不能省）→ /worldbox setup start 推进选点
#   → 单击地面出预览（城数不变）→ tap 取消（城数不变、预览消失）→ 再单击仍出预览
#   → tap 确定（城数 +1、预览消失）→ 重复确认（投过部落后应进不了选点）。
#   取消轮必须在城数=0 时做：补丁生效后城数=1 再点地面不会出预览（「扫完候选格仍没有合法预览」）。
#
# 坐标系：
#   - /worldbox view place info 的「放置按钮 来源=… 确定rect=(x,y,w,h)」是 GUI 逻辑坐标（DOM 包围盒）。
#   - /api/input/tap 吃 GUI 缩放坐标（脚手架 CursorControl 注释：/api/input/cursor 那套才是物理像素）。
#     所以 rect 中心直接喂 tap；guiScale 只用于交叉核对，一律从读数里取，绝不写死 2。
#
# 风险：真按钮在 guiScale>=2 下从没被真实鼠标点过（138 门禁一直走命令口）。
#   tap 不生效先查坐标系，再点一次；两次都不行就是产品 bug，报主控，不许改断言凑绿。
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
WORLD="${VB_WORLD_NAME:-place-confirm}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/place-confirm}"
# 有效帧重拍：VB_STATS_PY 指向 png_stats.py，只有绝对路径才启用
STATS_PY="${VB_LIB_DIR:-$HERE/../../}/png_stats.py"
case "$STATS_PY" in /*|[A-Za-z]:*) VB_STATS_PY="$STATS_PY" ;; esac
mkdir -p "$OUT"
RESULT="${VB_OUT_DIR:-build}/place-confirm-assertions.txt"
: >"$RESULT"

frame_nonblack() {
  local py=python3 img="$1"
  command -v "$py" >/dev/null 2>&1 || py=python
  # Git Bash 下 HERE 是 /c/...，Windows python 打不开，要换 Windows 路径；云端没有 cygpath 就原样
  if command -v cygpath >/dev/null 2>&1; then
    VB_STATS_PY=$(cygpath -w "$VB_STATS_PY"); img=$(cygpath -w "$img")
  fi
  "$py" "$VB_STATS_PY" "$img" | sed -n 's/.*nonblack=\([0-9.]*\).*/\1/p'
}
shot() {
  vb_shot "$1" >/dev/null
  if [ -n "${VB_STATS_PY:-}" ]; then
    local attempt=1 ratio
    while [ "$attempt" -le 3 ]; do
      ratio=$(frame_nonblack "$1")
      printf '%s\t%s\t%s\n' "$(basename "$1")" "$attempt" "$ratio" >>"${VB_OUT_DIR:-build}/resample.tsv"
      awk -v r="$ratio" 'BEGIN{exit !(r+0 >= 0.99)}' && return 0
      [ "$attempt" = 3 ] && { echo "【采样失败】$1：重拍 3 次仍带黑带（记采样失败，不算门禁红）"; return 0; }
      sleep 3; vb_shot "$1" >/dev/null; attempt=$((attempt + 1))
    done
  fi
}
log_reply() { echo "> $1 => $2"; case "$2" in *'"ok":false'*) echo "  【非 ok】";; esac; }
srv() { local r; r=$(vb_server_cmd "$1"); log_reply "$1" "$r"; }
cli() { local r; r=$(vb_cmd "$1"); log_reply "$1" "$r"; }

# 客户端日志统一成 UTF-8 再读（本机 stdout 是 GBK，云端本来就是 UTF-8）
log_text() {
  if iconv -f UTF-8 -t UTF-8 "$VB_RUN_LOG" >/dev/null 2>&1; then cat "$VB_RUN_LOG"
  else iconv -f GBK -t UTF-8 "$VB_RUN_LOG" 2>/dev/null || cat "$VB_RUN_LOG"; fi
}
PLACE_LINE=""
RECT_LINE=""
place_info() {
  vb_cmd '/worldbox view place info' >/dev/null
  sleep 0.8
  PLACE_LINE=$(log_text | grep -a "放置 选点=" | tail -1 | sed 's/^.*\[worldbox\] //')
  RECT_LINE=$(log_text | grep -a "放置按钮 来源=" | tail -1 | sed 's/^.*\[worldbox\] //')
  echo "  读数 $PLACE_LINE"
  echo "  读数 $RECT_LINE"
}
field() { echo "$1" | grep -oE "$2=[^ ]+" | head -1 | cut -d= -f2-; }
cities() { field "$PLACE_LINE" 城数; }
preview() { field "$PLACE_LINE" 预览; }
legal() { field "$PLACE_LINE" 合法; }

VERDICT=0
assert_eq() { # name actual expected
  if [ "$2" = "$3" ]; then echo "PASS $1 实得=$2 期望=$3" | tee -a "$RESULT"
  else echo "FAIL $1 实得=$2 期望=$3" | tee -a "$RESULT"; VERDICT=1; fi
}

# 点「确定」或「取消」：从探针 rect 算中心，GUI 坐标直接 tap
tap_button() { # confirm|cancel
  local label x y w h cx cy scale
  if [ "$1" = confirm ]; then label=确定; else label=取消; fi
  # rect 是 GUI 缩放坐标、可能带小数（AUI 量出来是 CSS px）：中心直接算，不取整也不乘 guiScale
  local rect
  rect=$(echo "$RECT_LINE" | grep -oE "${label}rect=\([0-9.]+,[0-9.]+,[0-9.]+,[0-9.]+\)" | head -1)
  if [ -z "$rect" ]; then echo "【失败】读不到 ${label}rect：$RECT_LINE" | tee -a "$RESULT"; VERDICT=1; return 1; fi
  # 坑：脚手架 intOf 只收整数（{"x":185.5} 会被拒 "param x must be int, got number"），
  # 中心四舍五入成整像素再发；小数只留在日志里。
  cx=$(echo "$rect" | awk -F'[(,)]' '{printf "%d", ($2+$4/2)+0.5}')
  cy=$(echo "$rect" | awk -F'[(,)]' '{printf "%d", ($3+$5/2)+0.5}')
  read -r x y w h <<<"$(echo "$rect" | tr -d '()' | tr ',' ' ')"
  # gui=/物理=/guiScale= 三项只当日志留痕：tap 吃 GUI 缩放坐标，rect 中心直接用，不做任何换算
  scale=$(echo "$RECT_LINE" | grep -oE 'guiScale=[0-9.]+' | cut -d= -f2)
  echo "  tap ${label} rect=($x,$y,$w,$h) 中心GUI=($cx,$cy) guiScale=${scale:-未知} 来源=$(field "$RECT_LINE" 来源)"
  local resp
  resp=$(vb_post /api/input/tap "{\"x\":$cx,\"y\":$cy}")
  # 诊断：tap 返回里有 mode=hook|world|screen（hook=模组钩子吃掉；world=钩子没接走
  # 走了世界点击——两种来源就是「钩子被问到没吃到」和「钩子没被问到」的分界），别再丢掉
  echo "    tap 返回：$resp"
  sleep 1
}

# 单击地面出预览：优先用探针给的「建议落点」，没有就扫候选格（8 格步长对齐采样格）
click_to_preview() {
  local pairs x z
  pairs=$(log_text | grep -a "建议落点=" | tail -1 | grep -oE '建议落点=\([0-9-]+,[0-9-]+\)' | tr -dc '0-9,-' | tr ',' ' ')
  [ -z "$pairs" ] && pairs="512 512 520 512 504 512 512 520 512 504 528 528 496 496 536 512 480 480"
  local arr=($pairs) i
  for ((i = 0; i + 1 < ${#arr[@]}; i += 2)); do
    x=${arr[i]}; z=${arr[i + 1]}
    cli "/worldbox view place click $x $z" >/dev/null
    sleep 0.6
    place_info
    if [ "$(preview)" = 是 ] && [ "$(legal)" = 是 ]; then echo "  预览就绪 落点=($x,$z)"; return 0; fi
  done
  echo "【失败】扫完候选格仍没有合法预览" | tee -a "$RESULT"
  return 1
}

echo "== 进世界 seed=$SEED =="
VB_HTTP_TIMEOUT=300 vb_post /api/game/create "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}" >/dev/null
sleep 12
srv '/gamerule fallDamage false'
srv '/execute as @a at @s run worldbox enter'
sleep 10   # 相机过渡期间选择不生效，这 2 秒不能省，llvmpipe 下再放宽
srv '/worldbox setup start'
sleep 2
# setup/sim 会把速度改回去，冻时间必须在这之后
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'

for i in 1 2 3 4 5; do place_info; [ "$(field "$PLACE_LINE" 选点)" = 是 ] && break; sleep 1; done
assert_eq "选点模式开启" "$(field "$PLACE_LINE" 选点)" "是"
BASE=$(cities)
echo "  起始城数=$BASE"

echo "== 断言 1：单击地面只出预览不建城 =="
click_to_preview || VERDICT=1
assert_eq "单击后预览=是" "$(preview)" "是"
assert_eq "单击后城数不变" "$(cities)" "$BASE"
shot "$OUT/place-preview.png"

echo "== 断言 3：tap 取消 → 城数不变、预览消失（必须在城数=0 时做） =="
# 断言 1 已单击出预览，这里直接取消；取消后再单击一次，确认还能出预览
MID=$(cities)
tap_button cancel || VERDICT=1
place_info
assert_eq "取消后城数不变" "$(cities)" "$MID"
assert_eq "取消后预览=否" "$(preview)" "否"
click_to_preview || VERDICT=1
assert_eq "再次单击后预览=是" "$(preview)" "是"
shot "$OUT/place-cancelled.png"

echo "== 断言 2：tap 确定 → 城数 +1、预览消失 =="
tap_button confirm || VERDICT=1
place_info
if [ "$(cities)" = "$BASE" ]; then
  echo "  第一次 tap 没生效，按风险条再点一次（仍失败即产品 bug，不改断言）"
  tap_button confirm || true
  place_info
fi
assert_eq "确定后城数+1" "$(cities)" "$((BASE + 1))"
assert_eq "确定后预览=否" "$(preview)" "否"
# 诊断（主控要求）：tap 点了没反应时，抓 /api/screen/state 与客户端 [worldbox] 行一起看
echo "  诊断 /api/screen/state：$(vb_get /api/screen/state 2>/dev/null)"
shot "$OUT/place-confirmed.png"

echo "== 断言 4：重复确认（玩家已投过部落，补丁后应进不了选点） =="
# 背景：画面图标那条线要在 138 下轮修「玩家投过部落后客户端还让人预览/点确定」，
# 修法是服务端按玩家推 SetupGridPayload.off()。补丁生效后客户端连预览都进不去，
# place info 第二行的 确定rect/取消rect 应该不存在（而不只是点了没效果）。
# 本分支没有 hasPlaced 补丁，旧行为下这里会读到 预览=是 + rect 还在，照实记录，不改已有十一条。
MID=$(cities)
PLACE_BEFORE=$(log_text | grep -ac "放置确认 已发包")
click_to_preview || true
place_info
echo "  原文 line1：$PLACE_LINE"
echo "  原文 line2：$RECT_LINE"
assert_eq "重复确认-点击后预览=否" "$(preview)" "否"
assert_eq "重复确认-点击后城数不变" "$(cities)" "$MID"
assert_eq "重复确认-点击后无确定rect" "$(field "$RECT_LINE" 确定rect)" "(无)"
assert_eq "重复确认-点击后无取消rect" "$(field "$RECT_LINE" 取消rect)" "(无)"
# 旧行为 rect 还在时，按指令再 tap 一次同一来源的确定按钮；新行为没有 rect，跳过 tap
if [ "$(field "$RECT_LINE" 确定rect)" != "(无)" ]; then
  echo "  rect 仍在（旧行为），再 tap 一次确定（预期服务端拒，只看城数/预览与是否发包）"
  tap_button confirm || true
  place_info
  echo "  原文 line1：$PLACE_LINE"
  echo "  原文 line2：$RECT_LINE"
fi
PLACE_AFTER=$(log_text | grep -ac "放置确认 已发包")
echo "  客户端「放置确认 已发包」行数：点击前=$PLACE_BEFORE 之后=$PLACE_AFTER"
assert_eq "重复确认后预览=否" "$(preview)" "否"
assert_eq "重复确认后城数不变" "$(cities)" "$MID"
shot "$OUT/place-repeat-confirm.png"

echo "== 兜底来源：先 setup reset 再走一遍确定 =="
# 规则（服务端原文）：「你已经投过部落了，想重来请房主 /worldbox setup reset」——
# 一人只能投一次部落，所以兜底这一轮必须先 reset，否则「城数+1」永远不可能成立（场景设计坑，不是产品 bug）。
srv '/worldbox setup reset'
sleep 4
cli '/worldbox view place on'
sleep 2
place_info
echo "  reset 后城数=$(cities)（应 0，只打读数不判）"
cli '/worldbox view place aui off'
sleep 1
click_to_preview || VERDICT=1
place_info
assert_eq "强制后来源=兜底" "$(field "$RECT_LINE" 来源)" "兜底"
MID=$(cities)
tap_button confirm || VERDICT=1
place_info
if [ "$(cities)" = "$MID" ]; then
  echo "  兜底第一次 tap 没生效，再点一次"
  tap_button confirm || true
  place_info
fi
assert_eq "兜底确定后城数+1" "$(cities)" "$((MID + 1))"
assert_eq "兜底确定后预览=否" "$(preview)" "否"
shot "$OUT/place-confirmed-fallback.png"
cli '/worldbox view place aui on'

echo "== 断言汇总（ verdict=$VERDICT ）=="
cat "$RESULT"
# 不判红：读数交给主控，脚本只负责把每条断言的实际值写清楚
exit 0
