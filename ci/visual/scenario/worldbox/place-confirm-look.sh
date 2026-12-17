#!/usr/bin/env bash
# 工单 worldbox-place-confirm-fix 云端场景：放置确认框观感修复（A/B/C）+ 三连取图（D）。
#
# 序列：
#   进沙盘 → setup start（手动开局、暂停、进选点）→ 用 /worldbox settle 造一座「云起城」
#   （settle 不置 hasPlaced，选点态仍保留 → 城与确认框能同屏，这是 G-PCF-04 的构造前提）
#   → 落点自己钉（中心偏 50 格、离城 130 格：客户端的建议落点在 settle 后不刷新，靠不住）
#   → tp 到俯视机位（城的牌投到确认框那条横带，制造 B 条「盖名牌」的原始构造）
#   → 投一次 TAB（客户端选中路径）让左上城市信息 #panel 上屏（否则它按设计整块隐藏，
#     G-PCF-07 量不到「确认框压没压住城市信息」）
#   → 点合法落点出确认框 → /worldbox ui rects 取数 → 断言 G-PCF-03/04/04b/05/07/08 → 拍「确认框」
#   → tap 确定（城数 1→2，部落数 N→N+1）→ 拍「确认后」
#   → tp 到新城近景 → 拍「房子与名牌」。
#
# 坐标口径：
#   - 「确定rect=(x,y,w,h)」与 RECT- 行的 x/y/w/h 都是 GUI 逻辑坐标；tap 直接喂 rect 中心。
#   - tp 一律走 /execute as @a at @s run tp @s …，发两次（俯视段把 pitch 钉回 90，第一次会被吃掉）。
#
# 断言全部读日志（RECT- 探针 + 放置读数），不读像素；图只落盘不回看。脚本不判红：结论交主控，只记实得值。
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
WORLD="${VB_WORLD_NAME:-place-look}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/place-look}"
RESULT="${VB_OUT_DIR:-build}/place-look-assertions.txt"
RECT_FILE="${VB_OUT_DIR:-build}/place-look-rects.txt"
# dump 的原始全量（日志会堆积很多版），log_rects 再从里面挑「同一帧」的一版
RECT_RAW="${VB_OUT_DIR:-build}/place-look-rects-raw.txt"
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
# 断词门禁（G-PCF-08）的读数：/worldbox view place info 打出来的 WRAP-place-tip 行
WRAP_TIP_N=""
WRAP_TIP_LINES=""
place_info() {
  vb_cmd '/worldbox view place info' >/dev/null
  sleep 0.8
  PLACE_LINE=$(log_text | grep -a "放置 选点=" | tail -1 | sed 's/^.*\[worldbox\] //')
  RECT_LINE=$(log_text | grep -a "放置按钮 来源=" | tail -1 | sed 's/^.*\[worldbox\] //')
  # 换行读数：只认「最后一次 dump」的行（n= 给行数，i=k/n 给每一行）
  WRAP_TIP_N=$(log_text | grep -a "WRAP-place-tip n=" | tail -1 | sed 's/^.*n=//' | tr -dc '0-9')
  WRAP_TIP_LINES=""
  if [ -n "$WRAP_TIP_N" ] && [ "$WRAP_TIP_N" -gt 0 ] 2>/dev/null; then
    WRAP_TIP_LINES=$(log_text | grep -a "WRAP-place-tip i=" | sed 's/^.*text=//' | tail -n "$WRAP_TIP_N")
  fi
  note "  读数 line1：${PLACE_LINE:-（无）}"
  note "  读数 line2：${RECT_LINE:-（无）}"
}
field() { echo "$1" | grep -oE "$2=[^ ]+" | head -1 | cut -d= -f2-; }
cities() { field "$PLACE_LINE" 城数; }
polities() { field "$PLACE_LINE" 部落数; }
preview() { field "$PLACE_LINE" 预览; }
legal() { field "$PLACE_LINE" 合法; }

# 把玩家实体摆到指定机位（发两次，俯视段的锁会把 pitch 吃回去）；只用于取图，不改变游戏状态
tp_at() { # x y z yaw pitch
  srv "/execute as @a at @s run tp @s $1 $2 $3 $4 $5" >/dev/null
  sleep 1
  srv "/execute as @a at @s run tp @s $1 $2 $3 $4 $5" >/dev/null
  sleep 2
}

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

# 单击地面出预览：先吃探针给的「建议落点」，再吃候选格（中心 512,512 偏 20~60 格的合法带）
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
      PICK_X=$x; PICK_Z=$z
      return 0
    fi
  done
  note "【失败】扫完候选格仍没有合法预览"
  VERDICT=1
  return 1
}

