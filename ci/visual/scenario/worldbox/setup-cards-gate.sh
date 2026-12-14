#!/usr/bin/env bash
# 对局设置六卡卡头（标题 + 括号明细）的判据：只读场景留的读数与图，不读人眼观感。
#
# 四张图（01/02 是 427×240 逻辑视口 ⇒ 9px 小档，03/04 是 768×432 ⇒ 13px 大档）：
#   01 setup-cards-427x240-default.png        默认值
#   02 setup-cards-427x240-changed.png        点掉 开局人口=10 / 这局打多久=0 / 野外部落=6 / 上帝工具=开
#   03 setup-cards-1536x864-default.png       默认值
#   04 setup-cards-1536x864-changed.png       改动档
#
# 判什么：
#   ⓪ 四张图是中文客户端（明细文案是中文、中文最宽，英文图证明不了「不溢出」）
#   ① 四张图都在、都是有效帧（png_stats 的唯一色 ≥ 800）、尺寸分别是 854×480 / 1536×864
#   ② 每张图六张卡的标题都有 DOM 文本；除游戏速度外五张卡还要有括号明细，
#      游戏速度卡**不许**有明细（按钮本身就是 1x/2x/4x/8x，标题后面再贴一遍是重复）
#   ③ 四条点过的明细正好是语言文件里那条键的译文（中英任一语言），默认档四条与之不同
#      ⇒ 明细真的跟着值实时变，而且文案来自语言文件、不是 Java 里写死的
#   ④ 没点的卡（世界大小）两档明细一致
#   ⑤ 改动前后两张图逐像素有差异（diff_ratio > 0）
#   ⑥ 卡头不溢出：标题宽 + 4px gap + 明细宽 ≤ 一张卡的可用宽、标题在明细左边、明细没被
#      省略号截断、明细单行；两档的视口口径分别是 427×240 / 768×432
#   ⑦ 卡头排版：明细**底边**与标题底边对齐（差 ≤ 1 逻辑 px）、明细字高**严格小于**标题、
#      明细是灰色注解（文字像素饱和度低、不是黄色）——取图上的像素判，不认 CSS 声明
#   ⑧ 状态行写人话：`已改：上帝工具 = 关`（默认档是开，所以改动档点成关），不许出现驼峰字段名（正则 [a-z][A-Z] 命中即红）
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
OUT="${VB_OUT_DIR:-build}"
SHOTS="${VB_SHOT_DIR:-docs/debug_shots/game-setup-cards}"
RESULT="$OUT/setup-cards-readings.txt"
GATE_RESULT="$OUT/setup-cards-gate-assertions.txt"
LANGS="$(cd "$HERE/../../../.." && pwd)/src/main/resources/assets/worldbox/lang"
PNG_STATS="$HERE/../../png_stats.py"
# 判据里几处 python 会把语言文件的译文打到 stdout 再和读数比。云端是 UTF-8 环境，
# 而 Windows 的 python 会按控制台代码页（GBK）重新编码，本地复跑这里不钉死就会假红。
export PYTHONIOENCODING=utf-8
PASS=0
FAIL=0
SKIP=0
: >"$GATE_RESULT"

ok() { PASS=$((PASS + 1)); echo "PASS $1（${2:-}）" | tee -a "$GATE_RESULT"; }
bad() { FAIL=$((FAIL + 1)); echo "FAIL $1 ${2:-}" | tee -a "$GATE_RESULT"; }
assert_eq() { if [ "$2" = "$3" ]; then ok "$1" "$2"; else bad "$1" "实得=[$2] 期望=[$3]"; fi; }
assert_nonempty() { if [ -n "${2//[[:space:]]/}" ]; then ok "$1" "$2"; else bad "$1" "（空）"; fi; }
assert_re() { if printf '%s' "$2" | grep -qE "$3"; then ok "$1" "$2"; else bad "$1" "实得=[$2] 期望匹配 [$3]"; fi; }
# 实得命中候选清单里的任意一条（候选按行给，中英两种语言都算过）
assert_oneof() { # 名 实得 候选（多行）
  local name="$1" actual="$2" want="$3" line
  while IFS= read -r line; do
    [ -z "$line" ] && continue
    if [ "$actual" = "$line" ]; then ok "$name" "$actual"; return 0; fi
  done <<<"$want"
  bad "$name" "实得=[$actual] 期望是其一=[$(printf '%s' "$want" | tr '\n' '/')]"
}
assert_ne() { if [ "$2" != "$3" ]; then ok "$1" "$2 ≠ $3"; else bad "$1" "两档都是 [$2]，明细没跟着值变"; fi; }

