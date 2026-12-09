#!/usr/bin/env bash
# Item 175 取证场景：事件日志换行的云端证据（**2026-12-09 起锚点换到城市信息下面**）。
#
#   g1：854×480 + guiScale 自动(=2) → GUI 视口 427×240 → 预算 rail-narrow 140×44，顶边 74
#   g2：1536×864 + guiScale 3        → GUI 视口 512×288 → 预算 rail-compact 176×73，顶边 103
# （顶边 = 面板顶 26 + 本档位高 + 4；日志宽高重新走 OverlayBudget 的 RAIL 形态，
#   所以两组尺寸**不再相同** —— 旧的「固定 176×106、两组一致」口径已被主人拍板覆盖。）
# 两组各拍一张事件日志 PNG（$VB_SHOT_DIR/eventlog-g<组>.png），判据在
# tools/overlay_audit/eventlog_gate.py：
#   ① #eventlog 贴左 left:6，宽高 = 本档位，顶边 = 26 + 档位高 + 4（两组各按自己的档位查）；
#   ② 有行的包围盒高 > 12（长句换行，没被裁掉）；
#   ③ 日志框里出现金色像素（§6/§r 段渲染成金色，和正文区分开）。
# g1 组额外做 item175 的**层级取证**（layer_shots）：原机位拍一对「面板外的牌仍可见」，
# 再把一块牌整块挪进日志面板矩形拍「面板开/关 × 名牌开/关」五张，
# 判据在 tools/overlay_audit/item175_gate.py。
#
# 语言怎么定：MC 的 lang 只在起客户端时读 options.txt，所以场景**自己重启客户端**
# 来切语言——workflow 把 `lang` 输入当场景参数传进来（bash scenario.sh zh_cn）。
# 云端调用方仓库的 env 不穿透 reusable workflow 的 job env，这是唯一稳的路子。
#
# 每组都要重建世界（事件日志是每局独立的），重建走 bootstrap_world（同 wbov-overlay.sh）。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
ROOT=$(cd "$HERE/../../../.." && pwd)
# shellcheck source=../../lib.sh
. "$HERE/../../lib.sh"
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh"

LANG_CODE="${1:-en_us}"
case "$LANG_CODE" in
    en_us | zh_cn) ;;
    *)
        echo "【不支持的语言】$LANG_CODE（只认 en_us / zh_cn）" >&2
        exit 2
        ;;
esac
echo "== 事件日志取证场景：语言 $LANG_CODE =="

SEED="${VB_WORLD_SEED:-20261206}"
LOG="${VB_RUN_LOG:-build/visual-client.log}"
RECT_DIR="${VB_OUT_DIR:-build}/eventlog"
SHOT_DIR="${VB_SHOT_DIR:-$RECT_DIR/shots}"
RUN_DIR="${VB_RUN_DIR:-run}"
LIB="${VB_LIB_DIR:-}"
mkdir -p "$RECT_DIR" "$SHOT_DIR"
OUT="$SHOT_DIR"

echo "  客户端日志：$LOG"
echo "  产物目录：$RECT_DIR"
echo "  截图目录：$SHOT_DIR"

log_size() { stat -c%s "$LOG" 2>/dev/null || echo 0; }

# 记录取证起点：必须在状态切换**之前**调，好把切换本身触发的预算接线行一起切进切片。
OFF=$(log_size)
state_begin() { OFF=$(log_size); }
slice() { tail -c +"$((OFF + 1))" "$LOG" 2>/dev/null; }

# 探针：/worldbox ui rects 只在客户端指令表里注册 → 先走 cli（/api/clientcommand）；
# 万一客户端 dispatcher 没吃到，再走服务端通道兜底（以日志里有没有 RECT-END 为准）。
probe_rects() {
    local key="$1" out="$RECT_DIR/$key.txt" i found=0
    cli '/worldbox ui rects'
    for i in 1 2 3 4 5 6; do
        sleep 2
        slice >"$out"
        if grep -aq 'RECT-END' "$out"; then found=1; break; fi
    done
    if [ "$found" = "0" ]; then
        echo "  【兜底】客户端通道没等到 RECT-END，改走服务端通道" >&2
        srv '/worldbox ui rects'
        for i in 1 2 3 4 5 6; do
            sleep 2
            slice >"$out"
            if grep -aq 'RECT-END' "$out"; then found=1; break; fi
        done
    fi
    echo "  落盘 $out（$(stat -c%s "$out" 2>/dev/null || echo '?') B，RECT 行 $(grep -ac 'RECT doc=' "$out" || true)，RECT-END=$found）"
    if [ "$found" = "0" ]; then
        echo "  【警告】$key 没拿到完整 RECT 块，判据会红" >&2
        tail -n 20 "$LOG" >&2 || true
    fi
}

