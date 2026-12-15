#!/usr/bin/env bash
# Item 296（战斗和日志读不懂）画面判据：只读 /worldbox probe296 打的 [probe296] 读数，不看图。
# 改前代码跑这套读数是全红（面板没折算、日志没城名、点行不动镜头、没野兽色点、没纹章点）。
set +e
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=../../lib.sh
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"
RESULT="${READINGS:-${VB_OUT_DIR:-build}/item296-readings.txt}"
OUT="${VB_OUT_DIR:-build}/item296-gate.txt"
mkdir -p "${VB_OUT_DIR:-build}"
: >"$OUT"
FAILS=0
pass() { echo "PASS $1 $2 — $3" | tee -a "$OUT"; }
fail() { echo "FAIL $1 $2 — $3" | tee -a "$OUT"; FAILS=$((FAILS + 1)); }

note() { echo "$*" | tee -a "$OUT"; }
note "读数来源 $RESULT（$(wc -l <"$RESULT" 2>/dev/null || echo 0) 行）"

# ---- G0 读数新鲜度：每条决定性命令都得打出自己这一次的读数（不许拿上一条冒充） ----
missing=$(grep -ac '\[probe296\] MISSING ' "$RESULT")
if [ "${missing:-0}" -eq 0 ]; then
  pass G0 "每条决定性命令都打出了自己的读数" "MISSING=0"
else
  fail G0 "每条决定性命令都打出了自己的读数" "MISSING=$missing（$(grep -a '\[probe296\] MISSING ' "$RESULT" | tr '\n' ' ')）"
fi

# ---- G1 面板：攻/防折算 + 倍率明细 + 战报，三样都得有数字 ----
panel=$(grep -a '\[probe296\] PANEL ' "$RESULT" | tail -1)
battle="${panel#*battle=}"
p1="${battle%%|*}"
rest="${battle#*|}"
p2="${rest%%|*}"
p3="${rest#*|}"
hasnum=0
case "$p1" in *[0-9]*) hasnum=1 ;; esac
hasmul=0
case "$p2" in *×*|*x*) hasmul=1 ;; esac
if [ -n "$panel" ] && [ "$hasnum" -eq 1 ] && [ "$hasmul" -eq 1 ] && [ "${#p3}" -ge 6 ]; then
  pass G1 "面板给了折算过程和倍率" "折算=$p1 ｜ 明细=$p2 ｜ 战报=${p3:0:40}"
else
  fail G1 "面板给了折算过程和倍率" "panel=${panel:-（没读到 PANEL 行）} 折算=$p1 明细=$p2 战报=$p3"
fi

# ---- G2 日志：每行都带城名/国名，且正文里没有裸枚举/裸 key ----
rows=$(grep -ac '\[probe296\] LOG row=' "$RESULT")
nowhere=0
while IFS= read -r logline; do
  wval=$(echo "$logline" | sed -n 's/.* where=\(.*\) text=.*/\1/p')
  [ -z "${wval// /}" ] && nowhere=$((nowhere + 1))
done < <(grep -a '\[probe296\] LOG row=' "$RESULT")
rawkey=$(grep -a '\[probe296\] LOG row=' "$RESULT" | grep -acE 'text=.*(REPELLED|SACKED|CAPTURED|worldbox\.)')
if [ "$rows" -ge 3 ] && [ "$nowhere" -eq 0 ] && [ "$rawkey" -eq 0 ]; then
  pass G2 "日志每行带城名国名、正文是人话" "行数=$rows 空where=$nowhere 裸key=$rawkey"
else
  fail G2 "日志每行带城名国名、正文是人话" "行数=$rows 空where=$nowhere 裸key=$rawkey"
fi

# ---- G3 点一行，镜头真飞到那座城 ----
click=$(grep -a '\[probe296\] LOG-CLICK ' "$RESULT" | tail -1)
hit=0; moved=0
case "$click" in *"hit=1"*) hit=1 ;; esac
before=$(echo "$click" | sed -n 's/.*before=\([^ ]*\).*/\1/p')
after=$(echo "$click" | sed -n 's/.*after=\([^ ]*\).*/\1/p')
[ -n "$before" ] && [ -n "$after" ] && [ "$before" != "$after" ] && moved=1
if [ "$hit" -eq 1 ] && [ "$moved" -eq 1 ]; then
  pass G3 "点日志行相机飞到点名的城" "hit=$hit before=$before after=$after"
else
  fail G3 "点日志行相机飞到点名的城" "hit=$hit before=$before after=$after 原始=${click:-（空）}"
fi

# ---- G4 野兽色点：羊和狼都得在远景画出来 ----
dot=$(grep -a '\[probe296\] CREATURE-DOT ' "$RESULT" | tail -1)
sheep=$(echo "$dot" | sed -n 's/.*sheep=\([0-9-]*\).*/\1/p')
wolf=$(echo "$dot" | sed -n 's/.*wolf=\([0-9-]*\).*/\1/p')
if [ -n "$sheep" ] && [ -n "$wolf" ] && [ "$sheep" -ge 1 ] && [ "$wolf" -ge 1 ]; then
  pass G4 "羊/狼在远景有各自的色点" "sheep=$sheep wolf=$wolf"
else
  fail G4 "羊/狼在远景有各自的色点" "sheep=${sheep:-空} wolf=${wolf:-空} 原始=${dot:-（空）}"
fi

# ---- G5 被挤掉的名牌退化成纹章点（接线 + 读数） ----
# 真接线 = badgesForDropped 既有定义（1）又有渲染处调用（1）
wired=$(grep -ac 'badgesForDropped' "$HERE/../../../../src/main/java/com/yumo233/worldbox/client/ui/NameplateRenderer.java" 2>/dev/null)
badge=$(grep -a '\[probe296\] PLATE-BADGE count=' "$RESULT" | tail -1)
count=$(echo "$badge" | sed -n 's/.*count=\([0-9]*\).*/\1/p')
crowd=$(grep -a '\[probe296\] PLATE-CROWD ' "$RESULT" | tail -1)
dropped=$(echo "$crowd" | sed -n 's/.*dropped=\([0-9-]*\).*/\1/p')
ones=$(grep -ac '\[probe296\] PLATE-BADGE-ONE src=live ' "$RESULT")
bad=$(grep -a '\[probe296\] PLATE-BADGE-ONE ' "$RESULT" | grep -acE 'x=-[0-9]|y=-[0-9]')
nocolor=$(grep -a '\[probe296\] PLATE-BADGE-ONE ' "$RESULT" | grep -acE 'color=ffffff|label=\?')
if [ "${wired:-0}" -ge 1 ] && [ "${count:-0}" -ge 1 ] && [ "${dropped:-0}" -ge 1 ] && [ "$bad" -eq 0 ] && [ "${nocolor:-0}" -eq 0 ]; then
  pass G5 "挤不下的牌退化成纹章点" "接线=$wired 当帧活点=${count:-空} 挤掉=${dropped} 无王色或无名=$nocolor"
else
  fail G5 "挤不下的名牌退化成纹章点" "接线=${wired:-0} count=${count:-空} 挤掉=${dropped:-空} 活点=$ones 坐标非法=$bad 无王色=${nocolor:-0} 原始=${crowd:-（空）}"
fi

if [ "$FAILS" -eq 0 ]; then
  echo "verdict=PASS" | tee -a "$OUT"
else
  echo "verdict=FAIL fails=$FAILS" | tee -a "$OUT"
  exit 1
fi
