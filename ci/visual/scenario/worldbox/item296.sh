#!/usr/bin/env bash
# Item 296（战斗和日志读不懂）的云端取证场景：把「面板折算 / 日志城名国名 / 点行飞镜头 /
# 野兽色点 / 名牌挤压纹章」五件事各逼出一条读数。
#
# 判据不读像素、不靠人眼：全部落在 /worldbox probe296 打出来的 [probe296] 行上。
#   probe296 select 0   → 自动选第一座城，面板三行折算随即写进 DOM
#   probe296 panel      → PANEL battle=<折算>|<明细>|<战报>
#   probe296 log        → LOG row=… where=<城名·国A 打 国B> text=<人话>
#   probe296 click 0    → LOG-CLICK hit=1 before=… after=…（镜头真挪了没）
#   probe296 filter war 1 → LOG-FILTER（过滤 chip 的开关）
#   probe296 creatures  → CREATURE-DOT sheep=… wolf=…
#   probe296 badges     → PLATE-CROWD dropped=… + PLATE-BADGE count=…（挤不下的牌退化成纹章点）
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
WORLD="${VB_WORLD_NAME:-item296}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/item296}"
RESULT="${VB_OUT_DIR:-build}/item296-readings.txt"
mkdir -p "$OUT" "${VB_OUT_DIR:-build}"
: >"$RESULT"

note() { echo "$*" | tee -a "$RESULT"; }
cli() { local r; r=$(vb_cmd "$1"); note "> $1 => $r"; }
srv() { local r; r=$(vb_server_cmd "$1"); note "> $1 => $r"; }
shot() { vb_shot "$1" >/dev/null && note "  图 $1 ($(wc -c <"$1" 2>/dev/null || echo 0) 字节)"; }

log_text() {
  if iconv -f UTF-8 -t UTF-8 "$VB_RUN_LOG" >/dev/null 2>&1; then cat "$VB_RUN_LOG"
  else iconv -f GBK -t UTF-8 "$VB_RUN_LOG" 2>/dev/null || cat "$VB_RUN_LOG"; fi
}

# probe <命令> <要抓的行前缀>：只收这条命令之后新打出来的读数。
# 老写法抓整份日志：命令没出读数时会把上一条同名读数再抄一遍，门禁于是拿着旧读数照样绿。
# 现在先记日志行号当游标，命令发出去，再只看游标之后的那些行。
PROBE_NEW=""
PROBE_HITS=0
probe() {
  local mark
  mark=$(log_text | wc -l)
  cli "$1" >/dev/null 2>&1 || true
  sleep 2
  PROBE_NEW=$(log_text | tail -n "+$((mark + 1))" | grep -a "\[probe296\] $2" | tail -n 40)
  if [ -n "$PROBE_NEW" ]; then
    printf '%s\n' "$PROBE_NEW" | sed 's/^/  /' | tee -a "$RESULT" >/dev/null
    PROBE_HITS=$(printf '%s\n' "$PROBE_NEW" | grep -ac "\[probe296\] $2")
  else
    PROBE_HITS=0
  fi
  note "  读数[$2] $PROBE_HITS 行（本次命令之后新出的）"
}

# probe_now <命令> <前缀> <用途>：决定性读数。这条命令没打出新读数就记一条 MISSING，
# 门禁见 MISSING 直接判红 —— 不许上一条读数冒充这一条。
probe_now() {
  probe "$1" "$2"
  if [ "$PROBE_HITS" -eq 0 ]; then
    note "[probe296] MISSING $2（$3：这条命令没打出新读数）"
  fi
}
# probe_until <命令> <行前缀> <判定正则> <次数> <间隔秒>：反复读数直到判定正则命中。
# 命中返回 0；一直没中就返回 1（让门禁照样判红，不掩盖）。
probe_until() {
  local cmd="$1" prefix="$2" pattern="$3" tries="${4:-5}" gap="${5:-2}" k=0
  while [ "$k" -lt "$tries" ]; do
    k=$((k + 1))
    probe "$cmd" "$prefix"
    if printf '%s\n' "$PROBE_NEW" | grep -aqE "$pattern"; then
      note "  等到[$prefix] 第 $k/$tries 次命中 /$pattern/"
      return 0
    fi
    note "  等待[$prefix] 第 $k/$tries 次未命中 /$pattern/"
    sleep "$gap"
  done
  return 1
}

note "== 0. 开一局三人沙盘（缩放 1，语言 = ${1:-默认}） =="
vb_wait_client 120 >/dev/null 2>&1 || note "  【警告】等客户端超时"
VB_HTTP_TIMEOUT=300 vb_post /api/game/create "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}" >/dev/null 2>&1 || true
sleep 2
srv '/execute as @a at @s run worldbox enter'
srv '/worldbox setup start'
srv "/worldbox setup three $SEED"
srv '/worldbox setup go'
srv '/execute as @a at @s run tp @s ~ ~12 ~ 0 30'
sleep 4
srv '/worldbox game status'
shot "$OUT/01-overview.png"

