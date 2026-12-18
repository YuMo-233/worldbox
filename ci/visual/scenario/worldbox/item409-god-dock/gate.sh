#!/usr/bin/env bash
# Item 409：上帝面板底部收纳条 / 悬停弹出 / 固定 —— 视觉门禁。
# 判据：① 静态（DOM/CSS/常量/热键/减少动效/字数与焦点环）；② 默认收起（面板本体屏外，只露 128×24 小条）；
# ③ 悬停弹出（动效 80–150ms、≤200ms，面板回到视口内）；④ 固定后可移开仍展开、再点解除；
# ⑤ 接近预测（静止不触发、快速下移触发、移开/侧向路过不触发）；
# ⑥ 减少动效瞬切（instant=1 elapsed=0）；⑦ 键盘 P 聚焦 + 焦点激活固定；⑧ 三张状态图非黑。
set -uo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../../.." && pwd)"
SHOT_DIR="${VB_SHOT_DIR:-$REPO/docs/debug_shots/item409-god-dock}"
RESULT="${VB_OUT_DIR:-$REPO/build}/item409-god-dock-readings.txt"
case "${1:-}" in
    en_us | zh_cn) ;;
    *) [ -n "${1:-}" ] && [ -f "${1:-}" ] && RESULT="$1" ;;
esac

PASS_N=0; FAIL_N=0; SKIP_N=0
ok(){ PASS_N=$((PASS_N + 1)); echo "  [PASS] $*"; }
bad(){ FAIL_N=$((FAIL_N + 1)); echo "  [FAIL] $*"; }
skip(){ SKIP_N=$((SKIP_N + 1)); echo "  [SKIP] $*"; }
rv(){ awk -v k="$1" -v i="${2:-3}" '{ sub(/.*reading /, "reading "); if ($1=="reading" && $2==k) { print $i; exit } }' "$RESULT"; }
ge(){ awk -v v="${1:-x}" -v x="$2" 'BEGIN{exit !(v != "" && v+0 >= x+0)}'; }
le(){ awk -v v="${1:-x}" -v x="$2" 'BEGIN{exit !(v != "" && v+0 <= x+0)}'; }
has(){ [ "${1:-}" = "$2" ]; }

HTML="$REPO/src/main/resources/worldbox/pages/hud/god.html"
CSS="$REPO/src/main/resources/worldbox/pages/hud/hud.css"
ZH="$REPO/src/main/resources/assets/worldbox/lang/zh_cn.json"
EN="$REPO/src/main/resources/assets/worldbox/lang/en_us.json"
GD="$REPO/src/main/java/com/yumo233/worldbox/client/ui/GodDock.java"
GDT="$REPO/src/test/java/com/yumo233/worldbox/client/ui/GodDockTest.java"
GP="$REPO/src/main/java/com/yumo233/worldbox/client/ui/GodPanel.java"
SIH="$REPO/src/main/java/com/yumo233/worldbox/client/ui/SandboxInputHandler.java"
VC="$REPO/src/main/java/com/yumo233/worldbox/client/ViewCommands.java"
HR="$REPO/src/main/java/com/yumo233/worldbox/client/ui/HudResources.java"
STATS="${VB_LIB_DIR:-}/png_stats.py"
[ -f "$STATS" ] || STATS="$REPO/ci/visual/png_stats.py"

echo "== A 静态判据 =="
for f in "$HTML" "$CSS" "$GD" "$GDT" "$GP" "$SIH" "$VC" "$HR" "$ZH" "$EN"; do
    [ -f "$f" ] || bad "缺文件 $f"
