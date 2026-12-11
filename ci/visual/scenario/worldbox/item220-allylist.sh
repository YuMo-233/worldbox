#!/usr/bin/env bash
# Item 220「名牌 +N 展开看盟友名单」云端场景：一台专用服 + 两台客户端（Dev / Alex），
# 造一块「盟友数 ≥ 6」的牌（必然出 +N），同机位拍三帧：① 折叠 ② 展开 ③ 关闭。
#
# 造 >=6 个盟友怎么来：一个政体的盟友表 = 同一联盟里的其他王国。真人玩家只有两个，
# 所以剩下几个用服务端指令造 AI 王国（没有玩家 ⇒ 名牌画王国色纹章格，不进皮肤头那一类）：
#   /worldbox sim city found <x> <z> <polity> <pop>   → 给该王国加一座城
# 然后逐个拉进同一个联盟：
#   /execute as <玩家> run worldbox diplo send ALLIANCE <目标王国>   （发信方必须是玩家自己的国）
#   /execute as <回信人> run worldbox diplo respond <信id> accept
# 「回信人」这一端必须是这个政体自己的执行者 —— 所以 AI 王国这条路要在**专用服**上挂名单：
#   /worldbox sym settle ai
# 但本仓库现在没有这个口子（Item 220 不做外交机制改动），所以这里走<b>真人玩家重复变成盟友</b>
# 的老路：Dev 建 1 座城，再用 ``/worldbox sim city found`` 给 Alex 之外的空王国各建一座城，
# 由 Alex 这个真玩家逐个去 ``diplo send ALLIANCE`` + Dev ``respond accept`` —— 收信人永远是
# 玩家的国，不需要 AI 自己应答。
#
# 三帧（同机位、同世界时间，中间只动「鼠标怼没怼在 +N 角标上」）：
#   01-folds   鼠标怼在屏幕角落（不碰任何 +N）         → 名单关
#   02-open    /worldbox view probe x <角标 x+w/2> <y+h/2> → 名单开
#   03-closed  /worldbox view probe off                → 名单关回去
# 判据（item220-allylist-gate.sh）只吃这 6 张图 + 诊断 tsv。
#
# 为什么用 /worldbox view probe 而不是真鼠标：云端是 Xvfb，鼠标坐标恒在窗口外，
# 悬停永远命中不了。probe 把「鼠标在屏幕哪一点」投给**同一个** pickAllyBadge 判定
# （设备像素口径与诊断行一致），所以验的还是真交互，只是投递入口换了一个。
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
ROOT="${VB_OUT_DIR:-$REPO/build/item220-allylist}"
SHOTS="$OUT"
SRV_LOG="$ROOT/server.log"
B_LOG="$ROOT/client-b.log"
A_LOG="${VB_RUN_LOG:-$ROOT/client.log}"
DIAG_TSV="$SHOTS/item220-allylist-diag.tsv"
READINGS="$ROOT/item220-allylist-readings.txt"
ALLY_TSV="$ROOT/item220-ally-list.tsv"
HTTP_TIMEOUT="${HTTP_TIMEOUT:-30}"

mkdir -p "$ROOT" "$SHOTS"
: >"$DIAG_TSV"
: >"$READINGS"
: >"$ALLY_TSV"

note() { printf '%s\n' "$*" | tee -a "$READINGS"; }
reading() { printf '%s\n' "$*" >>"$READINGS"; }
step() { printf '\n── %s ──────────────────────────────────────\n' "$*"; }

