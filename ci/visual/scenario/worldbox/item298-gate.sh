#!/usr/bin/env bash
# Item 298 判据：只读 item298-ui.sh 落的读数，不读像素、不碰产品代码。
#
# 判什么：
#   1. HUD 控制条 9 个格子都有非零包围盒（能点得到）；
#   2. 速度推到 8× 之后 HUD 时长行的速度读数=8，且「总天数」跟着速度等比变（折算公式没写反）；
#      点按钮的命中判定云端送不到（/api/input/tap 没有界面时不发 MouseButton.Pre，同 item262），那两条只 SKIP；
#   3. +1 年让天数往前跳 360（与设置页「1 年 = 360 天」同一把尺）；
#   4. 设置页两张新卡有框、有字：#detail-duration 写了年数/天数/分钟，#duration-now 写了「剩 … 天」，
#      #detail-aiWar 明说还没接上。
#
# 退出码：0 全过；1 有 FAIL。
set -uo pipefail
RESULT="${VB_OUT_DIR:-build}/item298-readings.txt"
FAILS=0
pass() { echo "PASS $*"; }
fail() { echo "FAIL $*"; FAILS=$((FAILS + 1)); }

if [ ! -s "$RESULT" ]; then
  echo "FAIL 读数文件不在：$RESULT"
  echo "verdict=FAIL（没有读数，什么都没判）"
  exit 1
fi

# ---- 1. 控制条 9 个格子都拍到非零框 ----
missing=$(grep -c 'ctl #.*缺失' "$RESULT" || true)
boxes=$(grep -c '^  ctl #.* = [0-9.-]* [0-9.-]* [0-9.-]* [0-9.-]*$' "$RESULT" || true)
if [ "$boxes" -ge 9 ] && [ "$missing" -eq 0 ]; then
  pass "控制条 9 格都有包围盒（实际 ${boxes} 条）"
else
  fail "控制条缺框：命中读数 ${boxes} 条、缺失 ${missing} 条（要求 9 条且无缺失）"
fi
# 宽或高只要有一个不是正数，这一格就点不着（旧判据只拒「宽高同时为 0」，10×20 里的 0 高会漏）。
bad=$(grep -E '^  ctl #.* = [-0-9.]+ [-0-9.]+ [-0-9.]+ [-0-9.]+$' "$RESULT" \
  | sed -n 's/^  ctl #[^ ]* = *[-0-9.]* *[-0-9.]* *\([-0-9.]*\) *\([-0-9.]*\)$/\1 \2/p' \
  | awk '$1 <= 0 || $2 <= 0 { n++ } END { print n + 0 }')
if [ "$bad" -eq 0 ]; then pass "没有零宽或零高的格子（都能点到）"; else fail "有 ${bad} 个格子宽或高不是正数"; fi

# 旧版格子只有 21×12：脚本算坐标点得中，真人拿鼠标瞄 12px 高的条很难。够不够人点，这里量。
# 只量能点的 7 格（chip 那枚不在场景清单里）：#ctl 是容器、#ctl-dur / #ctl-hint 是只读文字，允许小。
sizes=$(grep -E '^  ctl #ctl-(speed-[01248]|year) = ' "$RESULT" \
  | sed -n 's/^  ctl #[^ ]* = *[-0-9.]* *[-0-9.]* *\([-0-9.]*\) *\([-0-9.]*\)$/\1 \2/p' \
  | awk 'NR == 1 { mw = $1; mh = $2 } { if ($1 < mw) mw = $1; if ($2 < mh) mh = $2 } END { print mw, mh }')
