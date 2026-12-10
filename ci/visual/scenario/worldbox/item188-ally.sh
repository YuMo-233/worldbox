#!/usr/bin/env bash
# Item 188「同盟拼图」云端场景：一台专用服 + 两台真客户端（Dev / Alex），各落一座城，结盟，拍两帧。
#
# 为什么要两台客户端：名牌上的盟友小格只有「盟友政体的 playerUuid 非空」才画得出来
# （NameplateRenderer.allyUuids 跳过 playerUuid 空白的政体）。云端单机局里的王国都是 AI，
# playerUuid 恒空 ⇒ 拼图一格格都是默认皮肤/干脆不画。要出真证据就得让两个真人玩家结盟。
#
# 本场景不走设置页 UI（point-and-click），改用指令落子，链路全部是服务端命令：
#   worldbox setup three <seed>   → 借它算出 3 组合法落点（planTriangle 保证 OK 且互相隔开）
#   worldbox game rule wildAiPolities 0
#   worldbox game start           → 清空重进 PLACING，把两个玩家传进沙盘
#   execute as <玩家> run worldbox game place x z   → 各自立国（要玩家来源，控制台不行）
#   worldbox sim tick 60          → 声望 +1/天，结盟门槛 60（SimRules.ALLIANCE_RENOWN_MIN）
#   execute as Dev   run worldbox diplo send ALLIANCE <alexPolityId>
#   execute as Alex  run worldbox diplo respond <mailId> accept   → setStance(ALLIANCE)
# 指令通道只有一个：专用服（runServerMp）的 /api/call mc.runCommand，端口 25601。
set -uo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../.." && pwd)"
# shellcheck source=/dev/null
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh" "${1:-en_us}"
cd "$REPO" || exit 1

A_PORT="${VB_PORT:-25599}"
B_PORT=25600
SRV_PORT=25601
MC_ADDR="127.0.0.1:25565"
SEED="${VB_WORLD_SEED:-20261206}"
ROOT="${VB_OUT_DIR:-$REPO/build/item188-ally}"
SHOTS="$OUT"
SRV_LOG="$ROOT/server.log"
B_LOG="$ROOT/client-b.log"
A_LOG="${VB_RUN_LOG:-$ROOT/client.log}"
DIAG_TSV="$SHOTS/item188-ally-diag.tsv"
READINGS="$ROOT/item188-ally-readings.txt"
HTTP_TIMEOUT="${HTTP_TIMEOUT:-30}"
STATS_PY="${VB_LIB_DIR:-$HERE/../../}/png_stats.py"

mkdir -p "$ROOT" "$SHOTS"
: >"$DIAG_TSV"
: >"$READINGS"

note() { printf '%s\n' "$*" | tee -a "$READINGS"; }
reading() { printf '%s\n' "$*" >>"$READINGS"; }
step() { printf '\n── %s ──────────────────────────────────────\n' "$*"; }

# ── HTTP（照 item122 双人场景的写法）──────────────────────────────────────
h_get() { curl -sS --max-time "$HTTP_TIMEOUT" "http://127.0.0.1:$1$2"; }
h_post() { curl -sS --max-time "$HTTP_TIMEOUT" -H 'Content-Type: application/json' -X POST --data "$3" "http://127.0.0.1:$1$2"; }
call_on() { h_post "$1" /api/call "{\"name\":\"$2\",\"args\":$3}"; }
health() { h_get "$1" /api/health; }
health_has() { health "$1" | grep -qF -- "\"$2\":$3"; }
# 专用服控制台的唯一指令通道（A 端那个 /api/clientcommand 只能发客户端指令）
# 超时按 240 秒：`sim tick 60` 这种要真跑 60 个模拟日，30 秒会被 curl 提前掐断
# （命令其实还在服里跑，只是拿不到回执，日志照样出，但脚本会误判成失败）。
SRV_TIMEOUT="${SRV_TIMEOUT:-240}"
srv() {
    local out
    out=$(curl -sS --max-time "$SRV_TIMEOUT" -H 'Content-Type: application/json' -X POST \
        --data "{\"name\":\"mc.runCommand\",\"args\":{\"command\":\"$(vb_json_str "$1")\"}}" \
        "http://127.0.0.1:$SRV_PORT/api/call")
    printf '[srv] %s → %s\n' "$1" "$(printf '%s' "$out" | head -c 300)" >&2
    printf '%s' "$out"
}

