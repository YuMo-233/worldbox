#!/usr/bin/env bash
# Item 200 云端场景：上帝面板的「有权限常驻 / 没权限不显示 / 点一下真放出灾」。
#
# 判据不读像素，只读游戏状态与日志（UI 交互逻辑档）：
#   - 面板显隐读 `/worldbox godpanel` 的日志读数（来源=AUI / 无）与 god-hitbox 命中框日志；
#   - 「点下去真放出灾」读产品自己打的 `[worldbox] god panel disaster.fire → ok=true …`
#     那一行（GodActionService 每条动作都打一行，消息里带「点着 N 格」）。
#
# 为什么要专用服务端 + 第二台客户端（而不是用 reusable workflow 起的那台单人客户端）：
#   单机单人机的房主**永远**有 op（`IntegratedServer` 的 owner 判定），而且集成服上
#   `/op` / `/deop` 根本没注册（云端实测回「Unknown or incomplete command」）——
#   于是「没权限」这个状态在单人客户端上**造不出来**。专用服务端（runServerMp）上
#   `/op Alex` 是注册好的，控制台（权限 4）能把它摘掉，A 端（单人 Dev）只当路人留在标题屏。
#
# 谁在哪：
#   服务端 = runServerMp，控制台 HTTP 25601，目录 run-server/
#   客户端 = runClient2，用户名 Alex，HTTP 25600，目录 run-client2/（quickPlay 直连）
#   A 端   = reusable workflow 起的那台（Dev，25599），不用
#
# 坐标：/api/input/tap 吃 GUI 缩放坐标（脚手架 CursorControl 那套才是物理像素），
#       god-hitbox 日志的 cx=/cy= 就是 GUI 坐标，中心直接喂 tap。
#
# 语言：workflow 把 `lang` 输入当**第一个场景参数**传进来（同 eventlog-i18n.sh 的约定），
#   本场景把这个词当语言接住，并且**在起客户端 B 之前**写进 run-client2/options.txt 的 lang 行
#   —— MC 只在启动时读一次语言，所以「改 options.txt + 重启客户端」这件事在专用服场景里
#   等价于「改完再起」（客户端由本场景自己起，见下面起 B 那一段；不像 eventlog-i18n 那样
#   客户端已经被 workflow 起好了、必须杀一次再起）。默认 zh_cn：主人看图要中文。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=../../lib.sh
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"

# 第一个场景参数 = 语言，只认 en_us / zh_cn（非法值直接报错退出，不做「猜一个默认」）。
LANG_CODE="${1:-zh_cn}"
case "$LANG_CODE" in
  en_us | zh_cn) ;;
  *)
    echo "【不支持的语言】$LANG_CODE（只认 en_us / zh_cn）" >&2
    exit 2
    ;;
esac

REPO="$(cd "$HERE/../../../.." && pwd)"
cd "$REPO"

SEED="${VB_WORLD_SEED:-20261206}"
A_PORT="${VB_PORT:-25599}"
B_PORT=25600
SRV_PORT=25601
OUT="${VB_SHOT_DIR:-docs/debug_shots/god-panel}"
ROOT="${VB_OUT_DIR:-build}"
RESULT="$ROOT/god-panel-readings.txt"
LOGDIR="$ROOT/god-panel-logs"
SRV_LOG="$LOGDIR/server.log"
B_LOG="$LOGDIR/client-b.log"
SERVER_LEVEL_LOG="$REPO/run-server/logs/latest.log"
STATS_PY="$HERE/../../png_stats.py"
CROP_PY="$HERE/../../crop_png.py"
GRADLE_EXTRA=(--console=plain --no-daemon -Dorg.gradle.jvmargs=-Xmx1024m)
mkdir -p "$OUT" "$ROOT" "$LOGDIR"
: >"$RESULT"

note() { echo "$*" | tee -a "$RESULT" >/dev/null; }

# ───────────────────────────── 语言
# 客户端 B 的运行目录（build.gradle 的 gameDirectory 就是 run-client2）。
B_RUN_DIR="${VB_RUN_DIR_B:-run-client2}"

