#!/usr/bin/env bash
# Item 299 云端场景：上帝能力瞄准态（选中即瞄准 / 左键落点 / 右键取消 / 服务端复核落点）。
#
# 只造局、落机位、发指令、取日志，一条断言都不写——判据在 god-aim-gate.sh。
#
# 三个要点：
#   一、落点必须是**光标射线**算出来的：先用 /api/input/move 把光标移到一个世界点，等客户端自己
#      每帧重算出「瞄准 光标=… 落点=(x,z)」，再在该点左键落点，读数要与光标射线给的格子一致。
#   二、右键取消走真手势状态机（/worldbox view aim tap 1）：云端 Xvfb 没有真鼠标，合成按键
#      进不了 GLFW，所以用脚手架同一个 finishGesture → GodAim#tap 分支。
#   三、证据落盘到 VB_OUT_DIR（客户端日志切片 / 服务端日志切片 / 过程记录），判据只读这三份。
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
REPO=$(cd "$HERE/../../../.." && pwd)
# 客户端日志口径与 three-cities 一致（云端由工作流注入 VB_RUN_LOG）；
# 集成服务端在客户端进程里，服务端那几行也落在同一个文件，后面一律从它读。
VB_RUN_LOG="${VB_RUN_LOG:-$REPO/build/visual-client.log}"
# shellcheck source=../lib.sh
. "$HERE/../../lib.sh"
# 只当库用：拿 srv / cli / tp / shot / shot_valid / wait_in_sandbox
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item299-god-aim}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/cloud-item299}"
GATE_DIR="${VB_OUT_DIR:-$REPO/build/visual-item299}"
mkdir -p "$OUT" "$GATE_DIR"
B_LOG="$VB_RUN_LOG"
SRV_LOG="${VB_SERVER_LOG:-$REPO/run-server/logs/latest.log}"
EVI="$GATE_DIR/god-aim-evidence.txt"
CLI_EVI="$GATE_DIR/god-aim-client.log"
SRV_EVI="$GATE_DIR/god-aim-server.log"
: >"$EVI"
: >"$CLI_EVI"
: >"$SRV_EVI"

note() { echo "$*" | tee -a "$EVI" >/dev/null; }

# 客户端日志（云上是 UTF-8，本机是 GBK，统一转 UTF-8 再读）
client_log() {
    [ -f "$B_LOG" ] || { echo; return; }
    if iconv -f UTF-8 -t UTF-8 "$B_LOG" >/dev/null 2>&1; then cat "$B_LOG"
    else iconv -f GBK -t UTF-8 "$B_LOG" 2>/dev/null || cat "$B_LOG"; fi
}
client_log_lines() { client_log | wc -l; }
# 服务端侧读数：集成服务端在客户端进程里，行就在客户端日志；
# 万一脚手架另起服务端，再把 $VB_SERVER_LOG 那份并进来（读不到就是空，不猜）。
server_log() {
    client_log
}

dump_since() { # 从第 1 个参数那一行之后，把 [worldbox] 行追加进第 2 个参数的文件
    client_log | tail -n +$(( $1 + 1 )) | grep -aE '\[worldbox\]' >>"$2" || true
}

echo "== 上帝能力瞄准态场景（Item 299）：世界 $WORLD，种子 $SEED ==" | tee -a "$EVI"
echo "  客户端日志：$B_LOG" | tee -a "$EVI"
echo "  服务端日志：$SRV_LOG" | tee -a "$EVI"
echo "" | tee -a "$EVI"

echo "== 建世界（创造，种子 $SEED）==" | tee -a "$EVI"
VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
    "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}"
echo
sleep 3
srv '/execute as @a run worldbox enter'
sleep 8
wait_in_sandbox || true
check_in_sandbox

echo "== 三国开局并开跑（关掉手动选点，面板点击才轮到 GodPanel.tap）==" | tee -a "$EVI"
# 进沙盘是新世界的手动选点态（SetupClientState.selecting()=true）：/api/input/tap 会先被
# PlacementInput.handleClick 当成「挪放置预览」吃掉（日志里就是那行「放置预览 落点=…」），
# GodPanel.tap 根本轮不到，第 1/3/4 步的点击全部失效。setup three 把模式切到 THREE（选点关），
# setup go 解除暂停；客户端日志里 /worldbox view place info 打的「放置 选点=否」就是这步的开关读数。
SEL_MARK=$(client_log_lines)
srv "/worldbox setup three $SEED" >/dev/null
sleep 3
srv '/worldbox setup go' >/dev/null
sleep 5
SEL_OK=0
for _ in $(seq 1 30); do
    cli '/worldbox view place info' >/dev/null
    if client_log | tail -n +$(( SEL_MARK + 1 )) | grep -aq "放置 选点=否"; then SEL_OK=1; break; fi
    sleep 1