# /worldbox ui rects：探针是客户端指令，必须显式发一次，RECT- 行才会进日志
log_rects() {
  cli '/worldbox ui rects' >/dev/null
  sleep 1
  log_text | grep -aE 'RECT-BEGIN|RECT-VIEW|RECT doc=|RECT-PLATE|RECT-PLATES' >"$RECT_RAW"
  # 一次 /ui rects 会在连续几帧里各打一版 dump，wait_plates 又反复喊，历史都堆在日志里。
  # 若按「最后一条匹配行」取数，#place 可能来自这一版、名牌来自另一版（甚至某一版压根没名牌），
  # 相交判定就自相矛盾。这里只留「最后一版同时含 #place 矩形与至少一块名牌」的 dump，
  # 之后所有 rect_field 都从这一版读，读数出自同一帧。
  awk '
    /RECT-BEGIN/ { if (plate && place) last = buf; buf = $0 "\n"; plate = 0; place = 0; next }
    { buf = buf $0 "\n" }
    /RECT-PLATE / { plate = 1 }
    /RECT doc=.*el=#place / { place = 1 }
    END { if (plate && place) last = buf; printf "%s", last }
  ' "$RECT_RAW" >"$RECT_FILE"
  echo "  取数版：日志里共 $(grep -ac 'RECT-BEGIN' "$RECT_RAW") 版 dump，取最后一版同时含 #place 矩形与名牌的"
}
rect_field() { # 精确子串 字段
  grep -a -F -- "$1" "$RECT_FILE" | tail -1 | grep -oE "$2=[0-9.]+" | head -1 | cut -d= -f2
}