# 认语言：只接受 en_us / zh_cn，别的直接退出（同 eventlog-i18n.sh 的口径）。
parse_lang() { # <值> → 打印认下的语言，非法返回 2
  case "${1:-}" in
    en_us | zh_cn) printf '%s' "$1" ;;
    *)
      echo "【不支持的语言】${1:-（空）}（只认 en_us / zh_cn）" >&2
      return 2
      ;;
  esac
}

# 把 <目录>/options.txt 的 lang 行改成 $1（有就替换、没有就追加）。MC 只在启动时读一次语言。
set_options_lang() { # <lang> <运行目录>
  local lang="$1" dir="$2" opt="$2/options.txt"
  mkdir -p "$dir"
  [ -f "$opt" ] || cp "$HERE/options.txt" "$opt"
  if grep -q '^lang:' "$opt"; then
    sed -i -E "s/^lang:.*/lang:$lang/" "$opt"
  else
    printf 'lang:%s\n' "$lang" >>"$opt"
  fi
  note "  $dir/options.txt lang 行：$(grep '^lang:' "$opt")"
}

# 参数自检：同一段认语法的函数跑三遍（中文 / 英文 / 非法），读数落盘给门禁看。
lang_selftest() {
  local v out rc
  for v in en_us zh_cn xx_yy; do
    out=$(parse_lang "$v" 2>/dev/null); rc=$?
    if [ "$rc" -eq 0 ]; then
      note "  语言参数自检：$v → 接受（认成 $out）"
    else
      note "  语言参数自检：$v → 拒绝（退出码 $rc）"
    fi
  done
}

# ───────────────────────────── HTTP
h_get() { curl -sS --max-time "$VB_HTTP_TIMEOUT" "http://127.0.0.1:$1$2"; }
h_post() { curl -sS --max-time "$VB_HTTP_TIMEOUT" -H 'Content-Type: application/json' -X POST --data "$3" "http://127.0.0.1:$1$2"; }
# 客户端侧只读探针（/worldbox godpanel 是客户端命令，只能从客户端命令表走）
cli() { local r; r=$(h_post "$B_PORT" /api/clientcommand "{\"command\":\"$(vb_json_str "$1")\"}"); note "> [B] $1 => $r"; }
# 指令一律走专用服务端控制台（权限 4）
srv() { local r; r=$(h_post "$SRV_PORT" /api/call "{\"name\":\"mc.runCommand\",\"args\":{\"command\":\"$(vb_json_str "$1")\"}}"); note "> [S] $1 => $r"; }

# ───────────────────────────── 日志
# 客户端 B 的 stdout 落在 B_LOG；AUI / 面板这些**客户端侧**日志在这里。
client_log() {
  if iconv -f UTF-8 -t UTF-8 "$B_LOG" >/dev/null 2>&1; then cat "$B_LOG"
  else iconv -f GBK -t UTF-8 "$B_LOG" 2>/dev/null || cat "$B_LOG"; fi
}
# 服务端日志：GodActionService / DisasterService 这些**服务端侧**日志，还有城市坐标行。
# （单人服上服务端与客户端日志是同一个文件，专用服上分开，所以这里显式分开读。）
server_log() {
  if iconv -f UTF-8 -t UTF-8 "$SERVER_LEVEL_LOG" >/dev/null 2>&1; then cat "$SERVER_LEVEL_LOG"
  else iconv -f GBK -t UTF-8 "$SERVER_LEVEL_LOG" 2>/dev/null || cat "$SERVER_LEVEL_LOG"; fi
}
# 两边合并：判据里一半读客户端（面板），一半读服务端（动作与放灾），不要漏一边
any_log() { server_log; echo; client_log; }
# 读某一份日志，按需定 GBK/UTF-8
log_of() { # file
  if iconv -f UTF-8 -t UTF-8 "$1" >/dev/null 2>&1; then cat "$1"
  else iconv -f GBK -t UTF-8 "$1" 2>/dev/null || cat "$1"; fi
}
wait_log() { # pattern timeout秒 [file]
  local src="${3:-$B_LOG}" i=0 limit=$(( ${2:-60} * 2 ))
  while [ "$i" -lt "$limit" ]; do
    log_of "$src" | grep -aq "$1" && return 0
    sleep 0.5; i=$((i + 1))
  done
  return 1
}
# 等「两边任一份日志」出现某行（专用服上客户端与服务端日志分开放）
wait_any() { # pattern timeout秒
  local i=0 limit=$(( ${2:-60} * 2 ))
  while [ "$i" -lt "$limit" ]; do
    any_log | grep -aq "$1" && return 0
    sleep 0.5; i=$((i + 1))
  done
  return 1
}