minw=${sizes%% *}
minh=${sizes##* }
if [ -z "$minw" ] || [ -z "$minh" ]; then
  fail "量不出格子尺寸（读数行格式变了？）：${sizes:-空}"
elif awk -v w="$minw" -v h="$minh" 'BEGIN { exit !(w >= 28 && h >= 20) }'; then
  pass "格子最小 ${minw}×${minh}（≥28×20，真人鼠标瞄得住）"
else
  fail "格子最小 ${minw}×${minh}，小于 28×20（手点会点歪）"
fi

# ---- 2. 8× 生效 + 折算公式等比 ----
python3 - "$RESULT" <<'PY'
import re, sys
text = open(sys.argv[1], encoding="utf-8", errors="replace").read().splitlines()
# 产品探针的真实样子：  [worldbox] 时长 剩=<读数文本> 当前天=N 总天=M 速度=S
PAT = re.compile(r"\[worldbox\] 时长 剩=.* 当前天=(\d+) 总天=(\d+) 速度=(\d+)")
rows = [[int(m.group(1)), int(m.group(2)), int(m.group(3))] for m in (PAT.search(l) for l in text) if m]
fails = 0
def say(ok, msg):
    print(("PASS " if ok else "FAIL ") + msg)
    return 0 if ok else 1
eight = [r for r in rows if r[2] == 8]
other = [r for r in rows if r[2] != 8]
if not eight:
    fails += say(False, "日志里没有 8× 的时长探针行（共 %d 条：%s）" % (len(rows), rows))
else:
    d8, t8, s8 = eight[-1]
    fails += say(s8 == 8, "速度推到 8× 后时长行读数=8（实际 %d）" % s8)
    if not other:
        fails += say(False, "只有 8× 的读数（%s），找不到另一档来比总天数" % rows)
    else:
        d0, t0, s0 = other[-1]
        expected = t0 * s8 / s0
        fails += say(abs(t8 - expected) <= max(2, expected * 0.03),
                     "总天数随速度等比变：%d×→%d 天，%d×→%d 天（应约 %d）" % (s0, t0, s8, t8, round(expected)))
# 点 8× 那一下：注入点击经注入钩子送到 HUD 的命中判定（tap 返回 mode=hook），
# 并且产品日志里出现「控制条 速度点击 目标=8」。两条都在才算这一下是真点中的。
tap8 = [l for l in text if "tap #ctl-speed-8@" in l]
if not tap8:
    fails += say(False, "场景里没有点 8× 那一下的读数行")
elif chr(34) + "mode" + chr(34) + ":" + chr(34) + "hook" not in tap8[-1]:
    fails += say(False, "点 8× 没被 HUD 的注入钩子吃掉（tap 返回：" + tap8[-1].strip() + "）")
else:
    fails += say(True, "点 8× 走注入钩子被 HUD 吃掉：" + tap8[-1].strip())
click_line = [l for l in text if "控制条 速度点击 目标=8" in l]
if click_line:
    fails += say(True, "点 8× 那一下产品收到了：" + click_line[-1].strip())
else:
    fails += say(False, "点 8× 没有产品日志「控制条 速度点击 目标=8」（命中判定的落点没走通）")
sys.exit(1 if fails else 0)
PY
[ $? -eq 0 ] || FAILS=$((FAILS + 1))

# ---- 3. +1 年跳 360 天 ----
jump=$(python3 - "$RESULT" <<'PY'
import re, sys
lines = open(sys.argv[1], encoding="utf-8", errors="replace").read().splitlines()
before = after = None
for line in lines:
    m = re.search(r"快进前 天=(\d+)", line)
    if m: before = int(m.group(1))
    m = re.search(r"快进后 天=(\d+)", line)
    if m: after = int(m.group(1))
tap = [l for l in lines if "控制条 快进一年" in l]
if before is None or after is None:
    print("no-reading")
else:
    print("%d %s %d" % (after - before, "hit" if tap else "miss", before))
PY
)
case "$jump" in
  # 空串也走这一支：取值那一步自己挂了（比如机器上没有 python3）时，别在下一行解 $1 崩掉。
  "" | no-reading) fail "+1 年：日志里没有快进前后的天数读数" ;;
  *) set -- $jump
     delta="$1"; hit="$2"
     # time jump 那 360 天按当前速度排队推完（场景等 40 秒，等完立刻点暂停把读数钉死）。
     # 差值 = 360 + 排队那 40 秒里 8× 自然走的天数：20 TPS 下最多 160 天，留 40 天余量 → 上限 560。
     # 下限 350 是「跳年确实发生了」，跟 TPS 无关。
     if [ "$delta" -eq 360 ]; then pass "+1 年跳了 360 天（有一年 = 360 天口径）";
     elif [ "$delta" -ge 350 ] && [ "$delta" -le 560 ]; then pass "+1 年跳了 ${delta} 天（360 天 + 排队推完这段自然走的零头 ≤ 160）";
     else fail "+1 年只跳了 ${delta} 天（应 360 天）"; fi
     year_tap=$(grep -aF 'tap #ctl-year@' "$RESULT" | tail -1)
     if [ "$hit" = hit ]; then
       pass "点 +1 年那一下产品打了「控制条 快进一年」"
     else
       fail "点 +1 年没有产品日志「控制条 快进一年」（命中判定的落点没走通）"
     fi
     if echo "$year_tap" | grep -q '"mode":"hook"'; then
       pass "点 +1 年走注入钩子被 HUD 吃掉：$year_tap"
     else
       fail "点 +1 年没被 HUD 吃掉（tap 返回：${year_tap:-空}）"
     fi ;;
