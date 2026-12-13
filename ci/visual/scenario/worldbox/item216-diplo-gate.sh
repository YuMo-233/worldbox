#!/usr/bin/env bash
# item 216 外交面板云端判据（薄壳）。
#
# 两条腿，缺一不可，全靠**读数**，不靠肉眼看图：
#
#   一、诊断行（客户端日志）——面板自己打的那几行：
#         [diplo-panel] 附庸=名字1,名字2 宗主=- 目标行数=N 联盟行数=N
#                         附庸行y=A 附庸行高=B 宗主行y=C 宗主行高=D 屏高=H
#       断言：附庸栏含乙国、丙国；目标行数 == 5；联盟行数 >= 4。
#       这条证明「面板拿到了自己的附庸、目标行数对得上、联盟不再被 3 行卡死」。
#       再加上可见性断言：A > 0、A + B <= H（宗主行同理）—— 数据有 ≠ 玩家看得见，
#       854×480 下这两栏曾被面板底边裁在屏幕外，读数全绿、图上没有（2026-12-11 假绿）。
#
#         [diplo-label] 栏位=<id> 渲染宽=W 允许宽=MAX 截断=no|yes 文本=<标签原文>
#       断言：每个栏位标签 截断=no。渲染宽是「这句字要多宽」，允许宽是布局实际给的宽度；
#       不用「文本里出现过某标签」判 —— 被省略号切成 `My overl**` 时那句话照样成立。
#
#         [diplo-col] 栏=inbox|outbox|alliance|truce|targets 行数=N [空栏=暂无 y= 行高= 屏高= 盒=x,y,w,h]
#       断言：行数为 0 的栏必须带「空栏=暂无」（主人打回的「空栏整片空白」），
#       并且占位行 y > 0、y + 行高 <= 屏高（在屏幕内），盒里还得真的画出了字（见第三段）。
#
#         [diplo-hint] 名= 渲染宽= 允许宽= 折宽= 提示右缘= 面板右缘= 越界=yes|no 行右缘= 行越界=yes|no 行顶= 行底= 面板底= 行数= 该折行数= 最宽行= 截断=yes|no 空白= AUI折宽= 文本=
#         [diplo-alliance] 行= 渲染宽= 允许宽= 折宽= 行顶= 行底= 面板底= 行数= 该折行数= 最宽行= 截断=yes|no 空白= AUI折宽= 文本=
#       断言：提示行 越界=no（右缘 <= 面板右缘）、行越界=no（折行后每一行的右端都不越过面板右缘）、
#             截断=no；联盟行 截断=no。
#       截断的定义：一行装不下（渲染宽 > 允许宽）而 AUI 只渲染了 1 行（行数<=1）——
#       行数是问 AUI 自己（Text.wrap）拿的真实渲染行数，不是自己按宽度估的，
#       所以 white-space:nowrap 的省略号截断能被抓出来（改前红、改后绿）。
#
#       折宽 = 这一行实际用来折行的宽度，只由布局决定（父容器内容右缘 − 本行内容左缘），
#       跟本行自己渲染成多宽无关。行顶/行底/面板底 = 这一行的上下缘与面板下缘，只做诊断用
#       （面板是滚动容器，健康状态下联盟行自己就可能落在折线以下，不据此判红）。
#
#   一·五·三、折行结果本身（文本层面）——把每条读数重建回来（多行记录的续行仍带前缀，
#        负载不以 `[` 开头），再逐行判：
#        甲、非末行 >= 2 字（末行豁免：自然收尾允许只剩一个字）；
#        乙、不许有整行只有分隔符（`、` / `·` / `，` …）；
#        丙、`乙国` 两个字必须落在同一行（国家名不许被劈开）；
#        丁、联盟行最多 4 行（这段文本 357px 宽、折宽 179px，正常折行 <= 3 行）；
#        戊、【钉根因】同一行的 `折宽` 跨 tick 必须恒等，`允许宽` 跨 tick 收缩次数 <= 2
#            （基线 172.2 → 163.2 → … → 125.1 这个逐 tick 收缩序列本身就是根因证据）。
#        只看最终行数的话，下次换个内容又可能绕回去，所以戊必须单独钉。
#   二、像素读数（外交面板矩形区域）——同机位「面板关 / 面板开」两帧差分：
#         changed_ratio >= 0.35、mean_abs >= 8.0
#       证明面板真的画进那块矩形了、不是一片空白。框由场景脚本当场量（DOM.getBoxModel
#       换算成物理像素）写进 item216-diplo-rect.tsv；判据跑在客户端被杀之后，读不到 DOM。
#
# 环境：VB_OUT_DIR（本次运行输出根）、VB_SHOT_DIR（截图目录）、VB_RUN_LOG（客户端日志）、
#       GITHUB_STEP_SUMMARY（可选）。
# 输出：$VB_OUT_DIR/item216-diplo-gate.txt，任何一条不过 → verdict=RED、退出码 1。
set +e

OUT_DIR="${VB_OUT_DIR:-build}"
SHOTS="${VB_SHOT_DIR:-$OUT_DIR/shots}"
OUT="${OUT_DIR}/item216-diplo-gate.txt"
CLIENT_LOG="${VB_RUN_LOG:-$OUT_DIR/client.log}"
RECT_TSV="${SHOTS}/item216-diplo-rect.tsv"
PANEL_PNG="${SHOTS}/item216-diplo-panel.png"
CLOSED_PNG="${SHOTS}/item216-diplo-closed.png"
mkdir -p "$OUT_DIR"
: >"$OUT"
code=0
# 产物是唯一的口：note/bad 只往 $OUT 里追加，stdout 在末尾由 cat "$OUT" 一次性出，
# 所以每一行（包括 verdict=）在屏幕上只出现一次。
note() { echo "$*" >>"$OUT"; }
bad() { echo "【红】$*" >>"$OUT"; code=1; }

# 「数据有 ≠ 玩家看得见」：断言这行**落在屏幕内**。y / 行高 / 屏高 都是 GUI 逻辑 px。
assert_visible() { # <标签> <y> <行高> <屏高>
  local label="$1" y="$2" h="$3" vh="$4"
  case "${y:-}" in
    ''|-) bad "$label 没有坐标读数（面板没报几何，或元素没布局）"; return ;;
  esac
  case "$y" in
    -*) bad "$label y=$y 是负值（元素没上屏）"; return ;;
  esac
  if [ "$y" -le 0 ]; then
    bad "$label y=$y 不大于 0（贴在视口顶上，等同没上屏）"
    return
  fi
  if [ "${h:-0}" = "0" ]; then
    bad "$label 行高为 0（元素被压没了）"
  elif [ $((y + h)) -le "$vh" ]; then
    note "  ok $label 在屏幕内（y=$y 行高=$h 下沿=$((y + h)) <= 屏高=$vh）"
  else
    bad "$label 被裁在屏幕外（y=$y 行高=$h 下沿=$((y + h)) > 屏高=$vh）"
  fi
}

# ---------------------------------------------------------------- 一、诊断行

note "== 面板诊断行（读客户端日志，不读像素） =="
if [ ! -f "$CLIENT_LOG" ]; then
  bad "没有客户端日志 $CLIENT_LOG（场景脚本没跑完？）"
