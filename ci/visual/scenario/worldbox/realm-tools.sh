#!/usr/bin/env bash
# 对已启动的本地开发客户端运行，启动时需开启 -Dworldbox.development.opening=true。
# 场景用独立存档走旧版布置，只验证工具输入与权限。集成服务端与客户端共用 VB_RUN_LOG。
# 支持右键参数的 mc-adb 使用点击桥，旧版使用同一短按处理函数的手势探针。
# 用法：VB_PORT=25599 VB_RUN_LOG=run/logs/latest.log bash ci/visual/scenario/worldbox/realm-tools.sh
set -euo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
REPO=$(cd "$HERE/../../../.." && pwd)
VB_RUN_LOG="${VB_RUN_LOG:-$REPO/run/logs/latest.log}"
GATE_DIR="${VB_OUT_DIR:-$REPO/build/visual-realm-tools}"
VB_SCENE_LIB_ONLY=1 . "$HERE/three-cities.sh" "$GATE_DIR"
SEED="${VB_WORLD_SEED:-20261218}"
WORLD="${VB_WORLD_NAME:-_debug_realm_tools_$(date +%s)}"
EVIDENCE="$GATE_DIR/realm-tools-readings.txt"
RECT="$GATE_DIR/realm-tools-rect.txt"
REQUESTS="$GATE_DIR/realm-tools-requests.log"
: >"$EVIDENCE"
: >"$RECT"
: >"$REQUESTS"

note() { printf "%s\n" "$*" | tee -a "$EVIDENCE"; }
fail() { note "FAIL $*"; exit 1; }

[ -s "$VB_RUN_LOG" ] || fail "客户端日志不存在或为空：$VB_RUN_LOG"
LOG_ENCODING=GBK
if iconv -f UTF-8 -t UTF-8 "$VB_RUN_LOG" >/dev/null 2>&1; then LOG_ENCODING=UTF-8; fi
client_log() { iconv -f "$LOG_ENCODING" -t UTF-8 -c "$VB_RUN_LOG"; }
log_mark() { wc -l <"$VB_RUN_LOG"; }
since() { client_log | tail -n +$(( $1 + 1 )); }

wait_log() { # 起始行、固定文本、最多等多少秒
    local mark=$1 text=$2 limit=$3 i
    for ((i = 0; i < limit * 4; i++)); do
        if since "$mark" | awk -v t="$text" 'index($0, t) { found=1 } END { exit !found }'; then return 0; fi
        sleep 0.25
    done
    return 1
}