# ───────────────────────────── 面板读数与命中框
god_info() {
  cli '/worldbox godpanel' >/dev/null
  sleep 0.8
  client_log | grep -a "上帝面板 来源=" | tail -1 | sed 's/^.*\[worldbox\] //'
}
god_hitbox() { # id -> "cx cy"
  local line cx cy
  line=$(client_log | grep -a "god-hitbox $1 " | tail -1)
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
  resp=$(h_post "$B_PORT" /api/input/tap "{\"x\":$1,\"y\":$2}")
  note "  [B] tap $3 @($1,$2) 返回=$resp"
}
tap_elem() { # id label
  local cx cy
  if ! read -r cx cy <<<"$(god_hitbox "$1")"; then
    note "  【失败】日志里读不到 $1 的命中框（$2）"; return 1
  fi
  tap_at "$cx" "$cy" "$2"
}
gui_scale() {
  h_get "$B_PORT" /api/screen/state 2>/dev/null | grep -oE '"scale":[0-9.]+' | head -1 | cut -d: -f2
}
# 裁切放大一块：GUI 矩形 → 设备像素 → 特写 PNG（纯标准库，不引 PIL）
crop_closeup() { # tag png gui_x gui_y gui_w gui_h
  local tag="$1" png="$2" scale="${3:-2}"
  local x="$4" y="$5" w="$6" h="$7"
  if [ ! -f "$png" ]; then
    note "  【失败】$tag 原图缺（$png）"; return 1
  fi
  [ -f "$CROP_PY" ] || { note "  【跳过】$tag 特写：找不到裁切脚本 $CROP_PY"; return 0; }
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
shot() { # 名字
  local png="$OUT/$1.png" nb=NA
  if curl -sS --max-time 120 -o "$png" "http://127.0.0.1:$B_PORT/api/screen/shot" && [ -s "$png" ]; then
    nb=$(python3 "$STATS_PY" "$png" 2>/dev/null | sed -n 's/.*nonblack=\([0-9.]*\).*/\1/p')
    note "  拍图 $1 → $png ($(wc -c <"$png")B, nonblack=${nb:-NA})"
  else
    note "  【失败】拍图 $1（B 端接口没应答）"
  fi
}

# ───────────────────────────── RECT 探针（读 yumoai 聊天 HUD 面板的真矩形）
# `/worldbox ui rects` 一次打一整套 RECT 行：本仓 6 页 + yumoai 的聊天 HUD（只在探针白名单里，
# 不改它的样式）。判据要的是 `el=#ya-hud-panel` 那一行 —— 面板落位「不压 LLM 面板」靠它算。
RECT_MARK=0
probe_rects() {
  local i found=0
  RECT_MARK=$(client_log | wc -l)
  cli '/worldbox ui rects' >/dev/null
  for i in $(seq 1 15); do
    sleep 1
    if client_log | tail -n +$((RECT_MARK + 1)) | grep -aq 'RECT-END'; then
      found=1
      break
    fi
  done
  note "  RECT 探针：新增行 $(client_log | tail -n +$((RECT_MARK + 1)) | wc -l) 条，RECT-END=$found"
}
# 取一块元素的矩形（GUI 坐标）→ "x y w h"，取不到返回非零
rect_of() { # <el 标签（含 #）>
  local line x y w h
  line=$(client_log | tail -n +$((RECT_MARK + 1)) | grep -a 'RECT doc=' | grep -aF "el=$1 " | tail -1)
  [ -z "$line" ] && return 1
  x=$(printf '%s' "$line" | grep -oE ' x=[0-9.-]+' | head -1 | cut -d= -f2)
  y=$(printf '%s' "$line" | grep -oE ' y=[0-9.-]+' | head -1 | cut -d= -f2)
  w=$(printf '%s' "$line" | grep -oE ' w=[0-9.-]+' | head -1 | cut -d= -f2)
  h=$(printf '%s' "$line" | grep -oE ' h=[0-9.-]+' | head -1 | cut -d= -f2)
  [ -z "$x" ] && return 1
  printf '%s %s %s %s\n' "$x" "$y" "$w" "$h"
}
# 两块矩形是否相交（严格几何，不含缝）；交了就顺带把交集打印出来
rect_intersect() { # x1 y1 w1 h1 x2 y2 w2 h2
  awk -v ax="$1" -v ay="$2" -v aw="$3" -v ah="$4" -v bx="$5" -v by="$6" -v bw="$7" -v bh="$8" 'BEGIN {
    x = (ax > bx) ? ax : bx; y = (ay > by) ? ay : by;
    r = ((ax + aw) < (bx + bw)) ? (ax + aw) : (bx + bw);
    b = ((ay + ah) < (by + bh)) ? (ay + ah) : (by + bh);
    if (r - x > 0 && b - y > 0) printf "相交=1 交集=(%.1f,%.1f,%.1f,%.1f)\n", x, y, r - x, b - y;
    else printf "相交=0 交集=空\n";
  }'
}

