#!/usr/bin/env bash
# 工单 worldbox-place-confirm-fix 云端场景：放置确认框观感修复（A/B/C）+ 三连取图（D）。
#
# 序列：
#   进沙盘 → setup start（手动开局、暂停、进选点）→ 点合法落点（中心偏 20~60 格）
#   → tap 确定（城数 0→1）→ 拍「确认后 N+1」
#   → 再点一次地面（旧行为下客户端仍出预览+确认框，服务端拒）→ 此时第一座城的名牌已在屏上
#     → /worldbox ui rects 取数 → 断言 G-PCF-03/04/05 → 拍「确认框」
#   → cancel 收掉预览 → travel 到这座城 → 拍「近景房子与名牌」。
#
# 为什么确认框那张要在「投过部落之后」拍：确认框只在选点阶段出现，而城的名牌要有城才出现；
# 一人一局只准投一次部落（SetupService.placeTribe 的 hasPlaced），所以「有城 + 确认框同屏」
# 只能落在这个「客户端还让点、服务端已经拒」的窗口里 —— 上一轮 look-04 那张也是这么来的。
#
# 坐标口径：
#   - 「确定rect=(x,y,w,h)」与 RECT- 行的 x/y/w/h 都是 GUI 逻辑坐标；tap 直接喂 rect 中心。
#
# 断言全部读日志（RECT- 探针），不读像素；图只落盘不回看。脚本不判红：结论交主控，只记实得值。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=../../lib.sh
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-place-look}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/place-look}"
RESULT="${VB_OUT_DIR:-build}/place-look-assertions.txt"
RECT_FILE="${VB_OUT_DIR:-build}/place-look-rects.txt"
mkdir -p "$OUT" "${VB_OUT_DIR:-build}"
: >"$RESULT"

