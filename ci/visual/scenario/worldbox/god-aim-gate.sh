#!/usr/bin/env bash
# Item 299 门禁：上帝能力的瞄准态（选中即瞄准 / 左键落点 / 右键取消 / 服务端复核落点）。
#
# 只读场景脚本（god-aim.sh）落下的三份东西，不自己拍图、不改判据：
#   $VB_OUT_DIR/god-aim-evidence.txt  过程记录（回执条数 / 视角段 / 各步读数）
#   $VB_OUT_DIR/god-aim-client.log    客户端日志切片（含瞄准态的全部行）
#   $VB_OUT_DIR/god-aim-server.log    服务端日志切片（落点复核 + 回执）
#
# 判据（编号从 G540 起，G539 是本仓库现有最大号）：
#   G540 视角段强制成了 OVERVIEW（右键取消走真手势状态机，只认 OVERVIEW 才接管）
#   G541 选中只进瞄准、不执行：有「瞄准 进入」，且选中前后回执条数不变（点选没发出动作包）
#   G542 落点是光标射线算的：光标读数有落点，且与左键「已发」那条的落点、能力三者一致
#   G543 左键落点真的执行：客户端只有一条「已发」，服务端新增一条 → ok=true，落点来源是光标，回执 +1
#   G544 右键取消不落地：有「瞄准 取消」，取消后回执条数与执行后相同，取消区间内没有「已发」
#
# 判据一律读日志行，不读像素：落点随光标实时变化，像素判不了它。
set +e

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
ROOT=$(cd "$HERE/../../../.." && pwd)
OUT="${VB_OUT_DIR:-$ROOT/build/visual-item299}"
EVI="$OUT/god-aim-evidence.txt"
CLI="$OUT/god-aim-client.log"
SRV="$OUT/god-aim-server.log"
GATE_RESULT="$OUT/god-aim-gate-assertions.txt"
mkdir -p "$OUT"
: >"$GATE_RESULT"

PASS=0; FAIL=0; SKIP=0
note() { echo "$*" | tee -a "$GATE_RESULT"; }
ok()   { PASS=$((PASS + 1)); note "PASS $*"; }
bad()  { FAIL=$((FAIL + 1)); note "FAIL $*"; }
skip() { SKIP=$((SKIP + 1)); note "SKIP $*"; }

# 从证据文件里取一行（按前缀），取不到就是空串
evi() { grep -aF "$1" "$EVI" 2>/dev/null | tail -1; }
# 从客户端切片里取最后一条匹配（日志里多行，取最后一条）
cli_last() { grep -aF "$1" "$CLI" 2>/dev/null | tail -1; }
cli_first() { grep -aF "$1" "$CLI" 2>/dev/null | head -1; }
# 取一个整数（正则抽第一个数字串）
num_of() { printf "%s" "$1" | grep -oE '[0-9]+' | head -1; }
# 从一行里抽出落点 (x,z)：只认数字对，打不到地面的「落点=-…」自然抽不到
land_of() { printf "%s" "$1" | grep -oE '落点=\(-?[0-9]+,-?[0-9]+\)' | head -1 | cut -d= -f2 | tr -d '()'; }

echo "== Item 299 瞄准态门禁 ==" | tee -a "$GATE_RESULT"
echo "   证据：$EVI" | tee -a "$GATE_RESULT"
echo "   客户端切片：$CLI" | tee -a "$GATE_RESULT"
echo "   服务端切片：$SRV" | tee -a "$GATE_RESULT"
echo "" | tee -a "$GATE_RESULT"

if [ ! -f "$EVI" ] || [ ! -f "$CLI" ] || [ ! -f "$SRV" ]; then
  bad "三份证据缺文件（evidence=$([ -f "$EVI" ] && echo 有 || echo 缺) client=$([ -f "$CLI" ] && echo 有 || echo 缺) server=$([ -f "$SRV" ] && echo 有 || echo 缺)）"
  echo "" | tee -a "$GATE_RESULT"
  echo "verdict=FAIL" | tee -a "$GATE_RESULT"
  echo "结论：证据缺文件，判据一条都跑不了" | tee -a "$GATE_RESULT"
  exit 1
fi

