#!/usr/bin/env bash
# Item 200 上帝面板的判据汇总：**只读场景脚本落下的读数与日志**，不自己拍图、不改判据。
#
#   G509 有权限时面板常驻显示：来源=AUI + 四个分类 tab 都有命中框 + 当前分类的能力按钮有命中框
#        + 根矩形四个数都是正数（面板真的排出来了，不是空壳）
#   G510 没权限时整块不显示：来源=无 + 「已拆下」日志出现 + 拆掉之后不再打出任何命中框
#        （同一机位对照：deop 不动相机，所以两张图机位一致）
#   G511 从面板点一下真的放出灾：产品自己的回执行 ok=true + 消息里「点着 N 格」N>0
#        （GameTest g509 走同一个 GodActionService.apply，两条路交叉验证）
#   G512 三张证据图都在且不是黑帧；特写图存在（裁切放大，只给人看，不参与断言）
#
# 门禁号从 G509 起（G508 是写这条时的最大号）。
set -uo pipefail
OUT="${VB_OUT_DIR:-build}"
SHOT_DIR="${VB_SHOT_DIR:-docs/debug_shots/god-panel}"
RESULT="$OUT/god-panel-readings.txt"
GATE_RESULT="$OUT/god-panel-gate-assertions.txt"
PASS=0
FAIL=0
SKIP=0
: >"$GATE_RESULT"

note() { echo "$*" | tee -a "$GATE_RESULT"; }
ok() { PASS=$((PASS + 1)); note "PASS $*"; }
bad() { FAIL=$((FAIL + 1)); note "FAIL $*"; }
skip() { SKIP=$((SKIP + 1)); note "SKIP $*"; }

# 从读数文件里取一行（按前缀），取不到就是空串
line_of() { grep -aF "$1" "$RESULT" 2>/dev/null | tail -1; }
# 取一个整数（正则抽第一个数字串）
num_of() { printf '%s' "$1" | grep -oE '[0-9]+' | head -1; }

echo "== G509 有权限时面板常驻显示 ==" | tee -a "$GATE_RESULT"
A_READ=$(line_of "A 段面板读数：")
if printf '%s' "$A_READ" | grep -q "来源=AUI"; then
  ok "G509a 有权限时面板在场（$A_READ）"
else
  bad "G509a 有权限时面板不在场（读数为 ${A_READ:-空}）"
fi
A_BOXES=$(line_of "A 段命中框：")
CAT_N=$(printf '%s' "$A_BOXES" | sed -n 's/.*tab \([0-9]*\) 个.*/\1/p')
CELL_N=$(printf '%s' "$A_BOXES" | sed -n 's/.*按钮 \([0-9]*\) 条.*/\1/p')
if [ "${CAT_N:-0}" -ge 4 ] 2>/dev/null; then
  ok "G509b 四个分类 tab 都有命中框（分类 $CAT_N ≥ 4）"
else
  bad "G509b 分类 tab 命中框不足（实得 ${CAT_N:-空}，期望 ≥ 4）"
fi
if [ "${CELL_N:-0}" -ge 1 ] 2>/dev/null; then
  ok "G509c 当前分类的能力按钮有命中框（能力 $CELL_N ≥ 1）"
else
  bad "G509c 能力按钮命中框不足（实得 ${CELL_N:-空}，期望 ≥ 1）"
fi
A_RECT=$(line_of "A 段根矩形：" | sed 's/.*根矩形：//' | tr ',' ' ')
read -r RX RY RW RH <<<"$A_RECT"
if [ -n "${RX:-}" ] && awk -v x="$RX" -v y="$RY" -v w="$RW" -v h="$RH" \
     'BEGIN { exit !(x >= 0 && y >= 0 && w > 0 && h > 0) }'; then
  ok "G509d 面板根矩形排出来了（$RX,$RY,$RW,$RH，宽>0 高>0）"
else
  bad "G509d 面板根矩形量不出来或为零（实得 ${A_RECT:-空}）"
fi
# 面板宽度必须按「只排当前分类的按钮」收住：以前隐藏按钮仍占布局，12 个全排出来 = 536px，
# 在 427 逻辑宽的视口里直接吃满半屏。修好后应该是 184（4 格 × 40 + 3 × 4 + 内边距描边）。
if [ -n "${RW:-}" ] && awk -v w="$RW" 'BEGIN { exit !(w > 0 && w <= 200) }'; then
  ok "G509e 面板宽度收住了（$RW ≤ 200，隐藏的分类按钮不占布局）"
