#!/usr/bin/env bash
# Item 351 阶段③-1 的判据脚本：只读场景落下的读数文件 + 仓库里的源文件，**不碰客户端**
# （云端这一档是客户端被杀之后跑的，DOM 已经读不到了 —— 所以所有 DOM 读数必须在场景里当场抓）。
#
# 判据（每条都断言语义结果，不是「几何没变」）：
#   C1 点击目标尺寸：chip / 控制条按钮 / 分类 tab >= 24px，能力格 >= 28px（图标按钮下限）
#   C2 正文字号：状态条与控制条与面板的正文 >= 13px（读完数里的计算样式；读不到就退静态阶梯）
#   C3 状态信息可见：阶段 / 天数 / 倍速 / 回话 / 当前分类的文字都非空（默认可见，不是藏起来的）
#   C4 神力色落地：能力格左侧色条取到 >= 4 种不同颜色，且都不是默认灰（6 个 --wb-color-god-*）
#   C5 图证据：3 张主图 + 3 张特写都在、都不空（每张图各自证明哪一点见报告）
#
# 用法：bash ci/visual/scenario/worldbox/item351-hud-gate.sh [读数文件]
# 退出码：0 = verdict=PASS；1 = verdict=FAIL
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../../.." && pwd)"
RESULT="${1:-${VB_OUT_DIR:-$REPO/build}/item351-hud-readings.txt}"
SHOT_DIR="${VB_SHOT_DIR:-$REPO/docs/debug_shots/item351-hud}"
CSS="$REPO/src/main/resources/worldbox/pages/hud/hud.css"
HTML_GOD="$REPO/src/main/resources/worldbox/pages/hud/god.html"

N_PASS=0; N_FAIL=0; N_SKIP=0
pass() { N_PASS=$((N_PASS + 1)); echo "  PASS $*"; }
fail() { N_FAIL=$((N_FAIL + 1)); echo "  FAIL $*"; }
skip() { N_SKIP=$((N_SKIP + 1)); echo "  SKIP $*"; }

if [ ! -f "$RESULT" ]; then
  echo "【FAIL】读数文件不存在：$RESULT（场景没跑完 / 路径不对）"
  echo "判据汇总：PASS 0 / FAIL 1 / SKIP 0"
  echo "verdict=FAIL"
  exit 1
fi

# ───────────────────────────── 从读数文件里取一行（取不到就回空，由判据算 FAIL）
# 行格式（场景侧 dom_box / dom_text / dom_css 三个函数写的）：
#   "  <tag> 框 <选择器> x y w h"
#   "  <tag> 文本 <选择器> <文字>"
#   "  <tag> <属性名> <选择器> <值>"
box_of() { # <选择器> -> "x y w h"
  grep -aF " 框 $1 " "$RESULT" | tail -1 | sed "s/.* 框 $1 //" | awk 'NF==4 { print }'
}
text_of() { # <选择器>
  grep -aF " 文本 $1 " "$RESULT" | tail -1 | sed "s/.* 文本 $1 //"
}
css_of() { # <选择器> <属性名>
  grep -aF " $2 $1 " "$RESULT" | tail -1 | sed "s/.* $2 $1 //"
}

echo "== C1 点击目标尺寸（chip / 按钮 >=24px，能力格 >=28px） =="
C1_BAD=0
check_size() { # <选择器> <最小边>
  local sel="$1" min="$2" box w h
  box=$(box_of "$sel")
  if [ -z "$box" ]; then fail "$sel 没量到框（面板没开 / 元素不在 DOM）"; C1_BAD=$((C1_BAD + 1)); return; fi
  w=$(echo "$box" | awk '{ print $3 }'); h=$(echo "$box" | awk '{ print $4 }')
  if [ "$w" -ge "$min" ] && [ "$h" -ge "$min" ]; then
    pass "$sel ${w}x${h} >= ${min}px"
  else
    fail "$sel ${w}x${h} 小于 ${min}px"; C1_BAD=$((C1_BAD + 1))
  fi
}
check_size '#chip-speed' 24
check_size '#ctl-speed-1' 24
check_size '#god-cat-terrain' 24
check_size '#god-cat-disaster' 24
check_size '#god-cell-sculpt-raise' 28
check_size '#god-cell-disaster-fire' 28

echo "== C2 正文字号（>= 13px） =="
C2_BAD=0; C2_READ=0
check_font() { # <选择器>
  local sel="$1" v px
  v=$(css_of "$sel" font-size)
  v=$(printf '%s' "$v" | tr -d ' \r')
  px=$(printf '%s' "$v" | sed -nE 's/^([0-9]+)px$/\1/p')
  if [ -z "$px" ]; then
    echo "  （$sel 的计算字号读不到：\"${v:-空}\"）"
    return
  fi
  C2_READ=$((C2_READ + 1))
  if [ "$px" -ge 13 ]; then pass "$sel font-size ${px}px >= 13px"; else fail "$sel font-size ${px}px 小于 13px"; C2_BAD=$((C2_BAD + 1)); fi
}
check_font '#phase'
check_font '#day'
check_font '#ctl-dur'
check_font '#god-msg'
check_font '#god-cat-terrain'
if [ "$C2_READ" -eq 0 ]; then
  skip "计算字号一条都没读到（>=13px 这一档要在云端读 getComputedStyle）"
  # 计算样式这一档读不到（AUI 的 getComputedStyle 没回 cssText）时退到静态阶梯：
  # 字号在源文件里必须全走 --wb-font-* token，且 token 定义本身是 13px 起的正文档。
  echo "  （计算字号一个都没读到，退静态阶梯）"
  if grep -qF -- '--wb-font-body: 13px;' "$CSS"; then pass "--wb-font-body 定义为 13px（正文档下限）"; else fail "hud.css 里找不到 --wb-font-body: 13px"; C2_BAD=$((C2_BAD + 1)); fi
  LIT=$(awk 'NR>=140 && NR<=205' "$CSS" | grep -cE 'font-size: *[0-9]+' || true)
  if [ "${LIT:-0}" -eq 0 ]; then pass "状态条段没有字面 px 字号（全走 token）"; else fail "状态条段还有 $LIT 处字面 px 字号"; C2_BAD=$((C2_BAD + 1)); fi
  LIT2=$(awk 'NR>=1160 && NR<=1420' "$CSS" | grep -cE 'font-size: *[0-9]+' || true)
  if [ "${LIT2:-0}" -eq 0 ]; then pass "上帝面板段没有字面 px 字号（全走 token）"; else fail "上帝面板段还有 $LIT2 处字面 px 字号"; C2_BAD=$((C2_BAD + 1)); fi
