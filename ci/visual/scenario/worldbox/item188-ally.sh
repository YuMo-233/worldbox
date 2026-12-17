#!/usr/bin/env bash
# Item 188 盟友头像块（v3）云端场景：一台专用服 + 四台客户端（Dev / Alex / Bo / Cy），四座城，
# 结出「1 个盟友」与「3 个盟友」两种牌，各拍一组「结盟前 / 结盟后」同机位帧。
#
# 为什么必须四个真人玩家：盟友头像块的格数 = 盟友里**带玩家皮肤**的政体数
# （NameplateRenderer.allyUuids 跳过 playerUuid 空白的政体，AI 王国恒为空）。
# 要同时拍到 n=1 与 n=3，就得有 4 个玩家各自立国：
#   Dev  ←→ Alex                （Dev 的 1 个盟友 = Alex）
#   Alex ←→ Dev / Bo / Cy       （Alex 的 3 个盟友）
#
# 全部走服务端指令，不点界面（A 端进服用界面直连，那是既有链路）：
#   worldbox setup three <seed>   → 借它算出合法落点（planTriangle）
#   worldbox game start           → 清空重进 PLACING（四人必须都已在线，否则名单拍不全）
#   execute as <玩家> run worldbox game place x z → 各自立国
#   worldbox sim tick 60          → 声望 +1/天，结盟门槛 60（SimRules.ALLIANCE_RENOWN_MIN）
#   execute as <玩家> run worldbox diplo send ALLIANCE <目标王国>
#   execute as Alex run worldbox diplo respond <信号> accept
#
# 两个机位各拍两轮（结盟前 / 结盟后，同机位同世界时间）：
#   01-dev-solo  → 机位对准 Dev 的城，此时 Dev 牌上 0 格盟友
#   02-alex-solo → 机位对准 Alex 的城
#   03-dev-ally  → 结盟后回到机位一，Dev 牌 2 个盟友格（城主 + Alex）+ 1 个附庸格（Bo）
#   04-alex-ally → 结盟后回到机位二，Alex 牌 4 个盟友格（城主 + Dev / Bo / Cy）
# 判据（item188-ally-gate.sh）只吃这 12 张图 + 诊断 tsv，阈值常量不许放宽。
#
# v5 口径：附庸不进盟友块，单独成档挂在盟友块下方（边长 2/3、左沿对齐城主格、1 像素「└」连线）。
# 所以「盟友格」读数只数城主格 + 盟友格；附庸格在「附庸档 / 附庸格位 / 附庸格样」三段读数里。
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../.." && pwd)"
# shellcheck source=/dev/null
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh" "${1:-zh_cn}"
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
C_LOG="$ROOT/client-c.log"
D_LOG="$ROOT/client-d.log"
A_LOG="${VB_RUN_LOG:-$ROOT/client.log}"
DIAG_TSV="$SHOTS/item188-ally-diag.tsv"
READINGS="$ROOT/item188-ally-readings.txt"
HTTP_TIMEOUT="${HTTP_TIMEOUT:-30}"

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
        note "【红】server.log 末尾："
        grep -aF -e 'A single server tick took' -e 'server will forcibly shutdown' -e 'Stopping server' "$SRV_LOG" | tail -5 | tee -a "$READINGS"
        tail -5 "$SRV_LOG" | tee -a "$READINGS"
        exit 1
    fi
    printf '%s' "$out"
}

# 只挪 Dev（`execute as @a` 会把另外三台一起拽进同一机位，人影/牌会入镜干扰差分）。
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

# ── 界面驱动（只给 A 端用；B/C/D 靠 --quickPlayMultiplayer 自动进服）────────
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

