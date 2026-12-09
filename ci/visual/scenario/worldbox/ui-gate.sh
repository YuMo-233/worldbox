#!/usr/bin/env bash
# 界面截图（13 张）的判据：**只读游戏状态与日志，不读像素**。像素观感归主人看。
#
#   01/02 设置页两档缩放：屏幕类名 + state 接口的 scale 字段 + 打出过 ui-start 命中框
#   01b 窄档展开高级设置：面板框在视口内 + 「世界大小」规则行框高没涨（没折行出孤括号）
#   02b 高级设置折叠展开：同一屏点开折叠区，十项输入的应用按钮都有命中框，面板仍在视口内
#   03  点「开始对局」：tap 走了注入桥（mode=hook）+ 阶段从「等待开局」变「选点中」
#   04  聊天面板：产品日志里「标点」「拍照」两个按钮都注入过
#   05  取景框：产品日志里「进拍照模式」
#   08  参谋工具记录：世界日志里有「参谋调用工具」，桩日志里这一轮回的是 query_world
#   09  计划卡：世界日志里有「参谋交了一份计划」，桩日志里这一轮回的是 submit_plan
#   10  外交面板：屏幕类名 DiplomacyScreen + 打出了目标行命中框 + 面板边框框整个在视口内
#       + 写信区「换事项」按钮按内容撑开且没被挤出面板
#   11  二次确认：屏幕类名没变 + 产品日志里「第一下只进入确认」+ 面板边框框仍在视口内
#       + 确认态发送按钮按内容撑开且没被挤出面板
#   12  开局后的状态条：服务端阶段 RUNNING + 拍图时没有界面挡着 + 状态条框在视口内且非空
#       + 天数是数字、阶段报「进行·剩 N 国」、速度报「N 倍」（都是 DOM 文本，不读像素）
#   13  结束后的下一局入口：服务端阶段 ENDED + 屏幕类 GameSetupScreen + 状态行报「对局结束」
#       +「下一局」（#ui-next，在高级折叠区里）边框框在视口内且按内容撑开
#
# 框读数（`NN 面板框 x y w h` / `<tag> 框 <选择器> x y w h`，GUI 坐标）由场景脚本用
# ci/visual/aui_dom.py borderbox 当场抓（DOM.getBoxModel 的 border 框），判据只解析文本：
# 判据脚本跑在客户端被杀之后，DOM 已经没了。border 框单位是 GUI 逻辑 px（diplomacy.html /
# setup.html 都是 mode=gui 文档，renderScale 恒 1），和「NN 视图」里的 width/height 同口径。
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
# 断言：名 实得 / 正则（DOM 文本类判据用，中文 chip 文案整句比对）
assert_re() {
  if printf '%s' "$2" | grep -qE "$3"; then
    PASS=$((PASS + 1))
    echo "PASS $1（$2）" | tee -a "$GATE_RESULT"
  else
    FAIL=$((FAIL + 1))
    echo "FAIL $1 实得=[$2] 期望匹配 [$3]" | tee -a "$GATE_RESULT"
  fi
}
# 取 DOM 文本读数：`  12 文本 #day 3` → `3`（读不到就是空串，判据照实 FAIL）
dom_text_line() { # <视图号> <选择器>
  grep -aE "^[[:space:]]*$1 文本 $2 " "$RESULT" 2>/dev/null | tail -1 | sed -E "s/^[[:space:]]*$1 文本 $2 //" | tr -d '\r'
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
#
# 场景写三类读数行（都由 aui_dom.py borderbox 当场抓）：
#   `NN 面板框 x y w h`        面板（判出不出视口、也算「子框在不在面板里」的父框）
#   `<tag> 框 <选择器> x y w h` 任意元素（tag = 视图号 + 后缀，一个视图抓好几个元素）
#   `<tag> 视图 {json}`         状态（width/height 就是视口宽高）
#
# 四种判法（mode）：
#   viewport <框tag> <视图tag>  框整个在视口内
#   within   <子tag>  <父tag>   子框整个落在父框里（父框读 `<父tag> 面板框`）
#   minw     <框tag>  <宽>      框宽 ≥ 门限（按钮按内容撑开，没退回固定小宽）
#   maxh     <框tag>  <高>      框高 ≤ 门限（一行字没折成两行）
box_verdict() { # <mode> <a> <b> -> 一行「OK …」或「FAIL …」
  python3 - "$RESULT" "$1" "$2" "${3:-}" <<'PY'
import json
import sys

path, mode, a, b = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]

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


def box_of(tag, word=None):
    """读 `<tag> 框 <选择器> x y w h` 或 `<tag> 面板框 x y w h`，返回四个数。

    不传 word 时先找面板行再找普通元素行（同一个 tag 只会是其中一种）；
    普通元素行的坐标前还有一截选择器，要跳过。
    """
    candidates = [word] if word else ["面板框", "框"]
    for candidate in candidates:
        line = last_line("%s %s " % (tag, candidate))
        if not line:
            continue
        if "没抓到" in line:
            print("FAIL %s" % line.strip())
            raise SystemExit
        rest = line.split("%s %s " % (tag, candidate), 1)[1].split()
        if candidate == "框":
            rest = rest[1:]      # 第一截是选择器（#diplomacy / #type-prev …）
        try:
            x, y, w, h = (float(part) for part in rest[:4])
        except ValueError as error:
            print("FAIL 读数解析不了：%s（行：%s）" % (error, line.strip()))
            raise SystemExit
        return x, y, w, h
    print("FAIL %s 没有框读数（场景里 aui_dom.py borderbox 没跑成？）" % tag)
    raise SystemExit


if mode == "viewport":
    state_line = last_line("%s 视图 " % b)
    if not state_line:
        print("FAIL 没有 %s 的视图读数" % b)
        raise SystemExit
    try:
        state = json.loads(state_line.split("%s 视图 " % b, 1)[1])["result"]
    except (ValueError, KeyError) as error:
        print("FAIL %s 视图读数解析不了：%s" % (b, error))
        raise SystemExit
    vw, vh = float(state["width"]), float(state["height"])
    x, y, w, h = box_of(a)
    bad = []
    if x < -0.5:
        bad.append("left=%.1f < 0" % x)
    if y < -0.5:
        bad.append("top=%.1f < 0" % y)
    if x + w > vw + 0.5:
        bad.append("right=%.1f > 视口宽 %.0f" % (x + w, vw))
    if y + h > vh + 0.5:
        bad.append("bottom=%.1f > 视口高 %.0f" % (y + h, vh))
    if bad:
        print("FAIL 出视口：" + "、".join(bad))
    else:
        print("OK 框 %.0f,%.0f 宽高 %.0f×%.0f 在视口 %.0f×%.0f 内（%s 面板）"
              % (x, y, w, h, vw, vh, a))
elif mode == "within":
    x, y, w, h = box_of(a)
    px, py, pw, ph = box_of(b, "面板框")
    bad = []
    if x < px - 0.5:
        bad.append("left=%.1f < 面板左缘 %.1f" % (x, px))
    if y < py - 0.5:
        bad.append("top=%.1f < 面板顶边 %.1f" % (y, py))
    if x + w > px + pw + 0.5:
        bad.append("right=%.1f > 面板右缘 %.1f" % (x + w, px + pw))
    if y + h > py + ph + 0.5:
        bad.append("bottom=%.1f > 面板底边 %.1f" % (y + h, py + ph))
    if bad:
        print("FAIL 被挤出面板：" + "、".join(bad))
    else:
        print("OK 框 %.0f,%.0f 宽高 %.0f×%.0f 落在面板 %.0f,%.0f × %.0f×%.0f 里（%s）"
              % (x, y, w, h, px, py, pw, ph, a))
elif mode == "minw":
    x, y, w, h = box_of(a)
    limit = float(b)
    if w + 0.5 < limit:
        print("FAIL 宽 %.1f < 门限 %.0f（是不是又写死窄了？）" % (w, limit))
    else:
        print("OK 宽 %.1f ≥ 门限 %.0f（%s 按内容撑开）" % (w, limit, a))
elif mode == "maxh":
    x, y, w, h = box_of(a)
    limit = float(b)
    if h > limit + 0.5:
        print("FAIL 高 %.1f > 门限 %.0f（文字折成了多行，框被撑高）" % (h, limit))
    else:
        print("OK 高 %.1f ≤ 门限 %.0f（%s 只有一行）" % (h, limit, a))
else:
    print("FAIL 未知判法 %s" % mode)
PY
}