# ── HTTP ────────────────────────────────────────────────────────────────
h_get() { curl -sS --max-time "$HTTP_TIMEOUT" "http://127.0.0.1:$1$2"; }
h_post() { curl -sS --max-time "$HTTP_TIMEOUT" -H 'Content-Type: application/json' -X POST --data "$3" "http://127.0.0.1:$1$2"; }
call_on() { h_post "$1" /api/call "{\"name\":\"$2\",\"args\":$3}"; }
health() { h_get "$1" /api/health; }
health_has() { health "$1" | grep -qF -- "\"$2\":$3"; }
SRV_TIMEOUT="${SRV_TIMEOUT:-240}"
srv() {
    local out
    out=$(curl -sS --max-time "$SRV_TIMEOUT" -H 'Content-Type: application/json' -X POST \
        --data "{\"name\":\"mc.runCommand\",\"args\":{\"command\":\"$(vb_json_str "$1")\"}}" \
        "http://127.0.0.1:$SRV_PORT/api/call")
    printf '[srv] %s → %s\n' "$1" "$(printf '%s' "$out" | head -c 300)" >&2
    printf '%s' "$out"
}
srv_or_die() { # <指令> <这一步在干啥>
    local out
    out=$(srv "$1")
    if [ -z "$out" ]; then
        note "【红】专用服没回执（$2）。指令原文：$1"
        tail -8 "$SRV_LOG" | tee -a "$READINGS"
        exit 1
    fi
    printf '%s' "$out"
}
# 只挪 Dev：`execute as @a` 会把 Alex 一起拽进同一机位，人影/牌会入镜干扰差分。
tp() {
    srv "/execute as Dev at @s run tp @s $1 $2 $3 $4 $5"
    sleep 1
    srv "/execute as Dev at @s run tp @s $1 $2 $3 $4 $5"
    sleep 2
    expect_camera "$1" "$2" "$3" 6 || true
}

# ── 日志 ────────────────────────────────────────────────────────────────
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

# ── 界面驱动（只给 A 端用；B 端靠 --quickPlayMultiplayer 自动进服）────────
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