post_ok() {
    local path=$1 body=$2 reply
    reply=$(vb_post "$path" "$body") || fail "$path 请求失败"
    [[ $reply =~ \"ok\"[[:space:]]*:[[:space:]]*true ]] || fail "$path 返回 $reply"
    note "$path $body => $reply"
}

probe() {
    local mark
    mark=$(log_mark)
    vb_cmd "/worldbox ui rects" >/dev/null || fail "矩形探针调用失败"
    wait_log "$mark" "RECT-END" 8 || fail "矩形探针超时"
    vb_cmd "/worldbox godpanel" >/dev/null || fail "选中状态探针调用失败"
    wait_log "$mark" "王国工具=" 8 || fail "选中状态探针无读数"
    since "$mark" >"$RECT"
}

visible_cells() {
    awk -v prefix="el=$1:" '
        index($0, "RECT doc=worldbox/hud/god.html ") {
            for (i = 1; i <= NF; i++) if (index($i, prefix) == 1 &&
                    substr($(i+3),3)+0 > 0 && substr($(i+4),3)+0 > 0)
                print substr($i, length(prefix)+1);
        }
    ' "$RECT"
}

center_of() {
    awk -v label="el=$1" '
        index($0, "RECT doc=worldbox/hud/god.html ") {
            for (i = 1; i <= NF; i++) if ($i == label) {
                x=substr($(i+1),3)+0; y=substr($(i+2),3)+0;
                w=substr($(i+3),3)+0; h=substr($(i+4),3)+0;
                if (w > 0 && h > 0) { printf "%d %d\n", x+w/2, y+h/2; exit }
            }
        }
    ' "$RECT"
}

selected_id() {
    awk '{
        for (i=1; i<=NF; i++) if (index($i,"王国工具=") == 1) id=substr($i,length("王国工具=")+1)
    } END { print id }' "$RECT"
}

wait_selected() {
    local expected=$1 attempts=$2 actual i
    for ((i = 0; i < attempts; i++)); do
        probe
        actual=$(selected_id)
        if [ "$actual" = "$expected" ]; then
            note "选中格=$actual"
            return 0
        fi
        sleep 0.25
    done
    fail "选中格期望 $expected，实际 $actual"
}

assert_no_execute() {
    local mark=$1 stage=$2 allow_preview=${3:-0} requests
    # 等集成服务端处理网络回调。预览允许被右键前的真实光标移动触发。
    sleep 1
    requests=$(since "$mark" | awk 'index($0,"[worldbox] player_tool request=")')
    printf "%s\n%s\n" "$stage" "$requests" >>"$REQUESTS"
    if printf "%s\n" "$requests" | awk -v preview="$allow_preview" 'NF && (preview != 1 || !/ readOnly=true( |$)/) { found=1 } END { exit !found }'; then
        fail "$stage 出现意外请求，见 $REQUESTS"
    fi
    note "PASS $stage，执行请求=0"
}

tap() { post_ok /api/input/tap "$(printf '{"x":%d,"y":%d}' "$1" "$2")"; }

note "准备隔离调试存档 $WORLD，种子 $SEED，客户端日志 $VB_RUN_LOG"
post_ok /api/control '{"state":"ai"}'
WORLD_ARGS=$(printf '{"name":"%s","seed":"%s","gamemode":"creative","worldType":"normal"}' "$(vb_json_str "$WORLD")" "$(vb_json_str "$SEED")")
VB_HTTP_TIMEOUT=300 post_ok /api/game/create "$WORLD_ARGS"
srv "/execute as @a run worldbox enter"
wait_in_sandbox || fail "未进入沙盘"
check_in_sandbox
srv "/worldbox game rule defaultGameMode creative"
srv "/worldbox game rule wildAiPolities 3"
srv "/worldbox game rule autoDisasters false"
GAME_MARK=$(log_mark)
srv "/worldbox game start"
wait_log "$GAME_MARK" "对局阶段 -> PLACING" 30 || fail "未进入布置阶段，请确认开发客户端启用了 worldbox.development.opening"
PLACED=0
for xy in "512 512" "540 512" "484 512" "512 540" "512 484" "544 544" "480 480" "576 512" "448 512"; do
    read -r x z <<<"$xy"
    srv "/execute as @a run worldbox game place $x $z"
    if wait_log "$GAME_MARK" "对局阶段 -> RUNNING" 5; then PLACED=1; break; fi
done
[ "$PLACED" = 1 ] || fail "没能落子进入进行中阶段"
srv "/worldbox sim speed 0"
tp 512 136 562 180 55
cli "/worldbox view force overview"
cli "/worldbox view godpin on"

player_cells() { visible_cells wb-god-cell | awk 'index($0,"player.") == 1'; }

click_rect() {
    local coords cx cy
    coords=$(center_of "$1")
    [ -n "$coords" ] || fail "没有 $1 命中框"
    read -r cx cy <<<"$coords"
    tap "$cx" "$cy"
}

root_rect() {
    awk 'index($0,"RECT doc=worldbox/hud/god.html el=#god ") {
        print $(NF-3), $(NF-2), $(NF-1), $NF
    }' "$RECT"
}