fi

echo "== C3 状态信息默认可见（文字非空） =="
C3_BAD=0
need_text() { # <选择器> <说明>
  local sel="$1" what="$2" v
  v=$(text_of "$sel")
  v=$(printf '%s' "$v" | sed 's/^ *//; s/ *$//')
  if [ -n "$v" ]; then pass "$what（$sel）=「$v」"; else fail "$what（$sel）是空的 —— 状态信息被藏了"; C3_BAD=$((C3_BAD + 1)); fi
}
need_text '#phase' 当前阶段
need_text '#day' 当前天数
need_text '#speed' 当前倍速
need_text '#god-msg' 当前能力回话
need_text '#god-cat-disaster' 当前能力分类

echo "== C4 能力格用 6 个神力色（左侧色条） =="
C4_BAD=0
COLORS=""
for SEL in '#god-cell-sculpt-raise' '#god-cell-sculpt-lower' '#god-cell-sculpt-undo' '#god-cell-disaster-fire' '#god-cell-disaster-plague' '#god-cell-disaster-quake'; do
  V=$(css_of "$SEL" border-left-color)
  if [ -z "$V" ]; then echo "  （$SEL 的 border-left-color 读不到）"; continue; fi
  echo "  $SEL border-left-color = $V"
  COLORS="$COLORS$V"$'\n'
done
N_READ=$(printf '%s' "$COLORS" | sed '/^$/d' | wc -l)
DISTINCT=$(printf '%s' "$COLORS" | sed '/^$/d' | sort -u | wc -l)
DEFAULT_N=$(printf '%s' "$COLORS" | sed '/^$/d' | grep -cF 'rgb(139, 123, 99)' || true)
if [ "${N_READ:-0}" -lt 4 ]; then
  # 计算样式这一档要是抠不出来（AUI 不回 cssText），不许拿它判 FAIL：退到下面的静态 token/类检查
  skip "计算色条只读到 ${N_READ:-0} 条（>=4 才判），本档退静态 token/类检查"
elif [ "${DISTINCT:-0}" -ge 4 ] && [ "${DEFAULT_N:-0}" -eq 0 ]; then
  pass "色条取到 $DISTINCT 种颜色（>=4），且没有一格还是默认灰"
else
  fail "色条只有 $DISTINCT 种颜色 / $DEFAULT_N 格还是默认灰 rgb(139,123,99)"
  C4_BAD=$((C4_BAD + 1))
fi
# 静态兜底：6 个 token 与 6 个修正类都在源文件里（判据不依赖云端能不能读计算样式）
TOK=0
for T in creation destruction life death water fire; do
  grep -qF -- "--wb-color-god-$T:" "$CSS" && TOK=$((TOK + 1))
  grep -qF -- "wb-god-cell-$T" "$HTML_GOD" && grep -qF -- ".wb-god-cell-$T" "$CSS" || { fail "神力色 $T 的 token 或修正类缺一个"; C4_BAD=$((C4_BAD + 1)); }
done
if [ "$TOK" -eq 6 ]; then pass "hud.css 里 6 个 --wb-color-god-* token 齐"; else fail "hud.css 只找到 $TOK/6 个神力色 token"; C4_BAD=$((C4_BAD + 1)); fi

echo "== C5 图证据（3 张主图 + 3 张特写） =="
C5_BAD=0
need_shot() { # <文件名> <它证明什么>
  local p="$SHOT_DIR/$1" sz=0
  [ -f "$p" ] && sz=$(wc -c <"$p" 2>/dev/null || echo 0)
  if [ "${sz:-0}" -ge 8000 ]; then pass "$1（$sz 字节）证明：$2"; else fail "$1 缺失或太小（${sz:-0} 字节），本该证明：$2"; C5_BAD=$((C5_BAD + 1)); fi
}
need_shot '01-status-bar.png' '顶部状态条整帧：6 个 chip 的羊皮底 / 深墨字 / 亮起的速度档位'
need_shot '01b-status-bar-closeup.png' '状态条特写：#status 那条带 4 倍放大，看字重与圆角'
need_shot '02-god-panel.png' '上帝面板整体：不透明 raised 底、分类 tab、能力格、回话行压在 3D 世界上'
need_shot '02b-god-panel-closeup.png' '面板特写：#god 的框 2 倍放大，看设置栏 / 分类 / 能力格排布'
need_shot '03-god-ability-grid.png' '能力格整帧：切到灾难分类后的整屏'
need_shot '03b-god-grid-closeup.png' '能力格特写：#god-grid 4 倍放大，看左侧神力色条与 28px 格高'

echo
echo "判据汇总：PASS $N_PASS / FAIL $N_FAIL / SKIP $N_SKIP"
if [ "$N_FAIL" -eq 0 ] && [ "$N_PASS" -ge 3 ]; then
  echo "verdict=PASS"
  exit 0
fi
echo "verdict=FAIL"
exit 1
