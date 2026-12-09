#!/usr/bin/env bash
# photo-pin-gate.sh —— worldbox「拍照与标点」云端判据（G264~G269 云端可判部分）
#
# 跑在 visual-shot.yml 的最后一步：客户端已经停了，只能读文件，不许再发指令。
# 输入：
#   $VB_OUT_DIR/photo-readings.txt   photo-pin.sh 的读数（DOM 包围盒、screen 状态、预填）
#   $VB_OUT_DIR/client.log           客户端日志（进模式 / 拍照 / 标点 / 注入）
#   $VB_OUT_DIR/stub-requests.log    桩模型逐请求日志（G268 口径 A）
#   $VB_SHOT_DIR/*.png               截图（非黑比例自己重算，不依赖 png-stats.txt）
# 输出：$VB_OUT_DIR/photo-pin-gate.txt，任何一条 FAIL → 退出码 1。
set -uo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
OUT="${VB_OUT_DIR:-build}"
SHOTS="${VB_SHOT_DIR:-$OUT/shots}"
READING="$OUT/photo-readings.txt"
CLIENT_LOG="${VB_RUN_LOG:-$OUT/client.log}"
STUB_LOG="$OUT/stub-requests.log"
RESULT="$OUT/photo-pin-gate.txt"
mkdir -p "$OUT"
: > "$RESULT"

PASSES=0
FAILS=0
note() { echo "$*" | tee -a "$RESULT"; }
ok()   { PASSES=$((PASSES + 1)); echo "  [PASS] $*" | tee -a "$RESULT"; }
bad()  { FAILS=$((FAILS + 1));  echo "  [FAIL] $*" | tee -a "$RESULT"; }

STATS_PY=""
for cand in "$HERE/../../png_stats.py" "ci/visual/png_stats.py" "ci-visual/.github/visual/png_stats.py"; do
    [ -f "$cand" ] && { STATS_PY="$cand"; break; }
done

# 截图非黑比例（画面有内容才谈得上判据）
nonblack() {
    local png="$1"
    [ -f "$png" ] || { echo ""; return 0; }
    [ -n "$STATS_PY" ] || { echo ""; return 0; }
    python3 "$STATS_PY" "$png" 2>/dev/null | sed -nE 's/.*nonblack=([0-9.]+).*/\1/p'
}
# 读图并判「存在且非黑」，名字进输出
shot_ok() {
    local name="$1" png="$SHOTS/$1" ratio
    if [ ! -f "$png" ]; then bad "$name 没生成"; return 1; fi
    ratio=$(nonblack "$png")
    if [ -z "$ratio" ]; then
        ok "$name 存在（$(wc -c < "$png") 字节，png_stats 不可用，未算非黑）"
        return 0
    fi
    if awk -v r="$ratio" 'BEGIN{exit !(r+0 >= 0.90)}'; then
        ok "$name 存在（$(wc -c < "$png") 字节，nonblack=$ratio）"
        return 0
    fi
    bad "$name nonblack=$ratio < 0.90（画面基本是黑的）"
    return 1
}
# 从读数里抠一行
read_line() { [ -f "$READING" ] && grep -a -- "$1" "$READING" | tail -1; }

[ -f "$READING" ] && note "读数文件：$READING" || note "【注意】没有读数文件 $READING（场景脚本可能很早就挂了）"
[ -f "$CLIENT_LOG" ] && note "客户端日志：$CLIENT_LOG" || note "【注意】没有客户端日志 $CLIENT_LOG"

