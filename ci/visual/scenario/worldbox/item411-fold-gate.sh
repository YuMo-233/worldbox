#!/usr/bin/env bash
# Item 411 门禁：选中面板 #selpanel 主次分层（默认收起核心 ≤5 行 + 可点「+N」展开全部行）。
# 判据：S 静态（面板行序 / 折叠逻辑 / 按钮 24x24 CSS / 动效回退）
#       F 探针读数（两档视口：默认收起 ≤5 行、点开后全部行不再折、再点收回、换选中记住展开态）
#       D DOM 框（#sel-more-city 命中区 ≥24x24）
#       E 图证据（两档各「默认收起」「点开」整帧 + 特写）
# 用法：bash ci/visual/scenario/worldbox/item411-fold-gate.sh [readings.txt]
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../.." && pwd)"
RESULT="${1:-${VB_OUT_DIR:-$REPO/build}/item411-fold-readings.txt}"
SHOT_DIR="${VB_SHOT_DIR:-$REPO/docs/debug_shots/cloud-item411}"
HUD_CSS="$REPO/src/main/resources/worldbox/pages/hud/hud.css"
PANEL_HTML="$REPO/src/main/resources/worldbox/pages/hud/panel.html"
AUHUD_JAVA="$REPO/src/main/java/com/yumo233/worldbox/client/ui/AuiHud.java"
SEL_JAVA="$REPO/src/main/java/com/yumo233/worldbox/client/ui/SelectionPanel.java"
FOLD_JAVA="$REPO/src/main/java/com/yumo233/worldbox/client/ui/SelectionFold.java"
FOLD_TEST="$REPO/src/test/java/com/yumo233/worldbox/client/ui/SelectionFoldTest.java"
INPUT_JAVA="$REPO/src/main/java/com/yumo233/worldbox/client/ui/SandboxInputHandler.java"

PASS_N=0; FAIL_N=0; SKIP_N=0
ok()   { PASS_N=$((PASS_N + 1)); echo "  PASS $*"; }
bad()  { FAIL_N=$((FAIL_N + 1)); echo "  FAIL $*"; }

if [ ! -s "$RESULT" ]; then
    echo "【致命】读数文件缺失或为空：$RESULT"
    echo "判据汇总：PASS 0 / FAIL 1 / SKIP 0"
    echo "verdict=FAIL"
    exit 1
fi

field() { # <line> <key> → value
    printf "%s\n" "$1" | tr " " "\n" | sed -n "s/^$2=//p" | head -1
}
line_of() { # <grep fix> → 第一条匹配行
    grep -aF "$1" "$RESULT" | head -1
}

echo "=========== Item 411 门禁：选中面板主次分层 ==========="
echo "读数文件：$RESULT（$(wc -l <"$RESULT") 行）"

echo "== S 静态：面板行序 / 折叠判定 / 按钮命中区 / 动效回退 =="
if [ -f "$FOLD_JAVA" ] && grep -q "KEEP_CITY = 5" "$FOLD_JAVA" && grep -q "KEEP_ARMY = 5" "$FOLD_JAVA" && grep -q "KEEP_CITY_SMALL = 4" "$FOLD_JAVA" && grep -q "KEEP_ARMY_SMALL = 3" "$FOLD_JAVA"; then
    ok "SelectionFold 保留数：常态城/军 5 行，小视口城 4 / 军 3"
else bad "SelectionFold 缺保留数常量"; fi
if [ -f "$FOLD_TEST" ] && grep -q "visibleForCity() <= 5" "$FOLD_TEST" && grep -q "expandedShowsEveryRow" "$FOLD_TEST"; then
    ok "SelectionFoldTest 单测覆盖：默认 ≤5 行 / 展开全可见 / 小视口 / 行数不足"
else bad "SelectionFoldTest 单测缺失"; fi
CITY_LINE=$(grep -n 'id="sel-row-city"' "$PANEL_HTML" | head -1 | cut -d: -f1)
TROOPS_LINE=$(grep -n 'id="sel-row-troops"' "$PANEL_HTML" | head -1 | cut -d: -f1)
FOOD_LINE=$(grep -n 'id="sel-row-food"' "$PANEL_HTML" | head -1 | cut -d: -f1)
WALLS_LINE=$(grep -n 'id="sel-row-walls"' "$PANEL_HTML" | head -1 | cut -d: -f1)
if [ -n "$CITY_LINE" ] && [ -n "$TROOPS_LINE" ] && [ -n "$FOOD_LINE" ] && [ -n "$WALLS_LINE" ] && [ "$CITY_LINE" -lt "$TROOPS_LINE" ] && [ "$TROOPS_LINE" -lt "$FOOD_LINE" ] && [ "$FOOD_LINE" -lt "$WALLS_LINE" ]; then
    ok "panel.html 行序：城市行 → 驻军行 → 粮食行（核心 5 行尾）→ 城墙行（默认折起）"
