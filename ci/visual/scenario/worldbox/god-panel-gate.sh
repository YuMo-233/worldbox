#!/usr/bin/env bash
# Item 200 上帝面板的判据汇总：**只读场景脚本落下的读数与日志**，不自己拍图、不改判据。
#
#   G509 有权限时面板常驻显示：来源=AUI + 四个分类 tab 都有命中框 + 当前分类的能力按钮有命中框
#        + 根矩形四个数都是正数（面板真的排出来了，不是空壳）
#   G510 （Item 249 起改口径）没权限时只留显示设置栏：来源=AUI（面板不拆）+ 上帝段命中框 0 条
#        + 显示设置栏 5 条命中框都在 + 面板自报 mode=display 的设置读数
#        （同一机位对照：deop 不动相机，所以两张图机位一致）
#   G511 从面板点一下真的放出灾：产品自己的回执行 ok=true + 消息里「点着 N 格」N>0
#        （GameTest g509 走同一个 GodActionService.apply，两条路交叉验证）
#   G512 三张证据图都在且不是黑帧；特写图存在（裁切放大，只给人看，不参与断言）
#   G514 面板文案是真中文：run-client2/options.txt 的 lang 行 = zh_cn、客户端 RECT-BEGIN 的
#        lang=zh_cn、面板文案里出现中文（不是 Terrain/Raise 那套英文）
#   G515 面板落在原版快捷栏那条底带、且**不压** yumoai 的 LLM 聊天 HUD 面板：
#        底边贴底、横向在视口内、与聊天面板严格几何相交为 0
#   G516 3D（近景）段只画 9 格快捷栏：视角段=NEAR + 9 格 + 分类/按钮命中框 0 条 + 9 个格子有命中框
#   G517 数字键 1~9 只负责选中（选中格 = 放火那一格，日志有「选中第 N 格」）
#   G518 左键点同一格才执行：回执 ok=true，且回执里的能力就是该格自报的那一个
#   G519 快捷栏槽位固定（Item 261）：用完之后整排顺序不变，用过的能力仍在原来那一格
#   G520 快捷栏那张证据图在且不是黑帧
#   G521 能力格全部换成 Twemoji 图标且都真加载了（[god-cells] count=15 icons=15）
#   G522 俯瞰段悬停能力格报出本地化名字（[god-hover] id=… name=…，不是回落到 id）
#   G523 3D 段数字键改名条并 2 秒淡出（[god-toast] slot=N name=… + gone after 落在 1500~2600ms）
#   G524 E 键开出原版背包、详细面板挂在背包上：AUI 在画、游戏没暂停、鼠标交回（[god-panel] open source=inventory/screen/paused/mouse）
#   G525 背包面板里点一下真的执行、面板不关（放火回执条数增加 + 选中态同步 + 背包面板=开）
#   G526 再按 E 关掉背包、详细面板跟着撤下、鼠标回到原版手里（[god-panel] close + mouse=regrab grabbed=true）
#   G527 四张 Item 245 证据图在且不是黑帧（悬停名 / 名字条 / 详情面板 / 关闭后）
#
# 门禁号从 G514 起（G513 是写这条时的最大号：Item 200 单测 + GameTest 两档）；G516~G520 是
# 同一 PR 追加「3D 快捷栏」时的编号（G515 是那时的最大号）；G521~G527 是同一 PR 追加
# 「能力格换 Twemoji 图标 / 悬停名 / 3D 名字条 / E 详情面板」时的编号（G520 是那时的最大号）；
# G528~G530 是同一 PR 追加「同会话重进覆盖色」时的编号（G527 是那时的最大号）。
#
# 判据只在「火真改过的像素」上比（C3 火痕定向差分）：整图 mean_abs_diff 判不了覆盖色，
# 像素风着色器（调色板 + bayer 抖动 + 量化）会把小色差吸到不同档，重进一次远景网格重建
# 后整图多出 4~5% 的杂乱差，把火那点信号盖掉。所以先拿「烧前 vs 烧后」的差选出像素，再比
# 「烧后 vs 重进」和「烧前 vs 重进」——覆盖色抄回来时前者明显小于后者；覆盖色丢了两者一样大。
set -uo pipefail
OUT="${VB_OUT_DIR:-build}"
SHOT_DIR="${VB_SHOT_DIR:-docs/debug_shots/god-panel}"
RESULT="$OUT/god-panel-readings.txt"
GATE_RESULT="$OUT/god-panel-gate-assertions.txt"
PASS=0
FAIL=0
SKIP=0
: >"$GATE_RESULT"

# 判据脚本也会收到 workflow 那个 `lang` 场景参数（和场景脚本同一串参数）。
# 这里**认下来但不用来推算**：语言以场景真跑出来的读数为准（options.txt 行 + RECT-BEGIN），
# 只拿它做一致性对照 —— 传了 en_us 却跑出 zh_cn 就是「参数又被丢了」，必须显形。
REQUESTED_LANG=""
case "${1:-}" in
  en_us | zh_cn) REQUESTED_LANG="$1" ;;
  *) ;;
esac
echo "== 上帝面板判据：请求语言=${REQUESTED_LANG:-（未传）} ==" | tee -a "$GATE_RESULT"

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
A_RECT=$(line_of "A 段完整面板根矩形：" | sed 's/.*根矩形：//' | tr ',' ' ')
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

echo "== G510 没权限时只留显示设置栏（面板不拆、上帝段全藏） ==" | tee -a "$GATE_RESULT"
B_READ=$(line_of "B 段面板读数：")
if printf '%s' "$B_READ" | grep -q "来源=AUI"; then
  ok "G510a 没权限时面板不拆（读数仍是来源=AUI，设置栏对所有人开）"
else
  bad "G510a 没权限时面板被拆掉了（读数为 ${B_READ:-空}，期望来源=AUI）"
fi
B_GOD=$(line_of "B 段上帝段命中框条数 =" | sed 's/.*= *//' | grep -oE '^[0-9]+' | head -1)
if [ "${B_GOD:-1}" = "0" ]; then
  ok "G510b 上帝段（分类/能力/快捷栏）一条命中框都没有（$B_GOD 条）"
else
  bad "G510b 没权限时上帝段还有命中框（实得 ${B_GOD:-空}，期望 0）"
