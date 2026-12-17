#!/usr/bin/env bash
# Item 351 阶段③-1 云端场景：HUD 全局 token 落地后的两处重做 —— 顶部状态条 + 上帝面板（晨光羊皮 A 版）。
#
# 拍 3 张主图 + 3 张特写，同步把「门禁要用的读数」写进 build/item351-hud-readings.txt，
# 判据由 item351-hud-gate.sh 在客户端收掉之后离线跑（读文件，不看像素）。
#
# 固定 guiScale=1（逻辑 854×480）的理由：
#   1) hud.css 的 --wb-hud-font 在高度 <300 逻辑像素时才降到 12px，854×480 吃的是 13px 正文档；
#   2) 新尺寸（状态条 24px、能力格 28px）在 427×240 上会把面板顶进状态条，矮屏要单独收一档（阶段③-2）。
# 面板命中框由 Java 按 DOM 包围盒自己算，所以 tap 直接用 borderbox 中心（GUI 坐标 == 输入坐标）。
#
# $1 = 语言（visual.yml 的 lang，本场景认 zh_cn / en_us，起客户端前写进 options.txt）。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "${VB_LIB_DIR:-$HERE/../../../}/lib.sh"

LANG_IN="${1:-zh_cn}"
case "$LANG_IN" in en_us|zh_cn) CLIENT_LANG="$LANG_IN" ;; *) CLIENT_LANG="zh_cn" ;; esac
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item351-hud}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/item351-hud}"
RUN_DIR="${VB_RUN_DIR:-run}"
BUILD_DIR="${VB_OUT_DIR:-build}"
RESULT="$BUILD_DIR/item351-hud-readings.txt"
AUI_PY="$HERE/../../../aui_dom.py"
CROP_PY="$HERE/../../../crop_png.py"
OPTS="$RUN_DIR/options.txt"
mkdir -p "$OUT" "$BUILD_DIR"
: >"$RESULT"

note() { echo "$*" | tee -a "$RESULT"; }
srv() { local r; r=$(vb_server_cmd "$1"); note "> $1 => $r"; }
key() { local r; r=$(vb_post /api/input/key "{\"key\":\"$1\"}"); note "  key $1 返回=$r"; }

# 拍图 + 汇报字节数（空图直接记失败）
shot() {
    local file="$OUT/$1"
    vb_shot "$file"
    local size=$(stat -c%s "$file" 2>/dev/null || echo 0)
    note "  shot $1 ${size} 字节"
}

# 裁特写：rect 传 4 个数（x y w h），越界先夹进图里（crop_png 越界会直接报错）
crop() {
    local src="$1" dst="$2" x="$3" y="$4" w="$5" h="$6" scale="$7"
    [ "$w" -lt 8 ] && w=8
    [ "$h" -lt 8 ] && h=8
    [ "$x" -lt 0 ] && { w=$((w + x)); x=0; }
    [ "$y" -lt 0 ] && { h=$((h + y)); y=0; }
    [ $((x + w)) -gt 854 ] && w=$((854 - x))
    [ $((y + h)) -gt 480 ] && h=$((480 - y))
    note "  特写 $dst 裁 $x,$y,$w,$h ×$scale"
    python3 "$CROP_PY" --in "$OUT/$src" --out "$OUT/$dst" --rect "$x,$y,$w,$h" --scale "$scale" >>"$RESULT" 2>&1 || note "  【失败】裁 $dst"
}

