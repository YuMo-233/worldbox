#!/usr/bin/env bash
# 设置面板装进逻辑屏幕的判据：只读场景留的读数与图，不读人眼观感。
#
# 三张图：
#   01 setup-panel-fit-854x480-scale1.png    854×480 guiScale 1 → 逻辑 854×480
#   02 setup-panel-fit-1280x720-scale2.png  1280×720 guiScale 2 → 逻辑 640×360
#   03 setup-panel-fit-1536x864-scale2.png  1536×864 guiScale 2 → 逻辑 768×432
#
# 判什么：
#   ① 三张图都在、都是有效帧、尺寸分别是 854×480 / 1280×720 / 1536×864
#   ② 每档的客户端语言行、设置页视口口径、物理窗口行都对
#   ③ 面板框四边都落在视口内（左 ≥ 0、上 ≥ 0、右 ≤ 视口宽、下 ≤ 视口高）
#   ④ 面板实际宽正好等于该逻辑视口命中的那一档宽度（证明 @media 层真的选中了，
#      不是碰巧装下）——01 期望 580、02 期望 460、03 期望 580（Item 544 布局治理：460~559 新档与 412~459 档收紧）
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
OUT="${VB_OUT_DIR:-build}"
SHOTS="${VB_SHOT_DIR:-docs/debug_shots/game-setup-panel-fit}"
RESULT="$OUT/setup-panel-fit-readings.txt"
GATE_RESULT="$OUT/setup-panel-fit-gate-assertions.txt"
PNG_STATS="$HERE/../../png_stats.py"
export PYTHONIOENCODING=utf-8

PASS=0
FAIL=0
SKIP=0
: >"$GATE_RESULT"

ok() { PASS=$((PASS + 1)); echo "PASS $1（${2:-}）" | tee -a "$GATE_RESULT"; }
bad() { FAIL=$((FAIL + 1)); echo "FAIL $1 ${2:-}" | tee -a "$GATE_RESULT"; }
assert_eq() { if [ "$2" = "$3" ]; then ok "$1" "$2"; else bad "$1" "实得=[$2] 期望=[$3]"; fi; }

# 元素框：`  01 框 #setup x y w h`（没抓到写成「没抓到（…）」，这里滤掉当空串）
box_line() { # <tag> <选择器> -> "x y w h"
  grep -aE "^[[:space:]]*$1 框 $2 " "$RESULT" 2>/dev/null | grep -av ' 没抓到（' | tail -1 \
    | sed -E "s/^[[:space:]]*$1 框 $2 //" | sed -E 's/[[:space:]]+/ /g' | sed -E 's/^ | $//g' | tr -d '\r'
}
viewport_line() { # <view>：`  01 设置页视口 vw=854 vh=480`
  grep -aE "^[[:space:]]*$1 设置页视口 " "$RESULT" 2>/dev/null | tail -1 | sed -E 's/.*设置页视口 //' | tr -d '\r'
}
lang_of() { # <view>：`  01 语言 lang:zh_cn`
  grep -aE "^[[:space:]]*$1 语言 " "$RESULT" 2>/dev/null | tail -1 | sed -E 's/.*语言 //' | tr -d '\r'
}
window_line_of() { # <view>：`  01 窗口 window=854x480 gui=854x480`（场景侧已剥掉 guiScale= 前缀与 lang= 后缀）
  grep -aE "^[[:space:]]*$1 窗口 " "$RESULT" 2>/dev/null | tail -1 | sed -E 's/.*窗口 //' | tr -d '\r'
}

# 图：存在 + 有效帧 + 尺寸
assert_image() { # <文件名> <期望 WxH>
  local f="$SHOTS/$1" stats unique size
  if [ ! -f "$f" ]; then bad "$1 图文件" "缺 $f"; return 1; fi
  ok "$1 图文件在（$(wc -c <"$f") 字节）"
  stats=$(python3 "$PNG_STATS" "$f" 2>&1 | tail -1)
  echo "  png_stats $1：$stats" | tee -a "$GATE_RESULT"
  unique=$(printf '%s' "$stats" | grep -oE 'unique=[0-9]+' | head -1 | cut -d= -f2)
  if awk -v u="${unique:-0}" 'BEGIN { exit !(u + 0 >= 800) }'; then
    ok "$1 不是黑帧" "unique=$unique"
  else
    bad "$1 像黑帧" "unique=$unique"
  fi
  # png_stats 的输出行形如 `<完整路径>  854x480  unique=…`：路径里也带 427x240 这种字样，
  # 所以按「整字段就是 宽x高」取，不用 grep -oE（第一次这么写会抓到文件名里的数字）
  size=$(printf '%s' "$stats" | awk '{for (i = 1; i <= NF; i++) if ($i ~ /^[0-9]+x[0-9]+$/) {print $i; exit}}')
  assert_eq "$1 画面尺寸" "$size" "$2"
}

echo "== 读数文件 ==" | tee -a "$GATE_RESULT"
if [ -s "$RESULT" ]; then ok "读数文件在（$(grep -c . "$RESULT") 行）"; else bad "读数文件" "缺或空：$RESULT"; fi

