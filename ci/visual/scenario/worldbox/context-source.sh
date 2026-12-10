#!/usr/bin/env bash
# context-source.sh —— 云端拍「worldbox 世界信息源」的场景（item 191 / G191-07）
#
# 背景：worldbox 不再自己拍照，改注册一份 ContextSource（id=worldbox.world），
#       把镜头视角 / 取景坐标 / 光标命中 / 当前选中 / 政体喂给模型；照片由 yumoai 自己的
#       拍照模式去拍。本场景要做两件事：
#         ① 普通对话轮：系统提示词里要有世界信息源那一段（标题 + 光标世界点 + 视角…）；
#         ② 拍照轮：点 yumoai 的「拍照」按钮 → 按快门 → 系统提示词里那份要写成
#            「取景坐标」，且坐标与快门那一下 WorldInfoSource.aimForPhoto() 算出来的一致。
#
# 判据全在 context-source-gate.sh 里读日志与桩读数，**本脚本不读像素**。
#
# 为什么点「世界」要用 xdotool：
#   yumoai 的 PhotoModeClient 接的是 NeoForge InputEvent.MouseButton.Pre。
#   /api/input/tap 在 screen==null 时走 InputInjector.worldClick（只调 gameMode.*，
#   不发 NeoForge 事件）；AI 态下真鼠标又被 AiControl 掐掉。
#   所以：世界左键 = 切人类态 + XTEST 真按键。AUI 界面（聊天面板）一律走 aui_dom.py 的 DOM.click。
#
# 环境变量（云端由 reusable workflow 注入，本地跑自己给）：
#   VB_LIB_DIR      mc-ai-scaffold 的 .github/visual 目录（lib.sh / png_stats.py 所在）
#   VB_OUT_DIR      产物目录（桩请求日志、客户端日志都在这下面）
#   VB_RUN_LOG      客户端 stdout 落盘位置
#   VB_RUN_DIR      gradle 的 run 目录（照片落盘在这下面），默认 $PWD/run
#   VB_WORLD_SEED   世界种子，默认 20261206（固定种子，基线可比）
#   VB_SHOT_DIR     截图输出目录（不传用 $VB_OUT_DIR/shots）
set -uo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# workflow 传的第一个参数是语言（en_us），本场景与语言无关，直接忽略。
: "${VB_LIB_DIR:?VB_LIB_DIR 未设置：云端由 reusable workflow 注入，本地跑请指向 mc-ai-scaffold 的 .github/visual 目录}"
# shellcheck source=/dev/null
. "$VB_LIB_DIR/lib.sh"

OUT="${VB_SHOT_DIR:-${VB_OUT_DIR}/shots}"
RESULT="${VB_OUT_DIR}/context-source-readings.txt"
SCENE_TXT="${VB_OUT_DIR}/scene.txt"
AUI_PY="$HERE/../../aui_dom.py"
STUB_LOG="${VB_OUT_DIR}/stub-requests.log"
SEED="${VB_WORLD_SEED:-20261206}"
RUN_DIR="${VB_RUN_DIR:-$PWD/run}"

mkdir -p "$OUT" "$VB_OUT_DIR"
: > "$RESULT"
: > "$SCENE_TXT"

# three-cities.sh 只当库用（VB_SCENE_LIB_ONLY=1 在 :275 提前 return）：拿 srv/cli/shot/tp 与机位常量。
# 被当库用也照样会改 SEED/WORLD 全局，所以 WORLD 在 source 之后再定。
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh" "$OUT"
WORLD="${VB_WORLD_NAME:-context-source}"

CITY_ID=""; CITY_NAME=""; CITY_X=""; CITY_Z=""
PL_LOG=""; PH_LOG=""; PH_NOTICE=""; LK_LOG=""

note() { echo "$*" | tee -a "$RESULT"; }
fail() { echo "【FAIL】$*" | tee -a "$RESULT" >&2; }
kv() { printf '%s=%s\n' "$1" "$2" >>"$SCENE_TXT"; }