# 每组一组 RECT：hud 全开、无选中（面板不占位，日志左锚点干净）。
# 注意**不要**在这里 hud off/on 重建文档：EventLogPanel.detach() 会 clearLocal() 清空日志，
# 重建后要等下一批事件才有内容（重建那条口径由 wbov-overlay.sh 的 force_rebuild 验，本场景
# 只需要「文档已经按预算落好位」，所以不重建、也不查预算接线行）。
# 换成再推一小步模拟，保证取证时日志里有几行刚发生的事件。
state_probe() {
    local key="$1"
    srv '/worldbox sim attack 1 3'
    srv '/worldbox sim tick 10'
    sleep 6
    state_begin
    probe_rects "$key"
}

# 拍照走 three-cities.sh 的 shot_valid（非黑比例 < 0.99 重拍）。
shot_state() { shot_valid "eventlog-$1.png"; }

# 交给 Windows 版 python 的路径要是 Windows 形式（本机 Git Bash 的 /c/... 它打不开），
# 云端没有 cygpath，原样透传。只转绝对路径：相对路径两边都认。
wpath() {
    case "$1" in
        /*) if command -v cygpath >/dev/null 2>&1; then cygpath -w "$1"; else printf '%s' "$1"; fi ;;
        *) printf '%s' "$1" ;;
    esac
}

# Item 175 层级取证（只在 g1 组做）。
# 目的：证明「名牌画在所有 AUI 面板之下」——把一块牌**整块**挪进事件日志面板矩形，
# 让面板正好压着它，再拍：
#   item175-wide.png     原机位 + 面板开 + 名牌开  ┐ 面板矩形**外**照样有牌 → 没一刀切藏掉
#   item175-wide-off.png 原机位 + 面板开 + 名牌关  ┘
#   item175-on.png          牌压面板 + 名牌开  ┐ 面板压在牌上：牌面区域应被压暗、差 ≤ 透光上限
#   item175-on-dup.png      同状态连拍           ┘ 只用来量同状态噪声上限
#   item175-on-off.png      牌压面板 + 名牌关
#   item175-nopanel-off.png 面板关 + 名牌开    ┐ 面板关上：牌面矩形内出现整块牌（强差 ≥200）
#   item175-nopanel.png     名牌关             ┘ 同一个矩形里没有牌 → 上面那条差的对照底图
# 机位：相机 XYZ 钉在 PERSP（three-cities 的实测机位），只在必要时转 yaw/pitch 把牌挪进面板；
# 相机不动 → 后五张同机位；世界时间天气在 bootstrap 里已冻结。
# **面板关那两张必须挨着拍**（只差 labels 开关）：两帧之间隔得越久，身后的 villagers 走动越
# 容易在牌面矩形里冒出假差，判据就把噪声当成牌了（item 175 第一轮就是这么假绿的）。
# 注意 hud off 会 detach 事件日志文档并清空内容，所以本函数放在 g1 主截图之后，
# 收尾恢复 hud on（g2 会自己重建世界，不受影响）。

# 把当前状态的名牌诊断原文落盘（判据拿它取牌面矩形）。
# **必须在 labels on 时调**：名牌关着时 draw() 提前返回，日志只有「名牌开关关着」，没有牌面矩形。
diag_dump() {
    local out="$1" last
    last=$(diag_tail)
    if [ -z "$last" ]; then
        echo "  【警告】日志里没有名牌诊断，落不了 $out" >&2
        return 1
    fi
    printf '%s\n' "$last" >"$out"
    echo "  诊断落盘 $out：$(printf '%s' "$last" | sed -E 's/^.*名牌诊断: //' | cut -c1-160)"
}

layer_shots() {
    local tag="$1" aim="$RECT_DIR/item175-$1.json" aim_py i
    aim_py="$ROOT/tools/overlay_audit/item175_aim.py"
    if [ ! -f "$aim_py" ]; then
        echo "  【警告】找不到 $aim_py，层级取证跳过（判据会红）" >&2
        return 1
    fi
    echo "== item175 层级取证（$tag）：面板压名牌 =="
    srv '/worldbox ui labels on'
    srv '/worldbox ui hud on'
    tp "${PERSP[@]}"
    sleep 10
    wait_plates_stable 180 || true
    dump_diag '  全景机位'
    shot_valid item175-wide.png
    srv '/worldbox ui labels off'
    sleep 3
    shot_valid item175-wide-off.png
    srv '/worldbox ui labels on'
    sleep 2
    for i in 1 2 3; do
        if "$PY" "$(wpath "$aim_py")" --host "$VB_BASE" \
            --log "$(wpath "$LOG")" --rects "$(wpath "$RECT_DIR/$tag.txt")" \
            --out "$(wpath "$aim")" --diag-out "$(wpath "$RECT_DIR/item175-$tag-diag.txt")" \
            --cam "${PERSP[0]}" "${PERSP[1]}" "${PERSP[2]}" \
            --yaw "${PERSP[3]}" --pitch "${PERSP[4]}"; then
            break
        fi
        echo "  【重试 $i】调机位没成，等牌子稳定后再来一次" >&2
        sleep 10
        wait_plates_stable 120 || true
    done
    sleep 5
    wait_plates_stable 120 || true
    dump_diag '  取证机位'
    diag_dump "$RECT_DIR/item175-$tag-on-diag.txt"
    shot_valid item175-on.png
    sleep 3
    shot_valid item175-on-dup.png
    srv '/worldbox ui labels off'
    sleep 3
    shot_valid item175-on-off.png
    srv '/worldbox ui labels on'
    sleep 4
    srv '/worldbox ui hud off'
    sleep 6
    wait_plates_stable 60 || true
    dump_diag '  面板关·牌开（C/D 的牌面矩形取这条）'
    diag_dump "$RECT_DIR/item175-$tag-nopanel-diag.txt"
    shot_valid item175-nopanel-off.png # 面板关 + 名牌开 → 牌面矩形里必须看见整块牌
    srv '/worldbox ui labels off'
    sleep 2
    shot_valid item175-nopanel.png # 名牌关 → 同一个矩形里没有牌
    srv '/worldbox ui labels on'
    srv '/worldbox ui hud on'
    sleep 3
    echo "  调机位结论：$aim"
    echo "  面板关状态诊断：$RECT_DIR/item175-$tag-nopanel-diag.txt"
}

# 改 NeoForge 早期显示窗尺寸（fml.toml 顶层键）。options 改了不重启也可能不生效，
# 所以 g2 两个口子都改（wbov-overlay.sh 踩过：只写 options 组 2 仍是 854×480）。
set_fml_window() {
    local w="$1" h="$2" cfg="$RUN_DIR/config/fml.toml"
    mkdir -p "$RUN_DIR/config"
    if [ -f "$cfg" ]; then
        sed -i -E "s/^earlyWindowWidth[[:space:]]*=.*/earlyWindowWidth = $w/" "$cfg"
        sed -i -E "s/^earlyWindowHeight[[:space:]]*=.*/earlyWindowHeight = $h/" "$cfg"
        grep -q '^earlyWindowWidth' "$cfg" || printf 'earlyWindowWidth = %s\n' "$w" >>"$cfg"
        grep -q '^earlyWindowHeight' "$cfg" || printf 'earlyWindowHeight = %s\n' "$h" >>"$cfg"
    else
        printf 'earlyWindowWidth = %s\nearlyWindowHeight = %s\n' "$w" >"$cfg"
    fi
}

