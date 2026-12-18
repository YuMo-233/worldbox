#!/usr/bin/env bash
# Item 413 判据：只读 item413-logfold-readings.txt（场景落下）+ 静态 DOM 结构，不读像素。
# 判什么：默认只露 4 行且有独立 +N 按钮；点击后 12 行全露、面板补高且位置不动；
#         落盘 rows=12/height；重开客户端仍 expanded=1、visible=12、高度不变。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../.." && pwd)"
RESULT="${1:-${VB_OUT_DIR:-$REPO/build}/item413-logfold-readings.txt}"
SHOT_DIR="${VB_SHOT_DIR:-$REPO/docs/debug_shots/item413-logfold}"
PASS_N=0; FAIL_N=0; SKIP_N=0
pass(){ PASS_N=$((PASS_N + 1)); echo "PASS $*"; }
fail(){ FAIL_N=$((FAIL_N + 1)); echo "FAIL $*"; }
verdict(){
  echo "判据汇总：PASS $PASS_N / FAIL $FAIL_N / SKIP $SKIP_N"
  if [ "$FAIL_N" -eq 0 ] && [ "$PASS_N" -gt 0 ]; then echo "verdict=PASS"; exit 0; else echo "verdict=FAIL"; exit 1; fi
}
if [ ! -s "$RESULT" ]; then echo "FAIL 读数文件不在：$RESULT"; FAIL_N=$((FAIL_N + 1)); verdict; fi
fold_of(){ grep -aE "^  probe $1 LOG-FOLD " "$RESULT" | tail -1 | sed "s/^  probe $1 //"; }
field_of(){ local s=" $1 "; printf '%s' "$s" | sed -n "s/.* $2=\([^ ]*\).*/\1/p" | head -1; }
fold_field(){ field_of "$(fold_of "$1")" "$2"; }
probe_rows(){ # 最近一段该 tag 的 LOG row 中 h>0.5 的条数
  awk -v t="$1" '
    $0 ~ "^  probe " t " LOG-FILTER " {start=NR; c=0}
    start>0 && $0 ~ "^  probe " t " LOG row=" {
      h=0; for(i=1;i<=NF;i++) if($i ~ /^h=/){split($i,a,"="); h=a[2]+0}
      if(h>0.5) c++
    }
    END{print c+0}
  ' "$RESULT"
}
dom_box(){ # <tag> <sel> → "x y w h" 或 no-box
  local line
  line=$(grep -aF "  $1 框 $2 " "$RESULT" | tail -1)
  if [ -z "$line" ] || printf '%s' "$line" | grep -q '没量到'; then echo "no-box"; return 0; fi
  printf '%s\n' "$line" | awk '{print $(NF-3), $(NF-2), $(NF-1), $NF}'
}
dom_text(){
  local line
  line=$(grep -aF "  $1 文本 $2 " "$RESULT" | tail -1)
  printf '%s' "$line" | sed -E "s/^  $1 文本 $2 ?//; s/[[:space:]]+$//"
}
dom_class(){
  local line
  line=$(grep -aF "  $1 class $2 " "$RESULT" | tail -1)
  printf '%s' "$line" | sed -E "s/^  $1 class $2 ?//; s/[[:space:]]+$//"
}
persist_of(){ # <tag>
  local line
  line=$(grep -aE "^  persist $1( |$)" "$RESULT" | tail -1)
  printf '%s' "$line" | sed -E "s/^  persist $1 ?//; s/[[:space:]]+$//"
}
is_num(){ printf '%s' "$1" | grep -Eq '^-?[0-9]+([.][0-9]+)?$'; }
num_abs_le(){ awk -v a="$1" -v b="$2" -v t="$3" 'BEGIN{d=a-b; if(d<0)d=-d; exit !(d<=t)}'; }
box_min(){ [ "$1" != no-box ] && [ -n "$2" ] && awk -v w="$1" -v h="$2" -v mw="$3" -v mh="$4" 'BEGIN{exit !(w+0>=mw+0 && h+0>=mh+0)}'; }
box_pos(){ box_min "$1" "$2" 0.5 0.5; }

# ---------------- S 结构：+N 必须是标题行外的独立元素 ----------------
PARENT=$(python3 - "$REPO/src/main/resources/worldbox/pages/hud/eventlog.html" <<'PY'
from html.parser import HTMLParser
import sys
VOID={'meta','link','br','hr','img','input','source','area','base','col','embed','param','track','wbr'}
class P(HTMLParser):
    def __init__(self):
        super().__init__(); self.stack=[]; self.parent='missing'
    def handle_starttag(self, tag, attrs):
        a=dict(attrs)
        if a.get('id')=='log-more': self.parent=self.stack[-1][1] if self.stack else 'none'
        if tag not in VOID: self.stack.append((tag, a.get('id') or ''))
    def handle_endtag(self, tag):
        for i in range(len(self.stack)-1, -1, -1):
            if self.stack[i][0]==tag:
                del self.stack[i:]; break
p=P(); p.feed(open(sys.argv[1], encoding='utf-8').read()); print(p.parent)
PY
)
if [ "$PARENT" = eventlog ]; then
  pass "S1 #log-more 的父元素是 #eventlog（不在 #log-handle / #log-title 里）"