else
  note "  客户端日志：$CLIENT_LOG"
  LINE=$(grep -a '\[diplo-panel\]' "$CLIENT_LOG" 2>/dev/null | tail -1)
  if [ -z "$LINE" ]; then
    bad "日志里没有 [diplo-panel] 诊断行（面板没画上去，或者打日志那步没跑到）"
  else
    note "  诊断行：${LINE#*\[diplo-panel\]}"
    VASSALS=$(printf '%s' "$LINE" | sed -n 's/.*附庸=\([^ ]*\).*/\1/p')
    SUZERAIN=$(printf '%s' "$LINE" | sed -n 's/.*宗主=\([^ ]*\).*/\1/p')
    TARGET_ROWS=$(printf '%s' "$LINE" | sed -n 's/.*目标行数=\([0-9]*\).*/\1/p')
    ALLIANCE_ROWS=$(printf '%s' "$LINE" | sed -n 's/.*联盟行数=\([0-9]*\).*/\1/p')
    VASSAL_Y=$(printf '%s' "$LINE" | sed -n 's/.*附庸行y=\([^ ]*\).*/\1/p')
    VASSAL_H=$(printf '%s' "$LINE" | sed -n 's/.*附庸行高=\([^ ]*\).*/\1/p')
    SUZ_Y=$(printf '%s' "$LINE" | sed -n 's/.*宗主行y=\([^ ]*\).*/\1/p')
    SUZ_H=$(printf '%s' "$LINE" | sed -n 's/.*宗主行高=\([^ ]*\).*/\1/p')
    SCREEN_H=$(printf '%s' "$LINE" | sed -n 's/.*屏高=\([^ ]*\).*/\1/p')
    note "  读数：附庸=$VASSALS 宗主=$SUZERAIN 目标行数=${TARGET_ROWS:-空} 联盟行数=${ALLIANCE_ROWS:-空}"
    note "  几何：附庸行y=${VASSAL_Y:-空} 行高=${VASSAL_H:-空} 宗主行y=${SUZ_Y:-空} 行高=${SUZ_H:-空} 屏高=${SCREEN_H:-空}"

    case "$VASSALS" in
      *乙国*) note "  ok 附庸栏含「乙国」" ;;
      *) bad "附庸栏没有「乙国」（拿到：$VASSALS）" ;;
    esac
    case "$VASSALS" in
      *丙国*) note "  ok 附庸栏含「丙国」" ;;
      *) bad "附庸栏没有「丙国」（拿到：$VASSALS）" ;;
    esac
    # 甲是宗主，自己不该有宗主（独立）。setup diplo 把玩家绑到甲。
    if [ "$SUZERAIN" = "-" ]; then
      note "  ok 宗主栏为「-」（甲自己就是宗主）"
    else
      bad "宗主栏应为「-」，实际：$SUZERAIN"
    fi
    # 六个王国，甲除自己外都是目标 → 5 行。
    if [ "${TARGET_ROWS:-0}" = "5" ]; then
      note "  ok 目标行数 = 5"
    else
      bad "目标行数应为 5，实际：${TARGET_ROWS:-空}"
    fi
    # 改前是 3 行硬上限；setup diplo 给了 4 个联盟，必须能读到 >= 4。
    if [ -n "${ALLIANCE_ROWS:-}" ] && [ "$ALLIANCE_ROWS" -ge 4 ]; then
      note "  ok 联盟行数 = $ALLIANCE_ROWS（>= 4，不再被 3 行卡死）"
    else
      bad "联盟行数应 >= 4，实际：${ALLIANCE_ROWS:-空}"
    fi

    # 二·五 可见性：这两栏的名字必须真的落在屏幕内，不能只活在诊断行里。
    assert_visible "附庸栏第一行" "${VASSAL_Y:-}" "${VASSAL_H:-0}" "${SCREEN_H:-0}"
    assert_visible "宗主栏那一行" "${SUZ_Y:-}" "${SUZ_H:-0}" "${SCREEN_H:-0}"

    # 二·六 附庸行真的有字：附庸块是 item 208（#98）的节点，这里读它的文本，
    # 证明这块不是「有坐标但空壳」。空行是 "-"，不许算过。
    VASSAL_TEXT=$(printf '%s' "$LINE" | sed -n 's/.*附庸文本=\([^ ]*\).*/\1/p')
    case "${VASSAL_TEXT:-}" in
      ''|-) bad "附庸行 vassal-line-0 没有文本（拿到：${VASSAL_TEXT:-空}），这块可能是空壳" ;;
      *) note "  ok 附庸行有文本（附庸文本=${VASSAL_TEXT}）" ;;
    esac

    # 二·七 附庸行参数都填上了：不许有未替换的 %s，也不许「距下次上缴 - 天」这种空日数。
    VASSAL_PH=$(printf '%s' "$LINE" | sed -n 's/.*附庸占位=\([^ ]*\).*/\1/p')
    case "${VASSAL_PH:-}" in
      no) note "  ok 附庸行参数已填（附庸占位=no，附庸文本=${VASSAL_TEXT}）" ;;
      yes) bad "附庸行有空参数痕迹（附庸占位=yes，附庸文本=${VASSAL_TEXT}）：兵/城/天数/已上缴兵没填全" ;;
      *) bad "诊断行里没有「附庸占位」字段（拿到：${VASSAL_PH:-空}）" ;;
    esac
  fi
fi

# ---------------------------------------------------------------- 一·二、写信对象每行的字段
#
# 打回时的现象：这五行只画了个国名。所以这一段**不靠数行数过关**（行数照数，字段照验）：
#   甲、数行：真画了几个对象行（`[diplo-target]` 的条数），跟「目标行数=5」对得上；
#   乙、验字段：每行的 编号 / 立场 / 兵力 / 城 / 藩属 必须是合法取值，
#       兵力、城这两个数还得真的出现在这行的文字里（字段填了但没画上去 = 白填）；
#   丙、验解析：立场文本 不能为空，也不能是 `worldbox.diplomacy.*` 这种没解析的键名
#       （键写错时 MC 会把键名原样画到屏幕上，看着像字、其实没翻译）；
#   丁、对局面：setup diplo 摆的是「乙丙是我的附庸、丁在打、戊己在停战期、戊是己的附庸」，
#       五行逐行对；对不上就是服务端算错立场，或者界面拿错了行。
#
# 立场比的是 `立场=` 那个**语言键尾巴**（my_vassal / war / …），不是屏幕上的字：
# 同一个判据在 zh_cn / en_us 下都认（en_us 里 neutral 的译文恰好也是 neutral）。
note
note "== 写信对象每一行：立场 / 兵力 / 城 / 藩属 =="

TARGET_LOG=$(grep -a '\[diplo-target\]' "$CLIENT_LOG" 2>/dev/null)
if [ -z "$TARGET_LOG" ]; then
  bad "日志里没有 [diplo-target] 读数（写信对象行没有字段读数，或那一步没跑到）"