# ---------- 日志 ----------
# 客户端 stdout：Linux 云端 UTF-8，本机 Git Bash 是 GBK，两种都兜。
log_text() {
    local log="${VB_RUN_LOG:-${VB_OUT_DIR}/client.log}"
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
        if log_text | grep -aqE -- "$pattern"; then return 0; fi
        sleep 1
    done
    echo "  [wait_log] ${timeout}s 没等到：$pattern" >&2
    return 1
}
last_log() { log_text | grep -aE -- "$1" | tail -1; }

# ---------- 状态 ----------
state_json() { vb_get /api/screen/state; }
screen_name() {
    state_json | python3 -c 'import json,sys
try:
    d=json.load(sys.stdin)
except Exception:
    print("?"); raise SystemExit
s=d.get("result") if isinstance(d.get("result"),dict) else d
s=s["screen"] if isinstance(s.get("screen"),dict) else s
print(s.get("name") or "")' 2>/dev/null
}
screen_brief() {
    state_json | python3 -c 'import json,sys
d=json.load(sys.stdin)
s=d.get("result") if isinstance(d.get("result"),dict) else d
s=s["screen"] if isinstance(s.get("screen"),dict) else s
print("screen=%s %sx%s scale=%s mouse=%s,%s grabbed=%s" % (
    s.get("name"), s.get("width"), s.get("height"), s.get("scale"),
    s.get("mouseX"), s.get("mouseY"), s.get("mouseGrabbed")))' 2>/dev/null
}
wait_screen_null() {
    local timeout="${1:-30}" i name
    for ((i = 0; i < timeout; i++)); do
        name=$(screen_name)
        if [ -z "$name" ] && ! aui_ready; then return 0; fi
        sleep 1
    done
    echo "  [wait_screen_null] ${timeout}s 界面还没关（现在是 $name）" >&2
    return 1
}
wait_screen_named() {
    local timeout="${1:-30}" i name
    for ((i = 0; i < timeout; i++)); do
        name=$(screen_name)
        if [ -n "$name" ] && [ "$name" != "?" ]; then return 0; fi
        aui_ready && return 0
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
    vb_post /api/control '{"state":"ai"}' >/dev/null
    sleep 1
    vb_post /api/input/key '{"key":"V"}' >/dev/null
    wait_chat "${1:-45}"
}
ctl_human() { vb_post /api/control '{"state":"human"}' >/dev/null; sleep 1; }
ctl_ai()    { vb_post /api/control '{"state":"ai"}'    >/dev/null; sleep 1; }