# 取读数行：`  01 文本 #detail-worldSize （1024 × 1024）` → 后半段（只去行尾空白，中间空格要留）
# 场景抓不到元素时写的是 `NNd 文本 #sel 没读到（退出码 1）：…`，那不是文本，这里滤掉当空串。
text_line() { # <tag> <selector>：tag 已含「文本」前面那一段（01t / 02d …）
  grep -aE "^[[:space:]]*$1 文本 $2 " "$RESULT" 2>/dev/null | grep -av ' 没读到（' | tail -1 \
    | sed -E "s/^[[:space:]]*$1 文本 $2 //" | sed -E 's/[[:space:]]+$//' | tr -d '\r'
}
# 元素根本没挂在页面上时，场景写的是 `NNd 文本 #sel 没读到（退出码 1）：…`
# （text_line 会把这段也当成文本取回来，所以「不存在」要单独判）
text_missing() { # <tag> <selector>
  if grep -aqE "^[[:space:]]*$1 文本 $2 没读到" "$RESULT" 2>/dev/null; then
    ok "$1 文本 $2 读不到（本来就不该挂这个元素）"
  else
    bad "$1 文本 $2 应当读不到" "实得=[$(grep -aE "^[[:space:]]*$1 文本 $2 " "$RESULT" 2>/dev/null | tail -1)]"
  fi
}
box_line() { # <tag> <selector> -> "x y w h"（没抓到同样是空串）
  grep -aE "^[[:space:]]*$1 框 $2 " "$RESULT" 2>/dev/null | grep -av ' 没抓到（' | tail -1 \
    | sed -E "s/^[[:space:]]*$1 框 $2 //" | sed -E 's/[[:space:]]+/ /g' | sed -E 's/^ | $//g' | tr -d '\r'
}
# 视口口径：`  01 设置页视口 vw=427 vh=240`
viewport_line() { # <view>
  grep -aE "^[[:space:]]*$1 设置页视口 " "$RESULT" 2>/dev/null | tail -1 | sed -E 's/.*设置页视口 //' | tr -d '\r'
}
# 客户端语言：`  01 语言 lang:zh_cn`（取自 run/options.txt，MC 只在启动时读一次）
lang_of() { # <view>
  grep -aE "^[[:space:]]*$1 语言 " "$RESULT" 2>/dev/null | tail -1 | sed -E 's/.*语言 //' | tr -d '\r'
}
# 语言文件里 detail.<field>.<value> 这条键的全部译文（中英，一行一个）
expect_detail() { # <fieldKey> <value>
  python3 - "$LANGS" "$1" "$2" <<'PY'
import json, os, sys
# Windows 的 python 会把 stdout 的 \n 翻成 \r\n，译文行尾带的 \r 会和读数对不上；
# 云端 linux 上是空操作，这里统一成 \n 让两边都能跑。
sys.stdout.reconfigure(newline="\n")
langs, field, value = sys.argv[1], sys.argv[2], sys.argv[3]
for name in sorted(os.listdir(langs)):
    if not name.endswith(".json"):
        continue
    with open(os.path.join(langs, name), encoding="utf-8") as fh:
        data = json.load(fh)
    text = data.get("worldbox.hud.setup.detail.%s.%s" % (field, value))
    if text:
        print(text)
PY
}

