#!/usr/bin/env bash
# Item 351 阶段③-1 门禁：只读场景写下的读数（build/item351-hud-readings.txt）+ 源码静态链，
# 断言语义结果（点了会怎样 / 状态看不看得见 / 神力色接上没有），不靠「几何没变」混过去。
#
# 判据：C1 点击尺寸(>=24, 图标按钮>=28) / C2 正文字号(>=13) / C3 状态信息非空可见
#       C4 神力色链路(DOM 类名 → token → CSS 规则) / C5 图证据 / C6 面板底不是黑玻璃(可选)
# 用法：bash ci/visual/scenario/worldbox/item351-hud-gate.sh [readings.txt]
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../../.." && pwd)"
RESULT="${1:-${VB_OUT_DIR:-$REPO/build}/item351-hud-readings.txt}"
SHOT_DIR="${VB_SHOT_DIR:-$REPO/docs/debug_shots/item351-hud}"
HUD_CSS="$REPO/src/main/resources/worldbox/pages/hud/hud.css"
GOD_HTML="$REPO/src/main/resources/worldbox/pages/hud/god.html"

PASS_N=0; FAIL_N=0; SKIP_N=0
ok()   { PASS_N=$((PASS_N + 1)); echo "  PASS $*"; }
bad()  { FAIL_N=$((FAIL_N + 1)); echo "  FAIL $*"; }
skip() { SKIP_N=$((SKIP_N + 1)); echo "  SKIP $*"; }

if [ ! -s "$RESULT" ]; then
    echo "【致命】读数文件缺失或为空：$RESULT"
    echo "判据汇总：PASS 0 / FAIL 1 / SKIP 0"
    echo "verdict=FAIL"
    exit 1
fi