# 等名牌真的上屏（G-PCF-04 需要「名牌与确认框同屏」的构造）
wait_plates() {
  local i n
  for i in $(seq 1 8); do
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

# 可选参数 --wide：换成 1536×864 + guiScale 2（GUI 768×432）再重启客户端，之后流程照旧。
# 默认 options 是 guiScale:0(auto) + 854×480 → GUI 427×240，是「最窄」档；这个档下
# #eventlog（贴左边、宽吃预算 140~176）与居中的确认框（左缘 = 视口宽/2 − 110）几何上必然相交。
# 只测窄档等于只测坏档：真机 1920×1080@2 的 GUI 是 960 宽，所以补一档宽窗口作观感对照。
WIDE=0
for arg in "$@"; do [ "$arg" = "--wide" ] && WIDE=1; done
if [ "$WIDE" = 1 ]; then
  RUN_DIR="${VB_RUN_DIR:-run}"
  LIBDIR="${VB_LIB_DIR:-$HERE/../..}"
  echo "== 换窗口 1536×864 + guiScale 2（GUI 768×432），重启客户端 =="
  mkdir -p "$RUN_DIR"
  cp "$HERE/options-1536x864-scale2.txt" "$RUN_DIR/options.txt"
  vb_set_options_lang "$LANG_CODE" "$RUN_DIR"
  grep -E '^(guiScale|overrideWidth|overrideHeight):' "$RUN_DIR/options.txt" | sed 's/^/  options.txt /'
  # 早窗口尺寸在 fml.toml 的 earlyWindow*，options 的 override* 只管运行期，两个都要写
  cfg="$RUN_DIR/config/fml.toml"; mkdir -p "$RUN_DIR/config"
  if [ -f "$cfg" ]; then
    sed -i -E "s/^earlyWindowWidth[[:space:]]*=.*/earlyWindowWidth = 1536/" "$cfg"
    sed -i -E "s/^earlyWindowHeight[[:space:]]*=.*/earlyWindowHeight = 864/" "$cfg"
    grep -q '^earlyWindowWidth' "$cfg" || printf 'earlyWindowWidth = 1536\n' >>"$cfg"
    grep -q '^earlyWindowHeight' "$cfg" || printf 'earlyWindowHeight = 864\n' >>"$cfg"
  else
    printf 'earlyWindowWidth = 1536\nearlyWindowHeight = 864\n' >"$cfg"
  fi
  unset VB_XVFB_PID   # client.sh stop 会顺着 VB_XVFB_PID 把 Xvfb 一起杀，宽档就没显示器了
  bash "$LIBDIR/client.sh" stop || true
  sleep 2
  bash "$LIBDIR/client.sh" start || echo "  【警告】客户端重启失败" >&2
  sleep 5
  note "  宽档重启完成，screen/state=$(vb_get /api/screen/state)"
fi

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

# 「建议落点」是「从中心往外扫第一个合法格」，先读出来当落点基准
SUGG=$(log_text | grep -a "建议落点=" | tail -1 | grep -oE '建议落点=\([0-9]+,[0-9]+\)' | tr -dc '0-9,' | tr ',' ' ')
SUG_X=${SUGG% *}; SUG_Z=${SUGG#* }
SUG_X=${SUG_X:-512}; SUG_Z=${SUG_Z:-512}
note "  起始建议落点=($SUG_X,$SUG_Z)"

echo "== 钉预览落点：中心偏 20~60 格（「建议落点」在 settle 后是旧栅格，不可信）=="
# 客户端栅格不会在 settle 后自动重推 → 建议落点一直指着城跟前的格子，点「确定」必被服务端
# 以「不可建立：离城 100 格太近」拒（实测 run 48183191976：客户端 合法=是，服务端日志 TOO_NEAR）。
# 所以落点自己钉：离世界中心 20~60 格，并且离城 ≥130 格。
PRE_X=556; PRE_Z=536

echo "== 造一座城（settle）：确认框与城名牌同屏的构造前提 =="
# settle 走控制台 + positioned：控制台有裁判权限（玩家未必是 op），坐标取「pos 指令源的位置」。
# 城放在机位正北 20 格：正交俯瞰下屏幕「上方」是 +z，北边的城投到确认框那条带里（B 条原始构造）。
# 城离预览落点固定 130 格（> settleMinDistance=100），地形不吃就顺次换西/东/南三个候选。
BASE=0
for off in "0 -130" "130 0" "-130 0" "0 130"; do
  set -- $off
  CITY_X=$((PRE_X + $1)); CITY_Z=$((PRE_Z + $2))
  # 先点一次读客户端栅格：合法=否 说明是水/陡坡（与服务端同一套 classify），别浪费一次 settle
  cli "/worldbox view place click $CITY_X $CITY_Z" >/dev/null
  sleep 0.5
  place_info
  if [ "$(legal)" != 是 ]; then note "  城位 ($CITY_X,$CITY_Z) 地形不吃（合法=$(legal)），换下一个"; continue; fi
  tp_at "$CITY_X" 140 "$CITY_Z" 0 90
  srv "/execute positioned $CITY_X 90 $CITY_Z run worldbox settle 云起城"
  sleep 3
  place_info
  BASE=$(cities); BASE=${BASE:-0}
  [ "$BASE" -ge 1 ] && break
  note "  城位 ($CITY_X,$CITY_Z) settle 没成，换下一个"
done
note "  settle 后城数=$BASE（城在 ($CITY_X,$CITY_Z)）"
if [ "$BASE" -lt 1 ]; then note "【失败】四个候选格都没settle 成城，G-PCF-04 的构造前提不成立"; VERDICT=1; fi

echo "== 让左上城市信息 #panel 上屏（G-PCF-07 的构造前提）=="
# #panel 有两道隐藏规则叠在一起（AuiHud.updateSelection 那条注释写得很明白）：
#   1) 没选中城/军队 → 整块不画（空面板只是噪音，还会跟事件日志上下叠）；
#   2) 右上角 #selpanel 在场 → 左上这套让位（item 98 / G163，同一时刻只留一套）。
# 所以光选中还不够：SimSyncService.Settings.panel 默认 true，一旦选中，#panel 就被规则 2 关成 display:none，
# 探针对 display:none 不打矩形，量不到「确认框压没压住城市信息」。这里先把 panel 关到 off 再选中。
# 选中靠投一次 TAB（/api/input/key）：走 SandboxInputHandler.onKey → SimSelectPayload 网络包，
# 不经指令层、也不经 mc.runCommand 那个「只在 sendSuccess 才回调」的 10 秒等待。
# 城号向模拟核心要（/worldbox sim city list，每座城一行「[worldbox] sim city: #N 名 国…」，取最后一行），
# 因为 TAB 循环按 id 升序取下一座，只有一座城时必中，但仍要能自证选中的是这座。
srv "/worldbox sim city list"
CITY_ID=$(log_text | grep -a 'sim city: #' | tail -1 | grep -oE '#[0-9]+' | head -1 | grep -oE '[0-9]+')
if [ -z "$CITY_ID" ]; then
  CITY_ID=$(log_text | grep -a "settle 成功：城 #" | tail -1 | grep -oE '城 #[0-9]+' | head -1 | grep -oE '[0-9]+')
fi
if [ -z "$CITY_ID" ]; then
  note "  【注意】日志里既没 sim city list 也没抓到 settle 城号：#panel 不会上屏，G-PCF-07 对 #panel 只能记 SKIP"
else
  srv "/worldbox ui panel off"
  srv "/worldbox ui status"
  # 选中走客户端那条：投一次 TAB，SandboxInputHandler.onKey 收到后调 select(kind,id)
  # → SimClientState.setLocalSelection + SimSelectPayload 网络包，不经指令层。
  # 为什么不用 /worldbox ui select：它经 mc.runCommand 的 10 秒回调，上一轮超时且服务端没留任何痕迹；
  # 走网络包这条不依赖指令解析，也就没有那个回调。
  TAB_RESP=$(vb_post /api/input/key '{"key":"TAB"}')
  note "  投 TAB 回包：$TAB_RESP"
  sleep 1
  srv "/worldbox ui status"
  TAB_STATUS=$(log_text | grep -a 'ui status' | tail -1 | sed 's/^.*\[worldbox\] //')
  note "  TAB 之后 ui status 回读：$TAB_STATUS"
  case "$TAB_STATUS" in
    *"selected=city:$CITY_ID"*) note "  TAB 选中生效（选中=city:$CITY_ID，左上城市信息 #panel 应当上屏）" ;;
    *)
      note "  TAB 没选中（投键回包 mode/inputReady 见上），退回 /worldbox ui select city:$CITY_ID 再试一次"
      srv "/worldbox ui select city:$CITY_ID"
      srv "/worldbox ui status"
      note "  退回之后 ui status 回读：$(log_text | grep -a 'ui status' | tail -1 | sed 's/^.*\[worldbox\] //')"
      ;;
  esac
  note "  sim city list 回读：$(log_text | grep -a 'sim city: #' | tail -1 | sed 's/^.*\[worldbox\] //')"