else
  # 同一条读数会重复打（行内容一变整批重打一次，云端实测 5 行 × 3 批 = 15 条），
  # 所以按行号去重再数，数的是「画出来几行」不是「日志里有几行」。
  TARGET_COUNT=$(printf '%s\n' "$TARGET_LOG" | grep -ao '行=target-line-[0-9]*' | sort -u | wc -l | tr -d ' ')
  if [ "$TARGET_COUNT" -eq 5 ]; then
    note "  ok [diplo-target] 覆盖 5 行（按行号去重后 5 个）"
  else
    bad "[diplo-target] 应覆盖 5 行，实际 ${TARGET_COUNT} 个不同行号"
  fi

  troop_max=0
  # 行号:王国编号:应有立场:应有藩属（"-" = 它不是任何人的附庸）
  for spec in "0:2:my_vassal:-" "1:3:my_vassal:-" "2:4:war:-" "3:5:truce:6" "4:6:truce:-"; do
    tidx=$(printf '%s' "$spec" | cut -d: -f1)
    want_id=$(printf '%s' "$spec" | cut -d: -f2)
    want_stance=$(printf '%s' "$spec" | cut -d: -f3)
    want_suz=$(printf '%s' "$spec" | cut -d: -f4)
    where="target-line-$tidx（第 $((tidx + 1)) 行）"
    ONE=$(printf '%s\n' "$TARGET_LOG" | grep -a " 行=target-line-$tidx " | tail -1)
    if [ -z "$ONE" ]; then
      bad "没有 $where 的字段读数（这一行没画出来）"
      continue
    fi
    id=$(printf '%s' "$ONE" | sed -n 's/.* 编号=\([^ ]*\).*/\1/p')
    stance=$(printf '%s' "$ONE" | sed -n 's/.* 立场=\([^ ]*\).*/\1/p')
    troops=$(printf '%s' "$ONE" | sed -n 's/.* 兵力=\([^ ]*\).*/\1/p')
    cities=$(printf '%s' "$ONE" | sed -n 's/.* 城=\([^ ]*\).*/\1/p')
    suz=$(printf '%s' "$ONE" | sed -n 's/.* 藩属=\([^ ]*\).*/\1/p')
    stance_text=$(printf '%s' "$ONE" | sed -n 's/.* 立场文本=\([^ ]*\).*/\1/p')
    suz_text=$(printf '%s' "$ONE" | sed -n 's/.* 藩属文本=\([^ ]*\).*/\1/p')
    row_text=$(printf '%s' "$ONE" | sed -n 's/.* 文本=//p')

    if [ "${id:-}" = "$want_id" ]; then
      note "  ok $where 编号=$id"
    else
      bad "$where 编号应为 $want_id，实际：${id:-空}"
    fi

    case "${stance:-}" in
      neutral|war|truce|alliance|my_vassal|my_suzerain)
        if [ "$stance" = "$want_stance" ]; then
          note "  ok $where 立场=$stance（与局面一致）"
        else
          bad "$where 立场应为 $want_stance（setup diplo 摆的局面），实际：$stance"
        fi ;;
      *) bad "$where 立场不是六个取值之一（拿到：${stance:-空}）" ;;
    esac

    case "${stance_text:-}" in
      ''|-)
        bad "$where 立场文本为空（立场=$stance，翻译没解析？）" ;;
      worldbox.*)
        bad "$where 立场文本是没解析的键名（$stance_text）" ;;
      *)
        case "$row_text" in
          *"$stance_text"*) note "  ok $where 立场文本「$stance_text」真的画在行里" ;;
          *) bad "$where 立场文本「$stance_text」没出现在行文本里：$row_text" ;;
        esac ;;
    esac

    case "${troops:-}" in
      ''|*[!0-9]*)
        bad "$where 兵力不是非负整数（拿到：${troops:-空}）" ;;
      *)
        [ "$troops" -gt "$troop_max" ] && troop_max=$troops
        case "$row_text" in
          *"$troops"*) note "  ok $where 兵力=$troops（这个数真的在行里）" ;;
          *) bad "$where 兵力=$troops 但行文本里找不到这个数：$row_text" ;;
        esac ;;
    esac

    case "${cities:-}" in
      ''|*[!0-9]*)
        bad "$where 城数不是非负整数（拿到：${cities:-空}）" ;;
      *)
        case "$row_text" in
          *"$cities"*) note "  ok $where 城=$cities（这个数真的在行里）" ;;
          *) bad "$where 城=$cities 但行文本里找不到这个数：$row_text" ;;
        esac ;;
    esac

    if [ "${suz:-}" != "$want_suz" ]; then
      bad "$where 藩属应为 $want_suz，实际：${suz:-空}"
    else
      note "  ok $where 藩属=$suz（与局面一致）"
    fi
    case "${suz:-}" in
      -)
        case "${suz_text:-}" in
          ''|-) note "  ok $where 不是别人的附庸（不带附庸后缀）" ;;
          *) bad "$where 藩属=- 却带着附庸后缀「$suz_text」（自相矛盾）" ;;
        esac ;;
      ''|*[!0-9]*)
        bad "$where 藩属既不是王国编号也不是 -（拿到：${suz:-空}）" ;;
      *)
        [ "$suz" = "${id:-}" ] && bad "$where 藩属=$suz 指向自己（己国不能是自己的宗主）"
        case "$row_text" in
          *"$suz_text"*) note "  ok $where 是别人的附庸，那句「$suz_text」画在行里" ;;
          *) bad "$where 藩属=$suz 但行里没有附庸那句（藩属文本=${suz_text:-空}）：$row_text" ;;
        esac ;;
    esac
  done

  if [ "$troop_max" -gt 0 ]; then
    note "  ok 兵力不是常量 0（最大值 $troop_max，说明字段接到了真数据）"
  else
    bad "五行兵力全是 0：字段可能接错了（接到了个空壳）"
  fi
fi

# ---------------------------------------------------------------- 一·五、标签完整性

# 判据只认「渲染宽 <= 允许宽」：文本一直躺在 DOM 里，被省略号切成 `My overl**` 时
# 「文本里出现过 My overlord」照样成立 —— 那种判法证明不了没被裁。
# 渲染宽由面板用与 AUI 同一条尺子量（SetupPresets.textWidth），允许宽是布局实际给的 bounding rect。
note
note "== 标签完整性：每个栏位标签的渲染宽 <= 允许宽 =="

LABELS="label-title label-vassals label-inbox label-outbox label-alliances label-truces label-targets label-compose label-target label-kind label-note"

LABEL_LOG=$(grep -a '\[diplo-label\]' "$CLIENT_LOG" 2>/dev/null)
if [ -z "$LABEL_LOG" ]; then
  bad "日志里没有 [diplo-label] 几何读数（标签完整性无从断言）"
else
  for label in $LABELS; do
    ONE=$(printf '%s\n' "$LABEL_LOG" | grep -a "栏位=$label " | tail -1)
    if [ -z "$ONE" ]; then
      bad "$label 没有几何读数（元素缺失，或那一步没跑到）"
      continue
    fi
    NEED=$(printf '%s' "$ONE" | sed -n 's/.*渲染宽=\([^ ]*\).*/\1/p')
    BOX=$(printf '%s' "$ONE" | sed -n 's/.*允许宽=\([^ ]*\).*/\1/p')
    CUT=$(printf '%s' "$ONE" | sed -n 's/.*截断=\([^ ]*\).*/\1/p')
    if [ "$CUT" = "no" ]; then
      note "  ok $label 未截断（渲染宽=$NEED <= 允许宽=$BOX）"
    else
      bad "$label 被截断（渲染宽=${NEED:-空} > 允许宽=${BOX:-空}，截断=${CUT:-空}）"
    fi
  done
fi

# ---------------------------------------------------------------- 一·五·二、提示行 / 联盟行不许溢出、不许被省略号吃

# 两件事，都只看读数：
#   1) 提示行（.wb-hint）的**右缘**不得超过面板右缘 —— 基类 .wb-hint 是 flex:0 0 auto，
#      盒子按内容宽撑开，长句会把右缘顶出面板（越界=yes）。
#   2) 联盟行（alliance-line-N）不许被省略号截断 —— 一行装不下（渲染宽 > 允许宽）
#      而 AUI 又只渲染了 1 行（行数<=1），就是被 ellipsis 吃了（截断=yes）。
note
note "== 提示行右缘 <= 面板右缘 / 联盟行不被省略号截断 =="

HINT_LOG=$(grep -a '\[diplo-hint\]' "$CLIENT_LOG" 2>/dev/null)
if [ -z "$HINT_LOG" ]; then
  bad "日志里没有 [diplo-hint] 读数（提示行溢出无从断言）"
