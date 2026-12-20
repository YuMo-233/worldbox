#!/usr/bin/env bash
# Item 416 门禁：王座栏 / 联盟图例收成一行 + hover 展开（≤150ms）+ 减少动效回退。
# 判据：S 静态（页面 / 样式 / 展开逻辑 / 图例 3 行 +N / 语言键 / UI 版本 / 单测）
#       F 探针读数（王座收起一行、hover 展开明细、图例「+N」、hover 展开溢出区）——仅云端有读数时跑
#       D DOM 框（#throne-detail / .wb-legend-extra 展开高度）
#       E 图证据（王座收起 / 展开、图例「+N」/ 展开）
# 用法：bash ci/visual/scenario/worldbox/item416-collapse-gate.sh [readings.txt]
# 只跑静态：不传 readings 且无 VB_OUT_DIR 读数时，F/D/E 记 SKIP，verdict 只看 S。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../.." && pwd)"
RESULT="${1:-${VB_OUT_DIR:-$REPO/build}/item416-collapse-readings.txt}"
SHOT_DIR="${VB_SHOT_DIR:-$REPO/docs/debug_shots/cloud-item416}"
ROYAL_HTML="$REPO/src/main/resources/worldbox/pages/hud/royal.html"
HUD_CSS="$REPO/src/main/resources/worldbox/pages/hud/hud.css"
AUHUD_JAVA="$REPO/src/main/java/com/yumo233/worldbox/client/ui/AuiHud.java"
ROYAL_JAVA="$REPO/src/main/java/com/yumo233/worldbox/client/ui/RoyalHud.java"
MAP_JAVA="$REPO/src/main/java/com/yumo233/worldbox/client/ui/MapLayerHud.java"
REVEAL_JAVA="$REPO/src/main/java/com/yumo233/worldbox/client/ui/HudReveal.java"
REVEAL_TEST="$REPO/src/test/java/com/yumo233/worldbox/client/ui/Item416RevealTest.java"
ZH="$REPO/src/main/resources/assets/worldbox/lang/zh_cn.json"
EN="$REPO/src/main/resources/assets/worldbox/lang/en_us.json"
HUDRES="$REPO/src/main/java/com/yumo233/worldbox/client/ui/HudResources.java"

PASS_N=0; FAIL_N=0; SKIP_N=0
ok()   { PASS_N=$((PASS_N + 1)); echo "  PASS $*"; }
bad()  { FAIL_N=$((FAIL_N + 1)); echo "  FAIL $*"; }
skip() { SKIP_N=$((SKIP_N + 1)); echo "  SKIP $*"; }
field() { printf "%s\n" "$1" | tr " " "\n" | sed -n "s/^$2=//p" | head -1; }
line_of() { grep -aF "$1" "$RESULT" | head -1; }

echo "=========== Item 416 门禁：王座栏 / 联盟图例收成一行 + hover 展开 ==========="

echo "== S 静态：页面结构 / 展开逻辑 / 图例 3 行 +N / 语言键 / UI 版本 / 单测 =="
# S1 页面：王座拆成「常驻一行 + hover 明细」，原有 id 一个不少
for id in throne-line throne-detail throne-title throne-nation throne-era throne-reign throne-troops throne-food throne-mood; do
    grep -q "id=\"$id\"" "$ROYAL_HTML" || bad "royal.html 缺 #$id"
done
if grep -q 'id="throne-line"' "$ROYAL_HTML" && grep -q 'id="throne-detail"' "$ROYAL_HTML" && \
   grep -q 'throne-title' "$ROYAL_HTML" && grep -q 'throne-troops' "$ROYAL_HTML"; then
    ok "royal.html 王座拆成常驻行（throne-line）+ hover 明细（throne-detail），原 id 全保留"
else bad "royal.html 王座结构不对"; fi
# S2 样式：明细 / 溢出区默认高度压 0（不 display:none），数字仍在 DOM 里可读
DETAIL=$(awk '/\.wb-throne-detail \{/{flag=1} flag{print} flag&&/\}/{exit}' "$HUD_CSS")
EXTRA=$(awk '/\.wb-legend-extra \{/{flag=1} flag{print} flag&&/\}/{exit}' "$HUD_CSS")
if printf "%s" "$DETAIL" | grep -q "height: 0" && printf "%s" "$DETAIL" | grep -q "overflow: hidden" && printf "%s" "$DETAIL" | grep -q "opacity: 0"; then
    ok ".wb-throne-detail 默认 height:0 + overflow:hidden + opacity:0（数字留 DOM，item373 回读不受影响）"
else bad ".wb-throne-detail 收起态样式不对"; fi
if printf "%s" "$EXTRA" | grep -q "height: 0" && printf "%s" "$EXTRA" | grep -q "overflow: hidden" && grep -q '\.wb-legend-more' "$HUD_CSS"; then
    ok ".wb-legend-extra 收起态 height:0 + overflow:hidden，且有 .wb-legend-more（+N）"
else bad ".wb-legend-extra / .wb-legend-more 样式不对"; fi
# S3 AuiHud：hover 展开复用状态条的指针 / 命中 / 减少动效口径
if grep -q "static boolean hudMotionEnabled()" "$AUHUD_JAVA" && grep -q "static double\[\] pointerGui()" "$AUHUD_JAVA" && grep -q "static boolean insideRectFor" "$AUHUD_JAVA"; then
    ok "AuiHud 暴露 hudMotionEnabled / pointerGui / insideRectFor（与状态条同一套口径）"