# 图：存在 + 有效帧 + 尺寸
assert_image() { # <文件名> <期望 WxH>
  local f="$SHOTS/$1" stats unique nonblack size
  if [ ! -f "$f" ]; then bad "$1 图文件" "缺 $f"; return 1; fi
  ok "$1 图文件在（$(wc -c <"$f") 字节）"
  stats=$(python3 "$PNG_STATS" "$f" 2>&1 | tail -1)
  echo "  png_stats $1：$stats" | tee -a "$GATE_RESULT"
  unique=$(printf '%s' "$stats" | grep -oE 'unique=[0-9]+' | head -1 | cut -d= -f2)
  nonblack=$(printf '%s' "$stats" | grep -oE 'nonblack=[0-9.]+' | head -1 | cut -d= -f2)
  if awk -v u="${unique:-0}" 'BEGIN { exit !(u + 0 >= 800) }'; then
    ok "$1 不是黑帧" "unique=$unique nonblack=$nonblack"
  else
    bad "$1 像黑帧" "unique=$unique nonblack=$nonblack"
  fi
  # png_stats 的输出行形如 `<完整路径>  854x480  unique=…`：路径里也带 427x240 这种字样，
  # 所以按「整字段就是 宽x高」取，不用 grep -oE（第一次这么写会抓到文件名里的数字）
  size=$(printf '%s' "$stats" | awk '{for (i = 1; i <= NF; i++) if ($i ~ /^[0-9]+x[0-9]+$/) {print $i; exit}}')
  assert_eq "$1 画面尺寸" "$size" "$2"
}
# 两张图逐像素差分（只用仓库里的标准库解码器，云端没装 PIL）
assert_diff() { # <文件名A> <文件名B>
  local out ratio
  out=$(python3 - "$PNG_STATS" "$SHOTS/$1" "$SHOTS/$2" <<'PY'
import importlib.util, sys
spec = importlib.util.spec_from_file_location("png_stats", sys.argv[1])
mod = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mod)
_, _, a = mod._decode_png(sys.argv[2])
_, _, b = mod._decode_png(sys.argv[3])
total = min(len(a), len(b))
diff = sum(1 for pa, pb in zip(a, b) if max(abs(pa[0] - pb[0]), abs(pa[1] - pb[1]), abs(pa[2] - pb[2])) > 8)
print("%d/%d 像素不同 ratio=%.4f" % (diff, total, (diff / total) if total else 0))
PY
)
  echo "  DIFF $1 vs $2：$out" | tee -a "$GATE_RESULT"
  ratio=$(printf '%s' "$out" | grep -oE 'ratio=[0-9.]+' | cut -d= -f2)
  if awk -v r="${ratio:-0}" 'BEGIN { exit !(r + 0 > 0) }'; then
    ok "$1 与 $2 画面有差异（明细变了）" "$out"
  else
    bad "$1 与 $2 逐像素相同" "$out —— 明细没画出来或没跟上值"
  fi
}

FIELDS="worldSize startPopulation maxGameMinutes globalSpeed wildAiPolities godToolsEnabled"

echo "== 读数文件 ==" | tee -a "$GATE_RESULT"
if [ -s "$RESULT" ]; then ok "读数文件在（$(grep -c . "$RESULT") 行）"; else bad "读数文件" "缺或空：$RESULT"; fi

# ---------------------------------------------------------------- ⓪ 语言
echo "== ⓪ 四张图是中文客户端 ==" | tee -a "$GATE_RESULT"
# 明细文案本身是中文，中文比英文宽 ⇒ 溢出风险全在中文这一侧，所以验收图必须是中文。
# 语言取自 run/options.txt 的 lang 行（场景重启客户端前写进去的），不靠像素猜。
for VIEW in 01 03; do
  assert_eq "$VIEW 客户端语言" "$(lang_of "$VIEW")" "lang:zh_cn"
done

# ---------------------------------------------------------------- ① 四张图
echo "== ① 四张图 ==" | tee -a "$GATE_RESULT"
assert_image 01-setup-cards-427x240-default.png 854x480
assert_image 02-setup-cards-427x240-changed.png 854x480
assert_image 03-setup-cards-1536x864-default.png 1536x864
assert_image 04-setup-cards-1536x864-changed.png 1536x864

# ---------------------------------------------------------------- ②③④ 六卡卡头文案
# 游戏速度卡不挂明细：它的按钮就是 1x/2x/4x/8x，标题后面再贴一遍数值是重复（主人 2026-12-10 定）。
NO_DETAIL="globalSpeed"
for VIEW in 01 02 03 04; do
  echo "== ② 视图 $VIEW 六个卡头 ==" | tee -a "$GATE_RESULT"
  case "$VIEW" in 01|02) SUFFIX="427x240" ;; *) SUFFIX="1536x864" ;; esac
  case "$VIEW" in 01|03) KIND=default ;; *) KIND=changed ;; esac
  for f in $FIELDS; do
    t=$(text_line "${VIEW}t" "#title-$f")
    assert_nonempty "$VIEW $SUFFIX $KIND $f 标题文本" "$t"
    if [ "$f" = "$NO_DETAIL" ]; then
      # 明细节点整个不该在页面上：文本读不到 + 框也拿不到，两样都要对
      text_missing "${VIEW}d" "#detail-$f"
      d=$(box_line "${VIEW}b-$f" "#detail-$f")
      assert_eq "$VIEW $SUFFIX $KIND $f 不挂明细（没有框）" "$d" ""
      continue
    fi
    d=$(text_line "${VIEW}d" "#detail-$f")
    assert_nonempty "$VIEW $SUFFIX $KIND $f 明细文本" "$d"
    assert_re "$VIEW $SUFFIX $KIND $f 明细带括号" "$d" '^[（(].*[）)]$'
  done