done
grep -q 'id="god-pin"' "$HTML" && ok "god.html 有 #god-pin 固定钮" || bad "god.html 缺 #god-pin"
grep -q 'id="god-strip"' "$HTML" && grep -q 'wb-god-strip' "$HTML" && ok "god.html 有 #god-strip 收纳条" || bad "god.html 缺 #god-strip"
grep -q 'worldbox.god.pin.off' "$ZH" && grep -q 'worldbox.god.pin.on' "$ZH" && grep -q 'worldbox.god.strip.label' "$ZH" && ok "中文 lang 有 pin.off/on + strip.label" || bad "中文 lang 缺键"
grep -q 'worldbox.god.pin.off' "$EN" && grep -q 'worldbox.god.pin.on' "$EN" && grep -q 'worldbox.god.strip.label' "$EN" && ok "英文 lang 有 pin.off/on + strip.label" || bad "英文 lang 缺键"

seg(){ sed -n "/^$1 *{/,/^}/p" "$CSS"; }
if seg ".wb-god-strip" | grep -q 'width: 128px' && seg ".wb-god-strip" | grep -q 'height: 24px'; then ok ".wb-god-strip 尺寸 128×24 与 GodDock 对齐"; else bad ".wb-god-strip 尺寸不是 128×24"; fi
seg ".wb-god-strip" | grep -q 'font-size: var(--wb-font-body)' && ok "小条正文走 body(13px) token" || bad "小条正文不是 body token"
seg ".wb-god-strip" | grep -q 'pointer-events: none' && ok "小条不吃鼠标事件（命中由 Java 几何算）" || bad "小条缺 pointer-events:none"
seg ".wb-god-pin" | grep -q 'min-width: 28px' && ok "固定钮 min-width 28px（点击目标 ≥24）" || bad "固定钮缺 min-width:28px"
FOCUS_BLOCK=$(awk '/\.wb-god-pin\.wb-god-focus *\{/{f=1} f{print} f&&/^}/{exit}' "$CSS")
printf '%s\n' "$FOCUS_BLOCK" | grep -q 'outline: var(--wb-focus-ring)' && ok "焦点环用 --wb-focus-ring（2px accent-primary）" || bad "焦点环没接 --wb-focus-ring"
printf '%s\n' "$FOCUS_BLOCK" | grep -q 'border: 2px solid var(--wb-color-accent-primary)' && ok "焦点环有 2px 边框兜底" || bad "焦点环缺边框兜底"
if printf '%s\n' "$FOCUS_BLOCK" | grep -qi 'background'; then bad "焦点规则改了底色（§6 不许）"; else ok "焦点规则不改底色"; fi
grep -q '\.wb-god-pin\.wb-on' "$CSS" && ok "固定态有独立视觉类（配合文字变化）" || bad "缺固定态样式"

for pair in "STRIP_HEIGHT = 24.0" "HOT_ZONE_MULT = 3.0" "APPROACH_ZONE_MULT = 6.0" "APPROACH_MIN_VY = 180.0" "APPROACH_MAX_SLOPE = 1.0" "APPROACH_HORIZON_MS = 350.0" "OPEN_MS = 90" "CLOSE_MS = 80" "HARD_CAP_MS = 200"; do
    grep -q "$pair" "$GD" && ok "GodDock 常量 $pair" || bad "GodDock 缺常量 $pair"