assert_layout() {
    local group=$1
    awk '
        index($0,"RECT-VIEW doc=worldbox/hud/god.html ") { gw=substr($(NF-1),4)+0; gh=substr($NF,4)+0 }
        index($0,"RECT doc=worldbox/hud/god.html el=#god ") {
            gx=substr($(NF-3),3)+0; gy=substr($(NF-2),3)+0; w=substr($(NF-1),3)+0; h=substr($NF,3)+0;
        }
        index($0,"上帝面板 来源=AUI") && index($0," 相交=0 ") { unobscured=1 }
        index($0,"RECT doc=worldbox/hud/god.html el=wb-god-cell:") {
            x=substr($(NF-3),3)+0; y=substr($(NF-2),3)+0; bw=substr($(NF-1),3)+0; bh=substr($NF,3)+0;
            if (bw > 0 && bh > 0) { n++; left[n]=x; top[n]=y; right[n]=x+bw; bottom[n]=y+bh }
        }
        END {
            if (!unobscured || n < 1 || gw <= 0 || gh <= 0 || gx < 0 || gy < 0 || w <= 0 || h <= 0 ||
                    gx+w > gw+0.5 || gy+h > gh+0.5) exit 1;
            for (i=1; i<=n; i++) {
                if (left[i] < gx-0.5 || top[i] < gy-0.5 || right[i] > gx+w+0.5 || bottom[i] > gy+h+0.5) exit 1;
                for (j=1; j<i; j++) if (left[i] < right[j]-0.5 && right[i] > left[j]+0.5 &&
                        top[i] < bottom[j]-0.5 && bottom[i] > top[j]+0.5) exit 1;
            }
        }' "$RECT" || fail "$group 的工具箱或格子越界、重叠，或遮住聊天面板"
    note "PASS $group 工具箱在视口内，格子无重叠，聊天面板无遮挡 $(root_rect)"
}

for _ in {1..20}; do
    probe
    [ -n "$(player_cells)" ] && break
    if [ -n "$(center_of wb-god-cat:god-cat-player)" ]; then click_rect wb-god-cat:god-cat-player; fi
    sleep 0.25
done
[ -n "$(player_cells)" ] || fail "王国分类未显示工具"
[ "$(selected_id)" = "none" ] || fail "初始已有工具选中"
assert_layout 王国
REALM_RECT=$(root_rect)
[ -n "$(center_of wb-god-btn:god-cell-view-god-on)" ] || fail "未找到独立旁观按钮"
for pair in "terrain god-cell-sculpt-raise" "disaster god-cell-disaster-fire"; do
    read -r group example <<<"$pair"
    click_rect "wb-god-cat:god-cat-$group"
    for _ in {1..8}; do
        probe
        if [ -z "$(player_cells)" ] && [ -n "$(center_of "wb-god-cell:$example")" ]; then break; fi
        sleep 0.25
    done
    [ -z "$(player_cells)" ] && [ -n "$(center_of "wb-god-cell:$example")" ] || fail "切换到 $group 后能力不符"
    assert_layout "$group"
    [ "$(root_rect)" = "$REALM_RECT" ] || fail "切换到 $group 后工具箱移位或改尺寸"
done
click_rect wb-god-cat:god-cat-player
for _ in {1..8}; do
    probe
    [ -n "$(player_cells)" ] && break
    sleep 0.25
done
assert_layout 王国
[ "$(root_rect)" = "$REALM_RECT" ] || fail "切回王国后工具箱移位或改尺寸"
note "PASS 旁观独立可达，地形、灾害与王国切换时工具箱不移位"

# 在未选工具时点当前分类探测脚手架是否转发右键，兼容旧版忽略 button 后变成左键。
coords=$(center_of wb-god-cat:god-cat-player)
[ -n "$coords" ] || fail "王国分类没有命中框"
read -r x y <<<"$coords"
reply=$(vb_post /api/input/tap "$(printf '{"x":%d,"y":%d,"button":1}' "$x" "$y")")
RIGHT_INPUT=gesture
if printf "%s" "$reply" | grep -Eq '"button"[[:space:]]*:[[:space:]]*1[[:space:]]*[,}]'; then RIGHT_INPUT=http; fi
[ "${VB_REQUIRE_HTTP_RIGHT_CLICK:-0}" != 1 ] || [ "$RIGHT_INPUT" = http ] || fail "脚手架未公开右键输入，回包 $reply"
note "右键入口=$RIGHT_INPUT"
probe