# 专用服被 MC watchdog 强杀后，/api/call 会「连得上但永远不回」，curl 只能等满 240 秒超时。
# 一条回执都没有就等于没执行 —— 立刻把 watchdog 原文贴出来并退出，别拿 3×240 秒空转。
srv_or_die() { # <指令> <这一步在干啥>
    local out
    out=$(srv "$1")
    if [ -z "$out" ]; then
        note "【红】专用服没回执（$2）。指令原文：$1"
        note "【红】server.log 末尾："
        grep -aF -e 'A single server tick took' -e 'server will forcibly shutdown' -e 'Stopping server' "$SRV_LOG" | tail -5 | tee -a "$READINGS"
        tail -5 "$SRV_LOG" | tee -a "$READINGS"
        exit 1
    fi
    printf '%s' "$out"
}

# 只挪 Dev（three-cities 的 tp 是 `execute as @a`，会把 B 端 Alex 一起拽进同一机位：
# 两个旁观者叠在一处，Alex 的牌/身体可能入镜干扰拼图那条带子的差分）。
tp() {
    srv "/execute as Dev at @s run tp @s $1 $2 $3 $4 $5"
    sleep 1
    srv "/execute as Dev at @s run tp @s $1 $2 $3 $4 $5"
    sleep 2
    if ! expect_camera "$1" "$2" "$3" 6; then
        echo "  相机没跟过去，再补发一次 tp" >&2
        srv "/execute as Dev at @s run tp @s $1 $2 $3 $4 $5"
        sleep 2
        expect_camera "$1" "$2" "$3" 6 || true
    fi
}

# ── 日志（UTF-8 校验 + 轮询）──────────────────────────────────────────────
log_of() {
    if iconv -f UTF-8 -t UTF-8 "$1" >/dev/null 2>&1; then printf '%s' "$1"
    else printf '%s' "$1" | iconv -f GBK -t UTF-8 2>/dev/null || printf '%s' "$1"; fi
}
wait_in() { # 文件 模式 秒
    local f=$1 p=$2 s=${3:-120} n i=0
    n=$((s * 2))
    while [ "$i" -lt "$n" ]; do
        grep -aqF -- "$p" "$f" 2>/dev/null && return 0
        sleep 0.5
        i=$((i + 1))
    done
    return 1
}
last_line() { grep -aF -- "$2" "$1" 2>/dev/null | tail -1; }
last_containing() { grep -aF -- "$2" "$1" 2>/dev/null | grep -aF -- "$3" | tail -1; }

