#!/usr/bin/env bash
# Item 412 判据：只读 item412-hud-readings.txt（场景落下），不读像素、不碰产品代码。
#
# 判什么：
#   C 默认态：5 档折叠（#ctl-speed-menu display:none、5 个档位没框或零框）、#ctl-hint 不占位、
#            #chip-speed 有读数（顶栏常显）；探针 collapsed=true expanded=false hint=idle。
#   H 悬停：指针压到倍速芯片上 -> #ctl-hint 出现且文案是这格说明；移开又收回不占位。
#   E 展开：点「速度 ▾」-> 5 档都有非零框、当前档带 wb-ctl-on；探针 expanded=true。
#   K 命中：展开后点 4× -> 产品日志「控制条 速度点击 目标=4」（ControlBar.command），
#            顶栏 chip 与「速度 ▾」按钮文本都跟着变 4。
#   R 回落：再点一下收起，5 档又不可见。
# 用法：bash ci/visual/scenario/worldbox/item412-gate.sh [readings.txt]
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../../.." && pwd)"
RESULT="${1:-${VB_OUT_DIR:-$REPO/build}/item412-hud-readings.txt}"
SHOT_DIR="${VB_SHOT_DIR:-$REPO/docs/debug_shots/item412-hud}"
PASS_N=0; FAIL_N=0
pass() { PASS_N=$((PASS_N + 1)); echo "PASS $*"; }
fail() { FAIL_N=$((FAIL_N + 1)); echo "FAIL $*"; }
verdict() {
  echo "判据汇总：PASS $PASS_N / FAIL $FAIL_N"
  if [ "$FAIL_N" -eq 0 ]; then echo "verdict=PASS"; exit 0; else echo "verdict=FAIL"; exit 1; fi
}

if [ ! -s "$RESULT" ]; then
  echo "FAIL 读数文件不在：$RESULT"
  FAIL_N=$((FAIL_N + 1))
  verdict
fi

css_val() { # <tag> <prop> <sel>
  local line
  line=$(grep -aF "  $1 display $3 " "$RESULT" | tail -1)
  printf '%s' "$line" | sed -n "s/^  $1 display $3 //p" | tr -d ' '
}
text_of() { # <tag> <sel>
  local line
  line=$(grep -aF "  $1 文本 $2 " "$RESULT" | tail -1)
  printf '%s' "$line" | sed -n "s/^  $1 文本 $2 //p"
}
class_of() { # <tag> <sel>
  local line
  line=$(grep -aF "  $1 class $2 " "$RESULT" | tail -1)
  printf '%s' "$line" | sed -n "s/^  $1 class $2 //p"
}
box_wh() { # <tag> <sel> → "w h"（没量到输出 no-box；零框输出实际值）
  local line nums
  line=$(grep -aF "  $1 框 $2 " "$RESULT" | tail -1)
  if [ -z "$line" ] || printf '%s' "$line" | grep -q '没量到'; then echo "no-box"; return 0; fi
  nums=$(printf '%s' "$line" | sed -n "s/^  $1 框 $2 \([-0-9.]*\) \([-0-9.]*\) \([-0-9.]*\) \([-0-9.]*\)$/\3 \4/p")
  [ -n "$nums" ] && echo "$nums" || echo "no-box"
}
probe_of() { # <tag> → "collapsed=.. expanded=.. hint=.. speed=.."
  grep -aE "^  probe $1 collapsed=" "$RESULT" | tail -1 | sed -n "s/^  probe $1 //p"
}
probe_field() { # <tag> <field>
  # 首字段（collapsed）前面没有空格，所以两端补空格再按 " field=value" 抠。
  local s
  s=" $(probe_of "$1") "
  printf '%s' "$s" | sed -n "s/.* $2=\([a-zA-Z0-9]*\).*/\1/p" | head -1
}
pos_num() { # 断言两个数都 > 0
  awk -v w="$1" -v h="$2" 'BEGIN { exit !((w + 0) > 0 && (h + 0) > 0) }'
}

# ---------------- C 默认态 ----------------
P1=$(probe_field 01 collapsed); P2=$(probe_field 01 expanded); P3=$(probe_field 01 hint)
if [ "$P1" = true ] && [ "$P2" = false ] && [ "$P3" = idle ]; then
  pass "C1 默认探针：collapsed=true expanded=false hint=idle（实际 $(probe_of 01)）"
else
  fail "C1 默认探针不对（实际 $(probe_of 01)；要 collapsed=true expanded=false hint=idle）"