else
  hint_seen=0
  while IFS= read -r one; do
    [ -n "$one" ] || continue
    hint_seen=$((hint_seen + 1))
    name=$(printf '%s' "$one" | sed -n 's/.*名=\([^ ]*\).*/\1/p')
    need=$(printf '%s' "$one" | sed -n 's/.*渲染宽=\([^ ]*\).*/\1/p')
    box=$(printf '%s' "$one" | sed -n 's/.*允许宽=\([^ ]*\).*/\1/p')
    hright=$(printf '%s' "$one" | sed -n 's/.*提示右缘=\([^ ]*\).*/\1/p')
    pright=$(printf '%s' "$one" | sed -n 's/.*面板右缘=\([^ ]*\).*/\1/p')
    over=$(printf '%s' "$one" | sed -n 's/.*越界=\([^ ]*\).*/\1/p')
    cut=$(printf '%s' "$one" | sed -n 's/.*截断=\([^ ]*\).*/\1/p')
    if [ "$over" = "no" ]; then
      note "  ok 提示 $name 未越界（提示右缘=$hright <= 面板右缘=$pright）"
    else
      bad "提示 $name 顶出面板右缘（提示右缘=${hright:-空} > 面板右缘=${pright:-空}，越界=${over:-空}）"
    fi
    # 折行后每一行的右端 x + 宽 都不许越过面板右缘：行右缘 = 最宽那一行的右端。
    lright=$(printf '%s' "$one" | sed -n 's/.*行右缘=\([^ ]*\).*/\1/p')
    lover=$(printf '%s' "$one" | sed -n 's/.*行越界=\([^ ]*\).*/\1/p')
    if [ "$lover" = "no" ]; then
      note "  ok 提示 $name 折行后每行都在框内（行右缘=$lright <= 面板右缘=$pright）"
    else
      bad "提示 $name 折行后仍有行顶出面板右缘（行右缘=${lright:-空} > 面板右缘=${pright:-空}，行越界=${lover:-空}）"
    fi
    if [ "$cut" = "no" ]; then
      note "  ok 提示 $name 未被截断（渲染宽=$need 允许宽=$box）"
    else
      bad "提示 $name 被截断（渲染宽=${need:-空} > 允许宽=${box:-空}，截断=${cut:-空}）"
    fi
  done <<EOF
$HINT_LOG
EOF
  [ "$hint_seen" -gt 0 ] || bad "日志里 [diplo-hint] 一条都没解析出来（格式变了？）"
fi

ALLIANCE_LOG=$(grep -a '\[diplo-alliance\]' "$CLIENT_LOG" 2>/dev/null)
if [ -z "$ALLIANCE_LOG" ]; then
  bad "日志里没有 [diplo-alliance] 读数（联盟行截断无从断言）"
else
  alliance_seen=0
  while IFS= read -r one; do
    [ -n "$one" ] || continue
    alliance_seen=$((alliance_seen + 1))
    row=$(printf '%s' "$one" | sed -n 's/.*行=\([^ ]*\).*/\1/p')
    need=$(printf '%s' "$one" | sed -n 's/.*渲染宽=\([^ ]*\).*/\1/p')
    box=$(printf '%s' "$one" | sed -n 's/.*允许宽=\([^ ]*\).*/\1/p')
    cut=$(printf '%s' "$one" | sed -n 's/.*截断=\([^ ]*\).*/\1/p')
    if [ "$cut" = "no" ]; then
      note "  ok 联盟行 $row 未被省略号截断（渲染宽=$need 允许宽=$box）"
    else
      bad "联盟行 $row 被省略号截断（渲染宽=${need:-空} > 允许宽=${box:-空}，截断=${cut:-空}）"
    fi
  done <<EOF
$ALLIANCE_LOG
EOF
  [ "$alliance_seen" -gt 0 ] || bad "日志里 [diplo-alliance] 一条都没解析出来（格式变了？）"
fi

# ---------------------------------------------------------------- 一·五·三、折行结果本身
#
# 前两段只看几何（右缘 / 截断），看不到「折成什么样」「乙国」被劈成「乙」+「国」、「、」独占一行、
# 一 tick 比一 tick 折得更碎 —— 这三件都在**文本**里。而文本里的 \n 会被 LOGGER 拆成多条物理行，
# 续行仍带 `[Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: ` 前缀、负载不以 `[` 开头，
# 所以先把每条读数重建回来（续行按原样拼回去），再逐条判。
note
note "== 折行结果：每行 >= 2 字 / 无孤立分隔符 / 乙国不劈开 / 行数上限 / 折宽跨 tick 恒等 =="

WRAP_TSV="${OUT_DIR}/item246-wrap-lines.tsv"
WRAP_ASSERT="${OUT_DIR}/item246-wrap-assert.tsv"
rm -f "$WRAP_TSV" "$WRAP_ASSERT"

if [ ! -f "$CLIENT_LOG" ]; then
  bad "折行结果：缺客户端日志 $CLIENT_LOG"
else
  awk -v out="$WRAP_TSV" '
    function fld(key,   i, s, j) {
      i = index(cur, " " key "=")
      if (i == 0) return ""
      s = substr(cur, i + length(" " key "="))
      j = index(s, " ")
      if (j > 0) s = substr(s, 1, j - 1)
      return s
    }
    function push(   kind, id, t, text, sep) {
      if (cur == "") return
      sep = sprintf("%c", 31)
      kind = ""
      if (cur ~ /^\[diplo-alliance\]/) kind = "alliance"
      else if (cur ~ /^\[diplo-hint\]/) kind = "hint"
      if (kind != "") {
        id = fld("行")
        if (id == "") id = fld("名")
        t = index(cur, " 文本=")
        text = t > 0 ? substr(cur, t + length(" 文本=")) : ""
        gsub("\n", sprintf("%c", 30), text)
        print kind sep id sep fld("允许宽") sep fld("折宽") sep fld("行数") sep \
              fld("行底") sep fld("面板底") sep text >> out
      }
      cur = ""
    }
    {
      if ($0 ~ /DiplomacyScreen\/\]:/) {
        payload = $0
        sub(/^.*DiplomacyScreen\/\]:/, "", payload)
        sub(/^ /, "", payload)
        if (payload ~ /^\[/) { push(); cur = payload }
        else if (cur != "") cur = cur "\n" payload
      } else {
        push()
      }
    }
    END { push() }
  ' "$CLIENT_LOG"

  if [ ! -s "$WRAP_TSV" ]; then
    bad "折行结果：一条 [diplo-hint] / [diplo-alliance] 读数都没重建出来（日志缺失或格式变了）"
  else
    python3 - "$WRAP_TSV" "$WRAP_ASSERT" >>"$OUT" 2>&1 <<'PY'
import sys
from collections import OrderedDict

tsv_path, out_path = sys.argv[1], sys.argv[2]
SEP, RS = chr(31), chr(30)
records = []
with open(tsv_path, encoding="utf-8", errors="replace") as handle:
    # 不能叫 splitlines()：它会把 chr(30)/chr(31) 也当换行，把一条读数撕碎
    for raw in handle.read().split("\n"):
        raw = raw.rstrip("\r")
        if not raw.strip():
            continue
        parts = raw.split(SEP)
        if len(parts) < 8:
            continue
        record = {
            "kind": parts[0].strip(),
            "id": parts[1].strip(),
            "box": parts[2].strip(),
            "fold": parts[3].strip(),
            "rendered": parts[4].strip(),
            "bottom": parts[5].strip(),
            "pbottom": parts[6].strip(),
        }
        record["text"] = parts[7].replace(RS, "\n")
        record["lines"] = record["text"].split("\n")
        records.append(record)

results = []


def emit(tag, status, detail):
    results.append("\t".join([tag, status, detail]))


alliance = [r for r in records if r["kind"] == "alliance"]
hints = [r for r in records if r["kind"] == "hint"]
emit("重建读数", "note", "%d 条（联盟 %d / 提示 %d）" % (len(records), len(alliance), len(hints)))