note "== 1. 野兽色点：先放羊放狼，再读远景画了几个点 =="
# 野兽先落进沙盘的野兽表，镜头附近的才实体化出真身；所以 as @a at @s 把坐标钉在玩家脚下
srv '/execute as @a at @s run worldbox sim creatures spawn sheep 8'
srv '/execute as @a at @s run worldbox sim creatures spawn wolf 5'
sleep 2
# 野兽落在执行者脚下（spawn 不带坐标就用 @s 的位置），镜头当时就压在它们正上方：
# 相机在脚底上约 13 格、俯视 30°，这些点的高度差约 13 格而水平差不足 2 格，
# 仰角约 -80° —— 全落在视锥下方被裁掉，CreaturePixelLayer.build() 一个都不收，
# 读数于是 sheep=0 wolf=0（失败 run 49649789511 的 G4 就是这一条，快照里有 13 头活物）。
# 退后 40 格平视它们，把色点真框进画面；读完再挪回原机位，后面几步的机位不动。
srv '/execute as @a at @s run tp @s ~ ~ ~-40 0 0'
sleep 5
probe '/worldbox probe296 creatures' 'CREATURE-DOT'
sleep 2
probe_now '/worldbox probe296 creatures' 'CREATURE-DOT' 'G4 野兽色点'
shot "$OUT/02-creatures.png"
srv '/execute as @a at @s run tp @s ~ ~ ~40 0 30'
sleep 3

note "== 2. 面板折算：选第一座城，读那三行 =="
probe '/worldbox probe296 select 0' 'SELECT'
probe '/worldbox probe296 panel' 'PANEL'
sleep 2
probe_now '/worldbox probe296 panel' 'PANEL' 'G1 面板折算'
shot "$OUT/03-panel.png"

note "== 2b. 造一条城事：定住时间，让第一座城挨一场袭城（事件带真城坐标） =="
# 日志只留最近 12 条：不定住时间，城事会被后面的 tick 挤出去；袭城是同步发 RAID_STARTED 的，
# 事件坐标就是城中心，日志里这才有一条「点得动」的城事。
srv '/worldbox sim speed 0'
srv '/worldbox sim creatures raid 1'
# item 525：档位默认「要事」会把细碎 / 常规事件折成摘要行，item296 的 G2 要求日志每行都带城名；
# 这里显式切「全部」，让日志读数与 525 之前逐字一致（门禁脚本不动）。
cli '/worldbox probe296 tier all'
sleep 2
probe_until '/worldbox probe296 log' 'LOG' ' city=1 ' 5 2 \
  || note "  【警告】没等到袭城的日志行（城事可能没进前 12 条）"

note "== 3. 日志：每行带城名国名 + 人话（认不出就整行英文枚举） =="
probe_now '/worldbox probe296 log' 'LOG' 'G2 日志行'
probe '/worldbox probe296 log' 'LOG-CHIP'

note "== 4. 点行：镜头该飞到那座城 =="
probe '/worldbox probe296 camera' 'CAMERA'
# 先逐行点一遍做诊断：旷野事件（狼吃羊 / 野兽出现）也带坐标，但那些坐标上没有城，点了本来就不动。
for r in 0 1 2 3 4 5; do
  probe "/worldbox probe296 click $r" 'LOG-CLICK'
done
# 决定性的一条放最后：先飞回棋盘中心（那里没有城），再点「点得出城」的那一行。
srv '/execute as @a at @s run tp @s 512.5 ~ 512.5 0 30'
sleep 1
probe_now '/worldbox probe296 clickcity' 'LOG-CLICK' 'G3 点行飞镜头'
probe '/worldbox probe296 camera' 'CAMERA'
sleep 2
shot "$OUT/04-log-click.png"

note "== 5. 过滤 chip：开「战争」→ 再关 =="
probe '/worldbox probe296 filter war 1' 'LOG-FILTER'
probe '/worldbox probe296 log' 'LOG-FILTER'
probe '/worldbox probe296 filter war 0' 'LOG-FILTER'

note "== 6. 名牌挤压：抬高镜头把牌叠在一起，读纹章点 =="
srv '/execute as @a at @s run tp @s ~ ~34 ~ 0 90'
sleep 4
# 前缀取 PLATE- 一次抓全：门禁要 PLATE-CROWD 的 dropped 和 PLATE-BADGE 的 count，两条都出自这条命令
# 镜头压在城上才会有真屏幕框（real>=1），有框才挤得掉牌；等它出现，等不到就让门禁判红。
if ! probe_until '/worldbox probe296 badges' 'PLATE-CROWD' 'real=[1-9]' 6 8; then
  note "  【警告】没等到 real>=1 的名牌框（镜头可能不在城上）"
fi
# 注入拥挤：让渲染路径自己挤掉牌、自己 publishBadges —— 探针不合成纹章点、也不发点
probe '/worldbox probe296 crowd 10' 'PLATE-CROWD'
sleep 2
probe_now '/worldbox probe296 badges' 'PLATE-' 'G5 纹章点'
shot "$OUT/05-nameplates.png"

note "读数落 $RESULT"