fi
if [ "$(css_val 01 display '#ctl-speed-menu')" = none ]; then
  pass "C2 默认 5 档容器 #ctl-speed-menu display=none（折叠）"
else
  fail "C2 默认 #ctl-speed-menu 不是 display:none（实际 $(css_val 01 display '#ctl-speed-menu')）"
fi
hidden_ok=1
for s in 0 1 2 4 8; do
  wh=$(box_wh 01 "#ctl-speed-$s")
  if [ "$wh" = no-box ]; then continue; fi
  set -- $wh
  if pos_num "$1" "$2"; then hidden_ok=0; fail "C3 默认 #ctl-speed-$s 还有可见框 $wh（应该折叠）"; fi
done
[ "$hidden_ok" -eq 1 ] && pass "C3 默认 5 档都没可见框（不可见）"
IFS=' ' read -r CH_W CH_H <<<"$(box_wh 01 '#chip-speed')"
CHIP_TXT=$(text_of 01 '#chip-speed')
if [ "$CH_W" != no-box ] && pos_num "$CH_W" "$CH_H" && [ -n "$CHIP_TXT" ] && [ "$CHIP_TXT" != "空" ]; then
  pass "C4 顶栏 #chip-speed 常显有读数：框 ${CH_W}x${CH_H}，文本「${CHIP_TXT}」"
else
  fail "C4 顶栏 #chip-speed 缺框或缺读数（框 ${CH_W:-无}x${CH_H:-无}，文本「${CHIP_TXT}」）"
fi
if [ "$(css_val 01 display '#ctl-hint')" = none ]; then
  pass "C5 默认 idle 时 #ctl-hint display=none（不占位）"
else
  fail "C5 默认 #ctl-hint 不是 display:none（实际 $(css_val 01 display '#ctl-hint')）"
fi

# ---------------- H 悬停 ----------------
if [ "$(probe_field 02 hint)" = visible ] && [ "$(probe_field 02 expanded)" = false ]; then
  pass "H1 悬停倍速芯片：探针 hint=visible 且 5 档仍折叠（$(probe_of 02)）"
else
  fail "H1 悬停倍速芯片探针不对（实际 $(probe_of 02)）"
fi
H_TXT=$(text_of 02 '#ctl-hint')
H_DISP=$(css_val 02 display '#ctl-hint')
if [ "$H_DISP" != none ] && [ -n "$H_TXT" ] && [ "$H_TXT" != '空' ]; then
  pass "H2 悬停时 #ctl-hint 可见（display=$H_DISP）且写了说明「${H_TXT}」"
else
  fail "H2 悬停时 #ctl-hint 没出来（display=$H_DISP 文本「$H_TXT」）"
fi
if printf '%s' "$H_TXT" | grep -q '下一档'; then
  pass "H3 悬停倍速芯片写的是这格说明（含「下一档」）"
else
  fail "H3 悬停倍速芯片的说明不是芯片那格：${H_TXT}"
fi
if [ "$(css_val 02b display '#ctl-hint')" = none ] && [ "$(probe_field 02b hint)" = idle ]; then
  pass "H4 指针移开后 #ctl-hint 又收回不占位（探针 $(probe_of 02b)）"
else
  fail "H4 指针移开后 #ctl-hint 没收回（display=$(css_val 02b display '#ctl-hint')，探针 $(probe_of 02b)）"
fi

# ---------------- E 展开 ----------------
if [ "$(probe_field 03 expanded)" = true ] && [ "$(probe_field 03 collapsed)" = false ]; then
  pass "E1 点「速度 ▾」后探针 expanded=true collapsed=false（$(probe_of 03)）"
else
  fail "E1 展开后探针不对（实际 $(probe_of 03)）"
fi
if [ "$(css_val 03 display '#ctl-speed-menu')" != none ] && [ -n "$(css_val 03 display '#ctl-speed-menu')" ]; then
  pass "E2 展开后 #ctl-speed-menu display=$(css_val 03 display '#ctl-speed-menu')（可见）"
else
  fail "E2 展开后 #ctl-speed-menu 仍不可见（display=$(css_val 03 display '#ctl-speed-menu')）"
fi
vis_ok=1
for s in 0 1 2 4 8; do
  wh=$(box_wh 03 "#ctl-speed-$s")
  if [ "$wh" = no-box ]; then fail "E3 展开后 #ctl-speed-$s 量不到框"; vis_ok=0; continue; fi
  set -- $wh
  if ! pos_num "$1" "$2"; then fail "E3 展开后 #ctl-speed-$s 框为零 $wh"; vis_ok=0; fi