done
grep -q 'predictsApproach' "$GD" && grep -q 'predictsApproach' "$GDT" && ok "接近预测有实现 + 单测" || bad "接近预测缺实现/单测"
TC=$(grep -c '@Test' "$GDT" || true)
[ "${TC:-0}" -ge 8 ] && ok "GodDockTest 有 $TC 条单测" || bad "GodDockTest 单测太少（$TC）"
grep -q 'predictsApproach' "$GDT" && grep -q 'HOT_ZONE_MULT' "$GDT" && ok "单测覆盖感应区与接近预测" || bad "单测缺感应区/接近预测覆盖"
grep -q 'UI_VERSION = "29"' "$HR" && ok "HudResources UI_VERSION 升到 29" || bad "HudResources 版本没升 29"
grep -q 'GodPanel.frame(' "$SIH" && ok "渲染帧钩子调用 GodPanel.frame" || bad "渲染帧钩子没调 GodPanel.frame"
grep -q 'GLFW_KEY_P' "$SIH" && grep -q 'toggleDockFocus' "$SIH" && ok "P 键绑定到 toggleDockFocus" || bad "P 键未绑定焦点"
grep -q 'GLFW_KEY_ENTER' "$SIH" && grep -q 'dockFocusActivate' "$SIH" && ok "Enter/空格绑定到焦点激活" || bad "Enter/空格未绑定焦点激活"
grep -q 'WORLDBOX_REDUCE_MOTION\|worldbox.reduceMotion' "$GP" && ok "减少动效支持环境/system property" || bad "减少动效缺环境/system property 读法"
grep -q '\[god-dock\] predict=1' "$GP" && grep -q '\[god-dock\] done state=' "$GP" && ok "GodPanel 打 [god-dock] 预测/完成日志" || bad "GodPanel 缺 [god-dock] 日志"
grep -q 'worldbox.god.pin.on' "$GP" && grep -q 'wb-god-focus' "$GP" && ok "固定钮文字+焦点类由 Java 同步" || bad "固定钮文案/焦点类没同步"
for cmd in godpin godmotion goddock godfocus godfocusact; do
    grep -q "literal(\"$cmd\")" "$VC" && ok "ViewCommands 注册 $cmd" || bad "ViewCommands 缺 $cmd"
done

echo "== B 默认收起（本体屏外、小条 128×24 贴底） =="
VW=$(rv viewport 3); VH=$(rv viewport 4)
[ "${VW:-}" = "640" ] && [ "${VH:-}" = "400" ] && ok "逻辑视口 640×400（1280×800 / guiScale 2）" || bad "视口读数异常：${VW:-}×${VH:-}"
has "$(rv docked_enabled)" "1" && ok "默认处于停靠模式（enabled=1）" || bad "默认没进停靠模式（enabled=$(rv docked_enabled)）"
has "$(rv docked_state)" "closed" && ok "默认状态 closed" || bad "默认状态不是 closed（$(rv docked_state)）"
le "$(rv docked_progress)" 0.001 && ok "默认 progress≈0（完全收起）" || bad "默认 progress 不是 0（$(rv docked_progress)）"
has "$(rv docked_pin)" "0" && ok "默认未固定（pin=0）" || bad "默认就固定了"
DRY=$(rv boxdocked_root 4); DRH=$(rv boxdocked_root 6)
if [ -n "${DRY:-}" ] && [ -n "${VH:-}" ] && [ "${DRY:-0}" -ge "$VH" ]; then ok "默认面板本体在视口下方（y=$DRY ≥ 视口高 $VH，屏外）"; else bad "默认面板本体没藏到屏外（y=${DRY:-?}，视口高 ${VH:-?}）"; fi
DW=$(rv boxdocked_strip 5); DH=$(rv boxdocked_strip 6); DY=$(rv boxdocked_strip 4)
has "$DW" "128" && has "$DH" "24" && ok "默认小条实际盒 128×24" || bad "小条实际盒不是 128×24（${DW:-?}×${DH:-?}）"
if [ -n "${DY:-}" ] && [ -n "${DH:-}" ] && [ -n "${VH:-}" ] && [ $((DY + DH)) -le "$VH" ] && [ "$DY" -ge $((VH - 40)) ]; then ok "小条贴底显示（y=$DY 高 $DH，视口底 $VH）"; else bad "小条没贴底（y=${DY:-?} h=${DH:-?}）"; fi
has "$(rv strip_css_w)" "128" && has "$(rv strip_css_h)" "24" && ok "状态读数 strip=128×24" || bad "状态读数 strip 尺寸异常（$(rv strip_css_w)x$(rv strip_css_h)）"
HOT=$(rv hot_h); APPH=$(rv approach_h)
has "$HOT" "72" && ok "悬停感应区高 72 = 小条 24 的 3 倍" || bad "hover 感应区高不是 72（$HOT）"
has "$APPH" "144" && ok "接近感应区高 144 = 6 倍小条高（2 倍悬停区）" || bad "接近感应区高不是 144（$APPH）"
OPENMS=$(rv open_ms); CLOSEMS=$(rv close_ms); MAXMS=$(rv max_ms)
[ "${OPENMS:-0}" -ge 80 ] && [ "${OPENMS:-0}" -le 150 ] && ok "打开动效 ${OPENMS}ms 在 80–150ms" || bad "打开动效 ${OPENMS:-?}ms 不在 80–150"
[ "${CLOSEMS:-0}" -ge 80 ] && [ "${CLOSEMS:-0}" -le 150 ] && ok "收起动效 ${CLOSEMS}ms 在 80–150ms" || bad "收起动效 ${CLOSEMS:-?}ms 不在 80–150"
le "${MAXMS:-999}" 200 && ok "动效硬上限 ≤200ms（${MAXMS}ms）" || bad "动效硬上限 >200ms（${MAXMS:-?}）"

