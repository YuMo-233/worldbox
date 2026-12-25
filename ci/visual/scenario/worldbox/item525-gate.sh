#!/usr/bin/env bash
# Item 525（世界面板事件颗粒度筛选）画面判据：只读 item525-readings.txt（场景落下）+ 静态 DOM 结构，不读像素。
# 判什么：
#   1) 默认档 = 要事，杂事折成摘要行，默认只露一个档位下拉；
#   2) 点开下拉有 4 项，前三项是可点的三档，「高级…」是功能项、点它打开高级设置浮层（有分类 chips 与还原默认）；
#   3) 三档切换真的换了档，「全部」档不再折叠；
#   4) 名字加粗、名字用「」括起、下划线只标专名（固定样例自检 + 真实日志行两条路都验）。
# 判据只认读数不认像素；任何一条不满足就 FAIL_N>0，verdict 一律 FAIL。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../.." && pwd)"
RESULT="${1:-${VB_OUT_DIR:-$REPO/build}/item525-readings.txt}"
HTML="$REPO/src/main/resources/worldbox/pages/hud/eventlog.html"
PASS_N=0; FAIL_N=0; SKIP_N=0
pass(){ PASS_N=$((PASS_N + 1)); echo "PASS $*"; }
fail(){ FAIL_N=$((FAIL_N + 1)); echo "FAIL $*"; }
skip(){ SKIP_N=$((SKIP_N + 1)); echo "SKIP $*"; }
verdict(){
  echo "判据汇总：PASS $PASS_N / FAIL $FAIL_N / SKIP $SKIP_N"
  if [ "$FAIL_N" -eq 0 ] && [ "$PASS_N" -gt 0 ]; then echo "verdict=PASS"; exit 0; else echo "verdict=FAIL"; exit 1; fi
}
if [ ! -s "$RESULT" ]; then echo "FAIL 读数文件不在：$RESULT"; FAIL_N=$((FAIL_N + 1)); verdict; fi

# ---- 读数取值工具（和 item413-gate.sh 同一套路子，不放宽既有口径）----
# LOG-FOLD 是摘要行（每档只打一条），LOG-FOLDROW 是逐条摘要行，前缀不同、不能混。
fold_of(){ grep -aF "  probe $1 LOG-FOLD " "$RESULT" | tail -1 | sed "s/^  probe $1 //"; }
tier_of(){ grep -aF "  probe $1 LOG-TIER " "$RESULT" | tail -1 | sed "s/^  probe $1 //"; }
field_of(){ local line="$1" key="$2" rest; rest="${line#*${key}=}"; [ "$rest" = "$line" ] && return 0; printf "%s" "${rest%% *}"; }
count_probe(){ grep -aFc "  probe $1 $2" "$RESULT" || true; }
style_lines(){ grep -aF "  probe $1 LOG-STYLE " "$RESULT"; }
box_of(){ grep -aF "  $1 框 $2 " "$RESULT" | tail -1 | sed "s/^  $1 框 $2 //"; }
text_of(){ grep -aF "  $1 文本 $2 " "$RESULT" | tail -1 | sed "s/^  $1 文本 $2 //"; }
class_of(){ grep -aF "  $1 class $2 " "$RESULT" | tail -1 | sed "s/^  $1 class $2 //"; }
ch_of(){ grep -aF "  $1 计数 $2 " "$RESULT" | tail -1 | sed "s/^  $1 计数 $2 //"; }
nth(){ printf "%s" "$1" | cut -d" " -f"$2"; }
is_num(){ case "$1" in ""|*[!0-9]*) return 1;; *) return 0;; esac; }

