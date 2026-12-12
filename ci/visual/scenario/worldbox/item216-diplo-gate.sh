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
#         [diplo-hint] 名= 渲染宽= 允许宽= 提示右缘= 面板右缘= 越界=yes|no 行右缘= 行越界=yes|no 行数= 该折行数= 最宽行= 截断=yes|no 文本=
#         [diplo-alliance] 行= 渲染宽= 允许宽= 行数= 该折行数= 最宽行= 截断=yes|no 文本=
#       断言：提示行 越界=no（右缘 <= 面板右缘）、行越界=no（折行后每一行的右端都不越过面板右缘）、
#             截断=no；联盟行 截断=no。
#       截断的定义：一行装不下（渲染宽 > 允许宽）而 AUI 只渲染了 1 行（行数<=1）——
#       行数是问 AUI 自己（Text.wrap）拿的真实渲染行数，不是自己按宽度估的，
#       所以 white-space:nowrap 的省略号截断能被抓出来（改前红、改后绿）。
#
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
note() { echo "$*" | tee -a "$OUT"; }
bad() { echo "【红】$*" | tee -a "$OUT"; code=1; }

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
sys.exit(0 if ok else 1)
PY
  rc=$?
  note "  占位像素判据退出码 $rc"
  [ "$rc" -ne 0 ] && code=1
fi

# ---------------------------------------------------------------- 汇总

verdict=RED
[ "$code" -eq 0 ] && verdict=GREEN
{
  echo "### Item 216 外交面板（附庸 / 宗主 / 目标立场 / 联盟行数）"
  echo '```'
  cat "$OUT"
  echo '```'
  echo "verdict=${verdict}"
} >>"${GITHUB_STEP_SUMMARY:-/dev/null}"

echo
cat "$OUT"
echo "verdict=${verdict}"
exit "$code"