# ── 诊断行 ────────────────────────────────────────────────────────────────
diag_raw() { diag_tail | sed -E 's/^.*worldbox 名牌诊断: //'; }
record_diag() { # 名字
    local name=$1 line
    line=$(diag_raw)
    if [ -z "$line" ]; then echo "  【警】$name 没有诊断行" >&2; return 1; fi
    printf '%s\t%s\n' "$name" "$line" >>"$DIAG_TSV"
    note "  诊断[$name]：$(printf '%s' "$line" | head -c 600)"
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
ally_cells_of() { printf '%s' "$1" | sed -n 's/.*盟友格 \([^，]*\).*$/\1/p'; }
ally_blocks_of() { printf '%s' "$1" | sed -n 's/.*盟友块 \([^，]*\).*$/\1/p'; }
ally_slots_of() { printf '%s' "$1" | sed -n 's/.*盟友格位 \([^，]*\).*$/\1/p'; }
ally_anchors_of() { printf '%s' "$1" | sed -n 's/.*锚点头像 \([^，]*\).*$/\1/p'; }
vassal_tier_of() { printf '%s' "$1" | sed -n 's/.*附庸档 \([^，]*\).*$/\1/p'; }
vassal_slots_of() { printf '%s' "$1" | sed -n 's/.*附庸格位 \([^，]*\).*$/\1/p'; }
vassal_colors_of() { printf '%s' "$1" | sed -n 's/.*附庸格样 \([^，]*\).*$/\1/p'; }
ally_max_cells() { # 诊断行 → 本帧所有牌里最大的盟友块格数（用来判断这块牌有没有块）
    printf '%s' "$1" | python3 -c '
import re, sys
line = sys.stdin.read()
m = re.search(r"盟友格 ([^，]*)", line)
vals = [int(v) for v in re.findall(r"#\d+=(\d+)", m.group(1))] if m else []
print(max(vals) if vals else 0)
'
}
vassal_max_cells() { # 诊断行 → 本帧所有牌里最大的附庸档格数（0 = 一张附庸档都没画出来）
    printf '%s' "$1" | python3 -c '
import re, sys
line = sys.stdin.read()
m = re.search(r"附庸档 ([^，]*)", line)
vals = [int(v.split(",")[0]) for v in re.findall(r"#\d+=([^ ]+)", m.group(1))] if m else []
print(max(vals) if vals else 0)
'
}

# ── 机位 / 拍帧 ──────────────────────────────────────────────────────────
pick_any_city() { # 诊断行 → 任意一块城牌的 x,y,w,h（不看是不是首都）
    local line=$1
    printf '%s' "$line" | python3 -c '
import re, sys
line = sys.stdin.read()
m = re.search(r"#(\d+) 城 (-?\d+)/(-?\d+) (\d+)x(\d+)", line)
print("%s,%s,%s,%s" % (m.group(2), m.group(3), m.group(4), m.group(5)) if m else "")
'
}
camera_try() { # x y z yaw pitch；成功时把牌面矩形写进 $ROOT/camera-box.txt
    local box line
    tp "$1" "$2" "$3" "$4" "$5"
    sleep 8
    wait_plates_stable 90 || true
    line=$(diag_raw)
    box=$(pick_plate "$line" 城 首)
    # 非首都的城也要认：我们只要求「相机确实看着有牌的一座城」（哪块牌是目标由盟友数认）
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
    srv '/worldbox ui labels off' >/dev/null
    sleep 3
    shot_valid "${name}-off.png"
    srv '/worldbox ui labels on' >/dev/null
    sleep 3
}

# ── 收尸 ─────────────────────────────────────────────────────────────────
JAVA_BEFORE="$(pgrep -x java 2>/dev/null | sort -n | tr '\n' ' ')"
SRV_PID=""
B_PID=""
C_PID=""
D_PID=""
BOT_JAVA_BEFORE=""
cleanup() {
    trap - EXIT
    step "收尸"
    for p in "$D_PID" "$C_PID" "$B_PID" "$SRV_PID"; do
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

# 两个小号（Bo / Cy）的活干完了：连 B 端一起杀，把 CPU 让给 A 端拍图。
# 城与王国留在模拟里，名牌不看属主在不在线 —— 盟友格照样画。
kill_clients() {
    local i n=0
    for i in $(pgrep -x java 2>/dev/null); do
        case " $BOT_JAVA_BEFORE " in *" $i "*) continue ;; esac
        kill -TERM "$i" 2>/dev/null
        n=$((n + 1))
    done
    note "已杀掉 $n 个新起的 java 进程（B/C/D：Alex、Bo、Cy）"
    sleep 6
}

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

step "2 依次起 B/C/D 三台客户端（Alex / Bo / Cy，quickPlay 直连）"
# 为什么一台一台起：NeoForge MDG 的 downloadAssets 只写一份 assets 属性文件，
# 并发起多台时一台正写、另一台的 prepareXXXRun 正读，就炸
# 「Asset properties file does not contain assets_root」（run 48622409195 实测）。
# 依次起、每台等到「joined the game」再起下一台，这一步就不可能撞。
BOT_JAVA_BEFORE="$(pgrep -x java 2>/dev/null | sort -n | tr '\n' ' ')"
say_client() { # <日志> <gradle run 任务> <project cache>  → 只把 pid 打到 stdout（别混进别的话）
    local log="$1" task="$2" cache="$3" pid
    : >"$log"
    nohup ./gradlew "$task" "${GRADLE_EXTRA[@]}" --project-cache-dir="$cache" >>"$log" 2>&1 &
    pid=$!
    printf '%s' "$pid"
}
B_PID=$(say_client "$B_LOG" runClient2 build/.gpc-client2)
note "Alex：runClient2 pid=$B_PID 日志 $B_LOG"
if ! wait_in "$SRV_LOG" 'Alex joined the game' 420; then
    note "【红】Alex 没进服（看 $B_LOG）"
    tail -40 "$B_LOG" | tee -a "$READINGS"
    exit 1
fi
note "Alex 已进服"
C_PID=$(say_client "$C_LOG" runClient3 build/.gpc-client3)
note "Bo：runClient3 pid=$C_PID 日志 $C_LOG"
if ! wait_in "$SRV_LOG" 'Bo joined the game' 420; then
    note "【红】Bo 没进服（看 $C_LOG）"
    tail -40 "$C_LOG" | tee -a "$READINGS"
    exit 1
fi
note "Bo 已进服"
D_PID=$(say_client "$D_LOG" runClient4 build/.gpc-client4)
note "Cy：runClient4 pid=$D_PID 日志 $D_LOG"
if ! wait_in "$SRV_LOG" 'Cy joined the game' 420; then
    note "【红】Cy 没进服（看 $D_LOG）"
    tail -40 "$D_LOG" | tee -a "$READINGS"
    exit 1
fi
note "Cy 已进服"

step "3 A 端（Dev）走界面直连进服"
if join_by_ui "$A_PORT" "A" "$MC_ADDR"; then note "A 端点了 Join Server"; else note "【红】A 端进服失败"; exit 1; fi
if wait_in "$SRV_LOG" 'Dev joined the game' 600; then
    note "Dev 已进服"
else
    note "【红】服务端日志没等到 Dev joined"
    tail -40 "$SRV_LOG" | tee -a "$READINGS"
    exit 1
fi
for who in Dev Alex Bo Cy; do
    srv "op $who" >/dev/null
    sleep 1
    srv "/gamemode creative $who" >/dev/null
done

step "4 四个玩家都进沙盘 + 冻世界时间/天气"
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
if [ "${#COORDS[@]}" -lt 3 ]; then
    note "【红】落点少于 3 组，四座城排不开"
    exit 1
fi

step "6 关野生 AI + game start + 四个玩家各落一座城"
srv '/worldbox game rule wildAiPolities 0' >/dev/null
sleep 1
srv '/worldbox game start' >/dev/null
if wait_in "$SRV_LOG" '对局阶段 -> PLACING' 120; then
    note "$(last_line "$SRV_LOG" '对局阶段 -> PLACING')"
else
    note "【红】没进 PLACING"
    tail -40 "$SRV_LOG" | tee -a "$READINGS"
    exit 1
fi
sleep 3

place_as() { # 玩家 坐标列表（"x,z" ...）
    local who=$1; shift
    local cand X Z rep i
    for cand in "$@"; do
        # 每次试之前先记下「这一行之前最后一次回执是哪条」，别把上一位玩家的成功当成本次成功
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

DEV_XYZ=""; ALEX_XYZ=""; BO_XYZ=""; CY_XYZ=""
declare -A LAST_OK=()
place_as Dev "${COORDS[@]}" && DEV_XYZ=$(last_line "$SRV_LOG" '投部落成功：Dev' | sed -n 's/.*@\([-0-9]*\),\([-0-9]*\).*/\1 \2/p') || true
[ -n "$DEV_XYZ" ] || { note "【红】Dev 没落下城"; tail -40 "$SRV_LOG" | tee -a "$READINGS"; exit 1; }
DX=${DEV_XYZ%% *}; DZ=${DEV_XYZ##* }
# Alex / Bo 用剩下两组候选；Cy 再远一点（近处的落点已经被占用，setup 只给 3 组）
REST=()
for cand in "${COORDS[@]}"; do
    [ "$cand" = "${DEV_XYZ/ /,}" ] && continue
    REST+=("$cand")
done
place_as Alex "${REST[@]}" && ALEX_XYZ=$(last_line "$SRV_LOG" '投部落成功：Alex' | sed -n 's/.*@\([-0-9]*\),\([-0-9]*\).*/\1 \2/p') || true
[ -n "$ALEX_XYZ" ] || { note "【红】Alex 没落下城"; tail -40 "$SRV_LOG" | tee -a "$READINGS"; exit 1; }
REST2=()
for cand in "${REST[@]}"; do
    [ "$cand" = "${ALEX_XYZ/ /,}" ] && continue
    REST2+=("$cand")
done
place_as Bo "${REST2[@]}" && BO_XYZ=$(last_line "$SRV_LOG" '投部落成功：Bo' | sed -n 's/.*@\([-0-9]*\),\([-0-9]*\).*/\1 \2/p') || true
[ -n "$BO_XYZ" ] || { note "【红】Bo 没落下城"; tail -40 "$SRV_LOG" | tee -a "$READINGS"; exit 1; }
# Cy 的城只要「合法 + 离别人 ≥ 结盟门槛」就行，它不进任何一张证据图。
# 别拿「Dev 城 ±700」这种偏移猜：棋盘是 1024（边距 100 ⇒ 合法区约 24..1000），
# 480+700 = 1180 直接 out_of_bounds（run 48626279570 实测，四个备选全被拒）。
# 这里按盘面网格给一串稳在合法区里、彼此散开的点，让服务端的 settleMinDistance 自己筛。
CY_CANDIDATES=("512,512" "256,256" "768,768" "768,256" "256,768" "512,256" "256,512" "896,512" "512,896" "128,512")
place_as Cy "${CY_CANDIDATES[@]}" \
    && CY_XYZ=$(last_line "$SRV_LOG" '投部落成功：Cy' | sed -n 's/.*@\([-0-9]*\),\([-0-9]*\).*/\1 \2/p') || true
[ -n "$CY_XYZ" ] || { note "【红】Cy 没落下城（候选：${CY_CANDIDATES[*]}）"; tail -40 "$SRV_LOG" | tee -a "$READINGS"; exit 1; }

wait_in "$SRV_LOG" '对局阶段 -> RUNNING' 120 && note "$(last_line "$SRV_LOG" '对局阶段 -> RUNNING')"
srv '/worldbox sim speed 0' >/dev/null

polity_of() { last_line "$SRV_LOG" "投部落成功：$1" | sed -n 's/.*王国 #\([0-9]*\).*/\1/p'; }
city_of() { last_line "$SRV_LOG" "投部落成功：$1" | sed -n 's/.*城 #\([0-9]*\).*/\1/p'; }
DEV_POLITY=$(polity_of Dev); ALEX_POLITY=$(polity_of Alex)
BO_POLITY=$(polity_of Bo); CY_POLITY=$(polity_of Cy)
DEV_CITY=$(city_of Dev); ALEX_CITY=$(city_of Alex)
reading "polity.dev=#${DEV_POLITY:-NA} polity.alex=#${ALEX_POLITY:-NA} polity.bo=#${BO_POLITY:-NA} polity.cy=#${CY_POLITY:-NA}"
reading "city.dev=${DEV_XYZ:-NA} city.alex=${ALEX_XYZ:-NA} city.bo=${BO_XYZ:-NA} city.cy=${CY_XYZ:-NA}"
reading "cityid.dev=${DEV_CITY:-NA} cityid.alex=${ALEX_CITY:-NA}"
note "Dev 城#${DEV_CITY} 王国#${DEV_POLITY}@${DEV_XYZ}；Alex 城#${ALEX_CITY} 王国#${ALEX_POLITY}@${ALEX_XYZ}；Bo 王国#${BO_POLITY}@${BO_XYZ}；Cy 王国#${CY_POLITY}@${CY_XYZ}"

# 附庸门槛（SimRules.VASSAL_STRENGTH_RATIO = 0.5）：附庸国兵力必须 ≤ 宗主的一半。
# 「每人只能投一次」挡住了同一玩家投第二座城，所以这里用服务端口子给 Dev 再建一座高人口城
# （/worldbox sim city found <x> <z> <王国> <人口>），把 Dev 的兵力拉到 Bo 的两倍以上。
DEV2_CANDIDATES=("896,896" "896,128" "128,896" "128,128" "896,512" "512,896")
DEV_SECOND=""
for cand in "${DEV2_CANDIDATES[@]}"; do
    X=${cand%%,*}; Z=${cand#*,}
    srv "/worldbox sim city found $X $Z $DEV_POLITY 400" >/dev/null
    sleep 1
    if last_line "$SRV_LOG" 'sim city found' | grep -qF '建城成功'; then
        DEV_SECOND="$X $Z"
        break
    fi
done
if [ -n "$DEV_SECOND" ]; then
    reading "city.dev.second=${DEV_SECOND/ /,}"
    note "  Dev 第二座城 @${DEV_SECOND/ /,}（人口 400，用来满足附庸兵力门槛）"
else
    note "【警】Dev 第二座城没建成（附庸那一步可能凑不出比值，看下面回执）"
fi

step "7 让模拟走 60 天攒声望（结盟门槛 60），之后冻住模拟"
srv '/worldbox sim tick 60' >/dev/null
if wait_in "$SRV_LOG" 'sim tick: 推进 60 天' 420; then note "$(last_line "$SRV_LOG" 'sim tick: 推进 60 天')"; fi
srv '/worldbox sim speed 0' >/dev/null
srv '/execute in worldbox:sandbox run time set 6000' >/dev/null
srv '/execute in worldbox:sandbox run weather clear' >/dev/null

step "8 相机：Dev 与 Alex 两座城各定一个机位（结盟前后都要用）"
for who in Dev Alex Bo Cy; do srv "/gamemode spectator $who" >/dev/null; done
GROUND_Y=""
TRAVEL_NOTE=""
travel_ground() { # <城 id> → 地面顶 y（只有那个数字进 stdout；解释性文字进 $TRAVEL_NOTE）
    local city=$1 y
    TRAVEL_NOTE=""
    srv "/execute as Dev run worldbox travel city $city" >/dev/null
    sleep 3
    # 日志原文：`[worldbox] travel city 480 → #1 银杉堡4 (480.5, 95.0, 768.5)`
    # （中间是城 id，所以 grep 'travel city' 而不是 'travel city →'）
    y=$(last_line "$SRV_LOG" 'travel city' | sed -n 's/.*(\(-*[0-9.]*\), \(-*[0-9.]*\), \(-*[0-9.]*\)).*/\2/p')
    if [ -z "$y" ]; then
        # travel 的反馈进玩家聊天、不进专用服日志 ⇒ 抠不到就用棋盘默认高度（item188 第一轮实测）
        y=125
        TRAVEL_NOTE="  【警】travel city $city 的落点 y 抠不到，退用默认地面 y≈95（y-30）"
    fi
    awk -v y="$y" 'BEGIN{printf "%d", int(y - 30)}'
}
GROUND_Y=$(travel_ground "${DEV_CITY}")
[ -n "$TRAVEL_NOTE" ] && note "$TRAVEL_NOTE"
note "Dev 城旅行落点 ⇒ 地面顶 y≈$GROUND_Y"

# 同一套相对偏移对两座城都试；命中的机位写进全局 CAM_FOUND（不进 stdout，避免和命令替换打架）
CAM_FOUND=""
find_camera() { # <基准 x> <基准 z> <tag>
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
# 两个机位都是「相对某座城」的偏移，定机位前必须先用 travel 把 Dev 送到那座城。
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

step "9 结盟前对照帧：Dev 城（01-dev-solo）"
frame 01-dev-solo
SOLO_DEV=$(grep -aF '01-dev-solo' "$DIAG_TSV" | head -1 | cut -f2-)
reading "diag.dev.solo=$(printf '%s' "$SOLO_DEV" | head -c 900)"

step "10 结盟前对照帧：Alex 城（02-alex-solo）"
srv "/execute as Dev run worldbox travel city $ALEX_CITY" >/dev/null
sleep 3
AX=${ALEX_XYZ%% *}; AZ=${ALEX_XYZ##* }
CAM_ALEX=""
if find_camera "$AX" "$AZ" alex; then
    CAM_ALEX=$CAM_FOUND
    reading "camera.alex=$CAM_ALEX"
else
    note "【红】Alex 城候选机位都没挑到牌"
    exit 1
fi
frame 02-alex-solo
SOLO_ALEX=$(grep -aF '02-alex-solo' "$DIAG_TSV" | head -1 | cut -f2-)
reading "diag.alex.solo=$(printf '%s' "$SOLO_ALEX" | head -c 900)"

step "11 结盟：Dev→Alex、Bo→Alex、Cy→Alex（三个都在 Alex 的盟友表里）"
srv_or_die '/worldbox game status' '结盟前探活' >/dev/null
note "  服端探活 OK；watchdog 警告数=$(grep -acF 'A single server tick took' "$SRV_LOG" 2>/dev/null || true)"

ally_with_alex() { # <玩家> <这一步>
    local who=$1 label=$2 mail="" rep attempt
    for attempt in 1 2 3; do
        srv_or_die "/execute as $who run worldbox diplo send ALLIANCE $ALEX_POLITY" "$label 第 $attempt 次发结盟信" >/dev/null
        sleep 2
        rep=$(last_line "$SRV_LOG" 'diplo 回执')
        note "  $who send 第 $attempt 次 → $rep"
        case "$rep" in
            *"信 #"*) mail=$(printf '%s' "$rep" | sed -n 's/.*信 #\([0-9]\+\).*/\1/p') ;;
        esac
        [ -n "$mail" ] && break
        srv '/worldbox sim tick 20' >/dev/null
        wait_in "$SRV_LOG" 'sim tick: 推进 20 天' 240 || true
        srv '/worldbox sim speed 0' >/dev/null
    done
    if [ -z "$mail" ]; then
        note "【红】$who 的结盟信没发出去（看上面的 diplo 回执原文）"
        return 1
    fi
    reading "ally.mail.$who=#$mail"
    srv_or_die "/execute as Alex run worldbox diplo respond $mail accept" "$who→Alex 结盟答复" >/dev/null
    sleep 2
    note "  $who → respond：$(last_line "$SRV_LOG" 'diplo 回执')"
    return 0
}
ally_with_alex Dev "Dev→Alex" || exit 1
ally_with_alex Bo "Bo→Alex" || exit 1
ally_with_alex Cy "Cy→Alex" || exit 1
srv_or_die '/worldbox diplo alliance list' '列出全服联盟' >/dev/null
sleep 1
note "  alliance list → $(grep -aF 'diplo：' "$SRV_LOG" | tail -1 | head -c 500)"
reading "ally.list=$(grep -aF 'diplo：' "$SRV_LOG" | tail -1 | head -c 500)"

# 附庸：Dev 收 Bo 当附庸（Dev 兵力已在上一步拉到 Bo 的两倍以上）。
# 之后 Dev 的块 = 城主格 + Alex（盟友）+ Bo（附庸，带边条）= 3 格，
# Alex 的块 = 城主格 + Dev/Bo/Cy 三个盟友 = 4 格 —— 正好是主人要的两张图。
if [ -n "$DEV_SECOND" ] && [ -n "$BO_POLITY" ]; then
    vassal_mail=""
    for attempt in 1 2 3; do
        srv_or_die "/execute as Dev run worldbox diplo send VASSAL $BO_POLITY" "Dev→Bo 附庸信 第 $attempt 次" >/dev/null
        sleep 2
        vrep=$(last_line "$SRV_LOG" 'diplo 回执')
        note "  Dev send VASSAL 第 $attempt 次 → $vrep"
        case "$vrep" in
            *"信 #"*) vassal_mail=$(printf '%s' "$vrep" | sed -n 's/.*信 #\([0-9]\+\).*/\1/p') ;;
        esac
        [ -n "$vassal_mail" ] && break
        srv '/worldbox sim tick 5' >/dev/null
        wait_in "$SRV_LOG" 'sim tick: 推进 5 天' 120 || true
        srv '/worldbox sim speed 0' >/dev/null
    done
    if [ -n "$vassal_mail" ]; then
        reading "vassal.mail=#$vassal_mail"
        srv_or_die "/execute as Bo run worldbox diplo respond $vassal_mail accept" "Dev→Bo 附庸答复" >/dev/null
        sleep 2
        note "  Bo → respond：$(last_line "$SRV_LOG" 'diplo 回执')"
        srv_or_die '/worldbox diplo vassal list' '列出附庸' >/dev/null
        sleep 1
        reading "vassal.list=$(grep -aF 'diplo：' "$SRV_LOG" | tail -1 | head -c 500)"
        note "  vassal list → $(grep -aF 'diplo：' "$SRV_LOG" | tail -1 | head -c 500)"
    else
        note "【警】Dev→Bo 的附庸信没发出去（多半是兵力比没达标，看上面的回执）"
    fi
fi
# 三台客户端的活干完了：杀掉，把 CPU 让给 A 端拍图（城与王国留在模拟里，名牌不看属主在不在线）
kill_clients

step "12 等客户端快照里出现盟友块与附庸档（最多 120 秒）"
ALLY_SEEN=0
for i in $(seq 1 60); do
    DIAG_NOW=$(diag_raw)
    # v5：要同时看到「盟友块」和「附庸档」两件东西 —— 只看盟友格会漏掉附庸这一档。
    if [ "$(ally_max_cells "$DIAG_NOW")" -ge 4 ] 2>/dev/null \
            && [ "$(vassal_max_cells "$DIAG_NOW")" -ge 1 ] 2>/dev/null; then
        ALLY_SEEN=1
        note "  第 $i 轮看到盟友格读数：$(ally_cells_of "$DIAG_NOW")"
        note "  第 $i 轮看到盟友块：$(ally_blocks_of "$DIAG_NOW")"
        note "  第 $i 轮看到附庸档：$(vassal_tier_of "$DIAG_NOW")"
        break
    fi
    sleep 2
done
[ "$ALLY_SEEN" = 1 ] || note "【警】等 120 秒客户端诊断里仍没同时看到 4 格盟友块与附庸档"

step "13 结盟后：Dev 城（03-dev-ally，城主 + 1 盟友 = 2 盟友格；另 1 个附庸格）"
srv "/execute as Dev run worldbox travel city $DEV_CITY" >/dev/null
sleep 3
# shellcheck disable=SC2086
camera_try $CAM_DEV || note "【警】Dev 机位没重新命中首都牌，照原机位拍"
frame 03-dev-ally
ALLY_DEV=$(grep -aF '03-dev-ally' "$DIAG_TSV" | head -1 | cut -f2-)
reading "diag.dev.ally=$(printf '%s' "$ALLY_DEV" | head -c 900)"
reading "diag.dev.vassal=$(vassal_tier_of "$ALLY_DEV")"

step "14 结盟后：Alex 城（04-alex-ally，城主 + 3 盟友 = 4 盟友格）"
srv "/execute as Dev run worldbox travel city $ALEX_CITY" >/dev/null
sleep 3
# shellcheck disable=SC2086
camera_try $CAM_ALEX || note "【警】Alex 机位没重新命中首都牌，照原机位拍"
frame 04-alex-ally
ALLY_ALEX=$(grep -aF '04-alex-ally' "$DIAG_TSV" | head -1 | cut -f2-)
reading "diag.alex.ally=$(printf '%s' "$ALLY_ALEX" | head -c 900)"
reading "diag.alex.vassal=$(vassal_tier_of "$ALLY_ALEX")"

step "15 AI 王国自己的牌（05-ai-kingdom）：证明纹章格渲染路径与王国色取色"
# 为什么单独拍这一帧：现机制下 AI 王国进不了玩家的盟友表（respond 的应答方由执行者玩家推出，
# op 没法代 AI 应答；updateAiDiplomacy 对涉及玩家政体的对子直接 continue，且只推进
# PEACE→TENSION→WAR，没有产出 ALLIANCE 的分支），所以「AI 盟友出现在别人的盟友格里」
# 这张帧造不出来。但「AI 王国的城主格画成该王国色的纹章格」这条渲染路径本身能验：
# 挑一座不属于 Dev/Alex/Bo/Cy 的城（= AI 王国的城），它的首都牌第 0 格必然是「纹」。
srv '/worldbox settle CI无主城' >/dev/null
sleep 4
note "  放移民（控制台执行 ⇒ 没有玩家实体 ⇒ 政体不绑 playerUuid，就是个 AI 王国）：$(last_line "$SRV_LOG" 'settle')"
srv '/worldbox sim city list' >/dev/null
sleep 3
AI_CANDIDATES=$(grep -aF 'sim city: #' "$SRV_LOG" | tail -60 | python3 -c '
import re, sys
skip = set(sys.argv[1:])
out = []
for line in sys.stdin:
    m = re.search(r"#(\d+) .*?国(\d+) @(-?\d+),(-?\d+)", line)
    if not m:
        continue
    cid, pol, x, z = m.group(1), m.group(2), m.group(3), m.group(4)
    if pol in skip:
        continue
    if any(o.split(",")[0] == cid for o in out):
        continue
    out.append("%s,%s,%s,%s" % (cid, x, z, pol))
print("\n".join(out))
' "$DEV_POLITY" "$ALEX_POLITY" "$BO_POLITY" "$CY_POLITY")
reading "ai.candidates=$(printf '%s' "$AI_CANDIDATES" | tr '\n' ' ')"
AI_FRAME=""
for cand in $AI_CANDIDATES; do
    ai_cid=${cand%%,*}; ai_rest=${cand#*,}
    ai_x=${ai_rest%%,*}; ai_rest=${ai_rest#*,}
    ai_z=${ai_rest%%,*}; ai_pol=${ai_rest#*,}
    srv "/execute as Dev run worldbox travel city $ai_cid" >/dev/null
    sleep 3
    # 这座城的地面高度跟 Dev 的城不一样，机位候选要按它自己的落点算
    ai_ground=$(travel_ground "$ai_cid")
    case "$ai_ground" in
        ''|*[!0-9]*) ai_ground=$GROUND_Y ;;
    esac
    GROUND_Y=$ai_ground
    if ! find_camera "$ai_x" "$ai_z" ai; then
        note "  AI 城 #$ai_cid（国$ai_pol）没挑到牌，换下一个"
        continue
    fi
    ai_line=$(diag_raw)
    if printf '%s' "$ai_line" | grep -q '纹:'; then
        note "  AI 城 #$ai_cid（国$ai_pol @$ai_x,$ai_z）机位=$(cat "$ROOT/camera-ai.txt" 2>/dev/null)"
        frame 05-ai-kingdom
        AI_FRAME=05-ai-kingdom
        reading "ai.city=$ai_cid ai.polity=$ai_pol ai.xyz=$ai_x,$ai_z"
        reading "diag.ai=$(grep -aF '05-ai-kingdom' "$DIAG_TSV" | head -1 | cut -f2- | head -c 900)"
        break
    fi
    note "  AI 城 #$ai_cid（国$ai_pol）这一帧没有「纹」城主格，换下一个"
done
if [ -z "$AI_FRAME" ]; then
    note "【未验证】AI 纹章格：现机制下 AI 王国无法结盟，本轮未验证（Item 224）——05 帧没拍到，其余读数照常"
fi

step "16 汇总"
for f in 01-dev-solo 02-alex-solo 03-dev-ally 04-alex-ally 05-ai-kingdom; do
    grep -qaF "$f" "$DIAG_TSV" || continue   # 没拍到的帧不占一行空读数
    line=$(grep -aF "$f" "$DIAG_TSV" | head -1 | cut -f2-)
    reading "$f.cells=$(ally_cells_of "$line")"
    reading "$f.blocks=$(ally_blocks_of "$line")"
    reading "$f.slots=$(ally_slots_of "$line")"
    reading "$f.anchors=$(ally_anchors_of "$line")"
    reading "$f.vassal_tier=$(vassal_tier_of "$line")"
    reading "$f.vassal_slots=$(vassal_slots_of "$line")"
    reading "$f.vassal_colors=$(vassal_colors_of "$line")"
done
note "服端 watchdog 单 tick 超时警告数=$(grep -acF 'A single server tick took' "$SRV_LOG" 2>/dev/null || true)"
cut -f1 "$DIAG_TSV" | tr '\n' ' '; echo
ls -l "$SHOTS" | tee -a "$READINGS"
if [ -f "${VB_OUT_DIR:-}/resample.tsv" ]; then cat "${VB_OUT_DIR}/resample.tsv"; fi
if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
    {
        echo "### Item 188 盟友头像块场景"
        echo '```'
        cat "$READINGS"
        echo '```'
    } >>"$GITHUB_STEP_SUMMARY"
fi
note "场景结束"