esac

# ---- 4. 设置页两张新卡 ----
card_line() { grep -E "^  $1 框 #$2 " "$RESULT" | tail -1; }
for pair in "01d card-duration" "01a card-aiWar"; do
  tag=${pair%% *}; card=${pair##* }
  line=$(grep -E "^  $tag 框 #$card " "$RESULT" | tail -1)
  if [ -z "$line" ]; then fail "设置页 $card 没有框读数（DOM 没抓到）"; continue; fi
  nums=$(echo "$line" | sed -n 's/.*#\S* \([-0-9.]*\) \([-0-9.]*\) \([-0-9.]*\) \([-0-9.]*\)$/\1 \2 \3 \4/p')
  if [ -z "$nums" ]; then fail "设置页 $card 框读数没解析出来：$line"; continue; fi
  set -- $nums
  if python3 -c "import sys; sys.exit(0 if float('$3')>0 and float('$4')>0 else 1)"; then
    pass "设置页 $card 有非零框（w=$3 h=$4）"
  else
    fail "设置页 $card 框是零尺寸（w=$3 h=$4）"
  fi
done

txt() { grep -E "^  $1 文本 #$2 " "$RESULT" | tail -1 | sed "s/^  $1 文本 #$2 //"; }
dur_detail=$(txt 01v detail-duration)
dur_now=$(txt 01n duration-now)
dur_log=$(grep -aF '[worldbox] 时长卡' "$RESULT" | tail -1)

if echo "$dur_detail" | grep -q "年" && echo "$dur_detail" | grep -q "天"; then
  pass "时长卡总时长写了年数和天数：$dur_detail"
else
  fail "时长卡总时长读不到年/天（拿到：${dur_detail:-空}）"
fi
if echo "$dur_now" | grep -q "剩"; then pass "时长卡剩余读数在：$dur_now"; else fail "时长卡剩余读数读不到（拿到：${dur_now:-空}）"; fi
if [ -n "$dur_log" ]; then pass "产品探针行在：$(echo "$dur_log" | sed 's/^ *//')"; else fail "日志里没有「[worldbox] 时长卡」探针行"; fi
# 探针本身失败（选择器没取到）不能当成「读到了空字」，那样空手也能过：先看探针状态。
ai_war_line=$(grep -E "^  01p 文本 #detail-aiWar " "$RESULT" | tail -1)
ai_war=$(txt 01p detail-aiWar)
if echo "$ai_war_line" | grep -q '没读到'; then
  fail "AI 宣战卡的文本探针失败（#detail-aiWar 没取到）：${ai_war_line:-空}"
elif [ -n "$ai_war" ] && ! echo "$ai_war" | grep -q "^worldbox\."; then
  pass "AI 宣战卡的占位句由客户端填成译文了：$ai_war"
else
  fail "AI 宣战卡没有译文（DOM 拿到的是键名，setText 没生效？）：${ai_war:-空}"
fi

echo "----"
if [ "$FAILS" -eq 0 ]; then echo "verdict=PASS"; exit 0; fi
echo "verdict=FAIL（${FAILS} 项没过）"
exit 1