# ---------------------------------------------------------------- G264 聊天框两按钮
note ""
note "== G264 聊天框两按钮 =="
shot_ok 01-chat-buttons.png
boxes=$(grep -a '#wb-pin-button\|#wb-photo-button\|#ya-input' "$READING" 2>/dev/null | head -20 || true)
note "  DOM 读数："
[ -n "$boxes" ] && printf '%s\n' "$boxes" | sed 's/^/    /' | tee -a "$RESULT"
pin_w=$(printf '%s\n' "$boxes" | sed -nE 's/.*#wb-pin-button.* w=([0-9]+).*/\1/p' | head -1)
photo_w=$(printf '%s\n' "$boxes" | sed -nE 's/.*#wb-photo-button.* w=([0-9]+).*/\1/p' | head -1)
input_w=$(printf '%s\n' "$boxes" | sed -nE 's/.*#ya-input.* w=([0-9]+).*/\1/p' | head -1)
input_missing=$(printf '%s\n' "$boxes" | grep -c '#ya-input 找不到' || true)
# 「按钮被撑成整行」的阈值取决于 GUI 宽度（窗口尺寸跟着 runner 走，不写死 427）。
# 01 读数里的 screen 行 width/height 已是 GUI 缩放后的值，直接拿来用。
gui_w=$(read_line '01 screen=' | sed -nE 's/.* ([0-9]+)x([0-9]+) scale=.*/\1/p' | head -1)
case "${gui_w:-}" in ''|*[!0-9]*) gui_w=427 ;; esac
half=$((gui_w / 2))
note "  GUI 宽 $gui_w → 按钮宽阈值 0 < w ≤ $half，输入框阈值 w > $((gui_w / 4))"
if [ -n "$pin_w" ] && [ "$pin_w" -gt 0 ] && [ "$pin_w" -le "$half" ]; then
    ok "「标点」按钮宽 $pin_w GUI px（0 < w ≤ $half，没被撑成整行）"
else
    bad "「标点」按钮宽 '${pin_w:-未读到}' GUI px（期望 0 < w ≤ $half）"
fi
if [ -n "$photo_w" ] && [ "$photo_w" -gt 0 ] && [ "$photo_w" -le "$half" ]; then
    ok "「拍照」按钮宽 $photo_w GUI px（0 < w ≤ $half）"
else
    bad "「拍照」按钮宽 '${photo_w:-未读到}' GUI px（期望 0 < w ≤ $half）"
fi
if [ "$input_missing" != "0" ]; then
    bad "输入框 #ya-input 被挤没了"
elif [ -n "$input_w" ] && [ "$input_w" -gt $((gui_w / 4)) ]; then
    ok "输入框宽 $input_w GUI px（> $((gui_w / 4))，没被按钮挤掉）"
else
    bad "输入框宽 '${input_w:-未读到}' GUI px（期望 > $((gui_w / 4))）"
fi

# ---------------------------------------------------------------- G265 拍照模式取景框
note ""
note "== G265 拍照模式（取景框 + 光标十字） =="
shot_ok 02-photo-mode.png
if grep -aq '进拍照模式' "$CLIENT_LOG" 2>/dev/null; then
    ok "客户端日志有「进拍照模式」"
else
    bad "客户端日志没有「进拍照模式」"
fi
mode_line=$(read_line '02 进模式后')
note "  $mode_line"
if printf '%s' "$mode_line" | grep -q 'screen=None'; then
    ok "拍照模式里界面已关（screen=None，取景框能画出来）"
else
    bad "拍照模式里还有界面开着：$(printf '%s' "$mode_line" | cut -c1-90)"
fi
cursor_line=$(read_line '02 光标')
note "  $cursor_line"
if printf '%s' "$cursor_line" | grep -q '"ok":true\|"ok": true'; then
    ok "光标已钉到窗口中心（取景框十字有位置）"
else
    bad "光标没钉上：$(printf '%s' "$cursor_line" | cut -c1-90)"
fi
note "  （取景框是客户端自己画的，非黑比例说明不了它有没有画 → 下面直接量像素）"
gui_h=$(read_line '01 screen=' | sed -nE 's/.* ([0-9]+)x([0-9]+) scale=.*/\2/p' | head -1)
gui_scale=$(read_line '01 screen=' | sed -nE 's/.* scale=([0-9.]+).*/\1/p' | head -1)
case "${gui_h:-}" in ''|*[!0-9]*) gui_h=240 ;; esac
case "${gui_scale:-}" in ''|*[!0-9.]*) gui_scale=2 ;; esac
probe_out=$(python3 "$HERE/../../frame_probe.py" "$SHOTS/02-photo-mode.png" \
    --gui-w "$gui_w" --gui-h "$gui_h" --scale "$gui_scale" 2>/dev/null)