# ───────────────────────────── 起进程 / 收尾
BEFORE="$REPO/build/java-before.txt"
kill_new_java() {
  for pid in $(pgrep -x java || true); do
    grep -qx "$pid" "$BEFORE" 2>/dev/null && continue
    kill -KILL "$pid" 2>/dev/null || true
  done
}
cleanup() {
  kill_new_java
  echo "[god-panel] 收尾：本场景起的 JVM 已清"
}
trap cleanup EXIT

# ───────────────────────────── 主流程
echo "== 起专用服务端（runServerMp） =="
: >"$SRV_LOG"
nohup ./gradlew runServerMp "${GRADLE_EXTRA[@]}" --project-cache-dir=build/.gpc-server >>"$SRV_LOG" 2>&1 &
SRV_GRADLE=$!
note "  服务端 gradle 包装 pid=$SRV_GRADLE"
for i in $(seq 1 90); do h_get "$SRV_PORT" /api/health | grep -q '"world":true' && break; sleep 2; done
note "  服务端 /api/health：$(h_get "$SRV_PORT" /api/health | head -c 200)"

echo "== 起客户端 B（runClient2，quickPlay 直连） =="
# 语言在写盘之后才生效：先把 options.txt 的 lang 行改掉，再让 gradle 起客户端（见文件头注释）。
note "  （语言参数 $LANG_CODE：先写 run-client2/options.txt，再起客户端 B）"
set_options_lang "$LANG_CODE" "$B_RUN_DIR"
lang_selftest
: >"$B_LOG"
nohup ./gradlew runClient2 "${GRADLE_EXTRA[@]}" --project-cache-dir=build/.gpc-client2 >>"$B_LOG" 2>&1 &
B_GRADLE=$!
note "  客户端 B gradle 包装 pid=$B_GRADLE"
for i in $(seq 1 120); do h_get "$B_PORT" /api/health | grep -q '"client":true' && break; sleep 2; done
note "  B 端 /api/health：$(h_get "$B_PORT" /api/health | head -c 200)"
if ! wait_log 'joined the game' 240 "$SERVER_LEVEL_LOG"; then
  note "  【警告】240 秒内没等到「Alex joined the game」，后面的画面/坐标可能不对"
fi
note "  B 端 Setting user：$(client_log | grep -a 'Setting user:' | tail -1)"

echo "== 进沙盘、造城、冻时间 =="
srv '/gamerule fallDamage false'
srv '/execute as @a at @s run worldbox enter'
sleep 12   # 相机过渡，不能省
srv "/worldbox setup three $SEED"
sleep 3
srv '/worldbox setup go'
sleep 8
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'

