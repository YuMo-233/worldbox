#!/usr/bin/env bash
# Item 372 e5002 云端场景：顶栏羊皮纸纹理 + 四文明阶段皮肤。
#
# 造四个「单一王国、一座城、tier 1/2/3/4」的静止局面，各拍一帧整帧：
#   era1.png  人口 20  → tier1 → body.wb-era-1（accent-warning，暗暖）
#   era2.png  人口 60  → tier2 → body.wb-era-2（bg-raised，亮暖）
#   era3.png  人口 300 → tier3 → body.wb-era-3（accent-lemon，亮黄）
#   era4.png  人口 900 → tier4 → body.wb-era-4（accent-secondary，暗冷）
# 四个阶段的纸底色两深两浅、两暖两冷，边条平均色两两互异（判据见门禁）。
#
# 读数写进 $VB_OUT_DIR/item372-parchment-readings.txt，由 item372-parchment-gate.sh 离线判：
#   era<N>.class  body 的 class（证明阶段类真的挂上去了）
#   era<N>.base   body 的 --wb-parchment-base 计算值（证明换的是 token 不是硬写色）
#   era<N>.box    .wb-status 边框框（证明顶栏还在原位）
#   era<N>.shot   整帧 PNG 字节数
# 固定 guiScale=1（逻辑 854×480）。$1 = 语言（默认 zh_cn）。
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "$HERE/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
# set -u 撞到未定义变量会静默结束脚本；挂 trap 把出错行打到 stderr，省一轮云端排查。
trap 'echo "【场景中断】第 $LINENO 行：$BASH_COMMAND" >&2' ERR
# 只当库用：three-cities.sh 提供 lib.sh 的 HTTP 客户端与 srv / wait_in_sandbox。
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item372-parchment}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/item372-parchment}"
BUILD_DIR="${VB_OUT_DIR:-build}"
AUI_PY="$HERE/../../../aui_dom.py"
LOG="${VB_RUN_LOG:-build/visual-client.log}"
READINGS="$BUILD_DIR/item372-parchment-readings.txt"
mkdir -p "$OUT" "$BUILD_DIR"
: >"$READINGS"

note() { printf "%s\n" "$*" | tee -a "$READINGS"; }
step() { echo; echo "== $* =="; }

# 客户端日志：云端 UTF-8，本机 Git Bash 是 GBK（先按 UTF-8 找，找不到再转码）。
log_lines() {
    local pattern="$1"
    [ -f "$LOG" ] || return 0
    if grep -aq -- "$pattern" "$LOG"; then
        grep -a -- "$pattern" "$LOG"
    else
        grep -a 'worldbox\|WorldBoxMod' "$LOG" | iconv -f GBK -t UTF-8 -c | grep -a -- "$pattern"
    fi
}
last_line() { log_lines "$1" | tail -1; }
city_ok_count() { log_lines "建城成功" | grep -c . 2>/dev/null || true; }

# 等到日志里出现某行（或超时）。$1 模式 $2 秒数
wait_in() {
    local pattern="$1" limit="${2:-120}" i=0
    while [ "$i" -lt "$limit" ]; do
        if log_lines "$pattern" | grep -aq .; then return 0; fi
        sleep 2
        i=$((i + 2))
    done
    return 1
}

srv_rep() { vb_server_cmd "$1"; }
srv()    { vb_server_cmd "$1"; }

# body 的 class 属性原文（wb-era-N 就在这里面）。读不到给空串。
body_class() {
    python3 "$AUI_PY" attrs body 2>/dev/null | grep "^class=" | head -1
}

# 等 body 挂上 wb-era-N：顶栏换肤由快照驱动，服务端建完城到客户端重挂类有秒级延迟。
wait_era() {
    local era="$1" i=0
    while [ $i -lt 40 ]; do
        if body_class | grep -q "wb-era-$era"; then return 0; fi
        sleep 2
        i=$((i + 2))
    done
    return 1
}

