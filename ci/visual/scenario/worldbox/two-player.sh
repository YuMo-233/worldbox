#!/usr/bin/env bash
# Item 122 云端场景：一台专用服务端 + 两个真客户端（不同用户名 / 不同 aiscaffold 端口 / 不同运行目录），
# 两个玩家各自用自己的界面开一局：J 开设置页 → 点开始 → 点地面选点 → 点确定。
#
# 谁在哪：
#   A 端 = reusable workflow 用 runClient 起的那台（用户名 Dev，aiscaffold HTTP 25599，目录 run/）
#   B 端 = 本脚本起（runClient2，用户名 Alex，HTTP 25600，目录 run-client2/）
#   服务端 = 本脚本起（serverMp，控制台指令走 HTTP 25601，目录 run-server/）
#
# 铁律：玩家一次命令都不发。指令只有一条通道 —— 专用服务端自己的控制台（HTTP 25601 的 mc.runCommand，
# 以控制台身份、权限 4 执行）；两个客户端的 /api/clientcommand 一次都不碰。
#
# 用法：bash two-player.sh [lang] [--probe]
#   --probe 只验最小闭环（并发起三个 JVM、A 手点进服、B quickPlay 进服、用户名不同、控制台 op 生效），
#           不做界面开局、不拍图；用来省 run。
set -uo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"

REPO="$(cd "$HERE/../../../.." && pwd)"
cd "$REPO"

A_PORT="${VB_PORT:-25599}"
B_PORT=25600
SRV_PORT=25601
MC_PORT=25565
A_LOG="${VB_RUN_LOG:-$REPO/build/visual-client.log}"
RUN_DIR="${VB_RUN_DIR:-$REPO/run}"
OUT="${VB_SHOT_DIR:-$REPO/docs/debug_shots/two-player}"
ROOT="${VB_OUT_DIR:-$REPO/build/two-player}"
STATS_PY="${VB_LIB_DIR:-$HERE/../../}/png_stats.py"
AUI_PY="$HERE/../../aui_dom.py"
SEED="${VB_WORLD_SEED:-20261206}"
RESULT="$ROOT/two-player-readings.txt"
SRV_LOG="$ROOT/server.log"
B_LOG="$ROOT/client-b.log"
PROBE=0
for a in "$@"; do case "$a" in --probe) PROBE=1 ;; esac; done

mkdir -p "$OUT" "$ROOT"
: >"$RESULT"

# ── 记账 ───────────────────────────────────────────────────────────────────
note() { echo "$*" | tee -a "$RESULT" >/dev/null; }
reading() { echo "READING $*" >>"$RESULT"; }
step() { echo; echo "=== $* ==="; }

# ── 日志读取（云端 UTF-8，本机 GBK 双保险） ─────────────────────────────────
log_of() {
    local f="$1"
    [ -f "$f" ] || return 0
    if iconv -f UTF-8 -t UTF-8 "$f" >/dev/null 2>&1; then cat "$f"
    else iconv -f GBK -t UTF-8 "$f" 2>/dev/null || cat "$f"; fi
}
wait_in() { # file pattern seconds
    local f=$1 pat=$2 sec=${3:-60} i=0 n=$(( ${3:-60} * 2 ))
    while [ "$i" -lt "$n" ]; do
        log_of "$f" | grep -aqF -- "$pat" && return 0
        sleep 0.5; i=$((i + 1))
    done
    return 1
}
last_line() { # file pattern
    log_of "$1" | grep -aF -- "$2" | tail -1
}

# 最后一次转储里有几个可点框。按钮被置灰（canControl=false）时只剩折叠按钮一个，
# 这时设置页上点哪儿都是点空气——这条读数是「按钮到底灰没灰」的直接证据。
hitbox_dump_count() { # 日志文件
    log_of "$1" | awk '/setup-hitbox/{n++; next} {if (n > 0) best = n; n = 0} END{if (n > 0) best = n; print best + 0}'
}

# ── HTTP（按端口，不走 VB_BASE） ───────────────────────────────────────────
HTTP_TIMEOUT="${VB_HTTP_TIMEOUT:-60}"
h_get() { curl -sS --max-time "$HTTP_TIMEOUT" "http://127.0.0.1:$1$2"; }
h_post() { curl -sS --max-time "$HTTP_TIMEOUT" -H 'Content-Type: application/json' -X POST --data "$3" "http://127.0.0.1:$1$2"; }
call_on() { h_post "$1" /api/call "{\"name\":\"$2\",\"args\":$3}"; }
# 唯一允许的指令通道：专用服务端控制台
srv() { h_post "$SRV_PORT" /api/call "{\"name\":\"mc.runCommand\",\"args\":{\"command\":\"$(vb_json_str "$1")\"}}"; }
health() { h_get "$1" /api/health; }
health_has() { health "$1" | grep -qF -- "\"$2\":$3"; }