# ── 界面驱动（A 端进服；照 item122 双人场景，坑都踩过了）──────────────────
# ui_py：JSON 走临时文件 + argv 递进去（heredoc 是程序源，再读 stdin 会是空串）；
# 先钻 result；界面名兼容字符串键与对象键；世界里 screen=null 是正常，只有 ok=false 才算错。
ui_py() {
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
if isinstance(d.get("result"), dict):
    d = d["result"]
scr = d.get("screen")
if isinstance(scr, dict) or scr is None:
    scr = d.get("name")
    if scr is None and isinstance(d.get("screen"), dict):
        scr = d["screen"].get("name")
scr = scr or ""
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
# /api/input/tap 的坐标是 int（服务端 BigDecimal.intValueExact 强转），浮点会被 400 拒掉
tap_at() {
    local port=$1 x y resp mode
    x=$(printf '%.0f' "$2"); y=$(printf '%.0f' "$3")
    resp=$(h_post "$port" /api/input/tap "{\"x\":$x,\"y\":$y}" 2>/dev/null)
    case "$resp" in
        *'"mode":"hook"'*) mode=hook ;;
        *'"mode":"screen-event"'*) mode=screen-event ;;
        *'"mode":"screen"'*) mode=screen ;;
        *'"mode":"world"'*) mode=world ;;
        *'"ok":false'*|"") mode="失败：$(printf '%s' "${resp:-没有应答}" | head -c 120)" ;;
        *) mode="?$(printf '%s' "$resp" | head -c 80)" ;;
    esac
    echo "  [$port] tap($x,$y) → $mode" >&2
    printf '%s' "$resp"
}
key_on() { h_post "$1" /api/input/key "{\"key\":\"$2\"}"; }
click_text() {
    local port=$1 want=$2 kind=${3:-button} xy
    xy=$(h_get "$port" /api/screen/ui | ui_py click "$want" "$kind")
    [ -z "$xy" ] && return 1
    echo "  [$port] 点「$want」@(${xy% *},${xy#* })" >&2
    tap_at "$port" "${xy% *}" "${xy#* }" >/dev/null
    sleep 1
    return 0
}
join_by_ui() { # port label addr
    local port=$1 label=$2 addr=$3 i s box cx cy foc val
    for i in $(seq 1 300); do
        s=$(screen_of "$port")
        case "$s" in
            *TitleScreen*) note "  [$label] 在主菜单（第 $i 轮）"; break ;;
            "") note "  [$label] 还没有界面（加载中，第 $i 轮）" ;;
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
    click_text "$port" "direct connection" || { note "  [$label] 没有 Direct Connection（界面=$(screen_of "$port")）"; return 1; }
    sleep 2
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

# ── 诊断行 / 牌面矩形 ────────────────────────────────────────────────────
diag_raw() { diag_tail | sed -E 's/^.*worldbox 名牌诊断: //'; }
record_diag() { # 名字
    local name=$1 line
    line=$(diag_raw)
    if [ -z "$line" ]; then echo "  【警】$name 没有诊断行" >&2; return 1; fi
    printf '%s\t%s\n' "$name" "$line" >>"$DIAG_TSV"
    note "  诊断[$name]：$(printf '%s' "$line" | head -c 400)"
}
pick_plate() { # 诊断行 城|军 首|普通 → x,y,w,h（GUI 像素）
    local line=$1 kind=$2 flag=$3
    printf '%s' "$line" | python3 -c '
import re, sys
line = sys.stdin.read()
kind = sys.argv[1]; want = sys.argv[2] == "首"
pat = re.compile(r"#(\d+) (城|军) (-?\d+)/(-?\d+) (\d+)x(\d+)( 首)?")
for m in pat.finditer(line):
    if m.group(2) != kind: continue
    if bool(m.group(7)) != want: continue
    print("%s,%s,%s,%s" % (m.group(3), m.group(4), m.group(5), m.group(6)))
    break
' "$kind" "$flag"
}
# 诊断行末尾是两段「盟友格 #0=0 #1=0」「盟友格矩形 #1=813,501,13,13」。
# 一律只取「盟友格 」到下一个全角逗号为止，别把矩形的 `#1=813` 当格数。
ally_cells_of() { # 诊断行 → 盟友格读数字符串（如 "#0=1 #1=0"）
    printf '%s' "$1" | sed -n 's/.*盟友格 \([^，]*\).*$/\1/p'
}
ally_rects_of() { # 诊断行 → 盟友格矩形读数字符串（如 "#1=813,501,13,13"，没有则空）
    printf '%s' "$1" | sed -n 's/.*盟友格矩形 \([^，]*\).*$/\1/p'
}
ally_has_cell() { # 诊断行 → 1/0（有没有任何一块牌带 ≥1 个能画头的盟友）
    printf '%s' "$1" | python3 -c '
import re, sys
line = sys.stdin.read()
m = re.search(r"盟友格 ([^，]*)", line)
print(1 if (m and re.search(r"#\d+=[1-9]\d*", m.group(1))) else 0)
'
}
ally_has_rect() { # 诊断行 → 1/0（有没有报出拼图格的设备像素矩形）
    printf '%s' "$1" | python3 -c '
import re, sys
line = sys.stdin.read()
m = re.search(r"盟友格矩形 ([^，]*)", line)
print(1 if (m and re.search(r"#\d+=-?\d+,-?\d+,\d+,\d+", m.group(1))) else 0)
'
}
capital_ally_count() { # 诊断行 → 首都那块牌的盟友数（找不到 → 空）
    printf '%s' "$1" | python3 -c '
import re, sys
line = sys.stdin.read()
caps = {m.group(1) for m in re.finditer(r"#(\d+) (-?\d+),(-?\d+) (\d+)x(\d+)", line)}
seg = re.search(r"盟友格 ([^，]*)", line)
if not seg: print(""); raise SystemExit
vals = dict(re.findall(r"#(\d+)=(\d+)", seg.group(1)))
out = [vals[i] for i in caps if i in vals]
print(out[0] if out else "")
'
}

