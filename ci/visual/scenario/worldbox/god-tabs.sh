#!/usr/bin/env bash
# Item 386 云端场景：上帝面板重排（标签页分区 + 扁长方形 + 少占屏）。
#
# 只造局、落机位、发点击、取日志 —— 一条断言都不写，判据在 god-tabs-gate.sh。
#
# 场景顺序（门禁 G534~G537 都挂在这条时间线上）：
#   一、进世界 → 进沙盘 → 俯瞰段 → 冻结时间 → 拍初始图（默认主视图）
#   二、打一次矩形探针：读 #god 根矩形与文档视口，量面板高度占比
#   三、切灾害分类 tab → 再探一次：分类变了、能力格行池没重建、面板矩形纹丝不动
#   四、点灾害分类里的「放火」格 → 选中态回执 + 选中格读数
#   五、分别打开地图与设置，再回地形工作台 → 读取图层、开关和笔刷档位命中框
#   六、拍次级层翻开后的全景图
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
REPO=$(cd "$HERE/../../../.." && pwd)
VB_RUN_LOG="${VB_RUN_LOG:-$REPO/build/visual-client.log}"
# shellcheck source=../../lib.sh
. "$HERE/../../lib.sh"
# 只当库用：拿 srv / cli / tp / shot / shot_valid / wait_in_sandbox / check_in_sandbox
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh"

SEED="${VB_WORLD_SEED:-20261218}"
WORLD="${VB_WORLD_NAME:-item386-god-tabs}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/god-tabs}"
GATE_DIR="${VB_OUT_DIR:-$REPO/build/visual-god-tabs}"
mkdir -p "$OUT" "$GATE_DIR"
READINGS="$GATE_DIR/god-tabs-readings.txt"
RECT_SNAP="$GATE_DIR/god-tabs-rect.txt"
: >"$READINGS"
: >"$RECT_SNAP"

note() { echo "$*" | tee -a "$READINGS" >/dev/null; }

# 客户端日志（云上是 UTF-8，本机是 GBK，统一转 UTF-8 再读）
client_log() {
    [ -f "$VB_RUN_LOG" ] || { echo; return; }
    if iconv -f UTF-8 -t UTF-8 "$VB_RUN_LOG" >/dev/null 2>&1; then cat "$VB_RUN_LOG"
    else iconv -f GBK -t UTF-8 "$VB_RUN_LOG" 2>/dev/null || cat "$VB_RUN_LOG"; fi
}
log_text() {
  if iconv -f UTF-8 -t UTF-8 "$VB_RUN_LOG" >/dev/null 2>&1; then tail -1500 "$VB_RUN_LOG"
  else tail -1500 "$VB_RUN_LOG" | iconv -f GBK -t UTF-8 -c 2>/dev/null || tail -1500 "$VB_RUN_LOG"; fi
}

# 从第 N 行之后取第一条命中某个模式的日志正文（去掉前缀），没命中给空
line_after() { client_log | tail -n +$(( $1 + 1 )) | grep -a "$2" | tail -1 | sed 's/^.*worldbox] //'; }
wait_for_log() { # <起始行> <模式> <最多等多少秒>
    local mark=$1 pattern=$2 budget=$3 i
    for i in $(seq 1 $(( budget * 10 ))); do
        client_log | tail -n +$(( mark + 1 )) | grep -aq "$pattern" && return 0
        sleep 0.1
    done
    return 1
}

# 一次矩形探针的完整块（RECT-BEGIN … RECT-END）。用 /worldbox ui rects 触发。
rect_block() {
    log_text | awk '/RECT-BEGIN/{n=NR} {a[NR]=$0} END{if(n=="")n=1; for(i=n;i<=NR;i++) print a[i]}'
}
rects() { # 发一次矩形探针，等新的 RECT-END 落进日志（云端软渲染帧慢，固定 sleep 不稳）
    local before after i
    before=$(log_text | grep -ac 'RECT-END' || true)
    vb_cmd '/worldbox ui rects' >/dev/null 2>&1 || true
    for i in 1 2 3 4 5 6 7 8 9 10; do
        sleep 0.5
        after=$(log_text | grep -ac 'RECT-END' || true)
        [ "${after:-0}" -gt "${before:-0}" ] && return 0
    done
    note "  【警告】RECT 探针 5 秒内没出新块"
    return 1
}

