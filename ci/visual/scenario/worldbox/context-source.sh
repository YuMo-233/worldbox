#!/usr/bin/env bash
# 场景：世界信息上下文来源（scene = worldbox/context-source，Item 191）
#
# 验的是「拍照 / 聊天两轮的世界读数都从 ContextSource 走」这条链：
#   进沙盘 → 起 yumoai（桩模型）→ V 开面板 → 点 yumoai 自带的 #ya-photo →
#   取景框 → 左键拍（aimForPhoto 给出取景坐标）→ 面板回来 →
#   问「我在看哪」→ 桩模型把系统提示词里的读数回显出来。
#
# 为什么这条链值得上云（而不是单测就够了）：取景坐标是按下快门那一刻由客户端自己算的
# （屏幕射线 / 方块命中 / 候选实体），单测只能喂假数据；「这一轮是拍照轮」由 yumoai 拼在
# 系统提示词里，只有真请求飞出去、桩模型真读到，才算接上了。
#
# 判据全在 context-source-gate.sh 里读日志 / 桩日志断言，本脚本只负责把状态做出来、
# 把证据留下（截图落盘，不读像素；看图归人）。
#
# 环境变量（云端由 reusable workflow 注入）：
#   VB_LIB_DIR   mc-adb 的 .github/visual 目录
#   VB_OUT_DIR   产物目录（scene.txt / 读数 / 桩日志都在这）
#   VB_RUN_LOG   客户端 stdout 落盘位置
#   VB_RUN_DIR   gradle 的 run 目录
#   VB_WORLD_SEED 世界种子，默认 20261206（固定种子，基线可比）
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
AUI_PY="$HERE/../../aui_dom.py"
: "${VB_LIB_DIR:?VB_LIB_DIR 未设置：云端由 reusable workflow 注入，本地跑请指向 mc-adb 的 .github/visual 目录}"

SEED="${VB_WORLD_SEED:-20261206}"
# visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn），不能当输出目录；本场景只记不用。
OUT_ARG=""
case "${1:-}" in
    "" | en_us | zh_cn) ;;
    *) OUT_ARG="$1" ;;
esac
OUT="${OUT_ARG:-${VB_SHOT_DIR:-docs/debug_shots/context-source}}"
RESULT="${VB_OUT_DIR:-build}/context-source-readings.txt"
SCENE_TXT="${VB_OUT_DIR:-build}/context-source-scene.txt"
STUB_LOG="${VB_OUT_DIR:-build}/stub-requests.log"
LOG="${VB_RUN_LOG:-${VB_OUT_DIR:-build}/client.log}"
MARK="${VB_OUT_DIR:-build}/.context-source-mark"
mkdir -p "$OUT" "$(dirname "$RESULT")"
: >"$RESULT"
: >"$SCENE_TXT"
rm -f "$MARK"
touch "$MARK"

# three-cities.sh 只当库用（VB_SCENE_LIB_ONLY=1 提前返回）：拿 srv / cli / shot / tp / diag 等 helper。
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh" "$OUT"
WORLD="${VB_WORLD_NAME:-context-source}"

note() { echo "$*" | tee -a "$RESULT"; }
fail() { echo "【FAIL】$*" | tee -a "$RESULT" >&2; }
kv() { printf '%s=%s\n' "$1" "$2" >>"$SCENE_TXT"; }
FLAGS=()
mark() { FLAGS+=("$1"); }

# ---------- 客户端日志（云端 UTF-8 / 本机 GBK 都兜） ----------
log_text() {
    [ -f "$LOG" ] || return 0
    if iconv -f UTF-8 -t UTF-8 "$LOG" >/dev/null 2>&1; then
        cat "$LOG"
    else
        iconv -f GBK -t UTF-8 -c "$LOG"
    fi
}
log_count() { local n; n=$(log_text | grep -acE -- "$1" 2>/dev/null); echo "${n:-0}"; }
wait_log() {
    local pattern="$1" timeout="${2:-60}" i
    for ((i = 0; i < timeout; i++)); do
        if log_text | grep -aqE -- "$pattern"; then
            note "  第 $((i + 1)) 次轮询命中日志：$pattern"
            return 0
        fi
        sleep 1
    done
    fail "${timeout}s 没等到日志：$pattern"
    return 1
}
last_log_matching() { log_text | grep -aE -- "$1" | tail -1; }