fi

echo "== 俯视机位：城市牌落在确认框那条横带（B 条原始构造）=="
tp_at "$CITY_X" 142 "$((CITY_Z + 20))" 0 90

echo "== 点钉好的合法落点出确认框 =="
cli "/worldbox view place click $PRE_X $PRE_Z" >/dev/null
sleep 0.8
place_info
if [ "$(preview)" = 是 ] && [ "$(legal)" = 是 ]; then
  PICK_X=$PRE_X; PICK_Z=$PRE_Z
  note "  预览就绪 落点=($PRE_X,$PRE_Z)（离中心 $(awk -v x="$PRE_X" -v z="$PRE_Z" 'BEGIN{printf "%.0f", sqrt((x-512)^2+(z-512)^2)}') 格、离城 $(awk -v x="$PRE_X" -v z="$PRE_Z" -v cx="$CITY_X" -v cz="$CITY_Z" 'BEGIN{printf "%.0f", sqrt((x-cx)^2+(z-cz)^2)}') 格）"
else
  note "【失败】钉的落点没出预览（预览=$(preview) 合法=$(legal)），改用建议落点扫"
  click_to_preview || true
fi
if [ -z "${PICK_X:-}" ]; then note "【失败】没出预览，后续断言按缺读数记"; VERDICT=1; fi

echo "== 断言 G-PCF-08：说明行按词换行（Right-click 不许从词中间断开）=="
# 读数口径：PlacementConfirmHud 每 tick 用 AUI 的 Text.wrap 取 #place-tip **真正排出来的行**，
# /worldbox view place info 把它们逐行打进日志（WRAP-place-tip i=k/n text=…）。
# 只认刚出的这一次预览读数：确定之后说明行会换成 tip_idle（本来就没有 Right-click），拿它判会假绿。
# 旧实现（word-break: break-all）把每个非 CJK 字符都当断点，行尾停在 Right-c；
# 只改 word-break 不动连字符断点的话，行尾会停在 Right-。两种都判红。
if [ "$(preview)" != 是 ]; then
  note "SKIP G-PCF-08 没进预览态（预览=$(preview)），没有 Right-click 那一行可判"
elif [ -z "$WRAP_TIP_N" ] || [ "$WRAP_TIP_N" -lt 1 ] 2>/dev/null; then
  note "FAIL G-PCF-08 读不到说明行换行读数（日志里没有 WRAP-place-tip n=≥1）：门禁断档，判红"
  VERDICT=1
else
  note "  读数 #place-tip 行数=$WRAP_TIP_N"
  while IFS= read -r wrap_line; do note "    | $wrap_line"; done <<<"$WRAP_TIP_LINES"
  TAILC=$(printf '%s\n' "$WRAP_TIP_LINES" | grep -c 'Right-c$' || true)
  HYPHC=$(printf '%s\n' "$WRAP_TIP_LINES" | grep -c -e '-$' || true)
  WHOLE=$(printf '%s\n' "$WRAP_TIP_LINES" | grep -c 'Right-click' || true)
  assert_num "（G-PCF-08a）没有一行停在 Right-c（词中间不许断）" "$TAILC" 0 "="
  assert_num "（G-PCF-08b）没有一行以连字符结尾（停在 Right- 也算断词）" "$HYPHC" 0 "="
  assert_num "（G-PCF-08c）至少一行含完整的 Right-click" "$WHOLE" 1 ">="