# 找一座城的位置：专门服的服务端日志里会有 `sim city: #N … @x,z`
echo "== 找一座城的位置 =="
srv '/worldbox sim city list' >/dev/null
sleep 2
CITY_LINE=$(server_log | grep -a "sim city: #" | tail -1)
note "  城行：$CITY_LINE"
CITY_X=$(echo "$CITY_LINE" | grep -oE '@[0-9-]+,[0-9-]+' | head -1 | tr -d '@' | cut -d, -f1)
CITY_Z=$(echo "$CITY_LINE" | grep -oE '@[0-9-]+,[0-9-]+' | head -1 | tr -d '@' | cut -d, -f2)
if [ -z "${CITY_X:-}" ] || [ -z "${CITY_Z:-}" ]; then
  note "  【失败】没读到城坐标，后面放火的落点不可控（先看上面的「城行」）"
else
  # A/B 对照的机位：站到城上方 130、俯角 55°、偏航 20° —— 画面里有地形 / 树 / 城 / 水，
  # 不是「垂直看一片草地」那种一片平色（实测垂直俯视时 unique 只有 494，被有效帧判据拦下）。
  srv "/execute as @a at @s run tp @s $CITY_X 130 $CITY_Z 20 55"
  sleep 3
  note "  B 端站到 ($CITY_X,130,$CITY_Z) 俯角 55°、偏航 20°（A/B 对照机位）"
fi

echo "== 断言 A：有权限时面板常驻显示（分类 + 能力按钮都在） =="
# 面板画什么按视角段分（主人定的口径）：俯瞰段才画分类 tab + 全部按钮，近景（3D）段只画 9 格快捷栏。
# 所以「完整面板」这一组必须先**强制回俯瞰段** —— 前面把玩家 tp 到城上方 130 高，那是近景段。
# 口子是客户端的 `/worldbox view force overview`（`view overview` 那个简写不存在，走 clientcommand 会回 unknown_command）。
cli '/worldbox view force overview' >/dev/null
for i in $(seq 1 20); do
  client_log | tail -n 200 | grep -aq '视角段=OVERVIEW' && break
  sleep 1
done
note "  A 段前视角段：$(god_info | grep -oE '视角段=[A-Z]+' | head -1)"
srv '/worldbox game rule godToolsEnabled false'
sleep 1
srv '/op Alex'
sleep 1
for i in $(seq 1 20); do
  client_log | grep -aq "god-hitbox cat-" && break
  sleep 1
done
GOD_A=$(god_info)
note "  A 段面板读数：$GOD_A"
note "  语言参数=$LANG_CODE"
# 完整面板的根矩形（俯瞰段这一档就是 184×57）：G509d/e 判「排出来了 / 宽度收住」读它。
# 近景段的根矩形是快捷栏那条（9 格 200×28），两者不是一块东西，分开记，别混用。
A_RECT_FULL=$(printf '%s' "$GOD_A" | grep -oE '根rect=\([0-9.]+,[0-9.]+,[0-9.]+,[0-9.]+\)' | head -1 | tr -dc '0-9.,')
note "  A 段完整面板根矩形：$A_RECT_FULL"
CATN=$(client_log | grep -aoE 'god-hitbox cat-[a-z]+ ' | sort -u | wc -l | tr -d ' ')
CELLN=$(client_log | grep -ac 'god-hitbox god-cell-')
note "  A 段命中框：不同分类 tab $CATN 个、能力按钮 $CELLN 条"

# ── 落位 / 语言取证（G514 中文可读、G515 快捷栏位置且不压 LLM 面板）──
# 两条都要**原文读数**：面板根矩形、视口、快捷栏带、yumoai 聊天 HUD 面板矩形、两者相交判定。
echo "== A 段取证：RECT 探针（面板 + yumoai 聊天 HUD 面板） =="
probe_rects
RECT_BEGIN=$(client_log | tail -n +$((RECT_MARK + 1)) | grep -a 'RECT-BEGIN' | tail -1)
note "  客户端 RECT-BEGIN：$RECT_BEGIN"
LLM_RECT=$(rect_of '#ya-hud-panel' || true)
if [ -n "${LLM_RECT:-}" ]; then
  LLM_RECT_TXT="($(printf '%s' "$LLM_RECT" | tr ' ' ','))"
