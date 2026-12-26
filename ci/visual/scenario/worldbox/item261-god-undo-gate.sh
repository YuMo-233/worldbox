#!/usr/bin/env bash
# Item 261 门禁：破坏类点一下直接生效（V1/V2）、俯瞰段落点指示（V3）、9 格热键位置固定（V4）、
# 「撤销」与「铲平」的间距（V5）。
#
# 只读场景脚本（item261-god-undo.sh）落下的东西，不自己拍图、不改判据：
#   $VB_OUT_DIR/item261-evidence.txt  过程记录（回执条数 / 确认行计数 / 槽位映射 / 间距）
#   $VB_OUT_DIR/item261-client.log    客户端日志切片（两次点击区间的落点指示 + 槽位映射的全部行）
#   $VB_OUT_DIR/item261-landing.log   落点指示行与 picktest 交叉对账行
#
# 五条判据都断语义结果，不断几何像素：
#   V1 破坏类点一下就生效、不弹确认：第一次点世界区间内「已发」≥1、没有任何「确认」行、
#      服务端回执条数 +1。
#   V2 再点一次同样直接生效：区间内「已发」≥1、无「确认」行、回执再 +1（无确认条也就没有取消键）。
#   V3 落点指示对准 pick() 的目标格：指示行有格子与屏幕坐标，且把「指示画在屏幕哪」
#      再喂给一条独立的光标射线（/worldbox view picktest），打到的地面格与指示格
#      每一轴相差 <= 1 格（一个方块宽）。
#   V4 连用三个不同能力后，9 格热键里各能力位置与初始一致（读「槽位映射=」全部逐位相等）。
#   V5 「撤销」与「铲平」的水平净距 >= 40px（读 RECT 探针量到的真实矩形，不读 CSS 常量）。

set +e

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
ROOT=$(cd "$HERE/../../../.." && pwd)
OUT="${VB_OUT_DIR:-$ROOT/build/visual-item261}"
EVI="$OUT/item261-evidence.txt"
CLI="$OUT/item261-client.log"
LAND="$OUT/item261-landing.log"
GATE_RESULT="$OUT/item261-gate-assertions.txt"
mkdir -p "$OUT"
: >"$GATE_RESULT"

PASS=0; FAIL=0; SKIP=0
note() { echo "$*" | tee -a "$GATE_RESULT"; }
ok()   { PASS=$((PASS + 1)); note "PASS $*"; }
bad()  { FAIL=$((FAIL + 1)); note "FAIL $*"; }
skip() { SKIP=$((SKIP + 1)); note "SKIP $*"; }

# 证据文件里以某前缀开头的那一行的值（取最后一条）
item() { grep -aE "^$1=" "$EVI" 2>/dev/null | tail -1 | cut -d= -f2-; }
cli_last() { grep -aF "$1" "$CLI" 2>/dev/null | tail -1; }
cli_count() { grep -acF "$1" "$CLI" 2>/dev/null || true; }
land_last() { grep -aF "$1" "$LAND" 2>/dev/null | tail -1; }
num_of() { printf "%s" "$1" | grep -oE "^-?[0-9]+" | head -1; }

echo "== Item 261 门禁：破坏类确认 / 落点指示 / 热键固定 / 撤销间距 ==" | tee -a "$GATE_RESULT"
echo "   证据：$EVI" | tee -a "$GATE_RESULT"
echo "   客户端切片：$CLI" | tee -a "$GATE_RESULT"
echo "   落点对账：$LAND" | tee -a "$GATE_RESULT"
echo "" | tee -a "$GATE_RESULT"

if [ ! -f "$EVI" ] || [ ! -f "$CLI" ]; then
  bad "证据缺文件（evidence=$([ -f "$EVI" ] && echo 有 || echo 缺) client=$([ -f "$CLI" ] && echo 有 || echo 缺)）"
  echo "" | tee -a "$GATE_RESULT"
  echo "verdict=FAIL" | tee -a "$GATE_RESULT"
  echo "结论：证据缺文件，判据一条都跑不了" | tee -a "$GATE_RESULT"
  exit 1