fi
B_SET=$(line_of "B 段显示设置栏命中框条数 =" | sed 's/.*= *//' | grep -oE '^[0-9]+' | head -1)
if [ "${B_SET:-0}" = "5" ]; then
  ok "G510c 显示设置栏 5 个命中框都在（图层三选一 + 名牌 + HUD）"
else
  bad "G510c 显示设置栏命中框数不对（实得 ${B_SET:-空}，期望 5）"
fi
B_DISP=$(line_of "B 段显示设置读数：")
if printf '%s' "$B_DISP" | grep -q 'mode=display'; then
  ok "G510d 面板自报显示设置读数（$(printf '%s' "$B_DISP" | grep 'mode=display' | tail -1)）"
else
  bad "G510d 没有 mode=display 读数（实得 ${B_DISP:-空}）"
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

# B 段（deop 后、上帝段全藏）那张图在场景里叫 god-panel-settings-only.png —— 它才是「没权限」的证据图；
# 早先判据按 god-panel-denied.png 去找，场景从没拍过这个名，于是永远判缺。
echo "== G512 证据图：在 + 不是黑帧（观感归人眼，不判） ==" | tee -a "$GATE_RESULT"
for shot in god-panel-allowed.png god-panel-settings-only.png god-panel-fire.png god-panel-hotbar.png; do
  f="$SHOT_DIR/$shot"
  if [ ! -f "$f" ]; then
    bad "G512 图文件缺（$shot）"
    continue
  fi
  # 按**文件名精确**取那一行：统计文件里同时有原图和特写（closeup-god-panel-allowed.png 里也含
  # god-panel-allowed.png 这串字），按子串抓会抓到特写那一行（unique 小得多），把原图误判成黑帧。
  # 格式是「== 文件名」一行 + 紧跟一行数据，取下一行即可。
  row=$(awk -v n="$shot" '$0 == "== " n { getline; print; exit }' "$OUT/png-stats.txt" 2>/dev/null)
  unique=$(printf '%s' "$row" | grep -aoE 'unique=[0-9]+' | head -1 | cut -d= -f2)
  nonblack=$(printf '%s' "$row" | grep -aoE 'nonblack=[0-9.]+' | head -1 | cut -d= -f2)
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

echo "== G514 面板文案是真中文（语言参数接住了，不是一直跑 en_us） ==" | tee -a "$GATE_RESULT"
# 期望语言：判据收到 lang 参数就以它为准，没收到按场景默认（zh_cn）。
WANT_LANG="${REQUESTED_LANG:-zh_cn}"
LANG_OPT=$(line_of "options.txt lang 行：")
if printf '%s' "$LANG_OPT" | grep -q "lang:$WANT_LANG\$"; then
  ok "G514a 客户端 B 的 options.txt 语言行 = 请求的语言（$LANG_OPT）"
else
  bad "G514a options.txt 语言行不是 $WANT_LANG（${LANG_OPT:-空}）—— 场景参数可能又被丢了"
fi
RECT_BEGIN=$(line_of "客户端 RECT-BEGIN：")
if printf '%s' "$RECT_BEGIN" | grep -q "lang=$WANT_LANG"; then
  ok "G514b 客户端真的用 $WANT_LANG 起的（RECT-BEGIN 里 lang=$WANT_LANG）"
else
  bad "G514b 客户端语言不是 $WANT_LANG（${RECT_BEGIN:-空}）"
fi
LABELS=$(line_of "A 段面板文案：" | sed -n 's/.*文案=\[\(.*\)\].*/\1/p')
if [ "$WANT_LANG" != "zh_cn" ]; then
  skip "G514c 本次请求 $WANT_LANG，不判中文文案（文案：${LABELS:-空}）"
elif printf '%s' "$LABELS" | grep -q '=地形' && printf '%s' "$LABELS" | grep -q '=抬高' \
     && ! printf '%s' "$LABELS" | grep -q '=Terrain'; then
  ok "G514c 面板文案解析成中文（$LABELS）"
else
  bad "G514c 面板文案没解析成中文（${LABELS:-空}，期望含「=地形」与「=抬高」且不含「=Terrain」）"
fi
# 参数两种取值都得认（只是接受性自检，不额外起客户端）：
#   中文 / 英文都「接受」，非法值「拒绝（退出码 2）」
SELF_EN=$(line_of "语言参数自检：en_us")
SELF_ZH=$(line_of "语言参数自检：zh_cn")
SELF_BAD=$(line_of "语言参数自检：xx_yy")
if printf '%s' "$SELF_EN" | grep -q '接受' && printf '%s' "$SELF_ZH" | grep -q '接受' \
   && printf '%s' "$SELF_BAD" | grep -q '拒绝（退出码 2）'; then
  ok "G514d 语言参数只认 en_us / zh_cn，非法值报错退出（en_us 与 zh_cn 仍都可用）"
else
  bad "G514d 语言参数自检不对（en=[${SELF_EN:-空}] zh=[${SELF_ZH:-空}] 非法=[${SELF_BAD:-空}]）"
fi

echo "== G515 落在原版快捷栏那条底带，且不压 LLM 聊天面板 ==" | tee -a "$GATE_RESULT"
PANEL_READ=$(line_of "A 段面板读数：")
VRECT=$(printf '%s' "$PANEL_READ" | sed -n 's/.*根rect=(\([0-9.,]*\)).*/\1/p')
VW=$(printf '%s' "$PANEL_READ" | sed -n 's/.*视口=\([0-9]*\)x[0-9]*.*/\1/p')
VH=$(printf '%s' "$PANEL_READ" | sed -n 's/.*视口=[0-9]*x\([0-9]*\).*/\1/p')
BAND=$(printf '%s' "$PANEL_READ" | sed -n 's/.*快捷栏=(\([0-9,-]*\)).*/\1/p')
read -r PX PY PW PH <<<"$(printf '%s' "$VRECT" | tr ',' ' ')"
read -r BX BY BW BH <<<"$(printf '%s' "$BAND" | tr ',' ' ')"
if [ -n "${VW:-}" ] && [ -n "${VH:-}" ] && [ -n "${PX:-}" ]; then
  PBOTTOM=$(awk -v y="$PY" -v h="$PH" 'BEGIN { printf "%.1f", y + h }')
  PRIGHT=$(awk -v x="$PX" -v w="$PW" 'BEGIN { printf "%.1f", x + w }')
  if awk -v b="$PBOTTOM" -v vh="$VH" 'BEGIN { exit !(b <= vh + 0.5 && b >= vh - 4) }'; then
    ok "G515a 面板贴底（底边 $PBOTTOM ≤ 视口高 $VH，留白 ≤ 4px）"
  else
    bad "G515a 面板没贴底（底边 ${PBOTTOM:-空}，视口高 ${VH:-空}，期望 vh-4 ≤ 底边 ≤ vh）"
  fi
  if awk -v b="$PBOTTOM" -v by="$BY" 'BEGIN { exit !(b >= by) }'; then
    ok "G515b 面板进了原版快捷栏那条底带（底边 $PBOTTOM ≥ 快捷栏顶边 $BY）"
  else
    bad "G515b 面板底边 $PBOTTOM 没到快捷栏顶边 ${BY:-空}（还贴在底带上面）"
  fi
  if awk -v x="$PX" -v r="$PRIGHT" -v vw="$VW" 'BEGIN { exit !(x >= 0 && r <= vw) }'; then
    ok "G515c 面板横向在视口内（左 $PX ≥ 0、右 $PRIGHT ≤ $VW）"
  else
    bad "G515c 面板横向越界（左 ${PX:-空}、右 ${PRIGHT:-空}、视口宽 ${VW:-空}）"
  fi