# 把 run/options.txt 的 lang 行改成 $1（MC 只在启动时读一次，改完要重启客户端）。
set_options_lang() {
    local lang="$1" opt="$RUN_DIR/options.txt"
    mkdir -p "$RUN_DIR"
    [ -f "$opt" ] || cp "$HERE/options.txt" "$opt"
    if grep -q '^lang:' "$opt"; then
        sed -i -E "s/^lang:.*/lang:$lang/" "$opt"
    else
        printf 'lang:%s\n' "$lang" >>"$opt"
    fi
    echo "  options.txt lang 行：$(grep '^lang:' "$opt")"
}

# 重启客户端（换语言 / 换窗口）。client.sh stop 会在 VB_XVFB_PID 非空时把 Xvfb 一起杀，
# 那样第二组就没显示器了 → 重启前必须先 unset。
restart_client() {
    unset VB_XVFB_PID
    bash "$LIB/client.sh" stop || true
    sleep 2
    bash "$LIB/client.sh" start || echo "  【警告】客户端重启失败" >&2
    sleep 3
}

# 建局：新世界 → 进沙盘 → 冻结时间天气 → 三城推进，再补几轮战斗把日志填满。
bootstrap_world() {
    local name="$1"
    echo "== 建世界 $name（种子 $SEED，语言 $LANG_CODE） =="
    VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
        "{\"name\":\"$name\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}"
    echo
    sleep 3
    srv '/execute as @a run worldbox enter'
    sleep 5
    wait_in_sandbox || true
    check_in_sandbox || true
    srv '/gamemode spectator Dev'
    srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
    srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
    srv '/execute in worldbox:sandbox run time set 6000'
    srv '/execute in worldbox:sandbox run weather clear'
    srv "/worldbox setup three $SEED"
    # setup 铺三城要 30~40 秒，而 scaffold 的服务端调用有上限（30 s → 回 timeout），
    # 但服务端线程会把铺城跑完（回执后面才打进服务端日志）。不认回包，改轮询 city:1。
    echo "  等三城铺完（setup 回包可能是 timeout，改轮询 city:1）"
    local i reply ready=0
    for i in $(seq 1 25); do
        reply=$(VB_HTTP_TIMEOUT=90 vb_server_cmd '/worldbox ui select "city:1"')
        case "$reply" in
            *'"ok":true'*'count=1'*) ready=1; break ;;
        esac
        sleep 3
    done
    if [ "$ready" = "1" ]; then
        echo "  三城就绪（第 $i 次轮询选中 city:1）"
    else
        echo "  【警告】等不到 city:1，最后回包：$reply" >&2
    fi
    # 战斗 + 攻城：日志里的长句（宣战 / 攻守结算）靠这几条喂出来。
    srv '/worldbox sim attack 1 2'
    srv '/worldbox sim tick 60'
    sleep 3
    srv '/worldbox sim attack 1 3'
    srv '/worldbox sim tick 40'
    sleep 3
    srv '/worldbox sim attack 2 3'
    srv '/worldbox sim tick 40'
    sleep 3
    srv '/execute in worldbox:sandbox run time set 6000'
    srv '/execute in worldbox:sandbox run weather clear'
}