fi

echo "== 取数（G-PCF-03/04/05）+ 等名牌上屏 =="
wait_plates && note "  名牌已上屏" || note "  【注意】8 轮没等到名牌，G-PCF-04 只能拿空表"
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
# RECT_FILE 已被 log_rects 收敛成「同一帧的一版」dump，每块牌只出现一次，按行数算块数即可
# （旧版「/ui rects 连打两版 dump 导致同一块牌重复两行」的去重逻辑不再需要）。
PLATE_FILE="${VB_OUT_DIR:-build}/place-look-plates.txt"
grep -a "RECT-PLATE " "$RECT_FILE" >"$PLATE_FILE" || true
PLATE_N=$(grep -ac "RECT-PLATE " "$PLATE_FILE" || true)
note "  名牌块数=$PLATE_N（取数版里每块牌只出现一次）"
if [ "$PLATE_N" -eq 0 ]; then
  note "FAIL G-PCF-04 名牌块数为 0（要「名牌与确认框同屏」的构造）"
  VERDICT=1
else
  # 本循环要额外记「被确认框整块盖住」的牌数：循环体里写的变量出了子 shell 回不来，
  # 所以改成读文件（不用管道喂），并单独落一份计数文件。
  CVR_TMP="${VB_OUT_DIR:-build}/place-look-cover.txt"; : >"$CVR_TMP"
  while IFS= read -r line; do
    pname=$(printf '%s' "$line" | grep -oE 'name=[^ ]+' | cut -d= -f2)
    lx=$(printf '%s' "$line" | grep -oE ' x=[0-9.]+' | cut -d= -f2)
    ly=$(printf '%s' "$line" | grep -oE ' y=[0-9.]+' | cut -d= -f2)
    lw=$(printf '%s' "$line" | grep -oE ' w=[0-9.]+' | cut -d= -f2)
    lh=$(printf '%s' "$line" | grep -oE ' h=[0-9.]+' | cut -d= -f2)
    hit=$(overlap "$PX" "$PY" "$PW" "$PH" "$lx" "$ly" "$lw" "$lh")
    note "  名牌 $pname 矩形=($lx,$ly,$lw,$lh) 与确认框相交=$hit"
    if [ "$hit" = 1 ]; then note "FAIL G-PCF-04 名牌 $pname 压住确认框"; else note "PASS G-PCF-04 名牌 $pname 不压确认框"; fi
    # 「整块盖住」= 名牌四条边全在确认框内（是「相交」的子情形，单独记数方便报告）
    contain=$(awk -v ax="$PX" -v ay="$PY" -v aw="$PW" -v ah="$PH" \
                -v bx="$lx" -v by="$ly" -v bw="$lw" -v bh="$lh" \
      'BEGIN{ print (bx>=ax && by>=ay && bx+bw<=ax+aw && by+bh<=ay+ah) ? 1 : 0 }')
    [ "$contain" = 1 ] && printf '1\n' >>"$CVR_TMP"
  done <"${VB_OUT_DIR:-build}/place-look-plates.txt"
  CVR=$(grep -ac '^1$' "$CVR_TMP")
  rm -f "$CVR_TMP"
  note "  被确认框整块盖住的名牌数=$CVR / $PLATE_N"
  assert_num "（G-PCF-04b）没有名牌被确认框整块盖住" "$CVR" 0 "="
fi