done

echo "== ③ 四张视图的明细都来自语言文件（文案不是 Java 写死的） ==" | tee -a "$GATE_RESULT"
# 六卡各档的值（与 SetupPresets.CARDS 的预设一一对应）。**不**断言默认值是哪一个 ——
# 初始规则归 GameRules 管，默认值以后改了不该让这里变红；只断言页面上出现的明细一定
# 是某个档位的、来自语言文件的文案（中英任一语言）。默认档实际显示了哪个档位由读数的
# 「档位值」字段记下来，写报告时引用。
VALUES="worldSize:256:512:1024 startPopulation:10:20:40 maxGameMinutes:15:30:60:0 globalSpeed:1:2:4:8 wildAiPolities:0:3:6 godToolsEnabled:false:true"
field_values() { # <fieldKey> → 该字段各档（空格分隔）
  # VALUES 是「空格分隔的字段组、组内用冒号连档位」，所以先按空格拆成行再按字段取：
  # 直接在整行上用 awk -F: 的话，$1 只是整行第一个冒号前那一段，只有第一个字段能命中，
  # 而且 sub 只削掉第一个组，剩下的五个组全被当成档位带出来（本轮实测就是这么红的）。
  printf '%s\n' "$VALUES" | tr ' ' '\n' \
    | awk -F: -v f="$1" '$1==f { sub(/^[^:]*:/, ""); print }' | tr ':' ' '
}
detail_map() { # <fieldKey>：逐行 "value<TAB>语言文件译文"（两个语言都算）
  local vals
  vals=$(field_values "$1")
  python3 - "$LANGS" "$1" "$vals" <<'PY'
import json, os, sys
sys.stdout.reconfigure(newline="\n")  # 同 expect_detail：行尾统一 \n，别让 Windows 的 \r\n 干扰比对
langs, field, vals = sys.argv[1], sys.argv[2], sys.argv[3].split()
for value in vals:
    texts = set()
    for name in sorted(os.listdir(langs)):
        if not name.endswith(".json"):
            continue
        with open(os.path.join(langs, name), encoding="utf-8") as fh:
            text = json.load(fh).get("worldbox.hud.setup.detail.%s.%s" % (field, value))
        if text:
            texts.add(text)
    for text in sorted(texts):
        print("%s\t%s" % (value, text))
PY
}
assert_detail_from_lang() { # <视图> <fieldKey>
  local d map value
  d=$(text_line "${1}d" "#detail-$2")
  if [ -z "$d" ]; then bad "$1 $2 明细文本" "读数里没有 #detail-$2 的文本"; return; fi
  map=$(detail_map "$2")
  if printf '%s' "$map" | awk -F'\t' -v t="$d" '$2==t { found=1 } END { exit !found }'; then
    value=$(printf '%s' "$map" | awk -F'\t' -v t="$d" '$2==t { print $1; exit }')
    ok "$1 $2 明细来自语言文件" "$d（档位值 $value）"
  else
    bad "$1 $2 明细不来自语言文件" "$d"
  fi
}
for VIEW in 01 02 03 04; do
  for f in $FIELDS; do
    [ "$f" = "$NO_DETAIL" ] && continue   # 游戏速度卡没有明细，②已经断言过它不挂
    assert_detail_from_lang "$VIEW" "$f"
  done
done
echo "== ③ 改动档点的是哪一档，明细就变成哪一档（跟值实时变） ==" | tee -a "$GATE_RESULT"
# 场景点的是四张非地图锁卡：开局人口 10、这局打多久 0（不限时）、野外部落 6、上帝工具 关（默认档本来是开）。
# worldSize / worldSeed 是地图锁字段（开局后服务端拒改），场景不点、这里也不断言。
for VIEW in 02 04; do
  case "$VIEW" in 02) SUFFIX=427x240 ;; *) SUFFIX=1536x864 ;; esac
  assert_oneof "$VIEW $SUFFIX startPopulation=10 明细" "$(text_line "${VIEW}d" '#detail-startPopulation')" "$(expect_detail startPopulation 10)"
  assert_oneof "$VIEW $SUFFIX maxGameMinutes=0 明细" "$(text_line "${VIEW}d" '#detail-maxGameMinutes')" "$(expect_detail maxGameMinutes 0)"
  assert_oneof "$VIEW $SUFFIX wildAiPolities=6 明细" "$(text_line "${VIEW}d" '#detail-wildAiPolities')" "$(expect_detail wildAiPolities 6)"
  assert_oneof "$VIEW $SUFFIX godToolsEnabled=false 明细" "$(text_line "${VIEW}d" '#detail-godToolsEnabled')" "$(expect_detail godToolsEnabled false)"