# 建城：候选点挨个试，看服务端回执里有没有「建城成功」（回执是 HTTP 响应，日志是兜底）。
# $1=x $2=z $3=王国号 $4=人口
found_city() {
    local x="$1" z="$2" polity="$3" pop="$4" rep
    rep=$(srv "/worldbox sim city found $x $z $polity $pop" 2>/dev/null)
    if printf "%s" "$rep" | grep -qF '建城成功'; then
        return 0
    fi
    if last_line 'sim city found' | grep -qF '建城成功'; then
        return 0
    fi
    return 1
}

note "==== Item 372 e5002：顶栏羊皮纸 + 四文明阶段皮肤 ===="

note "---- 段 A：建世界 / 进沙盘 ----"
VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
    "$(printf '{"name":"%s","seed":"%s","gamemode":"creative","worldType":"normal"}' "$WORLD" "$SEED")" >"$BUILD_DIR/item372-parchment-create.json"
note "  建世界 $(cut -c1-160 "$BUILD_DIR/item372-parchment-create.json" 2>/dev/null)"
sleep 5
srv '/execute as @a run worldbox enter' >/dev/null
sleep 5
wait_in_sandbox 120 || note "  【警】没等到沙盘维度，继续（顶栏是屏幕坐标，不依赖机位）"
# 顶栏是屏幕空间的浮层，相机在哪都拍得到；但要把世界里会盖住它的浮层关干净。
srv '/gamemode spectator Dev' >/dev/null || true
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false' >/dev/null
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false' >/dev/null
srv '/execute in worldbox:sandbox run time set 6000' >/dev/null
srv '/execute in worldbox:sandbox run weather clear' >/dev/null

# 四个阶段挨个造：setup start 清成空局 → sim polity new 造一个王国 →
# sim city found 造一座指定人口的城（人口决定 tier，速度 0 冻住防漂移）。
# 人口→tier：20→1、60→2、300→3、900→4（SimRules.tierForPopulation）。
# 落点候选从盘面中心往外撒，第一个「建城成功」的就用（seed 20261206 的地形不一定哪都能落）。
era_of() {  # $1=阶段号 $2=人口
    local era="$1" pop="$2" rep polity cand x z
    step "阶段 $era（人口 $pop）"
    srv '/worldbox setup start' >/dev/null
    sleep 3
    rep=$(srv_rep '/worldbox sim polity new 造景国')
    polity=$(printf "%s" "$rep" | sed -n "s/.*王国[^0-9]*\([0-9][0-9]*\).*/\1/p" | head -1)
    [ -n "$polity" ] || polity=2
    note "  王国 #$polity 回执 $(printf "%s" "$rep" | tr -d "\n" | cut -c1-120)"
    reading "era$era.polity=$polity"
    for cand in 512,512 384,384 640,640 256,256 768,256 256,768 768,768 \
                512,256 512,768 256,512 768,512 128,128 896,128 128,896 896,896 \
                320,320 704,704 320,704 704,320 448,448; do
        x=${cand%,*}; z=${cand#*,}
        if found_city "$x" "$z" "$polity" "$pop"; then
            note "  城 @($x,$z) 人口 $pop 落位"
            reading "era$era.city=$x,$z pop=$pop"
            break
        fi
        note "  落点 ($x,$z) 被拒（地形/间距），换下一个"
    done
    if ! body_class | grep -q "wb-era-" ; then
        note "  【警】还没等到任何 wb-era 类，多等 10s"
        sleep 10
    fi
    if wait_era "$era"; then
        note "  body 类已挂 wb-era-$era"
    else
        note "  【红】阶段 $era 的 body 类没挂上（读到：$(body_class)）"
    fi
    reading "era$era.class=$(body_class)"
    local base_css box_css
    base_css=$(python3 "$AUI_PY" css body 2>/dev/null | tr ";{}" "\n\n\n" | sed -n "s/^ *--wb-parchment-base *: *//p" | head -1)
    box_css=$(python3 "$AUI_PY" borderbox .wb-status 2>/dev/null)
    reading "era$era.base=$base_css"
    reading "era$era.box=$box_css"
    vb_shot "$OUT/era$era.png"
    local shot_size
    shot_size=$(stat -c%s "$OUT/era$era.png" 2>/dev/null || echo 0)
    reading "era$era.shot=$shot_size 字节"
}

era_of 1 20
era_of 2 60
era_of 3 300
era_of 4 900

note "==== 场景结束 ===="