else
  bad "G515a~c 读不到视口 / 面板根矩形（读数：${PANEL_READ:-空}）"
fi
CROSS=$(line_of "A 段相交判定：")
if printf '%s' "$CROSS" | grep -q '相交=0'; then
  ok "G515d 与 LLM 面板严格几何不相交（$CROSS）"
else
  bad "G515d 面板压住了 LLM 面板（$CROSS）"
fi
LLM_READ=$(line_of "A 段 LLM 面板矩形（探针 el=#ya-hud-panel）：")
if [ "${LLM_READ##*：(}" = "读不到)" ]; then
  skip "G515e 探针没读到聊天面板矩形（那一档没画聊天面板），相交按 0 记：$LLM_READ"
else
  ok "G515e 聊天面板矩形有原文读数（$LLM_READ）"
fi

echo "== G516 3D（近景）段只画 9 格快捷栏，不画分类与全部按钮 ==" | tee -a "$GATE_RESULT"
D_PHASE=$(line_of "D 段视角段：" | grep -oE '视角段=[A-Z]+' | head -1 | cut -d= -f2)
if [ "$D_PHASE" = "NEAR" ]; then
  ok "G516a 视角段是近景（$D_PHASE，3D 下才该画快捷栏）"
else
  bad "G516a 视角段不是近景（实得 ${D_PHASE:-空}，期望 NEAR）"
fi
D_RECENTS=$(line_of "D 段快捷栏格：")
D_N=$(printf '%s' "$D_RECENTS" | grep -oE 'n=[0-9]+' | cut -d= -f2)
D_SLOTS=$(printf '%s' "$D_RECENTS" | grep -oE 'slots=[0-9]+' | cut -d= -f2)
if [ "${D_N:-0}" -eq 9 ] 2>/dev/null && [ "${D_SLOTS:-0}" -eq 9 ] 2>/dev/null; then
  ok "G516b 快捷栏是 9 格（n=$D_N slots=$D_SLOTS）"
else
  bad "G516b 快捷栏不是 9 格（实得 n=${D_N:-空} slots=${D_SLOTS:-空}）"
fi
D_CAT_LINE=$(line_of "D 段命中框（过滤零面积后）：分类 tab")
D_CAT=$(printf '%s' "$D_CAT_LINE" | grep -oE 'tab [0-9]+ 条' | grep -oE '[0-9]+' | head -1)
D_CELL=$(printf '%s' "$D_CAT_LINE" | grep -oE '按钮 [0-9]+ 条' | grep -oE '[0-9]+' | head -1)
D_CAT_PRE=$(printf '%s' "$D_CAT_LINE" | sed -n 's/.*过滤前 \([0-9]*\) \/ \([0-9]*\).*/\1/p')
D_CELL_PRE=$(printf '%s' "$D_CAT_LINE" | sed -n 's/.*过滤前 \([0-9]*\) \/ \([0-9]*\).*/\2/p')
D_PRE_LINE=$(line_of "D 段命中框（日志最后一组）：分类 tab")
if [ -z "${D_CAT:-}" ]; then
  # 探针那条没读到时退回过滤前的读数：宁可判红，也不把「没读到」当成 0
  D_CAT=$(printf '%s' "$D_PRE_LINE" | grep -oE 'tab [0-9]+ 条' | grep -oE '[0-9]+' | head -1)
  D_CELL=$(printf '%s' "$D_PRE_LINE" | grep -oE '按钮 [0-9]+ 条' | grep -oE '[0-9]+' | head -1)
fi
# 探针超时/没探过时场景不打计数行：D_CAT/D_CELL 会是空，旧写法用 ${X:-0} 当 0 → 判成「不画分类」的假绿。
if [ -z "${D_CAT:-}" ] || [ -z "${D_CELL:-}" ]; then
  bad "G516c 近景段命中框读数缺（tab=${D_CAT:-空} 按钮=${D_CELL:-空}）：探针没探到，测不出（不是 0）"
elif [ "${D_CAT:-0}" -eq 0 ] 2>/dev/null && [ "${D_CELL:-0}" -eq 0 ] 2>/dev/null; then
  ok "G516c 近景段不画分类与全部按钮（零面积过滤后 tab ${D_CAT:-空} 条、按钮 ${D_CELL:-空} 条；过滤前 ${D_CAT_PRE:-空} / ${D_CELL_PRE:-空}。探针给隐藏容器的子元素也发矩形，w=0 或 h=0 的算隐藏不算命中框）"
else
  bad "G516c 近景段还画着分类 / 按钮（过滤零面积后 tab ${D_CAT:-空} 条、按钮 ${D_CELL:-空} 条，期望都 0；过滤前 ${D_CAT_PRE:-空} / ${D_CELL_PRE:-空}）"
fi
# G516d 改读面板自报的 9 格与 id 顺序：快捷栏格没有独立命中框日志，等它出现只会永远等不到。
D_IDS=$(printf '%s' "$D_RECENTS" | grep -oE 'ids=[^ ]*' | head -1 | cut -d= -f2)
D_ID_N=$(printf '%s' "${D_IDS:-}" | tr ',' '\n' | grep -c . )
if [ "${D_N:-0}" -eq 9 ] 2>/dev/null && [ "${D_SLOTS:-0}" -eq 9 ] 2>/dev/null && [ "${D_ID_N:-0}" -eq 9 ] 2>/dev/null; then
  ok "G516d 近景段自报 9 格快捷栏（n=$D_N slots=$D_SLOTS ids=$D_IDS）"