else bad "panel.html 核心行序不对（city=$CITY_LINE troops=$TROOPS_LINE food=$FOOD_LINE walls=$WALLS_LINE）"; fi
SELX_N=$(grep -c 'wb-selx' "$PANEL_HTML" || true)
if [ "${SELX_N:-0}" -ge 3 ] && grep -q 'id="sel-row-attack"' "$PANEL_HTML"; then
    ok "panel.html 折算三行挂 wb-selx（默认一起进 +N）"
else bad "panel.html 折算三行缺 wb-selx（命中 $SELX_N 处）"; fi
if grep -q "SelectionFold.of" "$AUHUD_JAVA" && grep -q 'markFolded(document, "wb-selx"' "$AUHUD_JAVA" && grep -q "refreshFold" "$AUHUD_JAVA" && grep -q "isFoldExpanded" "$AUHUD_JAVA"; then
    ok "AuiHud 按 SelectionFold 折叠三组并接会话展开态（refreshFold）"
else bad "AuiHud 没接 SelectionFold / 展开态"; fi
if grep -q "public static boolean handleFoldClick" "$SEL_JAVA" && grep -q "probeFold" "$SEL_JAVA" && grep -q "panel fold collapsed=" "$SEL_JAVA"; then
    ok "SelectionPanel 有 handleFoldClick（真实命中）与 probeFold 探针"
else bad "SelectionPanel 缺 handleFoldClick / probeFold"; fi
if grep -q "SelectionPanel.handleFoldClick" "$INPUT_JAVA"; then
    FCL=$(grep -n "SelectionPanel.handleFoldClick" "$INPUT_JAVA" | head -1 | cut -d: -f1)
    BDL=$(grep -n "SelectionPanel.beginDrag" "$INPUT_JAVA" | head -1 | cut -d: -f1)
    if [ -n "$FCL" ] && [ -n "$BDL" ] && [ "$FCL" -lt "$BDL" ]; then
        ok "SandboxInputHandler 先判「+N」按钮（第 $FCL 行）再判拖动把手（第 $BDL 行）"
    else bad "输入层顺序不对：fold=$FCL beginDrag=$BDL"; fi
else bad "SandboxInputHandler 没接 handleFoldClick"; fi
MORE_BLOCK=$(awk '/\.wb-sel-more \{/{flag=1} flag{print} flag&&/\}/{exit}' "$HUD_CSS")
if printf "%s" "$MORE_BLOCK" | grep -q "min-width: 24px" && printf "%s" "$MORE_BLOCK" | grep -q "min-height: 24px" && printf "%s" "$MORE_BLOCK" | grep -q "display: flex" && printf "%s" "$MORE_BLOCK" | grep -q "cursor: pointer"; then
    ok "hud.css .wb-sel-more：display:flex + min-width/min-height 24px + cursor:pointer（可点按钮）"
else bad "hud.css .wb-sel-more 不是 ≥24×24 的可点按钮：$MORE_BLOCK"; fi
if grep -q "prefers-reduced-motion" "$HUD_CSS" && grep -q "^\.wb-folded" "$HUD_CSS" && grep -q "body.wb-small-view .wb-folded" "$HUD_CSS" && grep -q "transition: background var(--wb-motion-fast)" "$HUD_CSS"; then
    ok "hud.css 常态折叠 .wb-folded 隐藏、动效走 --wb-motion-fast 且带 prefers-reduced-motion 回退"
else bad "hud.css 折叠隐藏 / 动效 token / 减少动效回退不全"; fi
if grep -q "body.wb-sel-expanded #selpanel" "$HUD_CSS" && grep -q -- "--wb-sel-open-h" "$HUD_CSS" && grep -q "wb-sel-expanded" "$AUHUD_JAVA" && grep -q -- "--wb-sel-open-h" "$AUHUD_JAVA"; then
    ok "展开态覆盖 max-height：body.wb-sel-expanded #selpanel + --wb-sel-open-h（AuiHud 按视口下发）"
else bad "展开态没有覆盖 #selpanel 的 max-height（缺少 wb-sel-expanded / --wb-sel-open-h）"; fi