fi

##### V1 点一下世界直接生效，不弹确认 #####################################
echo "== V1 破坏类点一下就生效（不弹确认条）==" | tee -a "$GATE_RESULT"
FIRED1=$(num_of "$(item ITEM261_FIRED_AFTER_FIRST)")
CONF1=$(num_of "$(item ITEM261_CONFIRM_LINES1)")
RB=$(num_of "$(item ITEM261_RECEIPT_BEFORE)")
RA1=$(num_of "$(item ITEM261_RECEIPT_AFTER_FIRST)")
if [ "${FIRED1:-x}" != "x" ] && [ "$FIRED1" -ge 1 ] 2>/dev/null; then
  ok "V1a 第一次点世界直接发出动作（已发行=$FIRED1，点一下就放）"
else bad "V1a 第一次点世界后「已发」= ${FIRED1:-读不到} —— 点一下没放"; fi
if [ "${CONF1:-x}" = "0" ]; then ok "V1b 第一次点击区间内没有任何「确认」行（上帝面板确认条已删）"
else bad "V1b 第一次点击区间内仍有「确认」行 ${CONF1:-读不到} 条 —— 确认条没删干净"; fi
if [ -n "$RB" ] && [ -n "$RA1" ] && [ "$RA1" -gt "$RB" ] 2>/dev/null; then
  ok "V1c 服务端回执条数增加（${RB} → ${RA1}），动作真落地了"
else bad "V1c 服务端回执没增加（${RB:-读不到} → ${RA1:-读不到}）—— 动作没到服务端"; fi

##### V2 再点一次同样直接生效 ##############################################
echo "" | tee -a "$GATE_RESULT"
echo "== V2 再点一次世界：还是点一下就放，不弹确认 ==" | tee -a "$GATE_RESULT"
FIRED2=$(num_of "$(item ITEM261_FIRED_AFTER_SECOND)")
CONF2=$(num_of "$(item ITEM261_CONFIRM_LINES2)")
RS=$(num_of "$(item ITEM261_RECEIPT_AFTER_SECOND)")
if [ "${FIRED2:-x}" != "x" ] && [ "$FIRED2" -ge 1 ] 2>/dev/null; then
  ok "V2a 第二次点世界直接发出动作（已发行=$FIRED2）"
else bad "V2a 第二次点世界后「已发」= ${FIRED2:-读不到} —— 点一下没放"; fi
if [ "${CONF2:-x}" = "0" ]; then ok "V2b 第二次点击区间内没有任何「确认」行（无确认条、也无取消键）"
else bad "V2b 第二次点击区间内仍有「确认」行 ${CONF2:-读不到} 条"; fi
if [ -n "$RA1" ] && [ -n "$RS" ] && [ "$RS" -gt "$RA1" ] 2>/dev/null; then
  ok "V2c 服务端回执再 +1（${RA1} → ${RS}）"
else bad "V2c 服务端回执没有再增加（${RA1:-读不到} → ${RS:-读不到}）"; fi


##### V3 俯瞰段落点指示对准 pick() 的目标格 ############################
echo "" | tee -a "$GATE_RESULT"
echo "== V3 俯瞰段落点指示 ==" | tee -a "$GATE_RESULT"
MARK=$(land_last "落点指示 格=")
PICK=$(land_last "点选测试")
if [ -z "$MARK" ]; then
  bad "V3a 没有「落点指示 格=」行 —— 俯瞰段没画指示（GuiMixin 那段没接上）"