# ---------- 真鼠标（XTEST） ----------
ensure_xdotool() {
    if command -v xdotool >/dev/null 2>&1; then return 0; fi
    echo "  [xdotool] 未安装，apt-get 安装中"
    (sudo apt-get update -qq && sudo apt-get install -y -qq xdotool) >/dev/null 2>&1
    command -v xdotool >/dev/null 2>&1
}
win_center() {
    local c
    c=$(state_json 2>/dev/null | python3 -c 'import json,sys
try:
    d=json.load(sys.stdin)
    s=d.get("result") if isinstance(d.get("result"),dict) else d
    s=s["screen"] if isinstance(s.get("screen"),dict) else s
    w=s.get("width") or 0; h=s.get("height") or 0
    sc=s.get("scale") or 1
    px=int(w*float(sc)) if w else 854
    py=int(h*float(sc)) if h else 480
    print("%d,%d" % (max(1, px // 2), max(1, py // 2)))
except Exception:
    print("427,240")' 2>/dev/null)
    [ -n "$c" ] || c="427,240"
    printf '%s' "$c"
}
# 光标钉到窗口正中：取景落点与快门位置都钉在相机正下方
center_cursor() {
    local c cx cy
    c=$(win_center); cx=${c%,*}; cy=${c#*,}
    vb_post /api/input/move "{\"x\":$cx,\"y\":$cy}" >/dev/null
    sleep 0.3
}
xclick() { xdotool click "$1"; sleep 0.4; }

# 界面还占着、模型没在答的时候 yumoai 会拦发送
wait_sendable() {
    local timeout="${1:-60}" i status
    for ((i = 0; i < timeout; i++)); do
        status=$(aui text '#ya-status' 2>/dev/null || true)
        if ! printf '%s' "$status" | grep -q '没答完'; then return 0; fi
        sleep 1
    done
    return 0
}

# 聊天记录里出现某个标记词（桩模型的固定回话用，比等像素靠谱）
wait_mark() {
    local mark="$1" timeout="${2:-90}" i text
    for ((i = 0; i < timeout; i++)); do
        text=$(aui text '#ya-log' 2>/dev/null || true)
        if printf '%s' "$text" | grep -q "$mark"; then return 0; fi
        sleep 1
    done
    echo "  [wait_mark] ${timeout}s 聊天里没等到：$mark" >&2
    return 1
}

# ---------- uirects 探针（yumoai 自己画的控件矩形，只读不写） ----------
# 探针按游戏工作目录读 run/yumoai-debug-uirects.on，每 40 tick 打一份；
# 另外显式发一次 /yumoai uirects 兜底，免得第一次读的是没结算布局的占位矩形。
touch "$RUN_DIR/yumoai-debug-uirects.on"
last_rect_line() { log_text | grep -a "uirects rect doc=yumoai/ai/chat-screen.html sel=$1 " | tail -1; }
rect_field() { printf '%s' "$1" | grep -oE "$2=[^ ]+" | head -1 | cut -d= -f2; }
# 读某个选择器的矩形，读到 x>0 才算布局结算好了（占位矩形 x=0 w=32）
read_rect() {
    local sel="$1" line i rx
    for i in $(seq 1 10); do
        vb_cmd '/yumoai uirects' >/dev/null 2>&1
        sleep 0.4
        line=$(last_rect_line "$sel")
        [ -z "$line" ] && continue
        rx=$(rect_field "$line" x)
        if [ -n "$rx" ] && [ "$rx" -gt 0 ]; then
            printf '%s' "$line"
            return 0
        fi
        note "  [read_rect] 第 $i 次读到的还是占位矩形：$line"
    done
    printf '%s' "$(last_rect_line "$sel")"
}
# 按钮中心的 GUI 坐标（探针给的是 GUI 坐标，/api/input/tap 也吃 GUI 坐标）
rect_center() {
    local line="$1" x y w h
    x=$(rect_field "$line" x); y=$(rect_field "$line" y)
    w=$(rect_field "$line" w); h=$(rect_field "$line" h)
    if [ -z "$x" ] || [ -z "$y" ] || [ -z "$w" ] || [ -z "$h" ]; then return 1; fi
    awk -v x="$x" -v y="$y" -v w="$w" -v h="$h" \
        'BEGIN { printf "%d %d\n", int(x + w/2 + 0.5), int(y + h/2 + 0.5) }'
}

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
    echo "== 铺三城 =="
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

# 从日志里抠第一座城（setup three 每城一行），机位要用它的坐标
read_city() {
    local log="${VB_RUN_LOG:-${VB_OUT_DIR}/client.log}"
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

# 相机放到城正上方（正交俯瞰：y=400 高于海平面 → 全景阶段，光标射线按正交走）
camera_over_city() {
    echo "== 机位：城 #$CITY_ID「$CITY_NAME」正上方（正交俯瞰） =="
    tp "$CITY_X" 400 "$CITY_Z" 135 89
    sleep 2
    check_mode ORTHO
    expect_camera "$CITY_X" 400 "$CITY_Z" 8
}

yumoai_on() {
    echo "== 起 yumoai（桩模型，mmproj 占位由 prep-photo.sh 写好） =="
    cli '/yumoai on'
    if ! wait_log '引擎就绪' 180; then
        fail "yumoai 引擎 180s 没就绪"
        return 1
    fi
    cli '/yumoai status'
}

# ---------- 五张图 ----------
shot01_chat() {
    echo "== 01 聊天面板（yumoai 自己画的控件） =="
    ensure_chat 60 || { fail "聊天面板打不开"; return 1; }
    wait_log 'sel=#ya-input' 30 || note "  【注意】uirects 探针没读到输入框的矩形"
    note "01 $(screen_brief)"
    shot 01-chat-panel.png
    note "01 图：$OUT/01-chat-panel.png（$(wc -c < "$OUT/01-chat-panel.png") 字节）"
}

# 普通对话轮：光标世界点 / 视角这一段要进系统提示词（桩模型的回复会把它们回显出来）
shot02_plain_turn() {
    echo "== 02 普通对话轮（问「我在看哪」） =="
    ensure_chat 45 || { fail "聊天面板打不开"; return 1; }
    wait_sendable 60
    center_cursor   # 光标钉在窗口正中，世界信息源的「光标世界点」就落在相机正下方
    note "02 光标 $(vb_get /api/input/cursor)"
    if ! aui fill '#ya-input' '我在看哪' >/dev/null 2>&1; then
        fail "输入框填不进去"
        return 1
    fi
    if ! aui click '#ya-send' >/dev/null 2>&1; then
        fail "点不到「发送」"
        return 1
    fi
    if ! wait_mark '镜头这会儿对着' 120; then
        fail "普通轮没等到桩模型的回显回复"
        return 1
    fi
    PL_LOG=$(aui text '#ya-log' 2>/dev/null | tr '\n' ' ' | cut -c1-2000)
    note "02 聊天文本：$PL_LOG"
    shot 02-plain-turn.png
    note "02 图：$OUT/02-plain-turn.png（$(wc -c < "$OUT/02-plain-turn.png") 字节）"
}

# 拍照轮：点 yumoai 的「拍照」按钮 → 快门 → 系统提示词里那份要变成「取景坐标」
shot03_photo_turn() {
    echo "== 03 拍照轮（点 yumoai 的「拍照」按钮，按快门） =="
    ensure_chat 45 || { fail "聊天面板打不开"; return 1; }
    wait_sendable 60
    if ! aui fill '#ya-input' '这张拍到什么了' >/dev/null 2>&1; then
        fail "输入框填不进去（拍照要带一句玩家原话）"
        return 1
    fi
    local rect center
    rect=$(read_rect '#ya-photo')
    if [ -z "$rect" ]; then
        fail "uirects 探针里没有 #ya-photo 的矩形（yumoai 的拍照按钮没画出来）"
        return 1
    fi
    note "03 拍照按钮 rect：$rect"
    kv photo_rect "$rect"
    center=$(rect_center "$rect" || true)
    # 优先 DOM 点击；点不动就退回 /api/input/tap（yumoai 自己的场景就是用 tap 点的）
    if ! aui click '#ya-photo' >/dev/null 2>&1 || ! wait_screen_null 6; then
        note "  [03] DOM 点击没进拍照模式，改用 /api/input/tap 点按钮中心（$center）"
        if [ -n "$center" ]; then
            vb_post /api/input/tap "{\"x\":${center% *},\"y\":${center#* }"} >/dev/null 2>&1
        fi
        wait_screen_null 30 || { fail "点「拍照」后界面没关"; return 1; }
    fi
    wait_log '\[yumoai-ai\] 进入拍照模式。' 25 || fail "日志里没「进入拍照模式」"
    wait_log '\[yumoai-ai\] 取景框已画出' 25 || fail "日志里没「取景框已画出」"
    center_cursor
    sleep 1
    note "03 光标 $(vb_get /api/input/cursor)"
    shot 03-viewfinder.png
    note "03 图：$OUT/03-viewfinder.png（$(wc -c < "$OUT/03-viewfinder.png") 字节）"
    ctl_human
    xclick 1   # 真左键拍：走 PhotoModeClient.onMouseButton
    wait_log '\[yumoai-ai\] 照片已发送：PNG' 60 || { fail "日志里没「照片已发送：PNG」"; return 1; }
    PH_NOTICE=$(last_log '\[yumoai-ai\] 照片已发送：PNG')
    note "03 快门日志：$PH_NOTICE"
    wait_screen_named 60 || { fail "拍照后聊天屏没回来"; return 1; }
    wait_chat 60 || return 1
    ctl_ai
    if ! wait_mark '你给的是' 120; then
        fail "拍照轮没等到桩模型的回显回复"
        return 1
    fi
    PH_LOG=$(aui text '#ya-log' 2>/dev/null | tr '\n' ' ' | cut -c1-2000)
    note "03 聊天文本：$PH_LOG"
    shot 04-photo-reply.png
    note "03 图：$OUT/04-photo-reply.png（$(wc -c < "$OUT/04-photo-reply.png") 字节）"
    kv photo_notice "$PH_NOTICE"
}

# 拍完照再问一句「我在看哪」：照片气泡之后，普通轮照样要带天数与坐标（工单 item 191 §4）
# 桩模型给这一轮的答复换了开场白（LOOK_AGAIN_REPLY），才不会一上来就命中上一轮的同款回话。
shot04_look_after_photo() {
    echo "== 04 拍照之后再问一句「拍完照我还在看哪」 =="
    ensure_chat 45 || { fail "聊天面板打不开"; return 1; }
    wait_sendable 60
    center_cursor
    if ! aui fill '#ya-input' '拍完照我还在看哪' >/dev/null 2>&1; then
        fail "输入框填不进去"
        return 1
    fi
    if ! aui click '#ya-send' >/dev/null 2>&1; then
        fail "点不到「发送」"
        return 1
    fi
    if ! wait_mark '照片拍完了' 120; then
        fail "拍照之后那一轮没等到回显回复"
        return 1
    fi
    LK_LOG=$(aui text '#ya-log' 2>/dev/null | tr '\n' ' ' | cut -c1-2000)
    note "04 聊天文本：$LK_LOG"
    shot 05-look-after-photo.png
    note "04 图：$OUT/05-look-after-photo.png（$(wc -c < "$OUT/05-look-after-photo.png") 字节）"
}

# ---------- 引擎侧读数 ----------
read_engine_readings() {
    echo "== 读数：桩模型的系统提示词统计 + 世界信息源日志 =="
    local ctx_lines
    # 桩日志每行前面有时间戳（log_line 加的），所以按 `context day_hits=` 捞，别锚行首。
    ctx_lines=$(grep -a 'context day_hits=' "$STUB_LOG" 2>/dev/null || true)
    printf '%s\n' "${ctx_lines:-（没有 context 行）}" | sed 's/^/  /' | tee -a "$RESULT"
    if [ -n "$ctx_lines" ]; then
        kv plain_context "$(printf '%s\n' "$ctx_lines" | grep -a 'photo_turn=0' | tail -1)"
        kv photo_context "$(printf '%s\n' "$ctx_lines" | grep -a 'photo_turn=1' | tail -1)"
    fi
    local reg aim
    reg=$(last_log '世界信息源已注册')
    aim=$(last_log '世界信息源取景')
    note "注册日志：${reg:-（没读到）}"
    note "取景日志：${aim:-（没读到）}"
    kv register_log "$reg"
    kv aim_log "$aim"
    # 实拍照片落盘在哪、多大（缩略图 src 指向磁盘上的 PNG，字节数就是真拍到了）
    local files
    files=$(find "${VB_RUN_DIR:-run}/apricity" -path '*yumoai*photos*' -name '*.png' -type f 2>/dev/null | sort | tail -3)
    note "照片落盘文件："
    printf '%s\n' "$files" | while IFS= read -r f; do
        note "  $f（$(wc -c < "$f" | tr -d ' ') 字节）"
    done
    local newest
    newest=$(printf '%s\n' "$files" | tail -1)
    if [ -n "$newest" ] && [ -f "$newest" ]; then
        kv photo_file "$newest"
        kv photo_bytes "$(wc -c < "$newest" | tr -d ' ')"
    fi
    # 两轮的回复文本也要进 scene.txt，门禁直接读它
    kv plain_reply "$PL_LOG"
    kv photo_reply "$PH_LOG"
    kv look_reply_after "$LK_LOG"
}

# ---------- 主流程 ----------
main() {
    ensure_xdotool || fail "xdotool 装不上，世界点击做不了"
    enter_world
    read_city || { fail "找不到城坐标，后面拍不了"; exit 1; }
    camera_over_city
    yumoai_on || { fail "yumoai 没起，拍照链路做不了"; exit 1; }
    sleep 2
    shot01_chat || true
    shot02_plain_turn || true
    shot03_photo_turn || true
    shot04_look_after_photo || true
    read_engine_readings || true
    note "== 场景结束，读数见 $RESULT 与 $SCENE_TXT =="
}

main "$@"
