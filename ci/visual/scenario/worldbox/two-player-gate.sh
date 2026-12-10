#!/usr/bin/env bash
# Item 122 判据脚本（G465 ~ G473）。只读 $VB_OUT_DIR 里场景留下的读数与日志、$VB_SHOT_DIR 里的图，
# 再加仓库当前 checkout 的 git 差异。任何一条不满足就以非 0 退出（并由 workflow 标红）。
set -uo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../.." && pwd)"
ROOT="${VB_OUT_DIR:-$REPO/build/two-player}"
SHOTS="${VB_SHOT_DIR:-$ROOT/shots}"
LIB="${VB_LIB_DIR:-$HERE/../../}"
RESULT="$ROOT/two-player-readings.txt"
A_LOG="${VB_RUN_LOG:-$ROOT/client-a.log}"
B_LOG="$ROOT/client-b.log"
SRV_LOG="$ROOT/server.log"
GATE="$ROOT/two-player-gate.txt"
VERDICT=0
: >"$GATE"

say() { echo "$*" | tee -a "$GATE"; }
ok() { say "PASS $*"; }
bad() { say "FAIL $*"; VERDICT=1; }
warn() { say "WARN $*"; }
assert_has() { # 名字 文件(或字符串) 子串
    if grep -aqF -- "$3" "$2" 2>/dev/null; then ok "$1（命中「$3」）"; else bad "$1（$2 里没有「$3」）"; fi
}
reading() { sed -n "s/^READING $1=//p" "$RESULT" 2>/dev/null | tail -1; }
log_of() { if iconv -f UTF-8 -t UTF-8 "$1" >/dev/null 2>&1; then cat "$1"; else iconv -f GBK -t UTF-8 "$1" 2>/dev/null || cat "$1"; fi; }

say "== Item 122 云端两个真客户端开一局 · 判据 =="
say "读数 $RESULT / 图 $SHOTS / 服务端日志 $SRV_LOG"

for f in "$RESULT" "$SRV_LOG" "$A_LOG" "$B_LOG"; do
    [ -s "$f" ] && say "输入 $f（$(wc -c <"$f") 字节）" || { bad "G465 缺输入 $f（云端 run 没跑完）"; }
done

# ── G465 云端 run 成功 ──────────────────────────────────────────────────────
say
say "-- G465 云端 run 成功 --"
if [ "$(reading probe)" = "0" ] && [ -s "$RESULT" ]; then
    ok "G465 场景跑完（probe=0，读数文件非空，$(grep -c '^READING' "$RESULT") 条读数）"
else
    bad "G465 场景没跑完（probe=$(reading probe)）"
fi

if [ "$(reading probe)" = "1" ]; then
    # 探针跑：只验「三个 gradle 调用能不能并发、两端能不能各自进服、用户名与端口是否分开」，
    # 界面开局与选点不属探针范围（那些在正式跑里判）。探针通过了照样算 G465 通过、job 绿。
    say
    say "-- 探针模式（只验并发与进服，不跑界面开局判据）--"
    A_USER="$(reading a.setting_user.raw)"
    B_USER="$(reading b.setting_user.raw)"
    say "A 端 $A_USER"
    say "B 端 $B_USER"
    case "$A_USER" in *"Setting user: Dev"*) ok "探针 A 端用户名 Dev";; *) bad "探针 A 端用户名不是 Dev（$A_USER）";; esac
    case "$B_USER" in *"Setting user: Alex"*) ok "探针 B 端用户名 Alex";; *) bad "探针 B 端用户名不是 Alex（$B_USER）";; esac
    if [ -n "$A_USER" ] && [ -n "$B_USER" ] && [ "${A_USER##*: }" != "${B_USER##*: }" ]; then
        ok "探针 两台用户名不同（${A_USER##*: } vs ${B_USER##*: }）"
    else
        bad "探针 两台用户名没区分开"
    fi
    assert_has "探针 服务端日志有 Dev 加入" "$SRV_LOG" "Dev joined the game"
    assert_has "探针 服务端日志有 Alex 加入" "$SRV_LOG" "Alex joined the game"
    case "$(reading a.health.raw)" in *'"port":25599'*) ok "探针 A 端端口 25599";; *) bad "探针 A 端端口不是 25599";; esac
    case "$(reading b.health.raw)" in *'"port":25600'*) ok "探针 B 端端口 25600";; *) bad "探针 B 端端口不是 25600";; esac
    case "$(reading server.health.raw)" in *'"port":25601'*) ok "探针 服务端端口 25601";; *) bad "探针 服务端端口不是 25601";; esac
    say
    if [ "$VERDICT" = "0" ]; then say "结论：探针全过（正式判据留待正式跑）"; else say "结论：探针有 FAIL，见上"; fi
    exit "$VERDICT"
