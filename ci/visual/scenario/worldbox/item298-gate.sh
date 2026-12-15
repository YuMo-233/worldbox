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
zero=$(grep -E '^  ctl #.* = [0-9.-]+ [0-9.-]+ 0(\.0)? 0(\.0)?$' "$RESULT" | wc -l | tr -d ' ')
if [ "$zero" -eq 0 ]; then pass "没有零宽零高的格子（都能点到）"; else fail "有 ${zero} 个格子宽高为 0"; fi

# ---- 2. 8× 生效 + 折算公式等比 ----
python3 - "$RESULT" <<'PY'
import re, sys
text = open(sys.argv[1], encoding="utf-8", errors="replace").read().splitlines()
# 产品探针的真实样子：  [worldbox] 时长 剩=<读数文本> 当前天=N 总天=M 速度=S
PAT = re.compile(r"\[worldbox\] 时长 剩=.* 当前天=(\d+) 总天=(\d+) 速度=(\d+)")
def rows(lines):
    out = []
    for line in lines:
        m = PAT.search(line)
        if m:
            out.append((int(m.group(1)), int(m.group(2)), int(m.group(3))))
    return out
def say(ok, msg):
    print(("PASS " if ok else "FAIL ") + msg)
    return 0 if ok else 1
fails = 0
readings = rows(text)
eight = [x for x in readings if x[2] == 8]
base = [x for x in readings if x[2] not in (8,)]
if eight:
    d8, t8, s8 = eight[-1]
    fails += say(s8 == 8, "速度推到 8× 后时长行读数=8（实际 %d）" % s8)
    fails += say(d8 > 0, "8× 时剩余天数仍为正（%d 天）" % d8)
    if base:
        d0, t0, s0 = base[-1]
        if s0:
            # 同一段现实分钟里，速度越高走过的游戏天数越多 → 总天数与速度成正比
            expected = t0 * s8 / s0
            fails += say(abs(t8 - expected) <= max(2, expected * 0.03),
                         "总天数随速度等比变：%d×→%d 天，%d×→%d 天（应约 %d）" % (s0, t0, s8, t8, round(expected)))
    else:
        fails += say(False, "只有 8× 的读数，找不到另一档来比总天数")
else:
    fails += say(False, "日志里读不到「[worldbox] 时长 … 当前天=… 总天=… 速度=×」探针行（拿到 %d 条）" % len(readings))
# 点 8× 那一下：注入点击经 mcadb 的注入钩子送到 HUD 的命中判定，返回 mode=hook（吃掉了），
# 并且产品日志里出现「控制条 速度点击 目标=8」。两条都在才算这一下是真点中的。
tap8 = [l for l in text if "tap #ctl-speed-8@" in l]
if not tap8:
    print("FAIL 场景里没有点 8× 那一下的读数行")
    fails += 1
elif chr(34) + "mode" + chr(34) + ":" + chr(34) + "hook" not in tap8[-1]:
    print("FAIL 点 8× 没被 HUD 吃掉（tap 返回：" + tap8[-1].strip() + "）")
    fails += 1
else:
    print("PASS 点 8× 走注入钩子被 HUD 吃掉：" + tap8[-1].strip())
click_line = [l for l in text if "控制条 速度点击 目标=8" in l]
if click_line:
    print("PASS 点 8× 那一下产品收到了：" + click_line[-1].strip())
else:
    print("FAIL 点 8× 没有产品日志「控制条 速度点击 目标=8」（命中判定的落点没走通）")
    fails += 1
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
  no-reading) fail "+1 年：日志里没有快进前后的天数读数" ;;
  *) set -- $jump
     delta="$1"; hit="$2"
     # time jump 是「先同步推一段，剩下的排队在接下来几秒内推完」，跳完再等十几秒，
     # 这中间还在 8× 上自然走，所以给到 350~450 的窗口。
     if [ "$delta" -eq 360 ]; then pass "+1 年跳了 360 天（有一年 = 360 天口径）";
     elif [ "$delta" -ge 350 ] && [ "$delta" -le 450 ]; then pass "+1 年跳了 ${delta} 天（360 里还排着队 + 这几秒自然走的零头）";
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
ai_war=$(txt 01p detail-aiWar)
if [ -n "$ai_war" ] && ! echo "$ai_war" | grep -q "^worldbox\."; then
  pass "AI 宣战卡的占位句由客户端填成译文了：$ai_war"
else
  fail "AI 宣战卡没有译文（DOM 拿到的是键名，setText 没生效？）：${ai_war:-空}"
fi

echo "----"
if [ "$FAILS" -eq 0 ]; then echo "verdict=PASS"; exit 0; fi
echo "verdict=FAIL（${FAILS} 项没过）"
exit 1