EXPECTED=$(printf "%s\n" player.food player.gather player.field player.mine player.wood player.expand player.research player.declare player.attack player.ore | LC_ALL=C sort)
SEEN=""
MARK=$(log_mark)
for page in {1..4}; do
    PAGE_TOOLS=$(player_cells)
    [ -n "$PAGE_TOOLS" ] || fail "第 $page 页没有王国工具"
    assert_layout "王国第 $page 页"
    while IFS= read -r tool; do
        case " $SEEN " in *" $tool "*) continue ;; esac
        click_rect "wb-god-cell:$tool"
        wait_selected "$tool" 8
        SEEN="$SEEN $tool"
    done <<<"$PAGE_TOOLS"
    SEEN_SORTED=$(printf "%s\n" $SEEN | LC_ALL=C sort)
    [ "$SEEN_SORTED" != "$EXPECTED" ] || break
    click_rect wb-god-btn:god-next
    for _ in {1..8}; do
        probe
        [ "$(player_cells)" != "$PAGE_TOOLS" ] && break
        sleep 0.25
    done
    [ "$(player_cells)" != "$PAGE_TOOLS" ] || fail "王国下一页没有生效"
done
[ "$SEEN_SORTED" = "$EXPECTED" ] || fail "王国分页实际命中 ID 不符：$SEEN"
LAST_TOOL=$(selected_id)
assert_no_execute "$MARK" "逐个左键点击十格，只切换选中"

# 右键落在工具箱上方的地图区域。工具箱可能占到屏幕中线。
read -r WORLD_X WORLD_Y < <(awk '
    index($0,"RECT-VIEW doc=worldbox/hud/god.html ") { w=substr($(NF-1),4)+0; h=substr($NF,4)+0 }
    index($0,"RECT doc=worldbox/hud/god.html el=#god ") { top=substr($(NF-2),3)+0 }
    END { if (top > 12 && w > 0 && h > 0) printf "%d %d\n", w/2, (h/2 < top-12 ? h/2 : top-12) }
' "$RECT") || fail "工具箱上方没有可取消的地图区域"
MARK=$(log_mark)
if [ "$RIGHT_INPUT" = http ]; then
    reply=$(vb_post /api/input/tap "{\"x\":$WORLD_X,\"y\":$WORLD_Y,\"button\":1}")
    [[ $reply =~ \"ok\"[[:space:]]*:[[:space:]]*true && $reply =~ \"button\"[[:space:]]*:[[:space:]]*1 ]] || fail "右键输入回包 $reply"
    note "右键输入：$reply"
else
    cli "/worldbox view aim tap 1 $WORLD_X $WORLD_Y"
    wait_log "$MARK" "被接管=true" 8 || fail "右键手势探针未被接管"
fi
wait_selected "none" 8
[ -n "$(center_of "wb-god-cell:$LAST_TOOL")" ] || fail "右键后原工具格不可见"
assert_no_execute "$MARK" "右键取消，工具箱仍可用（入口 $RIGHT_INPUT）" 1

coord=$(center_of "wb-god-cell:$LAST_TOOL")
[ -n "$coord" ] || fail "记录禁用前工具格坐标失败"
read -r x y <<<"$coord"
srv "/gamemode spectator @a"
for _ in {1..12}; do
    probe
    [ -z "$(player_cells)" ] && break
    sleep 0.25
done
[ -z "$(player_cells)" ] || fail "旁观模式仍露出王国格子"
[ -z "$(center_of wb-god-cat:god-cat-player)" ] || fail "旁观模式仍露出王国分类"
MARK=$(log_mark)
tap "$x" "$y"
wait_selected "none" 8
assert_no_execute "$MARK" "撤去参赛工具权限后，点击原工具格位置"
srv "/gamemode creative @a"
for _ in {1..12}; do
    probe
    [ -n "$(player_cells)" ] && break
    sleep 0.25
done
[ -n "$(player_cells)" ] || fail "恢复权限后王国工具格未恢复"
[ "$(selected_id)" = "none" ] || fail "恢复权限后发现禁用期间残留选中"
note "PASS 恢复权限后王国工具可用，选中格为空"