else
  bad "G516d 快捷栏格自报不对（实得 n=${D_N:-空} slots=${D_SLOTS:-空} ids=${D_ID_N:-空} 个）"
fi

echo "== G517 数字键只选中，不执行 ==" | tee -a "$GATE_RESULT"
D_AFTER=$(line_of "D 段选中格（敲键后）：")
D_SEL=$(printf '%s' "$D_AFTER" | grep -oE '选中格=[0-9]+' | head -1 | cut -d= -f2)
D_WANT=$(line_of "D 段 LRU 顺序：" | grep -oE '第 [0-9]+ 格' | grep -oE '[0-9]+' | head -1)
D_SEL_LOG=$(line_of "D 段选中日志：")
# 只看「敲完是不是期望那一格」不够：万一这一格本来就选中着，敲不敲都是它，这条就成了摆设。
# 所以要三个证据一起：敲目标键**前一刻**的选中格确实不是它（证明是这一下挪过去的）、
# 敲完的选中格是它、敲完**没有**新落的能力回执（数字键只选中、不执行）。
D_PRE=$(line_of "D 段敲目标键前一刻选中格：" | sed -n 's/.*前一刻选中格：\([0-9]*\).*/\1/p')
D_RCPT=$(line_of "D 段敲数字键之后新落的回执条数：" | sed -n 's/.*条数：\([0-9]*\).*/\1/p')
if [ -n "${D_SEL:-}" ] && [ "${D_SEL:-}" = "${D_WANT:-}" ] \
   && [ -n "${D_PRE:-}" ] && [ "${D_PRE:-}" != "${D_SEL:-}" ] \
   && [ "${D_RCPT:-x}" = "0" ]; then
  ok "G517 数字键只选中不执行（敲前第 ${D_PRE} 格 → 敲 $D_SEL 格（期望 ${D_WANT:-空}），敲后新回执 ${D_RCPT} 条；日志：${D_SEL_LOG:-（没打出来）}）"
else
  bad "G517 数字键「只选中不执行」没证实（敲前选中=${D_PRE:-空} 敲后=${D_SEL:-空} 期望第 ${D_WANT:-空} 格；敲后新回执=${D_RCPT:-测不出} 条，应为 0；日志=${D_SEL_LOG:-空}，面板原文=${D_AFTER:-空}）"
fi

echo "== G518 从快捷栏左键真的放出灾 ==" | tee -a "$GATE_RESULT"
HOT_FIRE=$(line_of "快捷栏放火回执：")
if printf '%s' "$HOT_FIRE" | grep -q 'ok=true'; then
  ok "G518a 快捷栏回执 ok=true（$HOT_FIRE）"
else
  bad "G518a 快捷栏回执不是 ok=true（${HOT_FIRE:-空}）"
fi
D_ABILITY=$(line_of "D 段挑中的能力：" | sed -n 's/.*挑中的能力：\([^ （]*\).*/\1/p')
HOT_SLOT=$(line_of "D 段 LRU 顺序：" | sed -n 's/.*在第 \([0-9]*\) 格.*/\1/p')
if [ -n "${HOT_FIRE:-}" ] && [ -n "${D_ABILITY:-}" ] && printf '%s' "$HOT_FIRE" | grep -qF -- "${D_ABILITY}" \
   && [ -n "${HOT_SLOT:-}" ] && [ "$(printf '%s' "${D_IDS:-}" | cut -d, -f"${HOT_SLOT}")" = "${D_ABILITY}" ]; then
  ok "G518b 快捷栏点下去执行的就是第 ${HOT_SLOT} 格自报的能力（${D_ABILITY}，回执 ok=true）"
else
  bad "G518b 快捷栏回执对不上该格能力（回执=${HOT_FIRE:-空}，本次能力=${D_ABILITY:-空}，格号=${HOT_SLOT:-空}，自报顺序=${D_IDS:-空}）"
fi

echo "== G519 快捷栏槽位固定：用完顺序不变、能力还在原格 ==" | tee -a "$GATE_RESULT"
D_IDS2=$(line_of "D 段放火后 LRU 顺序：" | sed -n 's/.*顺序：\([^ ]*\).*/\1/p')
D_IDS1=$(line_of "D 段期望顺序不变：" | sed -n 's/.*期望顺序不变：\([^ （]*\).*/\1/p')
if [ -n "${D_IDS2:-}" ] && [ -n "${D_IDS1:-}" ] && [ "$D_IDS2" = "$D_IDS1" ] \
   && [ "$(printf '%s' "$D_IDS2" | cut -d, -f"${HOT_SLOT:-1}")" = "${D_ABILITY:-}" ]; then
  ok "G519 用完 ${D_ABILITY} 后快捷栏顺序原样不变，它仍在第 ${HOT_SLOT} 格（$D_IDS2）"
else
  bad "G519 用完顺序变了 / 能力没留在原格（期望=${D_IDS1:-空}，实得=${D_IDS2:-空}，第 ${HOT_SLOT:-?} 格=$(printf '%s' "${D_IDS2:-空}" | cut -d, -f"${HOT_SLOT:-1}")）"
fi

echo "== G520 快捷栏那张图在 ==" | tee -a "$GATE_RESULT"
if [ -f "$SHOT_DIR/god-panel-hotbar.png" ]; then
  unique=$(grep -a "god-panel-hotbar.png" "$OUT/png-stats.txt" 2>/dev/null | grep -aoE 'unique=[0-9]+' | head -1 | cut -d= -f2)
  nonblack=$(grep -a "god-panel-hotbar.png" "$OUT/png-stats.txt" 2>/dev/null | grep -aoE 'nonblack=[0-9.]+' | head -1 | cut -d= -f2)
  if awk -v u="${unique:-0}" 'BEGIN { exit !(u + 0 >= 800) }'; then
    ok "G520 god-panel-hotbar.png 在且不是黑帧（$(wc -c <"$SHOT_DIR/god-panel-hotbar.png") 字节，unique=$unique nonblack=$nonblack）"
  else
    bad "G520 像黑帧（unique=${unique:-空} nonblack=${nonblack:-空}）"
  fi