# DOM 读数：框 / 文本 / 计算样式 / 属性
dom_box() {
    local tag="$1" sel="$2" out
    out=$(python3 "$AUI_PY" borderbox "$sel" 2>/dev/null)
    if [ $? -eq 0 ] && [ -n "$out" ]; then note "  $tag 框 $sel $out"; else note "  $tag 框 $sel 没量到"; fi
}
dom_text() {
    local tag="$1" sel="$2" out
    out=$(python3 "$AUI_PY" text "$sel" 2>/dev/null)
    note "  $tag 文本 $sel $out"
}
dom_css() {
    local tag="$1" prop="$2" sel="$3" out val
    out=$(python3 "$AUI_PY" css "$sel" 2>/dev/null)
    val=$(printf "%s" "$out" | tr ";{}" "\n\n\n" | sed -n "s/^ *$prop *: *//p" | head -1)
    if [ -n "$val" ]; then note "  $tag $prop $sel $val"; else note "  $tag $prop $sel 没读到"; fi
}
dom_attrs() {
    local tag="$1" sel="$2" out flat
    out=$(python3 "$AUI_PY" attrs "$sel" 2>/dev/null)
    flat=$(printf "%s" "$out" | tr "\n" " " | tr -d "\r")
    note "  $tag 属性 $sel $flat"
}

# 等 AUI 出文档（客户端重启后要 60~120 秒）
wait_ready() {
    local i
    for i in $(seq 1 90); do
        if python3 "$AUI_PY" ready 2>/dev/null | grep -q "ready=1"; then note "  AUI 文档就绪（第 $i 次探测）"; return 0; fi
        sleep 2
    done
    note "  【失败】AUI 文档一直没就绪"; return 1
}

# 等某个元素进 DOM 且有框（面板是 E 键异步开的）
wait_box() {
    local sel="$1" i out
    for i in $(seq 1 20); do
        out=$(python3 "$AUI_PY" borderbox "$sel" 2>/dev/null)
        if [ $? -eq 0 ] && [ -n "$out" ]; then return 0; fi
        sleep 1
    done
    return 1
}

# 停客户端：只杀「基线之后新起的、非 gradle daemon」的 java（拿同一份基线，别误杀 daemon）
stop_game() {
    local baseline="$BUILD_DIR/java-before.txt" pid
    for pid in $(pgrep -f "java" 2>/dev/null || true); do
        grep -q "GradleDaemon" "/proc/$pid/cmdline" 2>/dev/null && continue
        if [ -f "$baseline" ] && grep -qx "$pid" "$baseline"; then continue; fi
        kill "$pid" 2>/dev/null || true
    done
    local i
    for i in $(seq 1 30); do curl -s --max-time 2 "$VB_BASE/api/health" >/dev/null 2>&1 || return 0; sleep 1; done
}

# 建世界 → 进沙盘 → 开局（照 ui-shots.sh：/api/game/create + worldbox enter + setup）
enter_sandbox() {
    local resp
    resp=$(VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
        "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}")
    note "  建世界 返回=$resp"
    sleep 12
    srv "/gamerule fallDamage false"
    srv "/execute as @a at @s run worldbox enter"
    sleep 10
    srv "/worldbox setup start"
    sleep 2
    srv "/execute in worldbox:sandbox run gamerule doDaylightCycle false"
    srv "/execute in worldbox:sandbox run gamerule doWeatherCycle false"
    srv "/execute in worldbox:sandbox run time set 6000"
    srv "/execute in worldbox:sandbox run weather clear"
}

note "==== Item 351 阶段③-1：状态条 / 上帝面板（晨光羊皮） ===="
note "逻辑分辨率固定 guiScale=1（854×480）：--wb-hud-font 才会吃 13px 正文档；语言=$CLIENT_LANG"

# ---- 段 A：重启到 guiScale=1 + 语言 ----
note "---- 段 A：重启客户端（guiScale=1 / lang=$CLIENT_LANG） ----"
stop_game
mkdir -p "$RUN_DIR"
if [ -f "$OPTS" ]; then
    sed -i "s/^guiScale:.*/guiScale:1/" "$OPTS"
    grep -q "^guiScale:" "$OPTS" || echo "guiScale:1" >>"$OPTS"
else
    echo "guiScale:1" >"$OPTS"