echo "== C 悬停弹出 =="
has "$(rv hover_state)" "open" && ok "悬停后状态 open" || bad "悬停后状态不是 open（$(rv hover_state)）"
ge "$(rv hover_progress)" 0.999 && ok "悬停后 progress=1" || bad "悬停后 progress 没到 1（$(rv hover_progress)）"
has "$(rv hover_reason)" "hover" && ok "打开原因 reason=hover" || bad "打开原因不是 hover（$(rv hover_reason)）"
HE=$(rv hover_elapsed); HD=$(rv hover_duration)
le "$HE" 200 && ge "$HE" 80 && ok "悬停打开实测耗时 ${HE}ms（80–200）" || bad "悬停打开耗时越界（${HE:-?}ms）"
[ "${HD:-0}" -ge 80 ] && [ "${HD:-0}" -le 150 ] && ok "悬停打开配置时长 ${HD}ms（80–150）" || bad "悬停打开配置时长异常（${HD:-?}ms）"
has "$(rv hover_instant)" "0" && ok "正常动效非瞬切（instant=0）" || bad "正常动效被当成瞬切"
HY=$(rv boxhover_root 4); HH=$(rv boxhover_root 6); HX=$(rv boxhover_root 3); HW=$(rv boxhover_root 5)
if [ -n "${HY:-}" ] && [ -n "${HH:-}" ] && [ -n "${VH:-}" ] && [ "$HY" -ge 0 ] && [ $((HY + HH)) -le "$VH" ] && [ "$HH" -gt 0 ]; then ok "悬停后面板在视口内可见（y=$HY h=$HH）"; else bad "悬停后面板不在视口内（y=${HY:-?} h=${HH:-?}）"; fi
if [ -n "${HX:-}" ] && [ -n "${HW:-}" ] && [ "$HX" -ge 0 ] && [ $((HX + HW)) -le "${VW:-640}" ]; then ok "悬停后面板横向不越界（x=$HX w=$HW）"; else bad "悬停后面板横向越界（x=${HX:-?} w=${HW:-?}）"; fi

