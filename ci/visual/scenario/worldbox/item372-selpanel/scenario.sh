#!/usr/bin/env bash
# Item 372 选中面板门禁场景：真左键点城 → 镜头移动 → 移出画面 → 回来，无需重选。
# 在仓库根执行 bash ci/visual/scenario/worldbox/item372-selpanel.sh [zh_cn|en_us]
# 云端参数：scene=worldbox/item372-selpanel，prep_script=ci/visual/scenario/worldbox/prep-item372-parchment.sh。
# gate_script=ci/visual/scenario/worldbox/item372-selpanel-gate.sh；AUI 远程调试用于取色。
# 场景重启受管客户端三次，分别用 GUI 1/2/3 档；离线门禁读取探针日志和 1 档整帧。
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "${VB_LIB_DIR:-$HERE/../../../}/lib.sh"

CLIENT_LANG="${1:-zh_cn}"
case "$CLIENT_LANG" in en_us|zh_cn) ;; *) CLIENT_LANG=zh_cn ;; esac
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item372-selpanel}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/item372-selpanel}"
RUN_DIR="${VB_RUN_DIR:-run}"
BUILD_DIR="${VB_OUT_DIR:-build}"
RESULT="$BUILD_DIR/item372-selpanel-readings.txt"
AUI_PY="$HERE/../../../aui_dom.py"
CLIENT_SH="${VB_LIB_DIR:-$HERE/../../../}/client.sh"
export VB_RUN_LOG="${VB_RUN_LOG:-build/visual-client.log}"
OPTS="$RUN_DIR/options.txt"
FML_CFG="$RUN_DIR/config/fml.toml"
# Minecraft 的 3 档要求至少 960×720；同时设置原版和 NeoForge 的早期窗口尺寸。
WIDTH=1280
HEIGHT=720
CAMERA_Y=220
mkdir -p "$OUT" "$BUILD_DIR" "$RUN_DIR/config"
: >"$RESULT"

note() { echo "$*" | tee -a "$RESULT"; }
srv() { local result; result=$(vb_server_cmd "$1"); note "> $1 => $result"; }
cli() { local result; result=$(vb_cmd "$1"); note "> [C] $1 => $result"; }
log_mark() { wc -l <"$VB_RUN_LOG"; }
log_after() { tail -n "+$(($1 + 1))" "$VB_RUN_LOG"; }

shot() {
    local file="$OUT/$1"
    vb_shot "$file"
    note "  shot $1 $(wc -c <"$file") 字节"
}

dom_css() {
    local prop="$1" sel="$2" out val
    out=$(python3 "$AUI_PY" css "$sel" 2>/dev/null || true)
    val=$(printf '%s' "$out" | tr ';{}' '\n\n\n' | sed -n "s/^ *$prop *: *//p" | head -1 || true)
    note "  01 $prop $sel ${val:-没读到}"
}

set_option() {
    local file="$1" key="$2" separator="$3" value="$4"
    touch "$file"
    if grep -q "^${key}[[:space:]]*$separator" "$file"; then
        sed -i -E "s/^${key}[[:space:]]*$separator.*/$key$separator$value/" "$file"
    else
        printf '%s%s%s\n' "$key" "$separator" "$value" >>"$file"
    fi
}

start_scale() {
    local scale="$1"
    # 使用脚手架记录的本次启动信息，并保留后续档位需要的显示服务。
    test -s "${VB_PIDFILE:-$BUILD_DIR/visual-client.pid}"
    test -f "${VB_JAVA_BEFORE:-$BUILD_DIR/java-before.txt}"
    VB_XVFB_PID= bash "$CLIENT_SH" stop >>"$RESULT" 2>&1
    set_option "$OPTS" guiScale : "$scale"
    set_option "$OPTS" lang : "$CLIENT_LANG"
    set_option "$OPTS" overrideWidth : "$WIDTH"
    set_option "$OPTS" overrideHeight : "$HEIGHT"
    set_option "$FML_CFG" earlyWindowWidth = " $WIDTH"
    set_option "$FML_CFG" earlyWindowHeight = " $HEIGHT"
    bash "$CLIENT_SH" start 2>&1 | tee -a "$RESULT"
}