fi
sed -i "s/^lang:.*/lang:$CLIENT_LANG/" "$OPTS" 2>/dev/null || true
grep -q "^lang:" "$OPTS" || echo "lang:$CLIENT_LANG" >>"$OPTS"
note "  options.txt guiScale=$(grep "^guiScale:" "$OPTS" | cut -d: -f2) lang=$(grep "^lang:" "$OPTS" | cut -d: -f2)"
bash "${VB_LIB_DIR:-$HERE/../../../}/client.sh" start 2>&1 | tee -a "$RESULT" | tail -3
vb_wait_client || note "  【失败】客户端健康检查没通过"
sleep 20
wait_ready || true

# ---- 段 B：进沙盘、铺三城（让状态条有真值） ----
note "---- 段 B：进沙盘 + 铺三城 ----"
enter_sandbox
srv "/worldbox setup three $SEED"
sleep 8
srv "/worldbox setup go"
sleep 12
srv "/worldbox game status"

# ---- 段 C：状态条读数 + 图 ----
note "---- 段 C：顶部状态条 ----"
dom_box 01 "#status"
dom_box 01 "#chip-phase"
dom_box 01 "#chip-speed"
dom_box 01 "#ctl-speed-1"
dom_box 01 "#ctl-dur"
dom_text 01 "#phase"
dom_text 01 "#day"
dom_text 01 "#speed"
dom_text 01 "#ctl-dur"
dom_css 01 "font-size" "#phase"
dom_css 01 "font-size" "#day"
dom_css 01 "font-size" "#ctl-dur"
shot "01-status-bar.png"
crop "01-status-bar.png" "01b-status-bar-closeup.png" 0 0 854 26 4

# ---- 段 D：上帝面板 ----
note "---- 段 D：上帝面板（E 键） ----"
key "E"
if wait_box "#god"; then note "  #god 已开"; else note "  【失败】#god 没开"; fi
sleep 2
dom_box 02 "#god"
dom_css 02 "background-color" "#god"
dom_box 02 "#god-layer-kingdom"
dom_text 02 "#god-layer-kingdom"
dom_box 02 "#god-cell-sculpt-raise"
dom_box 02 "#god-cell-sculpt-lower"
dom_box 02 "#god-cell-sculpt-flatten"
dom_box 02 "#god-cell-sculpt-undo"
dom_attrs 02 "#god-cell-sculpt-raise"
dom_attrs 02 "#god-cell-sculpt-lower"
dom_attrs 02 "#god-cell-sculpt-flatten"
dom_attrs 02 "#god-cell-sculpt-undo"
dom_css 02 "background-color" "#god-cell-sculpt-raise"
dom_text 02 "#god-msg"
shot "02-god-panel.png"
GOD_BOX=$(python3 "$AUI_PY" borderbox "#god" 2>/dev/null)
CELL_BOX=$(python3 "$AUI_PY" borderbox "#god-cell-sculpt-raise" 2>/dev/null)
read -r gx gy gw gh <<<"${GOD_BOX:-6 380 240 96}"
crop "02-god-panel.png" "02b-god-panel-closeup.png" "$((gx - 4))" "$((gy - 4))" "$((gw + 8))" "$((gh + 8))" 2
read -r cx cy cw ch <<<"${CELL_BOX:-320 242 184 34}"
crop "02-god-panel.png" "02c-god-grid-strip-closeup.png" "$((cx - 30))" "$((cy - 6))" "$((cw + 170))" "$((ch + 12))" 5

# ---- 段 E：选中一个能力，验证「当前能力」状态可见 ----
note "---- 段 E：点「抬高一格」 ----"
if [ -n "${CELL_BOX:-}" ]; then
    read -r cx cy cw ch <<<"$CELL_BOX"
    tap_x=$((cx + cw / 2)); tap_y=$((cy + ch / 2))
    note "  tap 抬高一格 中心 $tap_x,$tap_y"
    vb_post /api/input/tap "{\"x\":$tap_x,\"y\":$tap_y}" | tee -a "$RESULT"
else
    note "  【失败】能力格框没量到，跳过硬核验证"
fi
sleep 3
dom_text 03 "#god-msg"
shot "03-god-ability-grid.png"

note "==== 场景结束 ===="
vb_timing_summary 2>/dev/null | tee -a "$RESULT" || true
exit 0