# 从 RECT 块里取某元素的 x/y/w/h（一位小数）
rect_fields() { # <el 标签>
    local line
    line=$(rect_block | grep -a " el=$1 " | tail -1)
    [ -n "$line" ] || return 1
    printf '%s\n' "$line" | grep -oE ' (x|y|w|h)=[0-9.-]+' | tr -d ' ' | tr '\n' ' '
}
rect_center() { # <el 标签>；输出 "cx cy"，读不到给空
    local f x y w h
    f=$(rect_fields "$1") || { echo; return; }
    x=$(printf '%s' "$f" | grep -oE 'x=[0-9.-]+' | cut -d= -f2)
    y=$(printf '%s' "$f" | grep -oE 'y=[0-9.-]+' | cut -d= -f2)
    w=$(printf '%s' "$f" | grep -oE 'w=[0-9.-]+' | cut -d= -f2)
    h=$(printf '%s' "$f" | grep -oE 'h=[0-9.-]+' | cut -d= -f2)
    awk -v x="$x" -v y="$y" -v w="$w" -v h="$h" 'BEGIN { printf "%d %d\n", int(x + w/2), int(y + h/2) }'
}
godtap() { # <el 标签> <标签名>
    local coords cx cy
    coords=$(rect_center "$1")
    [ -n "$coords" ] || { note "  【失败】读不到 $1 的矩形（$2）"; return 1; }
    cx=$(printf '%s' "$coords" | cut -d' ' -f1)
    cy=$(printf '%s' "$coords" | cut -d' ' -f2)
    case "$cx:$cy" in 0:0) note "  【失败】$1 矩形是 (0,0)（$2）"; return 1 ;; esac
    cli "/worldbox view godtap $cx $cy" >/dev/null
    sleep 1.5
}

echo "== Item 386 场景：世界 $WORLD，种子 $SEED ==" | tee -a "$READINGS"
echo "  客户端日志：$VB_RUN_LOG" | tee -a "$READINGS"
echo "  读数：$READINGS" | tee -a "$READINGS"
echo "" | tee -a "$READINGS"

echo "== 建世界（创造，种子 $SEED）==" | tee -a "$READINGS"
VB_HTTP_TIMEOUT=300 vb_post /api/game/create "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}"
echo
sleep 3
srv '/execute as @a run worldbox enter' >/dev/null
sleep 8
wait_in_sandbox || true
check_in_sandbox

echo "== 开局、关选点、冻结时间、强制 OVERVIEW ==" | tee -a "$READINGS"
SEL_MARK=$(client_log | wc -l)
srv '/worldbox setup three $SEED' >/dev/null
sleep 3
srv '/worldbox setup go' >/dev/null
sleep 5
for _ in $(seq 1 30); do
    cli '/worldbox view place info' >/dev/null
    client_log | tail -n +$(( SEL_MARK + 1 )) | grep -aq '放置 选点=否' && break
    sleep 1
done
SEL_LINE=$(line_after "$SEL_MARK" '放置 选点=')
note "  选点开关：${SEL_LINE:-没读到}"

tp 512 136 562 180 55
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false' >/dev/null
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false' >/dev/null
srv '/execute in worldbox:sandbox run time set 6000' >/dev/null
srv '/execute in worldbox:sandbox run weather clear' >/dev/null
srv '/worldbox sim speed 0' >/dev/null
sleep 6
cli '/worldbox view force overview' >/dev/null
# Item 409：旧场景默认假设面板摊开；显式钉住，断言不放宽。
cli '/worldbox view godpin on' >/dev/null
for _ in $(seq 1 30); do
    client_log | grep -aq '操控 视角段=OVERVIEW' && break
    cli '/worldbox view info' >/dev/null
    sleep 1
done
VIEW_LINE=$(client_log | grep -a '操控 视角段=OVERVIEW' | tail -1 | sed 's/^.*worldbox] //')
note "  视角段：${VIEW_LINE:-没读到}"

echo "== 一、默认主视图（两行：分类行 + 能力行）拍图 ==" | tee -a "$READINGS"
sleep 3
shot_valid god-tabs-before.png
rects || true
rect_block >>"$RECT_SNAP"
PANEL_BASE=$(rect_fields '#god')
VIEW=$(rect_block | grep -a 'RECT-VIEW doc=worldbox/hud/god.html' | tail -1)
VIEW_W=$(printf '%s' "$VIEW" | grep -oE 'vw=[0-9]+' | cut -d= -f2)
VIEW_H=$(printf '%s' "$VIEW" | grep -oE 'vh=[0-9]+' | cut -d= -f2)
note "  视口（文档）：vw=${VIEW_W:-?} vh=${VIEW_H:-?}"
note "  面板根矩形：$PANEL_BASE"
echo "PANEL_BASE=$PANEL_BASE" >>"$READINGS"
PANEL_H=$(printf '%s' "$PANEL_BASE" | grep -oE 'h=[0-9.-]+' | cut -d= -f2)
if [ -n "${PANEL_H:-}" ] && [ -n "${VIEW_H:-}" ]; then
    RATIO=$(awk -v h="$PANEL_H" -v v="$VIEW_H" 'BEGIN { printf "%.4f", h / v }')
    note "  面板高度占比：$PANEL_H / $VIEW_H = $RATIO"
    echo "PANEL_H=$PANEL_H" >>"$READINGS"
    echo "VIEWPORT_H=$VIEW_H" >>"$READINGS"
    echo "HEIGHT_RATIO=$RATIO" >>"$READINGS"
