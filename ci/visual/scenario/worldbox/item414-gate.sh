#!/usr/bin/env bash
# Item 414 离线门禁：读 item414-hud 场景落盘的 DOM 读数，断言功能语义（可见性/宽度/文本/颜色/位置/开关），不读像素。
# 用法: item414-gate.sh [readings 文件]
set -uo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../../.." && pwd)"
RESULT="${1:-${VB_OUT_DIR:-$REPO/build}/item414-hud-readings.txt}"
SHOT_DIR="${VB_SHOT_DIR:-$REPO/docs/debug_shots/item414-hud}"
PASS=0; FAIL=0; FAILURES=()
ok() { PASS=$((PASS+1)); echo "  PASS $1"; }
bad() { FAIL=$((FAIL+1)); FAILURES+=("$1"); echo "  FAIL $1"; }
box_line() { grep -F "  $1 框 $2 " "$RESULT" | head -1; }
box_present() { box_line "$1" "$2" | grep -qv '没量到'; }
box_absent() { box_line "$1" "$2" | grep -q '没量到'; }
box_field() { box_line "$1" "$2" | sed "s/^.* 框 [^ ]* //" | awk -v i="$3" '{print $i}'; }
text_of() { grep -F "  $1 文本 $2 " "$RESULT" | head -1 | sed "s/^.* 文本 [^ ]* //"; }
css_of() { grep -F "  $1 display $2 " "$RESULT" | head -1 | sed "s/^.* display [^ ]* //"; }
num_in() { awk -v v="$1" -v lo="$2" -v hi="$3" 'BEGIN{exit !(v!="" && v>=lo && v<=hi)}'; }

echo "== Item 414 门禁：退役左侧重复选择面板 #panel，只剩右上 #selpanel =="
if [ ! -s "$RESULT" ]; then
  echo "  FAIL 读数文件不存在或为空：$RESULT"
  echo "verdict=FAIL (failures=1)"
  exit 1
fi

# ---- 四张实拍都在且非空 ----
for s in 01-city 02-army 03-panel-off 04-panel-on; do
  f="$SHOT_DIR/$s.png"
  if [ -s "$f" ] && [ "$(stat -c%s "$f" 2>/dev/null || echo 0)" -gt 10000 ]; then
    ok "截图 $s.png 存在且非空"
  else
    bad "截图 $s.png 缺失或过小（$f）"
  fi
done

# ---- 01 选城态 ----
if box_present 01 "#selpanel"; then
  w=$(box_field 01 "#selpanel" 3); h=$(box_field 01 "#selpanel" 4); x=$(box_field 01 "#selpanel" 1)
  if num_in "$w" 174 178; then ok "01 #selpanel 宽 $w = 本档位预算 176"; else bad "01 #selpanel 宽 $w ≠ 176"; fi
  if num_in "$h" 20 400; then ok "01 #selpanel 高 $h 有实际内容"; else bad "01 #selpanel 高 $h 不合理"; fi
  if num_in "$x" 500 854; then ok "01 #selpanel 在右侧（x=$x）"; else bad "01 #selpanel 不在右侧（x=$x）"; fi
else
  bad "01 选城态 #selpanel 没量到框"
fi
if box_absent 01 "#panel"; then ok "01 旧左面板 #panel 不存在"; else bad "01 旧左面板 #panel 仍在场"; fi
if box_present 01 "#eventlog"; then
  ey=$(box_field 01 "#eventlog" 2); ex=$(box_field 01 "#eventlog" 1); ew=$(box_field 01 "#eventlog" 3)
  if num_in "$ey" 48.5 51.5; then ok "01 #eventlog 顶边 $ey = 固定锚点 50"; else bad "01 #eventlog 顶边 $ey ≠ 50"; fi
  if num_in "$ex" 0 16; then ok "01 #eventlog 贴左（x=$ex）"; else bad "01 #eventlog 左缘 $ex 不在 [0,16]"; fi
  if num_in "$ew" 174 178; then ok "01 #eventlog 宽 $ew = 本档位预算 176"; else bad "01 #eventlog 宽 $ew ≠ 176"; fi
else
  bad "01 #eventlog 没量到框"
fi
bg=$(css_of 01 "#selpanel")
if [ -n "$bg" ] && ! echo "$bg" | grep -qiE 'transparent|rgba\(0,0,0,0\)'; then
  ok "01 #selpanel 有背景色读数（$bg）"
else
  bad "01 #selpanel 背景色读数缺失或透明（$bg）"
fi
t01=$(text_of 01 "#selpanel" | sed 's/^ *//;s/ *$//')
if [ -n "$t01" ] && [ "$t01" != "空" ]; then ok "01 #selpanel 文本非空"; else bad "01 #selpanel 文本为空"; fi

# ---- 02 选军态 ----
if box_present 02 "#selpanel"; then
  w=$(box_field 02 "#selpanel" 3); h=$(box_field 02 "#selpanel" 4)
  if num_in "$w" 174 178; then ok "02 #selpanel 宽 $w = 176"; else bad "02 #selpanel 宽 $w ≠ 176"; fi
  if num_in "$h" 20 400; then ok "02 #selpanel 高 $h 有实际内容"; else bad "02 #selpanel 高 $h 不合理"; fi
else
  bad "02 选军态 #selpanel 没量到框"
fi
if box_absent 02 "#panel"; then ok "02 旧左面板 #panel 不存在"; else bad "02 旧左面板 #panel 仍在场"; fi
t02=$(text_of 02 "#selpanel" | sed 's/^ *//;s/ *$//')
if [ -n "$t02" ] && [ "$t02" != "空" ]; then ok "02 #selpanel 文本非空"; else bad "02 #selpanel 文本为空"; fi
if [ -n "$t01" ] && [ -n "$t02" ] && [ "$t01" != "$t02" ]; then
  ok "01/02 #selpanel 内容随选中对象切换（城 vs 军）"
else
  bad "01/02 #selpanel 文本相同或为空，未随选中对象切换"
fi

# ---- 03/04 panel 开关 ----
if box_absent 03 "#selpanel"; then ok "03 ui panel off 把右上 #selpanel 整块藏掉"; else bad "03 ui panel off 后 #selpanel 仍在"; fi
if box_absent 03 "#panel"; then ok "03 旧左面板 #panel 不存在"; else bad "03 旧左面板 #panel 仍在场"; fi
if box_present 04 "#selpanel"; then ok "04 ui panel on 让右上 #selpanel 回来"; else bad "04 ui panel on 后 #selpanel 没回来"; fi
if box_absent 04 "#panel"; then ok "04 旧左面板 #panel 不存在"; else bad "04 旧左面板 #panel 仍在场"; fi

echo "通过 $PASS，失败 $FAIL"
for f in "${FAILURES[@]:-}"; do [ -n "$f" ] && echo "  - $f"; done
if [ "$FAIL" -eq 0 ]; then echo "verdict=PASS (failures=0)"; exit 0; else echo "verdict=FAIL (failures=$FAIL)"; exit 1; fi