if not records:
    emit("重建读数", "fail", "一条读数都没重建出来，后面的折行断言无从谈起")
else:
    # 甲：非末行 >= 2 字（末行豁免，自然收尾允许只剩一个字）
    bad_count, first = 0, ""
    for record in records:
        for index, line in enumerate(record["lines"][:-1]):
            stripped = line.strip()
            if len(stripped) < 2:
                bad_count += 1
                if not first:
                    first = "%s 第 %d 行只 %d 字「%s」" % (record["id"], index + 1, len(stripped), stripped)
    if bad_count:
        emit("甲 非末行>=2字", "fail", "%d 处单字行，例如 %s" % (bad_count, first))
    else:
        emit("甲 非末行>=2字", "ok", "所有非末行都 >= 2 字")

    # 乙：不许整行只有分隔符
    separators = set("、，,;；·．。:：/|")
    bad_count, first = 0, ""
    for record in records:
        for line in record["lines"]:
            stripped = line.strip()
            if stripped and all(ch in separators for ch in stripped):
                bad_count += 1
                if not first:
                    first = "%s 有一整行只有「%s」" % (record["id"], stripped)
    if bad_count:
        emit("乙 无孤立分隔符", "fail", "%d 行只有分隔符，例如 %s" % (bad_count, first))
    else:
        emit("乙 无孤立分隔符", "ok", "没有整行只有分隔符的行")

    # 丙：乙国 两个字必须同在一行
    checked, bad_count, first = 0, 0, ""
    for record in records:
        # 把折行处去掉再找：如果拼起来才有「乙国」、单行里找不到，就是被劈开了
        if "乙国" not in record["text"].replace("\n", ""):
            continue
        checked += 1
        if not any("乙国" in line for line in record["lines"]):
            bad_count += 1
            if not first:
                first = "%s 把「乙国」劈成两行（折开看：%s）" % (
                    record["id"], " / ".join(line.strip() for line in record["lines"])[:80])
    if checked == 0:
        # 判空比判错更危险：场景里政体名是写死的汉字，一条都摸不到就说明判据空了（场景换了 /
        # 名字被翻译了），这时候说「通过」是假的，宁可判红。
        emit("丙 乙国同在一行", "fail",
             "没有一条读数含「乙国」，本条无从判定（联盟行原文见下面的「附 入参原文」）")
    elif bad_count:
        emit("丙 乙国同在一行", "fail", "%d/%d 条含「乙国」的读数里两个字不在同一行，例如 %s" % (bad_count, checked, first))
    else:
        emit("丙 乙国同在一行", "ok", "%d 条含「乙国」的读数里两个字都同在一行" % checked)

    # 附：每条联盟读数画的第一帧原文 —— 甲/丙 这两条是语义断言，光说「通过」不算数。
    # 贴出原文才能一眼看出「乙国」这两个汉字真在文本里（en_us 下政体名仍是汉字，不走翻译键），
    # 也能看出判据摸到的是哪一条。
    shown = OrderedDict()
    for record in alliance:
        shown.setdefault(record["id"], record)
    for name, head in shown.items():
        emit("附 入参原文 %s" % name, "note", head["text"].replace("\n", " ⏎ "))

    # 丁：联盟行最多 4 行
    limit = 4
    over = []
    for record in alliance:
        folded = len(record["lines"])
        drawn = record["rendered"]
        if folded > limit or (drawn and float(drawn) > limit):
            over.append("%s 折成 %d 行 / AUI 画 %s 行" % (record["id"], folded, drawn or "?"))
    if over:
        emit("丁 联盟行<=%d行" % limit, "fail", "%d 条超限，例如 %s" % (len(over), over[0]))
    else:
        emit("丁 联盟行<=%d行" % limit, "ok", "%d 条联盟读数都没超过 %d 行" % (len(alliance), limit))

    # 戊：钉根因 —— 折宽跨 tick 必须恒等，允许宽不许逐 tick 收缩
    by_id = OrderedDict()
    for record in records:
        by_id.setdefault(record["id"], []).append(record)
    fold_seen, fold_missing, fold_varying = 0, 0, []
    worst_drops, worst_id, worst_pairs = 0, "", ""
    for name, group in by_id.items():
        folds = [r["fold"] for r in group if r["fold"]]
        if not folds:
            fold_missing += 1
        else:
            fold_seen += 1
            runs = []
            for value in folds:
                if not runs or runs[-1] != value:
                    runs.append(value)
            if len(set(folds)) > 1:
                fold_varying.append("%s: %s" % (name, " -> ".join(runs[:8])))
        boxes = [float(r["box"]) for r in group if r["box"]]
        drops = 0
        pairs = []
        for before, after in zip(boxes, boxes[1:]):
            if after < before - 0.05:
                drops += 1
                pairs.append("%.1f→%.1f" % (before, after))
        if drops > worst_drops:
            worst_drops, worst_id, worst_pairs = drops, name, "、".join(pairs[:6])
    if fold_seen == 0:
        emit("戊-1 折宽恒等", "note", "%d 行的读数都没有「折宽」字段（旧产物），本条跳过、不计红" % fold_missing)
    elif fold_varying:
        emit("戊-1 折宽恒等", "fail", "%d 行的折宽跨 tick 在变，例如 %s" % (len(fold_varying), fold_varying[0]))
    else:
        emit("戊-1 折宽恒等", "ok", "%d 行的折宽在所有 tick 上都一样" % fold_seen)
    # 阈值取 > 1：修好之后首 tick 最多落一次（pre-wrap 宽 → 折后宽，浏览器与 Java 折法一致时
    # 一次都不落），连落两次就说明环还在。写死「恰好 1 次」会假红，所以只堵「> 1」。
    if worst_drops > 1:
        emit("戊-2 允许宽不逐 tick 收缩", "fail",
             "%s 的「允许宽」跨 tick 收缩了 %d 次（%s），这就是正反馈环" % (worst_id, worst_drops, worst_pairs))
    else:
        emit("戊-2 允许宽不逐 tick 收缩", "ok",
             "最多收缩 %d 次（%s）%s" % (worst_drops, worst_id or "无",
                                        "：" + worst_pairs if worst_pairs else ""))

    # 附：行底 / 面板底（只诊断，不判红）
    geo = [r for r in records if r["kind"] == "alliance" and r["bottom"] and r["pbottom"]]
    if geo:
        beyond = [r for r in geo if float(r["bottom"]) > float(r["pbottom"])]
        emit("附 行底/面板底（只诊断）", "note",
             "%d/%d 条联盟读数的行底越过面板底（面板是滚动容器，健康状态也可能如此）" % (len(beyond), len(geo)))
    else:
        emit("附 行底/面板底（只诊断）", "note", "旧产物没有行底/面板底字段，跳过")

failures = sum(1 for row in results if row.split("\t")[1] == "fail")
with open(out_path, "w", encoding="utf-8") as handle:
    handle.write("\n".join(results) + "\n")
sys.exit(1 if failures else 0)
PY
    rc=$?
    if [ "$rc" -ne 0 ] && [ ! -s "$WRAP_ASSERT" ]; then
      bad "折行结果判据没跑起来（python3 退出码 $rc，见上面的报错）"
    fi
    if [ -s "$WRAP_ASSERT" ]; then
      while IFS="$(printf '\t')" read -r wtag wstatus wdetail; do
        [ -n "$wtag" ] || continue
        case "$wstatus" in
          ok)   note "  ok $wtag：$wdetail" ;;
          fail) bad "折行结果 $wtag：$wdetail" ;;
          *)    note "  -- $wtag：$wdetail" ;;
        esac
      done <"$WRAP_ASSERT"
    fi
  fi
fi