echo "== G540 视角段强制 OVERVIEW ==" | tee -a "$GATE_RESULT"
VIEW_LINE=$(evi "  视角段：")
if printf '%s' "$VIEW_LINE" | grep -q '视角段=OVERVIEW'; then
  ok "G540 视角段已强制 OVERVIEW（$VIEW_LINE）"
else
  bad "G540 视角段没读到 OVERVIEW（读数：${VIEW_LINE:-空}）"
fi

echo "== G541 选中只进瞄准、不执行 ==" | tee -a "$GATE_RESULT"
AIM_LINE=$(cli_last '瞄准 进入')
if [ -n "$AIM_LINE" ]; then
  ok "G541a 客户端有「瞄准 进入」（$(printf '%s' "$AIM_LINE" | sed 's/^.*\[worldbox\] //')）"
else
  bad "G541a 客户端没有「瞄准 进入」行（选中没进瞄准态）"
fi
SEL_BEFORE=$(num_of "$(evi "  选中前回执条数：")")
SEL_AFTER=$(num_of "$(evi "  选中后回执条数：")")
if [ -n "$SEL_BEFORE" ] && [ -n "$SEL_AFTER" ] && [ "$SEL_BEFORE" = "$SEL_AFTER" ]; then
  ok "G541b 选中前后回执条数不变（$SEL_BEFORE → $SEL_AFTER，点选只进瞄准没执行）"
else
  bad "G541b 选中就执行了或读数不齐（选中前 ${SEL_BEFORE:-空}、选中后 ${SEL_AFTER:-空}，期望相等）"
fi

echo "== G542 落点是光标射线算的 ==" | tee -a "$GATE_RESULT"
# 光标读数只认「已发」之前的那一条：整份切片的最后一条光标读数会落在步骤4重新选中时（那时光标还停在能力格 147,210），
# 拿它去比步骤3的落点必然对不上。取「已发」行之前的最后一条光标读数（即步骤2移动到世界点后的那条）。
FIRE_N=$(grep -anF '已发' "$CLI" 2>/dev/null | tail -1 | cut -d: -f1)
if [ -n "${FIRE_N:-}" ] && [ "$FIRE_N" -gt 1 ]; then
  CURSOR_LINE=$(head -n $(( FIRE_N - 1 )) "$CLI" | grep -aF '瞄准 光标=' | tail -1)
else
  CURSOR_LINE=$(cli_last '瞄准 光标=')
fi
ABILITY_A=$(printf '%s' "$AIM_LINE"   | sed -n 's/.*能力=\([^ ]*\).*/\1/p')
ABILITY_C=$(printf '%s' "$CURSOR_LINE" | sed -n 's/.*能力=\([^ ]*\).*/\1/p')
# 光标读数里的落点只认 (x,z) 形式：打不到地面那条是 落点=-（射线没打到地面）", 格式就对不上
LAND_C=$(land_of "$CURSOR_LINE")
if [ -n "$LAND_C" ] && [ -n "$ABILITY_C" ] && [ -n "$ABILITY_A" ] && [ "$ABILITY_C" = "$ABILITY_A" ]; then
  ok "G542a 光标读数有落点且能力对得上（$CURSOR_LINE）"
else
  bad "G542a 光标读数没给出 (x,z) 落点或能力对不上（落点=${LAND_C:-空} 能力=${ABILITY_C:-空} 瞄准能力=${ABILITY_A:-空}）"
fi
FIRE_LINE=$(cli_last '瞄准 落点=')
LAND_F=$(land_of "$FIRE_LINE")
ABILITY_F=$(printf '%s' "$FIRE_LINE" | sed -n 's/.*能力=\([^ ]*\).*/\1/p')
if [ -n "$LAND_F" ] && [ -n "$LAND_C" ] && [ "$LAND_F" = "$LAND_C" ]; then
  ok "G542b 左键落点与光标射线落点一致（$LAND_C）"
else
  bad "G542b 左键落点与光标落点不一致（左键 ${LAND_F:-空}、光标 ${LAND_C:-空}）"
fi
if [ -n "$ABILITY_F" ] && [ -n "$ABILITY_A" ] && [ "$ABILITY_F" = "$ABILITY_A" ]; then
  ok "G542c 执行的能力就是瞄准的能力（$ABILITY_F）"