else bad "AuiHud 缺 hover 展开复用入口"; fi
# S4 RoyalHud：王座展开接 HudReveal + 减少动效开关
if grep -q "THRONE_REVEAL" "$ROYAL_JAVA" && grep -q "updateThroneReveal" "$ROYAL_JAVA" && \
   grep -q "paintThroneDetail" "$ROYAL_JAVA" && grep -q "hudMotionEnabled" "$ROYAL_JAVA"; then
    ok "RoyalHud 王座 hover 展开走 HudReveal，减少动效走 hudMotionEnabled"
else bad "RoyalHud 没接 HudReveal / 减少动效"; fi
# S5 MapLayerHud：图例默认 3 行 + 「+N」+ 展开接 HudReveal
if grep -q "LEGEND_VISIBLE_ROWS = 3" "$MAP_JAVA" && grep -q "appendRowsCapped" "$MAP_JAVA" && \
   grep -q "updateLegendReveal" "$MAP_JAVA" && grep -q "worldbox.maplayer.legend.more" "$MAP_JAVA" && \
   grep -q "LEGEND_REVEAL" "$MAP_JAVA"; then
    ok "MapLayerHud 图例默认 3 行（LEGEND_VISIBLE_ROWS=3）+ 「+N」+ hover 展开走 HudReveal"
else bad "MapLayerHud 图例收行 / +N / 展开不对"; fi
# S6 展开时长红线：HudReveal.DURATION_MS ≤150，且单测钉住
DUR=$(grep -oE "DURATION_MS = [0-9]+L" "$REVEAL_JAVA" | head -1 | grep -oE "[0-9]+")
if [ -n "${DUR:-}" ] && [ "$DUR" -le 150 ]; then
    ok "HudReveal.DURATION_MS=${DUR}ms ≤150ms 红线"
else bad "HudReveal.DURATION_MS 超 150ms 或缺失（${DUR:-空}）"; fi
if [ -f "$REVEAL_TEST" ] && grep -q "DURATION_MS <= 150L" "$REVEAL_TEST" && grep -q "reduced_motion_snaps" "$REVEAL_TEST"; then
    ok "Item416RevealTest 单测钉住 ≤150ms 与减少动效直达终态"
else bad "Item416RevealTest 缺时长 / 回退断言"; fi
# S7 语言键中英双侧都在
if grep -q '"worldbox.maplayer.legend.more"' "$ZH" && grep -q '"worldbox.maplayer.legend.more"' "$EN"; then
    ok "worldbox.maplayer.legend.more 中英双侧都在（LangKeysTest 同源）"
else bad "worldbox.maplayer.legend.more 缺某一侧语言文件"; fi
# S8 UI 版本手工升版
UIV=$(grep -oE 'UI_VERSION = "[0-9]+"' "$HUDRES" | grep -oE '[0-9]+')
if [ -n "${UIV:-}" ] && [ "$UIV" -ge 31 ]; then
    ok "UI_VERSION=$UIV ≥31（Item 416 手工升版）"
else bad "UI_VERSION 未升版（${UIV:-空}）"; fi

# ---- 云端探针读数 / DOM 框 / 图证据（有输入才跑）----
if [ -s "$RESULT" ]; then
    echo "== F 探针读数（$RESULT）=="
    TC=$(line_of "throne collapsed box")
    if [ -n "$TC" ]; then
        h=$(field "$TC" h); [ -n "$h" ] && [ "$h" -ge 18 ] && ok "王座收起态整块 h=${h} ≥18（item373 门禁兼容）" || bad "王座收起态太矮 h=${h:-空}"
    else skip "无王座收起读数"; fi
    TD=$(line_of "throne detail collapsed height")
    if [ -n "$TD" ]; then
        h=$(field "$TD" h); [ -n "$h" ] && [ "$h" -le 2 ] && ok "王座明细收起态高度≈0（h=${h}）" || bad "王座明细收起态没压下去 h=${h:-空}"
    else skip "无王座明细收起读数"; fi
    TE=$(line_of "throne detail expanded height")
    if [ -n "$TE" ]; then
        h=$(field "$TE" h); [ -n "$h" ] && [ "$h" -gt 2 ] && ok "王座明细 hover 展开高度=${h} >0" || bad "王座明细 hover 没展开 h=${h:-空}"
    else skip "无王座明细展开读数"; fi
    LM=$(line_of "legend more text")
    if [ -n "$LM" ]; then
        txt=$(field "$LM" text); printf "%s" "$txt" | grep -qE "^\+?[0-9]+" && ok "图例「+N」可读：$txt" || bad "图例 +N 文本不对：$txt"
    else skip "无图例 +N 读数"; fi
    LE=$(line_of "legend expanded height")
    if [ -n "$LE" ]; then
        h=$(field "$LE" h); [ -n "$h" ] && [ "$h" -gt 2 ] && ok "图例溢出区 hover 展开高度=${h} >0" || bad "图例溢出区没展开 h=${h:-空}"
    else skip "无图例展开读数"; fi
else
    echo "== F/D/E 云端读数：无输入，记 SKIP（只跑静态 S）=="
    skip "云端读数未提供（本地静态门禁）"
fi

echo ""
echo "判据汇总：PASS $PASS_N / FAIL $FAIL_N / SKIP $SKIP_N"
# 有云端读数时要求 S + F 全过（15 条）；只跑静态 S 时 10 条即可。
if [ -s "$RESULT" ]; then NEED=15; else NEED=10; fi
if [ "$FAIL_N" -eq 0 ] && [ "$PASS_N" -ge "$NEED" ]; then
    echo "verdict=PASS"
    exit 0
fi
echo "verdict=FAIL"
exit 1