# ---------------------------------------------------------------- 一·六、空栏占位

# 空栏不许留一片空白（主人打回的第二处）：空栏时诊断行必须带「空栏=暂无」。
# 判据只认读数 + 屏幕内位置；「占位字真的画出来了」由下面第三段的像素断面证明。
note
note "== 空栏占位：行数为 0 的栏必须带「空栏=暂无」 =="

COL_LOG=$(grep -a '\[diplo-col\]' "$CLIENT_LOG" 2>/dev/null | tail -5)
if [ -z "$COL_LOG" ]; then
  bad "日志里没有 [diplo-col] 栏位读数（空栏占位无从断言）"
else
  for col in inbox outbox alliance truce targets; do
    ONE=$(printf '%s\n' "$COL_LOG" | grep -a "栏=$col " | tail -1)
    if [ -z "$ONE" ]; then
      bad "栏=$col 没有读数（这一批 [diplo-col] 不完整）"
      continue
    fi
    ROWS=$(printf '%s' "$ONE" | sed -n 's/.*行数=\([0-9]*\).*/\1/p')
    if [ "${ROWS:-0}" = "0" ]; then
      MARK=$(printf '%s' "$ONE" | sed -n 's/.*空栏=\([^ ]*\).*/\1/p')
      Y=$(printf '%s' "$ONE" | sed -n 's/.* y=\([^ ]*\).*/\1/p')
      H=$(printf '%s' "$ONE" | sed -n 's/.*行高=\([^ ]*\).*/\1/p')
      SH=$(printf '%s' "$ONE" | sed -n 's/.*屏高=\([^ ]*\).*/\1/p')
      if [ "$MARK" = "暂无" ]; then
        note "  ok 栏=$col 空栏有占位（行数=0，空栏=暂无，y=$Y 行高=$H 屏高=$SH）"
        assert_visible "栏=$col 的占位行" "${Y:-}" "${H:-0}" "${SH:-0}"
      else
        bad "栏=$col 行数为 0 却没有「空栏=暂无」（拿到：${MARK:-空}）"
      fi
    else
      note "  ok 栏=$col 有内容（行数=$ROWS），不需要占位"
    fi
  done
  # 这个场景本来就没有来信：左栏必须是空的 —— 主人打回时看到整片空白的正是这一栏。
  if printf '%s\n' "$COL_LOG" | grep -aq '栏=inbox 行数=0 '; then
    note "  ok 左栏（inbox）在这个场景里确实是空的，占位得撑住画面"
  else
    bad "左栏（inbox）在这个场景里应当是空的（没有来信），实际行数不是 0 —— 造局或读数变了"
  fi
fi

# ---------------------------------------------------------------- 二、像素读数

note
note "== 外交面板矩形：面板开 / 关两帧差分 =="

if [ "${VB_SKIP_PIP:-0}" = "1" ]; then
  note "  【跳过】VB_SKIP_PIP=1，不装包"
else
  python3 -m pip install --quiet --disable-pip-version-check \
      'numpy==2.5.5' 'pillow==13.0.0' >>"$OUT" 2>&1 \
      || note "  【警告】pip 装包有失败，继续"
fi

for f in "$PANEL_PNG" "$CLOSED_PNG"; do
  [ -f "$f" ] || bad "缺截图 $f（场景脚本没拍到？）"
done
[ -f "$RECT_TSV" ] || bad "缺矩形读数 $RECT_TSV（场景脚本没量到 #diplomacy 的框？）"

PANEL_BOX=$(awk -F'\t' '$1=="panel"{print $2}' "$RECT_TSV" 2>/dev/null | tail -1)
if [ -z "$PANEL_BOX" ] || [ "$PANEL_BOX" = "missing" ]; then
  bad "矩形读数里没有面板框（拿到：${PANEL_BOX:-空}）"
else
  note "  面板矩形（物理像素 x,y,w,h）：$PANEL_BOX"
  python3 - "$PANEL_PNG" "$CLOSED_PNG" "$PANEL_BOX" >>"$OUT" 2>&1 <<'PY'
import sys

import numpy as np
from PIL import Image

# 与 item 188 同一档严格度（判据常量只在这里定一次，别在别处放宽）：
CHANGED_DIFF = 12        # 通道差超过这个数才算「这个像素被改过」
CHANGED_RATIO_MIN = 0.35  # 面板矩形里被改过的像素占比下限
MEAN_ABS_MIN = 8.0        # 面板矩形里平均通道差下限

panel_path, closed_path, box = sys.argv[1], sys.argv[2], sys.argv[3]
x, y, w, h = (int(v) for v in box.split(","))

opened = np.asarray(Image.open(panel_path).convert("RGB")).astype(int)
closed = np.asarray(Image.open(closed_path).convert("RGB")).astype(int)
if opened.shape != closed.shape:
    print("FAIL 两帧尺寸不一致：%s vs %s" % (opened.shape, closed.shape))
    sys.exit(1)
height, width = opened.shape[:2]
if x < 0 or y < 0 or w <= 0 or h <= 0 or x + w > width or y + h > height:
    print("FAIL 面板矩形 %d,%d,%d,%d 不在 %dx%d 的帧里" % (x, y, w, h, width, height))
    sys.exit(1)

a = opened[y:y + h, x:x + w]
b = closed[y:y + h, x:x + w]
delta = np.abs(a - b)
changed_ratio = float((delta.max(axis=2) > CHANGED_DIFF).mean())
mean_abs = float(delta.mean())
print("  读数：changed_ratio=%.3f mean_abs=%.2f（矩形 %d,%d,%d,%d，帧 %dx%d）"
      % (changed_ratio, mean_abs, x, y, w, h, width, height))

ok = True
if changed_ratio >= CHANGED_RATIO_MIN:
    print("  ok changed_ratio %.3f >= %.2f" % (changed_ratio, CHANGED_RATIO_MIN))
else:
    print("  FAIL changed_ratio %.3f < %.2f（面板没画出来 / 一片空白）"
          % (changed_ratio, CHANGED_RATIO_MIN))
    ok = False
if mean_abs >= MEAN_ABS_MIN:
    print("  ok mean_abs %.2f >= %.2f" % (mean_abs, MEAN_ABS_MIN))
else:
    print("  FAIL mean_abs %.2f < %.2f（矩形里几乎没有内容）" % (mean_abs, MEAN_ABS_MIN))
    ok = False
print("  工具结论=%s" % ("GREEN" if ok else "RED"))
sys.exit(0 if ok else 1)
PY
  rc=$?
  note "  像素判据退出码 $rc"
  [ "$rc" -ne 0 ] && code=1
fi

# ---------------------------------------------------------------- 三、占位字画没画出来

# 「空栏=暂无」只是读数，读数不等于画出来了（上一轮就是这么假绿的）。
# 这里把每个空栏占位行的盒（物理像素，面板自己乘好 guiScale）从面板帧里裁出来，
# 断言盒里**不是纯背景**：与盒内最常见颜色的通道差 > 40 的像素至少占 INK_MIN_PIXELS 个。
# 文字是浅色（#9fb0c4 一档）、面板底是近黑，40 的通道差把「世界透出来那点抖动」排除掉。
note
note "== 空栏占位像素：占位行的盒里必须有字 =="

INK_MIN_PIXELS=60
INK_CHANNEL_DIFF=40