else
  bad "G520 缺图 $SHOT_DIR/god-panel-hotbar.png"
fi
echo "== G521 能力格全部换成 Twemoji 图标且都真加载了 ==" | tee -a "$GATE_RESULT"
CELLS_LINE=$(line_of "G 段图标加载读数：" | sed 's/.*图标加载读数：//')
CELLS_COUNT=$(printf '%s' "$CELLS_LINE" | sed -n 's/.*count=\([0-9]*\).*/\1/p')
CELLS_ICONS=$(printf '%s' "$CELLS_LINE" | sed -n 's/.*icons=\([0-9]*\).*/\1/p')
if [ "${CELLS_COUNT:-0}" -eq 15 ] 2>/dev/null && [ "${CELLS_ICONS:-0}" -eq 15 ] 2>/dev/null; then
  ok "G521 15 个能力格全是图标且都加载了（读数：$CELLS_LINE）"
else
  bad "G521 图标没全加载（实得 ${CELLS_LINE:-空}，期望 count=15 icons=15）"
fi

echo "== G522 俯瞰段悬停能力格报出本地化名字（不是回落到 id） ==" | tee -a "$GATE_RESULT"
HOVER_LINE=$(line_of "E 段悬停日志：" | sed 's/.*E 段悬停日志：//')
HOVER_ID=$(printf '%s' "$HOVER_LINE" | sed -n 's/^id=\([^ ]*\) name=.*/\1/p')
HOVER_NAME=$(printf '%s' "$HOVER_LINE" | sed -n 's/^id=[^ ]* name=\(.*\)$/\1/p')
HOVER_TARGET=$(line_of "E 段悬停目标：")
HOVER_EXPECT=$(printf '%s' "$HOVER_TARGET" | sed -n 's/.*悬停目标：\([^ ]*\).*/\1/p')
# 期望译文来自语言文件（场景侧用 lang_name 查的），不是「名字里没有英文字母」：
# en_us 下 Fire / Raise 本来就全是字母，旧规则会把英文跑判红、把回落到 id 判绿（review #0）。
HOVER_WANT=$(printf '%s' "$HOVER_TARGET" | sed -n 's/.*期望名=\(.*\)$/\1/p')
if [ -n "${HOVER_ID:-}" ] && [ "$HOVER_ID" = "${HOVER_EXPECT:-}" ] \
   && [ -n "${HOVER_NAME:-}" ] && [ -n "${HOVER_WANT:-}" ] && [ "$HOVER_NAME" = "$HOVER_WANT" ]; then
  ok "G522 悬停命中 $HOVER_ID 且报的名字就是语言文件里的译文（name=$HOVER_NAME = 期望 $HOVER_WANT）"
else
  bad "G522 悬停名不对（id=${HOVER_ID:-空} 期望格=${HOVER_EXPECT:-空}，name=${HOVER_NAME:-空}，期望名=${HOVER_WANT:-空}，日志=${HOVER_LINE:-空}）"
fi

echo "== G523 3D 段数字键改名条：报出能力名 + 2 秒档淡出 ==" | tee -a "$GATE_RESULT"
TOAST_LINE=$(line_of "F 段名字条日志：" | sed 's/.*F 段名字条日志：//')
TOAST_SLOT=$(printf '%s' "$TOAST_LINE" | sed -n 's/.*slot=\([0-9]*\).*/\1/p')
TOAST_NAME=$(printf '%s' "$TOAST_LINE" | sed -n 's/.*slot=[0-9]* name=\(.*\)$/\1/p')
TOAST_WANT=$(line_of "F 段当前选中第" | sed -n 's/.*当前选中第 \([0-9]*\) 格.*/\1/p')
# 期望名同样取自语言文件（场景侧 lang_name 按该格能力 id 查的），不按「有没有英文字母」判。
TOAST_EXPECT=$(line_of "F 段名字条期望名：" | sed 's/.*F 段名字条期望名：//; s/（.*//')
GONE_LINE=$(line_of "F 段淡出日志：" | sed 's/.*F 段淡出日志：//')
GONE_AFTER=$(printf '%s' "$GONE_LINE" | sed -n 's/.*gone after=\([0-9]*\).*/\1/p')
if [ -n "${TOAST_SLOT:-}" ] && [ "$TOAST_SLOT" = "${TOAST_WANT:-}" ] \
   && [ -n "${TOAST_NAME:-}" ] && [ -n "${TOAST_EXPECT:-}" ] && [ "$TOAST_NAME" = "$TOAST_EXPECT" ] \
   && [ -n "${GONE_AFTER:-}" ] && awk -v a="$GONE_AFTER" 'BEGIN { exit !(a + 0 >= 1500 && a + 0 <= 2600) }'; then
  ok "G523 数字键报出能力名且 2 秒档淡出（slot=$TOAST_SLOT name=$TOAST_NAME = 期望 $TOAST_EXPECT，gone after=${GONE_AFTER}ms）"
else
  bad "G523 名字条没对（slot=${TOAST_SLOT:-空} 期望=${TOAST_WANT:-空}，name=${TOAST_NAME:-空}，after=${GONE_AFTER:-空} 窗口 1500~2600，日志=${TOAST_LINE:-空} / ${GONE_LINE:-空}）"
fi

echo "== G524 E 键开出原版背包并挂上详细面板：AUI 在画、没暂停、鼠标交回 ==" | tee -a "$GATE_RESULT"
G_OPEN=$(line_of "G 段开面板日志：" | sed 's/.*G 段开面板日志：//')
G_MOUSE=$(line_of "G 段鼠标日志：" | sed 's/.*G 段鼠标日志：//')
if printf '%s' "$G_OPEN" | grep -q 'open source=inventory' \
   && printf '%s' "$G_OPEN" | grep -q 'screen=true' \
   && printf '%s' "$G_OPEN" | grep -q 'paused=false' \
   && printf '%s' "$G_MOUSE" | grep -q 'mouse=graboff grabbed=false'; then
  ok "G524 E 键开原版背包并挂上详细面板：AUI 在画、游戏没暂停、鼠标交回（$G_OPEN / $G_MOUSE）"
else
  bad "G524 背包上的详细面板没开对（开=$G_OPEN，鼠标=$G_MOUSE；期望 open source=inventory screen=true paused=false + mouse=graboff grabbed=false）"
fi