else
    note "  【失败】读不到面板高或视口高，占比算不了"
    echo "PANEL_H=NA" >>"$READINGS"
    echo "VIEWPORT_H=NA" >>"$READINGS"
    echo "HEIGHT_RATIO=NA" >>"$READINGS"
fi

echo "== 二、切灾害分类 tab，验只改显隐不重建 ==" | tee -a "$READINGS"
MARK=$(client_log | wc -l)
godtap 'wb-god-cat:god-cat-disaster' cat-disaster || true
sleep 2
rects || true
rect_block >>"$RECT_SNAP"
# 切分类的日志只有 rectDebug 的「分类=」（activate 里 cat-* 不单独打日志）
CAT_LINE=$(client_log | grep -a '上帝面板 ' | tail -1 | sed 's/^.*worldbox] //')
GROUP=$(printf '%s' "$CAT_LINE" | grep -oE '分类=[A-Z]+' | cut -d= -f2)
note "  切分类后面板读数：${CAT_LINE:-没读到}"
note "  当前分类：${GROUP:-没读到}"
echo "ACTIVE_GROUP=$GROUP" >>"$READINGS"
PANEL_AFTER=$(rect_fields '#god')
note "  切换后面板根矩形：$PANEL_AFTER"
echo "PANEL_AFTER=$PANEL_AFTER" >>"$READINGS"
CELLS_AFTER=$(client_log | grep -a 'god-cells' | tail -1 | sed 's/^.*worldbox] //')
note "  切分类后行池：${CELLS_AFTER:-没读到}"

echo "== 三、点「放火」格，验选中态 ==" | tee -a "$READINGS"
MARK2=$(client_log | wc -l)
godtap 'wb-god-cell:god-cell-disaster-fire' cell-fire || true
wait_for_log "$MARK2" 'god-select' 10 || true
# 选中态要下一 tick 才写进面板读数；等它落到日志里，别读到切分类前那行旧读数
wait_for_log "$MARK2" '选中能力=disaster.fire' 10 || true
sleep 2
rects || true
rect_block >>"$RECT_SNAP"
SEL_LINE2=$(client_log | grep -a 'god-select' | tail -1 | sed 's/^.*worldbox] //')
note "  选中回执：${SEL_LINE2:-没读到}"
echo "SEL_LINE2=$SEL_LINE2" >>"$READINGS"
PANEL_SEL=$(client_log | grep -a '上帝面板 .* 选中格=' | tail -1 | sed 's/^.*worldbox] //')
note "  面板选中读数：${PANEL_SEL:-没读到}"
echo "PANEL_SEL=$PANEL_SEL" >>"$READINGS"
CELLS_LOG=$(client_log | grep -a -oE '\[god-cells\] count=12 icons=12' | tail -1)
note "  行池读数：${CELLS_LOG:-没读到}"
echo "CELLS_LOG=$CELLS_LOG" >>"$READINGS"

echo "== 四、依次检查地图、设置和地形笔刷 ==" | tee -a "$READINGS"
godtap 'wb-god-btn:god-map-toggle' map-toggle || true
rects || true
rect_block >>"$RECT_SNAP"
SET_LAYER_N=$(rect_block | grep -aE 'el=wb-god-btn:god-layer-(kingdom|alliance|war) ' | grep -ac 'w=[1-9]')
godtap 'wb-god-btn:god-settings-toggle' settings-toggle || true
sleep 2
rects || true
rect_block >>"$RECT_SNAP"
SET_TOGGLE_N=$(rect_block | grep -aE 'el=wb-god-btn:god-toggle-(hud|labels) ' | grep -ac 'w=[1-9]')
PANEL_OPEN=$(rect_fields '#god')
shot_valid god-tabs-after.png
godtap 'wb-god-btn:god-return' return || true
rects || true
godtap 'wb-god-cat:god-cat-terrain' cat-terrain || true
rects || true
rect_block >>"$RECT_SNAP"
BRUSH_N=$(rect_block | grep -aE 'el=wb-god-btn:god-brush-(r|a)-[0-9]+ ' | grep -ac 'w=[1-9]')
note "  地图图层按钮=$SET_LAYER_N 设置开关=$SET_TOGGLE_N 地形笔刷档位=$BRUSH_N"
echo "SET_LAYER_N=$SET_LAYER_N" >>"$READINGS"
echo "SET_TOGGLE_N=$SET_TOGGLE_N" >>"$READINGS"
echo "BRUSH_N=$BRUSH_N" >>"$READINGS"
note "  次级层翻开后面板根矩形：$PANEL_OPEN"
echo "PANEL_OPEN=$PANEL_OPEN" >>"$READINGS"

echo "== 产物 ==" | tee -a "$READINGS"
ls -l "$READINGS" "$RECT_SNAP" "$OUT"/god-tabs-before.png "$OUT"/god-tabs-after.png 2>/dev/null | tee -a "$READINGS"
echo "读数：$READINGS"
