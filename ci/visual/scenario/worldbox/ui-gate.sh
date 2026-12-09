#!/usr/bin/env bash
# 界面截图（10 张）的判据：**只读游戏状态与日志，不读像素**。像素观感归主人看。
#
#   01/02 设置页两档缩放：屏幕类名 + state 接口的 scale 字段 + 打出过 ui-start 命中框
#   02b 高级设置折叠展开：同一屏点开折叠区，十项输入的应用按钮都有命中框，面板仍在视口内
#   03  点「开始对局」：tap 走了注入桥（mode=hook）+ 阶段从「等待开局」变「选点中」
#   04  聊天面板：产品日志里「标点」「拍照」两个按钮都注入过
#   05  取景框：产品日志里「进拍照模式」
#   08  参谋工具记录：世界日志里有「参谋调用工具」，桩日志里这一轮回的是 query_world
#   09  计划卡：世界日志里有「参谋交了一份计划」，桩日志里这一轮回的是 submit_plan
#   10  外交面板：屏幕类名 DiplomacyScreen + 打出了目标行命中框 + 面板边框框整个在视口内
#   11  二次确认：屏幕类名没变 + 产品日志里「第一下只进入确认」+ 面板边框框仍在视口内
#
# 面板框读数（`NN 面板框 x y w h`，GUI 坐标）由场景脚本用 ci/visual/aui_dom.py borderbox
# 当场抓（DOM.getBoxModel），判据只解析文本：判据脚本跑在客户端被杀之后，DOM 已经没了。
#
# 图片本身只判「有效帧」（png_stats 的唯一色 / 非黑比例），**观感不判**。
# 门禁号从 G347 起（G346 是写这条时的最大号）。
set -uo pipefail
OUT="${VB_OUT_DIR:-build}"
VB_SHOT_DIR="${VB_SHOT_DIR:-docs/debug_shots/ui-cloud}"
RESULT="$OUT/ui-shots-readings.txt"
SESSION1="$OUT/ui-shots-session1.log"
GATE_RESULT="$OUT/ui-gate-assertions.txt"
PASS=0
FAIL=0
SKIP=0
: >"$GATE_RESULT"

log_text() {
  if iconv -f UTF-8 -t UTF-8 "$VB_RUN_LOG" >/dev/null 2>&1; then cat "$VB_RUN_LOG"
  else iconv -f GBK -t UTF-8 "$VB_RUN_LOG" 2>/dev/null || cat "$VB_RUN_LOG"; fi
}
log_text1() {
  if iconv -f UTF-8 -t UTF-8 "$SESSION1" >/dev/null 2>&1; then cat "$SESSION1"
  else iconv -f GBK -t UTF-8 "$SESSION1" 2>/dev/null || cat "$SESSION1"; fi
}
# 断言：名 / 实得 / 期望
assert_eq() {
  if [ "$2" = "$3" ]; then
    PASS=$((PASS + 1))
    echo "PASS $1（$2）" | tee -a "$GATE_RESULT"
  else
    FAIL=$((FAIL + 1))
    echo "FAIL $1 实得=[$2] 期望=[$3]" | tee -a "$GATE_RESULT"
  fi
}
assert_has() { # 名 文件 模式
  if [ -f "$2" ] && grep -aq "$3" "$2"; then
    PASS=$((PASS + 1))
    echo "PASS $1" | tee -a "$GATE_RESULT"
  else
    FAIL=$((FAIL + 1))
    echo "FAIL $1（$2 里没有 [$3]）" | tee -a "$GATE_RESULT"
  fi
}
assert_valid_frame() { # 图名
  local f name unique nonblack
  f="$VB_SHOT_DIR/$1"
  name=$(basename "$1")
  if [ -f "$f" ]; then
    PASS=$((PASS + 1))
    echo "PASS 图文件在（$name，$(wc -c <"$f") 字节）" | tee -a "$GATE_RESULT"
  else
    FAIL=$((FAIL + 1))
    echo "FAIL 图文件缺（$name）" | tee -a "$GATE_RESULT"
    return
  fi
  # png-stats.txt 的行是「<完整路径>  <文件名>  854x480  unique=…」：文件名前面是斜杠不是空格，
  # 用 " $name " 永远匹配不到（第一次跑九张全被误判黑帧）。
  unique=$(grep -a "$name" "$OUT/png-stats.txt" 2>/dev/null | grep -aoE 'unique=[0-9]+' | head -1 | cut -d= -f2)
  nonblack=$(grep -a "$name" "$OUT/png-stats.txt" 2>/dev/null | grep -aoE 'nonblack=[0-9.]+' | head -1 | cut -d= -f2)
  if awk -v u="${unique:-0}" 'BEGIN { exit !(u + 0 >= 800) }'; then
    PASS=$((PASS + 1))
    echo "PASS 不是黑帧（unique=$unique nonblack=$nonblack）" | tee -a "$GATE_RESULT"
  else
    FAIL=$((FAIL + 1))
    echo "FAIL 像黑帧（unique=$unique nonblack=$nonblack）" | tee -a "$GATE_RESULT"
  fi
}
# 读数行前面有两个空格（note 打的是「  01 视图 …」），^01 匹配不到
view_line() { grep -aE "^[[:space:]]*$1 视图 " "$RESULT" 2>/dev/null | tail -1; }
view_scale() { view_line "$1" | grep -oE '"scale":[0-9.]+' | head -1 | cut -d: -f2; }