else
  LLM_RECT_TXT="(读不到)"
fi
note "  A 段 LLM 面板矩形（探针 el=#ya-hud-panel）：$LLM_RECT_TXT"
LABELS_TXT=$(printf '%s' "$GOD_A" | sed -n 's/.*文案=\[\(.*\)\]$/\1/p')
note "  A 段面板文案：文案=[${LABELS_TXT:-读不到}]"
note "  A 段面板读数自带：$(printf '%s' "$GOD_A" | sed -n 's/.*\(视口=[^ ]* .*\)/\1/p')"
# 脚本自己再算一遍相交（不信客户端自报的那一位）：面板根矩形 vs 探针读到的聊天面板矩形
P_RECT=$(printf '%s' "$GOD_A" | grep -oE '根rect=\([0-9.]+,[0-9.]+,[0-9.]+,[0-9.]+\)' | head -1 | tr -dc '0-9.,')
if [ -n "${P_RECT:-}" ]; then
  read -r PX PY PW PH <<<"$(printf '%s' "$P_RECT" | tr ',' ' ')"
  if [ -n "${LLM_RECT:-}" ]; then
    read -r LX LY LW LH <<<"$LLM_RECT"
    note "  A 段相交判定：面板根rect=($PX,$PY,$PW,$PH) ∩ LLM面板=($LX,$LY,$LW,$LH) → $(rect_intersect "$PX" "$PY" "$PW" "$PH" "$LX" "$LY" "$LW" "$LH")"
  else
    note "  A 段相交判定：面板根rect=($PX,$PY,$PW,$PH) ∩ LLM面板=读不到 → 相交=0 交集=空（聊天面板不在场，无从重叠）"
  fi
else
  note "  A 段相交判定：面板根矩形读不到，无法判相交"
fi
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
# ① 图画在**近景段**拍：完整面板的断言在俯瞰段跑（上面那几行），但俯瞰段画面是正交平色
# （上一跑 unique=612 被判「像黑帧」），拍不出可看的证据。近景段有透视细节，且这才是主人要看的
# 3D 快捷栏形态；B 段对照（deop）紧接着在同一机位拍，两张仍然是同机位一对。
cli '/worldbox view force near' >/dev/null
for i in $(seq 1 20); do
  client_log | tail -n 200 | grep -aq '视角段=NEAR' && break
  sleep 1
done
shot "god-panel-allowed"
# 近景段的根矩形（快捷栏那条）：特写就按它裁（图是在近景段拍的）
A_RECT=$(client_log | grep -a "上帝面板 来源=AUI" | tail -1 | grep -oE '根rect=\([0-9.]+,[0-9.]+,[0-9.]+,[0-9.]+\)' | head -1 | tr -dc '0-9.,')
note "  A 段近景根矩形（快捷栏那条，特写按它裁）：$A_RECT"
if [ -n "$A_RECT" ]; then
  read -r RX RY RW RH <<<"$(echo "$A_RECT" | tr ',' ' ')"
  crop_closeup god-panel-allowed "$OUT/god-panel-allowed.png" "$(gui_scale)" "$RX" "$RY" "$RW" "$RH"
fi

echo "== 断言 B：没权限时整块不显示（同一机位对照） =="
A_MARK=$(client_log | wc -l)
srv '/deop Alex'
sleep 1
GOD_B=$(god_info)
note "  B 段面板读数：$GOD_B"
if printf '%s' "$GOD_B" | grep -q "来源=无"; then
  note "PASS B 没权限时面板读数是「来源=无」（文档被拆掉，不是画一块空的）"
else
  note "FAIL B 没权限时面板还在（读数为 $GOD_B）"
fi
NEWBOX=$(client_log | tail -n +"$A_MARK" | grep -ac 'god-hitbox ')
note "  B 段新打出的命中框条数 = $NEWBOX（应为 0）"
DETACH=$(client_log | tail -n +"$A_MARK" | grep -ac '上帝面板已拆下')
note "  B 段「已拆下」日志条数 = $DETACH"
shot "god-panel-denied"