# ── 界面驱动 ───────────────────────────────────────────────────────────────
# stdin 吃 /api/screen/ui 的 JSON。mode:
#   screen            → 界面类简单名（无界面输出空）
#   click <文> [type] → 命中控件中心 "cx cy"（大小写不敏感子串匹配），找不到退出码 2
#   editbox           → 唯一的 EditBox "cx cy focused"
#   edittext          → 唯一的 EditBox 当前值
#   dump              → 全部控件一行一个
ui_py() {
    # 为什么绕一道临时文件：`python3 - <<'PY'` 是拿 stdin 当**程序源**读的，读完 stdin 就到 EOF，
    # 程序里再 sys.stdin.read() 永远是空串。实测（run 48431841224）就是这一条把 A 端卡了
    # 900 秒：每次读屏都 "ERR: 不是 JSON: "（stderr 被丢了）→ shell 收到空串 → 判成「加载中」。
    # 所以把 JSON 落临时文件、走 argv 递给 python，heredoc 只当程序源用。
    local f rc
    f=$(mktemp)
    cat >"$f"
    python3 - "$f" "$@" <<'PY'
import json, sys
path = sys.argv[1]
mode = sys.argv[2] if len(sys.argv) > 2 else "dump"
raw = open(path, "r", encoding="utf-8", errors="replace").read()
try:
    d = json.loads(raw)
except Exception:
    print("ERR: 不是 JSON: " + raw[:200], file=sys.stderr); sys.exit(3)
# 客户端路由把结果包在 {"ok":true,"result":{...}} 里 —— 实测不钻进去就永远读到空壳，
# 表现为「一直显示加载中」，白等 15 分钟（run 48425098312 就是这么废掉的）。
if isinstance(d.get("result"), dict):
    d = d["result"]
# 实测（run 48431841224）：/api/screen/ui 的界面名在 **字符串键 "screen"** 上
# （"screen":"net.minecraft...TitleScreen"），/api/screen/state 的界面名在 **对象键
# "screen"** 上（"screen":{"name":"...TitleScreen",...}）。上一版只认 "screen" 键名，
# 被对象型顶掉后再拿它当字符串用，TitleScreen 被判成"没有界面"，又白等 900 秒。
# 两个键都认，并且对象型优先取 name。
scr = d.get("screen")
if isinstance(scr, dict) or scr is None:
    scr = d.get("name")
    if scr is None and isinstance(d.get("screen"), dict):
        scr = d["screen"].get("name")
scr = scr or ""
# 出错时函数注册表回的是 {"ok":false,"error":"..."}，没有界面名 —— 必须显式喊出来，
# 否则「界面一直读不到」会被误当成「还在加载」。
# 只有应答自己说了 ok=false 才算错。世界里没有界面时 /api/screen/ui 是
# {"screen":null,"width":427,"height":240,"widgets":[]}，这是正常「没界面」，不能当报错 ——
# 否则 close_screens 每次都会误判成「接口报错了」并改走盲按（run 48437183883 两次都这么走）。
if d.get("ok") is False and not scr:
    msg = "ERR: " + str(d.get("error") or d.get("message") or d)[:200]
    if mode == "screen":
        print(msg); sys.exit(0)
    print(msg, file=sys.stderr); sys.exit(3)
w = d.get("widgets") or []
def text(it): return (it.get("text") or "")
def typ(it): return (it.get("type") or "")
if mode == "screen":
    print(scr); sys.exit(0)
if mode == "click":
    want = sys.argv[3].lower()
    only = (sys.argv[4].lower() if len(sys.argv) > 4 else "")
    for it in w:
        if only and typ(it).lower() != only: continue
        if want in text(it).lower():
            print("%d %d" % (it["x"] + it["w"] // 2, it["y"] + it["h"] // 2)); sys.exit(0)
    sys.exit(2)
if mode in ("editbox", "edittext"):
    for it in w:
        if typ(it).lower() == "editbox":
            if mode == "edittext":
                print(text(it)); sys.exit(0)
            print("%d %d %s" % (it["x"] + it["w"] // 2, it["y"] + it["h"] // 2, it.get("focused", False)))
            sys.exit(0)
    sys.exit(2)
for it in w:
    print(typ(it), json.dumps(text(it), ensure_ascii=False), it["x"], it["y"], it["w"], it["h"], it.get("active"))
PY
    rc=$?
    rm -f "$f"
    return "$rc"
}
screen_of() { h_get "$1" /api/screen/ui | ui_py screen; }
# 诊断用：原始应答 + HTTP 码 + 耗时 + curl 退出码（区分「加载中」「接口不通」「超时」）
raw_at() { # port path [截断长度]
    local out rc
    out=$(curl -sS --max-time "$HTTP_TIMEOUT" -w '\n<HTTP=%{http_code} t=%{time_total}>' "http://127.0.0.1:$1$2" 2>&1); rc=$?
    printf '%s rc=%d' "$(printf '%s' "$out" | tr -d '\r\n' | head -c "${3:-260}")" "$rc"
}
diag_screen() { # port
    local port=$1
    note "  [$port] health=$(raw_at "$port" /api/health 200)"
    note "  [$port] state =$(raw_at "$port" /api/screen/state 300)"
    note "  [$port] ui    =$(raw_at "$port" /api/screen/ui 300)"
}
tap_at() { # port x y
    # 坐标必须是整数：/api/input/tap 的两个参数声明成 int，服务端用 BigDecimal.intValueExact()
    # 强转，386.5 会被当场拒掉（"value 386.5 is not an int"）。而 hitbox 日志里的 cx/cy
    # 是浮点，直接透传 ⇒ 每次点击都 400，应答又被调用方 >/dev/null 吞了 ⇒ 表现成
    # 「点了没反应」（run 48439878908 两端开局全废在这里）。这里四舍五入，并把路由方式打出来。
    local port=$1 x y resp mode
    x=$(printf '%.0f' "$2"); y=$(printf '%.0f' "$3")
    resp=$(h_post "$port" /api/input/tap "{\"x\":$x,\"y\":$y}" 2>/dev/null)
    case "$resp" in
        *'"mode":"hook"'*) mode=hook;;
        *'"mode":"screen-event"'*) mode=screen-event;;
        *'"mode":"screen"'*) mode=screen;;
        *'"mode":"world"'*) mode=world;;
        *'"ok":false'*|"") mode="失败：$(printf '%s' "${resp:-没有应答}" | head -c 120)";;
        *) mode="?$(printf '%s' "$resp" | head -c 80)";;
    esac
    note "  [$port] tap($x,$y) → $mode"
    printf '%s' "$resp"
}
key_on() { h_post "$1" /api/input/key "{\"key\":\"$2\"}"; }
# 点一个文案命中 button 的控件
click_text() { # port 文案 [type]
    local port=$1 want=$2 kind=${3:-button} xy
    xy=$(h_get "$port" /api/screen/ui | ui_py click "$want" "$kind")
    [ -z "$xy" ] && return 1
    note "  [$port] 点「$want」@(${xy% *},${xy#* })"
    tap_at "$port" "${xy% *}" "${xy#* }" >/dev/null
    sleep 1
    return 0
}
# 关掉所有界面（回世界）。最多 3 次，每次 ESC。
close_screens() { # port label
    local port=$1 label=$2 i s
    for i in 1 2 3 4; do
        s=$(screen_of "$port")
        case "$s" in *ERR:*) note "  [$label] 界面接口报错了（$s），盲按两下 ESC"; key_on "$port" ESC >/dev/null; sleep 1; key_on "$port" ESC >/dev/null; sleep 1; return 0 ;; esac
        [ -z "$s" ] && { note "  [$label] 界面已关"; return 0; }
        note "  [$label] 还有界面 $s，按 ESC"
        key_on "$port" ESC >/dev/null
        sleep 1
    done
    note "  [$label] 界面没关干净（最后=$s）"
    return 1
}