# ---- S：静态 DOM 结构（下拉必须落在面板内部，否则会被 #eventlog 的 overflow:hidden 裁掉）----
S1=$(python3 - "$HTML" <<'PY'
import sys
from html.parser import HTMLParser
class P(HTMLParser):
    VOID = {"br", "img", "input", "meta", "link", "hr"}
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.stack = []
        self.parent = {}
    def handle_starttag(self, tag, attrs):
        d = dict(attrs)
        i = d.get("id")
        if i:
            self.parent[i] = self.stack[-1][1] if self.stack else ""
        if tag not in self.VOID:
            self.stack.append((tag, i or ""))
    def handle_endtag(self, tag):
        if tag in self.VOID:
            return
        for k in range(len(self.stack) - 1, -1, -1):
            if self.stack[k][0] == tag:
                del self.stack[k:]
                break
p = P()
p.feed(open(sys.argv[1], encoding="utf-8").read())
print("parent#log-tier-menu=%s" % p.parent.get("log-tier-menu", "<missing>"))
print("parent#log-more=%s" % p.parent.get("log-more", "<missing>"))
PY
)
P_MENU=$(printf "%s\n" "$S1" | grep -aF "parent#log-tier-menu=" | cut -d= -f2 | head -1)
if [ "$P_MENU" = "eventlog" ]; then
  pass "S1 下拉菜单的父元素是 #eventlog（菜单在面板内部，不会被面板 overflow 裁掉）"
else
  fail "S1 下拉菜单父元素不对：parent#log-tier-menu=$P_MENU（要 eventlog）"
fi

# ---- C：默认态（tag 01）----
C1P=$(field_of "$(tier_of 01)" preset)
if [ "$C1P" = "KEY" ]; then pass "C1 默认档就是要事（preset=KEY）"; else fail "C1 默认档不是要事：preset=$C1P（要 KEY）"; fi
C2=$(box_of 01 "#log-tier-menu")
if [ "$C2" = "没量到" ] || [ "$C2" = "0 0 0 0" ]; then pass "C2 默认态下拉是收起的（#log-tier-menu 无框/零尺寸）"; else fail "C2 默认态下拉没收起：#log-tier-menu 框=$C2"; fi
C3=$(box_of 01 "#log-tier")
C3w=$(nth "$C3" 3); C3h=$(nth "$C3" 4); C3T=$(text_of 01 "#log-tier")
if is_num "$C3w" && is_num "$C3h" && [ "$C3w" -ge 20 ] && [ "$C3h" -ge 10 ] && printf "%s" "$C3T" | grep -aqF "要事"; then
  pass "C3 默认态标题行右上有档位下拉按钮（${C3w}x${C3h} 文本=${C3T}）"
else
  fail "C3 默认态档位下拉按钮不对：框=$C3 文本=$C3T"
fi
C4=$(count_probe 01 "LOG-FOLDROW ")
if [ "$C4" -ge 1 ]; then pass "C4 默认态杂事折成了摘要行（LOG-FOLDROW $C4 行）"; else fail "C4 默认态没有摘要行（LOG-FOLDROW 0 行）"; fi
C5=$(field_of "$(fold_of 01)" expanded)
if [ "$C5" = "0" ]; then pass "C5 默认态正文是收起的（expanded=0）"; else fail "C5 默认态正文不是收起的：expanded=$C5"; fi
C6=$(count_probe 01 "LOG row=")
if [ "$C6" -ge 1 ]; then pass "C6 既有 item296 的行读数没被动（LOG row= $C6 行）"; else fail "C6 既有行读数丢了（LOG row= 0 行），item296 门禁会被带崩"; fi
C7=$(count_probe 01 "LOG-FOLD ")
if [ "$C7" -ge 1 ]; then pass "C7 既有 item413 的摘要行读数没被动（LOG-FOLD $C7 行）"; else fail "C7 摘要行读数丢了（LOG-FOLD 0 行），item413 门禁会被带崩"; fi

# ---- D：点开下拉（tag 02）----
D1=$(box_of 02 "#log-tier-menu")
D1w=$(nth "$D1" 3); D1h=$(nth "$D1" 4)
if is_num "$D1w" && is_num "$D1h" && [ "$D1w" -ge 40 ] && [ "$D1h" -ge 50 ]; then
  pass "D1 点档位按钮后下拉真的展开（#log-tier-menu ${D1w}x${D1h}）"
else
  fail "D1 点档位按钮后下拉没展开：#log-tier-menu 框=$D1"
fi
D2OK=1; D2BAD=""
for i in 0 1 2 3; do
  b=$(box_of 02 "#tier-item-$i")
  bw=$(nth "$b" 3); bh=$(nth "$b" 4)
  if is_num "$bw" && is_num "$bh" && [ "$bw" -ge 20 ] && [ "$bh" -ge 10 ]; then :; else D2OK=0; D2BAD="$D2BAD #tier-item-$i=$b"; fi