echo "== F 探针读数（两档视口各四步） =="
for tag in 1920x1080 640x360; do
    LC=$(line_of "  $tag-collapsed fold ")
    LE=$(line_of "  $tag-expanded fold ")
    LM=$(line_of "  $tag-memory fold ")
    LR=$(line_of "  $tag-recollapsed fold ")
    KC=$(line_of "  $tag-expand click ")
    K2=$(line_of "  $tag-collapse click ")
    if [ -z "$LC" ]; then bad "$tag 缺少默认收起探针读数"; continue; fi
    C_COLL=$(field "$LC" collapsed)
    C_VIS=$(field "$LC" visible_rows)
    C_FC=$(field "$LC" folded_city)
    C_FX=$(field "$LC" folded_extra)
    C_BTN=$(field "$LC" button)
    C_BADGE=$(field "$LC" badge_text)
    C_PANEL=$(field "$LC" panel)
    C_PH=$(printf "%s" "$C_PANEL" | cut -dx -f2)
    if [ "$C_COLL" = "true" ]; then ok "$tag 默认收起：collapsed=true"; else bad "$tag 默认不是收起态（collapsed=$C_COLL）"; fi
    if [ "${C_VIS:-99}" -le 5 ] && [ "${C_VIS:-0}" -ge 1 ]; then ok "$tag 默认可见行 ≤5（visible_rows=$C_VIS）"; else bad "$tag 默认可见行不是 ≤5（visible_rows=$C_VIS）"; fi
    if [ "${C_FX:-0}" -ge 3 ] && [ "${C_FC:-0}" -ge 6 ]; then ok "$tag 默认收起折掉次要行（folded_city=$C_FC folded_extra=$C_FX，核心 5 行常显）"; else bad "$tag 折叠计数不对（folded_city=$C_FC folded_extra=$C_FX）"; fi
    if printf "%s" "$C_BADGE" | grep -qE "^\+[0-9]+$"; then ok "$tag 按钮是 +N 计数（badge_text=$C_BADGE）"; else bad "$tag 收起态按钮文案不是 +N（badge_text=$C_BADGE）"; fi
    BW=$(printf "%s" "$C_BTN" | cut -dx -f1)
    BH=$(printf "%s" "$C_BTN" | cut -dx -f2)
    if [ -n "$BW" ] && awk -v w="$BW" -v h="$BH" 'BEGIN{exit !(w+0 >= 24 && h+0 >= 24)}'; then
        ok "$tag 按钮命中区 ${BW}x${BH} ≥24x24"
    else bad "$tag 按钮命中区不足 24x24（button=$C_BTN）"; fi
    if [ -n "$LE" ]; then
        E_COLL=$(field "$LE" collapsed)
        E_VIS=$(field "$LE" visible_rows)
        E_FC=$(field "$LE" folded_city)
        E_FA=$(field "$LE" folded_army)
        E_FX=$(field "$LE" folded_extra)
        E_TOT=$(field "$LE" total_rows)
        if [ "$E_COLL" = "false" ] && [ "${E_FC:-1}" -eq 0 ] && [ "${E_FA:-1}" -eq 0 ] && [ "${E_FX:-1}" -eq 0 ]; then
            ok "$tag 点开后全部行不再折叠（folded=0/0/0，total_rows=$E_TOT）"
        else bad "$tag 点开后仍有行被折（collapsed=$E_COLL folded=$E_FC/$E_FA/$E_FX）"; fi
        if [ "${E_VIS:-0}" -gt "${C_VIS:-0}" ] && [ "${E_VIS:-0}" -eq 14 ]; then
            ok "$tag 点开后可见行 $C_VIS → $E_VIS（城 11 + 折算 3 = 14）"
        else bad "$tag 点开后可见行不对：$C_VIS → $E_VIS（应 14）"; fi
        E_PANEL=$(field "$LE" panel)
        E_PH=$(printf "%s" "$E_PANEL" | cut -dx -f2)
        if awk -v e="$E_PH" -v c="$C_PH" 'BEGIN{exit !(c+0 > 0 && e+0 >= 2*(c+0))}'; then
            ok "$tag 展开态 #selpanel 真的长开：box 高 ${C_PH} → ${E_PH}（≥2 倍，${E_PANEL}）"
        else bad "$tag 展开态 #selpanel 没长开：box 高 collapsed=${C_PH} expanded=${E_PH}（要求 expanded ≥ 2×collapsed）"; fi
        E_CONTENT=$(field "$LE" content_h)
        E_CLIENT=$(field "$LE" client_h)
        if awk -v s="$E_CONTENT" -v c="$E_CLIENT" 'BEGIN{exit !(c+0 >= 0 && s+0 <= c+1)}'; then
            ok "$tag 展开态 DOM 无溢出裁切：scrollHeight=${E_CONTENT} ≤ clientHeight=${E_CLIENT}+1"
        else bad "$tag 展开态 DOM 仍被裁切：scrollHeight=${E_CONTENT} > clientHeight=${E_CLIENT}+1"; fi
        E_LAST=$(field "$LE" last_row)
        E_INSIDE=$(field "$LE" last_inside)
        E_BOTTOM=$(field "$LE" last_bottom)
        E_VP=$(field "$LE" viewport_h)
        E_BOK=$(field "$LE" last_bottom_ok)
        if [ "$E_LAST" = "sel-row-report" ] && [ "$E_INSIDE" = "yes" ] && [ "$E_BOK" = "yes" ] && awk -v b="$E_BOTTOM" -v v="$E_VP" 'BEGIN{exit !(b+0 <= v+0 && b+0 > 0)}'; then
            ok "$tag 展开态最后一行 #$E_LAST 完全在 #selpanel 矩形内，底边 y=${E_BOTTOM} ≤ 视口高 ${E_VP}"
        else bad "$tag 展开态最后一行没完全可见：last_row=$E_LAST inside=$E_INSIDE bottom=$E_BOTTOM viewport=$E_VP bottom_ok=$E_BOK"; fi
    else bad "$tag 缺少点开后的探针读数"; fi
    if [ -n "$KC" ] && printf "%s" "$KC" | grep -q "hit=yes"; then ok "$tag 点「+N」走真实命中（$KC）"; else bad "$tag 点「+N」没命中真实包围盒（$KC）"; fi
    if [ -n "$LM" ] && [ "$(field "$LM" collapsed)" = "false" ]; then ok "$tag 换选中后仍是展开态（collapsed=false，会话内记忆）"; else bad "$tag 换选中后展开态丢了（$LM）"; fi
    if [ -n "$K2" ] && printf "%s" "$K2" | grep -q "hit=yes" && [ -n "$LR" ] && [ "$(field "$LR" collapsed)" = "true" ]; then ok "$tag 再点一下能收回（collapsed=true）"; else bad "$tag 再点收回失败（click=$K2 recollapsed=$LR）"; fi