# ── 拍图 ───────────────────────────────────────────────────────────────────
shot() { # 名字 端口
    local name=$1 port=$2 png="$OUT/$1.png" nb=NA
    if curl -sS --max-time 120 -o "$png" "http://127.0.0.1:$port/api/screen/shot" && [ -s "$png" ]; then
        nb=$(python3 "$STATS_PY" "$png" 2>/dev/null | sed -n 's/.*nonblack=\([0-9.]*\).*/\1/p')
        note "  拍图 $name → $png ($(wc -c <"$png")B, nonblack=${nb:-NA})"
    else
        note "  拍图 $name 失败（取图 HTTP 出错或空文件）"
    fi
    reading "shot.$name=file=$png nonblack=${nb:-NA}"
}

# ── 起进程（每次 gradle 各自 project-cache-dir，免得两个 run 任务抢同一份构建缓存） ──
JAVA_BEFORE="$(pgrep -x java | sort | tr '\n' ' ')"
B_GRADLE_PID=""
SRV_GRADLE_PID=""
cleanup() {
    local i
    step "收尸"
    [ -n "$B_GRADLE_PID" ] && kill -TERM "$B_GRADLE_PID" 2>/dev/null
    [ -n "$SRV_GRADLE_PID" ] && kill -TERM "$SRV_GRADLE_PID" 2>/dev/null
    for i in $(pgrep -x java); do
        case " $JAVA_BEFORE " in *" $i "*) continue ;; esac
        kill -TERM "$i" 2>/dev/null
    done
    sleep 8
    for i in $(pgrep -x java); do
        case " $JAVA_BEFORE " in *" $i "*) continue ;; esac
        kill -KILL "$i" 2>/dev/null
    done
    note "收尸完成：保留启动前就在的 java 进程（$JAVA_BEFORE），其余 TERM→KILL"
}
trap cleanup EXIT