# ── 机位 / 拍帧 ──────────────────────────────────────────────────────────
camera_try() { # x y z yaw pitch；成功时把首都牌矩形写进 $ROOT/camera-box.txt
    local box line
    tp "$1" "$2" "$3" "$4" "$5"
    sleep 8
    wait_plates_stable 90 || true
    line=$(diag_raw)
    box=$(pick_plate "$line" 城 首)
    if [ -n "$box" ]; then printf '%s' "$box" >"$ROOT/camera-box.txt"; return 0; fi
    return 1
}
frame() { # 名字
    local name=$1
    sleep 6
    wait_plates_stable 180 || echo "  【警】牌子没稳定，照拍" >&2
    check_mode PERSPECTIVE || true
    sleep 3
    shot_valid "${name}-on.png"
    record_diag "$name"
    sleep 3
    shot_valid "${name}-dup.png"
    srv '/worldbox ui labels off' >/dev/null
    sleep 3
    shot_valid "${name}-off.png"
    srv '/worldbox ui labels on' >/dev/null
    sleep 3
}

# ── 收尸（只留 workflow 起的 A 端）───────────────────────────────────────
JAVA_BEFORE="$(pgrep -x java 2>/dev/null | sort -n | tr '\n' ' ')"
SRV_PID=""
B_PID=""
cleanup() {
    trap - EXIT
    step "收尸"
    [ -n "$B_PID" ] && kill -TERM "$B_PID" 2>/dev/null
    [ -n "$SRV_PID" ] && kill -TERM "$SRV_PID" 2>/dev/null
    local i
    for i in $(pgrep -x java 2>/dev/null); do
        case " $JAVA_BEFORE " in *" $i "*) continue ;; esac
        kill -TERM "$i" 2>/dev/null
    done
    sleep 8
    for i in $(pgrep -x java 2>/dev/null); do
        case " $JAVA_BEFORE " in *" $i "*) continue ;; esac
        kill -KILL "$i" 2>/dev/null
    done
    note "收尸完成：保留起场景前就在的 java（$JAVA_BEFORE），其余 TERM→KILL"
}
trap cleanup EXIT

GRADLE_EXTRA=(--console=plain --no-daemon -Dorg.gradle.jvmargs=-Xmx1024m)

# ══ 主体 ═════════════════════════════════════════════════════════════════
step "1 起专用服（runServerMp，MC $MC_ADDR，HTTP $SRV_PORT）"
: >"$SRV_LOG"
nohup ./gradlew runServerMp "${GRADLE_EXTRA[@]}" --project-cache-dir=build/.gpc-server >>"$SRV_LOG" 2>&1 &
SRV_PID=$!
note "服务端 gradle 包装 pid=$SRV_PID，日志 $SRV_LOG"
if ! wait_in "$SRV_LOG" 'Done (' 600; then
    note "【红】专用服 600 秒没起来"
    tail -60 "$SRV_LOG" | tee -a "$READINGS"
    exit 1