# ---------- 桩模型日志 ----------
stub_ready() { [ -f "$STUB_LOG" ] || return 1; }
wait_stub() {
    local pattern="$1" timeout="${2:-60}" i
    for ((i = 0; i < timeout; i++)); do
        if stub_ready && grep -aqE -- "$pattern" "$STUB_LOG"; then
            note "  第 $((i + 1)) 次轮询命中桩日志：$pattern"
            return 0
        fi
        sleep 1
    done
    fail "${timeout}s 没等到桩日志：$pattern（$STUB_LOG）"
    return 1
}

# ---------- 界面 / AUI ----------
aui() { python3 "$AUI_PY" "$@" 2>/dev/null || true; }
aui_ready() { python3 "$AUI_PY" ready >/dev/null 2>&1; }
wait_chat() {
    local timeout="${1:-60}" i
    for ((i = 0; i < timeout; i++)); do
        aui_ready && return 0
        sleep 1
    done
    return 1
}
ensure_chat() {
    aui_ready && return 0
    # 按键走 /api/input/key：AI 态下 InputInjector 的 injecting 标志让 AiControl 放行。
    vb_post /api/control '{"state":"ai"}' >/dev/null 2>&1
    sleep 1
    vb_post /api/input/key '{"key":"V"}' >/dev/null 2>&1
    wait_chat "${1:-60}"
}
screen_json() { vb_get /api/screen/state; }
panel_open() { case "$1" in *ChatScreen*) return 0;; *) return 1;; esac; }
wait_panel() { # open|closed  秒
    local want="$1" timeout="${2:-30}" i st
    for ((i = 0; i < timeout * 2; i++)); do
        st=$(screen_json)
        if [ "$want" = open ]; then
            panel_open "$st" && aui_ready && return 0
        else
            panel_open "$st" || return 0
        fi
        sleep 0.5
    done
    return 1
}

