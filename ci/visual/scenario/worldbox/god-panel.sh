#!/usr/bin/env bash
# Item 200 云端场景：上帝面板的「有权限常驻 / 没权限不显示 / 点一下真放出灾」。
#
# 判据不读像素，只读游戏状态与日志（UI 交互逻辑档）：
#   - 面板显隐读 `/worldbox godpanel` 的日志读数（来源=AUI / 无）与 god-hitbox 命中框日志；
#   - 「点下去真放出灾」读产品自己打的 `[worldbox] god panel disaster.fire → ok=true …`
#     那一行（GodActionService 每条动作都打一行，消息里带「点着 N 格」）。
#
# 权限怎么造：开局把上帝工具规则卡关成 false，于是「能不能用上帝工具」回到老门槛 op≥2，
#           然后 /op <玩家名> 与 /deop <玩家名> 各走一遍（名字从日志里取，/op 不吃 @a）。这样 hostUuid 快照走哪条路都不影响结果
#           （卡片开着时 allowed=host，deop 未必撤得掉；关着时 allowed=op，op/deop 是干净的开关）。
#
# 坐标：/api/input/tap 吃 GUI 缩放坐标（脚手架 CursorControl 那套才是物理像素），
#       god-hitbox 日志的 cx=/cy= 就是 GUI 坐标，中心直接喂 tap。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=../../lib.sh
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-god-panel}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/god-panel}"
RESULT="${VB_OUT_DIR:-build}/god-panel-readings.txt"
RESULT_DIR="$(dirname "$RESULT")"
STATS_PY="$HERE/../../png_stats.py"
CROP_PY="$HERE/../../crop_png.py"
mkdir -p "$OUT" "$RESULT_DIR"
: >"$RESULT"

frame_nonblack() {
  local py=python3 img="$1" stats="$STATS_PY"
  command -v "$py" >/dev/null 2>&1 || py=python
  # Git Bash 下 HERE 是 /c/...，Windows python 打不开，要换 Windows 路径；云端没有 cygpath 就原样
  if command -v cygpath >/dev/null 2>&1; then
    stats=$(cygpath -w "$stats"); img=$(cygpath -w "$img")
  fi
  "$py" "$stats" "$img" | sed -n 's/.*nonblack=\([0-9.]*\).*/\1/p'
}
shot() {
  vb_shot "$1" >/dev/null
  local attempt=1 ratio
  while [ "$attempt" -le 3 ]; do
    ratio=$(frame_nonblack "$1")
    printf '%s\t%s\t%s\n' "$(basename "$1")" "$attempt" "$ratio" >>"${VB_OUT_DIR:-build}/resample.tsv"
    awk -v r="$ratio" 'BEGIN{exit !(r+0 >= 0.99)}' && return 0
    [ "$attempt" = 3 ] && { echo "【采样失败】$1：重拍 3 次仍带黑带（记采样失败，不算门禁红）"; return 0; }
    sleep 3; vb_shot "$1" >/dev/null; attempt=$((attempt + 1))
  done
}
log_reply() { echo "> $1 => $2"; case "$2" in *'"ok":false'*) echo "  【非 ok】";; esac; }
srv() { local r; r=$(vb_server_cmd "$1"); log_reply "$1" "$r"; }
cli() { local r; r=$(vb_cmd "$1"); log_reply "$1" "$r"; }
note() { echo "$*" | tee -a "$RESULT"; }

# 客户端日志统一成 UTF-8 再读（本机 stdout 是 GBK，云端本来就是 UTF-8）
log_text() {
  if iconv -f UTF-8 -t UTF-8 "$VB_RUN_LOG" >/dev/null 2>&1; then cat "$VB_RUN_LOG"
  else iconv -f GBK -t UTF-8 "$VB_RUN_LOG" 2>/dev/null || cat "$VB_RUN_LOG"; fi
}
wait_log() { # pattern timeout秒
  local i=0 limit=$(( ${2:-60} * 2 ))
  while [ "$i" -lt "$limit" ]; do
    log_text | grep -aq "$1" && return 0
    sleep 0.5; i=$((i + 1))
  done
  return 1
}