else
  bad "G542c 执行能力与瞄准能力不一致（左键 ${ABILITY_F:-空}、瞄准 ${ABILITY_A:-空}）"
fi

echo "== G543 左键落点真的执行 + 服务端复核 ==" | tee -a "$GATE_RESULT"
FIRED=$(grep -ac '已发' "$CLI" 2>/dev/null || true)
if [ "$FIRED" = "1" ]; then
  ok "G543a 客户端只有一条「已发」（左键落点执行了一次）"
else
  bad "G543a 客户端「已发」条数不对（实得 ${FIRED:-空}，期望 1）"
fi
if grep -aq 'god panel .* → ok=true' "$SRV" 2>/dev/null; then
  ok "G543b 服务端有新的回执 ok=true（$(grep -a 'god panel .* → ok=true' "$SRV" | tail -1 | sed 's/^.*\[worldbox\] //')）"
else
  bad "G543b 服务端切片里没有 → ok=true 回执"
fi
SRC_LINE=$(grep -a 'god panel .* 来源=' "$SRV" 2>/dev/null | tail -1)
SRC=$(printf '%s' "$SRC_LINE" | sed -n 's/.*来源=\([^ ]*\).*/\1/p')
SRV_LAND=$(land_of "$SRC_LINE")
if [ -n "$SRC" ] && [ "$SRC" != "视线" ] && [ -n "$SRV_LAND" ] && [ "$SRV_LAND" = "$LAND_F" ]; then
  ok "G543c 服务端落点复核用了光标落点且与客户端一致（$SRC_LINE）"
else
  bad "G543c 服务端落点复核不对（来源=${SRC:-空} 期望光标系、服务端落点=${SRV_LAND:-空} 期望=${LAND_F:-空}）"
fi
REC_LINE=$(evi "  回执条数：执行前")
RECEIPT_BEFORE=$(num_of "$REC_LINE")
RECEIPT_AFTER=$(printf '%s' "$REC_LINE" | sed -n 's/.*执行后[^0-9]*\([0-9][0-9]*\).*/\1/p')
if [ -n "$RECEIPT_BEFORE" ] && [ -n "$RECEIPT_AFTER" ] && [ "$RECEIPT_AFTER" -eq "$((RECEIPT_BEFORE + 1))" ] 2>/dev/null; then
  ok "G543d 执行后回执条数 +1（$RECEIPT_BEFORE → $RECEIPT_AFTER）"
else
  bad "G543d 执行后回执条数没加一（执行前 ${RECEIPT_BEFORE:-空}、执行后 ${RECEIPT_AFTER:-空}）"
fi

echo "== G544 右键取消不落地 ==" | tee -a "$GATE_RESULT"
CANCEL_LINE=$(cli_last '瞄准 取消')
if [ -n "$CANCEL_LINE" ]; then
  ok "G544a 客户端有「瞄准 取消」（$(printf '%s' "$CANCEL_LINE" | sed 's/^.*\[worldbox\] //')）"
else
  bad "G544a 客户端没有「瞄准 取消」行（右键没取消瞄准态）"
fi
RECEIPT_CANCEL=$(num_of "$(evi "  取消后回执条数：")")
if [ -n "$RECEIPT_CANCEL" ] && [ -n "$RECEIPT_AFTER" ] && [ "$RECEIPT_CANCEL" = "$RECEIPT_AFTER" ]; then
  ok "G544b 取消后回执条数没变（$RECEIPT_AFTER → $RECEIPT_CANCEL，取消没落地）"
else
  bad "G544b 取消后回执条数变了（执行后 ${RECEIPT_AFTER:-空}、取消后 ${RECEIPT_CANCEL:-空}，期望相等）"
fi

{
  echo '```'
  cat "$GATE_RESULT"
  echo '```'
} | tee "$OUT/god-aim-summary.md"
[ -f "$OUT/god-aim-summary.md" ] && cat "$OUT/god-aim-summary.md" >>"${GITHUB_STEP_SUMMARY:-/dev/null}"
echo "verdict=PASS $PASS FAIL $FAIL SKIP $SKIP"
echo "结论：PASS $PASS 条、FAIL $FAIL 条、SKIP $SKIP 条（实得/期望都在断言行里）"
if [ "$FAIL" -gt 0 ]; then exit 1; fi
exit 0
