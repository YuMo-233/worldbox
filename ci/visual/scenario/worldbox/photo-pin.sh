#!/usr/bin/env bash
# photo-pin.sh —— 云端拍 worldbox「拍照与标点」四张真机图（item 121 / G264~G269）
#
# 用法：bash photo-pin.sh [输出目录]      （workflow 会传 VB_SHOT_DIR，不传就用它）
#
# 为什么点「世界」必须用 xdotool：
#   PhotoPinClient 监听的是 NeoForge InputEvent.MouseButton.Pre。
#   /api/input/tap 在 screen==null 时走 InputInjector.worldClick（只调 gameMode.*，
#   不发 NeoForge 事件）→ 收不到；AI 态下真鼠标又被 AiControl.onMouseButtonPre 掐掉。
#   所以：世界左键/右键 = POST /api/control {"state":"human"} 切人类态 + XTEST 真按键。
#   AUI 界面一律走 aui_dom.py 的 DOM.click（进程内造 MouseEvent，任何控制权下都有效）。
#   光标位置用 /api/input/move（窗口像素坐标，写 MouseHandler.xpos/ypos + 挪系统光标），
#   这样取景框十字和点击落点都钉在窗口正中 = 相机正下方那座城。
set -uo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
OUT="${1:-${VB_SHOT_DIR:-docs/debug_shots/photo}}"
RESULT="${VB_OUT_DIR:-build}/photo-readings.txt"
AUI_PY="$HERE/../../aui_dom.py"
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-photo-pin}"
mkdir -p "$OUT"
mkdir -p "$(dirname "$RESULT")"
: > "$RESULT"

# three-cities.sh 只当库用（VB_SCENE_LIB_ONLY=1 在 :275 提前 return）：拿 srv/cli/shot/diag 与机位常量
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh" "$OUT"

CITY_ID=""; CITY_NAME=""; CITY_X=""; CITY_Z=""
PIN_LINE=""; PIN_PREFILL=""

note() { echo "$*" | tee -a "$RESULT"; }
fail() { echo "【FAIL】$*" | tee -a "$RESULT" >&2; }

# ---------- 日志 ----------
# 客户端 stdout：Linux 云端 UTF-8，本机 Git Bash 是 GBK，两种都兜。
log_text() {
    local log="${VB_RUN_LOG:-build/visual-client.log}"
    [ -f "$log" ] || return 0
    if iconv -f UTF-8 -t UTF-8 "$log" >/dev/null 2>&1; then
        cat "$log"
    else
        iconv -f GBK -t UTF-8 -c "$log"
    fi
}
wait_log() {
    local pattern="$1" timeout="${2:-60}" i
    for ((i = 0; i < timeout; i++)); do
        if log_text | grep -aq -- "$pattern"; then return 0; fi
        sleep 1
    done
    echo "  [wait_log] ${timeout}s 没等到：$pattern" >&2
    return 1
}
last_log() { log_text | grep -a -- "$1" | tail -1; }

# ---------- 状态 ----------
state_json() { vb_get /api/screen/state; }
# 当前界面名（null 打空串）
screen_name() {
    state_json | python3 -c 'import json,sys
try:
    d=json.load(sys.stdin)
except Exception:
    print("?"); raise SystemExit
s=d.get("screen") or {}
print(s.get("name") or "")' 2>/dev/null
}
screen_brief() {
    state_json | python3 -c 'import json,sys
d=json.load(sys.stdin); s=d.get("screen") or {}
print("screen=%s %sx%s scale=%s mouse=%s,%s grabbed=%s" % (
    s.get("name"), s.get("width"), s.get("height"), s.get("scale"),
    s.get("mouseX"), s.get("mouseY"), s.get("mouseGrabbed")))' 2>/dev/null
}
wait_screen_null() {
    local timeout="${1:-30}" i name
    for ((i = 0; i < timeout; i++)); do
        name=$(screen_name)
        [ -z "$name" ] && return 0
        sleep 1
    done
    echo "  [wait_screen_null] ${timeout}s 界面还没关（现在是 $name）" >&2
    return 1
}
wait_screen_named() {
    local timeout="${1:-30}" i name
    for ((i = 0; i < timeout; i++)); do
        name=$(screen_name)
        [ -n "$name" ] && [ "$name" != "?" ] && return 0
        sleep 1
    done
    return 1
}