# 有效帧重拍：VB_STATS_PY 指向 png_stats.py，只有绝对路径才启用
STATS_PY="${VB_LIB_DIR:-$HERE/../../}/png_stats.py"
case "$STATS_PY" in /*|[A-Za-z]:*) VB_STATS_PY="$STATS_PY" ;; esac

VERDICT=0
note() { echo "$1" | tee -a "$RESULT"; }
assert_eq() { # name actual expected
  if [ "$2" = "$3" ]; then note "PASS $1 实得=$2 期望=$3"
  else note "FAIL $1 实得=$2 期望=$3"; VERDICT=1; fi
}
assert_num() { # name actual op limit   op ∈ <= >= =
  local ok
  ok=$(awk -v a="$2" -v b="$3" -v op="$4" \
    'BEGIN{ if (op=="<=") r=(a<=b); else if (op==">=") r=(a>=b); else if (op=="=") r=(a==b); else r=0; print r?1:0 }')
  if [ "$ok" = 1 ]; then note "PASS $1 实得=$2 $4 $3"
  else note "FAIL $1 实得=$2 $4 $3"; VERDICT=1; fi
}

frame_nonblack() {
  local py=python3 img="$1"
  command -v "$py" >/dev/null 2>&1 || py=python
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
      [ "$attempt" = 3 ] && { note "【采样失败】$1：重拍 3 次仍带黑带"; return 0; }
      sleep 3; vb_shot "$1" >/dev/null; attempt=$((attempt + 1))
    done
  fi
}

log_reply() { echo "> $1 => $2"; case "$2" in *'"ok":false'*) note "  【非 ok】";; esac; }
srv() { local r; r=$(vb_server_cmd "$1"); log_reply "$1" "$r"; }
cli() { local r; r=$(vb_cmd "$1"); log_reply "$1" "$r"; }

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
  note "  读数 line1：${PLACE_LINE:-（无）}"
  note "  读数 line2：${RECT_LINE:-（无）}"
}
field() { echo "$1" | grep -oE "$2=[^ ]+" | head -1 | cut -d= -f2-; }
cities() { field "$PLACE_LINE" 城数; }
preview() { field "$PLACE_LINE" 预览; }
legal() { field "$PLACE_LINE" 合法; }

# tap「确定」或「取消」：rect 中心直接喂（GUI 坐标；脚手架 intOf 只收整数，四舍五入成整像素）
tap_button() {
  local label="$1" rect x y w h cx cy scale
  if [ "$label" = confirm ]; then label=确定; else label=取消; fi
  rect=$(echo "$RECT_LINE" | grep -oE "${label}rect=\([0-9.]+,[0-9.]+,[0-9.]+,[0-9.]+\)" | head -1)
  if [ -z "$rect" ]; then note "【失败】读不到 ${label}rect：$RECT_LINE"; VERDICT=1; return 1; fi
  cx=$(echo "$rect" | awk -F'[(,)]' '{printf "%d", ($2+$4/2)+0.5}')
  cy=$(echo "$rect" | awk -F'[(,)]' '{printf "%d", ($3+$5/2)+0.5}')
  read -r x y w h <<<"$(echo "$rect" | tr -d '()' | tr ',' ' ')"
  scale=$(echo "$RECT_LINE" | grep -oE 'guiScale=[0-9.]+' | cut -d= -f2)
  note "  tap ${label} rect=($x,$y,$w,$h) 中心GUI=($cx,$cy) guiScale=${scale:-未知}"
  local resp
  resp=$(vb_post /api/input/tap "{\"x\":$cx,\"y\":$cy}")
  note "    tap 返回：$resp"
  sleep 1
}

# 单击地面出预览：先吃探针给的「建议落点」，再吃候选格（都在中心 512,512 偏 20~60 格的合法带）
click_to_preview() {
  local pairs x z
  pairs=$(log_text | grep -a "建议落点=" | tail -1 | grep -oE '建议落点=\([0-9-]+,[0-9-]+\)' | tr -dc '0-9,-' | tr ',' ' ')
  [ -z "$pairs" ] && pairs="536 512 560 512 512 536 488 512 552 552 472 472 544 520 480 528"
  local arr=($pairs) i
  for ((i = 0; i + 1 < ${#arr[@]}; i += 2)); do
    x=${arr[i]}; z=${arr[i + 1]}
    cli "/worldbox view place click $x $z" >/dev/null
    sleep 0.6
    place_info
    if [ "$(preview)" = 是 ] && [ "$(legal)" = 是 ]; then
      note "  预览就绪 落点=($x,$z)（离中心 $(awk -v x="$x" -v z="$z" 'BEGIN{printf "%.0f", sqrt((x-512)^2+(z-512)^2)}') 格）"
      return 0
    fi
  done
  note "【失败】扫完候选格仍没有合法预览"
  VERDICT=1
  return 1
}

# /worldbox ui rects：把 RECT- 行落到文件，门禁全在这份读数上取数
log_rects() {
  log_text | grep -aE 'RECT-BEGIN|RECT-VIEW|RECT doc=|RECT-PLATE' >"$RECT_FILE"
  sleep 0.3
}
rect_field() { # 精确子串 字段
  grep -a -F -- "$1" "$RECT_FILE" | tail -1 | grep -oE "$2=[0-9.]+" | head -1 | cut -d= -f2
}

# 等第一座城的名牌真的上屏（G-PCF-04 需要「名牌与确认框同屏」的构造）
wait_plates() {
  local i n
  for i in $(seq 1 30); do
    log_rects
    n=$(grep -ac "RECT-PLATE " "$RECT_FILE")
    [ "$n" -gt 0 ] && return 0
    sleep 2
  done
  return 1
}

overlap() { # ax ay aw ah bx by bw bh → 1 表示相交（边贴边不算）
  awk -v ax="$1" -v ay="$2" -v aw="$3" -v ah="$4" \
      -v bx="$5" -v by="$6" -v bw="$7" -v bh="$8" \
    'BEGIN{print (ax < bx+bw && bx < ax+aw && ay < by+bh && by < ay+ah) ? 1 : 0}'
}

echo "== 进世界 seed=$SEED =="
VB_HTTP_TIMEOUT=300 vb_post /api/game/create "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}" >/dev/null
sleep 12
srv '/gamerule fallDamage false'
srv '/execute as @a at @s run worldbox enter'
sleep 10   # 相机过渡期间选择不生效，llvmpipe 下再放宽
srv '/worldbox setup start'
sleep 2
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'

for i in 1 2 3 4 5; do place_info; [ "$(field "$PLACE_LINE" 选点)" = 是 ] && break; sleep 1; done
assert_eq "选点模式开启" "$(field "$PLACE_LINE" 选点)" "是"
BASE=$(cities)
note "  起始城数=$BASE"

echo "== 投第一座城：tap 确定 → 城数 N+1 =="
click_to_preview || true
tap_button confirm || true
place_info
if [ "$(cities)" = "$BASE" ]; then
  note "  第一次 tap 没生效，按风险条再点一次（仍失败即产品 bug，不改断言）"
  tap_button confirm || true
  place_info
fi
assert_eq "确定后城数+1" "$(cities)" "$((BASE + 1))"
assert_eq "确定后预览=否" "$(preview)" "否"
echo "== 拍图 1/3：确认后的整幅（部落数 $BASE→$((BASE + 1))）=="
sleep 1
shot "$OUT/place-look-confirmed.png"

echo "== 再点一次地面：确认框与第一座城的名牌同屏（取数 + 拍确认框）=="
click_to_preview || true
wait_plates && note "  名牌已上屏" || note "  【注意】30 轮没等到名牌，G-PCF-04 只能拿空表"
log_rects

# --- 门禁取数 ---
VIEW_LINE=$(grep -a "RECT-VIEW" "$RECT_FILE" | head -1)
VW=$(printf '%s' "$VIEW_LINE" | grep -oE 'vw=[0-9.]+' | cut -d= -f2)
VH=$(printf '%s' "$VIEW_LINE" | grep -oE 'vh=[0-9.]+' | cut -d= -f2)
note "  视口：vw=$VW vh=$VH"
PX=$(rect_field "el=#place " x); PY=$(rect_field "el=#place " y)
PW=$(rect_field "el=#place " w); PH=$(rect_field "el=#place " h)
HX=$(rect_field "el=#place-hint " x); HY=$(rect_field "el=#place-hint " y)
HW=$(rect_field "el=#place-hint " w); HH=$(rect_field "el=#place-hint " h)
TX=$(rect_field "el=#place-tip " x); TY=$(rect_field "el=#place-tip " y)
TW=$(rect_field "el=#place-tip " w); TH=$(rect_field "el=#place-tip " h)
note "  确认框 #place=($PX,$PY,$PW,$PH)"
note "  提示   #place-hint=($HX,$HY,$HW,$HH)"
note "  说明   #place-tip=($TX,$TY,$TW,$TH)"

echo "== 断言 G-PCF-03：底框宽 ≤ 视口宽−16、提示文本宽 ≤ 底框宽−4 =="
if [ -z "$PW" ]; then
  note "FAIL G-PCF-03 读不到 #place 矩形（见 $RECT_FILE）"
  VERDICT=1
else
  MAXW=$(awk -v v="$VW" 'BEGIN{printf "%.1f", v-16}')
  assert_num "底框宽 ≤ 视口宽−16" "$PW" "$MAXW" "<="
  assert_num "提示文本宽 ≤ 底框宽−4" "$HW" "$(awk -v v="$PW" 'BEGIN{printf "%.1f", v-4}')" "<="
  assert_num "提示左缘不越出底框" "$HX" "$PX" ">="
  assert_num "提示右缘不越出底框" "$(awk -v a="$HX" -v b="$HW" 'BEGIN{printf "%.1f", a+b}')" \
    "$(awk -v c="$PX" -v d="$PW" 'BEGIN{printf "%.1f", c+d}')" "<="
  assert_num "提示下缘不越出底框" "$(awk -v a="$HY" -v b="$HH" 'BEGIN{printf "%.1f", a+b}')" \
    "$(awk -v c="$PY" -v d="$PH" 'BEGIN{printf "%.1f", c+d}')" "<="
fi

echo "== 断言 G-PCF-04：确认框与城市名牌屏幕矩形无交叠 =="
PLATE_N=$(grep -ac "RECT-PLATE " "$RECT_FILE")
note "  名牌块数=$PLATE_N"
if [ "$PLATE_N" -eq 0 ]; then
  note "FAIL G-PCF-04 名牌块数为 0（要「名牌与确认框同屏」的构造）"
  VERDICT=1
else
  grep -a "RECT-PLATE " "$RECT_FILE" | while IFS= read -r line; do
    pname=$(printf '%s' "$line" | grep -oE 'name=[^ ]+' | cut -d= -f2)
    lx=$(printf '%s' "$line" | grep -oE ' x=[0-9.]+' | cut -d= -f2)
    ly=$(printf '%s' "$line" | grep -oE ' y=[0-9.]+' | cut -d= -f2)
    lw=$(printf '%s' "$line" | grep -oE ' w=[0-9.]+' | cut -d= -f2)
    lh=$(printf '%s' "$line" | grep -oE ' h=[0-9.]+' | cut -d= -f2)
    hit=$(overlap "$PX" "$PY" "$PW" "$PH" "$lx" "$ly" "$lw" "$lh")
    note "  名牌 $pname 矩形=($lx,$ly,$lw,$lh) 与确认框相交=$hit"
    if [ "$hit" = 1 ]; then note "FAIL G-PCF-04 名牌 $pname 压住确认框"; else note "PASS G-PCF-04 名牌 $pname 不压确认框"; fi
  done
fi

echo "== 断言 G-PCF-05：yumoai 引擎提示宽 ≤ 视口宽−16、与面板不重叠 =="
YHX=$(rect_field "el=#ya-hud-hint " x); YHY=$(rect_field "el=#ya-hud-hint " y)
YHW=$(rect_field "el=#ya-hud-hint " w); YHH=$(rect_field "el=#ya-hud-hint " h)
note "  引擎提示 #ya-hud-hint=($YHX,$YHY,$YHW,$YHH)"
note "  引擎提示底框 #ya-hud-panel=($(rect_field "el=#ya-hud-panel " x),$(rect_field "el=#ya-hud-panel " y),$(rect_field "el=#ya-hud-panel " w),$(rect_field "el=#ya-hud-panel " h))"
if [ -z "$YHW" ]; then
  note "FAIL G-PCF-05 读不到 #ya-hud-hint 矩形（云端应有引擎提示横幅，见工单 C 条）"
  VERDICT=1
else
  assert_num "引擎提示宽 ≤ 视口宽−16" "$YHW" "$(awk -v v="$VW" 'BEGIN{printf "%.1f", v-16}')" "<="
  assert_num "引擎提示右缘不超视口" "$(awk -v a="$YHX" -v b="$YHW" 'BEGIN{printf "%.1f", a+b}')" "$VW" "<="
  for sel in "#selpanel" "#panel"; do
    sx=$(rect_field "el=$sel " x); sy=$(rect_field "el=$sel " y)
    sw=$(rect_field "el=$sel " w); sh=$(rect_field "el=$sel " h)
    if [ -z "$sw" ]; then note "  $sel 本帧没有矩形（面板未显示，只记读数）"; continue; fi
    hit=$(overlap "$YHX" "$YHY" "$YHW" "$YHH" "$sx" "$sy" "$sw" "$sh")
    note "  $sel=($sx,$sy,$sw,$sh) 与引擎提示相交=$hit"
    assert_num "引擎提示与 $sel 无交叠" "$hit" 0 "="
  done
fi

echo "== 拍图 2/3：确认框（落点坐标 / 两个按钮 / 部数）=="
shot "$OUT/place-look-confirm.png"

echo "== travel 到这座城，拍近景（房子 + 名牌）=="
cli '/worldbox view place cancel' >/dev/null
sleep 1
srv '/worldbox travel' >/dev/null
sleep 1
# nearest = 离玩家最近且不在脚下的城；一局只有刚投的那座，直接过去，不用解析 id
srv '/worldbox travel nearest'
sleep 8
log_rects
echo "  近景名牌块数=$(grep -ac "RECT-PLATE " "$RECT_FILE")"
shot "$OUT/place-look-house.png"

echo "== 断言汇总（ verdict=$VERDICT ）=="
cat "$RESULT"
exit 0