fi
for i in $(seq 1 90); do health_has "$SRV_PORT" world true && break; sleep 1; done
note "服务端 health：$(health "$SRV_PORT" | head -c 300)"

step "2 起 B 端（runClient2，Alex，HTTP $B_PORT，--quickPlayMultiplayer 直连）"
: >"$B_LOG"
nohup ./gradlew runClient2 "${GRADLE_EXTRA[@]}" --project-cache-dir=build/.gpc-client2 >>"$B_LOG" 2>&1 &
B_PID=$!
note "B 端 gradle 包装 pid=$B_PID，日志 $B_LOG"

step "3 A 端（Dev）走界面直连进服"
if join_by_ui "$A_PORT" "A" "$MC_ADDR"; then note "A 端点了 Join Server"; else note "【红】A 端进服失败"; exit 1; fi
if ! wait_in "$SRV_LOG" 'Dev joined the game' 240; then
    note "【红】服务端日志没等到 Dev joined"
    tail -40 "$SRV_LOG" | tee -a "$READINGS"
    exit 1
fi
note "Dev 已进服"
if ! wait_in "$SRV_LOG" 'Alex joined the game' 420; then
    note "【红】服务端日志没等到 Alex joined（看 $B_LOG）"
    tail -60 "$B_LOG" | tee -a "$READINGS"
    exit 1
fi
note "Alex 已进服"
srv 'op Dev' >/dev/null
sleep 1
# Alex 也要 op：后面 `execute as Alex run worldbox ...` 的权限取的是 Alex 自己的，
# 而 travel / setup / ui 这些节点挂在 opOrGod 门槛下（DiplomacyCommands 例外，权限在 executor 里判）。
srv 'op Alex' >/dev/null
sleep 1
srv '/gamemode creative Dev' >/dev/null
srv '/gamemode creative Alex' >/dev/null

step "4 两个玩家都进沙盘 + 冻世界时间/天气"
srv '/execute as @a run worldbox enter' >/dev/null
sleep 8
wait_in_sandbox || true
check_in_sandbox || note "【警】A 端诊断没确认在沙盘里，继续"
for g in doDaylightCycle doWeatherCycle; do srv "/execute in worldbox:sandbox run gamerule $g false" >/dev/null; done
srv '/execute in worldbox:sandbox run time set 6000' >/dev/null
srv '/execute in worldbox:sandbox run weather clear' >/dev/null

step "5 setup three 借它算合法落点（planTriangle），再从日志抠坐标"
srv "/worldbox setup three $SEED" >/dev/null
if wait_in "$SRV_LOG" 'setup three 完成' 180; then
    note "$(last_line "$SRV_LOG" 'setup three 完成')"
else
    note "【红】setup three 没完成"
    tail -40 "$SRV_LOG" | tee -a "$READINGS"
    exit 1
fi
COORDS=($(grep -aF 'setup three：' "$SRV_LOG" | tail -3 | sed -n 's/.*@\([-0-9]*\),\([-0-9]*\).*/\1,\2/p'))
note "合法落点候选：${COORDS[*]:-（空）}"
if [ "${#COORDS[@]}" -lt 2 ]; then
    note "【红】落点少于 2 组，没法各落一座城"
    exit 1
fi

step "6 关野生 AI + game start（清空重进 PLACING）+ 两个玩家各落一座城"
srv '/worldbox game rule wildAiPolities 0' >/dev/null
sleep 1
# 注意 globalSpeed 只能是 1/2/4/8（GameRules 拒 0），所以拦不住 beginRunning 起速；
# 全员落定后立刻 `sim speed 0` 把它按住（现实时间那一两秒跑掉的天数不影响两帧可比性，
# 因为两帧都是在这之后、模拟已暂停的状态下拍的）。
srv '/worldbox game start' >/dev/null
if wait_in "$SRV_LOG" '对局阶段 -> PLACING' 120; then
    note "$(last_line "$SRV_LOG" '对局阶段 -> PLACING')"