while IFS= read -r line; do [ -n "$line" ] && note "  $line"; done <<< "$probe_out"
tl=$(printf '%s\n' "$probe_out" | sed -nE 's/.*TL=([0-9.]+).*/\1/p')
tr=$(printf '%s\n' "$probe_out" | sed -nE 's/.*TR=([0-9.]+).*/\1/p')
bl=$(printf '%s\n' "$probe_out" | sed -nE 's/.*BL=([0-9.]+).*/\1/p')
br=$(printf '%s\n' "$probe_out" | sed -nE 's/.*BR=([0-9.]+).*/\1/p')
h_run=$(printf '%s\n' "$probe_out" | sed -nE 's/.*h_run=([0-9]+).*/\1/p')
v_run=$(printf '%s\n' "$probe_out" | sed -nE 's/.*v_run=([0-9]+).*/\1/p')
top_px=$(printf '%s\n' "$probe_out" | sed -nE 's/.*topline_white_px=([0-9]+).*/\1/p')
# 判据来源：PhotoOverlay 的四角折线 MARGIN=16 / CORNER=30 / THICK=3、光标十字 CROSS_RADIUS=10、
# 顶部两行提示字。对照组是 01-chat-buttons.png（没有覆盖层）：四角 0.00~0.09、十字 0、文字带 767。
if [ -n "$tl" ] && awk -v a="$tl" -v b="$tr" -v c="$bl" -v d="$br" 'BEGIN{exit !(a>=0.9 && b>=0.9 && c>=0.9 && d>=0.9)}'; then
    ok "取景框四角折线画出来了（白像素占比 TL=$tl TR=$tr BL=$bl BR=$br，阈值 ≥0.90）"
else
    bad "取景框四角没量到：TL=${tl:-?} TR=${tr:-?} BL=${bl:-?} BR=${br:-?}（阈值 ≥0.90）"
fi
if [ -n "$h_run" ] && [ -n "$v_run" ] && [ "$h_run" -ge 20 ] && [ "$v_run" -ge 10 ]; then
    ok "光标十字画出来了（窗口正中横杠 $h_run px / 竖杠 $v_run px）"
else
    bad "光标十字没量到：h_run=${h_run:-?} v_run=${v_run:-?}"
fi
if [ -n "$top_px" ] && [ "$top_px" -ge 1500 ]; then
    ok "顶部提示行有字（近白像素 $top_px，对照无覆盖层 767）"
else
    bad "顶部提示行没量到字：近白像素 ${top_px:-?}（阈值 ≥1500）"
fi

# ---------------------------------------------------------------- G266 照片回执 + AI 引用坐标
note ""
note "== G266 照片气泡与 AI 引用坐标 =="
shot_ok 03-photo-reply.png
shoot_line=$(grep -a '拍照 .*PNG' "$CLIENT_LOG" 2>/dev/null | tail -1)
note "  拍照日志：${shoot_line:-（无）}"
if printf '%s' "$shoot_line" | grep -qE '拍照 .*PNG [0-9]+ 字节'; then
    ok "拍照落到了 PNG（$(printf '%s' "$shoot_line" | sed -nE 's/.*PNG ([0-9]+) 字节/\1/p') 字节）"
else
    bad "日志里没有「拍照 … PNG … 字节」"
fi
photo_box=$(read_line '03 气泡 DOM')
note "  $photo_box"
# 缩略图判据：看 .ya-photo 的 src 能不能指到磁盘上带字节的 PNG。
# 为什么不看盒高：AUI 的 img 是替换元素，盒高走 CSS（#ya-log .ya-photo 有 min-height:36px），
# 上一次读到 256x34 —— 宽度已撑满，但高度是 CSS 给的，不是图的固有比例，
# 所以单看盒高会误判成「图没加载」。观感（缩略图比例）属于本机人眼验收，云端只判结构。
px_w=$(printf '%s' "$photo_box" | awk 'NF>=4{print $(NF-1)}')
px_h=$(printf '%s' "$photo_box" | awk 'NF>=4{print $NF}')
src_line=$(read_line '03 缩略图 src')
file_line=$(read_line '03 缩略图文件')
note "  $src_line"
note "  $file_line"
src_ok=0
src_val=$(printf '%s' "$src_line" | sed 's/^03 缩略图 src：//')
if printf '%s' "$src_val" | grep -qE 'photos/.*\.png'; then
    ok "气泡里的 <img class=\"ya-photo\"> src 指向照片文件：$src_val"
    src_ok=1
else
    bad "气泡里没有照片 img（或 src 读不到）：${src_val:-（空）}"
fi
if printf '%s' "$file_line" | grep -qE '[0-9]{4,} 字节'; then
    bytes=$(printf '%s' "$file_line" | sed -nE 's/.*（([0-9]+) 字节）/\1/p')
    ok "照片文件真落盘了（$bytes 字节）"
    thumb_ok=1
