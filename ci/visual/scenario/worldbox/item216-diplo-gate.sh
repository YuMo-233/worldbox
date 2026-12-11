#!/usr/bin/env bash
# item 216 外交面板云端判据（薄壳）。
#
# 两条腿，缺一不可，全靠**读数**，不靠肉眼看图：
#
#   一、诊断行（客户端日志）——面板自己打的那行：
#         [diplo-panel] 附庸=名字1,名字2 宗主=- 目标行数=N 联盟行数=N
#                         附庸行y=A 附庸行高=B 宗主行y=C 宗主行高=D 屏高=H
#       断言：附庸栏含乙国、丙国；目标行数 == 5；联盟行数 >= 4。
#       这条证明「面板拿到了自己的附庸、目标行数对得上、联盟不再被 3 行卡死」。
#       再加上可见性断言：A > 0、A + B <= H（宗主行同理）—— 数据有 ≠ 玩家看得见，
#       854×480 下这两栏曾被面板底边裁在屏幕外，读数全绿、图上没有（2026-12-11 假绿）。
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

note "== 1/2 面板诊断行（读客户端日志，不读像素） =="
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
  fi
fi

# ---------------------------------------------------------------- 二、像素读数

note
note "== 2/2 外交面板矩形：面板开 / 关两帧差分 =="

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