fi

# ── G466 两客户端同局在线、用户名不同 ───────────────────────────────────────
say
say "-- G466 两个真客户端同局在线（用户名不同 / 端口不同 / 目录不同） --"
A_USER="$(reading a.setting_user.raw)"
B_USER="$(reading b.setting_user.raw)"
say "A 端 $A_USER"
say "B 端 $B_USER"
case "$A_USER" in *"Setting user: Dev"*) ok "G466 A 端用户名 Dev";; *) bad "G466 A 端用户名不是 Dev（$A_USER）";; esac
case "$B_USER" in *"Setting user: Alex"*) ok "G466 B 端用户名 Alex";; *) bad "G466 B 端用户名不是 Alex（$B_USER）";; esac
if [ -n "$A_USER" ] && [ -n "$B_USER" ] && [ "${A_USER##*: }" != "${B_USER##*: }" ]; then
    ok "G466 两台用户名不同（${A_USER##*: } vs ${B_USER##*: }）"
else
    bad "G466 两台用户名没区分开"
fi
assert_has "G466 服务端日志有 Dev 加入" "$SRV_LOG" "Dev joined the game"
assert_has "G466 服务端日志有 Alex 加入" "$SRV_LOG" "Alex joined the game"
case "$(reading a.health.raw)" in *'"port":25599'*) ok "G466 A 端 aiscaffold 端口 25599";; *) bad "G466 A 端端口不是 25599（$(reading a.health.raw)）";; esac
case "$(reading b.health.raw)" in *'"port":25600'*) ok "G466 B 端 aiscaffold 端口 25600";; *) bad "G466 B 端端口不是 25600（$(reading b.health.raw)）";; esac
case "$(reading server.health.raw)" in *'"port":25601'*) ok "G466 服务端 aiscaffold 端口 25601";; *) bad "G466 服务端端口不是 25601（$(reading server.health.raw)）";; esac

# ── G467 A 端点开始 → IDLE 变 PLACING ───────────────────────────────────────
say
say "-- G467 A 端点开始 → IDLE 变 PLACING --"
case "$(reading phase.idle)" in IDLE*) ok "G467 开局前 IDLE（$(reading phase.idle)）";; *) bad "G467 开局前不是 IDLE（$(reading phase.idle)）";; esac
case "$(reading phase.placing)" in PLACING*) ok "G467 点开始后 PLACING（$(reading phase.placing)）";; *) bad "G467 点开始后不是 PLACING（$(reading phase.placing)）";; esac
assert_has "G467 服务端日志有阶段切换行" "$SRV_LOG" "对局阶段 -> PLACING"
say "  服务端 UI 回执：$(reading b.start_denied)"

# ── G468 双双选点 → RUNNING，status 两个王国都在 ────────────────────────────
say
say "-- G468 A/B 各自选点 → RUNNING，status 两个王国都在 --"
case "$(reading phase.running)" in RUNNING*) ok "G468 阶段 RUNNING（$(reading phase.running)）";; *) bad "G468 阶段不是 RUNNING（$(reading phase.running)）";; esac
assert_has "G468 服务端日志有 RUNNING 切换行" "$SRV_LOG" "对局阶段 -> RUNNING"
case "$(reading placed.after_a)" in 1/*) ok "G468 A 点完确定后已选 $(reading placed.after_a)";; *) bad "G468 A 没落下（$(reading placed.after_a)）";; esac
RUN_STATUS="$(reading status.running)"
say "  RUNNING status：$RUN_STATUS"
case "$RUN_STATUS" in *"玩家：Dev"*) ok "G468 王国列表里有 A 的城（玩家：Dev）";; *) bad "G468 王国列表里没有 Dev 的城";; esac
case "$RUN_STATUS" in *"玩家：Alex"*) ok "G468 王国列表里有 B 的城（玩家：Alex）";; *) bad "G468 王国列表里没有 Alex 的城";; esac
DONE_NOW="${RUN_STATUS#*已选 }"; DONE_NOW="${DONE_NOW%%（*}"
say "  选点进度：$DONE_NOW"
[ "${DONE_NOW%%/*}" = "${DONE_NOW##*/}" ] && ok "G468 全员选完（$DONE_NOW）" || bad "G468 没选完（$DONE_NOW）"