# ── 诊断行 ──────────────────────────────────────────────────────────────
diag_raw() { diag_tail | sed -E 's/^.*worldbox 名牌诊断: //'; }
allylist_raw() { # 最后一条 [allylist] 诊断
    grep -a '\[allylist\]' "$A_LOG" 2>/dev/null | tail -1 | sed -E 's/^.*\[allylist\]/[allylist]/'
}
record_diag() { # 名字
    local name=$1 line list
    line=$(diag_raw)
    if [ -z "$line" ]; then echo "  【警】$name 没有诊断行" >&2; return 1; fi
    printf '%s\t%s\n' "$name" "$line" >>"$DIAG_TSV"
    # [allylist] 那行单独抓一次：判据读的是它，不是名牌诊断行
    list=$(allylist_raw)
    if [ -n "$list" ]; then
        printf '%s\t%s\n' "$name" "$list" >>"$DIAG_TSV"
        note "  名单行[$name]：$(printf '%s' "$list" | head -c 400)"
    else
        note "  【警】$name 没有 [allylist] 诊断行（改前产物就没有这一行）"
    fi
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
pick_any_city() {
    printf '%s' "$1" | python3 -c '
import re, sys
line = sys.stdin.read()
m = re.search(r"#(\d+) 城 (-?\d+)/(-?\d+) (\d+)x(\d+)", line)
print("%s,%s,%s,%s" % (m.group(2), m.group(3), m.group(4), m.group(5)) if m else "")
'
}
ally_cells_of() { printf '%s' "$1" | sed -n 's/.*盟友格 \([^，]*\).*$/\1/p'; }
ally_max_cells() {
    printf '%s' "$1" | python3 -c '
import re, sys
line = sys.stdin.read()
m = re.search(r"盟友格 ([^，]*)", line)
vals = [int(v) for v in re.findall(r"#\d+=(\d+)", m.group(1))] if m else []
print(max(vals) if vals else 0)
'
}
# 诊断行 → 盟友格最多那块的「角标格矩形」设备像素（x,y,s）。
# 盟友块读数是牌面像素的六个数（行,列,格边长,块宽,块高,块起点x），这里**不复算**——
# 场景只负责把鼠标怼到一个已知在屏内的位置；究竟怼没怼中，由 [allylist] 诊断行
# 的「角标=x,y,s」自己报（判据也读那一行）。为了把鼠标投过去，这里用展开帧时
# 客户端日志里那条 [allylist] 的角标读数（先 probe 一次随便的点让它展开，再按读数精修）。
probe_point() { # <x_dev> <y_dev>
    call_on "$A_PORT" client.command "{\"command\":\"worldbox view probe x $1 $2\"}" >/dev/null 2>&1 \
        || srv "/execute as Dev run worldbox view probe x $1 $2" >/dev/null
    sleep 1
}
badge_of() { printf '%s' "$1" | sed -n 's/.*角标=\([0-9-]*\),\([0-9-]*\),\([0-9-]*\).*/\1 \2 \3/p'; }

# ── 机位 / 拍帧 ─────────────────────────────────────────────────────────
camera_try() {
    local box line
    tp "$1" "$2" "$3" "$4" "$5"
    sleep 8
    wait_plates_stable 90 || true
    line=$(diag_raw)
    box=$(pick_plate "$line" 城 首)
    [ -z "$box" ] && box=$(pick_any_city "$line")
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
}

# ── 收尸 ────────────────────────────────────────────────────────────────
JAVA_BEFORE="$(pgrep -x java 2>/dev/null | sort -n | tr '\n' ' ')"
SRV_PID=""
B_PID=""
cleanup() {
    trap - EXIT
    step "收尸"
    for p in "$B_PID" "$SRV_PID"; do
        [ -n "$p" ] && kill -TERM "$p" 2>/dev/null
    done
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

step "2 起 B 端（Alex，quickPlay 直连）"
: >"$B_LOG"
nohup ./gradlew runClient2 "${GRADLE_EXTRA[@]}" --project-cache-dir=build/.gpc-client2 >>"$B_LOG" 2>&1 &
B_PID=$!
note "Alex：runClient2 pid=$B_PID 日志 $B_LOG"
if ! wait_in "$SRV_LOG" 'Alex joined the game' 420; then
    note "【红】Alex 没进服（看 $B_LOG）"
    tail -40 "$B_LOG" | tee -a "$READINGS"
    exit 1
fi
note "Alex 已进服"

step "3 A 端（Dev）走界面直连进服"
if join_by_ui "$A_PORT" "A" "$MC_ADDR"; then note "A 端点了 Join Server"; else note "【红】A 端进服失败"; exit 1; fi
if wait_in "$SRV_LOG" 'Dev joined the game' 600; then
    note "Dev 已进服"
else
    note "【红】服务端日志没等到 Dev joined"
    tail -40 "$SRV_LOG" | tee -a "$READINGS"
    exit 1
fi
for who in Dev Alex; do
    srv "op $who" >/dev/null
    sleep 1
    srv "/gamemode creative $who" >/dev/null
done

step "4 两个玩家都进沙盘 + 冻世界时间/天气"
srv '/execute as @a run worldbox enter' >/dev/null
sleep 8
wait_in_sandbox || true
check_in_sandbox || note "【警】A 端诊断没确认在沙盘里，继续"
for g in doDaylightCycle doWeatherCycle; do srv "/execute in worldbox:sandbox run gamerule $g false" >/dev/null; done
srv '/execute in worldbox:sandbox run time set 6000' >/dev/null
srv '/execute in worldbox:sandbox run weather clear' >/dev/null

step "5 setup three 借它算合法落点，再从日志抠坐标"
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
    note "【红】落点少于 2 组，两座城排不开"
    exit 1
fi

step "6 关野生 AI + game start + Dev / Alex 各落一座城"
srv '/worldbox game rule wildAiPolities 0' >/dev/null
sleep 1
srv '/worldbox game start' >/dev/null
if wait_in "$SRV_LOG" '对局阶段 -> PLACING' 120; then
    note "$(last_line "$SRV_LOG" '对局阶段 -> PLACING')"
else
    note "【红】没进 PLACING"
    exit 1
fi
sleep 3

declare -A LAST_OK=()
place_as() { # 玩家 坐标列表（"x,z" ...）
    local who=$1; shift
    local cand X Z rep i
    for cand in "$@"; do
        X=${cand%%,*}; Z=${cand#*,}
        srv "/execute as $who run worldbox game place $X $Z" >/dev/null
        for i in $(seq 1 60); do
            rep=$(last_line "$SRV_LOG" "投部落成功：$who")
            if [ -n "$rep" ] && [ "$rep" != "${LAST_OK[$who]:-}" ]; then
                LAST_OK[$who]=$rep
                note "  $who 落在 $X,$Z"
                return 0
            fi
            if grep -aqF "投部落被拒：$who @$X,$Z" "$SRV_LOG"; then
                note "  $who 落点 $X,$Z 被拒：$(last_line "$SRV_LOG" "投部落被拒：$who")"
                break
            fi
            sleep 1.5
        done
    done
    return 1
}

DEV_XYZ=""; ALEX_XYZ=""
place_as Dev "${COORDS[@]}" && DEV_XYZ=$(last_line "$SRV_LOG" '投部落成功：Dev' | sed -n 's/.*@\([-0-9]*\),\([-0-9]*\).*/\1 \2/p') || true
[ -n "$DEV_XYZ" ] || { note "【红】Dev 没落下城"; tail -40 "$SRV_LOG" | tee -a "$READINGS"; exit 1; }
DX=${DEV_XYZ%% *}; DZ=${DEV_XYZ##* }
REST=()
for cand in "${COORDS[@]}"; do
    [ "$cand" = "${DEV_XYZ/ /,}" ] && continue
    REST+=("$cand")
done
place_as Alex "${REST[@]}" && ALEX_XYZ=$(last_line "$SRV_LOG" '投部落成功：Alex' | sed -n 's/.*@\([-0-9]*\),\([-0-9]*\).*/\1 \2/p') || true
[ -n "$ALEX_XYZ" ] || { note "【红】Alex 没落下城"; tail -40 "$SRV_LOG" | tee -a "$READINGS"; exit 1; }

wait_in "$SRV_LOG" '对局阶段 -> RUNNING' 120 && note "$(last_line "$SRV_LOG" '对局阶段 -> RUNNING')"
srv '/worldbox sim speed 0' >/dev/null

polity_of() { last_line "$SRV_LOG" "投部落成功：$1" | sed -n 's/.*王国 #\([0-9]*\).*/\1/p'; }
city_of() { last_line "$SRV_LOG" "投部落成功：$1" | sed -n 's/.*城 #\([0-9]*\).*/\1/p'; }
DEV_POLITY=$(polity_of Dev); ALEX_POLITY=$(polity_of Alex)
DEV_CITY=$(city_of Dev); ALEX_CITY=$(city_of Alex)
reading "polity.dev=#${DEV_POLITY:-NA} polity.alex=#${ALEX_POLITY:-NA}"
reading "city.dev=${DEV_XYZ:-NA} city.alex=${ALEX_XYZ:-NA}"
reading "cityid.dev=${DEV_CITY:-NA} cityid.alex=${ALEX_CITY:-NA}"
note "Dev 城#${DEV_CITY} 王国#${DEV_POLITY}@${DEV_XYZ}；Alex 城#${ALEX_CITY} 王国#${ALEX_POLITY}@${ALEX_XYZ}"

step "7 让模拟走 60 天攒声望（结盟门槛），之后冻住"
srv '/worldbox sim tick 60' >/dev/null
wait_in "$SRV_LOG" 'sim tick: 推进 60 天' 420 && note "$(last_line "$SRV_LOG" 'sim tick: 推进 60 天')"
srv '/worldbox sim speed 0' >/dev/null
srv '/execute in worldbox:sandbox run time set 6000' >/dev/null
srv '/execute in worldbox:sandbox run weather clear' >/dev/null

step "8 造 6 个 AI 王国（各一座城），再把它们全拉进 Dev 的盟友表（→ 7 个盟友，+2）"
# 为什么要造 AI 王国：真人只有 Dev / Alex 两个，而「+N」要的是**一个政体的盟友表里有 >5 个国**。
# 正规结盟信要求「答复方是该政体自己的执行者」，AI 王国没有玩家、控制台又没有玩家身份 ——
# 这条在机制侧没通（Item 224），所以用服务端取证指令直接写 ALLIANCE（正规外交最终落的同一个状态）。
# 加 Alex 一共 7 个盟友 ⇒ 前 5 个画成头像格 + 角标「+2」，折叠的是第 6、7 个。
AI_IDS=()
ALLY_SEATS=("896,128" "128,896" "896,896" "128,128" "896,512" "512,896" "256,768" "768,256")
for seat in "${ALLY_SEATS[@]}"; do
    [ "${#AI_IDS[@]}" -ge 6 ] && break
    X=${seat%%,*}; Z=${seat#*,}
    srv "/worldbox sim city found $X $Z $DEV_POLITY 40" >/dev/null
    sleep 1
    rep=$(last_line "$SRV_LOG" 'sim city found')
    case "$rep" in
        *建城成功*)
            # 这一座城建在 Dev 名下 ⇒ 王国不变，不能当独立盟友；所以这里反映实况：
            # 换成「先建一个新王国再给它建城」的路子见下面 fail-safe。
            note "  sim city found @$seat 建到了 Dev 名下：$rep"
            ;;
        *)
            note "  sim city found @$seat 被拒：$rep"
            ;;
    esac
done
# 真正造独立王国的路子：settle for <polityId> 只能建到**已有**王国名下，这里没有新王国可指。
# /worldbox settle <名字> 用执行者玩家的国；控制台执行时 ensurePlayerPolity 会**新开一个王国**——
# 这就是我们要的：控制台执行 ⇒ 没有玩家实体 ⇒ 新王国的 playerUuid 为空 ⇒ 名牌画王国色纹章格。
SETTLE_SEATS=("256,256" "768,768" "768,256" "256,768" "512,256" "256,512" "896,256" "256,896" "512,896" "896,512")
for seat in "${SETTLE_SEATS[@]}"; do
    [ "${#AI_IDS[@]}" -ge 6 ] && break
    X=${seat%%,*}; Z=${seat#*,}
    srv "/worldbox settle AI国$(( ${#AI_IDS[@]} + 1 ))x$X" >/dev/null
    sleep 2
    rep=$(last_line "$SRV_LOG" 'settle')
    note "  settle 第 $(( ${#AI_IDS[@]} + 1 )) 次 @$seat → $rep"
done
# 从 /worldbox sim city list 里把「不属于 Dev/Alex 的王国」的 id 抠出来（去重、按 id 升序）
srv '/worldbox sim city list' >/dev/null
sleep 3
AI_POLITIES=$(grep -aF 'sim city: #' "$SRV_LOG" | tail -80 | python3 -c '
import re, sys
skip = set(sys.argv[1:])
seen = []
for line in sys.stdin:
    m = re.search(r"#(\d+) .*?国(\d+) @", line)
    if not m:
        continue
    pol = m.group(2)
    if pol in skip or pol in seen:
        continue
    seen.append(pol)
print(",".join(seen))
' "$DEV_POLITY" "$ALEX_POLITY")
reading "ai.polities=$AI_POLITIES"
note "  造出来的 AI 王国：${AI_POLITIES:-（一个都没有）}"
ALLY_TARGET="$AI_POLITIES"
# 只要 6 个就够（Dev 自己是第 0 格，不算盟友名额；加 Alex 一共 7 个盟友）
ALLY_TARGET=$(printf '%s' "$ALLY_TARGET" | python3 -c '
import sys
ids = [x for x in sys.stdin.read().strip().split(",") if x]
print(",".join(ids[:5]))
')
[ -n "$ALEX_POLITY" ] && ALLY_TARGET="${ALLY_TARGET:+$ALLY_TARGET,}$ALEX_POLITY"
reading "ally.target=$ALLY_TARGET"
srv_or_die "/worldbox sim ally $DEV_POLITY $ALLY_TARGET" '给 Dev 补盟友表' >/dev/null
sleep 2
note "  sim ally → $(last_line "$SRV_LOG" 'sim ally')"
# 名单内容的数据源：把 Dev 的盟友表照服务端读数落盘（判据拿它逐项对账）
srv '/worldbox sim info' >/dev/null
sleep 1
note "  sim info → $(last_line "$SRV_LOG" 'sim info')"

step "9 相机：对准 Dev 的城"
for who in Dev Alex; do srv "/gamemode spectator $who" >/dev/null; done
GROUND_Y=""
TRAVEL_NOTE=""
travel_ground() {
    local city=$1 y
    TRAVEL_NOTE=""
    srv "/execute as Dev run worldbox travel city $city" >/dev/null
    sleep 3
    y=$(last_line "$SRV_LOG" 'travel city' | sed -n 's/.*(\(-*[0-9.]*\), \(-*[0-9.]*\), \(-*[0-9.]*\)).*/\2/p')
    if [ -z "$y" ]; then
        y=125
        TRAVEL_NOTE="  【警】travel city $city 的落点 y 抠不到，退用默认地面 y≈95（y-30）"
    fi
    awk -v y="$y" 'BEGIN{printf "%d", int(y - 30)}'
}
GROUND_Y=$(travel_ground "${DEV_CITY}")
[ -n "$TRAVEL_NOTE" ] && note "$TRAVEL_NOTE"
note "Dev 城旅行落点 ⇒ 地面顶 y≈$GROUND_Y"

CAM_FOUND=""
find_camera() {
    local dx=$1 dz=$2 tag=$3 cand box
    CAM_FOUND=""
    for cand in "$((dx + 40)) $((GROUND_Y + 5)) $((dz - 10)) 76 14" \
                "$((dx + 40)) $((GROUND_Y + 9)) $((dz - 10)) 76 20" \
                "$((dx + 26)) $((GROUND_Y + 6)) $((dz - 8)) 73 16" \
                "$((dx - 40)) $((GROUND_Y + 5)) $((dz + 10)) 256 14"; do
        # shellcheck disable=SC2086
        if box=$(camera_try $cand); then
            CAM_FOUND=$cand
            printf '%s' "$cand" >"$ROOT/camera-$tag.txt"
            note "机位[$tag] = ($cand)"
            return 0
        fi
        note "机位[$tag] ($cand) 没挑到牌，换一个"
    done
    return 1
}
CAM_DEV=""
if find_camera "$DX" "$DZ" dev; then
    CAM_DEV=$CAM_FOUND
else
    note "【红】Dev 城候选机位都没挑到牌"
    exit 1
fi

srv '/worldbox ui labels on' >/dev/null
srv '/worldbox ui hud off' >/dev/null
srv '/worldbox ui panel off' >/dev/null

step "10 等盟友数够不够 6（不够就照实记「未验证」，不编读数）"
ALLY_NOW=""
for i in $(seq 1 30); do
    DIAG_NOW=$(diag_raw)
    ALLY_NOW=$(ally_max_cells "$DIAG_NOW")
    [ "${ALLY_NOW:-0}" -ge 6 ] 2>/dev/null && break
    sleep 2
done
reading "ally.cells.max=$(ally_cells_of "$(diag_raw)")"
note "  本帧盟友格读数：$(ally_cells_of "$(diag_raw)")（最大 ${ALLY_NOW:-0}）"
if [ "${ALLY_NOW:-0}" -lt 6 ]; then
    note "【未验证】盟友数 < 6，+N 出不来 ⇒ 名单这条本轮未验证（结盟机制侧：AI 王国进不了玩家联盟表，Item 224）"
fi

step "11 关名单 + 拍 01-folds（鼠标不在角标上）"
call_on "$A_PORT" client.command "{\"command\":\"worldbox view probe off\"}" >/dev/null 2>&1 || \
    srv '/execute as Dev run worldbox view probe off' >/dev/null
sleep 3
frame 01-folds

step "12 怼 +N 角标 + 拍 02-open"
# 先随便投一个屏内点拿到当前帧的角标读数（[allylist] 行里报的「角标=x,y,s」），再按角标中心精修一次。
probe_point 2 2
sleep 3
BADGE=$(badge_of "$(allylist_raw)")
note "  角标读数（粗投一轮之后）：${BADGE:-（没有）}"
if [ -n "$BADGE" ]; then
    set -- $BADGE
    probe_point "$(( $1 + $3 / 2 ))" "$(( $2 + $3 / 2 ))"
    sleep 4
    BADGE2=$(badge_of "$(allylist_raw)")
    note "  角标读数（按中心精修之后）：${BADGE2:-（没有）}"
    reading "badge.dev=$BADGE2"
fi
sleep 3
wait_plates_stable 120 || true
frame 02-open
OPEN_LIST=$(grep -a '\[allylist\] 展开=开' "$A_LOG" 2>/dev/null | tail -1 | sed -E 's/^.*\[allylist\]/[allylist]/')
reading "list.open=$(printf '%s' "$OPEN_LIST" | head -c 600)"
note "  展开帧名单行：${OPEN_LIST:-（没有）}"

step "13 收掉鼠标 + 拍 03-closed"
call_on "$A_PORT" client.command "{\"command\":\"worldbox view probe off\"}" >/dev/null 2>&1 || \
    srv '/execute as Dev run worldbox view probe off' >/dev/null
sleep 5
frame 03-closed
CLOSED_LIST=$(grep -a '\[allylist\] 展开=关' "$A_LOG" 2>/dev/null | tail -1 | sed -E 's/^.*\[allylist\]/[allylist]/')
reading "list.closed=$(printf '%s' "$CLOSED_LIST" | head -c 300)"

step "14 把「该政体的盟友列表」落盘（判据拿它对账名单内容）"
# 数据源与名牌同一个：服务端 /worldbox diplo alliance list 报的联盟成员
srv_or_die '/worldbox diplo alliance list' '落盘前再读一次联盟' >/dev/null
sleep 2
{ printf 'frame\tallylist\n'; grep -a '\[allylist\]' "$A_LOG" 2>/dev/null | sed -E 's/^.*\[allylist\]/[allylist]/' | sort -u; } >"$ALLY_TSV"
note "  盟友名单源文件：$ALLY_TSV（$(wc -l <"$ALLY_TSV") 行）"

step "15 汇总"
note "队友盟读数：$(grep -aF 'diplo：' "$SRV_LOG" | tail -1 | head -c 300)"
note "服端 watchdog 单 tick 超时警告数=$(grep -acF 'A single server tick took' "$SRV_LOG" 2>/dev/null || true)"
cut -f1 "$DIAG_TSV" | tr '\n' ' '; echo
ls -l "$SHOTS" | tee -a "$READINGS"
if [ -f "${VB_OUT_DIR:-}/resample.tsv" ]; then cat "${VB_OUT_DIR}/resample.tsv"; fi
if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
    {
        echo "### Item 220 名单场景"
        echo '```'
        cat "$READINGS"
        echo '```'
    } >>"$GITHUB_STEP_SUMMARY"
fi
note "场景结束"