GRADLE_EXTRA=(--console=plain --no-daemon -Dorg.gradle.jvmargs=-Xmx1024m)

start_server() {
    step "起专用服务端（runServerMp，独立 project-cache-dir，与 A/B 并发跑 gradle）"
    : >"$SRV_LOG"
    nohup ./gradlew runServerMp "${GRADLE_EXTRA[@]}" --project-cache-dir=build/.gpc-server >>"$SRV_LOG" 2>&1 &
    SRV_GRADLE_PID=$!
    note "服务端 gradle 包装 pid=$SRV_GRADLE_PID，日志 $SRV_LOG"
}

start_b() {
    step "起 B 端（runClient2，独立运行目录与端口）"
    : >"$B_LOG"
    nohup ./gradlew runClient2 "${GRADLE_EXTRA[@]}" --project-cache-dir=build/.gpc-client2 >>"$B_LOG" 2>&1 &
    B_GRADLE_PID=$!
    note "B 端 gradle 包装 pid=$B_GRADLE_PID，日志 $B_LOG"
}

# ── 进服 ───────────────────────────────────────────────────────────────────
# A 端走原版界面：主菜单 → Multiplayer → Direct Connection → 填地址 → Join Server。
# （workflow 起 A 用的是 runClient，没法追加启动参数；界面对玩家来说就是「自己点进去」。）
join_by_ui() { # port label addr
    local port=$1 label=$2 addr=$3 i s box cx cy foc val
    # 主菜单预算 900s：云端 llvmpipe 下客户端从「Setting user」到标题界面实测可到 5~10 分钟。
    for i in $(seq 1 300); do
        s=$(screen_of "$port")
        case "$s" in
            *TitleScreen*) note "  [$label] 在主菜单（第 $i 轮）"; break ;;
            "") [ $((i % 20)) -eq 1 ] && diag_screen "$port"; note "  [$label] 还没有界面（加载中，第 $i 轮）" ;;
            *) note "  [$label] 当前界面 $s，先 ESC 退回去"; key_on "$port" ESC >/dev/null ;;
        esac
        sleep 3
    done
    click_text "$port" "multiplayer" || { note "  [$label] 主菜单没有 Multiplayer 按钮"; return 1; }
    sleep 2
    s=$(screen_of "$port")
    case "$s" in
        *MultiplayerWarning*)
            note "  [$label] 多人警告界面，点 Proceed"
            click_text "$port" "proceed" || click_text "$port" "i understand" || key_on "$port" ESC >/dev/null
            sleep 2
            click_text "$port" "multiplayer" || true
            sleep 2
            ;;
    esac
    click_text "$port" "direct connection" || { note "  [$label] 没有 Direct Connection 按钮（界面=$(screen_of "$port")）"; return 1; }
    sleep 2
    # 地址框：先确认有焦点（没有就点它一下），再逐字符打进去，打完核对内容
    for i in 1 2 3; do
        box=$(h_get "$port" /api/screen/ui | ui_py editbox)
        [ -z "$box" ] && { note "  [$label] 地址框没找到"; return 1; }
        cx=${box%% *}; box=${box#* }; cy=${box%% *}; foc=${box#* }
        [ "$foc" = "True" ] && break
        note "  [$label] 地址框没焦点，点它一下 @($cx,$cy)"
        tap_at "$port" "$cx" "$cy" >/dev/null
        sleep 1
    done
    call_on "$port" client.text "{\"text\":\"$(vb_json_str "$addr")\"}" >/dev/null
    sleep 1
    val=$(h_get "$port" /api/screen/ui | ui_py edittext)
    note "  [$label] 地址框内容 =「$val」（要「$addr」）"
    [ "$val" = "$addr" ] || { note "  [$label] 地址没打对"; return 1; }
    click_text "$port" "join server" || { note "  [$label] 没有 Join Server 按钮"; return 1; }
    return 0
}

