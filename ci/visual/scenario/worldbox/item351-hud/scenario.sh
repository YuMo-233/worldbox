#!/usr/bin/env bash
# Item 351 阶段③-1 云端场景：全局 token 落地后重做的两块 —— 顶部状态条 + 上帝面板（A 晨光羊皮）。
#
# 拍三张主图（判据都不读像素，特写只给人看）：
#   01 顶部状态条（整帧）          01b 状态条特写（裁 #status 那条带）
#   02 上帝面板整体（整帧）        02b 面板特写（裁 #god 的框）
#   03 能力格（整帧，切到灾难分类） 03b 能力格特写（裁 #god-grid 的框）
#
# 为什么固定 guiScale:1（逻辑 854×480）：
#   一、`--wb-hud-font` 只有文档视口高 >= 300 才吃 13px 档（矮档是 12），本场景要断言正文 13px，
#       就必须落在高一档的视口里；
#   二、新的点击下限（chip / 按钮 24px、能力格 28px）在 427×240 上会把上帝面板顶进状态条那一条带，
#       那是阶段③后续要给矮屏单独收一档的事，不该混进本场景的判据里。
#   所以只跑一段、只起一台客户端：停 → 改 options.txt → client.sh start。
#
# 纪律：tap 点不动先查坐标系（/api/input/tap 吃 GUI 缩放坐标，guiScale=1 下与物理像素一致），
#   再点一次；两次都不行就是产品 bug，照实记录读数、不改判据凑绿。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=../../lib.sh
. "${VB_LIB_DIR:-$HERE/../../../}/lib.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item351-hud}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/item351-hud}"
RUN_DIR="${VB_RUN_DIR:-run}"
RESULT="${VB_OUT_DIR:-build}/item351-hud-readings.txt"
# AUI 调试协议客户端：所有几何 / 文字 / 计算样式读数都从它来（DOM.getBoxModel / getText / getComputedStyle）
AUI_PY="$HERE/../../../aui_dom.py"
CROP_PY="$HERE/../../../crop_png.py"
mkdir -p "$OUT" "${VB_OUT_DIR:-build}"
: >"$RESULT"

note() { echo "$*" | tee -a "$RESULT"; }
srv() { local r; r=$(vb_server_cmd "$1"); note "> $1 => $r"; }
# /api/input/key 吃键名（大写字母 / ESC / E ...），和 ui-shots.sh 同一套口径
key() { local r; r=$(vb_post /api/input/key "{\"key\":\"$1\"}"); note "  key $1 返回=$r"; }
shot() { vb_shot "$1" >/dev/null && note "  图 $1 ($(wc -c <"$1" 2>/dev/null || echo 0) 字节)"; }
state_json() { vb_get /api/screen/state; }

# 单个元素的边框框（GUI 坐标）。抓不到也写一行：门禁那边把「没抓到」算 FAIL，不许静默跳过。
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

# 计算样式里抽一条属性值（cssText 形如 "font-size: 14px; color: rgb(43, 36, 25); ..."）。
# 抽不到也写一行「没读到」——字号这条判据就不许悄悄放过。
dom_css() { # <tag> <选择器> <属性名>
  local tag="$1" selector="$2" prop="$3" out val
  out=$(python3 "$AUI_PY" css "$selector" 2>&1 || true)
  # 不把空格换成别的：rgb(139, 123, 99) 里的空格要留着，所以按「属性名: 到分号」整段抠
  val=$(printf '%s' "$out" | tr '\n' ' ' | grep -o "$prop: *[^;]*" | head -1 | sed "s|^$prop: *||")
  val=$(printf '%s' "$val" | sed 's/ *$//')
  if [ -n "$val" ]; then note "  $tag $prop $selector $val"; else note "  $tag $prop $selector 没读到（退出码 0 但 cssText 里没有）"; fi
}