else
    bad "照片文件没在磁盘上找到带字节的 PNG：$file_line"
    thumb_ok=0
fi
if [ -n "$px_w" ] && [ -n "$px_h" ] && [ "$px_w" -gt 0 ] && [ "$px_h" -gt 0 ]; then
    ok "缩略图元素有布局（${px_w}x${px_h} GUI px；高度由 CSS 定，比例观感本机人眼看 03-photo-reply.png）"
else
    bad "缩略图元素没量到布局：${px_w:-?}x${px_h:-?}"
fi
[ "$src_ok" = "1" ] && [ "$thumb_ok" = "1" ] && note "  （缩略图结构判据过；像素比例/观感不属云端判定范围）"
log_line=$(read_line '03 ya-log')
if printf '%s' "$log_line" | grep -q '你给的是坐标'; then
    ok "AI 回复里引用了坐标：$(printf '%s' "$log_line" | grep -o '你给的是[^。]*' | head -1)"
else
    bad "AI 回复里没有坐标：$(printf '%s' "$log_line" | cut -c1-120)"
fi

# ---------------------------------------------------------------- G267 标点后发言带坐标与城名
note ""
note "== G267 标点 → 发言带坐标与城名 =="
shot_ok 04-pin.png
pin_line=$(grep -a 'worldbox\] 标点 ' "$CLIENT_LOG" 2>/dev/null | tail -1)
note "  落点日志：${pin_line:-（无）}"
pin_owner=$(printf '%s' "$pin_line" | sed -nE 's/.*owner=([0-9-]+).*/\1/p')
if printf '%s' "$pin_line" | grep -qE '标点 （坐标 [0-9-]+, [0-9-]+'; then
    ok "标点落到了世界坐标：$(printf '%s' "$pin_line" | sed -nE 's/.*(（坐标 [^）]*）).*/\1/p')"
else
    bad "日志里没有「标点 （坐标 x, z，…）」：$(printf '%s' "$pin_line" | cut -c1-120)"
fi
if [ -n "$pin_owner" ] && [ "$pin_owner" != "0" ]; then
    ok "落点归属 owner=$pin_owner $(printf '%s' "$pin_line" | sed -nE 's/.*(（owner=.*）).*/\1/p')"
else
    bad "落点没归属（owner=${pin_owner:-未读到}，城名判不出来）"
fi
prefill_line=$(read_line '04 输入框 textContent')
note "  $prefill_line"
note "  （AUI 调试服 DOM.getText 只回 textContent，input 的 value 读不到 → 预填按下面「发出去的那句」判）"
sent_line=$(read_line '04 发言后 ya-log')
if printf '%s' "$sent_line" | grep -q '（坐标 [0-9-]*, [0-9-]*，在「.*」附近）'; then
    ok "预填生效：发言气泡里是「（坐标 x, z，在「城名」附近）…」"
else
    bad "发言气泡里没有预填的坐标+城名：$(printf '%s' "$sent_line" | cut -c1-160)"
fi
if printf '%s' "$sent_line" | grep -q '我想说的是这里'; then
    ok "发言带上了标点预填的「我想说的是这里」"
else
    bad "聊天记录里没有「我想说的是这里」（预填没生效或没发出去）"
fi
engine_line=$(read_line '04 引擎侧读数')
if printf '%s' "$engine_line" | grep -qE 'pin coord=[0-9]+,[0-9]+.*city=[^ -]'; then
    ok "引擎侧收到带坐标与城名的发言：$(printf '%s' "$engine_line" | sed 's/^04 引擎侧读数：//' | cut -c1-110)"
else
    bad "引擎侧没有带坐标+城名的 pin 请求：$(printf '%s' "$engine_line" | cut -c1-140)"
fi

# ---------------------------------------------------------------- G268 连发三张
note ""
note "== G268 连发三张（口径 A） =="
if [ ! -f "$STUB_LOG" ]; then
    bad "没有桩模型请求日志 $STUB_LOG"