done

echo "== D DOM 框（#sel-more-city 命中区实测） =="
for tag in 1920x1080 640x360; do
    B=$(line_of "  $tag-collapsed box #sel-more-city ")
    if [ -z "$B" ]; then bad "$tag 没量到 #sel-more-city 的 DOM 框"; continue; fi
    # 行格式：<tag>-collapsed box #sel-more-city x y w h
    vals=$(printf "%s" "$B" | sed "s/^.*#sel-more-city //")
    read -r bx by bw bh <<<"$vals"
    if [ -n "${bw:-}" ] && [ "${bw:-0}" -ge 24 ] && [ "${bh:-0}" -ge 24 ]; then
        ok "$tag #sel-more-city DOM 框 ${bw}x${bh}（${bx},${by}）≥24x24"
    else bad "$tag #sel-more-city DOM 框不足 24x24（$vals）"; fi
done

echo "== E 图证据 =="
check_shot() { # <name> <proves> <floor>
    local name="$1" proves="$2" floor="$3" file size
    file="$SHOT_DIR/$name"
    if [ ! -f "$file" ]; then bad "$name 不存在"; return; fi
    size=$(stat -c%s "$file" 2>/dev/null || echo 0)
    if [ "$size" -ge "$floor" ]; then ok "$name（${size} 字节）证明：$proves"; else bad "$name 只有 ${size} 字节（门槛 ${floor}）"; fi
}
check_shot "01-1920x1080-collapsed.png" "1920x1080 档默认收起：选中面板 4 行 + 右上角 +N 按钮" 40000
check_shot "02-1920x1080-expanded.png" "1920x1080 档点开：城 14 行全部可见（面板长开、无滚动条）" 40000
check_shot "03-640x360-collapsed.png" "640x360 档默认收起：选中面板 4 行 + +N 按钮" 40000
check_shot "04-640x360-expanded.png" "640x360 档点开：城 14 行全部可见（不出视口）" 40000
check_shot "01b-1920x1080-collapsed-closeup.png" "1920x1080 收起态特写：默认 4 行 + +N 按钮可点外观" 1500
check_shot "02b-1920x1080-expanded-closeup.png" "1920x1080 展开态特写：14 行全可见、无滚动条" 1500
check_shot "03b-640x360-collapsed-closeup.png" "640x360 收起态特写：默认 4 行" 1500
check_shot "04b-640x360-expanded-closeup.png" "640x360 展开态特写：14 行全可见、无滚动条" 1500

echo ""
echo "判据汇总：PASS $PASS_N / FAIL $FAIL_N / SKIP $SKIP_N"
if [ "$FAIL_N" -eq 0 ] && [ "$SKIP_N" -eq 0 ] && [ "$PASS_N" -ge 35 ]; then
    echo "verdict=PASS"
    exit 0
fi
echo "verdict=FAIL"
exit 1