echo "== D 固定 / 移开仍展开 / 再点解除 =="
PW=$(rv pin_w); PH=$(rv pin_h)
[ "${PW:-0}" -ge 24 ] && [ "${PH:-0}" -ge 24 ] && ok "固定钮点击目标 ${PW:-?}×${PH:-?}（≥24×24）" || bad "固定钮点击目标太小（${PW:-?}×${PH:-?}）"
has "$(rv pin_on_pin)" "1" && has "$(rv pin_on_state)" "open" && ok "点固定钮后 pin=1 且展开" || bad "点固定钮没钉住（pin=$(rv pin_on_pin) state=$(rv pin_on_state)）"
has "$(rv pinned_pin)" "1" && has "$(rv pinned_state)" "open" && ge "$(rv pinned_progress)" 0.999 && ok "指针移开后仍展开（pin=1 progress=1）" || bad "指针移开后没保持展开（pin=$(rv pinned_pin) state=$(rv pinned_state) progress=$(rv pinned_progress)）"
has "$(rv pinned_closed_events)" "0" && ok "指针移开后没有触发收起" || bad "指针移开后发生了收起事件（$(rv pinned_closed_events) 次）"
PYY=$(rv boxpinned_root 4); PHH=$(rv boxpinned_root 6)
if [ -n "${PYY:-}" ] && [ -n "${PHH:-}" ] && [ -n "${VH:-}" ] && [ "$PYY" -ge 0 ] && [ $((PYY + PHH)) -le "$VH" ] && [ "$PHH" -gt 0 ]; then ok "固定后面板本体仍在视口内（y=$PYY h=$PHH）"; else bad "固定后面板不在视口内（y=${PYY:-?} h=${PHH:-?}）"; fi
has "$(rv unpin_pin)" "0" && has "$(rv unpin_state)" "closed" && le "$(rv unpin_progress)" 0.001 && ok "再点固定钮解除并收回（pin=0 closed）" || bad "解除固定失败（pin=$(rv unpin_pin) state=$(rv unpin_state) progress=$(rv unpin_progress)）"
UY=$(rv boxunpin_root 4)
[ -n "${UY:-}" ] && [ -n "${VH:-}" ] && [ "$UY" -ge "$VH" ] && ok "解除后面板回到屏外（y=$UY）" || bad "解除后面板没回屏外（y=${UY:-?}）"

echo "== E 接近预测（快速下移触发；静止/移开/路过不触发） =="
has "$(rv static_state)" "closed" && le "$(rv static_progress)" 0.001 && ok "静止在接近区不触发（closed）" || bad "静止在接近区误触发（state=$(rv static_state) progress=$(rv static_progress)）"
has "$(rv approach_predict)" "1" && ok "快速下移命中 predictsApproach（predict=1）" || bad "快速下移没预测（predict=$(rv approach_predict)）"
has "$(rv approach_reason)" "approach" && ok "接近触发的原因 reason=approach" || bad "接近触发原因不是 approach（$(rv approach_reason)）"
has "$(rv approach_state)" "open" && ge "$(rv approach_progress)" 0.999 && ok "接近预测后提前展开" || bad "接近预测后没展开（state=$(rv approach_state) progress=$(rv approach_progress)）"
AE=$(rv approach_elapsed); AD=$(rv approach_duration)
le "$AE" 200 && ge "$AE" 80 && ok "接近弹出实测耗时 ${AE}ms（80–200）" || bad "接近弹出耗时越界（${AE:-?}ms）"
[ "${AD:-0}" -ge 80 ] && [ "${AD:-0}" -le 150 ] && ok "接近弹出配置时长 ${AD}ms（80–150）" || bad "接近弹出配置时长异常（${AD:-?}ms）"
has "$(rv approach_settle_state)" "closed" && ok "锁存过期后自动收回（closed）" || bad "锁存过期后没收回（$(rv approach_settle_state)）"
has "$(rv away_events)" "0" && has "$(rv away_state)" "closed" && ok "向上移开不触发（events=0 closed）" || bad "向上移开误触发（events=$(rv away_events) state=$(rv away_state)）"
has "$(rv pass_events)" "0" && has "$(rv pass_state)" "closed" && ok "侧向路过不触发（events=0 closed）" || bad "侧向路过误触发（events=$(rv pass_events) state=$(rv pass_state)）"

echo "== F 减少动效瞬切 =="
has "$(rv inst_open_instant)" "1" && has "$(rv inst_open_elapsed)" "0" && ok "减少动效打开瞬切（instant=1 elapsed=0ms）" || bad "减少动效打开不是瞬切（instant=$(rv inst_open_instant) elapsed=$(rv inst_open_elapsed)）"
has "$(rv inst_open_state)" "open" && ge "$(rv inst_open_progress)" 0.999 && ok "减少动效打开立刻到位" || bad "减少动效打开没到位（$(rv inst_open_state) $(rv inst_open_progress)）"
has "$(rv inst_close_instant)" "1" && has "$(rv inst_close_elapsed)" "0" && ok "减少动效收起瞬切（instant=1 elapsed=0ms）" || bad "减少动效收起不是瞬切（instant=$(rv inst_close_instant) elapsed=$(rv inst_close_elapsed)）"
has "$(rv inst_close_state)" "closed" && le "$(rv inst_close_progress)" 0.001 && ok "减少动效收起立刻到位" || bad "减少动效收起没到位（$(rv inst_close_state) $(rv inst_close_progress)）"