echo "== 断言 C：从面板点一下真的放出了灾 =="
# 放火要点在有料的地方：先站到城正上方垂直下看，pick 一定落在这座城上（城是干的实心方块）
srv "/execute as @a at @s run tp @s $CITY_X 120 $CITY_Z 0 90"
sleep 2
srv '/op Alex'
sleep 1
# C 段要走「面板上的分类 → 放火按钮」这条俯瞰段路径，所以再切回俯瞰段
cli '/worldbox view force overview' >/dev/null
for i in $(seq 1 20); do
  client_log | tail -n 200 | grep -aq '视角段=OVERVIEW' && break
  sleep 1
done
GOD_C=$(god_info)
note "  C 段面板读数：$GOD_C"
tap_elem "cat-disaster" "灾害 tab"
sleep 1
note "  C 段灾害分类下的能力命中框：$(client_log | grep -a 'god-hitbox god-cell-disaster-fire ' | tail -1)"
tap_elem "god-cell-disaster-fire" "放火按钮"
wait_any 'god panel disaster.fire' 60 || note "  【提示】60 秒内没等到面板放火的回执行（下面直接读回执，读到就算）"
FIRE_LINE=$(any_log | grep -a 'god panel disaster.fire' | tail -1 | sed 's/^.*\[worldbox\] //')
note "  面板放火回执：$FIRE_LINE"
note "  服务端放火日志：$(server_log | grep -a 'disaster fire:' | tail -1 | sed 's/^.*\[worldbox\] //')"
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
shot "god-panel-fire"

echo "== 断言 D：3D（近景）段的 9 格快捷栏 =="
# 近景段：只该画 9 格快捷栏（分类 tab 与全部按钮都不画），数字键 1~9 只选中、左键点同一格才执行。
NEAR_MARK=$(client_log | wc -l)
cli '/worldbox view force near' >/dev/null
for i in $(seq 1 20); do
  client_log | tail -n 200 | grep -aq '视角段=NEAR' && break
  sleep 1
done
GOD_D=$(god_info)
note "  D 段面板读数：$GOD_D"
note "  D 段视角段：$(printf '%s' "$GOD_D" | grep -oE '视角段=[A-Z]+' | head -1)"
note "  D 段快捷栏格：$(printf '%s' "$GOD_D" | sed -n 's/.*快捷栏格=\([^ ]* [^ ]* [^ ]*\).*/\1/p')"
# 初填/顺序的**服务端**原文（确定性初填是服务端在组包时做的，日志在服务端那份）
note "  D 段服务端快捷栏初填：$(server_log | grep -a '3D 快捷栏初填' | tail -1 | sed 's/^.*\[worldbox\] //')"
note "  D 段服务端顺序更新：$(server_log | grep -a '快捷栏顺序更新' | tail -1 | sed 's/^.*\[worldbox\] //')"
note "  D 段选中格：$(printf '%s' "$GOD_D" | grep -oE '选中格=[0-9]+' | head -1)"
# 近景段当前的命中框：命中框日志是「变了才重打」的去抖，**最后一组就是当前状态**。
# 取法：按 `上帝面板 可见=` 这道分界取最后一组（上一条分界之后、最后一条分界之前的所有 god-hitbox 行），
# 这样窗口里不会混进上一段（俯瞰段）那组 4 tab + N 按钮。
LAST_MARK=$(client_log | grep -an '上帝面板 可见=' | tail -1 | cut -d: -f1)
PREV_MARK=$(client_log | grep -an '上帝面板 可见=' | tail -2 | head -1 | cut -d: -f1)
if [ -n "${PREV_MARK:-}" ] && [ -n "${LAST_MARK:-}" ]; then
  BOX_TAIL=$(client_log | sed -n "$((PREV_MARK + 1)),$((LAST_MARK))p")
else
  BOX_TAIL=$(client_log | grep -a 'god-hitbox ')