# 等服务端日志出现某人加入（离线档用户名就是唯一标识）
wait_joined() { # 用户名 秒
    wait_in "$SRV_LOG" "$1 joined the game" "${2:-180}"
}

# ── 选点 ───────────────────────────────────────────────────────────────────
# 点地面：pick 走 ScreenRay，鼠标位置在下一帧才变成 hover，所以同一坐标点两下才算真点下去。
# 合法落点靠客户端日志 [worldbox] 放置预览 … 合法=是|否 观察（不发任何指令）。
tap_ground() { # port label 日志文件
    local port=$1 label=$2 log=$3 cx cy
    for cx in 213 240 186 260 160; do
        for cy in 120 100 140 160; do
            tap_at "$port" "$cx" "$cy" >/dev/null; sleep 1.2
            tap_at "$port" "$cx" "$cy" >/dev/null; sleep 1.2
            if log_of "$log" | tail -40 | grep -aqF "合法=是"; then
                note "  [$label] 地面点击生效 @GUI($cx,$cy)：$(log_of "$log" | tail -40 | grep -aF '放置预览' | tail -1)"
                return 0
            fi
        done
    done
    note "  [$label] 试了 20 个点都没有合法落点，最后一条：$(last_line "$log" '放置预览')"
    return 1
}

# A 端有 ApricityUI 调试通道（25321），能直接量「确定」按钮的包围盒；B 端起不了调试服（端口写死），
# 借用 A 量到的框 + 代码里的兜底框（两者都是 GUI 坐标，两台窗口与 guiScale 一样）。
confirm_rect_a() {
    local box x y w h
    box=$(AUI_PORT=25321 python3 "$AUI_PY" box "#place-confirm" 2>/dev/null)
    [ -n "$box" ] && note "  [A] DOM 量到确定按钮 rect=$box"
    echo "$box"
}
# 点确定：候选点逐个试，每试一次看服务端「已选 d/t」有没有涨，涨了就算成功。
confirm_place() { # port label guiW guiH 已选基线 日志文件
    local port=$1 label=$2 gw=$3 gh=$4 base=$5 log=$6 rect cx cy cand now x y w h
    local -a CAND=()
    rect=$(confirm_rect_a)
    if [ -n "$rect" ]; then
        read -r x y w h <<<"$rect"
        CAND+=("$(awk -v x="$x" -v y="$y" -v w="$w" -v h="$h" 'BEGIN{printf "%d %d", x+w/2+0.5, y+h/2+0.5}')")
    fi
    # 兜底框：PlacementConfirmHud.fallbackConfirmRect(w,h) 的中心
    CAND+=("$(awk -v w="$gw" -v h="$gh" 'BEGIN{printf "%d %d", w/2-50+22+0.5, h-58+7+0.5}')")
    CAND+=("$(awk -v w="$gw" -v h="$gh" 'BEGIN{printf "%d %d", w/2-50+22+0.5, h-52+0.5}')")
    CAND+=("$(awk -v w="$gw" -v h="$gh" 'BEGIN{printf "%d %d", w/2-50+22+0.5, h-64+0.5}')")
    for cand in "${CAND[@]}"; do
        cx=${cand% *}; cy=${cand#* }
        note "  [$label] 点确定候选 @($cx,$cy)"
        tap_at "$port" "$cx" "$cy" >/dev/null; sleep 2
        now=$(placed_now)
        note "  [$label] 已选=$now（基线 $base）"
        [ "$now" != "$base" ] && return 0
        # 没成：可能是点歪了把预览挪走了，补两下地面点击再试下一个
        tap_at "$port" 213 120 >/dev/null; sleep 1
        tap_at "$port" 213 120 >/dev/null; sleep 1
    done
    return 1
}

placed_now() {
    srv '/worldbox game status' >/dev/null 2>&1
    sleep 1.2
    local s
    s=$(last_line "$SRV_LOG" 'game status：')
    echo "$s" | sed -n 's/.*已选[：: ]*\([0-9]*\/[0-9]*\).*/\1/p'
}
phase_now() {
    local s
    s=$(last_line "$SRV_LOG" 'game status：')
    echo "$s" | sed -n 's/.*阶段[：: ]*\([A-Z]*\).*/\1/p'
}

# ══ 主流程 ═════════════════════════════════════════════════════════════════
step "环境"
note "nproc=$(nproc 2>/dev/null) 内存=$(free -m | awk '/^Mem:/{print $2"MB 总 / "$7"MB 可用"}')"
note "A 端=$A_PORT B 端=$B_PORT 服务端=$SRV_PORT 种子=$SEED 目录 A=$RUN_DIR B=run-client2 服务端=run-server"
reading "env.nproc=$(nproc 2>/dev/null)"
reading "env.mem_total_mb=$(free -m | awk '/^Mem:/{print $2}')"
reading "probe=$PROBE"

step "A 端已由 workflow 起着（runClient，25599）"
wait_in "$A_LOG" '"client":true' 1 >/dev/null 2>&1 || true
for i in $(seq 1 60); do health_has "$A_PORT" client true && break; sleep 2; done
note "A 端 /api/health：$(health "$A_PORT" | head -c 300)"
reading "a.health.raw=$(health "$A_PORT" | head -c 300)"
note "A 端 Setting user：$(last_line "$A_LOG" 'Setting user:')"
reading "a.setting_user.raw=$(last_line "$A_LOG" 'Setting user:')"

start_server
note "等专用服务端落地（日志 Done ( 与 25601 /api/health 的 world=true）…"
wait_in "$SRV_LOG" 'Done (' 420 && note "服务端日志出现 Done (" || note "服务端日志 420s 内没出现 Done ("
for i in $(seq 1 60); do health_has "$SRV_PORT" world true && break; sleep 2; done
note "服务端 /api/health：$(health "$SRV_PORT" | head -c 300)"
reading "server.health.raw=$(health "$SRV_PORT" | head -c 300)"

step "A 端用自己界面连服（主菜单 → 多人游戏 → 直接连接 → 填地址 → 加入）"
join_by_ui "$A_PORT" A "127.0.0.1:$MC_PORT" && note "A 端界面操作完成" || note "A 端界面操作失败"
wait_joined "Dev" 180 && note "服务端日志出现 Dev joined the game" || note "A 端 180s 内没进服"
reading "a.joined=$(log_of "$SRV_LOG" | grep -acF 'Dev joined the game')"

step "起 B 端（quickPlay 直连，不给启动参数以外的东西）"
start_b
for i in $(seq 1 90); do health_has "$B_PORT" client true && break; sleep 2; done
note "B 端 /api/health：$(health "$B_PORT" | head -c 300)"
reading "b.health.raw=$(health "$B_PORT" | head -c 300)"
note "B 端 Setting user：$(last_line "$B_LOG" 'Setting user:')"
reading "b.setting_user.raw=$(last_line "$B_LOG" 'Setting user:')"
if ! wait_joined "Alex" 240; then
    note "B 端 quickPlay 没连上，退界面手点路径"
    join_by_ui "$B_PORT" B "127.0.0.1:$MC_PORT" && wait_joined "Alex" 180 || true
fi
reading "b.joined=$(log_of "$SRV_LOG" | grep -acF 'Alex joined the game')"

step "控制台 op Dev（唯一指令通道 = 专用服务端控制台）"
note "op Dev → $(srv 'op Dev')"
note "list → $(srv 'list')"
sleep 2
srv '/worldbox game status' >/dev/null; sleep 1.5
note "开局前 status：$(last_line "$SRV_LOG" 'game status：')"
reading "phase.idle=$(phase_now)"
reading "placed.idle=$(placed_now)"

step "控制台改一条规则，逼服务端重推状态包（op 不在状态指纹里）"
# run 48448145615 的根因：状态包是按「每 5 tick 打一次指纹、变了才推」发的，而 canControl
# 不在指纹里。A 端进服时还不是 op，那份包里 canControl=false，设置页于是把所有按钮都置灰，
# 「开始」点上去等于点了块灰色的背景；之后 console 的 op 不会触发重推，A 一直拿着旧包。
# 改一次规则会走 GameService.setRule → GameUiSyncService.pushNow，两个人各拿一份现算的包。
# 这里把世界大小改成 512，A 端随后在设置页点 1024 卡正好改回来——那一下也就成了真改动。
note "rule worldSize 512 → $(srv '/worldbox game rule worldSize 512')"
sleep 2
reading "rule.forced=$(last_line "$SRV_LOG" '规则变更：')"

if [ "$PROBE" = "1" ]; then
    step "PROBE：只验最小闭环"
    for p in "$A_PORT" "$B_PORT"; do
        note "界面($p)=$(screen_of "$p")"
        diag_screen "$p"
        h_get "$p" /api/screen/ui | ui_py dump 2>&1 | head -20 >>"$RESULT"
    done
    note "A 日志：$(wc -c <"$A_LOG" 2>/dev/null) 字节 / $(wc -l <"$A_LOG" 2>/dev/null) 行"
    note "B 日志：$(wc -c <"$B_LOG" 2>/dev/null) 字节 / $(wc -l <"$B_LOG" 2>/dev/null) 行"
    note "服务端日志：$(wc -c <"$SRV_LOG" 2>/dev/null) 字节 / $(wc -l <"$SRV_LOG" 2>/dev/null) 行"
    note "java 进程数=$(pgrep -x java | wc -l)"
    # 活动文件：客户端自己的操作流水，卡住时看它最后一次干了什么
    for p in "$A_PORT" "$B_PORT"; do
        af=$(health "$p" | grep -o '"activityFile":"[^"]*"' | sed 's/.*:"//;s/"$//')
        [ -n "$af" ] && [ -f "$af" ] && { note "活动文件（$p）$af 尾 600 字节："; log_of "$af" | tail -c 600 >>"$RESULT"; echo >>"$RESULT"; }
    done
    ps -o pid=,rss=,args= --sort=-rss 2>/dev/null | head -6 | while read -r line; do note "  ps: $(printf '%s' "$line" | head -c 150)"; done
    # 两张探针图：图里是什么比任何 JSON 都直接（标题界面 / 加载遮罩 / 黑屏）
    shot probe-a "$A_PORT"
    health_has "$B_PORT" client true && shot probe-b "$B_PORT"
    note "A 日志尾："; log_of "$A_LOG" | tail -15 >>"$RESULT"
    note "B 日志尾："; log_of "$B_LOG" | tail -15 >>"$RESULT"
    note "服务端日志尾："; log_of "$SRV_LOG" | tail -15 >>"$RESULT"
    note "PROBE 结束"
    exit 0
fi

step "A 端点 J 开设置页"
key_on "$A_PORT" J >/dev/null
wait_in "$A_LOG" 'setup-hitbox ' 60 && note "A 端设置页 hitbox 已落日志" || note "A 端设置页没开出来（界面=$(screen_of "$A_PORT")）"
sleep 2
# 最后一次转储里有几个可点框：按钮全被置灰时只剩折叠按钮一个，这时候点什么都是点空气。
reading "a.hitbox_dump=$(hitbox_dump_count "$A_LOG")"
shot a-setup "$A_PORT"

step "A 端点非默认预设（世界大小 1024）+ 点开始"
hit_center() { # 日志 id → "cx cy"
    # 坐标是浮点（cx=386.5），字符集必须带小数点；run 48437183883 就是漏了 '.'，
    # 「开始按钮 @(,)」空坐标打出去，A 端点了空气、B 端拿到空坐标，两边的开局全废。
    last_line "$1" "setup-hitbox $2 " | sed -n 's/.*cx=\([-0-9.]*\) cy=\([-0-9.]*\).*/\1 \2/p'
}
preset=$(hit_center "$A_LOG" preset-worldSize-1024)
if [ -n "$preset" ]; then
    note "  世界大小 1024 卡 @(${preset% *},${preset#* })"
    tap_at "$A_PORT" "${preset% *}" "${preset#* }" >/dev/null; sleep 1.5
else
    note "  没读到 preset-worldSize-1024 的 hitbox"
fi
start_btn=$(hit_center "$A_LOG" ui-start)
note "  开始按钮 @(${start_btn% *},${start_btn#* })"
if [ -n "$start_btn" ]; then
    # 连点两下：AUI 的 hover 状态要等一帧才更新（同 PlacementOverlay.updateHover 的坑），
    # 单次点击可能落在「还没 hover 到」的那一帧上。
    tap_at "$A_PORT" "${start_btn% *}" "${start_btn#* }" >/dev/null; sleep 1.2
    tap_at "$A_PORT" "${start_btn% *}" "${start_btn#* }" >/dev/null
else
    note "  开始按钮坐标没读到，跳过（★ 这一步不点就没有后面的一切）"
fi
wait_in "$SRV_LOG" '对局阶段 -> PLACING' 60 && note "服务端日志出现 对局阶段 -> PLACING" || note "60s 内没进 PLACING"
sleep 2
srv '/worldbox game status' >/dev/null; sleep 1.5
note "PLACING status：$(last_line "$SRV_LOG" 'game status：')"
reading "phase.placing=$(phase_now)"
reading "placed.placing=$(placed_now)"

step "控制台把最小间距调小（不然两个人都被送到同一个俯瞰位，第二个永远没合法落点）"
# 开局会把所有人送到同一个俯瞰位，两人的十字射线都落在世界中心附近。run 8 里 A 占了
# (512,512)，B 试的 20 个点全在 60 格内，全部「合法=否」→ 永远凑不齐 2/2。
# GameService.start 走 SetupService.start → SimHost.startEmpty，那里把 settleMinDistance
# 重置成配置默认值 100，所以这条规则必须在进 PLACING 之后再改，改完由 A 的落子触发
# GameService.place → SetupSyncService.pushGrid，B 收栅格时用的就是 16。
note "rule settleMinDistance 16 → $(srv '/worldbox game rule settleMinDistance 16')"
sleep 2
reading "rule.settle=$(last_line "$SRV_LOG" '规则变更：')"

step "A 端关设置页（界面不会自己关），等视角过渡"
close_screens "$A_PORT" A
sleep 8
note "A 端界面=$(screen_of "$A_PORT") 玩家=$(h_get "$A_PORT" /api/screen/state | head -c 200)"

step "A 端点地面选点"
tap_ground "$A_PORT" A "$A_LOG" && note "A 端地面点击生效" || note "A 端地面点击无效"
sleep 1
shot a-select "$A_PORT"

step "A 端点确定"
gs=$(h_get "$A_PORT" /api/screen/ui | python3 -c 'import json,sys
d=json.load(sys.stdin)
d=d.get("result") or d
if isinstance(d.get("screen"), dict): d=d["screen"]
print("%d %d" % (d.get("width") or 427, d.get("height") or 240))' 2>/dev/null)
gw=${gs% *}; gh=${gs#* }
note "  A 端 GUI=${gw}x${gh}"
confirm_place "$A_PORT" A "${gw:-427}" "${gh:-240}" "$(placed_now)" "$A_LOG" && note "A 端落子成功" || note "A 端落子失败"
reading "placed.after_a=$(placed_now)"

step "B 端点 J 开设置页 + 点开始（预期被房主判定拒，落日志证据）"
key_on "$B_PORT" J >/dev/null
wait_in "$B_LOG" 'setup-hitbox ' 60 && note "B 端设置页已开" || note "B 端设置页没开（界面=$(screen_of "$B_PORT")）"
sleep 1
# 非房主的 B 端，设置页上的按钮本来就是灰的（canControl=false），所以「点开始」拿到回执
# 是正常结果，拿不到回执也正常（按钮置灰 ⇒ 点击不进界面 ⇒ 服务端没有回执行）——只读数，不判负。
reading "b.hitbox_dump=$(hitbox_dump_count "$B_LOG")"
b_start=$(hit_center "$B_LOG" ui-start)
if [ -n "$b_start" ]; then
    tap_at "$B_PORT" "${b_start% *}" "${b_start#* }" >/dev/null; sleep 2
fi
if wait_in "$SRV_LOG" '界面动作 player=Alex' 20; then
    note "B 端点开始的服务端回执：$(last_line "$SRV_LOG" '界面动作 player=Alex')"
    reading "b.start_denied=$(last_line "$SRV_LOG" '界面动作 player=Alex')"
else
    note "B 端点开始没有服务端回执"
    reading "b.start_denied=NONE"
fi
close_screens "$B_PORT" B
sleep 6

step "B 端点地面选点"
tap_ground "$B_PORT" B "$B_LOG" && note "B 端地面点击生效" || note "B 端地面点击无效"
sleep 1
shot b-select "$B_PORT"

step "B 端点确定（借用 A 量到的框与代码兜底框）"
confirm_place "$B_PORT" B "${gw:-427}" "${gh:-240}" "$(placed_now)" "$B_LOG" && note "B 端落子成功" || note "B 端落子失败"
sleep 3
srv '/worldbox game status' >/dev/null; sleep 2
note "开跑后 status：$(last_line "$SRV_LOG" 'game status：')"
reading "phase.running=$(phase_now)"
reading "placed.running=$(placed_now)"
reading "status.running=$(last_line "$SRV_LOG" 'game status：')"
wait_in "$SRV_LOG" '对局阶段 -> RUNNING' 60 && note "服务端日志出现 对局阶段 -> RUNNING" || note "没进 RUNNING"
reading "running.log_line=$(last_line "$SRV_LOG" '对局阶段 -> RUNNING')"

step "拍两张局内图"
sleep 5
shot a-running "$A_PORT"
shot b-running "$B_PORT"

step "留证：日志与读数"
cp -f "$A_LOG" "$ROOT/client-a.log" 2>/dev/null || true
cp -f "$B_LOG" "$ROOT/client-b.log.keep" 2>/dev/null || true
reading "a.log=$A_LOG"
reading "b.log=$B_LOG"
reading "server.log=$SRV_LOG"
reading "shots_dir=$OUT"
note "流程结束"
exit 0