done
echo "== ③ 默认档与改动档不同（四条点过的） ==" | tee -a "$GATE_RESULT"
for PAIR in "01 02 427x240" "03 04 1536x864"; do
  set -- $PAIR
  A=$1; B=$2; S=$3
  for f in startPopulation maxGameMinutes wildAiPolities godToolsEnabled; do
    assert_ne "$S $f 明细 默认档($A) vs 改动档($B)" "$(text_line "${A}d" "#detail-$f")" "$(text_line "${B}d" "#detail-$f")"
  done
done
echo "== ④ 没点的卡两档一致 ==" | tee -a "$GATE_RESULT"
for PAIR in "01 02 427x240" "03 04 1536x864"; do
  set -- $PAIR
  A=$1; B=$2; S=$3
  for f in worldSize; do
    assert_eq "$S $f 明细两档一致" "$(text_line "${A}d" "#detail-$f")" "$(text_line "${B}d" "#detail-$f")"
  done
  # 游戏速度两档都没有明细，再对一次（读数是空串，两边都得空）
  assert_eq "$S $NO_DETAIL 两档都不挂明细" "$(text_line "${A}d" "#detail-$NO_DETAIL")" "$(text_line "${B}d" "#detail-$NO_DETAIL")"
done

# ---------------------------------------------------------------- ⑤ 差分
echo "== ⑤ 改动前后画面有差异 ==" | tee -a "$GATE_RESULT"
assert_diff 01-setup-cards-427x240-default.png 02-setup-cards-427x240-changed.png
assert_diff 03-setup-cards-1536x864-default.png 04-setup-cards-1536x864-changed.png