# 只杀游戏进程，不碰 Xvfb / gradle daemon（第二段没有，但保持同一个收尾口径）
is_daemon() { case "$(tr '\0' ' ' <"/proc/$1/cmdline" 2>/dev/null)" in *GradleDaemon*) return 0;; *) return 1;; esac; }
kill_outside_baseline() { # TERM|KILL
  local pid
  for pid in $(pgrep -x java || true); do
    grep -qx "$pid" build/java-before.txt 2>/dev/null && continue
    is_daemon "$pid" && continue
    [ "$1" = KILL ] && kill -KILL "$pid" 2>/dev/null || kill -TERM "$pid" 2>/dev/null || true
  done
}
stop_game() {
  if [ -f build/visual-client.pid ]; then kill -TERM "$(cat build/visual-client.pid)" 2>/dev/null || true; fi
  kill_outside_baseline TERM
  local i
  for i in $(seq 1 40); do
    local alive=0 pid
    for pid in $(pgrep -x java || true); do
      grep -qx "$pid" build/java-before.txt 2>/dev/null && continue
      is_daemon "$pid" && continue
      alive=$((alive + 1))
    done
    [ "$alive" -eq 0 ] && break
    sleep 1
  done
  kill_outside_baseline KILL
  sleep 3
}

# 进沙盘：建世界 → 进世界 → worldbox enter → setup start（相机过渡那 10 秒不能省）
enter_sandbox() {
  local resp
  resp=$(VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
    "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}")
  note "  建世界返回 $resp"
  sleep 12
  srv '/gamerule fallDamage false'
  srv '/execute as @a at @s run worldbox enter'
  sleep 10
  srv '/worldbox setup start'
  sleep 2
  srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
  srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
  srv '/execute in worldbox:sandbox run time set 6000'
  srv '/execute in worldbox:sandbox run weather clear'
}

# 等某个选择器在 DOM 里可量到（面板是 wb-hidden 时量不到）；超时返回 1
wait_dom() { # <选择器> <超时秒>
  local i limit=$(( ${2:-20} * 2 ))
  for ((i = 0; i < limit; i++)); do
    python3 "$AUI_PY" borderbox "$1" >/dev/null 2>&1 && return 0
    sleep 0.5
  done
  return 1
}

# 按边框框中心点 tap（GUI 坐标就是 tap 坐标；x/y 只收整数）
tap_center() { # <tag> <选择器>
  local box x y w h cx cy resp
  box=$(python3 "$AUI_PY" borderbox "$2" 2>/dev/null) || { note "  【失败】$1：量不到 $2 的框，点不了"; return 1; }
  read -r x y w h <<<"$box"
  cx=$((x + w / 2)); cy=$((y + h / 2))
  resp=$(vb_post /api/input/tap "{\"x\":$cx,\"y\":$cy}")
  note "  tap $1（$2 中心 $cx,$cy）返回=$resp"
}

# ───────────────────────────────────────────────── 起客户端（guiScale:1）
note "== Item 351 阶段③-1：状态条 / 上帝面板（晨光羊皮 A 版） =="
stop_game
OPTS="$RUN_DIR/options.txt"
if [ -f "$OPTS" ]; then
  # 先停进程再改配置：MC 退出时会把内存里的 options 写回磁盘，先改会被盖掉
  sed -i 's/^guiScale:.*/guiScale:1/' "$OPTS"
  note "  options.txt: $(grep -a '^guiScale:' "$OPTS" || echo 没读到)"
else
  note "  【警告】找不到 $OPTS，缩放档可能不是 1（判据里的 13px 正文档取不到）"
fi
bash "${VB_LIB_DIR:-$HERE/../../../}/client.sh" start | tee -a "$RESULT" || note "  【失败】客户端没起来"
vb_wait_client 600 "$VB_RUN_LOG" || note "  【失败】等不到客户端健康检查"
sleep 5
note "  起好后 $(state_json)"

enter_sandbox
# 三国开局并跑起来：状态条上的阶段 / 天数 / 倍速才有真值可读
srv "/worldbox setup three $SEED"
sleep 3
srv '/worldbox setup go'
sleep 8
srv '/worldbox game status'

# ───────────────────────────────────────────────── ① 顶部状态条
note "-- ① 顶部状态条（chip 24px / 键值 14px / 正文 13px） --"
dom_box 01 '#status'
dom_box 01 '#chip-phase'
dom_box 01 '#chip-speed'
dom_box 01 '#ctl-speed-1'
dom_box 01 '#ctl-dur'
dom_text 01 '#phase'
dom_text 01 '#day'
dom_text 01 '#speed'
dom_text 01 '#ctl-dur'
dom_css 01 '#phase' font-size
dom_css 01 '#day' font-size
dom_css 01 '#ctl-dur' font-size
dom_css 01 '#chip-phase' background-color
shot "$OUT/01-status-bar.png"
read -r SX SY SW SH <<<"$(python3 "$AUI_PY" borderbox '#status' 2>/dev/null || echo "0 0 0 0")"
if [ "${SW:-0}" -gt 0 ] && [ "${SH:-0}" -gt 0 ]; then
  python3 "$CROP_PY" --in "$OUT/01-status-bar.png" --out "$OUT/01b-status-bar-closeup.png" \
    --rect "$SX,$SY,$SW,$SH" --scale 4 >/dev/null 2>&1 \
    && note "  特写 01b 裁 $SX,$SY,$SW,$SH ×4" \
    || note "  【失败】01b 裁不出来（矩形 $SX,$SY,$SW,$SH 出界？）"