enter_sandbox() {
    local scale="$1" mark city
    local response
    response=$(VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
        "{\"name\":\"$WORLD-gui$scale\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}")
    note "  建世界 返回=$response"
    sleep 12
    srv '/gamerule fallDamage false'
    srv '/execute as @a at @s run worldbox enter'
    sleep 10
    srv '/worldbox setup start'
    sleep 2
    srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
    srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
    srv '/execute in worldbox:sandbox run time set 6000'
    srv '/execute in worldbox:sandbox run weather clear'
    cli '/yumoai hud off'
    srv "/worldbox setup three $SEED"
    sleep 8
    srv '/worldbox setup go'
    sleep 14
    srv '/worldbox sim speed 0'
    srv '/worldbox game status'
    mark=$(log_mark)
    srv '/execute in worldbox:sandbox run worldbox sim city list'
    sleep 1
    city=$(log_after "$mark" | sed -nE 's/^.*\[worldbox\] sim city: #1 [^@]*@(-?[0-9]+),(-?[0-9]+).*/\1 \2/p' | tail -1)
    if [ -z "$city" ]; then note '【失败】找不到 #1 城坐标'; return 1; fi
    read -r CITY_X CITY_Z <<<"$city"
    note "city $scale id=1 x=$CITY_X z=$CITY_Z"
}

# 俯瞰段锁定朝向，通过横移相机让同一座城移动、离屏、回屏。重复发两次以等相机锁稳定。
view_at() {
    local x="$1"
    srv "/execute as @a at @s run tp @s $x.5 $CAMERA_Y $CITY_Z.5 0 90"
    sleep 1
    srv "/execute as @a at @s run tp @s $x.5 $CAMERA_Y $CITY_Z.5 0 90"
    sleep 2
}

follow() {
    local scale="$1" stage="$2" expected="$3" mark attempt line=''
    for attempt in 1 2 3 4 5; do
        mark=$(log_mark)
        vb_cmd '/worldbox view selfollow' >/dev/null
        sleep 1
        line=$(log_after "$mark" | sed -n 's/^.*\[worldbox\] \(selfollow visible=.*\)/\1/p' | tail -1 | tr -d '\r')
        case "$line" in "$expected"|"$expected "*) break ;; esac
    done
    note "follow $scale $stage ${line:-MISSING}"
}

layout_viewport() {
    local scale="$1" mark="$2" line
    line=$(log_after "$mark" | sed -nE 's/^.*AUI 视口 doc=worldbox\/hud\/panel\.html (guiScale=[0-9]+) zoom=[0-9.]+ (viewport=[0-9]+x[0-9]+).*$/\1 \2/p' | tail -1)
    note "layout $scale ${line:-MISSING}"
}

for scale in 1 2 3; do
    note "==== GUI $scale / $CLIENT_LANG ===="
    start_scale "$scale"
    enter_sandbox "$scale"
    view_at "$CITY_X"
    follow "$scale" before 'selfollow visible=false kind=0 id=0'

    # 省略坐标时，aim tap 按当前 GUI 档取屏幕中心，走真实左键的世界命中路径。
    mark=$(log_mark)
    cli '/worldbox view aim tap 0'
    follow "$scale" clicked 'selfollow visible=true kind=1 id=1'
    layout_viewport "$scale" "$mark"
    if [ "$scale" -eq 1 ]; then
        dom_css 'background-color' '#selpanel'
        dom_css 'color' '#sel-title'
        dom_css 'color' '.wb-sel .wb-key'
        dom_css 'color' '.wb-sel .wb-val'
        shot '01-sel-after-click.png'
    fi

    # 朝沙盘中心那一侧横移，先保留城在视口内，再用足够大的位移让它离屏。
    direction=1
    if [ "$CITY_X" -gt 512 ]; then direction=-1; fi
    view_at "$((CITY_X + direction * 64))"
    follow "$scale" moved 'selfollow visible=true kind=1 id=1'
    if [ "$scale" -eq 1 ]; then shot '02-sel-camera-moved.png'; fi

    view_at "$((CITY_X + direction * 448))"
    follow "$scale" offscreen 'selfollow visible=false kind=1 id=1'
    view_at "$CITY_X"
    follow "$scale" returned 'selfollow visible=true kind=1 id=1'
    if [ "$scale" -eq 1 ]; then shot '03-sel-back-in-view.png'; fi
done

note '==== 场景结束 ===='
vb_timing_summary 2>/dev/null | tee -a "$RESULT" || true