# ---------------------------------------------------------------- ⑥ 不溢出
echo "== ⑥ 卡头不溢出、两档视口口径 ==" | tee -a "$GATE_RESULT"
# 视口口径 = 产品日志里设置页自己的 setup-viewport（hud.css 的 @media 判据看的就是它）
assert_eq "01 视口（9px 小档）" "$(viewport_line 01)" "vw=427 vh=240"
assert_eq "02 视口（9px 小档）" "$(viewport_line 02)" "vw=427 vh=240"
assert_eq "03 视口（13px 大档）" "$(viewport_line 03)" "vw=768 vh=432"
assert_eq "04 视口（13px 大档）" "$(viewport_line 04)" "vw=768 vh=432"
# 面板框整个在视口里，卡头（标题 + 4px gap + 明细）的实测宽不超过一张卡的可用宽 ⇒ 没有挤压相邻卡。
# 卡的可用宽按实测面板宽反算，不写死：面板内容宽 = 面板宽 - 2×padding - 2×border；
# 卡内容宽 = 面板内容宽 × 49%（.wb-card width:49%）- 卡左右 padding - 卡 border。
for VIEW in 01 02 03 04; do
  # CARD_PAD = .wb-card 的左右 padding 和（小档 padding:3px 4px ⇒ 8，大档 padding:6px 8px ⇒ 16）；
  # 再减 2 是卡的 border。小档与大档各按自己的 padding 扣，别共用一个 -8-2（那是小档的数，大档会算宽 8px）。
  case "$VIEW" in 01|02) VW=427; VH=240; PAD=6; CARD_PAD=8 ;; *) VW=768; VH=432; PAD=12; CARD_PAD=16 ;; esac
  panel=$(box_line "$VIEW" '#setup')
  if [ -z "$panel" ]; then bad "$VIEW 面板框" "读数里没有 #setup 的框"; continue; fi
  px=$(echo "$panel" | cut -d' ' -f1); py=$(echo "$panel" | cut -d' ' -f2)
  pw=$(echo "$panel" | cut -d' ' -f3); ph=$(echo "$panel" | cut -d' ' -f4)
  if awk -v x="$px" -v y="$py" -v w="$pw" -v h="$ph" -v vw="$VW" -v vh="$VH" \
      'BEGIN { exit !(x >= -0.5 && y >= -0.5 && x + w <= vw + 0.5 && y + h <= vh + 0.5) }'; then
    ok "$VIEW 面板在视口内" "$panel"
  else
    bad "$VIEW 面板出视口" "$panel viewport=${VW}x${VH}"
  fi
  right=$(awk -v x="$px" -v w="$pw" 'BEGIN { printf "%.1f", x + w }')
  cardw=$(awk -v w="$pw" -v pad="$PAD" -v cpad="$CARD_PAD" 'BEGIN { printf "%.2f", 0.49 * (w - 2 * pad - 2) - cpad - 2 }')
  echo "  $VIEW 面板宽 $pw → 一张卡的可用宽 $cardw（$([ "$PAD" = 6 ] && echo 9px档 || echo 13px档)）" | tee -a "$GATE_RESULT"
  worst=0
  worstbox=""
  for f in $FIELDS; do
    b=$(box_line "${VIEW}h-$f" "#title-$f")
    if [ -z "$b" ]; then bad "$VIEW $f 标题框" "读数里没有 #title-$f"; continue; fi
    bx=$(echo "$b" | cut -d' ' -f1); by=$(echo "$b" | cut -d' ' -f2)
    bw=$(echo "$b" | cut -d' ' -f3); bh=$(echo "$b" | cut -d' ' -f4)
    if [ "$f" = "$NO_DETAIL" ]; then
      # 只有标题：卡头宽就是标题宽
      if awk -v s="$bw" -v c="$cardw" 'BEGIN { exit !(s <= c + 0.5) }'; then
        ok "$VIEW $f 卡头塞得下（只有标题）" "标题 $bw ≤ $cardw"
      else
        bad "$VIEW $f 标题超宽" "标题 $bw > $cardw"
      fi
      bigger=$(awk -v a="$bw" -v b="$worst" 'BEGIN { print (a > b) ? 1 : 0 }')
      if [ "$bigger" = "1" ]; then worst=$bw; worstbox="$f"; fi
      continue
    fi
    d=$(box_line "${VIEW}b-$f" "#detail-$f")
    if [ -z "$d" ]; then bad "$VIEW $f 卡头框" "读数里缺（b=[$b] d=[$d]）"; continue; fi
    dx=$(echo "$d" | cut -d' ' -f1); dy=$(echo "$d" | cut -d' ' -f2)
    dw=$(echo "$d" | cut -d' ' -f3); dh=$(echo "$d" | cut -d' ' -f4)
    dend=$(awk -v x="$dx" -v w="$dw" 'BEGIN { printf "%.1f", x + w }')
    if awk -v a="$dend" -v r="$right" 'BEGIN { exit !(a <= r + 0.5) }'; then
      ok "$VIEW $f 明细在面板内" "明细右缘 $dend ≤ 面板右缘 $right"
    else
      bad "$VIEW $f 明细溢出面板" "明细右缘 $dend > 面板右缘 $right"
    fi
    # 卡头总宽 = 标题宽 + gap 4 + 明细宽；超了就会把邻卡挤掉或被 CSS 截成省略号
    head=$(awk -v a="$bw" -v b="$dw" 'BEGIN { printf "%.2f", a + 4 + b }')
    if awk -v s="$head" -v c="$cardw" 'BEGIN { exit !(s <= c + 0.5) }'; then
      ok "$VIEW $f 卡头塞得下" "标题 $bw + 4 + 明细 $dw = $head ≤ $cardw"
    else
      bad "$VIEW $f 卡头超宽" "标题 $bw + 4 + 明细 $dw = $head > $cardw"
    fi
    bigger=$(awk -v a="$head" -v b="$worst" 'BEGIN { print (a > b) ? 1 : 0 }')
    if [ "$bigger" = "1" ]; then worst=$head; worstbox="$f"; fi
    # 标题在明细左边（同一行基线），明细不能跑到下一行
    if awk -v bx="$bx" -v bw="$bw" -v dx="$dx" 'BEGIN { exit !(bx + bw <= dx + 0.6) }'; then
      ok "$VIEW $f 标题在明细左侧" "标题右缘 $(awk -v x="$bx" -v w="$bw" 'BEGIN{printf "%.1f", x+w}') ≤ 明细左缘 $dx"
    else
      bad "$VIEW $f 标题与明细位置异常" "标题 x=$bx w=$bw，明细 x=$dx"
    fi
    # 底边对齐：主人要的是明细**底边**贴住标题底边（不是基线、不是居中）。
    # 顶边也可以歪——AUI 对「文字住在 <translation> 子元素里」的标题算不出真基线，
    # 靠 baseline 对齐会差 2px，所以卡头钉的是 flex-end。
    bottom_gap=$(awk -v a="$by" -v ah="$bh" -v b="$dy" -v bh="$dh" 'BEGIN { d = (a + ah) - (b + bh); if (d < 0) d = -d; printf "%.1f", d }')
    if awk -v g="$bottom_gap" 'BEGIN { exit !(g + 0 <= 1) }'; then
      ok "$VIEW $f 明细与标题底边对齐" "标题底 $(awk -v y="$by" -v h="$bh" 'BEGIN{printf "%.1f", y+h}') / 明细底 $(awk -v y="$dy" -v h="$dh" 'BEGIN{printf "%.1f", y+h}') 差 $bottom_gap ≤ 1"
    else
      bad "$VIEW $f 明细没和标题底边对齐" "底边差 $bottom_gap > 1（标题 y=$by h=$bh，明细 y=$dy h=$dh）"
    fi
    # 明细字高必须**严格小于**标题：字号矮一档（9→8 / 13→12）才能看出是注解，
    # 也不会因为底边对齐把卡头行高撑起来。相等（旧版同字号）同样算红。
    if awk -v a="$dh" -v b="$bh" 'BEGIN { exit !(a + 0 < b + 0) }'; then
      ok "$VIEW $f 明细字高严格小于标题" "明细 $dh < 标题 $bh"
    else
      bad "$VIEW $f 明细字高没有严格小于标题" "明细 $dh ≥ 标题 $bh（明细应该矮一档）"
    fi
  done
  echo "  $VIEW 最宽的卡头：$worstbox 宽 $worst（可用 $cardw）" | tee -a "$GATE_RESULT"