else
  fail "S1 #log-more 父元素应为 eventlog，实际 $PARENT"
fi

# ---------------- C 默认折叠态 ----------------
C1=$(fold_of 01)
C_EXP=$(field_of "$C1" expanded); C_VIS=$(field_of "$C1" visible); C_HID=$(field_of "$C1" hidden)
C_H=$(field_of "$C1" height); C_MORE=$(field_of "$C1" more)
if [ "$C_EXP" = 0 ] && [ "$C_VIS" = 4 ] && is_num "$C_HID" && [ "$C_HID" -ge 8 ]; then
  pass "C1 默认探针 expanded=0 visible=4 hidden=$C_HID（$C1）"
else
  fail "C1 默认探针不对（实际：${C1:-无}）"
fi
C_ROWS=$(probe_rows 01)
if [ "$C_ROWS" -eq 4 ]; then
  pass "C2 默认语义可见行数=4（LOG row 中 h>0 的条数）"
else
  fail "C2 默认可见行数应为 4，实际 $C_ROWS"
fi
read -r CX1 CY1 CW1 CH1 <<<"$(dom_box 01 '#eventlog')"
read -r MX1 MY1 MW1 MH1 <<<"$(dom_box 01 '#log-more')"
if box_min "$MW1" "$MH1" 24 24; then
  pass "C3 默认 #log-more 有可点击框 ${MW1}x${MH1}（>=24x24）"
else
  fail "C3 默认 #log-more 框太小或没量到：${MW1:-?}x${MH1:-?}"
fi
MORE_TXT=$(dom_text 01 '#log-more'); MORE_CLS=$(dom_class 01 '#log-more')
if printf '%s' "$MORE_TXT" | grep -Eq '^\+[0-9]+$' && printf '%s' " $MORE_CLS " | grep -q ' wb-log-more '; then
  pass "C4 #log-more 文案「$MORE_TXT」且挂 wb-log-more 类"
else
  fail "C4 #log-more 文案/类不对：文本「$MORE_TXT」class「$MORE_CLS」"
fi
if is_num "$C_H" && awk -v h="$C_H" 'BEGIN{exit !(h>60)}' && box_pos "$CW1" "$CH1"; then
  pass "C5 默认面板框 ${CW1}x${CH1}，探针高度 $C_H px（仍保留默认预算高度）"
else
  fail "C5 默认面板框/高度异常：${CW1:-?}x${CH1:-?} height=${C_H:-?}"
fi
read -r HX1 HY1 HW1 HH1 <<<"$(dom_box 01 '#log-handle')"
if box_pos "$HW1" "$HH1"; then
  pass "C6 默认拖动把手 #log-handle 有非零框 ${HW1}x${HH1}"
else
  fail "C6 默认 #log-handle 没框或零框：${HW1:-?}x${HH1:-?}"
fi

# ---------------- E 展开态 ----------------
E1=$(fold_of 03)
E_EXP=$(field_of "$E1" expanded); E_VIS=$(field_of "$E1" visible); E_HID=$(field_of "$E1" hidden)
E_H=$(field_of "$E1" height); E_MORE=$(field_of "$E1" more)
if [ "$E_EXP" = 1 ] && [ "$E_VIS" = 12 ] && [ "$E_HID" = 0 ] && [ "$E_MORE" = 0 ]; then
  pass "E1 展开探针 expanded=1 visible=12 hidden=0 more=0"
else
  fail "E1 展开探针不对（实际：${E1:-无}）"
fi
E_ROWS=$(probe_rows 03)
if [ "$E_ROWS" -eq 12 ]; then
  pass "E2 展开后语义可见行数=12（LOG row 中 h>0 的条数）"
else
  fail "E2 展开后可见行数应为 12，实际 $E_ROWS"
fi
read -r MX3 MY3 MW3 MH3 <<<"$(dom_box 03 '#log-more')"
if [ "$E_MORE" = 0 ] && { [ "$MX3" = no-box ] || awk -v w="${MW3:-0}" -v h="${MH3:-0}" 'BEGIN{exit !(w+0<=0.5 || h+0<=0.5)}'; }; then
  pass "E3 展开后 +N 退场（probe more=0，框不可见/零框）"
else
  fail "E3 展开后 +N 还在：more=$E_MORE box=${MW3:-?}x${MH3:-?}"