# 面板读数：`/worldbox godpanel` 只写日志（客户端 execute 里打），读回最近一行
god_info() {
  cli '/worldbox godpanel' >/dev/null
  sleep 0.8
  log_text | grep -a "上帝面板 来源=" | tail -1 | sed 's/^.*\[worldbox\] //'
}
# 命中框：读最近一条 `god-hitbox <id> ... cx= cy=`，输出整数中心
god_hitbox() { # id -> "cx cy"
  local line cx cy
  line=$(log_text | grep -a "god-hitbox $1 " | tail -1)
  [ -z "$line" ] && return 1
  cx=$(echo "$line" | grep -oE 'cx=[0-9.-]+' | cut -d= -f2)
  cy=$(echo "$line" | grep -oE 'cy=[0-9.-]+' | cut -d= -f2)
  [ -z "$cx" ] && return 1
  [ -z "$cy" ] && return 1
  awk -v x="$cx" -v y="$cy" 'BEGIN { printf "%d %d\n", int(x + 0.5), int(y + 0.5) }'
}
tap_at() { # x y label
  local resp
  if [ -z "${1:-}" ] || [ -z "${2:-}" ]; then
    note "  【失败】tap $3 没有坐标（god-hitbox 日志里找不到）"; return 1
  fi
  resp=$(vb_post /api/input/tap "{\"x\":$1,\"y\":$2}")
  note "  tap $3 @($1,$2) 返回=$resp"
}
tap_elem() { # id label
  local cx cy
  if ! read -r cx cy <<<"$(god_hitbox "$1")"; then
    note "  【失败】日志里读不到 $1 的命中框（$2）"; return 1
  fi
  tap_at "$cx" "$cy" "$2"
}
gui_scale() {
  # /api/screen/state 的外层是 {"ok":true,"result":{...}}，scale 在 result.scale（ui-gate 同口径）
  vb_get /api/screen/state 2>/dev/null | grep -oE '"scale":[0-9.]+' | head -1 | cut -d: -f2
}
# 裁切放大一块：GUI 矩形 → 设备像素 → 特写 PNG（纯标准库，不引 PIL）
crop_closeup() { # tag png gui_x gui_y gui_w gui_h
  local tag="$1" png="$2" scale="${3:-2}"
  local x="$4" y="$5" w="$6" h="$7"
  if [ ! -f "$png" ]; then
    note "  【失败】$tag 原图缺（$png）"; return 1
  fi
  if [ ! -f "$CROP_PY" ]; then
    note "  【跳过】$tag 特写：找不到裁切脚本 $CROP_PY"; return 0
  fi
  local out="$OUT/closeup-$tag.png"
  local dx dy dw dh
  read -r dx dy dw dh <<<"$(awk -v x="$x" -v y="$y" -v w="$w" -v h="$h" -v s="$scale" \
    'BEGIN { printf "%d %d %d %d", x*s, y*s, w*s, h*s }')"
  note "  $tag 特写：GUI ($x,$y,$w,$h) × guiScale=$scale → 设备 ($dx,$dy,$dw,$dh) ×3"
  if python3 "$CROP_PY" --in "$png" --out "$out" --rect "$dx,$dy,$dw,$dh" --scale 3 >>"$RESULT" 2>&1; then
    note "  $tag 特写 -> $out"
  else
    note "  【失败】$tag 特写裁切失败"
  fi
}

echo "== 进世界 seed=$SEED =="
VB_HTTP_TIMEOUT=300 vb_post /api/game/create "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}" >/dev/null
sleep 12
srv '/gamerule fallDamage false'
srv '/execute as @a at @s run worldbox enter'
sleep 10   # 相机过渡，不能省
srv '/worldbox setup three '"$SEED"
sleep 3
srv '/worldbox setup go'
sleep 8
srv '/worldbox game status'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'

# 先找一座城，再让玩家站到它正上方看直下：面板「放火」的落点才有料可烧
note "== 找一座城的位置 =="
srv '/worldbox sim city list' >/dev/null
sleep 2
CITY_LINE=$(log_text | grep -a "sim city: #" | tail -1)
note "  城行：$CITY_LINE"
CITY_X=$(echo "$CITY_LINE" | grep -oE '@[0-9-]+,[0-9-]+' | head -1 | tr -d '@' | cut -d, -f1)
CITY_Z=$(echo "$CITY_LINE" | grep -oE '@[0-9-]+,[0-9-]+' | head -1 | tr -d '@' | cut -d, -f2)
if [ -z "${CITY_X:-}" ] || [ -z "${CITY_Z:-}" ]; then
  note "  【失败】没读到城坐标，后面放火的落点不可控（先看上面的「城行」）"
else
  srv "/execute as @a at @s run tp @s $CITY_X ~ $CITY_Z 0 90"
  sleep 1
  srv '/execute as @a at @s run tp @s ~ ~12 ~'
  sleep 2
  note "  玩家站到 ($CITY_X,$CITY_Z) 上方 12 格、pitch=90（面板放火的落点就在这座城上）"
fi

# 玩家名：/op 与 /deop 只认玩家名（不吃 @a 选择器：云端实测回「Unknown or incomplete command」）。
# 名字从产品日志里取——「高度图发给 <名>」每进一次沙盘都会打，比写死可靠。
player_name() {
  local name
  name=$(log_text | grep -oE '发给 [A-Za-z0-9_]+' | tail -1 | sed 's/^发给 //')
  [ -z "$name" ] && name=$(log_text | grep -oE '快照发给了 [A-Za-z0-9_]+' | tail -1 | sed 's/^快照发给了 //')
  printf '%s' "${name:-Dev}"
}
PLAYER=$(player_name)
note "  玩家名（用于 op / deop）：$PLAYER"