echo "== ① 三张图 ==" | tee -a "$GATE_RESULT"
assert_image 01-setup-panel-fit-854x480-scale1.png 854x480
assert_image 02-setup-panel-fit-1280x720-scale2.png 1280x720
assert_image 03-setup-panel-fit-1536x864-scale2.png 1536x864

# 每档的期望：标签、物理窗口、逻辑视口、面板应命中的宽度
CASES=(
  "01 854x480 854 480 580"
  "02 1280x720 640 360 460"
  "03 1536x864 768 432 580"
)
echo "== ②③④ 视口口径 / 面板装进视口 / 命中档位宽度 ==" | tee -a "$GATE_RESULT"
for CASE in "${CASES[@]}"; do
  set -- $CASE
  VIEW="$1"; WANTWIN="$2"; VW="$3"; VH="$4"; WANTW="$5"
  echo "-- $VIEW 逻辑 ${VW}x${VH}（期望面板宽 $WANTW）" | tee -a "$GATE_RESULT"

  # 每档语言都是中文（客户端中文最宽，能装下才证明不溢出）
  assert_eq "$VIEW 客户端语言" "$(lang_of "$VIEW")" "lang:zh_cn"

  assert_eq "$VIEW 物理窗口行" "$(window_line_of "$VIEW")" "window=$WANTWIN gui=${VW}x${VH}"

  vp=$(viewport_line "$VIEW")
  assert_eq "$VIEW 设置页视口口径" "$vp" "vw=$VW vh=$VH"

  panel=$(box_line "$VIEW" '#setup')
  if [ -z "$panel" ]; then
    bad "$VIEW 面板框" "读数里没有 #setup 的框"
    continue
  fi
  ok "$VIEW 面板框" "$panel"
  px=$(echo "$panel" | cut -d' ' -f1); py=$(echo "$panel" | cut -d' ' -f2)
  pw=$(echo "$panel" | cut -d' ' -f3); ph=$(echo "$panel" | cut -d' ' -f4)

  if awk -v x="$px" -v y="$py" -v w="$pw" -v h="$ph" -v vw="$VW" -v vh="$VH" \
      'BEGIN { exit !(x >= -0.5 && y >= -0.5 && x + w <= vw + 0.5 && y + h <= vh + 0.5) }'; then
    ok "$VIEW 面板四边都在视口内" "$panel viewport=${VW}x${VH}"
  else
    bad "$VIEW 面板出视口" "$panel viewport=${VW}x${VH}"
  fi
  # 面板应正中：左边界 = (视口宽 - 面板宽) / 2
  wanpx=$(awk -v vw="$VW" -v w="$WANTW" 'BEGIN { printf "%.2f", (vw - w) / 2 }')
  gotpx=$(awk -v x="$px" 'BEGIN { printf "%.2f", x }')
  if awk -v a="$wanpx" -v b="$gotpx" 'BEGIN { exit !(a - b <= 1.5 && b - a <= 1.5) }'; then
    ok "$VIEW 面板居中（左边界）" "实得 $gotpx 期望 $wanpx"
  else
    bad "$VIEW 面板没居中" "实得左边界 $gotpx 期望 $wanpx"
  fi
  assert_eq "$VIEW 面板宽度命中档位" "$pw" "$WANTW"
  # 面板 max-height 裁内容时这里会露出来：默认收起的高级档按钮必须是面板里最后一个可见元素
  adv=$(box_line "$VIEW" '#ui-advanced-toggle')
  if [ -z "$adv" ]; then
    bad "$VIEW 高级档按钮" "读数里没有 #ui-advanced-toggle 的框（设置页没画全）"
  else
    ok "$VIEW 高级档按钮读数" "$adv"
    ay=$(echo "$adv" | cut -d' ' -f2); ah=$(echo "$adv" | cut -d' ' -f4)
    abot=$(awk -v a="$ay" -v b="$ah" 'BEGIN { printf "%.1f", a + b }')
    pbot=$(awk -v a="$py" -v b="$ph" 'BEGIN { printf "%.1f", a + b }')
    if awk -v b="$abot" -v p="$pbot" -v vh="$VH" 'BEGIN { exit !(b <= p + 0.5 && b <= vh + 0.5) }'; then
      ok "$VIEW 面板没裁掉内容" "按钮底 $abot 面板底 $pbot 视口高 $VH"
    else
      bad "$VIEW 面板/视口裁掉内容" "按钮底 $abot 超过面板底 $pbot 或视口高 $VH"
    fi
  fi
  echo "  $VIEW 面板 $px $py $pw $ph（视口 ${VW}×${VH}，命中档宽 $WANTW）" | tee -a "$GATE_RESULT"
done

echo "== 汇总 ==" | tee -a "$GATE_RESULT"
echo "PASS=$PASS FAIL=$FAIL SKIP=$SKIP" | tee -a "$GATE_RESULT"
[ "$FAIL" -eq 0 ]