done
if [ "$D2OK" -eq 1 ]; then pass "D2 下拉四项都各自有框（#tier-item-0..3 都在）"; else fail "D2 下拉有项没框：$D2BAD"; fi
D3A=$(text_of 02 "#tier-item-0"); D3B=$(text_of 02 "#tier-item-1"); D3C=$(text_of 02 "#tier-item-2")
if printf "%s" "$D3A" | grep -aqF "要事" && printf "%s" "$D3B" | grep -aqF "常规" && printf "%s" "$D3C" | grep -aqF "全部"; then
  pass "D3 下拉前三项文案对（$D3A / $D3B / $D3C）"
else
  fail "D3 下拉前三项文案不对（$D3A / $D3B / $D3C）"
fi
# ---- D4：高级… 是功能项，点它打开 D3 高级设置浮层（可点开、有分类 chips、有还原默认）----
D4T=$(text_of 02 "#tier-item-3")
D4ADV=$(class_of 06 "#log-adv")
D4RES=$(text_of 06 "#log-adv-restore")
D4CHIP=$(ch_of 06 ".wb-log-adv-chip")
if printf "%s" "$D4T" | grep -aqF "高级" && printf "%s" "$D4ADV" | grep -aqF "wb-open" && printf "%s" "$D4RES" | grep -aqE "还原默认|Restore" && [ "${D4CHIP:-0}" -ge 1 ]; then
  pass "D4 点「高级…」打开 D3 高级浮层（项=$D4T 浮层=${D4ADV} chips=${D4CHIP} 还原默认=${D4RES}）"
else
  fail "D4 高级浮层没落实：项=$D4T 浮层 class=$D4ADV 还原默认=$D4RES chips=$D4CHIP"
fi

# ---- E：三档切换真的换了档（tag 03 常规 / tag 04 全部）----
E1P=$(field_of "$(tier_of 03)" preset)
E1T=$(text_of 03 "#log-tier")
if [ "$E1P" = "NORMAL" ] && printf "%s" "$E1T" | grep -aqF "常规"; then pass "E1 点「常规」真的切了档（preset=$E1P 按钮=$E1T）"; else fail "E1 点「常规」没切对：preset=$E1P 按钮=$E1T"; fi
E2P=$(field_of "$(tier_of 04)" preset)
E2T=$(text_of 04 "#log-tier")
if [ "$E2P" = "ALL" ] && printf "%s" "$E2T" | grep -aqF "全部"; then pass "E2 点「全部」真的切了档（preset=$E2P 按钮=$E2T）"; else fail "E2 点「全部」没切对：preset=$E2P 按钮=$E2T"; fi
E3SEEN=0; E3MISS=""
for p in KEY NORMAL ALL; do
  if grep -aF "preset=$p " "$RESULT" | grep -aqF "LOG-TIER"; then E3SEEN=$((E3SEEN + 1)); else E3MISS="$E3MISS $p"; fi
done
if [ "$E3SEEN" -eq 3 ]; then pass "E3 三档（要事 / 常规 / 全部）都验证过"; else fail "E3 三档没跑全：缺$E3MISS"; fi
E4F=$(field_of "$(tier_of 04)" folded)
if [ "$E4F" = "0" ]; then pass "E4「全部」档不再折叠（摘要行 folded=0）"; else fail "E4「全部」档还在折叠：folded=$E4F"; fi

# ---- H：高级… 一期占位，点了不该改档 ----
P6=$(field_of "$(tier_of 06)" preset)
if [ "$P6" = "ALL" ]; then
  pass "H1 点灰掉的「高级…」不改档（还是 preset=$P6）"
else
  fail "H1 点「高级…」把档改了：preset=$P6（该保持 ALL）"
fi