# ---------- AUI ----------
aui() { python3 "$AUI_PY" "$@"; }
aui_ready() { python3 "$AUI_PY" ready >/dev/null 2>&1; }
wait_chat() {
    local timeout="${1:-45}" i
    for ((i = 0; i < timeout; i++)); do
        aui_ready && return 0
        sleep 1
    done
    echo "  [wait_chat] ${timeout}s 聊天面板没开" >&2
    return 1
}
ensure_chat() {
    aui_ready && return 0
    # 按键走 /api/input/key：AI 态下 InputInjector 的 injecting 标志让 AiControl.onKey 放行；
    # HUMAN 态这个端点被 requireAi 挡掉，所以先切回 AI。
    vb_post /api/control '{"state":"ai"}' >/dev/null
    sleep 1
    vb_post /api/input/key '{"key":"V"}' >/dev/null
    wait_chat "${1:-45}"
}
ctl_human() { vb_post /api/control '{"state":"human"}' >/dev/null; sleep 1; }
ctl_ai()    { vb_post /api/control '{"state":"ai"}'    >/dev/null; sleep 1; }

# ---------- 真鼠标 / 真键盘（XTEST） ----------
# 没有 xdotool 就装；云端 runner 的 headless.sh 不装它。
ensure_xdotool() {
    if command -v xdotool >/dev/null 2>&1; then return 0; fi
    echo "  [xdotool] 未安装，apt-get 安装中"
    (sudo apt-get update -qq && sudo apt-get install -y -qq xdotool) >/dev/null 2>&1
    command -v xdotool >/dev/null 2>&1
}
# 窗口正中的窗口像素坐标。/api/screen/state 的 width/height 是 GUI 缩放后的尺寸，
# 乘 scale 才是窗口像素（窗口尺寸由启动参数决定，不能写死 854x480）。
# 读不到就退回 427,240（= 854x480 的一半，reusable workflow 的默认窗口）。
win_center() {
    local c
    c=$(state_json 2>/dev/null | python3 -c 'import json,sys
try:
    d=json.load(sys.stdin)
    s=d.get("screen") or {}
    w=s.get("width") or 0
    h=s.get("height") or 0
    sc=s.get("scale") or 1
    sc=float(sc)
    px=int(w*sc) if w else 854
    py=int(h*sc) if h else 480
    print("%d,%d" % (max(1, px // 2), max(1, py // 2)))
except Exception:
    print("427,240")' 2>/dev/null)
    [ -n "$c" ] || c="427,240"
    printf '%s' "$c"
}
# 光标钉到窗口正中（窗口像素坐标）：取景框十字和拍照/标点落点都据此钉在相机正下方
center_cursor() {
    local c cx cy
    c=$(win_center); cx=${c%,*}; cy=${c#*,}
    vb_post /api/input/move "{\"x\":$cx,\"y\":$cy}" >/dev/null
    sleep 0.3
}
xclick() { xdotool click "$1"; sleep 0.4; }
xkey()   { xdotool key --clearmodifiers "$1"; sleep 0.6; }

# ---------- 场景 ----------
enter_world() {
    echo "== 建世界（种子 $SEED） =="
    VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
        "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}" | tee -a "$RESULT"
    echo
    sleep 3
    srv '/execute as @a run worldbox enter'
    sleep 5
    wait_in_sandbox || true
    check_in_sandbox
    srv '/gamemode spectator Dev'
    srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
    srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
    srv '/execute in worldbox:sandbox run time set 6000'
    srv '/execute in worldbox:sandbox run weather clear'
    echo "== 铺三城（标点要城名，必须走 setup three） =="
    srv "/worldbox setup three $SEED"
    sleep 3
    srv '/worldbox sim attack 1 2'
    srv '/worldbox sim tick 40'
    sleep 3
    srv '/execute in worldbox:sandbox run time set 6000'
    srv '/execute in worldbox:sandbox run weather clear'
    srv '/worldbox ui labels on'
    sleep 3
    wait_in_sandbox || true
    check_in_sandbox
}

# 从日志里抠第一座城（setup three 每城一行）：
#   [worldbox] setup three：王国 #1「王国1」城 #1「城1」@650,598 人口 12 tier 2
read_city() {
    local log="${VB_RUN_LOG:-build/visual-client.log}"
    [ -f "$log" ] || { fail "没有客户端日志 $log"; return 1; }
    local parsed
    parsed=$(python3 - "$log" <<'PY'
import re, sys
raw = open(sys.argv[1], 'rb').read()
text = None
for enc in ('utf-8', 'gbk', 'latin-1'):
    try:
        text = raw.decode(enc)
        break
    except UnicodeDecodeError:
        continue
m = re.search(r'setup three[：:]\s*王国 #\d+「[^」]*」城 #(\d+)「([^」]*)」@(-?\d+),(-?\d+)', text)
if not m:
    m = re.search(r'城 #(\d+)「([^」]*)」@(-?\d+),(-?\d+)', text)
if m:
    print('%s\t%s\t%s\t%s' % (m.group(1), m.group(2), m.group(3), m.group(4)))
PY
)
    [ -n "$parsed" ] || { fail "日志里没找到 setup three 的城坐标"; return 1; }
    IFS=$'\t' read -r CITY_ID CITY_NAME CITY_X CITY_Z <<< "$parsed"
    note "城：#$CITY_ID「$CITY_NAME」@($CITY_X,$CITY_Z)"
    return 0
}

# 相机放到城正上方（正交俯瞰：y=400 高于海平面 120 以上 → ViewPhase.overview → 不抓鼠标）
camera_over_city() {
    echo "== 机位：城 #$CITY_ID「$CITY_NAME」正上方（正交俯瞰） =="
    tp "$CITY_X" 400 "$CITY_Z" 135 89
    sleep 2
    check_mode ORTHO
    expect_camera "$CITY_X" 400 "$CITY_Z" 8
}

yumoai_on() {
    echo "== 起 yumoai（桩模型，mmproj 占位已由 prep-photo.sh 写好） =="
    cli '/yumoai on'
    if ! wait_log '引擎就绪' 180; then
        fail "yumoai 引擎 180s 没就绪"
        return 1
    fi
    cli '/yumoai status'
}

# ---------- 四张图 ----------
shot01_chat() {
    echo "== 01 聊天框两按钮 =="
    ensure_chat 60 || { fail "聊天面板打不开"; return 1; }
    # injectChatButtons 每 tick 注入，日志出现即两颗按钮已在 DOM 里
    wait_log '聊天面板已注入' 30 || true
    sleep 1
    local boxes
    boxes=$(aui boxes 2>&1)
    note "01 DOM.getBoxModel（GUI 坐标）："
    echo "$boxes" | while IFS= read -r line; do note "  $line"; done
    note "01 $(screen_brief)"
    shot 01-chat-buttons.png
    note "01 图：$OUT/01-chat-buttons.png（$(wc -c < "$OUT/01-chat-buttons.png") 字节）"
}

# 进拍照模式（按钮 DOM 点击）并等聊天屏退掉
enter_photo_mode() {
    aui click "#wb-photo-button" >/dev/null || { fail "点不到「拍照」按钮"; return 1; }
    wait_screen_null 30 || { fail "拍照模式没关掉聊天屏"; return 1; }
    wait_log '进拍照模式' 15 || true
    sleep 1
}

shot02_viewfinder() {
    echo "== 02 拍照模式取景框 =="
    ensure_chat 45 || { fail "聊天面板打不开"; return 1; }
    aui_fill_caption "${1:-}"
    enter_photo_mode || return 1
    note "02 进模式后 $(screen_brief)"
    center_cursor
    sleep 1
    note "02 光标 $(vb_get /api/input/cursor)"
    shot 02-photo-mode.png
    note "02 图：$OUT/02-photo-mode.png（$(wc -c < "$OUT/02-photo-mode.png") 字节）"
    # 右键退出（玩家操作方式，同时把聊天屏拉回来给 03 用）
    ctl_human
    xclick 3
    wait_screen_named 45 || fail "右键退出拍照模式后聊天屏没回来"
    wait_chat 45 || true
    ctl_ai
}

aui_fill_caption() {
    local text="$1"
    [ -n "$text" ] || return 0
    aui fill "#ya-input" "$text" >/dev/null 2>&1 || aui text "#ya-input" >/dev/null
    sleep 0.3
}

# 真左键拍照（HUMAN 态 + XTEST），等聊天屏被 PhotoPinClient 自动打开
shoot_left_click() {
    ctl_human
    center_cursor
    xclick 1
    wait_screen_named 60 || { fail "拍照后聊天屏没回来"; return 1; }
    wait_chat 60 || return 1
    ctl_ai
}

wait_reply() {
    # 桩模型的照片回复会带「坐标 x, z」（从 extraContext 抠出来的），等到它就算回复落地
    local timeout="${1:-90}" i text
    for ((i = 0; i < timeout; i++)); do
        text=$(aui text "#ya-log" 2>/dev/null || true)
        if printf '%s' "$text" | grep -q '坐标'; then return 0; fi
        sleep 1
    done
    echo "  [wait_reply] ${timeout}s 没等到带坐标的回复" >&2
    return 1
}

shot03_photo_reply() {
    echo "== 03 照片回执 + AI 回复引用坐标 =="
    ensure_chat 45 || { fail "聊天面板打不开"; return 1; }
    aui_fill_caption '这张照片里有什么？说说坐标和天数。'
    enter_photo_mode || return 1
    shoot_left_click || return 1
    wait_log '拍照 .*PNG' 60 || true
    local shoot_line
    shoot_line=$(last_log '拍照 .*PNG')
    note "03 拍照日志：$shoot_line"
    wait_reply 90 || true
    note "03 气泡 DOM：$(aui box '.ya-photo' 2>&1 || true)"
    note "03 ya-log 文本：$(aui text '#ya-log' 2>&1 | tr '\n' ' ' | cut -c1-400)"
    shot 03-photo-reply.png
    note "03 图：$OUT/03-photo-reply.png（$(wc -c < "$OUT/03-photo-reply.png") 字节）"
}

shot04_pin() {
    echo "== 04 标点后发言带坐标与城名 =="
    ensure_chat 45 || { fail "聊天面板打不开"; return 1; }
    aui click "#wb-pin-button" >/dev/null || { fail "点不到「标点」按钮"; return 1; }
    wait_screen_null 30 || { fail "标点模式没关掉聊天屏"; return 1; }
    wait_log '进标点模式' 15 || true
    sleep 1
    ctl_human
    center_cursor
    xclick 1
    wait_log 'worldbox\] 标点 ' 30 || true
    PIN_LINE=$(last_log 'worldbox\] 标点 ')
    note "04 落点日志：$PIN_LINE"
    xclick 3
    wait_screen_named 45 || { fail "标点退出后聊天屏没回来"; return 1; }
    wait_chat 45 || return 1
    ctl_ai
    sleep 1
    PIN_PREFILL=$(aui text '#ya-input' 2>&1 || true)
    note "04 输入框预填：$PIN_PREFILL"
    if printf '%s' "$PIN_PREFILL" | grep -q '附近'; then
        note "04 预填带城名 ✓"
    else
        fail "预填里没有「在「城名」附近」（落点可能是无主地/海面），按日志判断归属"
    fi
    aui click "#ya-send" >/dev/null || { fail "点不到「发送」"; return 1; }
    # 等这条发言进聊天记录（气泡里的文字带坐标）
    local timeout=45 i ok=0
    for ((i = 0; i < timeout; i++)); do
        if aui text '#ya-log' 2>/dev/null | grep -q '（坐标 [0-9-]'; then ok=1; break; fi
        sleep 1
    done
    [ "$ok" = "1" ] || fail "聊天记录里没出现带坐标的发言"
    note "04 ya-log 文本：$(aui text '#ya-log' 2>&1 | tr '\n' ' ' | cut -c1-400)"
    shot 04-pin.png
    note "04 图：$OUT/04-pin.png（$(wc -c < "$OUT/04-pin.png") 字节）"
}

# G268：连发三张（口径 A：三次 sendPhoto 各 1 张）
burst() {
    echo "== G268 连发三张 =="
    local i
    for i in 1 2 3; do
        ensure_chat 45 || { fail "第 $i 张前聊天面板打不开"; return 1; }
        aui_fill_caption "连拍第 $i 张"
        enter_photo_mode || return 1
        shoot_left_click || return 1
        wait_log '拍照 .*PNG' 60 || true
        note "G268 第 $i 张：$(last_log '拍照 .*PNG')"
        sleep 1
    done
    shot 05-burst.png
    note "G268 图：$OUT/05-burst.png（$(wc -c < "$OUT/05-burst.png") 字节）"
     # 逐请求读数：桩模型每次 /v1/messages 记一行
    local log="${VB_OUT_DIR:-build}/stub-requests.log"
    if [ -f "$log" ]; then
        note "G268 桩模型请求日志（$log）："
        grep -a 'messages ' "$log" | tail -6 | while IFS= read -r line; do note "  $line"; done
    else
        fail "没有桩模型请求日志 $log"
    fi
}

# G269（云端可判部分）：AUI 文档增删 + 聊天关闭
doc_count() {
    local suffix="$1"
    aui targets 2>/dev/null | awk -v s="$suffix" '$1=="1" && index($0, s)>0' | wc -l | tr -d ' '
}
g269_regression() {
    echo "== G269 回归（AUI 文档 + 聊天关闭/发送） =="
    local hud_before log_before panel_before hud_after log_after panel_after
    hud_before=$(doc_count 'hud/status.html')
    log_before=$(doc_count 'hud/eventlog.html')
    panel_before=$(doc_count 'hud/panel.html')
    note "G269 初始文档：status=$hud_before eventlog=$log_before panel=$panel_before"
    note "G269 targets：$(aui targets 2>&1 | tr '\n' ';')"
    srv '/worldbox ui hud off'
    sleep 1
    note "G269 hud off 后：status=$(doc_count 'hud/status.html') eventlog=$(doc_count 'hud/eventlog.html') panel=$(doc_count 'hud/panel.html') selection=$(doc_count 'hud/selection.html')"
    srv '/worldbox ui hud on'
    sleep 1
    note "G269 hud on 后：status=$(doc_count 'hud/status.html') eventlog=$(doc_count 'hud/eventlog.html') panel=$(doc_count 'hud/panel.html') selection=$(doc_count 'hud/selection.html')"
    srv '/worldbox log off'
    sleep 1
    note "G269 log off 后：eventlog=$(doc_count 'hud/eventlog.html') status=$(doc_count 'hud/status.html') panel=$(doc_count 'hud/panel.html')"
    srv '/worldbox log on'
    sleep 1
    srv '/worldbox ui panel off'
    sleep 1
    note "G269 panel off 后：panel=$(doc_count 'hud/panel.html') status=$(doc_count 'hud/status.html') eventlog=$(doc_count 'hud/eventlog.html')"
    srv '/worldbox ui panel on'
    sleep 1
    ensure_chat 30 || true
    aui click '#ya-close' >/dev/null 2>&1 || fail "点不到「关闭」"
    sleep 1
    note "G269 点「关闭」后 screen=$(screen_name)"
    # 发送路径：填一句 + 点发送，聊天记录里要出现这句话
    ensure_chat 30 || true
    if aui fill '#ya-input' '回归测试一句话' >/dev/null 2>&1 && aui click '#ya-send' >/dev/null 2>&1; then
        sleep 3
        note "G269 发送后 ya-log：$(aui text '#ya-log' 2>&1 | tr '\n' ' ' | cut -c1-200)"
    else
        fail "G269 发送路径点不到"
    fi
}

# ---------- 主流程 ----------
main() {
    ensure_xdotool || fail "xdotool 装不上，世界点击做不了"
    enter_world
    read_city || { fail "找不到城坐标，后面拍不了（标点要城名）"; exit 1; }
    camera_over_city
    yumoai_on || { fail "yumoai 没起，拍照会被 guard 挡"; exit 1; }
    sleep 2
    shot01_chat || true
    shot02_viewfinder '看看这座城市' || true
    # 02 拍完会回聊天屏（PhotoPinClient.reopenChat），03 直接在里面按左键拍
    shot03_photo_reply || true
    shot04_pin || true
    burst || true
    g269_regression || true
    note "== 全部步骤结束，读数见 $RESULT =="
}

main "$@"