done
# 明细被 CSS 截断会带省略号：出现「…」就说明宽度不够（这条比几何更狠，直接看文字）
for VIEW in 01 02 03 04; do
  for f in $FIELDS; do
    d=$(text_line "${VIEW}d" "#detail-$f")
    case "$d" in
      *…*|*...) bad "$VIEW $f 明细被截断" "$d（带省略号）" ;;
      "") ;;  # 空的上面已经报过
      *) ok "$VIEW $f 明细完整未截断" "$d" ;;
    esac
  done
done
# 明细框高度 = 一行（9px 档约 11~13，13px 档约 16~19）：折行会翻倍，翻倍就是溢出信号
for VIEW in 01 02 03 04; do
  case "$VIEW" in 01|02) MAXH=16 ;; *) MAXH=22 ;; esac
  for f in $FIELDS; do
    d=$(box_line "${VIEW}b-$f" "#detail-$f")
    [ -z "$d" ] && continue
    dh=$(echo "$d" | cut -d' ' -f4)
    if awk -v h="$dh" -v m="$MAXH" 'BEGIN { exit !(h + 0 <= m) }'; then
      ok "$VIEW $f 明细单行" "高 $dh ≤ $MAXH"
    else
      bad "$VIEW $f 明细折行了" "高 $dh > $MAXH"
    fi
  done
done

# ---------------------------------------------------------------- ⑦ 明细是灰的注解
# 颜色用**图上的像素**判，不认 CSS 声明：裁明细框那块，取亮于面板底的字形像素，
# 看饱和度（max(R,G,B) − min(R,G,B)）。灰注解 ≤ 24；黄色强调色约 180，一下就红。
# 每张图只解一次 PNG，五个字段一起过（纯 python 解码一张 1536×864 要几秒，别解二十次）。
VIEW_PNG() { case "$1" in
  01) echo 01-setup-cards-427x240-default.png ;;
  02) echo 02-setup-cards-427x240-changed.png ;;
  03) echo 03-setup-cards-1536x864-default.png ;;
  *)  echo 04-setup-cards-1536x864-changed.png ;;