else
  bad "G509e 面板宽度没收住（实得 ${RW:-空}，期望 0 < w ≤ 200）"
fi

echo "== G510 没权限时整块不显示（不画占位空面板） ==" | tee -a "$GATE_RESULT"
B_READ=$(line_of "B 段面板读数：")
if printf '%s' "$B_READ" | grep -q "来源=无"; then
  ok "G510a 没权限时面板读数是「来源=无」（文档被拆掉）"
else
  bad "G510a 没权限时面板还在（读数为 ${B_READ:-空}）"
fi
B_DETACH=$(line_of "B 段「已拆下」日志条数 =" | sed 's/.*= *//')
if [ "${B_DETACH:-0}" -ge 1 ] 2>/dev/null; then
  ok "G510b 日志里有「上帝面板已拆下」（$B_DETACH 条）"
else
  bad "G510b 没有「已拆下」日志（实得 ${B_DETACH:-空}，期望 ≥ 1）"
fi
B_NEWBOX=$(line_of "B 段新打出的命中框条数 =" | sed 's/.*= *//' | grep -oE '^[0-9]+' | head -1)
if [ "${B_NEWBOX:-1}" = "0" ]; then
  ok "G510c 拆掉之后不再打出任何命中框（$B_NEWBOX 条）"
else
  bad "G510c 拆掉之后还有命中框日志（实得 ${B_NEWBOX:-空}，期望 0）"
fi

echo "== G511 从面板点一下真的放出了灾 ==" | tee -a "$GATE_RESULT"
FIRE_LINE=$(line_of "面板放火回执：")
if printf '%s' "$FIRE_LINE" | grep -q "ok=true"; then
  ok "G511a 面板回执 ok=true（$FIRE_LINE）"
else
  bad "G511a 面板回执不是 ok=true（${FIRE_LINE:-空}）"
fi
FIRE_N=$(printf '%s' "$FIRE_LINE" | sed -n 's/.*点着 \([0-9]*\) 格.*/\1/p')
if [ "${FIRE_N:-0}" -gt 0 ] 2>/dev/null; then
  ok "G511b 这次真的点着了 $FIRE_N 格（> 0）"
else
  bad "G511b 点着的格数不是正数（实得 ${FIRE_N:-空}）"
fi
SRV_FIRE=$(line_of "服务端放火日志：")
if printf '%s' "$SRV_FIRE" | grep -q "disaster fire:"; then
  ok "G511c DisasterService 自己也记了一条（$SRV_FIRE）"
else
  skip "G511c 服务端放火日志没读到（不影响判定，只是少一条旁证）"
fi

echo "== G512 证据图：在 + 不是黑帧（观感归人眼，不判） ==" | tee -a "$GATE_RESULT"
for shot in god-panel-allowed.png god-panel-denied.png god-panel-fire.png; do
  f="$SHOT_DIR/$shot"
  if [ ! -f "$f" ]; then
    bad "G512 图文件缺（$shot）"
    continue
  fi
  unique=$(grep -a "$shot" "$OUT/png-stats.txt" 2>/dev/null | grep -aoE 'unique=[0-9]+' | head -1 | cut -d= -f2)
  nonblack=$(grep -a "$shot" "$OUT/png-stats.txt" 2>/dev/null | grep -aoE 'nonblack=[0-9.]+' | head -1 | cut -d= -f2)
  if awk -v u="${unique:-0}" 'BEGIN { exit !(u + 0 >= 800) }'; then
    ok "G512 图在且不是黑帧（$shot，$(wc -c <"$f") 字节，unique=$unique nonblack=$nonblack）"
  else
    bad "G512 像黑帧（$shot，unique=${unique:-空} nonblack=${nonblack:-空}）"
  fi
done
CLOSEUP="$SHOT_DIR/closeup-god-panel-allowed.png"
if [ -f "$CLOSEUP" ]; then
  ok "G512 特写在（closeup-god-panel-allowed.png，$(wc -c <"$CLOSEUP") 字节）"
else
  bad "G512 特写缺（closeup-god-panel-allowed.png）"
fi

{
  echo '```'
  cat "$GATE_RESULT"
  echo '```'
} | tee "$OUT/god-panel-summary.md"
[ -f "$OUT/god-panel-summary.md" ] && cat "$OUT/god-panel-summary.md" >>"${GITHUB_STEP_SUMMARY:-/dev/null}"
echo "结论：PASS $PASS 条、FAIL $FAIL 条、SKIP $SKIP 条（实得/期望都在断言行里）"
if [ "$FAIL" -gt 0 ]; then exit 1; fi
exit 0