else
  note "  【失败】#status 框量不到，01b 裁不出来"
fi

# ───────────────────────────────────────────────── ② 上帝面板
note "-- ② 上帝面板（E 开；面板底改 raised 不透明，能力格 6 个神力色） --"
key E
wait_dom '#god' 20 || note "  【警告】20 秒内 #god 还量不到（面板没开？权限不够？）"
sleep 1
dom_box 02 '#god'
dom_box 02 '#god-cat-terrain'
dom_box 02 '#god-grid'
dom_css 02 '#god' background-color
dom_css 02 '#god-cat-terrain' font-size
dom_text 02 '#god-cat-terrain'
# 地形分类那 4 格：creation / water / creation / destruction —— 左侧色条读计算样式
dom_box 02 '#god-cell-sculpt-raise'
dom_css 02 '#god-cell-sculpt-raise' border-left-color
dom_css 02 '#god-cell-sculpt-lower' border-left-color
dom_css 02 '#god-cell-sculpt-undo' border-left-color
# 点一格真的放出权能：回话行（#god-msg）是面板唯一的回执通道，判据要它有字
tap_center 抬高一格 '#god-cell-sculpt-raise'
sleep 2
dom_text 02 '#god-msg'
dom_css 02 '#god-msg' font-size
note "  02 视图 $(state_json)"
shot "$OUT/02-god-panel.png"
read -r GX GY GW GH <<<"$(python3 "$AUI_PY" borderbox '#god' 2>/dev/null || echo "0 0 0 0")"
if [ "${GW:-0}" -gt 0 ] && [ "${GH:-0}" -gt 0 ]; then
  python3 "$CROP_PY" --in "$OUT/02-god-panel.png" --out "$OUT/02b-god-panel-closeup.png" \
    --rect "$GX,$GY,$GW,$GH" --scale 2 >/dev/null 2>&1 \
    && note "  特写 02b 裁 $GX,$GY,$GW,$GH ×2" \
    || note "  【失败】02b 裁不出来（矩形 $GX,$GY,$GW,$GH 出界？）"
else
  note "  【失败】#god 框量不到，02b 裁不出来"
fi

# ───────────────────────────────────────────────── ③ 能力格（切灾难分类）
note "-- ③ 能力格：切到灾难分类，看 fire / death / destruction 三色 --"
tap_center 灾难分类 '#god-cat-disaster'
sleep 2
dom_box 03 '#god-grid'
dom_text 03 '#god-cat-disaster'
dom_box 03 '#god-cell-disaster-fire'
dom_box 03 '#god-cell-disaster-plague'
dom_box 03 '#god-cell-disaster-quake'
dom_css 03 '#god-cell-disaster-fire' border-left-color
dom_css 03 '#god-cell-disaster-plague' border-left-color
dom_css 03 '#god-cell-disaster-quake' border-left-color
note "  03 视图 $(state_json)"
shot "$OUT/03-god-ability-grid.png"
read -r IX IY IW IH <<<"$(python3 "$AUI_PY" borderbox '#god-grid' 2>/dev/null || echo "0 0 0 0")"
if [ "${IW:-0}" -gt 0 ] && [ "${IH:-0}" -gt 0 ]; then
  python3 "$CROP_PY" --in "$OUT/03-god-ability-grid.png" --out "$OUT/03b-god-grid-closeup.png" \
    --rect "$IX,$IY,$IW,$IH" --scale 4 >/dev/null 2>&1 \
    && note "  特写 03b 裁 $IX,$IY,$IW,$IH ×4" \
    || note "  【失败】03b 裁不出来（矩形 $IX,$IY,$IW,$IH 出界？）"
else
  note "  【失败】#god-grid 框量不到，03b 裁不出来"
fi

note "== 读数完：$RESULT =="
