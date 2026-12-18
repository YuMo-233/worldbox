#!/usr/bin/env bash
# Item 386 上帝面板重排的判据汇总：**只读场景脚本落下的读数与日志**，不自己拍图、不改判据。
#
#   G534 扁下去：面板根矩形高度 / 文档视口高度 ≤ 20%（调研 §8.1 方案 B 的口径）
#   G535 标签页分区只改显隐、不重建 DOM：切分类后面板根矩形与切换前完全一致 +
#        分类确实切过去（rectDebug 分类=DISASTER）+ [god-cells] count=12 行池仍在
#   G536 能力格命中正常：点「放火」格后有 [god-select] 回执（changed=1）+ 面板选中读数 选中能力=…
#   G537 选中态描边在：面板 选中格=1（wb-god-cell-on 挂在点过的那格上，rectDebug 自报）
#   G538 次级层仍可达：点工具行「设置」后，图层三选一 3 条 + 名牌/HUD 开关 2 条 + 笔刷档位
#        命中框都出来（收进次级层不等于摸不到）
#   G539 两张全景证据图（默认主视图 / 次级层翻开）都在
#
# 编号从 G534 起（写这条时的最大号是 G533）。
set -uo pipefail
OUT="${VB_OUT_DIR:-build}"
SHOT_DIR="${VB_SHOT_DIR:-docs/debug_shots/god-tabs}"
GATE_RESULT="$OUT/god-tabs-gate-assertions.txt"
PASS=0
FAIL=0
SKIP=0
: >"$GATE_RESULT"

note() { echo "$*" | tee -a "$GATE_RESULT"; }
ok() { PASS=$((PASS + 1)); note "PASS $*"; }
bad() { FAIL=$((FAIL + 1)); note "FAIL $*"; }
skip() { SKIP=$((SKIP + 1)); note "SKIP $*"; }

# 读数文件（god-tabs-readings.txt）与矩形探针快照（god-tabs-rect.txt）
READINGS="$OUT/god-tabs-readings.txt"
RECT_SNAP="$OUT/god-tabs-rect.txt"
[ -f "$READINGS" ] && [ -s "$READINGS" ] || { echo "FAIL 读数文件不在或为空：$READINGS" | tee -a "$GATE_RESULT"; exit 2; }
[ -f "$RECT_SNAP" ] || touch "$RECT_SNAP"

field_of() { grep -a -m1 "^$1=" "$READINGS" | cut -d= -f2-; }

echo "== G534 扁下去：面板高度占比 ≤ 20% ==" | tee -a "$GATE_RESULT"
PANEL_H="$(field_of PANEL_H)"
VIEW_H="$(field_of VIEWPORT_H)"
RATIO="$(field_of HEIGHT_RATIO)"
if [ -n "${PANEL_H:-}" ] && [ "${PANEL_H}" != "NA" ] && [ -n "${VIEW_H:-}" ] && [ "${VIEW_H}" != "NA" ] \
   && [ -n "${RATIO:-}" ] && [ "${RATIO}" != "NA" ]; then
  if awk -v r="$RATIO" 'BEGIN { exit !(r <= 0.20) }'; then
    ok "G534 面板高度占比 $PANEL_H / $VIEW_H = $RATIO ≤ 0.20"
  else
    bad "G534 面板高度占比 $PANEL_H / $VIEW_H = $RATIO > 0.20（还得再扁）"
  fi
  if awk -v h="$PANEL_H" -v v="$VIEW_H" 'BEGIN { exit !(h > 0 && v > 0) }'; then
    ok "G534b 面板高 $PANEL_H 与视口高 $VIEW_H 都是正数（rectDebug 真排出来了）"
  else
    bad "G534b 面板高或视口高不是正数（$PANEL_H / $VIEW_H）"
  fi
else
  bad "G534 读不到面板高 / 视口高（PANEL_H=${PANEL_H:-空} VIEWPORT_H=${VIEW_H:-空} RATIO=${RATIO:-空}）"
fi

echo "== G535 标签页分区只改显隐、不重建 DOM ==" | tee -a "$GATE_RESULT"
GROUP="$(field_of ACTIVE_GROUP)"
PANEL_BASE="$(field_of PANEL_BASE | sed 's/^ //')"
PANEL_AFTER="$(field_of PANEL_AFTER | sed 's/^ //')"
if [ "${GROUP:-}" = "DISASTER" ]; then
  ok "G535a 切分类后 rectDebug 自报 分类=DISASTER"