fi
NEW_CAT=$(printf '%s' "$BOX_TAIL" | grep -ac 'god-hitbox cat-')
NEW_CELL=$(printf '%s' "$BOX_TAIL" | grep -ac 'god-hitbox god-cell-')
NEW_SLOT=$(printf '%s' "$BOX_TAIL" | grep -aoE 'god-hitbox god-slot-[0-9]+ ' | sort -u | wc -l | tr -d ' ')
note "  D 段命中框（日志最后一组）：分类 tab $NEW_CAT 条、能力按钮 $NEW_CELL 条、快捷栏格 $NEW_SLOT 个"
note "  D 段快捷栏命中框原文：$(printf '%s' "$BOX_TAIL" | grep -a 'god-hitbox god-slot-' | tail -1)"
# 找「放火」排在第几格（C 段刚用过，按 LRU 它应该在第一位）
RECENTS=$(printf '%s' "$GOD_D" | sed -n 's/.*快捷栏格=n=[0-9]* slots=[0-9]* ids=\([^ ]*\).*/\1/p')
FIRE_SLOT=$(printf '%s' "$RECENTS" | tr ',' '\n' | grep -n '^disaster\.fire$' | head -1 | cut -d: -f1)
note "  D 段 LRU 顺序：$RECENTS（放火在第 ${FIRE_SLOT:-?} 格）"
if [ -n "${FIRE_SLOT:-}" ]; then
  key_press() { note "  [B] key $1 返回=$(h_post "$B_PORT" /api/input/key "{\"key\":\"$1\"}")"; }
  # 先敲一个**别的**格子，把选中挪开：放火可能本来就在第 1 格、默认选中也是 1，直接敲 1 不会产生变化，
  # 也就没有「选中第 N 格」那行日志可读（上一跑就是这么红的）。
  if [ "$FIRE_SLOT" = "1" ] && [ "${D_N:-9}" -ge 2 ] 2>/dev/null; then
    key_press 2
    sleep 1
    note "  D 段先敲 2 之后的选中格：$(god_info | grep -oE '选中格=[0-9]+' | head -1)"
  fi
  key_press "$FIRE_SLOT"
  sleep 1
  GOD_D2=$(god_info)
  note "  D 段敲数字键 $FIRE_SLOT 之后的面板读数：$GOD_D2"
  note "  D 段选中格（敲键后）：$(printf '%s' "$GOD_D2" | grep -oE '选中格=[0-9]+' | head -1)"
  note "  D 段选中日志：$(client_log | grep -a '快捷栏选中第' | tail -1 | sed 's/^.*\[worldbox\] //')"
  # 左键点这一格 → 真的再放一次火
  FIRE_MARK=$(client_log | wc -l)
  tap_elem "god-slot-$((FIRE_SLOT - 1))" "快捷栏第 $FIRE_SLOT 格（放火）"
  wait_any 'god panel disaster.fire' 60 || note "  【提示】60 秒内没等到快捷栏放火的回执（下面直接读回执）"
  HOT_FIRE=$(any_log | grep -a 'god panel disaster.fire' | tail -1 | sed 's/^.*\[worldbox\] //')
  note "  快捷栏放火回执：$HOT_FIRE"
  HOT_N=$(printf '%s' "$HOT_FIRE" | grep -oE '点着 [0-9]+ 格' | grep -oE '[0-9]+' | head -1)
  note "  快捷栏放火条数：$(printf '%s' "$HOT_FIRE" | grep -oE '点着 [0-9]+ 格' | head -1)"
  note "  D 段快捷栏放火后的命中框：$(client_log | grep -a 'god-hitbox ' | tail -20 | grep -ac 'god-hitbox god-slot-') 条（去抖日志，尾部即当前）"
  # 放火之后再读一次顺序：LRU 把它挪到第一位才算「新用挤旧」
  sleep 2
  GOD_D3=$(god_info)
  HOT_RECENTS=$(printf '%s' "$GOD_D3" | sed -n 's/.*快捷栏格=n=[0-9]* slots=[0-9]* ids=\([^ ]*\).*/\1/p')
  note "  D 段放火后 LRU 顺序：$HOT_RECENTS"
else
  note "  【失败】快捷栏里找不到 disaster.fire，后面的「数字键 + 左键」无从验"
  HOT_FIRE=""
  HOT_N=""
fi
shot "god-panel-hotbar"

echo "== 读数汇总 =="
cat "$RESULT"
exit 0