else
    shot_ok 05-burst.png || true
    BURST_LOG="$OUT/burst-requests.log"
    if [ -f "$BURST_LOG" ]; then
        note "  连拍逐请求（$BURST_LOG）："
        cat "$BURST_LOG" | sed 's/^/    /' | tee -a "$RESULT"
    else
        note "  （没有 $BURST_LOG，退回看末 6 行原始日志）"
        grep -a 'messages ' "$STUB_LOG" | tail -6 | sed 's/^/    /' | tee -a "$RESULT"
    fi
    # 连拍那三张：场景脚本已经把三张对应的请求单独抄进 burst-requests.log
    last3=$(cat "$BURST_LOG" 2>/dev/null)
    images_col=$(printf '%s\n' "$last3" | sed -nE 's/.*images=([0-9]+).*/\1/p')
    bytes_col=$(printf '%s\n' "$last3" | sed -nE 's/.*body_bytes=([0-9]+).*/\1/p')
    status_col=$(printf '%s\n' "$last3" | sed -nE 's/.*status=([0-9]+).*/\1/p')
    n_img=$(printf '%s\n' "$images_col" | grep -c . || true)
    if [ "$n_img" = "3" ] && [ "$(printf '%s\n' "$images_col" | grep -c '^1$' || true)" = "3" ]; then
        ok "连发三次各 1 张图（三次 images 都是 1 → 历史只留文字，没把旧图带上）"
    else
        bad "连发三次的 images 序列 = $(printf '%s\n' "$images_col" | tr '\n' ' ')（期望 1 1 1）"
    fi
    if [ "$(printf '%s\n' "$status_col" | grep -c '^200$' || true)" = "3" ]; then
        ok "三次请求都是 200（没有 5xx）"
    else
        bad "请求状态 = $(printf '%s\n' "$status_col" | tr '\n' ' ')（期望 200 200 200）"
    fi
    note "  逐请求请求体字节：$(printf '%s\n' "$bytes_col" | tr '\n' ' ')"
    note "  token：桩模型返回固定 usage（input_tokens=8 / output_tokens=24），是假值；"
    note "        真引擎下的 token 读数要本机跑 tools/g268_engine_tap.py，这份读数里没有。"
fi

# ---------------------------------------------------------------- G269 回归
note ""
note "== G269 既有界面行为（AUI 文档增删 + 关闭/发送） =="
los_off=$(read_line 'hud off 后')
hud_on=$(read_line 'hud on 后')
log_off=$(read_line 'log off 后')
panel_off=$(read_line 'panel off 后')
close_line=$(read_line '点「关闭」后')
send_count=$(read_line 'G269 发送后含那句话')
send_tail=$(read_line 'G269 发送后 ya-log（尾部')
for l in "$los_off" "$hud_on" "$log_off" "$panel_off"; do
    [ -n "$l" ] && note "  $l"
done
if printf '%s' "$los_off" | grep -q 'status=0'; then
    ok "/worldbox ui hud off 后 status 文档拆掉"
else
    bad "/worldbox ui hud off 后 status 文档还在：$(printf '%s' "$los_off" | cut -c1-100)"
fi
if printf '%s' "$hud_on" | grep -qE 'status=[1-9]'; then
    ok "/worldbox ui hud on 后 status 文档回来"
else
    bad "/worldbox ui hud on 后 status 文档没回来：$(printf '%s' "$hud_on" | cut -c1-100)"
fi
if printf '%s' "$log_off" | grep -q 'eventlog=0'; then
    ok "/worldbox log off 只拆 eventlog"
else
    bad "/worldbox log off 没拆 eventlog：$(printf '%s' "$log_off" | cut -c1-100)"
fi
if printf '%s' "$panel_off" | grep -q 'panel=0'; then
    ok "/worldbox ui panel off 只拆 panel"
else
    bad "/worldbox ui panel off 没拆 panel：$(printf '%s' "$panel_off" | cut -c1-100)"
fi
if printf '%s' "$close_line" | grep -q 'screen=$'; then
    ok "点「关闭」后聊天屏关掉（screen 空）"
else
    bad "点「关闭」后还有界面：$(printf '%s' "$close_line" | cut -c1-100)"
fi
if printf '%s' "$send_count" | grep -qE '：[1-9][0-9]*$'; then
    ok "「发送」后聊天记录里出现那句话"
    note "  $(printf '%s' "$send_tail" | cut -c1-200)"
else
    bad "「发送」后聊天记录里没有那句话（读数：${send_count:-（无）}）"
    [ -n "$send_tail" ] && note "  $(printf '%s' "$send_tail" | cut -c1-200)"
fi

note ""
note "== 汇总：PASS $PASSES / FAIL $FAILS =="
if [ "$FAILS" -gt 0 ]; then
    note "结论：门禁没过（见上面 [FAIL]）"
    exit 1
fi
note "结论：云端可判部分全过"
exit 0