echo
echo "########## 组 g1：854×480 + guiScale 自动 ##########"
set_options_lang "$LANG_CODE"
set_fml_window 854 480
restart_client
bootstrap_world wbov-g1
state_probe g1
shot_state g1
layer_shots g1
cp "$LOG" "$RECT_DIR/g1-client.log" 2>/dev/null || true

echo
echo "########## 组 g2：1536×864 + guiScale 3（重启客户端） ##########"
cp "$HERE/options-1536x864.txt" "$RUN_DIR/options.txt"
set_options_lang "$LANG_CODE"
set_fml_window 1536 864
restart_client
bootstrap_world wbov-g2
state_probe g2
shot_state g2
cp "$LOG" "$RECT_DIR/g2-client.log" 2>/dev/null || true

echo
echo "== 产物 =="
ls -l "$RECT_DIR" | sed 's/^/  /'
echo "== 截图（$SHOT_DIR） =="
ls -l "$SHOT_DIR"/eventlog-*.png "$SHOT_DIR"/item175-*.png 2>/dev/null | sed 's/^/  /' || echo "  （没有 PNG，判据会红）"
echo "== #eventlog 行 =="
grep -ah 'el=#eventlog' "$RECT_DIR"/g1.txt "$RECT_DIR"/g2.txt 2>/dev/null | sed 's/^/  /'
echo "场景完成（判据在 gate 脚本里，两个入口的结论以 verdict= 为准）"
exit 0