done
SEL_LINE=$(client_log | tail -n +$(( SEL_MARK + 1 )) | grep -a '放置 选点=' | tail -1 | sed 's/^.*\[worldbox\] //')
note "  选点开关：${SEL_LINE:-没读到}（选点=否 才轮到 GodPanel.tap）"

echo "== 落机位、冻结、HUD 全开 ==" | tee -a "$EVI"
tp 512 136 562 180 55
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'
srv '/worldbox sim speed 0'
sleep 6
shot_valid warmup.png

# 视角段必须显式强制成 OVERVIEW：tp 的 y=136 落在自动切的死区（relative=70，界于 80 与 120 之间），
# 既不是 OVERVIEW 也不是 NEAR；而右键取消走的是真手势状态机（debugTapButton 要求 gestureAllowed），
# 只认 OVERVIEW，不强制的话第 4 步必判红。判据用 /worldbox view info 自己打的「操控 视角段=OVERVIEW」，
# 别等「视角状态机：强制 overview」——那条是命令回话，不一定落客户端日志。
echo "== 强制俯瞰段（右键取消的接手套）==" | tee -a "$EVI"
cli '/worldbox view force overview' >/dev/null
# Item 409：旧场景默认假设面板摊开；显式钉住，断言不放宽。
cli '/worldbox view godpin on' >/dev/null
for _ in $(seq 1 30); do
    client_log | grep -aq '操控 视角段=OVERVIEW' && break
    cli '/worldbox view info' >/dev/null
    sleep 1
done
VIEW_LINE=$(client_log | grep -a '操控 视角段=OVERVIEW' | tail -1 | sed 's/^.*\[worldbox\] //')
note "  视角段：${VIEW_LINE:-（没读到 OVERVIEW，右取消步骤会判红）}"
sleep 2

echo "== 取一个能力格的命中框（RECT 探针，GUI 坐标）==" | tee -a "$EVI"
RECT_MARK=$(client_log_lines)
cli '/worldbox ui rects' >/dev/null
for _ in $(seq 1 20); do
    client_log | tail -n +$(( RECT_MARK + 1 )) | grep -aq 'RECT-END' && break
    sleep 1
done
RECT_SNAP="$OUT/item299-rect.txt"
client_log | tail -n +$(( RECT_MARK + 1 )) | grep -a 'RECT doc=' >"$RECT_SNAP" || true
# RECT 探针的行是 el=wb-god-cell:<id> x=… y=… w=… h=…；取一个非零面积的能力格，
# 面板在俯瞰段画分类 + 能力格，网格里的隐藏格（wb-hidden）压根不渲染，自然被零面积挡掉。
CELL_LINE=$(grep -aE 'el=wb-god-cell:' "$RECT_SNAP" 2>/dev/null | grep -avE 'w=0(\.[0-9]+)? |h=0(\.[0-9]+)? ' | head -1)
if [ -z "${CELL_LINE:-}" ]; then
    note "  【失败】RECT 探针里没有非零面积的 god-cell 命中框"
    echo "【红】拿不到能力格坐标，场景作废" | tee -a "$EVI"
    exit 1
fi
note "  命中框：$(printf '%s' "$CELL_LINE" | sed 's/^.*\[worldbox\] //')"
CX=$(printf '%s' "$CELL_LINE" | grep -oE ' x=[0-9.-]+' | head -1 | cut -d= -f2 | cut -d. -f1)
CY=$(printf '%s' "$CELL_LINE" | grep -oE ' y=[0-9.-]+' | head -1 | cut -d= -f2 | cut -d. -f1)
SW=$(printf '%s' "$CELL_LINE" | grep -oE ' w=[0-9.-]+' | head -1 | cut -d= -f2 | cut -d. -f1)
SH=$(printf '%s' "$CELL_LINE" | grep -oE ' h=[0-9.-]+' | head -1 | cut -d= -f2 | cut -d. -f1)
GX=$(( CX + SW / 2 ))
GY=$(( CY + SH / 2 ))
note "  能力格中心 GUI 坐标：($GX, $GY)"