BOXES=""
if [ -n "${COL_LOG:-}" ]; then
  while IFS= read -r one; do
    [ -n "$one" ] || continue
    # 必须锚在 `[diplo-col] 栏=` 上：这一行里还有一个「空栏=暂无」，贪婪匹配会认成栏=暂无。
    col=$(printf '%s' "$one" | sed -n 's/.*\[diplo-col\] 栏=\([^ ]*\).*/\1/p')
    rows=$(printf '%s' "$one" | sed -n 's/.*行数=\([0-9]*\).*/\1/p')
    mark=$(printf '%s' "$one" | sed -n 's/.*空栏=\([^ ]*\).*/\1/p')
    box=$(printf '%s' "$one" | sed -n 's/.*盒=\([^ ]*\).*/\1/p')
    [ "${rows:-0}" = "0" ] || continue
    [ "$mark" = "暂无" ] || continue
    case "$box" in
      ''|missing) bad "栏=$col 空栏占位没有可裁的盒（盒=${box:-空}），没法验它画出来了"; continue ;;
    esac
    BOXES="$BOXES$col,$box
"
  done <<EOF
$COL_LOG
EOF
fi

BOXES_TSV="${OUT_DIR}/item216-empty-boxes.tsv"
printf '%s' "$BOXES" >"$BOXES_TSV"

if [ -z "$BOXES" ]; then
  bad "没有可裁的空栏占位盒（空栏读数缺失，或盒没报）"
elif [ ! -f "$PANEL_PNG" ]; then
  bad "缺面板帧 $PANEL_PNG，占位像素判据没法跑"
else
  python3 - "$PANEL_PNG" "$BOXES_TSV" "$INK_MIN_PIXELS" "$INK_CHANNEL_DIFF" >>"$OUT" 2>&1 <<'PY'
import sys

import numpy as np
from PIL import Image

panel_path, boxes_path, min_ink, channel_diff = (
    sys.argv[1], sys.argv[2], int(sys.argv[3]), int(sys.argv[4]))
boxes = []
with open(boxes_path, encoding="utf-8") as handle:
    for line in handle.read().splitlines():
        if not line.strip():
            continue
        name, box = line.split(",", 1)
        boxes.append((name, [int(v) for v in box.split(",")]))

img = Image.open(panel_path).convert("RGB")
width, height = img.size
ok = True
for name, box in boxes:
    x, y, w, h = box
    if w <= 0 or h <= 0 or x < 0 or y < 0 or x + w > width or y + h > height:
        print("  FAIL 栏=%s 的盒 %d,%d,%d,%d 不在 %dx%d 的帧里" % (name, x, y, w, h, width, height))
        ok = False
        continue
    pixels = np.asarray(img.crop((x, y, x + w, y + h))).reshape(-1, 3).astype(int)
    colors, counts = np.unique(pixels, axis=0, return_counts=True)
    base = colors[int(np.argmax(counts))]
    ink = int((np.abs(pixels - base).max(axis=1) > channel_diff).sum())
    ratio = ink / float(len(pixels))
    print("  栏=%s 盒=%d,%d,%d,%d 底色=%s 墨点=%d/%d (%.1f%%)"
          % (name, x, y, w, h, base, ink, len(pixels), ratio * 100))
    if ink >= min_ink:
        print("  ok 栏=%s 占位行里画出了字（墨点 %d >= %d）" % (name, ink, min_ink))
    else:
        print("  FAIL 栏=%s 占位行的盒里几乎是纯底色（墨点 %d < %d，看着就是一片空白）"
              % (name, ink, min_ink))
        ok = False
print("  工具结论=%s" % ("GREEN" if ok else "RED"))
sys.exit(0 if ok else 1)
PY
  rc=$?
  note "  占位像素判据退出码 $rc"
  [ "$rc" -ne 0 ] && code=1
fi

# ---------------------------------------------------------------- 四、联盟栏真的够得着
#
# 打回的现象：第二条联盟行被面板底边横着切了一半 —— 数据在，但玩家「够不着」。
# 「.wb-diplo 是个滚动容器」不算证据：index 里写着 overflow-y:auto，也可能根本没溢出、
# 或溢出被别的容器吃掉、或滚了但里面那一行不动。所以这一段要的是一一真滚过的读数（路线 a）：
# 面板把 scrollTop 推到底 → 等 AUI 缓动停住 → 读回滚了多少、顶行文字换没换、
# 第二条联盟行的上缘挪了多少、下沿是不是终于进到面板里，最后滚回 0 恢复画面。
# 读不到这条读数 → 直接红：做不到就说做不到，不拿「滚动容器」四个字糊过去。
note
note "== 联盟栏够得着：内容溢出 + 真滚了 + 滚到真上限 + 顶行换了人 + 不再半截 =="

num_ok() { # <标签> <值>
  case "${2:-}" in
    ''|-) echo "$1 没有读数"; return 1 ;;
    *[!0-9.-]*) echo "$1 不是数字（拿到：$2）"; return 1 ;;
  esac
  return 0
}
gt() { awk -v a="$1" -v b="$2" 'BEGIN{exit !((a+0) > (b+0))}'; }
le() { awk -v a="$1" -v b="$2" 'BEGIN{exit !((a+0) <= (b+0) + 0.51)}'; }
near() { awk -v a="$1" -v b="$2" -v d="$3" 'BEGIN{x=(a+0)-(b+0); if(x<0)x=-x; exit !(x <= d+0.51)}'; }

SCROLL_LINE=$(grep -a '\[diplo-scroll\]' "$CLIENT_LOG" 2>/dev/null | tail -1)
if [ -z "$SCROLL_LINE" ]; then
  bad "日志里没有 [diplo-scroll] 读数：这次运行没证明联盟栏滚得动（不拿「是滚动容器」当证据）"