fi
if is_num "$C_H" && is_num "$E_H" && awk -v a="$E_H" -v b="$C_H" 'BEGIN{exit !(a>b+20)}'; then
  pass "E4 展开高度 $E_H px > 默认 $C_H px + 20（真补高装下 12 行）"
else
  fail "E4 展开高度没长够：默认 ${C_H:-?} → 展开 ${E_H:-?}"
fi
read -r CX3 CY3 CW3 CH3 <<<"$(dom_box 03 '#eventlog')"
if is_num "$CX1" && is_num "$CX3" && is_num "$CY1" && is_num "$CY3" \
   && num_abs_le "$CX1" "$CX3" 1 && num_abs_le "$CY1" "$CY3" 1; then
  pass "E5 点 +N 未拖走面板：位置 ($CX1,$CY1) → ($CX3,$CY3)"
else
  fail "E5 点 +N 后面板位置变了：(${CX1:-?},${CY1:-?}) → (${CX3:-?},${CY3:-?})"
fi
read -r HX3 HY3 HW3 HH3 <<<"$(dom_box 03 '#log-handle')"
if box_pos "$HW3" "$HH3"; then
  pass "E6 展开后 #log-handle 仍在且有非零框 ${HW3}x${HH3}"
else
  fail "E6 展开后 #log-handle 缺框：${HW3:-?}x${HH3:-?}"
fi
P3=$(persist_of 03)
if printf '%s' "$P3" | grep -Eq '^-?[0-9]+,-?[0-9]+,[0-9]+,[0-9]+([.][0-9]+)?$'; then
  IFS=, read -r PX3 PY3 PR3 PH3 <<<"$P3"
  if [ "$PR3" = 12 ] && is_num "$E_H" && num_abs_le "$PH3" "$E_H" 2; then
    pass "E7 落盘四段「$P3」：rows=12，height=$PH3 对齐展开高度 $E_H"
  else
    fail "E7 落盘 rows/height 不对：$P3（要 rows=12，height≈$E_H）"
  fi
else
  fail "E7 eventlog-pos.txt 不是四段 x,y,rows,height：${P3:-空}"
fi
SHOT_OK=1
for f in 01-default.png 02-expanded.png 01b-default-closeup.png 02b-expanded-closeup.png; do
  if [ -s "$SHOT_DIR/$f" ] && [ "$(stat -c%s "$SHOT_DIR/$f" 2>/dev/null || echo 0)" -gt 3000 ]; then
    :
  else
    SHOT_OK=0; fail "E8 图证据缺失或太小：$SHOT_DIR/$f"
  fi
done
[ "$SHOT_OK" -eq 1 ] && pass "E8 默认/展开截图与近照都存在且非空"

# ---------------- R 重开记忆 ----------------
R1=$(fold_of 05)
R_EXP=$(field_of "$R1" expanded); R_VIS=$(field_of "$R1" visible); R_HID=$(field_of "$R1" hidden); R_H=$(field_of "$R1" height)
if [ "$R_EXP" = 1 ] && [ "$R_VIS" = 12 ] && [ "$R_HID" = 0 ]; then
  pass "R1 重开后探针 expanded=1 visible=12 hidden=0"
else
  fail "R1 重开后探针不对（实际：${R1:-无}）"
fi
R_ROWS=$(probe_rows 05)
if [ "$R_ROWS" -eq 12 ]; then
  pass "R2 重开后语义可见行数=12"
else
  fail "R2 重开后可见行数应为 12，实际 $R_ROWS"
fi
if is_num "$E_H" && is_num "$R_H" && num_abs_le "$R_H" "$E_H" 2; then
  pass "R3 重开高度 $R_H px 与展开高度 $E_H 一致（差≤2）"
else
  fail "R3 重开高度变了：展开 ${E_H:-?} → 重开 ${R_H:-?}"
fi
P5=$(persist_of 05)
if printf '%s' "$P5" | grep -Eq '^-?[0-9]+,-?[0-9]+,[0-9]+,[0-9]+([.][0-9]+)?$'; then
  IFS=, read -r PX5 PY5 PR5 PH5 <<<"$P5"
  if [ "$PR5" = 12 ] && is_num "$E_H" && num_abs_le "$PH5" "$E_H" 2; then
    pass "R4 重开后落盘四段「$P5」：rows=12，height≈$E_H"
  else
    fail "R4 重开后落盘不对：$P5"
  fi
else
  fail "R4 重开后 eventlog-pos.txt 缺失/格式坏：${P5:-空}"
fi
if [ -s "$SHOT_DIR/03-after-restart.png" ] && [ "$(stat -c%s "$SHOT_DIR/03-after-restart.png" 2>/dev/null || echo 0)" -gt 20000 ] && [ -s "$SHOT_DIR/03b-after-restart-closeup.png" ]; then
  pass "R5 重开截图与近照存在且非空"
else
  fail "R5 重开截图缺失或太小：$SHOT_DIR/03-after-restart.png"
fi

verdict