# ---- G：名字样式（固定样例自检 + 真实日志行）----
SYN=$(grep -aF "  probe 05-synth LOG-SYNTH " "$RESULT" | tail -1 | sed "s/^  probe 05-synth //")
if [ -z "$SYN" ]; then fail "G0 探针 style 没打出 LOG-SYNTH"; else pass "G0 探针 style 打出了 LOG-SYNTH（名字样式自检有读数）"; fi
SB=$(field_of "$SYN" bold); SU=$(field_of "$SYN" underline); SQ=$(field_of "$SYN" quote); SN=$(field_of "$SYN" names); SP=$(field_of "$SYN" plain)
if [ "$SB" = "8" ]; then pass "G1 名字整串加粗（样例两条名字 → bold=8）"; else fail "G1 加粗读数不对：bold=$SB（要 8）"; fi
if [ "$SU" = "2" ]; then pass "G2 下划线只标专名（样例两条名字只有 2 段专名 → underline=2）"; else fail "G2 下划线读数不对：underline=$SU（要 2）"; fi
if [ "$SQ" = "2" ]; then pass "G3 名字用「」括起（样例两条名字 → quote=2）"; else fail "G3 「」对数不对：quote=$SQ（要 2）"; fi
if printf "%s" "$SP" | grep -aqF "「青禾自治领」与「铁原部」交战" && ! printf "%s" "$SP" | grep -aqF "「「"; then
  pass "G4 样例渲染成「青禾自治领」与「铁原部」交战，没有双层嵌套"
else
  fail "G4 样例渲染不对：plain=$SP"
fi
if [ "$SN" = "青禾自治领:2:3;铁原部:2:1" ]; then
  pass "G5 专名/通名切分对（青禾自治领=专2通3、铁原部=专2通1，通名没被并进专名）"
else
  fail "G5 专名/通名切分不对：names=$SN（要 青禾自治领:2:3;铁原部:2:1）"
fi

# 真实行：所有 LOG-STYLE 行里，有名字的必须 bold==4×名字数、underline==名字数、quote==名字数；
# 没名字的必须 underline==0（不随便划）。
NAMED_OK=1; NAMED_N=0; NAME_BAD=""
NONE_OK=1; NONE_N=0; NONE_BAD=""
while IFS= read -r line; do
  [ -z "$line" ] && continue
  names=$(field_of "$line" names); bold=$(field_of "$line" bold); u=$(field_of "$line" underline); q=$(field_of "$line" quote)
  n=0
  if [ -n "$names" ] && [ "$names" != "none" ]; then
    rest="$names"
    while [ -n "$rest" ]; do
      n=$((n + 1))
      if printf "%s" "$rest" | grep -aqF ";"; then rest="${rest#*;}"; else rest=""; fi
    done
    NAMED_N=$((NAMED_N + 1))
    if ! is_num "$bold" || [ "$bold" -ne $((4 * n)) ] || ! is_num "$u" || [ "$u" -ne "$n" ] || ! is_num "$q" || [ "$q" -ne "$n" ]; then
      NAMED_OK=0; NAME_BAD="$NAME_BAD (names=$names bold=$bold underline=$u quote=$q)"
    fi
  else
    NONE_N=$((NONE_N + 1))
    if ! is_num "$u" || [ "$u" -ne 0 ]; then
      NONE_OK=0; NONE_BAD="$NONE_BAD underline=$u"
    fi
  fi
done < <(grep -aF -e "  probe 01 LOG-STYLE " -e "  probe 02 LOG-STYLE " -e "  probe 03 LOG-STYLE " -e "  probe 04 LOG-STYLE " -e "  probe 05-style LOG-STYLE " "$RESULT")
if [ "$NAMED_N" -ge 1 ]; then
  pass "G6 真实日志行里确实有带实体名的行（$NAMED_N 行）"
else
  fail "G6 真实日志行里没有带实体名的行（世界没造出带名字的事，别用判据掩盖）"
fi
if [ "$NAMED_OK" -eq 1 ]; then pass "G7 真实行名字样式一致（每行 bold=4×名字数、underline=名字数、quote=名字数）"; else fail "G7 真实行名字样式不一致：$NAME_BAD"; fi
if [ "$NONE_OK" -eq 1 ]; then pass "G8 没名字的日志行没有乱划下划线（$NONE_N 行 underline 全 0）"; else fail "G8 没名字的日志行被划了线：$NONE_BAD"; fi

verdict