else
  note "  读数：${SCROLL_LINE#*\[diplo-scroll\]}"
  s_view=$(printf '%s' "$SCROLL_LINE" | sed -n 's/.* 视口高=\([^ ]*\).*/\1/p')
  s_content=$(printf '%s' "$SCROLL_LINE" | sed -n 's/.* 内容总高=\([^ ]*\).*/\1/p')
  s_over=$(printf '%s' "$SCROLL_LINE" | sed -n 's/.* 超出=\([^ ]*\).*/\1/p')
  s_can=$(printf '%s' "$SCROLL_LINE" | sed -n 's/.* 可滚=\([^ ]*\).*/\1/p')
  s_before=$(printf '%s' "$SCROLL_LINE" | sed -n 's/.* 滚动前=\([^ ]*\).*/\1/p')
  s_target=$(printf '%s' "$SCROLL_LINE" | sed -n 's/.* 滚动目标=\([^ ]*\).*/\1/p')
  s_after=$(printf '%s' "$SCROLL_LINE" | sed -n 's/.* 滚动后=\([^ ]*\).*/\1/p')
  s_limit=$(printf '%s' "$SCROLL_LINE" | sed -n 's/.* 限高=\([^ ]*\).*/\1/p')
  s_moved=$(printf '%s' "$SCROLL_LINE" | sed -n 's/.* 滚了=\([^ ]*\).*/\1/p')
  s_settled=$(printf '%s' "$SCROLL_LINE" | sed -n 's/.* 稳定=\([^ ]*\).*/\1/p')
  s_waited=$(printf '%s' "$SCROLL_LINE" | sed -n 's/.* 等了=\([^ ]*\).*/\1/p')
  s_rowyb=$(printf '%s' "$SCROLL_LINE" | sed -n 's/.* 联盟行y前=\([^ ]*\).*/\1/p')
  s_rowbotb=$(printf '%s' "$SCROLL_LINE" | sed -n 's/.* 联盟行底前=\([^ ]*\).*/\1/p')
  s_rowya=$(printf '%s' "$SCROLL_LINE" | sed -n 's/.* 联盟行y后=\([^ ]*\).*/\1/p')
  s_rowshift=$(printf '%s' "$SCROLL_LINE" | sed -n 's/.* 联盟行位移=\([^ ]*\).*/\1/p')
  s_rowbot=$(printf '%s' "$SCROLL_LINE" | sed -n 's/.* 联盟行底后=\([^ ]*\).*/\1/p')
  s_pantop=$(printf '%s' "$SCROLL_LINE" | sed -n 's/.* 面板顶=\([^ ]*\).*/\1/p')
  s_panbot=$(printf '%s' "$SCROLL_LINE" | sed -n 's/.* 面板底=\([^ ]*\).*/\1/p')
  s_topidb=$(printf '%s' "$SCROLL_LINE" | sed -n 's/.* 顶行前=\([^ ]*\).*/\1/p')
  s_topida=$(printf '%s' "$SCROLL_LINE" | sed -n 's/.* 顶行后=\([^ ]*\).*/\1/p')
  s_toptxb=$(printf '%s' "$SCROLL_LINE" | sed -n 's/.* 顶行文本前=\([^ ]*\).*/\1/p')
  s_toptxa=$(printf '%s' "$SCROLL_LINE" | sed -n 's/.* 顶行文本后=\([^ ]*\).*/\1/p')

  scroll_nums_ok=1
  for pair in "视口高:$s_view" "内容总高:$s_content" "超出:$s_over" "滚动前:$s_before" \
              "滚动目标:$s_target" "限高:$s_limit" "滚动后:$s_after" "滚了:$s_moved" \
              "联盟行y前:$s_rowyb" "联盟行底前:$s_rowbotb" "联盟行y后:$s_rowya" "联盟行位移:$s_rowshift" \
              "联盟行底后:$s_rowbot" "面板顶:$s_pantop" "面板底:$s_panbot"; do
    msg=$(num_ok "${pair%%:*}" "${pair#*:}") || { bad "$msg"; scroll_nums_ok=0; }
  done

  if [ "$scroll_nums_ok" -eq 1 ]; then
    # 一、内容真的溢出了（没溢出就不存在「够不着」，也滚不出东西）
    if gt "$s_content" "$s_view"; then
      note "  ok 内容总高 $s_content > 视口高 $s_view（超出 $s_over，确实溢出）"
    else
      bad "内容总高 $s_content 不大于视口高 $s_view：根本没溢出（或量错了盒子），滚也滚不出东西"
    fi
    # 二、AUI 自己说这个盒子能竖着滚
    if [ "$s_can" = "yes" ]; then
      note "  ok 可滚=yes（AUI 自己认这个盒子能竖滚）"
    else
      bad "可滚不等于 yes（拿到：${s_can:-空}）：溢出量不足或 overflow 没生效"
    fi
    # 三、真滚了：滚了 > 0，而且滚的量得是「几乎到底」的量，不是抖了两个像素
    #（只抖两像素也能让 scrollTop 变，但那证明不了后面那一截够得着）
    if gt "$s_moved" 0; then
      note "  ok 滚了 $s_moved（滚动前 $s_before → 滚动后 $s_after）"
    else
      bad "滚了 = ${s_moved:-空}（没真的滚：写着 overflow-y:auto 但滚不动）"
    fi
    if awk -v a="$s_moved" -v b="$s_limit" 'BEGIN{exit !((a+0) >= (b+0)*0.9)}'; then
      note "  ok 滚了 $s_moved，达到真上限 $s_limit 的九成以上（内容真的被整段带走）"
    else
      bad "只滚了 ${s_moved:-空}，真上限 ${s_limit:-空}，不足九成：证明不了后面那截够得着"
    fi
    # 三之二、滚到了真上限并停住。不能拿「滚动后 ≈ 滚动目标」判：滚动目标是下发那一刻
    # 按当时内容高度夹出来的，内容一涨一缩它就偏离真上限（云端实测停在 288.0、目标报 296.4）；
    # 真上限取 scrollHeight - 视口高，跟 ScrollModel 自己用的一致。
    if near "$s_after" "$s_limit" 1 && [ "$s_settled" = "yes" ]; then
      note "  ok 滚到真上限并停住（滚动后 $s_after == 限高 $s_limit，等了 ${s_waited:-?} tick）"
    else
      bad "没滚到真上限或没停住（滚动后 ${s_after:-空} vs 限高 ${s_limit:-空}，稳定=${s_settled:-空}，等了 ${s_waited:-?} tick）"
    fi
    if [ "${s_target:-}" != "${s_limit:-}" ] && [ -n "${s_target:-}" ]; then
      note "  （滚动目标 ${s_target} 与限高 ${s_limit} 不一致：目标按下发那刻的内容高度夹的，判断以限高为准）"
    fi
    # 四、槽里的那一行跟着走了同样的距离（scrollTop 数字变了不等于 DOM 里动了）
    if near "$s_rowshift" "-$s_moved" 2; then
      note "  ok 第二条联盟行位移 $s_rowshift 与滚动量对上（rowY $s_rowyb → $s_rowya）"
    else
      bad "联盟行位移 ${s_rowshift:-空} 跟滚动量 ${s_moved:-空} 对不上（滚动没带动内容）"
    fi
    # 五、顶行换人了：同一框子里开头的文字真的变了
    case "${s_toptxb:-}" in
      ''|-) bad "顶行文本前没有读数（比较不了滚动前后）" ;;
      *)
        if [ "${s_toptxa:-}" != "$s_toptxb" ]; then
          note "  ok 顶行文本变了：$s_toptxb → ${s_toptxa:-空}（框子里内容真的动了）"
        else
          bad "滚动前后顶行文本一样（$s_toptxb）：只滚了 scrollTop，内容没动"
        fi ;;
    esac
    # 六、回报：那条被切半的行滚完之后不再是「半截」
    # 先把现象复现出来（滚动前它的下沿越过面板下沿），再说滚完之后的状态：
    # 要么整行进框（下沿不超框）、要么整行滚出框上方（上沿已在框外）——都不许再横跨下沿。
    if gt "$s_rowbotb" "$s_panbot"; then
      note "  ok 滚动前第二条联盟行 $s_rowyb..$s_rowbotb 横跨面板下沿 $s_panbot（「被切一半」复现了）"
      if le "$s_rowya" "$s_panbot" && gt "$s_rowbot" "$s_panbot"; then
        bad "滚动后这一行 $s_rowya..$s_rowbot 仍横跨面板下沿 $s_panbot：滚了但还卡在边上（半截状态没解决）"
      else
        note "  ok 滚动后这一行 $s_rowya..$s_rowbot 不再横跨面板下沿 $s_panbot（整行进框或整行滚出，没有半截）"
      fi
    else
      bad "滚动前第二条联盟行下沿 ${s_rowbotb:-空} 没越过面板下沿 ${s_panbot:-空}：这次没复现「被切一半」，这条判据等于没验"
    fi
    if [ "$s_topida" = "$s_topidb" ]; then
      note "  ok 顶行元素前后都是 $s_topida（文字变了、行没换，可以接受）"
    else
      note "  ok 顶行元素从 $s_topidb 换成了 $s_topida"
    fi
  fi
fi

# ---------------------------------------------------------------- 汇总

# 只出一个口：verdict 只由门禁自己写一次，先追加进产物 $OUT，stdout 与 step summary
# 都从产物里读（item 224 的教训：产物里那行 verdict 要是判据工具自己 echo 的，外人就分不清谁说的）。
# 各段 python 判据只吐 工具结论=GREEN|RED，不许自己写 verdict。
verdict=RED
[ "$code" -eq 0 ] && verdict=GREEN
printf 'verdict=%s\n' "$verdict" >>"$OUT"

if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
  {
    echo "### Item 216 外交面板（附庸 / 宗主 / 目标立场 / 联盟行数）"
    echo '```'
    cat "$OUT"
    echo '```'
  } >>"$GITHUB_STEP_SUMMARY"
fi

cat "$OUT"
exit "$code"