echo "== 断言 G-PCF-07：确认框不被事件日志 / 左上城市信息面板压住、说明文字不溢出 =="
# Item 160 把事件日志从 #panel 上方挪到了它下面（top:calc(30px + --wb-ov-h)，hud.css 事件日志段），
# 两条观感读数都从 RECT- 探针里算，不靠人眼：确认框与这两块取相交，边贴边不算相交。
# 读不到矩形时显式记 SKIP 并写清原因（不拿「读不到」冒充通过）。
for el in "#eventlog" "#panel"; do
  ex=$(rect_field "el=$el " x); ey=$(rect_field "el=$el " y)
  ew=$(rect_field "el=$el " w); eh=$(rect_field "el=$el " h)
  if [ -z "$ew" ] || [ "$ew" = 0 ]; then
    note "SKIP G-PCF-07 $el 本帧没有矩形：面板未上屏（读不到包围盒），量不到与确认框的相交"
    continue
  fi
  note "  $el=($ex,$ey,$ew,$eh)"
  hit=$(overlap "$PX" "$PY" "$PW" "$PH" "$ex" "$ey" "$ew" "$eh")
  note "  $el 与 #place 相交=$hit"
  assert_num "确认框与 $el 无交叠（不被压住）" "$hit" 0 "="
  if [ "$hit" = 1 ] && [ "$el" = "#eventlog" ]; then
    # 相交就给出几何换算，别只留一个 FAIL 让人猜是不是云窗口太小：
    # #place 是居中定宽（left:50% + margin-left:-110px，宽 220，左缘 = 视口宽/2 − 110），
    # #eventlog 钉在左边（left:6，宽吃覆盖层预算：窄档实测 140 / 主档 176）。
    # 纵向已重叠的前提下，「不相交」等价于 GUI 视口宽 ≥ (事件日志右缘 + 110) × 2。
    need=$(awk -v r="$ex" -v w="$ew" 'BEGIN{printf "%d", ((r+w)+110)*2}')
    note "  几何换算：#eventlog 右缘=$(awk -v a="$ex" -v b="$ew" 'BEGIN{printf "%.1f", a+b}')，#place 左缘=视口宽/2−110；"
    note "           不相交需 GUI 视口宽 ≥ $need，本帧 vw=$VW → 窄视口下几何上必然相交（属视口档位，不是本单改出来的）"
  fi
done
# 说明行（#place-tip）：G-PCF-03 只量了提示行 #place-hint，这里补上说明行同一套「不越框」判据。
if [ -n "$TW" ]; then
  assert_num "说明文本宽 ≤ 底框宽−12" "$TW" "$(awk -v v="$PW" 'BEGIN{printf "%.1f", v-12}')" "<="
  assert_num "说明左缘不越出底框" "$TX" "$PX" ">="
  assert_num "说明右缘不越出底框" "$(awk -v a="$TX" -v b="$TW" 'BEGIN{printf "%.1f", a+b}')" \
    "$(awk -v c="$PX" -v d="$PW" 'BEGIN{printf "%.1f", c+d}')" "<="
  assert_num "说明下缘不越出底框" "$(awk -v a="$TY" -v b="$TH" 'BEGIN{printf "%.1f", a+b}')" \
    "$(awk -v c="$PY" -v d="$PH" 'BEGIN{printf "%.1f", c+d}')" "<="
else
  note "SKIP G-PCF-07 说明行文字不溢出：本帧读不到 #place-tip 矩形（说明行不在文档里）"
fi

echo "== 断言 G-PCF-05：yumoai 引擎提示不越出视口、不压世界面板 =="
YHX=$(rect_field "el=#ya-hud-hint " x); YHY=$(rect_field "el=#ya-hud-hint " y)
YHW=$(rect_field "el=#ya-hud-hint " w); YHH=$(rect_field "el=#ya-hud-hint " h)
YPX=$(rect_field "el=#ya-hud-panel " x); YPY=$(rect_field "el=#ya-hud-panel " y)
YPW=$(rect_field "el=#ya-hud-panel " w); YPH=$(rect_field "el=#ya-hud-panel " h)
note "  引擎提示 #ya-hud-hint=($YHX,$YHY,$YHW,$YHH)"
note "  引擎提示底框 #ya-hud-panel=($YPX,$YPY,$YPW,$YPH)"
# yumoai 1.1.8（master 5d121f7 升版）起 HUD 有「覆盖层形态」，提示行只在 compact / full 里存在：
#   chat.css:789  body.form-persistent-micro #ya-hud-hint { display: none }
# 形态由 OverlayBudget.budget(PERSISTENT, guiVw, guiVh) 定，固定高：22=micro / 52=compact / 104=full。
# 427×240（854×480 窗口 guiScale=2）落在 persistent-micro，提示行**按上游设计不画** ——
# 这不是本工单的缺陷，也不能拿「读不到矩形」直接判红；改成：先判形态，micro 时断言面板本体
# （在视口内、不压 #selpanel/#panel），并显式记 SKIP 说明提示行为什么不在。
YFORM=unknown
case "$YPH" in
  22.0|22) YFORM=micro ;;
  52.0|52) YFORM=compact ;;
  104.0|104) YFORM=full ;;