# ── G469 五张图齐、nonblack ≥ 0.95 ──────────────────────────────────────────
say
say "-- G469 五张图齐且画面非全黑（nonblack ≥ 0.95） --"
need() { # 名字
    local nb
    nb=$(reading "shot.$1" | sed -n 's/.*nonblack=\([0-9.]*\).*/\1/p')
    if [ ! -s "$SHOTS/$1.png" ]; then
        bad "G469 缺图 $1.png（$SHOTS）"; return
    fi
    if [ -z "$nb" ]; then bad "G469 $1.png 没读到 nonblack 读数"; return; fi
    if awk -v v="$nb" 'BEGIN{exit !(v>=0.95)}'; then ok "G469 $1.png nonblack=$nb"; else bad "G469 $1.png nonblack=$nb < 0.95"; fi
}
for s in a-setup a-select b-select a-running b-running; do need "$s"; done
say "  图目录清单："
ls -l "$SHOTS" 2>/dev/null | sed 's/^/    /' | tee -a "$GATE"

# ── G470 A/B 两张局内图互不相同 ─────────────────────────────────────────────
say
say "-- G470 A、B 两张局内图互不相同 --"
if [ -s "$SHOTS/a-running.png" ] && [ -s "$SHOTS/b-running.png" ]; then
    diff_out=$(VB_LIB_DIR="$LIB" python3 - "$SHOTS/a-running.png" "$SHOTS/b-running.png" <<'PY'
import sys, os
sys.path.insert(0, os.environ.get("VB_LIB_DIR", ""))
from png_stats import _decode_png
a = _decode_png(sys.argv[1]); b = _decode_png(sys.argv[2])
w = min(a[0], b[0]); h = min(a[1], b[1])
pa, pb = a[2], b[2]
n = 0; d = 0
for y in range(h):
    ra = y * a[0]; rb = y * b[0]
    for x in range(w):
        i = ra + x; j = rb + x
        ca = pa[i]; cb = pb[j]
        if ca is None or cb is None:
            n += 1; d += 1; continue
        n += 1
        if abs(ca[0]-cb[0]) > 8 or abs(ca[1]-cb[1]) > 8 or abs(ca[2]-cb[2]) > 8:
            d += 1
print("sizeA=%dx%d sizeB=%dx%d compared=%d differing=%d ratio=%.4f" % (a[0], a[1], b[0], b[1], n, d, (d / n) if n else 0))
PY
)
    say "  差分：$diff_out"
    ratio=$(echo "$diff_out" | sed -n 's/.*ratio=\([0-9.]*\).*/\1/p')
    if awk -v v="$ratio" 'BEGIN{exit !(v>=0.02)}'; then
        ok "G470 两张局内图有 $ratio 的像素不同（阈值 0.02）"
    else
        bad "G470 两张局内图像素差只有 $ratio，可能拍到同一画面"
    fi
    echo "READING g470.diff=$diff_out" >>"$RESULT"
else
    bad "G470 缺局内图，无法比对"
fi

