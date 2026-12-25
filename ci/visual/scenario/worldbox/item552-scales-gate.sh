#!/usr/bin/env bash
# Item 552 三档缩放实拍判据：只查读数与出图，不碰既有门禁（item525-gate.sh 单档把关 D1/D2/D3）。
# 三档（tier-2 / tier-3 / tier-auto）每档都要过：
#   ① 默认档=preset KEY（要事）；② #log-tier 文本=要事；③ 档位菜单 4 项有框；
#   ④ 高级浮层打开（class 含 wb-open）；⑤ 分类 chips ≥ 33；⑥ 默认态与浮层两张 PNG 非空。
set -uo pipefail
RESULT="${1:-${VB_OUT_DIR:-$REPO/build}/item552-scales-readings.txt}"
SHOT_DIR="${VB_SHOT_DIR:-docs/debug_shots/item552-scales}"
[ -f "$RESULT" ] || { echo "读不到读数文件：$RESULT"; exit 1; }
P=0; F=0; SKIP=0
ok(){ echo "PASS $1 $2"; P=$((P+1)); }
bad(){ echo "FAIL $1 $2"; F=$((F+1)); }
skip(){ echo "SKIP $1 $2"; SKIP=$((SKIP+1)); }
field_of(){ local line="$1" key="$2" rest; rest="${line#*${key}=}"; [ "$rest" = "$line" ] && return 0; printf "%s" "${rest%% *}"; }
probe_line(){ grep -aF "  probe $1 LOG-TIER " "$RESULT" | tail -1; }
dom_text(){ grep -aF "  $1 文本 $2 " "$RESULT" | tail -1 | sed "s/^  $1 文本 $2 //"; }
dom_class(){ grep -aF "  $1 class $2 " "$RESULT" | tail -1 | sed "s/^  $1 class $2 //"; }
dom_count(){ grep -aF "  $1 计数 $2 " "$RESULT" | tail -1 | sed "s/^  $1 计数 $2 //"; }
has_box(){ grep -aqF "  $1 框 $2 " "$RESULT" && ! grep -aqF "  $1 框 $2 没量到" "$RESULT"; }
shot_bytes(){ grep -aF "  shot $SHOT_DIR/$1 " "$RESULT" | tail -1 | sed -E "s/.*bytes=([0-9]+).*/\1/"; }
for t in tier-2 tier-3 tier-auto; do
  echo "---- $t ----"
  # ① 默认档=preset KEY
  preset=$(field_of "$(probe_line "$t-def")" preset)
  if [ "$preset" = KEY ]; then ok "$t" "默认档=要事（preset=KEY）"; else bad "$t" "默认档应为 KEY，实际=${preset:-无}"; fi
  # ② #log-tier 文本=要事
  txt=$(dom_text "$t-def" "#log-tier")
  if printf "%s" "$txt" | grep -aqF "要事"; then ok "$t" "标题行下拉=要事▾（$txt）"; else bad "$t" "标题行下拉应为要事，实际=${txt:-空}"; fi
  # ③ 档位菜单 + 高级项有框
  if has_box "$t-menu" "#log-tier-menu"; then ok "$t" "档位菜单展开有框"; else bad "$t" "档位菜单没量到框"; fi
  if has_box "$t-menu" "#tier-item-3"; then ok "$t" "高级项有框"; else bad "$t" "高级项没量到框"; fi
  # ④ 高级浮层打开
  cls=$(dom_class "$t-adv" "#log-adv")
  if printf "%s" "$cls" | grep -aqF "wb-open"; then ok "$t" "高级浮层已打开（$cls）"; else bad "$t" "高级浮层未打开（class=${cls:-无}）"; fi
  # ⑤ 分类 chips ≥ 33
  n=$(dom_count "$t-adv" ".wb-log-adv-chip")
  if [ -n "$n" ] && [ "$n" -ge 33 ] 2>/dev/null; then ok "$t" "分类 chips=$n（≥33）"; else bad "$t" "分类 chips=${n:-0}（应≥33）"; fi
  # 还原默认按钮文本不为空（不是原始 key）
  rst=$(dom_text "$t-adv" "#log-adv-restore")
  if printf "%s" "$rst" | grep -aqE "还原默认|Restore" && ! printf "%s" "$rst" | grep -aqF "worldbox."; then ok "$t" "还原默认文案=$rst"; else bad "$t" "还原默认文案异常=${rst:-空}"; fi
  # ⑥ 两张 PNG 非空
  for png in "$t-default.png" "$t-adv.png"; do
    b=$(shot_bytes "$png")
    if [ -n "$b" ] && [ "$b" -gt 1500 ] 2>/dev/null; then ok "$t" "$png 非空（$b B）"; else bad "$t" "$png 空或过小（${b:-无} B）"; fi
  done
done
echo "判据汇总：PASS $P / FAIL $F / SKIP $SKIP"
if [ "$F" -gt 0 ]; then echo "verdict=FAIL"; exit 1; fi
echo "verdict=PASS"
exit 0