else
  bad "G535a 切分类没生效（期望 DISASTER，实际 ${GROUP:-空}）"
fi
if [ -n "${PANEL_BASE:-}" ] && [ -n "${PANEL_AFTER:-}" ] && [ "$PANEL_BASE" = "$PANEL_AFTER" ]; then
  ok "G535b 切分类前后面板根矩形一致（$PANEL_BASE）：只换显隐，面板没挪、没重排"
else
  bad "G535b 切分类后面板根矩形变了（前=[${PANEL_BASE:-空}] 后=[${PANEL_AFTER:-空}]）"
fi
CELLS_LOG="$(field_of CELLS_LOG | sed 's/^ //')"
if [ -n "${CELLS_LOG:-}" ]; then
  ok "G535c 12 个能力格的行池还在（$CELLS_LOG），切换只挂 wb-hidden 不删节点"
else
  bad "G535c 没读到 [god-cells] count=12 icons=12（行池被重建了？）"
fi

echo "== G536 能力格命中正常 ==" | tee -a "$GATE_RESULT"
SEL="$(field_of SEL_LINE2 | sed 's/^ //')"
if printf '%s' "$SEL" | grep -q 'god-cell-disaster-fire' && printf '%s' "$SEL" | grep -q 'changed=1'; then
  ok "G536 点「放火」格有选中回执：$SEL"
else
  bad "G536 点格没出选中回执（读到：${SEL:-空}）"
fi

echo "== G537 选中态描边在 ==" | tee -a "$GATE_RESULT"
PANEL_SEL="$(field_of PANEL_SEL | sed 's/^ //')"
SEL_COUNT="$(printf '%s' "$PANEL_SEL" | sed -n 's/.* 选中格=\([0-9]*\).*/\1/p')"
SEL_KIND="$(printf '%s' "$PANEL_SEL" | sed -n 's/.* 选中能力=\([^ ]*\).*/\1/p')"
if [ "${SEL_COUNT:-}" = "1" ] && printf '%s' "$SEL_KIND" | grep -q 'disaster'; then
  ok "G537 选中格=1 且选中能力=$SEL_KIND（wb-god-cell-on 挂在点过的那格上）"
else
  bad "G537 选中态读数不对（选中格=${SEL_COUNT:-空} 选中能力=${SEL_KIND:-空}，面板读数：${PANEL_SEL:-空}）"
fi

echo "== G538 次级层仍可达 ==" | tee -a "$GATE_RESULT"
SET_LAYER_N="$(field_of SET_LAYER_N)"
SET_TOGGLE_N="$(field_of SET_TOGGLE_N)"
BRUSH_N="$(field_of BRUSH_N)"
if [ "${SET_LAYER_N:-}" = "3" ]; then
  ok "G538a 次级层翻开后图层三选一 3 条命中框都在"
else
  bad "G538a 图层按钮命中框只有 ${SET_LAYER_N:-空} 条（期望 3）"
fi
if [ "${SET_TOGGLE_N:-}" = "2" ]; then
  ok "G538b 名牌 / HUD 两个开关的命中框都在"
else
  bad "G538b 开关按钮命中框只有 ${SET_TOGGLE_N:-空} 条（期望 2）"
fi
if [ -n "${BRUSH_N:-}" ] && [ "${BRUSH_N}" -ge 6 ] 2>/dev/null; then
  ok "G538c 笔刷档位命中框 $BRUSH_N 条（≥6，档位行真的收进次级层还能摸到）"
else
  bad "G538c 笔刷档位命中框只有 ${BRUSH_N:-空} 条（期望 ≥6）"
fi

echo "== G539 两张全景证据图在 ==" | tee -a "$GATE_RESULT"
for f in god-tabs-before.png god-tabs-after.png; do
  if [ -s "$SHOT_DIR/$f" ]; then
    ok "G539 证据图在：$SHOT_DIR/$f"
  else
    bad "G539 证据图不在或为空：$SHOT_DIR/$f"
  fi
done

note ""
note "== 汇总：PASS=$PASS FAIL=$FAIL SKIP=$SKIP =="
if [ "$FAIL" -gt 0 ]; then
  note "== 判据没全过，退出码 1 =="
  exit 1
fi
note "== 判据全过，退出码 0 =="
exit 0