echo "== 断言 A：有权限时面板常驻显示（分类 + 能力按钮都在） =="
srv '/worldbox game rule godToolsEnabled false'
sleep 1
srv "/op $PLAYER"
sleep 1
for i in $(seq 1 20); do
  log_text | grep -aq "god-hitbox cat-" && break
  sleep 1
done
GOD_A=$(god_info)
note "  A 段面板读数：$GOD_A"
CATN=$(log_text | grep -aoE 'god-hitbox cat-[a-z]+ ' | sort -u | wc -l | tr -d ' ')
CELLN=$(log_text | grep -ac 'god-hitbox god-cell-')
note "  A 段命中框：不同分类 tab $CATN 个、能力按钮 $CELLN 条"
if printf '%s' "$GOD_A" | grep -q "来源=AUI"; then
  note "PASS A 有权限时面板在场（来源=AUI）"
else
  note "FAIL A 有权限时面板不在场（读数为 $GOD_A）"
fi
if [ "$CATN" -ge 4 ] 2>/dev/null; then
  note "PASS A 四个分类 tab 都有命中框（$CATN ≥ 4）"
else
  note "FAIL A 分类 tab 命中框不足（实得 $CATN，期望 ≥ 4）"
fi
if [ "$CELLN" -ge 1 ] 2>/dev/null; then
  note "PASS A 当前分类的能力按钮有命中框（$CELLN ≥ 1）"
else
  note "FAIL A 能力按钮命中框不足（实得 $CELLN，期望 ≥ 1）"
fi
shot "$OUT/god-panel-allowed.png"
A_RECT=$(log_text | grep -a "上帝面板 来源=AUI" | tail -1 | grep -oE '根rect=\([0-9.]+,[0-9.]+,[0-9.]+,[0-9.]+\)' | head -1 | tr -dc '0-9.,')
note "  A 段根矩形：$A_RECT"
if [ -n "$A_RECT" ]; then
  read -r RX RY RW RH <<<"$(echo "$A_RECT" | tr ',' ' ')"
  crop_closeup god-panel-allowed "$OUT/god-panel-allowed.png" "$(gui_scale)" "$RX" "$RY" "$RW" "$RH"
fi

echo "== 断言 B：没权限时整块不显示（同一机位对照） =="
A_MARK=$(log_text | wc -l)
srv "/deop $PLAYER"
sleep 1
GOD_B=$(god_info)
note "  B 段面板读数：$GOD_B"
if printf '%s' "$GOD_B" | grep -q "来源=无"; then
  note "PASS B 没权限时面板读数是「来源=无」（文档被拆掉，不是画一块空的）"
else
  note "FAIL B 没权限时面板还在（读数为 $GOD_B）"
fi
NEWBOX=$(log_text | tail -n +"$A_MARK" | grep -ac 'god-hitbox ')
note "  B 段新打出的命中框条数 = $NEWBOX（应为 0）"
if [ "$NEWBOX" = "0" ]; then
  note "PASS B 拆掉之后没再打出任何命中框（面板确实不在屏上）"
else
  note "FAIL B 拆掉之后还有命中框日志（$NEWBOX 条）"
fi
DETACH=$(log_text | tail -n +"$A_MARK" | grep -ac '上帝面板已拆下')
note "  B 段「已拆下」日志条数 = $DETACH"
shot "$OUT/god-panel-denied.png"

echo "== 断言 C：从面板点一下真的放出了灾 =="
srv "/op $PLAYER"
sleep 1
GOD_C=$(god_info)
note "  C 段面板读数：$GOD_C"
tap_elem "cat-disaster" "灾害 tab"
sleep 1
note "  C 段灾害分类下的能力命中框：$(log_text | grep -a 'god-hitbox disaster.fire ' | tail -1)"
tap_elem "disaster.fire" "放火按钮"
# 回执在 GodActionService 自己那行日志里：每条面板动作都打一行 ok= 与消息
wait_log 'god panel disaster.fire' 30 || note "  【警告】30 秒内没等到面板放火的回执行"
FIRE_LINE=$(log_text | grep -a 'god panel disaster.fire' | tail -1 | sed 's/^.*\[worldbox\] //')
note "  面板放火回执：$FIRE_LINE"
note "  服务端放火日志：$(log_text | grep -a 'disaster fire:' | tail -1 | sed 's/^.*\[worldbox\] //')"
FIRE_N=$(echo "$FIRE_LINE" | grep -oE '点着 [0-9]+ 格' | grep -oE '[0-9]+' | head -1)
if printf '%s' "$FIRE_LINE" | grep -q 'ok=true'; then
  note "PASS C 面板点一下回执 ok=true（消息：$FIRE_LINE）"
else
  note "FAIL C 面板点一下没放出火（回执：$FIRE_LINE）"
fi
if [ "${FIRE_N:-0}" -gt 0 ] 2>/dev/null; then
  note "PASS C 这次真的点着了 $FIRE_N 格（> 0）"
else
  note "FAIL C 点着的格数不是正数（实得 ${FIRE_N:-空}）"
fi
shot "$OUT/god-panel-fire.png"

echo "== 读数汇总 =="
cat "$RESULT"
exit 0