# 面板框是否完整落在视口里（item 177）。读数不是像素猜出来的，是场景脚本在客户端还活着时
# 走 ApricityUI 外部调试协议读的 DOM.getBoxModel（border 框）；单位是 GUI 逻辑 px，视口宽高
# 取同一次「NN 视图」里的 width/height。判定照工单：left≥0、right≤宽、top≥0、bottom≤高。
assert_box_inside() { # <名称> <视图号> <选择器>
  local name="$1" view="$2" selector="$3" verdict
  verdict=$(python3 - "$RESULT" "$view" "$selector" <<'PY'
import json
import sys

path, view, selector = sys.argv[1], sys.argv[2], sys.argv[3]
try:
    lines = open(path, encoding="utf-8", errors="replace").read().splitlines()
except OSError as error:
    print("FAIL 没有读数文件：%s" % error)
    raise SystemExit

def last_line(marker):
    hit = ""
    for line in lines:
        if marker in line:
            hit = line
    return hit

state_line = last_line("%s 视图 " % view)
box_line = last_line("%s 面板框 " % view)
if not state_line:
    print("FAIL 没有 %s 的视图读数" % view)
    raise SystemExit
if not box_line:
    print("FAIL %s 没有面板框读数（场景里 aui_dom.py borderbox 没跑成？）" % view)
    raise SystemExit
if "没抓到" in box_line:
    print("FAIL %s" % box_line.strip())
    raise SystemExit
try:
    state = json.loads(state_line.split("%s 视图 " % view, 1)[1])["result"]
    x, y, w, h = (float(part) for part in box_line.split("面板框 ", 1)[1].split()[:4])
except (ValueError, KeyError) as error:
    print("FAIL 读数解析不了：%s" % error)
    raise SystemExit

vw, vh = float(state["width"]), float(state["height"])
right, bottom = x + w, y + h
bad = []
if x < -0.5:
    bad.append("left=%.1f < 0" % x)
if y < -0.5:
    bad.append("top=%.1f < 0" % y)
if right > vw + 0.5:
    bad.append("right=%.1f > 视口宽 %.0f" % (right, vw))
if bottom > vh + 0.5:
    bad.append("bottom=%.1f > 视口高 %.0f" % (bottom, vh))
if bad:
    print("FAIL 出视口：" + "、".join(bad))
else:
    print("OK 框 %.0f,%.0f 宽高 %.0f×%.0f 在视口 %.0f×%.0f 内（%s）"
          % (x, y, w, h, vw, vh, selector))
PY
)
  case "$verdict" in
    OK*) PASS=$((PASS + 1))
         echo "PASS $name（${verdict#OK }）" | tee -a "$GATE_RESULT" ;;
    *)   FAIL=$((FAIL + 1))
         echo "FAIL $name（$verdict）" | tee -a "$GATE_RESULT" ;;
  esac
}

echo "== 图片：文件在 + 不是黑帧（观感归人眼，不判） ==" | tee -a "$GATE_RESULT"
for shot in 01-setup-scale2.png 02-setup-scale1.png 02b-setup-advanced.png 03-clicked-start.png \
            04-chat-buttons.png 05-viewfinder.png 08-tool-record.png 09-plan-card.png \
            10-diplomacy-panel.png 11-diplomacy-confirm.png; do
  assert_valid_frame "$shot"
done

echo "== 01 / 02 设置页两个缩放档 ==" | tee -a "$GATE_RESULT"
assert_eq "01 屏幕类" "$(view_line 01 | grep -oE 'GameSetupScreen' | head -1)" GameSetupScreen
assert_eq "01 是自动档（云端 854×480 下为 2）" "$(view_scale 01)" 2.0
assert_has "01 打出过 ui-start 命中框（tap 坐标从这行取）" "$SESSION1" 'setup-hitbox ui-start'
assert_eq "02 屏幕类" "$(view_line 02 | grep -oE 'GameSetupScreen' | head -1)" GameSetupScreen
assert_eq "02 是缩放 1 档" "$(view_scale 02)" 1.0
assert_has "02 也打出过 ui-start 命中框" "$VB_RUN_LOG" 'setup-hitbox ui-start'
assert_has "01 整个设置面板在视口内（不出屏）" "$SESSION1" 'setup-layout panel .*inside=true'
assert_has "01 六张预设卡在视口内（不出屏）" "$SESSION1" 'setup-layout cards .*inside=true'
assert_has "02 整个设置面板在视口内（不出屏）" "$VB_RUN_LOG" 'setup-layout panel .*inside=true'
assert_has "02 六张预设卡在视口内（不出屏）" "$VB_RUN_LOG" 'setup-layout cards .*inside=true'