# 窗口正中（窗口像素坐标）：拍照时 aimForPhoto 读的就是 mouseHandler 的位置，
# 钉在正中 = 钉在相机正下方那片地上，取景坐标才是确定的一块地而不是天空。
win_center() {
    local c
    c=$(screen_json | python3 -c 'import json,sys
try:
    d=json.load(sys.stdin)
    s=d.get("result") if isinstance(d.get("result"),dict) else d
    s=s["screen"] if isinstance(s.get("screen"),dict) else s
    w=s.get("width") or 0
    h=s.get("height") or 0
    sc=float(s.get("scale") or 1)
    px=int(w*sc) if w else 1280
    py=int(h*sc) if h else 800
    print("%d,%d" % (max(1, px // 2), max(1, py // 2)))
except Exception:
    print("640,400")' 2>/dev/null)
    [ -n "$c" ] || c="640,400"
    printf '%s' "$c"
}
center_cursor() {
    local c cx cy
    c=$(win_center); cx=${c%,*}; cy=${c#*,}
    vb_post /api/input/move "{\"x\":$cx,\"y\":$cy}" >/dev/null 2>&1
    sleep 0.5
    note "  光标钉到窗口正中：$cx,$cy"
}

# uirects 的头部行里读 GUI 视口（` gui=WxH`）；读不到回退 640x400（prep-photo 的窗口档位）。
gui_size() {
    local hdr gui
    hdr=$(last_log_matching 'uirects window=')
    gui=$(printf '%s' "$hdr" | grep -oE ' gui=[0-9]+x[0-9]+' | head -1 | sed 's/^ gui=//')
    printf '%s' "${gui:-640x400}"
}

# 最后一次 uirects dump 里某个选择器的完整 rect 行（读不到输出空）。
last_rect_line() {
    last_log_matching "uirects rect doc=yumoai/ai/chat-screen.html sel=$1 "
}
rect_field() { printf '%s' "$1" | grep -oE " $2=[^ ]+" | head -1 | cut -d= -f2; }

# 读「拍照」按钮矩形。#ya-photo 是 yumoai 自带的（Item 191 起 worldbox 不再注入自己的按钮）。
# 两个时序坑：① uirects 发在 AUI 就绪前 dump 到的是没算布局的占位矩形（x=0）；
# ② 「读得到一行」不等于「可以点」。所以 x<=0 就重新 dump，最多 10 次。
read_photo_rect() {
    local cur rx i
    for ((i = 1; i <= 10; i++)); do
        cur=$(last_rect_line '#ya-photo')
        if [ -n "$cur" ]; then
            rx=$(rect_field "$cur" x)
            if [ -n "$rx" ] && [ "$rx" -eq "$rx" ] 2>/dev/null && [ "$rx" -gt 0 ]; then
                printf '%s' "$cur"
                return 0
            fi
            note "  第 $i 次读到的还是占位矩形，重新 dump：$cur" >&2
        fi
        vb_cmd '/yumoai uirects' >/dev/null 2>&1
        sleep 0.5
    done
    last_rect_line '#ya-photo'
    return 1
}

# ---------- 场景 ----------
enter_world() {
    echo "== 1. 建世界（种子 $SEED） =="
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
    echo "== 1b. 铺三城（固定种子：天数 / 坐标可复现） =="
    srv "/worldbox setup three $SEED"
    sleep 3
    srv '/worldbox sim tick 40'
    # 速度钉在 1 倍：读数里的「- 速度：」才有数字（0 是「已暂停」，门禁 03c 要的是数字）
    srv '/worldbox sim speed 1'
    sleep 3
    srv '/execute in worldbox:sandbox run time set 6000'
    srv '/execute in worldbox:sandbox run weather clear'
    wait_in_sandbox || true
    check_in_sandbox
}

yumoai_on() {
    echo "== 2. 起 yumoai（桩模型，mmproj 占位由 prep-photo.sh 写好） =="
    cli '/yumoai on'
    if ! wait_log '引擎就绪' 240; then
        mark fail_engine
        return 1
    fi
    cli '/yumoai status'
    return 0
}

# 注册行是本 Item 的接口证据：客户端 setup 时注册、登出注销，id 固定 worldbox.world。
check_registered() {
    echo "== 2b. 上下文来源注册 =="
    if wait_log '世界信息上下文来源已注册（id=worldbox\.world）' 30; then
        mark registered
        note "  注册读数：$(log_count '世界信息上下文来源已注册（id=worldbox\.world）') 次"
    else
        mark fail_no_register
    fi
}

photo_turn() {
    echo "== 3. 开面板 → 点 yumoai 自带的「拍照」 =="
    if ! ensure_chat 90; then
        mark fail_no_panel
        fail "聊天面板打不开（#ya-send 不在 DOM 里）"
        return 1
    fi
    wait_log 'stage=SUMMARY status=ready' 20 || true
    cli '/yumoai uirects'
    local rect rx ry rw rh ax ay GUI
    if ! rect=$(read_photo_rect); then
        mark fail_no_photo_button
        fail "探针里没有 #ya-photo 的已结算矩形：${rect:-（空）}"
        return 1
    fi
    note "  #ya-photo rect：$rect"
    rx=$(rect_field "$rect" x); ry=$(rect_field "$rect" y)
    rw=$(rect_field "$rect" w); rh=$(rect_field "$rect" h)
    [ -n "$rw" ] && [ -n "$rh" ] && [ "$rw" -gt 0 ] && [ "$rh" -gt 0 ] || {
        mark fail_bad_rect; fail "按钮矩形读不全：$rect"; return 1; }
    ax=$((rx + rw / 2)); ay=$((ry + rh / 2))
    GUI=$(gui_size)
    note "  按钮中心 GUI ($ax, $ay)；GUI 视口 $GUI"
    kv photo_rect "$rect"
    kv gui "$GUI"

    echo "== 3b. 点「拍照」→ 等取景框 =="
    vb_post /api/input/tap "{\"x\":$ax,\"y\":$ay}" | tee -a "$RESULT"
    echo
    wait_panel closed 20 || note "  【注意】面板 10 秒内没关（拍照模式可能没进）"
    if ! wait_log '\[yumoai-ai\] 进入拍照模式。' 30; then
        mark fail_no_photo_mode
        return 1
    fi
    mark photo_mode
    if ! wait_log '\[yumoai-ai\] 取景框已画出：gui=[0-9]+x[0-9]+' 30; then
        mark fail_no_viewfinder
        return 1
    fi
    mark viewfinder
    shot_valid '01-viewfinder.png'

    echo "== 3c. 左键拍（GUI 正中；拍照模式没有界面，只能走 /api/input/tap） =="
    center_cursor
    local cx cy
    cx=$(( ${GUI%%x*} / 2 )); cy=$(( ${GUI##*x} / 2 ))
    vb_post /api/input/tap "{\"x\":$cx,\"y\":$cy}" | tee -a "$RESULT"
    echo
    note "  拍摄点 GUI ($cx, $cy)"
    if ! wait_log '\[yumoai-ai\] 照片已发送：PNG [0-9]+' 60; then
        mark fail_no_photo
        return 1
    fi
    mark photo_sent
    note "  拍照链读数："
    log_text | grep -aE '进入拍照模式|取景框已画出|照片已发送|上下文来源已注册' | tail -5 | sed 's/^/    /' | tee -a "$RESULT"
    # 照片本体落盘位置（证据用，不读像素）
    local photo
    photo=$(find "${VB_RUN_DIR:-run}" -path '*yumoai/ai/photos/*.png' -newer "$MARK" -print 2>/dev/null | sort | tail -1)
    kv photo_file "${photo:-}"
    note "  实拍照片：${photo:-（没找到）}"
    # 桩模型收到的拍照轮读数：证明 aimForPhoto 给的取景坐标真的进了系统提示词
    if wait_stub 'photo coord=' 60; then
        mark stub_photo
        note "  桩拍照轮：$(grep -a 'photo coord=' "$STUB_LOG" | tail -1)"
    else
        mark fail_stub_photo
    fi
    return 0
}

chat_turn() {
    echo "== 4. 拍完追问「我在看哪」 =="
    if ! wait_panel open 60; then
        mark fail_panel_back
        fail "拍完面板没回来"
        return 1
    fi
    wait_log 'stage=SUMMARY status=ready' 20 || true
    shot_valid '02-after-photo.png'
    local prev n i want reply
    prev=$(log_count '本轮回复 ')
    aui fill '#ya-input' '我在看哪'
    aui click '#ya-send'
    note "  已发送：「我在看哪」（发送前收尾计数 $prev）"
    for ((i = 0; i < 90; i++)); do
        n=$(log_count '本轮回复 ')
        [ "${n:-0}" -gt "${prev:-0}" ] && break
        sleep 2
    done
    if [ "${n:-0}" -le "${prev:-0}" ]; then
        mark fail_no_reply
        fail "180s 没等到本轮收尾（本轮回复 N 字 没出现）"
        return 1
    fi
    want=$(last_log_matching '本轮回复 [0-9]+ 字' | sed -nE 's/.*本轮回复 ([0-9]+) 字.*/\1/p')
    note "  客户端报本轮回复 ${want:-?} 字"
    if [ "${want:-0}" -gt 0 ]; then
        for ((i = 0; i < 20; i++)); do
            reply=$(aui ailast "$want")
            [ "${#reply}" -ge $((want - 1)) ] && break
            sleep 2
        done
    fi
    [ -n "${reply:-}" ] || reply=$(aui ai_reply '我在看哪' 0)
    kv reply "$(printf '%s' "${reply:-}" | tr '
	' '  ')"
    note "  本轮回复：${reply:-（空）}"
    aui text '#ya-log' >"$OUT/ya-log.txt" 2>/dev/null || true
    shot_valid '03-after-ask.png'
    if [ -z "${reply:-}" ]; then
        mark fail_empty_reply
    else
        mark reply
    fi
    # 聊天轮的读数：证明照片没进历史时，「最近一次拍照对准」自己带出了坐标
    if wait_stub 'world coord=' 60; then
        mark stub_world
        note "  桩聊天轮：$(grep -a 'world coord=' "$STUB_LOG" | tail -1)"
    else
        mark fail_stub_world
    fi
    grep -a 'photo coord=\|world coord=' "$STUB_LOG" 2>/dev/null | tee -a "$RESULT"
    return 0
}

echo "== 0. 接口自检 =="
vb_get /api/health | tee -a "$RESULT"; echo
note "种子 $SEED，世界 $WORLD，输出 $OUT"

enter_world
yumoai_on || true
check_registered
photo_turn || true
chat_turn || true

echo "== 5. 场景自检 =="
scene=ok
for flag in registered photo_mode viewfinder photo_sent stub_photo reply stub_world; do
    case " ${FLAGS[*]-} " in
        *" $flag "*) ;;
        *) scene="fail_no_$flag" ;;
    esac
done
kv flags "${FLAGS[*]}"
kv scene "$scene"
note "场景自检：$scene（flags: ${FLAGS[*]}）"
note "读数文件：$RESULT；scene.txt：$SCENE_TXT"
sed 's/^/  /' "$SCENE_TXT" | tee -a "$RESULT"
if [ "$scene" != ok ]; then
    fail "场景自检不是 ok —— 门禁照样会判红，这里不凑绿"
    exit 1
fi