esac
note "  引擎提示形态=$YFORM（按 #ya-hud-panel 高判：22/52/104）"
if [ -z "$YHW" ] && [ "$YFORM" = micro ]; then
  note "SKIP 引擎提示行：yumoai 1.1.8 在 persistent-micro 形态按设计不画（chat.css:789），本帧只验面板本体"
  assert_num "引擎面板左缘不越视口" "$YPX" 0 ">="
  assert_num "引擎面板右缘不超视口" "$(awk -v a="$YPX" -v b="$YPW" 'BEGIN{printf "%.1f", a+b}')" "$VW" "<="
  assert_num "引擎面板下缘不超视口" "$(awk -v a="$YPY" -v b="$YPH" 'BEGIN{printf "%.1f", a+b}')" "$VH" "<="
  assert_num "引擎面板宽 ≤ 视口宽−16" "$YPW" "$(awk -v v="$VW" 'BEGIN{printf "%.1f", v-16}')" "<="
  for sel in "#selpanel" "#panel"; do
    sx=$(rect_field "el=$sel " x); sy=$(rect_field "el=$sel " y)
    sw=$(rect_field "el=$sel " w); sh=$(rect_field "el=$sel " h)
    if [ -z "$sw" ] || [ "$sw" = 0 ]; then note "  $sel 本帧没有矩形（面板未显示，只记读数）"; continue; fi
    hit=$(overlap "$YPX" "$YPY" "$YPW" "$YPH" "$sx" "$sy" "$sw" "$sh")
    note "  $sel=($sx,$sy,$sw,$sh) 与引擎面板相交=$hit"
    assert_num "引擎面板与 $sel 无交叠" "$hit" 0 "="
  done
elif [ -z "$YHW" ]; then
  note "FAIL G-PCF-05 读不到 #ya-hud-hint 矩形（形态=$YFORM，此形态下提示行应当存在，见工单 C 条）"
  VERDICT=1
else
  assert_num "引擎提示宽 ≤ 视口宽−16" "$YHW" "$(awk -v v="$VW" 'BEGIN{printf "%.1f", v-16}')" "<="
  assert_num "引擎提示右缘不超视口" "$(awk -v a="$YHX" -v b="$YHW" 'BEGIN{printf "%.1f", a+b}')" "$VW" "<="
  # 提示必须留在 yumoai 面板的正常流里（AUI 1.3.2 会把 overflow:hidden 祖先的所有后代压 mask，
  # 一旦 position:fixed 拆出去，paint 就被裁掉 → 截图里看不见；「在面板内」是那条规则的直接判据）
  if [ -n "$YPW" ]; then
    in_panel=$(awk -v hx="$YHX" -v hy="$YHY" -v hw="$YHW" -v hh="$YHH" \
                   -v px="$YPX" -v py="$YPY" -v pw="$YPW" -v ph="$YPH" \
      'BEGIN{ ok=(hx>=px-0.5 && hx+hw<=px+pw+0.5 && hy>=py-0.5 && hy+hh<=py+ph+0.5); print ok?1:0 }')
    assert_num "引擎提示整套在 yumoai 面板内（没脱离文档流）" "$in_panel" 1 "="
  else
    note "  【注意】读不到 #ya-hud-panel 矩形，跳过「提示在面板内」判定"
  fi
  for sel in "#selpanel" "#panel"; do
    sx=$(rect_field "el=$sel " x); sy=$(rect_field "el=$sel " y)
    sw=$(rect_field "el=$sel " w); sh=$(rect_field "el=$sel " h)
    if [ -z "$sw" ] || [ "$sw" = 0 ]; then note "  $sel 本帧没有矩形（面板未显示，只记读数）"; continue; fi
    hit=$(overlap "$YHX" "$YHY" "$YHW" "$YHH" "$sx" "$sy" "$sw" "$sh")
    note "  $sel=($sx,$sy,$sw,$sh) 与引擎提示相交=$hit"
    assert_num "引擎提示与 $sel 无交叠" "$hit" 0 "="
  done
fi


echo "== 拍图 1/3：确认框（落点坐标 / 两个按钮 / 部落数）=="
place_info
shot "$OUT/place-look-confirm.png"

echo "== 断言 G-PCF-05b：提示带的像素级证明（面板底与文字都真的画出来了）=="
# 上一轮只读 RECT、不读像素，漏掉了「矩形算得对但 paint 被父 mask 裁掉」这种情形；
# 这里在 hint 的矩形带里数两件事：底色 #0e1013 的占比（低=这条带里根本不是面板）、
# 以及与底色差 > 40 的像素数（小=底上没字）。两个一起才说明「提示真的可见」。
band_line() { # png gx gy gw gh → png_stats.py --band 的整行输出
  local img="$1" gx="$2" gy="$3" gw="$4" gh="$5"
  # 必须显式用**本仓库**的 png_stats.py：云端 VB_LIB_DIR 指脚手架副本
  # （$GITHUB_WORKSPACE/ci-visual/.github/visual/），那份没有 --band，传进去会
  # 把 "--band" 当文件路径报 FileNotFoundError（第一跑就是这么红的）。
  local py=python3
  command -v "$py" >/dev/null 2>&1 || py=python
  local stats="$HERE/../../png_stats.py"
  if command -v cygpath >/dev/null 2>&1; then stats=$(cygpath -w "$stats"); img=$(cygpath -w "$img"); fi
  "$py" "$stats" "$img" --band "$gx,$gy,$gw,$gh" --bg 14,16,19 --delta 40
}
band_field() { echo "$1" | grep -oE "$2=[0-9.]+" | head -1 | cut -d= -f2; }
if [ -n "$YHW" ] && [ -f "$HERE/../../png_stats.py" ]; then
  BRECT="$YHX $YHY $YHW $YHH"; BWHAT=提示带