assert_box() { # <名称> <mode> <a> <b>
  local name="$1" verdict
  verdict=$(box_verdict "$2" "$3" "${4:-}")
  case "$verdict" in
    OK*) PASS=$((PASS + 1))
         echo "PASS $name（${verdict#OK }）" | tee -a "$GATE_RESULT" ;;
    *)   FAIL=$((FAIL + 1))
         echo "FAIL $name（$verdict）" | tee -a "$GATE_RESULT" ;;
  esac
}

echo "== 图片：文件在 + 不是黑帧（观感归人眼，不判） ==" | tee -a "$GATE_RESULT"
for shot in 01-setup-scale2.png 01b-setup-advanced-scale2.png 02-setup-scale1.png 02b-setup-advanced.png \
            03-clicked-start.png 04-chat-buttons.png 05-viewfinder.png 08-tool-record.png \
            09-plan-card.png 10-diplomacy-panel.png 11-diplomacy-confirm.png \
            12-game-running.png 13-game-ended.png; do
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

echo "== 01b 窄视口下展开高级设置（item 177 的孤括号） ==" | tee -a "$GATE_RESULT"
assert_eq "01b 屏幕类" "$(view_line 01b | grep -oE 'GameSetupScreen' | head -1)" GameSetupScreen
assert_eq "01b 是自动档（云端 854×480 下为 2）" "$(view_scale 01b)" 2.0
assert_box "01b 整个设置面板在视口内（DOM.getBoxModel）" viewport 01bp 01b
# 「世界大小」那行在 50% 半宽列里以前差一个全角「）」放不下，括号被挤到第二行。
# 一行 13px、折行 26px，所以用框高判定，绕开「读像素看字形」那种脆判据。
assert_box "01b 世界大小那行没折行（框高 ≤ 20px）" maxh 01r 20