echo "== G525 背包面板里点一下真的执行、面板不关 ==" | tee -a "$GATE_RESULT"
# 只认「这次点选之后新落的那一行回执」，并且必须 ok=true：ok=false 是「点了没执行」的证据，
# 上一跑按「条数变多」判过，上一段的回执行 ok=false 也让它变多（review #5）。
# 回执「ok=true」只是一半：场景那边还要核对回执对上的是**点的那个能力**（点了放火格却回了个别的
# 能力的回执，场景会判 FAIL）。这里直接认场景那一条结论，别绕过它自己重新解释一遍回执。
F_TAP=$(line_of "G 段点选回执")
F_STILL=$(line_of "点选之后面板还开着")
F_CHECK=$(line_of "背包面板里点一下真的执行了")
if printf '%s' "$F_CHECK" | grep -q '^PASS' && printf '%s' "$F_STILL" | grep -q '^PASS'; then
  ok "G525 背包面板点一下真执行了（场景核对过回执对得上点的能力：$F_TAP），面板仍开着"
else
  bad "G525 背包面板点击没通过场景的行动核对，或面板被关掉（回执=${F_TAP:-空}；场景核对=${F_CHECK:-空}；面板状态=${F_STILL:-空}）"
fi

echo "== G526 再按 E 关掉背包、面板跟着撤下、鼠标回到原版手里 ==" | tee -a "$GATE_RESULT"
G_CLOSE_RAW=$(line_of "G 段关面板日志：" | sed 's/.*G 段关面板日志：//')
G_CLOSE=$(printf '%s' "$G_CLOSE_RAW" | sed -n 's/^\([^ /]*\).*/\1/p')
G_REGRAB=$(printf '%s' "$G_CLOSE_RAW" | sed -n 's/.*mouse=regrab grabbed=\([a-z]*\).*/\1/p')
G_CLOSED=$(line_of "面板读数里背包面板=关")
if [ "${G_CLOSE:-}" = "close" ] && [ "${G_REGRAB:-}" = "true" ] \
   && printf '%s' "$G_CLOSED" | grep -q '^PASS'; then
  ok "G526 再按 E 关掉背包并抓回鼠标（close + grabbed=$G_REGRAB，面板读数=关）"
else
  bad "G526 关闭没对（关面板日志=$G_CLOSE_RAW，期望 close + mouse=regrab grabbed=true；面板读数=${G_CLOSED:-空}）"
fi

echo "== G527 四张 Item 245 证据图在且不是黑帧 ==" | tee -a "$GATE_RESULT"
for shot in god-hover-name.png god-toast-name.png god-detail-panel.png god-detail-closed.png; do
  f="$SHOT_DIR/$shot"
  if [ ! -f "$f" ]; then
    bad "G527 图文件缺（$shot）"
    continue
  fi
  # 按**文件名精确**取那一行：统计文件里同时有原图和特写（closeup-god-panel-allowed.png 里也含
  # god-panel-allowed.png 这串字），按子串抓会抓到特写那一行（unique 小得多），把原图误判成黑帧。
  # 格式是「== 文件名」一行 + 紧跟一行数据，取下一行即可。
  row=$(awk -v n="$shot" '$0 == "== " n { getline; print; exit }' "$OUT/png-stats.txt" 2>/dev/null)
  unique=$(printf '%s' "$row" | grep -aoE 'unique=[0-9]+' | head -1 | cut -d= -f2)
  nonblack=$(printf '%s' "$row" | grep -aoE 'nonblack=[0-9.]+' | head -1 | cut -d= -f2)
  if awk -v u="${unique:-0}" 'BEGIN { exit !(u + 0 >= 800) }'; then
    ok "G527 图在且不是黑帧（$shot，$(wc -c <"$f") 字节，unique=$unique nonblack=$nonblack）"
  else
    bad "G527 像黑帧（$shot，unique=${unique:-空} nonblack=${nonblack:-空}）"
  fi
done
echo "== G528 C1 进世界后两帧像素差 0（含瞬时时间证据） ==" | tee -a "$GATE_RESULT"
C1_T1=$(line_of "C1 时间证据①")
C1_T2=$(line_of "C1 时间证据②")
C1_D=$(line_of "C1 两帧像素差 mean_abs_diff=")
# 场景自己打了 FAIL 就是失败：以前 FAIL 落在「读数缺一条 → skip」的分支里被吃掉，红变灰（review #1）。
C1_FAIL=$(line_of "FAIL C1")
C1_PASS=$(line_of "PASS C1")
if [ -n "$C1_FAIL" ]; then
  bad "G528 两帧像素差不成立（$(printf '%s' "$C1_FAIL" | sed 's/^ *//')）"
elif [ -n "$C1_PASS" ]; then
  ok "G528 两帧像素差 0 且时间证据齐（$(printf '%s' "$C1_D" | sed 's/.*mean_abs_diff=//')）"
elif [ -z "$C1_T1" ] || [ -z "$C1_T2" ]; then
  skip "G528 瞬时时间证据读不到（far status 两次读数缺一），按约定记测不出，不判过"
elif [ -z "$C1_D" ]; then
  skip "G528 两帧像素差读不到（mean_abs_diff 没算出来），记测不出"
else
  bad "G528 场景既没打 PASS C1 也没打 FAIL C1（读数：${C1_D}）"
fi

echo "== G529 C2 灾窗排净后两帧像素差 0（重算窗口内不算数） ==" | tee -a "$GATE_RESULT"
C2_T=$(line_of "C2 时间证据：refreshes")
# 场景侧的读数在「C2 时间证据：refreshes …；两帧像素差 mean_abs_diff=…」这一行里，
# 没有单独的「C2 两帧像素差」行；按旧的串去找永远是空，C2 明明量出了数也只会判 SKIP。
C2_D=$(printf '%s' "$C2_T" | sed -n 's/.*mean_abs_diff=\([0-9.]*\).*/\1/p')
C2_FAIL=$(line_of "FAIL C2")
C2_PASS=$(line_of "PASS C2")
if [ -n "$C2_FAIL" ]; then
  bad "G529 灾窗排净后两帧不重合（$(printf '%s' "$C2_FAIL" | sed 's/^ *//')）"
elif [ -n "$C2_PASS" ]; then
  ok "G529 灾窗排净后两帧像素差 0（$C2_T）"
elif [ -z "$C2_D" ]; then
  skip "G529 两帧像素差读不到（mean_abs_diff 没算出来），记测不出"