# ── G471 全程玩家零命令 ─────────────────────────────────────────────────────
say
say "-- G471 全程两个玩家一次命令都没发 --"
# 原版把玩家执行的每条指令都写成「<名字> issued server command: /xxx」（ServerGamePacketListenerImpl
# .performChatCommand 里的 LOGGER.info），控制台执行不带这行。所以这行出现零次 = 玩家零命令。
PLAYER_CMDS=$(log_of "$SRV_LOG" | grep -acF 'issued server command')
say "  服务端日志里 'issued server command' 出现 $PLAYER_CMDS 次"
[ "$PLAYER_CMDS" = "0" ] && ok "G471 玩家零命令（控制台指令不进这一行）" || bad "G471 有 $PLAYER_CMDS 条玩家指令"
# 客户端指令通道也必须没被动过：场景只往 25601（服务端控制台）发指令，A/B 的 /api/clientcommand 零调用
say "  场景脚本里 clientcommand 调用次数：$(grep -c 'clientcommand' "$HERE/two-player.sh" || true)"
say "  场景脚本里 srv() 调用次数：$(grep -c 'srv ' "$HERE/two-player.sh" || true)"

# ── G472 visual.yml 的 timeout_minutes 只剩一个 ─────────────────────────────
say
say "-- G472 visual.yml 重复 timeout_minutes 已修 --"
WF="$REPO/.github/workflows/visual.yml"
CNT=$(grep -c 'timeout_minutes' "$WF" 2>/dev/null || echo 0)
DEF=$(grep -n "default: '9*[0-9]'" "$WF" 2>/dev/null | head -1)
say "  visual.yml 里 timeout_minutes 出现 $CNT 次（输入定义 + with 传参各一次算正常）"
WITH_CNT=$(awk '/with:/{f=1} f&&/timeout_minutes:/{c++} END{print c+0}' "$WF")
say "  with: 块里 timeout_minutes: $WITH_CNT 次"
[ "$WITH_CNT" = "1" ] && ok "G472 with: 块里只剩一个 timeout_minutes（重复键已在 master 修掉）" || bad "G472 with: 块里还有 $WITH_CNT 个 timeout_minutes"
case "$DEF" in *"'90'"*) ok "G472 输入默认 90（$DEF）";; *) warn "G472 输入默认值不是 90（$DEF），该行归 Item 181 路线维护，本分支不改";; esac

# ── G473 diff 不碰规则语义 / sim / 协议 ─────────────────────────────────────
say
say "-- G473 改动范围：不碰 game/ 规则语义、sim/、net/ 协议 --"
cd "$REPO" || true
BASE=""
for ref in origin/master master; do
    git rev-parse --verify -q "$ref" >/dev/null 2>&1 && { BASE="$ref"; break; }
done
if [ -n "$BASE" ]; then
    CHANGED=$(git diff --name-only "$BASE"...HEAD 2>/dev/null)
    say "  与 $BASE 的差异文件："
    echo "$CHANGED" | sed 's/^/    /' | tee -a "$GATE"
    if echo "$CHANGED" | grep -q '^src/main/java/com/yumo233/worldbox/game/'; then
        bad "G473 动了 game/ 包"
    else
        ok "G473 没动 game/ 包（规则语义未变）"
    fi
    if echo "$CHANGED" | grep -q '^src/main/java/com/yumo233/worldbox/sim/'; then
        bad "G473 动了 sim/ 包"
    else
        ok "G473 没动 sim/ 包"
    fi
    NET_REMOVED=$(git diff "$BASE"...HEAD -- src/main/java/com/yumo233/worldbox/net/ | grep -c '^-[^-]')
    NET_ADDED_BAD=$(git diff "$BASE"...HEAD -- src/main/java/com/yumo233/worldbox/net/ | grep '^+[^+]' \
        | grep -vcE '^\+\s*(LOGGER\.|import com\.mojang\.logging\.LogUtils;|import org\.slf4j\.Logger;|private static final Logger LOGGER)')
    say "  net/ 删除行 $NET_REMOVED 条，非日志新增行 $NET_ADDED_BAD 条"
    [ "$NET_REMOVED" = "0" ] && [ "$NET_ADDED_BAD" = "0" ] \
        && ok "G473 net/ 只多了日志行，协议未变" || bad "G473 net/ 有非日志改动"
else
    warn "G473 仓库里没有 master 引用，跳过差异检查"
fi

say
if [ "$VERDICT" = "0" ]; then
    say "结论：全部通过"
else
    say "结论：有 FAIL，见上"
fi
{ echo; echo '```'; cat "$GATE"; echo '```'; } >>"${GITHUB_STEP_SUMMARY:-/dev/null}" 2>/dev/null || true
exit "$VERDICT"