echo "== G 键盘焦点 / 固定钮可操作 =="
has "$(rv key_p_focus)" "1" && ok "真按 P 切入固定钮焦点（focus=1）" || bad "按 P 没进入焦点（key_p_focus=$(rv key_p_focus)）"
has "$(rv focus_focus)" "1" && has "$(rv focus_state)" "open" && ge "$(rv focus_progress)" 0.999 && ok "焦点触发面板展开（focus=1 open）" || bad "焦点没展开面板（focus=$(rv focus_focus) state=$(rv focus_state) progress=$(rv focus_progress)）"
has "$(rv focus_act_pin)" "1" && has "$(rv focus_act_state)" "open" && ge "$(rv focus_act_progress)" 0.999 && ok "焦点激活切到固定（等价 Enter/空格，pin=1）" || bad "焦点激活失败（pin=$(rv focus_act_pin) state=$(rv focus_act_state)）"
has "$(rv final_state)" "closed" && le "$(rv final_progress)" 0.001 && has "$(rv final_pin)" "0" && has "$(rv final_focus)" "0" && ok "收尾恢复默认收起（closed pin=0 focus=0）" || bad "收尾状态异常（state=$(rv final_state) pin=$(rv final_pin) focus=$(rv final_focus)）"

echo "== H 图证据（3 状态整帧非黑 + 特写） =="
check_shot(){
    local name="$1" proves="$2" floor="$3" file size stats nb
    file="$SHOT_DIR/$name"
    if [ ! -f "$file" ]; then bad "$name 不存在"; return; fi
    size=$(stat -c%s "$file" 2>/dev/null || echo 0)
    if [ "$size" -lt "$floor" ]; then bad "$name 只有 ${size} 字节（门槛 ${floor}）"; return; fi
    stats=$(python3 "$STATS" "$file" 2>&1 || true)
    nb=$(printf '%s\n' "$stats" | sed -n 's/.*nonblack=\([0-9.]*\).*/\1/p')
    if [ -n "${nb:-}" ] && awk -v n="$nb" 'BEGIN{exit !(n+0 >= 0.05)}'; then
        ok "$name（${size} 字节，nonblack=$nb）证明：$proves"
    else
        bad "$name 非黑比例不足（nonblack=${nb:-?}; $(printf '%s' "$stats" | tail -c 120)）"
    fi
}
check_shot "01-docked-strip.png" "默认收起：屏上只露底部上帝面板小条" 50000
check_shot "02-hover-open.png" "悬停小条：面板本体弹出、可看见分类与能力格" 50000
check_shot "03-pinned-away.png" "钉住后指针移开：面板仍展开且固定钮显示已钉" 50000
check_shot "01b-docked-strip-closeup.png" "收起小条特写" 1000
check_shot "02b-hover-open-closeup.png" "悬停弹出面板特写" 1000
check_shot "03b-pinned-away-closeup.png" "钉住面板与固定钮特写" 1000
for pair in "shot01 1280 800" "shot02 1280 800" "shot03 1280 800"; do
    set -- $pair
    if has "$(rv "$1" 3)" "$2" && has "$(rv "$1" 4)" "$3"; then ok "截图 $1 尺寸 $2×$3"; else bad "截图 $1 尺寸异常（$(rv "$1" 3)x$(rv "$1" 4)）"; fi
done

echo "== 汇总：PASS=$PASS_N FAIL=$FAIL_N SKIP=$SKIP_N =="
[ "$FAIL_N" -eq 0 ]