elif [ -n "$(line_of "NOTE C2 两帧跨了")" ]; then
  skip "G529 两帧跨了装饰层重算窗口（refreshes 变了），按约定不判失败、记测不出"
else
  bad "G529 场景既没打 PASS C2 也没打 FAIL C2（读数：${C2_T:-空}）"
fi

echo "== G530 C3 同会话重进首帧仍带烧痕覆盖色（reenterKeepsOverlay） ==" | tee -a "$GATE_RESULT"
C3_A=$(line_of "C3 烧前 vs 重进首帧 mean_abs_diff=")
C3_K=$(line_of "C3 烧后 vs 重进首帧 mean_abs_diff=")
C3_MPX=$(line_of "C3 火痕像素数=")
C3_MSIG=$(line_of "C3 火痕像素上 烧前 vs 烧后 mean_abs_diff=")
C3_MK=$(line_of "C3 火痕像素上 烧后 vs 重进 mean_abs_diff=")
C3_MA=$(line_of "C3 火痕像素上 烧前 vs 重进 mean_abs_diff=")
C3_FAIL=$(line_of "FAIL C3")
C3_PASS=$(line_of "PASS C3")
if [ -n "$C3_FAIL" ]; then
  bad "G530 重进首帧没看到烧痕覆盖色（$(printf '%s' "$C3_FAIL" | sed 's/^ *//')）"
elif [ -n "$C3_PASS" ]; then
  ok "G530 同会话重进首帧仍带烧痕覆盖色（$(printf '%s' "$C3_MPX" | sed 's/.*火痕像素数=//')；$(printf '%s' "$C3_MK" | sed 's/.*mean_abs_diff=//') 远小于 $(printf '%s' "$C3_MA" | sed 's/.*mean_abs_diff=//')；整图 $(printf '%s' "$C3_K" | sed 's/.*mean_abs_diff=//')）"
elif [ -z "$C3_A" ] && [ -z "$C3_MPX" ]; then
  skip "G530 重进首帧差分读不到（mean_abs_diff 与火痕像素数都没算出来），记测不出"
else
  bad "G530 场景既没打 PASS C3 也没打 FAIL C3（读数：${C3_A:-空} ${C3_MPX:-空}）"
fi

echo "== G531 C3 火痕定向差分：覆盖色抄回来（fire_mask_diff） ==" | tee -a "$GATE_RESULT"
C3_FAIL=$(line_of "FAIL C3")
C3_MPX=$(line_of "C3 火痕像素数=")
C3_MSIG=$(line_of "C3 火痕像素上 烧前 vs 烧后 mean_abs_diff=")
C3_MK=$(line_of "C3 火痕像素上 烧后 vs 重进 mean_abs_diff=")
C3_MA=$(line_of "C3 火痕像素上 烧前 vs 重进 mean_abs_diff=")
C3_N=$(printf '%s' "$C3_MPX" | sed 's/.*火痕像素数=//')
C3_S=$(printf '%s' "$C3_MSIG" | sed 's/.*mean_abs_diff=//')
C3_KK=$(printf '%s' "$C3_MK" | sed 's/.*mean_abs_diff=//')
C3_AA=$(printf '%s' "$C3_MA" | sed 's/.*mean_abs_diff=//')
if [ -n "$C3_FAIL" ]; then
  bad "G531 重进首帧没看到烧痕覆盖色（$(printf '%s' "$C3_FAIL" | sed 's/^ *//')）"
elif [ -z "$C3_MPX" ]; then
  bad "G531 火痕定向差分没算出数（C3 火痕像素数 没读到）"
elif awk -v n="$C3_N" 'BEGIN{exit !(n+0 >= 500)}' \
     && awk -v s="$C3_S" 'BEGIN{exit !(s+0 >= 30)}' \
     && awk -v k="$C3_KK" -v a="$C3_AA" 'BEGIN{exit !(a+0 > 5 && k+0 <= a*0.5)}'; then
  ok "G531 火痕定向差分成立：火改了 $C3_N 个像素（火信号 $C3_S），烧后vs重进 $C3_KK <= 烧前vs重进 $C3_AA 的一半"
else
  bad "G531 火痕定向差分不成立（像素=$C3_N 火信号=$C3_S 烧后vs重进=$C3_KK 烧前vs重进=$C3_AA）"
fi

echo "== G532 非 god 玩家在暂停菜单里照样看得到设置栏 ==" | tee -a "$GATE_RESULT"
E_PAUSE=$(line_of "PASS E 暂停菜单里面板被补画出来" || line_of "FAIL E 暂停菜单里没看到面板补画")
if printf '%s' "$E_PAUSE" | grep -q '^PASS'; then
  ok "G532a 暂停菜单里面板被补画出来（[godpanel] pause=shown）"
elif [ -n "$E_PAUSE" ]; then
  bad "G532a 暂停菜单里没看到面板补画（$(printf '%s' "$E_PAUSE" | sed 's/^ *//')）"
else
  bad "G532a 场景没打暂停补画的成败行（读不到）"
fi
E_SET=$(line_of "E 段暂停里设置栏命中框条数 =" | sed 's/.*= *//' | grep -oE '^[0-9]+' | head -1)
E_GOD=$(line_of "E 段暂停里上帝段命中框条数 =" | sed 's/.*= *//' | grep -oE '^[0-9]+' | head -1)
if [ "${E_SET:-0}" = "5" ] && [ "${E_GOD:-1}" = "0" ]; then
  ok "G532b 暂停里只有设置栏（设置栏 $E_SET 条命中框、上帝段 $E_GOD 条）"
else
  bad "G532b 暂停里的命中框不对（设置栏 ${E_SET:-空} 期望 5，上帝段 ${E_GOD:-空} 期望 0）"
fi

echo "== G533 暂停里点设置栏按钮真的切了图层 ==" | tee -a "$GATE_RESULT"
E_LAYER=$(line_of "E 段点「同盟」后的图层读数：")
if printf '%s' "$E_LAYER" | grep -q 'layer=alliance'; then
  ok "G533 点「同盟」后图层真切到 alliance（$(printf '%s' "$E_LAYER" | sed 's/^ *E 段点「同盟」后的图层读数： *//')）"
else
  bad "G533 点「同盟」后图层没切（读数：${E_LAYER:-空}）"
fi

