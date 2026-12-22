#!/usr/bin/env bash
# Item 415 门禁：减少动效回退（王座明细 hover 展开：正常 140ms 中间帧 vs 减少动效 0ms 直达终态）。
# 判据：S 静态（hud.css 令牌归零 / HudReveal snap / AuiHud motion 命令 + body 类 / 时长 ≤150 / 单测 + 静态探针）
#       F 读数（normal collapsed / mid / expanded，reduced hover / collapsed，body 类）
#       E 图证据（5 张帧在位）
# 用法：bash ci/visual/scenario/worldbox/item415-motion-gate.sh [readings.txt]
# 只跑静态：不传 readings 且无 VB_OUT_DIR 读数时，F/E 记 SKIP，verdict 只看 S。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../.." && pwd)"
RESULT="${1:-${VB_OUT_DIR:-$REPO/build}/item415-motion-readings.txt}"
SHOT_DIR="${VB_SHOT_DIR:-$REPO/docs/debug_shots/cloud-item415}"
HUD_CSS="$REPO/src/main/resources/worldbox/pages/hud/hud.css"
REVEAL_JAVA="$REPO/src/main/java/com/yumo233/worldbox/client/ui/HudReveal.java"
AUIHUD_JAVA="$REPO/src/main/java/com/yumo233/worldbox/client/ui/AuiHud.java"
REVEAL_TEST="$REPO/src/test/java/com/yumo233/worldbox/client/ui/HudMotionFallbackTest.java"
PROBE_MJS="$REPO/scripts/motion-mode-probe.mjs"

PASS_N=0; FAIL_N=0; SKIP_N=0
ok()   { PASS_N=$((PASS_N + 1)); echo "  PASS $*"; }
bad()  { FAIL_N=$((FAIL_N + 1)); echo "  FAIL $*"; }
skip() { SKIP_N=$((SKIP_N + 1)); echo "  SKIP $*"; }
field() { printf "%s\n" "$1" | tr " " "\n" | sed -n "s/^$2=//p" | head -1; }
line_of() { grep -aF "$1" "$RESULT" | head -1; }
data_of() { grep -aF "DATA $1=" "$RESULT" | head -1 | sed 's/^DATA [^=]*=//'; }

echo "=========== Item 415 门禁：减少动效回退（王座明细 hover 展开） ==========="

echo "== S 静态：CSS 令牌归零 / HudReveal snap / AuiHud 开关 / 时长 / 单测 =="
if grep -q '@media (prefers-reduced-motion: reduce)' "$HUD_CSS" && grep -q 'body.wb-reduce-motion' "$HUD_CSS" && \
   grep -A3 'body.wb-reduce-motion' "$HUD_CSS" | grep -q -- '--wb-motion-base: 0ms'; then
    ok "hud.css：prefers-reduced-motion 与 body.wb-reduce-motion 两个入口都归零 --wb-motion-* 令牌"
else bad "hud.css 缺减少动效入口或令牌未归零"; fi
if grep -q 'if (!motion)' "$REVEAL_JAVA" && grep -q 'snap(wantOpen)' "$REVEAL_JAVA"; then
    ok "HudReveal：motion 关闭时 snap(wantOpen) 直达终态"
else bad "HudReveal 缺 motion 关闭的 snap 回退"; fi
DUR="$(grep -oE 'DURATION_MS = [0-9]+L' "$REVEAL_JAVA" | head -1 | grep -oE '[0-9]+')"
if [ -n "${DUR:-}" ] && [ "$DUR" -le 150 ]; then ok "HudReveal.DURATION_MS=${DUR}ms ≤150ms"; else bad "HudReveal.DURATION_MS 超 150ms 或缺失（${DUR:-空}）"; fi
if grep -q 'Commands.literal("motion")' "$AUIHUD_JAVA" && grep -q 'wb-reduce-motion' "$AUIHUD_JAVA" && grep -q 'setHudMotion' "$AUIHUD_JAVA"; then
    ok "AuiHud：/worldbox ui motion on|off 命令 + body wb-reduce-motion 类同步在位"