elif [ "$YFORM" = micro ] && [ -n "$YPW" ] && [ -f "$HERE/../../png_stats.py" ]; then
  # micro 形态没提示行：退一步验面板本体——带里必须是 #0e1013 实底（面板真画出来了），
  # 不验文字像素（micro 只留图标/计数，字少，判文字像素会和字体渲染耦合）。
  BRECT="$YPX $YPY $YPW $YPH"; BWHAT=micro面板带
  note "  micro 形态：跳过提示行像素证明，改验面板本体底色"
fi
if [ -n "${BRECT:-}" ]; then
  BSCALE=$(echo "$RECT_LINE" | grep -oE 'guiScale=[0-9.]+' | cut -d= -f2)
  BSCALE=${BSCALE:-1}
  read -r RX RY RW RH <<<"$BRECT"
  BX=$(awk -v a="$RX" -v s="$BSCALE" 'BEGIN{printf "%.0f", a*s}')
  BY=$(awk -v a="$RY" -v s="$BSCALE" 'BEGIN{printf "%.0f", a*s}')
  BW=$(awk -v a="$RW" -v s="$BSCALE" 'BEGIN{printf "%.0f", a*s}')
  BH=$(awk -v a="$RH" -v s="$BSCALE" 'BEGIN{printf "%.0f", a*s}')
  BLINE=$(band_line "$OUT/place-look-confirm.png" "$BX" "$BY" "$BW" "$BH")
  note "  $BWHAT（物理像素）=($BX,$BY,$BW,$BH) guiScale=$BSCALE"
  note "  $BWHAT 读数：$BLINE"
  assert_num "$BWHAT 内底色 #0e1013 占比 ≥ 0.60（面板真画在这儿）" "$(band_field "$BLINE" bg_ratio)" 0.60 ">="
  if [ "$BWHAT" = 提示带 ]; then
    assert_num "提示带内与底色差>40 的像素数 ≥ 30（文字真画出来了）" "$(band_field "$BLINE" diff_gt)" 30 ">="
  else
    note "  SKIP micro 面板带的文字像素判据（micro 只有图标/计数，与字体渲染耦合）"
  fi
else
  note "FAIL G-PCF-05b 缺 rect 或 png_stats.py，没法做像素级证明"
  VERDICT=1
fi

echo "== tap 确定：城数 $BASE→$((BASE + 1)) =="
tap_button confirm || true
place_info
if [ "$(cities)" = "$BASE" ]; then
  note "  第一次 tap 没生效：重新点出同一个预览再点一次（仍失败即产品 bug，不改断言）"
  cli "/worldbox view place click ${PICK_X:-$PRE_X} ${PICK_Z:-$PRE_Z}" >/dev/null
  sleep 0.8
  place_info
  tap_button confirm || true
  place_info
fi
assert_eq "确定后城数+1" "$(cities)" "$((BASE + 1))"
assert_eq "确定后预览=否" "$(preview)" "否"
echo "== 拍图 2/3：确定后的整幅（城数 $BASE→$((BASE + 1))）=="
sleep 1
shot "$OUT/place-look-confirmed.png"

echo "== tp 到新城近景，拍图 3/3（房子 + 名牌）=="
# 机位在新城正南 25 格、俯角 45°：房子进画、城的牌落在中段（俯视段会吃一次 pitch，故 tp_at 发两次）
NEARX="${PICK_X:-$((SUG_X + 100))}"; NEARX="${NEARX:-612}"
NEARZ="${PICK_Z:-$SUG_Z}"; NEARZ="${NEARZ:-516}"
tp_at "$NEARX" 105 "$((NEARZ - 25))" 0 45
sleep 3
log_rects
echo "  近景名牌块数=$(grep -ac "RECT-PLATE " "$RECT_FILE")"
shot "$OUT/place-look-house.png"

echo "== 断言汇总（ verdict=$VERDICT ）=="
cat "$RESULT"