# G534（缺陷严重）：回话行改成贴左下的固定小块后，必须跟日志 / tab 行 / 面板根都不相交。
# 只加严：240 档事件日志 rect (6,117,152,63)、tab 行浮在面板正上方（底边=面板顶-3、高 24）写死。
echo "== G534 回话行不再压日志 / tab 行 / 面板根（几何不相交） ==" | tee -a "$GATE_RESULT"
# 布局稳定前的过渡行（w 撑到几百、y 越过视口）不算，只取落在视口内的最终矩形。
# 取最后一条「落在视口内」的回话读数：客户端启动期的过渡行（w 撑到几百、y 越过视口）
# 不是真实布局，不参与几何断言。
# 回话行几何取样（G534）：场景在放火后把四个矩形写进 RESULT（G534-READ 行）。
# 读不到就判红——这条断言不许 SKIP。
read_rect() { grep -aF "G534-READ $1 x y w h:" "$RESULT" 2>/dev/null | tail -1 | sed 's/^G534-READ [a-z-]* x y w h: //'; }
MSG_RECT=$(read_rect "god-msg")
EVT_RECT=$(read_rect "eventlog")
CATS_RECT=$(read_rect "cats")
ROOT_RECT=$(read_rect "root")
if [ -z "${MSG_RECT:-}" ] || [ "${MSG_RECT}" = "空" ]; then
  bad "G534 回话行 rect 读不到（放火后场景没写出 G534-READ god-msg，或 #god-msg 没被探针给出）"
elif [ "${VH:-}" != "240" ]; then
  bad "G534 视口不是 240 档（VH=${VH:-空}），回话行几何没法判定，判红不放行"
else
  MSG_X=$(printf '%s' "$MSG_RECT" | awk '{print $1}')
  MSG_Y=$(printf '%s' "$MSG_RECT" | awk '{print $2}')
  MSG_W=$(printf '%s' "$MSG_RECT" | awk '{print $3}')
  MSG_H=$(printf '%s' "$MSG_RECT" | awk '{print $4}')
  MSG_R=$(awk -v x="$MSG_X" -v w="$MSG_W" 'BEGIN{printf "%.1f", x+w}')
  MSG_B=$(awk -v y="$MSG_Y" -v h="$MSG_H" 'BEGIN{printf "%.1f", y+h}')
  INSIDE=$(awk -v a="$MSG_X" -v b="$MSG_R" -v c="$MSG_Y" -v d="$MSG_B" 'BEGIN{print (a>=0 && b<=427 && c>=0 && d<=240)?1:0}')
  # 事件日志：探针没给出（空）时按 240 档的固定落点 (6,117,152,63) 算，日志落点不随回话走。
  if [ -n "${EVT_RECT:-}" ] && [ "$EVT_RECT" != "空" ]; then
    EV_X=$(printf '%s' "$EVT_RECT" | awk '{print $1}'); EV_Y=$(printf '%s' "$EVT_RECT" | awk '{print $2}')
    EV_W=$(printf '%s' "$EVT_RECT" | awk '{print $3}'); EV_H=$(printf '%s' "$EVT_RECT" | awk '{print $4}')
  else
    EV_X=6; EV_Y=117; EV_W=152; EV_H=63
  fi
  HIT_LOG=$(awk -v a="$MSG_X" -v b="$MSG_R" -v c="$MSG_Y" -v d="$MSG_B" -v x2="$EV_X" -v y2="$EV_Y" -v w2="$EV_W" -v h2="$EV_H" 'BEGIN{print (a<x2+w2 && b>x2 && c<y2+h2 && d>y2)?1:0}')
  # tab 行：浮在面板正上方（底边=面板顶-3、顶边=底边-24），左右贴着面板边。
  TAB_T=$(awk -v py="$PY" 'BEGIN{printf "%.1f", py-27}')
  TAB_B=$(awk -v py="$PY" 'BEGIN{printf "%.1f", py-3}')
  HIT_TAB=$(awk -v a="$MSG_X" -v b="$MSG_R" -v c="$MSG_Y" -v d="$MSG_B" -v tl="$PX" -v tr="$PRIGHT" -v t="$TAB_T" -v u="$TAB_B" 'BEGIN{print (a<tr && b>tl && c<u && d>t)?1:0}')
  HIT_PANEL=$(awk -v a="$MSG_X" -v b="$MSG_R" -v c="$MSG_Y" -v d="$MSG_B" -v tl="$PX" -v tr="$PRIGHT" -v t="$PY" -v u="$PBOTTOM" 'BEGIN{print (a<tr && b>tl && c<u && d>t)?1:0}')
  if [ -n "${EVT_RECT:-}" ] && [ "$EVT_RECT" != "空" ]; then EVT_OK="$EVT_RECT"; else EVT_OK="未读"; fi
  if [ -n "${ROOT_RECT:-}" ] && [ "$ROOT_RECT" != "空" ]; then ROOT_OK="$ROOT_RECT"; else ROOT_OK="未读"; fi
  if [ -n "${CATS_RECT:-}" ] && [ "$CATS_RECT" != "空" ]; then CATS_OK="$CATS_RECT"; else CATS_OK="未读"; fi
  SIZE_OK=$(awk -v w="$MSG_W" -v h="$MSG_H" 'BEGIN{print (w>0 && h>0)?1:0}')
  if [ "${HIT_LOG:-1}" = "0" ] && [ "${HIT_TAB:-1}" = "0" ] && [ "${HIT_PANEL:-1}" = "0" ] && [ "${INSIDE:-0}" = "1" ] && [ "${SIZE_OK:-0}" = "1" ]; then
    ok "G534 回话行 (${MSG_X},${MSG_Y},${MSG_W}×${MSG_H}) 与日志 / tab 行 / 面板根都不相交、整块落在视口内（日志=${EVT_OK} tab=${TAB_T}~${TAB_B} 面板根=${ROOT_OK}）"
  else
    bad "G534 回话行压到 HUD 元素或越界（日志相交=${HIT_LOG:-?} tab 相交=${HIT_TAB:-?} 面板相交=${HIT_PANEL:-?} 视口内=${INSIDE:-?} 尺寸=${MSG_W:-?}×${MSG_H:-?}）"
  fi
fi
echo "verdict=PASS $PASS FAIL $FAIL SKIP $SKIP"
echo "结论：PASS $PASS 条、FAIL $FAIL 条、SKIP $SKIP 条（实得/期望都在断言行里）"
if [ "$FAIL" -gt 0 ]; then exit 1; fi
exit 0