echo "== 1) 真鼠标点能力格 → 只进瞄准态，不执行 ==" | tee -a "$EVI"
SRV_INIT=$(server_log | grep -ac '→ ok=' || true)
note "  选中前回执条数：$SRV_INIT"
M1=$(client_log_lines)
vb_post /api/input/tap "{\"x\":$GX,\"y\":$GY}" >/dev/null
for _ in $(seq 1 40); do
    client_log | tail -n +$(( M1 + 1 )) | grep -aq '瞄准 进入' && break
    sleep 0.1
done
AIM_LINE=$(client_log | tail -n +$(( M1 + 1 )) | grep -a '瞄准 进入' | tail -1)
note "  瞄准进入：$(printf '%s' "${AIM_LINE:-没读到}" | sed 's/^.*\[worldbox\] //')"
dump_since "$M1" "$CLI_EVI"
sleep 1
RECEIPT_BEFORE=$(server_log | grep -ac '→ ok=' || true)
note "  选中后回执条数：$RECEIPT_BEFORE（应与选中前相同：点选只进瞄准，不执行）"

echo "== 2) 光标移到世界点 → 每帧重算落点（光标射线）==" | tee -a "$EVI"
ST=$(vb_get /api/screen/state 2>/dev/null || true)
SCALE=$(printf '%s' "$ST" | grep -oE '"scale":[0-9.]+' | head -1 | cut -d: -f2)
GUIW=$(printf '%s' "$ST" | grep -oE '"width":[0-9]+' | head -1 | cut -d: -f2)
GUIH=$(printf '%s' "$ST" | grep -oE '"height":[0-9]+' | head -1 | cut -d: -f2)
SCALE=${SCALE:-2}
GUIW=${GUIW:-427}
GUIH=${GUIH:-240}
# 世界点必须落在「任何常驻 HUD 都没盖住」的空白带上，否则这一击会被那层 HUD 先吃掉：
# 压在状态条（status.html #status y0~22）或控制带（#ctl y24~44，含 +1 年芯片）上会被当成点芯片，
# 压在上帝面板（god.html #god y149~238）上会被当成点能力格，压在事件日志（x6~158 y117~180）上会被当成点日志行。
# 这里直接读客户端日志里的 HUD 元素矩形（RECT- 转储，el= 行），在候选格里挑第一个离所有矩形都有余量的点。
# tap 吃 GUI 坐标，move 吃设备像素，两套口径已在 context-source.sh 里踩实（device = gui * scale）。
pick_clear_world_point() { # <gui 宽> <gui 高> -> "x y"
    client_log | awk -v gw="$1" -v gh="$2" '
        /RECT-BEGIN/ { n = 0 }
        $1 == "RECT" && / el=/ {
            split($4, a, "="); split($5, b, "="); split($6, c, "="); split($7, d, "=");
            x = a[2] + 0; y = b[2] + 0; bw = c[2] + 0; bh = d[2] + 0;
            if (bw <= 0 || bh <= 0) next;
            n++; bx[n] = x; by[n] = y; bw_[n] = bw; bh_[n] = bh;
        }
        END {
            split("52 62 72 82 92 102 112", ys, " ");
            split("3 2 4 1 5", xs, " ");
            margin = 6;
            for (iy = 1; iy <= 7; iy++) {
                for (ix = 1; ix <= 5; ix++) {
                    px = gw * xs[ix] / 6 + 0;
                    py = ys[iy] + 0;
                    ok = 1;
                    for (i = 1; i <= n; i++) {
                        if (px >= bx[i] - margin && px <= bx[i] + bw_[i] + margin &&
                            py >= by[i] - margin && py <= by[i] + bh_[i] + margin) { ok = 0; break; }
                    }
                    if (ok) { printf "%d %d\n", px, py; exit; }
                }
            }
        }
    '
}
PICK=$(pick_clear_world_point "$GUIW" "$GUIH")
TX=${PICK%% *}
TY=${PICK##* }
if [ -z "${TX:-}" ] || [ -z "${TY:-}" ]; then
    TX=$(( GUIW / 2 ))
    TY=$(( GUIH / 2 ))
    note "  【警告】没从 HUD 矩形里找到空白带，退回屏幕正中 ($TX,$TY)"
fi
MVX=$(awk -v t="$TX" -v s="$SCALE" 'BEGIN { printf "%d", t * s }')
MVY=$(awk -v t="$TY" -v s="$SCALE" 'BEGIN { printf "%d", t * s }')
note "  世界点 GUI=($TX,$TY) 设备=($MVX,$MVY)（视口 ${GUIW}x${GUIH} scale=$SCALE，已按 HUD 矩形避让）"
M2=$(client_log_lines)
vb_post /api/input/move "{\"x\":$MVX,\"y\":$MVY}" >/dev/null
for _ in $(seq 1 40); do
    client_log | tail -n +$(( M2 + 1 )) | grep -aq '瞄准 光标=' && break
    sleep 0.1
done
CURSOR_LINE=$(client_log | tail -n +$(( M2 + 1 )) | grep -a '瞄准 光标=' | tail -1)
note "  光标读数：$(printf '%s' "${CURSOR_LINE:-没读到}" | sed 's/^.*\[worldbox\] //')"
dump_since "$M2" "$CLI_EVI"

echo "== 3) 同一点左键 → 真执行，落点=光标落点 ==" | tee -a "$EVI"
M3=$(client_log_lines)
SRV_MARK=$(client_log_lines)
TAP_RESP=$(vb_post /api/input/tap "{\"x\":$TX,\"y\":$TY}" 2>/dev/null || true)
note "  世界点点击回包：${TAP_RESP:-空（接口无输出）}"
for _ in $(seq 1 60); do
    client_log | tail -n +$(( M3 + 1 )) | grep -aq '已发' && break
    sleep 0.1
done
FIRE_LINE=$(client_log | tail -n +$(( M3 + 1 )) | grep -a '已发' | tail -1)
GOD_TAP=$(client_log | tail -n +$(( M3 + 1 )) | grep -a '\[god-tap\]' | tail -1)
note "  发出去：$(printf '%s' "${FIRE_LINE:-没读到}" | sed 's/^.*\[worldbox\] //')"
if [ -z "${FIRE_LINE:-}" ]; then
    note "  【判据 FAIL 前因】瞄准态没接到这一击；同段 god-tap=$(printf '%s' "${GOD_TAP:-没出现}" | sed 's/^.*\[worldbox\] //')"
    note "  （god-tap 出现说明点击被上帝面板吃掉；不出现且回包为 hook，则查这个点上方叠了哪个 HUD 文档）"
fi
dump_since "$M3" "$CLI_EVI"
sleep 2
dump_since "$SRV_MARK" "$SRV_EVI"
note "  服务端复核：$(server_log | grep -a 'god panel .* 来源=' | tail -1 | sed 's/^.*\[worldbox\] //')"
RECEIPT_AFTER=$(server_log | grep -ac '→ ok=' || true)
note "  回执条数：执行前 $RECEIPT_BEFORE → 执行后 $RECEIPT_AFTER"

echo "== 4) 再选一次能力 → 右键取消，不许落地 ==" | tee -a "$EVI"
M4=$(client_log_lines)
SRV_MARK2=$(client_log_lines)
vb_post /api/input/tap "{\"x\":$GX,\"y\":$GY}" >/dev/null
for _ in $(seq 1 40); do
    client_log | tail -n +$(( M4 + 1 )) | grep -aq '瞄准 进入' && break
    sleep 0.1
done
dump_since "$M4" "$CLI_EVI"
M5=$(client_log_lines)
cli 'worldbox view aim tap 1' >/dev/null
for _ in $(seq 1 40); do
    client_log | tail -n +$(( M5 + 1 )) | grep -aq '瞄准 取消' && break
    sleep 0.1
done
CANCEL_LINE=$(client_log | tail -n +$(( M5 + 1 )) | grep -a '瞄准 取消' | tail -1)
note "  取消：$(printf '%s' "${CANCEL_LINE:-没读到}" | sed 's/^.*\[worldbox\] //')"
dump_since "$M5" "$CLI_EVI"
M6=$(client_log_lines)
sleep 3
dump_since "$SRV_MARK2" "$SRV_EVI"
RECEIPT_CANCEL=$(server_log | grep -ac '→ ok=' || true)
note "  取消后回执条数：$RECEIPT_CANCEL（应与上一步相同）"

echo "== 5) 收尾读数（给人看，判据不读）==" | tee -a "$EVI"
cli 'worldbox view aim status' >/dev/null
sleep 1
dump_since "$M6" "$CLI_EVI"
shot_valid after.png

echo "== 证据 ==" | tee -a "$EVI"
ls -l "$EVI" "$CLI_EVI" "$SRV_EVI" | tee -a "$EVI"