done
[ "$vis_ok" -eq 1 ] && pass "E3 展开后 5 档都有非零框（都看得见）"
SPD=$(probe_field 03 speed)
ON_CLS=$(class_of 03 "#ctl-speed-$SPD")
if [ -n "$SPD" ] && printf '%s' "$ON_CLS" | grep -qw 'wb-ctl-on'; then
  pass "E4 当前档 #ctl-speed-$SPD 带 wb-ctl-on 高亮（class=${ON_CLS}）"
else
  fail "E4 当前档（探针 speed=${SPD:-无}）没高亮：class=${ON_CLS:-空}"
fi

# ---------------- K 命中走 ControlBar.command ----------------
if [ "$(probe_field 04 hint)" = visible ] && [ "$(css_val 04 display '#ctl-hint')" != none ]; then
  pass "K1 展开态悬停 4×：#ctl-hint 出现（$(probe_of 04)）"
else
  fail "K1 展开态悬停 4× 说明没出现（$(probe_of 04)，display=$(css_val 04 display '#ctl-hint')）"
fi
K_TXT=$(text_of 04 '#ctl-hint')
if printf '%s' "$K_TXT" | grep -q '0.5'; then
  pass "K2 悬停 4× 的说明是 4× 那格：「${K_TXT}」"
else
  fail "K2 悬停 4× 的说明不对：「${K_TXT}」"
fi
if grep -aq '控制条 速度点击 目标=4' "$RESULT"; then
  pass "K3 点 4× 产品日志有「控制条 速度点击 目标=4」（命中走 ControlBar.command）"
else
  fail "K3 点 4× 没有产品日志「控制条 速度点击 目标=4」"
fi
if [ "$(probe_field 05 speed)" = 4 ] && [ "$(probe_field 05 expanded)" = true ]; then
  pass "K4 点 4× 后探针 speed=4（$(probe_of 05)）"
else
  fail "K4 点 4× 后探针 speed 不是 4（$(probe_of 05)）"
fi
AFTER_CHIP=$(text_of 05 '#chip-speed')
AFTER_LABEL=$(text_of 05 '#ctl-speed-label')
if printf '%s' "$AFTER_CHIP" | grep -q '4' && printf '%s' "$AFTER_LABEL" | grep -q '4'; then
  pass "K5 点 4× 后顶栏 chip「${AFTER_CHIP}」与展开按钮「${AFTER_LABEL}」都写 4"
else
  fail "K5 点 4× 后顶栏 chip「${AFTER_CHIP}」/ 展开按钮「${AFTER_LABEL}」没跟着变 4"
fi
if printf '%s' "$(class_of 05 '#ctl-speed-4')" | grep -qw 'wb-ctl-on'; then
  pass "K6 点 4× 后高亮移到 #ctl-speed-4"
else
  fail "K6 点 4× 后 #ctl-speed-4 没高亮（class=$(class_of 05 '#ctl-speed-4')）"
fi

# ---------------- R 回落 ----------------
if [ "$(probe_field 06 collapsed)" = true ] && [ "$(css_val 06 display '#ctl-speed-menu')" = none ]; then
  pass "R1 再点一下收起：collapsed=true 且 #ctl-speed-menu display=none"
else
  fail "R1 再点一下没收起（$(probe_of 06)，display=$(css_val 06 display '#ctl-speed-menu')）"
fi
R_WH=$(box_wh 06 '#ctl-speed-0')
if [ "$R_WH" = no-box ]; then pass "R2 收起后 #ctl-speed-0 没框（不可见）"; else set -- $R_WH; if pos_num "$1" "$2"; then fail "R2 收起后 #ctl-speed-0 还有框 $R_WH"; else pass "R2 收起后 #ctl-speed-0 零框 $R_WH"; fi; fi

# ---------------- E 图证据 ----------------
for shot in 01-collapsed.png 02-expanded-hint.png 03-speed4.png 04-collapsed-again.png; do
  f="$SHOT_DIR/$shot"
  if [ -s "$f" ] && [ "$(stat -c%s "$f" 2>/dev/null || echo 0)" -gt 20000 ]; then
    pass "图证据 $shot 存在且非空（$(stat -c%s "$f") 字节）"
  else
    fail "图证据 $shot 缺失或太小：$f"
  fi
done

verdict