esac; }
assert_details_grey() { # <view> <suffix>
  local v="$1" s="$2" f boxes png vw out line
  boxes=""
  for f in $FIELDS; do
    [ "$f" = "$NO_DETAIL" ] && continue
    boxes="$boxes|$f $(box_line "${v}b-$f" "#detail-$f")"
  done
  png="$SHOTS/$(VIEW_PNG "$v")"
  vw=$(viewport_line "$v" | grep -oE 'vw=[0-9]+' | cut -d= -f2)
  if [ ! -f "$png" ]; then bad "$v 明细灰度" "缺图 $png"; return; fi
  out=$(python3 - "$PNG_STATS" "$png" "$vw" "$boxes" <<'PY'
import importlib.util, sys
spec = importlib.util.spec_from_file_location("png_stats", sys.argv[1])
mod = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mod)
w, h, pixels = mod._decode_png(sys.argv[2])
vw = float(sys.argv[3])
scale = w / vw
# Windows 的 python 会把 \n 翻成 \r\n，行尾的 \r 会进到字段名里
for item in sys.argv[4].split("|"):
    item = item.strip()
    if not item:
        continue
    field, rest = item.split(" ", 1)
    field = field.rstrip("\r")
    if not rest.strip():
        print("%s 0 999 999 0" % field)   # 读数里没有这块的框：交给 bash 那边按 n=0 报红
        continue
    x, y, bw, bh = (float(v) for v in rest.split())
    x0 = max(0, int(round(x * scale))); y0 = max(0, int(round(y * scale)))
    x1 = min(w, int(round((x + bw) * scale))); y1 = min(h, int(round((y + bh) * scale)))
    sats = []
    yellow = 0
    for py in range(y0, y1):
        row = py * w
        for px in range(x0, x1):
            r, g, b = pixels[row + px][:3]
            if max(r, g, b) < 110:
                continue                      # 面板底色是暗的，只要字形像素
            sats.append(max(r, g, b) - min(r, g, b))
            if r > 200 and g > 170 and b < 120:
                yellow += 1
    if not sats:
        print("%s 0 999 999 0" % field)
        continue
    sats.sort()
    p90 = sats[int(len(sats) * 0.9) - 1] if len(sats) > 10 else sats[-1]
    print("%s %d %d %d %d" % (field, len(sats), p90, sats[-1], yellow))
PY
)
  while IFS=' ' read -r f n p90 mx yellow; do
    [ -z "$f" ] && continue
    if [ "${n:-0}" -lt 50 ]; then
      bad "$v $s $f 明细是灰的" "明细框里没采到字形像素（n=$n），判据没意义"
    elif awk -v a="$p90" 'BEGIN { exit !(a + 0 <= 24) }'; then
      ok "$v $s $f 明细是灰的" "字形像素 $n 个，饱和度 p90=$p90 max=$mx 黄像素=$yellow"
    else
      bad "$v $s $f 明细太艳" "饱和度 p90=$p90（上限 24）、max=$mx、黄像素=$yellow —— 黄字又回来了？"
    fi
    if [ "${yellow:-0}" -gt 0 ]; then bad "$v $s $f 明细含黄色像素" "$yellow 个像素是黄/橙色的"; fi
  done <<<"$(printf '%s' "$out" | tr -d '\r')"
}
for VIEW in 01 02 03 04; do
  echo "== ⑦ 视图 $VIEW 明细是灰色注解（取图上的像素判） ==" | tee -a "$GATE_RESULT"
  case "$VIEW" in 01|02) S=427x240 ;; *) S=1536x864 ;; esac
  assert_details_grey "$VIEW" "$S"
# ---------------------------------------------------------------- ⑧ 状态行
echo "== ⑧ 状态行写人话，不许漏机器写法 ==" | tee -a "$GATE_RESULT"
# 场景每次改动最后点的是「上帝工具=关」（默认档本来就是开，关了改动档两档才不相等），所以这条消息应当正好是这个样子。
for VIEW in 02 04; do
  msg=$(text_line "${VIEW}m" '#ui-msg')
  assert_nonempty "$VIEW 状态行文本" "$msg"
  assert_re "$VIEW 状态行写的是上帝工具" "$msg" '已改：上帝工具 = 关'
  if printf '%s' "$msg" | grep -qE '[a-z][A-Z]'; then
    bad "$VIEW 状态行漏了驼峰字段名" "$msg（匹配 [a-z][A-Z]）"
  else
    ok "$VIEW 状态行没有驼峰字段名" "$msg"
  fi
  if printf '%s' "$msg" | grep -qE '\b(true|false)\b'; then
    bad "$VIEW 状态行漏了布尔字面量" "$msg"
  else
    ok "$VIEW 状态行没有 true/false" "$msg"
  fi
  done
done
echo "== 汇总 ==" | tee -a "$GATE_RESULT"
{
  echo '```'
  cat "$GATE_RESULT"
  echo '```'
} | tee "$OUT/setup-cards-gate-summary.md"
# 只在 GitHub Actions 里追加摘要（本机跑没有这个变量，别把 stderr 弄脏）
if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
  cat "$OUT/setup-cards-gate-summary.md" >>"$GITHUB_STEP_SUMMARY"
fi
echo "结论：PASS $PASS 条、FAIL $FAIL 条、SKIP $SKIP 条（实得/期望都在断言行里）"
if [ "$FAIL" -gt 0 ]; then exit 1; fi
exit 0