else
    note "【红】没进 PLACING"
    tail -40 "$SRV_LOG" | tee -a "$READINGS"
    exit 1
fi
sleep 3
place_ok=0
for cand in "${COORDS[@]}"; do
    X=${cand%%,*}; Z=${cand#*,}
    srv "/execute as Dev run worldbox game place $X $Z" >/dev/null
    if wait_in "$SRV_LOG" '投部落成功：Dev' 90; then place_ok=1; DEV_XYZ="$X $Z"; break; fi
    note "  Dev 落点 $X,$Z 被拒：$(last_line "$SRV_LOG" '投部落被拒')"
done
[ "$place_ok" = 1 ] || { note "【红】Dev 没落下城"; tail -40 "$SRV_LOG" | tee -a "$READINGS"; exit 1; }
note "$(last_line "$SRV_LOG" '投部落成功：Dev')"
for cand in "${COORDS[@]}"; do
    [ "$cand" = "${DEV_XYZ/ /,}" ] && continue
    X=${cand%%,*}; Z=${cand#*,}
    srv "/execute as Alex run worldbox game place $X $Z" >/dev/null
    if wait_in "$SRV_LOG" '投部落成功：Alex' 90; then place_ok=2; ALEX_XYZ="$X $Z"; break; fi
    note "  Alex 落点 $X,$Z 被拒：$(last_line "$SRV_LOG" '投部落被拒')"
done
[ "$place_ok" = 2 ] || { note "【红】Alex 没落下城"; tail -40 "$SRV_LOG" | tee -a "$READINGS"; exit 1; }
note "$(last_line "$SRV_LOG" '投部落成功：Alex')"
wait_in "$SRV_LOG" '对局阶段 -> RUNNING' 120 && note "$(last_line "$SRV_LOG" '对局阶段 -> RUNNING')"
# 全员落定 → beginRunning 按 globalSpeed 起速；立刻按住，别让城在拍帧前自己长。
srv '/worldbox sim speed 0' >/dev/null

DEV_POLITY=$(last_line "$SRV_LOG" '投部落成功：Dev' | sed -n 's/.*王国 #\([0-9]*\).*/\1/p')
ALEX_POLITY=$(last_line "$SRV_LOG" '投部落成功：Alex' | sed -n 's/.*王国 #\([0-9]*\).*/\1/p')
DEV_CITY=$(last_line "$SRV_LOG" '投部落成功：Dev' | sed -n 's/.*城 #\([0-9]*\).*/\1/p')
reading "polity.dev=#${DEV_POLITY:-NA}"
reading "polity.alex=#${ALEX_POLITY:-NA}"
reading "city.dev=${DEV_XYZ:-NA}"
reading "city.alex=${ALEX_XYZ:-NA}"
note "Dev：王国 #${DEV_POLITY:-?} @${DEV_XYZ:-?}；Alex：王国 #${ALEX_POLITY:-?} @${ALEX_XYZ:-?}"
srv '/worldbox game status' >/dev/null
sleep 1
note "$(grep -aF 'game status' "$SRV_LOG" | tail -1 | head -c 600)"

step "7 让模拟走 60 天攒声望（结盟门槛 60），之后冻住模拟"
srv '/worldbox sim tick 60' >/dev/null
if wait_in "$SRV_LOG" 'sim tick: 推进 60 天' 420; then note "$(last_line "$SRV_LOG" 'sim tick: 推进 60 天')"; fi
srv '/worldbox sim speed 0' >/dev/null
srv '/execute in worldbox:sandbox run time set 6000' >/dev/null
srv '/execute in worldbox:sandbox run weather clear' >/dev/null

step "8 相机挪到 Dev 城前（先用 travel 量地面高度）"
srv '/gamemode spectator Dev' >/dev/null
srv '/gamemode spectator Alex' >/dev/null
# travel 只认玩家来源（SandboxTravelCommands.sandboxPlayer 读 source.getPlayer()），
# 而且它在 /worldbox 下是 opOrGod 门槛 ⇒ Dev 必须先 op（第 3 步已经 op 过）。
if [ -n "${DEV_CITY:-}" ]; then
    srv "/execute as Dev run worldbox travel city $DEV_CITY" >/dev/null
    sleep 3
fi
# 日志是 (x, y, z)，取第二个数 y
TRAVEL_Y=$(last_line "$SRV_LOG" 'travel city →' | sed -n 's/.*(\(-*[0-9.]*\), \(-*[0-9.]*\), \(-*[0-9.]*\)).*/\2/p')
# 旁观者落点 = 城所在列最高实体方块顶 + 30（TravelTargets.landingY(topY, isSpectator)），
# 相机基准一律用「地面顶」而不是 travel 报的 y，否则机位会比 item188 的近景高 30 格。
GROUND_Y=$(awk -v y="${TRAVEL_Y:-0}" 'BEGIN{printf "%d", int(y - 30)}')
if [ -z "${TRAVEL_Y:-}" ]; then
    note "【警】travel city 没拿到落点 y，退用棋盘默认高度 95"
    GROUND_Y=95
fi
note "Dev 城 travel 落点 y=${TRAVEL_Y:-NA} ⇒ 地面顶 y≈$GROUND_Y，相机会籍此 +5/+9/+14"
# Alex 挪到画面外：他是旁观者，留在原地有可能和 Dev 的机位重叠、把人影/牌带进拼图条带里。
DX=${DEV_XYZ%% *}; DZ=${DEV_XYZ##* }
srv "/execute in worldbox:sandbox run tp Alex $((DX + 300)) $((GROUND_Y + 60)) $((DZ + 300))" >/dev/null
BOX=""
for cand in "$((DX + 40)) $((GROUND_Y + 5)) $((DZ - 10)) 76 14" \
            "$((DX + 40)) $((GROUND_Y + 9)) $((DZ - 10)) 76 20" \
            "$((DX + 26)) $((GROUND_Y + 6)) $((DZ - 8)) 73 16"; do
    # shellcheck disable=SC2086
    if BOX=$(camera_try $cand); then
        note "机位定在 ($cand) → 首都牌矩形 $BOX"
        reading "camera=$cand"
        break
    fi
    note "机位 ($cand) 没挑到首都牌，换一个"
done
[ -n "$BOX" ] || { note "【红】三个候选机位都没看到首都牌"; wait_in "$SRV_LOG" 'x' 1; exit 1; }
srv '/worldbox ui labels on' >/dev/null
srv '/worldbox ui hud off' >/dev/null
srv '/worldbox ui panel off' >/dev/null

step "9 对照帧 01-solo（还没结盟：盟友格应为 0）"
frame 01-solo
SOLO_LINE=$(grep -aF '01-solo' "$DIAG_TSV" | head -1 | cut -f2-)
reading "diag.solo=$(printf '%s' "$SOLO_LINE" | head -c 900)"
reading "ally.cells.solo=$(ally_cells_of "$SOLO_LINE")"
reading "ally.rects.solo=$(ally_rects_of "$SOLO_LINE")"
reading "ally.capital.solo=$(capital_ally_count "$SOLO_LINE")"

step "10 结盟：Dev 发信（声望不足再推天数）→ Alex 接受 → alliance list 确认"
# 先确认服端还活着：run 48564211183 就是服被 watchdog 强杀后，这一段的回执全是空串。
srv_or_die '/worldbox game status' '结盟前探活' >/dev/null
note "  服端探活 OK；watchdog 警告数=$(grep -acF 'A single server tick took' "$SRV_LOG" 2>/dev/null || true)"
MAIL=""
for attempt in 1 2 3; do
    srv_or_die "/execute as Dev run worldbox diplo send ALLIANCE $ALEX_POLITY" "第 $attempt 次发结盟信" >/dev/null
    sleep 2
    REP=$(grep -aF 'diplo 回执' "$SRV_LOG" | tail -1)
    note "  send 第 $attempt 次 → $REP"
    case "$REP" in
        *"信 #"*) MAIL=$(printf '%s' "$REP" | sed -n 's/.*信 #\([0-9]\+\).*/\1/p') ;;
    esac
    [ -n "$MAIL" ] && break
    srv '/worldbox sim tick 20' >/dev/null
    wait_in "$SRV_LOG" 'sim tick: 推进 20 天' 240 || true
    srv '/worldbox sim speed 0' >/dev/null
done
if [ -z "$MAIL" ]; then
    note "【红】结盟信没发出去（看上面的 diplo 回执原文）"
    exit 1
fi
reading "ally.mail=#${MAIL}"
srv_or_die "/execute as Alex run worldbox diplo respond $MAIL accept" 'Alex 接受结盟信' >/dev/null
sleep 2
note "  respond → $(grep -aF 'diplo 回执' "$SRV_LOG" | tail -1)"
srv_or_die '/worldbox diplo alliance list' '列出全服联盟' >/dev/null
sleep 1
note "  alliance list → $(grep -aF 'diplo：' "$SRV_LOG" | tail -1 | head -c 400)"
reading "ally.list=$(grep -aF 'diplo：' "$SRV_LOG" | tail -1 | head -c 400)"

step "11 等客户端快照里出现盟友格**及其矩形**（最多 120 秒）"
ALLY_SEEN=0
for i in $(seq 1 60); do
    DIAG_NOW=$(diag_raw)
    if [ "$(ally_has_cell "$DIAG_NOW")" = "1" ] && [ "$(ally_has_rect "$DIAG_NOW")" = "1" ]; then
        ALLY_SEEN=1
        note "  第 $i 轮看到盟友格读数：$(ally_cells_of "$DIAG_NOW")"
        note "  第 $i 轮看到盟友格矩形：$(ally_rects_of "$DIAG_NOW")"
        break
    fi
    sleep 2
done
[ "$ALLY_SEEN" = 1 ] || note "【红】等 120 秒客户端诊断里还是没看到盟友格（或没报矩形）"

step "12 同盟帧 02-ally（同一机位、同一世界时间）"
frame 02-ally
ALLY_LINE=$(grep -aF '02-ally' "$DIAG_TSV" | head -1 | cut -f2-)
reading "diag.ally=$(printf '%s' "$ALLY_LINE" | head -c 900)"
reading "ally.cells.ally=$(ally_cells_of "$ALLY_LINE")"
reading "ally.rects.ally=$(ally_rects_of "$ALLY_LINE")"
reading "ally.capital.ally=$(capital_ally_count "$ALLY_LINE")"

step "13 汇总"
note "solo 首都盟友数=${SOLO_LINE:+$(capital_ally_count "$SOLO_LINE")} / ally 首都盟友数=${ALLY_LINE:+$(capital_ally_count "$ALLY_LINE")}"
note "ally 拼图格矩形=$(ally_rects_of "$ALLY_LINE")（判据就围着这条矩形量）"
note "服端 watchdog 单 tick 超时警告数=$(grep -acF 'A single server tick took' "$SRV_LOG" 2>/dev/null || true)（关掉 max-tick-time 后应不再强杀）"
cat "$DIAG_TSV" | cut -f1 | tr '\n' ' '; echo
ls -l "$SHOTS" | tee -a "$READINGS"
if [ -f "${VB_OUT_DIR:-}/resample.tsv" ]; then cat "${VB_OUT_DIR}/resample.tsv"; fi
if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
    {
        echo "### Item 188 同盟拼图场景"
        echo '```'
        cat "$READINGS"
        echo '```'
    } >>"$GITHUB_STEP_SUMMARY"
fi
note "场景结束"