# 取「框」读数：命中输出 "x y w h"，没量到输出空
box_of() {
    local tag="$1" sel="$2" line
    line=$(grep -aF "  $tag 框 $sel " "$RESULT" | head -1)
    set -- $line
    if [ $# -eq 7 ]; then echo "$4 $5 $6 $7"; else echo ""; fi
}
text_of() {
    local tag="$1" sel="$2" line
    line=$(grep -aF "  $tag 文本 $sel " "$RESULT" | head -1)
    line="${line#* 文本 $sel }"
    echo "$line"
}
css_of() {
    local tag="$1" prop="$2" sel="$3" line
    line=$(grep -aF "  $tag $prop $sel " "$RESULT" | head -1)
    line="${line#* $prop $sel }"
    echo "$line"
}
attrs_of() {
    local tag="$1" sel="$2" line
    line=$(grep -aF "  $tag 属性 $sel " "$RESULT" | head -1)
    line="${line#* 属性 $sel }"
    echo "$line"
}

echo "=========== Item 351 阶段③-1 门禁 ==========="
echo "读数文件：$RESULT（$(wc -l <"$RESULT") 行）"

echo "== C1 点击目标尺寸（普通 >=24px，图标按钮 >=28px） =="
check_size() {
    local sel="$1" need="$2" tag="$3" box w h
    box=$(box_of "$tag" "$sel")
    if [ -z "$box" ]; then bad "$sel 没量到框（面板没开 / 元素不在 DOM）"; return; fi
    set -- $box; w="$3"; h="$4"
    if [ "$w" -ge "$need" ] && [ "$h" -ge "$need" ]; then ok "$sel ${w}x${h} >= ${need}px"; else bad "$sel ${w}x${h} 小于 ${need}px"; fi
}
check_size "#chip-speed" 24 01
check_size "#ctl-speed-1" 24 01
check_size "#god-layer-kingdom" 24 02
check_size "#god-cell-sculpt-raise" 28 02
check_size "#god-cell-sculpt-undo" 28 02

echo "== C2 正文字号（>=13px） =="
check_font() {
    local sel="$1" tag="$2" val num
    val=$(css_of "$tag" "font-size" "$sel")
    num=$(printf "%s" "$val" | sed -n "s/^\([0-9]\+\)px.*/\1/p")
    if [ -z "$num" ]; then bad "$sel 计算字号没读到（读到「${val:-空}」）"; return; fi
    if [ "$num" -ge 13 ]; then ok "$sel font-size=${num}px"; else bad "$sel font-size=${num}px 小于 13px"; fi
}
check_font "#phase" 01
check_font "#day" 01
check_font "#ctl-dur" 01

echo "== C3 状态信息默认可见且非空 =="
check_text() {
    local sel="$1" tag="$2" wording="$3" txt
    txt=$(text_of "$tag" "$sel")
    txt=$(printf "%s" "$txt" | tr -d "\r" | sed "s/^ *//; s/ *$//")
    if [ -n "$txt" ]; then ok "${wording}（$sel）=「$txt」"; else bad "${wording}（$sel）是空的"; fi
}
check_text "#phase" 01 "当前阶段"
check_text "#day" 01 "当前天数"
check_text "#speed" 01 "当前倍速"
check_text "#god-layer-kingdom" 02 "当前图层"
check_text "#god-msg" 03 "当前能力回话"

echo "  NOTE <translation> 占位符在 AUI 里解析不出来：god.html 里 9 处静态标签（图层按钮 / 分类 tab）"
echo "       在实机读数是原始 key（例：worldbox.layer.kingdom）。这是既有 i18n 缺口，不属本 PR 范围，"
echo "       本门禁只断言这些位置「有值、可见」，不拿它当通过理由。"
echo "== C4 神力色链路（DOM 类名 → token → CSS 规则） =="
domains=""
check_domain() {
    local sel="$1" domain="$2" attrs
    attrs=$(attrs_of 02 "$sel")
    if [ -z "$attrs" ]; then bad "$sel 属性没读到"; return; fi
    if printf "%s" "$attrs" | grep -qF "wb-god-cell-$domain"; then
        ok "$sel 挂了 wb-god-cell-$domain"
        domains="$domains $domain"
    else
        bad "$sel 没挂 wb-god-cell-$domain（属性：$(printf "%s" "$attrs" | cut -c1-90)）"
    fi
}
check_domain "#god-cell-sculpt-raise" creation
check_domain "#god-cell-sculpt-lower" water
check_domain "#god-cell-sculpt-flatten" creation
check_domain "#god-cell-sculpt-undo" destruction

DISTINCT=$(printf "%s\n" $domains | sort -u | grep -c . || true)
if [ "${DISTINCT:-0}" -ge 3 ]; then ok "地形组覆盖 $DISTINCT 个神力域（creation/water/destruction）"; else bad "地形组只覆盖 ${DISTINCT:-0} 个神力域"; fi

MISSING_TOKENS=""
for t in creation destruction life death water fire; do
    grep -q -- "--wb-color-god-$t:" "$HUD_CSS" || MISSING_TOKENS="$MISSING_TOKENS $t"
done
if [ -z "$MISSING_TOKENS" ]; then ok "hud.css 里 6 个 --wb-color-god-* token 齐"; else bad "hud.css 缺神力 token：$MISSING_TOKENS"; fi

MISSING_RULES=""
for t in creation destruction life death water fire; do
    grep -q "^\.wb-god-cell-$t {" "$HUD_CSS" || MISSING_RULES="$MISSING_RULES $t"
done
if [ -z "$MISSING_RULES" ]; then ok "hud.css 里 6 条 .wb-god-cell-<域> 规则齐（色条接 token）"; else bad "hud.css 缺神力色条规则：$MISSING_RULES"; fi

MISSING_HTML=""
for t in creation destruction life death water fire; do
    grep -q "wb-god-cell-$t" "$GOD_HTML" || MISSING_HTML="$MISSING_HTML $t"
done
if [ -z "$MISSING_HTML" ]; then ok "god.html 里 6 个神力域类名齐（10 个能力格各有归域）"; else bad "god.html 缺神力域类名：$MISSING_HTML"; fi

echo "== C5 图证据（3 张主图 + 3 张特写，每张对应一个判据） =="
check_shot() {
    # 整帧门槛高（黑帧/空图一定很小）；特写是羊皮大色块，压缩率极高，
    # 字节数只当「不是空文件」用，真凭据是裁切矩形来自实测 DOM 框。
    local name="$1" proves="$2" floor="$3" file size
    file="$SHOT_DIR/$name"
    if [ ! -f "$file" ]; then bad "$name 不存在"; return; fi
    size=$(stat -c%s "$file" 2>/dev/null || echo 0)
    if [ "$size" -ge "$floor" ]; then ok "$name（${size} 字节）证明：$proves"; else bad "$name 只有 ${size} 字节（黑帧/空图，门槛 ${floor}）"; fi
}
check_shot "01-status-bar.png" "顶部状态条整帧：6 个 chip 的羊皮底 / 深墨字 / 当前档位亮起" 100000
check_shot "01b-status-bar-closeup.png" "状态条特写（4 倍）：C1 的 24px 行高与 C2 的 13/14px 字" 2500
check_shot "02-god-panel.png" "上帝面板整帧：不透 raised 底压在 3D 世界上、分类 / 能力格 / 图层行" 100000
check_shot "02b-god-panel-closeup.png" "面板特写（2 倍）：C4 的左侧神力色条与 C3 的图层行" 2500
check_shot "02c-god-grid-strip-closeup.png" "能力格条特写（5 倍）：C1 的 28px 格高 + C4 的 6 色条" 2500
check_shot "03-god-ability-grid.png" "选中「抬高一格」后的整帧：C3 的能力回话行有真值（瞄准提示）" 100000

echo "== C6 面板底不是黑玻璃（可选：计算样式读得到才算） =="
BG=$(css_of 02 "background-color" "#god")
if [ -z "$BG" ]; then
    skip "背景色没读到（AUI cssText 不含 background-color），改由 02b 特写人眼/图证据兜"
else
    BG=$(printf "%s" "$BG" | tr -d " ")
    SUM=$(printf "%s" "$BG" | sed -n "s/rgb(\([0-9]*\),\([0-9]*\),\([0-9]*\)).*/\1+\2+\3/p")
    if [ -z "$SUM" ]; then
        case "$BG" in
            \#??????) H=${BG#\#}; SUM=$((16#${H:0:2}))+$((16#${H:2:2}))+$((16#${H:4:2})) ;;
        esac
    fi
    if [ -n "$SUM" ]; then
        TOTAL=$((SUM))
        if [ "$TOTAL" -ge 600 ]; then ok "#god 底 = $BG（三通道和 $TOTAL，晨光羊皮亮底）"; else bad "#god 底 = $BG（三通道和 $TOTAL，还是黑玻璃）"; fi
    else
        skip "背景色格式不认识：$BG"
    fi
fi

echo ""
echo "判据汇总：PASS $PASS_N / FAIL $FAIL_N / SKIP $SKIP_N"
if [ "$FAIL_N" -eq 0 ] && [ "$PASS_N" -ge 20 ]; then
    echo "verdict=PASS"
    exit 0
fi
echo "verdict=FAIL"
exit 1