else
  MC=$(printf "%s" "$MARK" | grep -oE "格=\(-?[0-9]+,-?[0-9]+\)" | head -1 | sed "s/格=//" | tr -d "()")
  MSX=$(printf "%s" "$MARK" | grep -oE "屏幕=\(-?[0-9]+,-?[0-9]+\)" | head -1 | sed "s/屏幕=//" | tr -d "()")
  BW=$(printf "%s" "$MARK" | grep -oE "方块宽=[0-9.]+" | head -1 | cut -d= -f2)
  ok "V3a 指示存在：格=(${MC:-?}) 屏幕=(${MSX:-?}) 方块宽=${BW:-?}px"
  if [ -n "$BW" ] && awk -v w="$BW" "BEGIN { exit !(w > 0.5) }"; then ok "V3b 指示有实际大小（方块宽 ${BW}px > 0.5px，不是退化成一个点）"
  else bad "V3b 指示的方块宽读数异常（${BW:-读不到}px）"; fi
  if [ -z "$PICK" ]; then
    bad "V3c 没有 picktest 交叉对账行 —— 判不出指示对不对准目标格"
  else
    G=$(printf "%s" "$PICK" | grep -oE "ground=\(-?[0-9]+,-?[0-9]+\)" | head -1 | sed "s/ground=//" | tr -d "()")
    GX=$(printf "%s" "$G" | cut -d, -f1); GZ=$(printf "%s" "$G" | cut -d, -f2)
    MX=$(printf "%s" "${MC:-}," | cut -d, -f1); MZ=$(printf "%s" "${MC:-}," | cut -d, -f2)
    if [ -z "${GX:-}" ] || [ -z "${MX:-}" ]; then
      bad "V3c 格子读数抽不出来（指示=${MC:-无} 射线=${G:-无}）"
    else
      DX=$(( GX - MX )); DZ=$(( GZ - MZ ))
      [ "$DX" -lt 0 ] && DX=$(( -DX )); [ "$DZ" -lt 0 ] && DZ=$(( -DZ ))
      if [ "$DX" -le 1 ] && [ "$DZ" -le 1 ]; then
        ok "V3c 指示画在屏幕哪，就拿屏幕射线打那一格：指示格=($MX,$MZ) 射线格=($GX,$GZ) 每轴差 <= 1 格"
      else
        bad "V3c 指示与 pick() 目标格不一致：指示格=($MX,$MZ) 射线格=($GX,$GZ) 差=($DX,$DZ) 格"
      fi
    fi
  fi
fi

##### V4 9 格热键位置固定 ##############################################
echo "" | tee -a "$GATE_RESULT"
echo "== V4 连用三个不同能力后槽位不变 ==" | tee -a "$GATE_RESULT"
SI=$(item ITEM261_SLOTS_INIT)
SA=$(item ITEM261_SLOTS_AFTER)
if [ -z "${SI:-}" ] || [ -z "${SA:-}" ]; then
  bad "V4a 槽位映射读不到（用之前=${SI:-无} 用之后=${SA:-无}）"
else
  ok "V4a 初始槽位映射：$SI"
  ok "V4b 用后槽位映射：$SA"
  if [ "$SI" = "$SA" ]; then
    ok "V4c 连用三个能力后 9 格逐位一致（每个能力的位置没动）"
  else
    bad "V4c 槽位漂移了：初始=$SI 之后=$SA"
  fi
fi

##### V5 撤销与铲平的间距 ##############################################
echo "" | tee -a "$GATE_RESULT"
echo "== V5 「撤销」与「铲平」的间距 ==" | tee -a "$GATE_RESULT"
GAP=$(num_of "$(item ITEM261_GAP)")
if [ -z "${GAP:-}" ] || [ "${GAP:-0}" -lt 0 ]; then
  bad "V5a 量不到两键间距（RECT 探针里没有铲平 / 撤销的矩形）"
else
  ok "V5a 实测水平净距 = ${GAP}px"
  if [ "$GAP" -ge 40 ]; then ok "V5b 净距 >= 40px，撤销已与铲平拉开（判据不看 CSS 常量，看真实矩形）"
  else bad "V5b 净距只有 ${GAP}px（< 40px），撤销仍紧贴铲平"; fi
fi

echo "" | tee -a "$GATE_RESULT"
echo "汇总：PASS=$PASS FAIL=$FAIL SKIP=$SKIP" | tee -a "$GATE_RESULT"
if [ "$FAIL" -eq 0 ] && [ "$PASS" -gt 0 ]; then
  echo "verdict=PASS" | tee -a "$GATE_RESULT"
  exit 0
fi
echo "verdict=FAIL" | tee -a "$GATE_RESULT"
exit 1