echo "== 02b 高级设置展开 ==" | tee -a "$GATE_RESULT"
assert_eq "02b 屏幕类" "$(view_line 02b | grep -oE 'GameSetupScreen' | head -1)" GameSetupScreen
assert_eq "02b 也是缩放 1 档" "$(view_scale 02b)" 1.0
assert_has "02b 打出过折叠按钮命中框" "$VB_RUN_LOG" 'setup-hitbox ui-advanced-toggle'
assert_has "02b 展开后十个「改」按钮仍在命中框里（抽查世界大小）" "$VB_RUN_LOG" 'setup-hitbox apply-worldSize'
assert_has "02b 展开后整个面板仍在视口内（不出屏）" "$VB_RUN_LOG" 'setup-layout panel .*inside=true'

echo "== 03 点「开始对局」==" | tee -a "$GATE_RESULT"
assert_eq "03 的 tap 走了注入桥（mode=hook）" "$(grep -a '开始对局' "$RESULT" | tail -1 | grep -oE '"mode":"[a-z-]+"' | cut -d: -f2 | tr -d '"')" hook
assert_eq "03 点完进入选点" "$(grep -a '服务端阶段：' "$RESULT" | tail -1 | grep -oE '阶段：PLACING')" 阶段：PLACING

echo "== 04 聊天面板 ==" | tee -a "$GATE_RESULT"
assert_has "04 两个按钮注入过" "$SESSION1" '聊天面板已注入「标点」「拍照」按钮'
assert_has "04 标点按钮有矩形" "$SESSION1" 'chat-button wb-pin-button'
assert_has "04 拍照按钮有矩形" "$SESSION1" 'chat-button wb-photo-button'

echo "== 05 取景框 ==" | tee -a "$GATE_RESULT"
assert_has "05 进了拍照模式" "$VB_RUN_LOG" '进拍照模式'

echo "== 08 参谋工具记录 ==" | tee -a "$GATE_RESULT"
assert_has "08 世界里有工具调用记录" "$SESSION1" '参谋调用工具'
assert_eq "08 桩这一轮回的是 query_world" "$(grep -a 'reply=query_world' "$OUT/stub-requests.log" 2>/dev/null | wc -l | tr -d ' ')" 1

echo "== 09 计划卡 ==" | tee -a "$GATE_RESULT"
assert_has "09 世界里有计划卡" "$SESSION1" '参谋交了一份计划'
assert_eq "09 桩这一轮回的是 submit_plan" "$(grep -a 'reply=submit_plan' "$OUT/stub-requests.log" 2>/dev/null | wc -l | tr -d ' ')" 1

echo "== 10 / 11 外交面板 ==" | tee -a "$GATE_RESULT"
assert_eq "10 屏幕类" "$(view_line 10 | grep -oE 'DiplomacyScreen' | head -1)" DiplomacyScreen
assert_has "10 打出了目标行命中框" "$SESSION1" 'diplo-hitbox target-line-'
assert_box_inside "10 面板完整在视口内（DOM.getBoxModel）" 10 '#diplomacy'
assert_eq "11 屏幕类（没被换掉）" "$(view_line 11 | grep -oE 'DiplomacyScreen' | head -1)" DiplomacyScreen
assert_has "11 点第一下进入了确认态" "$SESSION1" '第一下只进入确认'
assert_box_inside "11 面板完整在视口内（DOM.getBoxModel）" 11 '#diplomacy'

echo "== 桩模型回放（G268 的输入统计） ==" | tee -a "$GATE_RESULT"
if [ -f "$OUT/stub-requests.log" ]; then
  grep -a '^.*messages stream=' "$OUT/stub-requests.log" | sed 's/^/  /' | tee -a "$GATE_RESULT"
else
  SKIP=$((SKIP + 1))
  echo "SKIP 桩请求日志（没跑起来时留这一行）" | tee -a "$GATE_RESULT"
fi

{
  echo '```'
  cat "$GATE_RESULT"
  echo '```'
} | tee "$OUT/ui-gate-summary.md"
[ -f "$OUT/ui-gate-summary.md" ] && cat "$OUT/ui-gate-summary.md" >>"$GITHUB_STEP_SUMMARY"
echo "结论：PASS $PASS 条、FAIL $FAIL 条、SKIP $SKIP 条（实得/期望都在断言行里）"
if [ "$FAIL" -gt 0 ]; then exit 1; fi
exit 0