echo "== 03 点「开始对局」==" | tee -a "$GATE_RESULT"
assert_eq "03 的 tap 走了注入桥（mode=hook）" "$(grep -a '开始对局' "$RESULT" | tail -1 | grep -oE '"mode":"[a-z-]+"' | cut -d: -f2 | tr -d '"')" hook
assert_eq "03 点完进入选点" "$(grep -aE '^[[:space:]]*03 服务端阶段：' "$RESULT" | tail -1 | grep -oE '阶段：PLACING')" 阶段：PLACING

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
assert_box "10 面板完整在视口内（DOM.getBoxModel）" viewport 10 10
# 写信区最后那个「换事项」按钮以前写死 22px 宽，en 标签 "Next subject" 折成四行画到框外
# （Nex / t / subj / ect）。改成按内容撑开，并且不许把整行挤出面板右缘。
assert_box "10 换事项按钮按内容撑开（宽 ≥ 30px）" minw 10t 30
assert_box "10 换事项按钮没被挤出面板" within 10t 10
assert_eq "11 屏幕类（没被换掉）" "$(view_line 11 | grep -oE 'DiplomacyScreen' | head -1)" DiplomacyScreen
assert_has "11 点第一下进入了确认态" "$SESSION1" '第一下只进入确认'
assert_box "11 面板完整在视口内（DOM.getBoxModel）" viewport 11 11
# 确认态的发送按钮标签是整句「Click again to confirm …」：写死 44px 会截成「onfirm de」，
# 判据要它真的撑到装得下整句（≥ 60 说明不再走固定宽），且没被挤出面板。
assert_box "11 确认按钮按内容撑开（宽 ≥ 60px）" minw 11s 60
assert_box "11 确认按钮没被挤出面板" within 11s 11

echo "== 12 开局后的状态条 ==" | tee -a "$GATE_RESULT"
if [ "$(grep -a '12 第 [0-9]* 次落子后开跑' "$RESULT" | wc -l | tr -d ' ')" = "1" ]; then
  PASS=$((PASS + 1))
  echo "PASS 12 命令口落子一次就开跑（$(grep -a '12 第 [0-9]* 次落子后开跑' "$RESULT" | tail -1 | sed 's/^ *//')）" | tee -a "$GATE_RESULT"
else
  FAIL=$((FAIL + 1))
  echo "FAIL 12 命令口没把对局开起来（读数里没有「12 第 N 次落子后开跑」）" | tee -a "$GATE_RESULT"
fi
assert_has "12 服务端阶段到了 RUNNING" "$VB_RUN_LOG" '对局阶段 -> RUNNING'
assert_eq "12 服务端阶段读的是 RUNNING" "$(grep -aE '^[[:space:]]*12 服务端阶段：' "$RESULT" | tail -1 | grep -oE '阶段：RUNNING')" 阶段：RUNNING
# 状态条是 AUI 浮层，只在世界画面（没有界面挡着）才画：03 的设置页没关掉时拍到的是设置页，不是状态条
assert_eq "12 拍图时没有界面挡着（状态条才画得出来）" "$(view_line 12 | grep -cE 'GameSetupScreen|DiplomacyScreen|PauseScreen|ChatScreen')" 0
assert_box "12 顶部状态条在视口内（DOM.getBoxModel）" viewport 12 12
assert_box "12 状态条不是空条（宽 ≥ 200px）" minw 12 200
assert_re "12 状态条有天数文字（#day 是数字）" "$(dom_text_line 12 '#day')" '^[0-9]+$'
assert_re "12 状态条阶段报进行中（#phase = 进行·剩 N 国）" "$(dom_text_line 12p '#phase')" '^进行·剩 [0-9]+ 国$'
assert_re "12 状态条报倍速（#speed = N 倍）" "$(dom_text_line 12s '#speed')" '^[0-9]+ 倍$'

echo "== 13 结束后的下一局入口 ==" | tee -a "$GATE_RESULT"
assert_has "13 服务端阶段到了 ENDED" "$VB_RUN_LOG" '对局阶段 -> ENDED'
assert_eq "13 服务端阶段读的是 ENDED" "$(grep -aE '^[[:space:]]*13 服务端阶段：' "$RESULT" | tail -1 | grep -oE '阶段：ENDED')" 阶段：ENDED
assert_eq "13 屏幕类" "$(view_line 13 | grep -oE 'GameSetupScreen' | head -1)" GameSetupScreen
assert_re "13 设置页状态行报对局结束（#ui-status）" "$(dom_text_line 13u '#ui-status')" '对局结束'
assert_box "13「下一局」按钮框在视口内（DOM.getBoxModel）" viewport 13 13
assert_box "13「下一局」按钮按内容撑开（宽 ≥ 40px）" minw 13 40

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