else bad "AuiHud 缺 motion 命令或 body 类同步"; fi
if [ -f "$REVEAL_TEST" ] && [ -f "$PROBE_MJS" ]; then
    ok "HudMotionFallbackTest 与 scripts/motion-mode-probe.mjs 在位"
else bad "缺 HudMotionFallbackTest 或 motion-mode-probe.mjs"; fi

if [ -s "$RESULT" ]; then
    echo "== F 读数（$RESULT）=="
    NC="$(line_of 'normal collapsed')"
    NM="$(line_of 'normal mid')"
    NE="$(line_of 'normal expanded')"
    RH="$(line_of 'reduced hover')"
    RC="$(line_of 'reduced collapsed')"
    if [ -n "$NC" ]; then h=$(field "$NC" h); [ -n "$h" ] && [ "$h" -le 2 ] && ok "正常模式收起态高度=$h ≤2" || bad "正常模式收起态没压到 0（h=${h:-空}）"; else skip "无 normal collapsed 读数"; fi
    if [ -n "$NM" ] && [ -n "$NE" ]; then
        hm=$(field "$NM" h); he=$(field "$NE" h)
        if [ -n "$hm" ] && [ -n "$he" ] && [ "$hm" -gt 0 ] && [ "$hm" -lt "$he" ]; then
            ok "正常模式展开中高度=$hm 严格介于 0 与满态 $he 之间（有中间帧＝动效有过渡）"
        else bad "正常模式没有中间帧：mid=${hm:-空} expanded=${he:-空}"; fi
    else skip "缺 normal mid / normal expanded 读数"; fi
    if [ -n "$NE" ]; then h=$(field "$NE" h); [ -n "$h" ] && [ "$h" -gt 2 ] && ok "正常模式展开完成高度=$h >2" || bad "正常模式没展开到满态（h=${h:-空}）"; else skip "无 normal expanded 读数"; fi
    if [ -n "$RH" ] && [ -n "$NE" ]; then
        hr=$(field "$RH" h); he=$(field "$NE" h)
        if [ -n "$hr" ] && [ -n "$he" ] && [ "$hr" -ge "$he" ]; then
            ok "减少动效 hover（同一次 motionhold mid 请求）高度=$hr ≥ 满态 $he：直达终态，中间帧被忽略"
        else bad "减少动效 hover 仍出现中间高度（hover=${hr:-空} expanded=${he:-空}）"; fi
    else skip "缺 reduced hover / normal expanded 读数"; fi
    if [ -n "$RC" ]; then h=$(field "$RC" h); [ -n "$h" ] && [ "$h" -le 2 ] && ok "减少动效移开指针高度=$h ≤2（直达 0）" || bad "减少动效移开指针没归零（h=${h:-空}）"; else skip "无 reduced collapsed 读数"; fi
    BN="$(data_of body_class_normal)"; BR="$(data_of body_class_reduced)"
    if [ -z "$BN$BR" ]; then skip "无 body 类读数"; elif printf "%s" "$BN" | grep -q 'wb-reduce-motion'; then bad "正常模式 body 不应带 wb-reduce-motion（=$BN）"; elif printf "%s" "$BR" | grep -q 'wb-reduce-motion'; then ok "body 类：正常模式无 wb-reduce-motion，减少动效模式已挂"; else bad "减少动效模式 body 未挂 wb-reduce-motion（=$BR）"; fi
    echo "== E 图证据（$SHOT_DIR）=="
    for f in 01-normal-collapsed.png 02-normal-mid.png 03-normal-expanded.png 04-reduced-hover.png 05-reduced-collapsed.png; do
        if [ -f "$SHOT_DIR/$f" ]; then ok "帧在位：$f"; else bad "缺帧：$f"; fi
    done
else
    echo "== F/E 云端读数：无输入，记 SKIP（只跑静态 S）=="
    skip "云端读数未提供（本地静态门禁）"
fi

echo ""
echo "判据汇总：PASS $PASS_N / FAIL $FAIL_N / SKIP $SKIP_N"
if [ -s "$RESULT" ]; then NEED=14; else NEED=5; fi
if [ "$FAIL_N" -eq 0 ] && [ "$PASS_N" -ge "$NEED" ]; then
    echo "verdict=PASS"; exit 0
fi
echo "verdict=FAIL"; exit 1