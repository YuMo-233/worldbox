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

# probe <命令> <要抓的行前缀>
probe() {
  cli "$1" >/dev/null 2>&1 || true
  sleep 2
  log_text | grep -a "\[probe296\] $2" | tail -n 40 | sed 's/^/  /' | tee -a "$RESULT" >/dev/null
  note "  读数[$2] $(log_text | grep -ac "\[probe296\] $2") 行"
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
sleep 3
probe '/worldbox probe296 creatures' 'CREATURE-DOT'
sleep 2
probe '/worldbox probe296 creatures' 'CREATURE-DOT'
shot "$OUT/02-creatures.png"

note "== 2. 面板折算：选第一座城，读那三行 =="
probe '/worldbox probe296 select 0' 'SELECT'
probe '/worldbox probe296 panel' 'PANEL'
sleep 2
probe '/worldbox probe296 panel' 'PANEL'
shot "$OUT/03-panel.png"

note "== 3. 日志：每行带城名国名 + 人话（认不出就整行英文枚举） =="
probe '/worldbox probe296 log' 'LOG'
probe '/worldbox probe296 log' 'LOG-CHIP'

note "== 4. 点第一行：镜头该飞到那座城 =="
probe '/worldbox probe296 camera' 'CAMERA'
probe '/worldbox probe296 clickcity' 'LOG-CLICK'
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
probe '/worldbox probe296 badges' 'PLATE-'
shot "$OUT/05-nameplates.png"

note "读数落 $RESULT"
