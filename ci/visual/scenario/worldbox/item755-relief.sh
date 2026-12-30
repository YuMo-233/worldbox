#!/usr/bin/env bash
# 正式单人受控战前局。只在 visual.yml 的专用 runner 运行。
set -euo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "${VB_LIB_DIR:?}/lib.sh"

: "${VB_RUN_DIR:?}" "${VB_RUN_LOG:?}" "${VB_OUT_DIR:?}" "${VB_SHOT_DIR:?}"
[[ "${CI:-}:${GITHUB_ACTIONS:-}:${VB_WORLD_SEED:-}:${1:-}" == true:true:20261206:zh_cn ]]
root="$VB_OUT_DIR/relief"
mkdir -p "$root/frames" "$VB_SHOT_DIR"
runner_saves="$VB_RUN_DIR/saves"
world_prefix="wb755-${GITHUB_RUN_ID:?}-${GITHUB_RUN_ATTEMPT:?}"
world="$world_prefix-source"
branch=baseline
evidence="$HERE/item755-relief-evidence.py"
[[ ! -e "$runner_saves/$world" ]]
printf '%s	%s	%s
' "${GITHUB_SHA:?}" "$GITHUB_RUN_ID" "$world_prefix" >"$root/run.tsv"

note() { printf '%s
' "$*" | tee -a "$root/actions.log"; }
die() { note "【FAIL】$*" >&2; exit 1; }
trap 'note "【FAIL】$branch · ${BASH_SOURCE[0]}:$LINENO" >&2' ERR
srv() {
    local response
    response=$(vb_server_cmd "$1")
    note "> $branch $1 => $response"
    jq -e '.ok == true and (.result.ok? != false)' <<<"$response" >/dev/null
}
call() {
    local response
    response=$(VB_HTTP_TIMEOUT=300 vb_call "$1" "$2")
    note "> $branch $1 => $response"
    jq -e '.ok == true and (.result.ok? != false)' <<<"$response" >/dev/null
}
cli() {
    local response
    response=$(vb_cmd "$1")
    note "> $branch $1 => $response"
    jq -e '.ok == true' <<<"$response" >/dev/null
}
aui() { python3 "$HERE/../../aui_dom.py" "$@"; }
tap() { note "> $branch DOM.click $1"; aui click "$1"; }
key() { vb_post /api/input/key "{\"key\":\"$1\"}" | jq -e '.ok == true' >/dev/null; }
lines() { wc -l <"$VB_RUN_LOG"; }
since() { tail -n "+$(( $1 + 1 ))" "$VB_RUN_LOG"; }
wait_log() {
    local offset=$1 pattern=$2 i
    for ((i=0; i<80; i++)); do
        if since "$offset" | grep -Ea "$pattern" >/dev/null; then return; fi
        sleep .25
    done
    die "本段日志未出现 $pattern"
}
wait_ui() {
    local selector=$1 pattern=$2 i value
    for ((i=0; i<40; i++)); do
        if value=$(aui text "$selector" 2>/dev/null) && grep -Eq "$pattern" <<<"$value"; then return; fi
        sleep .25
    done
    die "未看到 $selector / $pattern"
}
visible() {
    local rect x y w h
    rect=$(aui borderbox "$1" 2>/dev/null) || return 1
    read -r x y w h <<<"$rect"
    [[ -n "$h" ]] && ((w > 0 && h > 0 && x >= 0 && y >= 0 && x + w <= 854 && y + h <= 480))
}
read_ui() {
    local dir=$1 name=$2 selector=$3
    aui text "$selector" >"$dir/$name.txt"
    aui borderbox "$selector" >"$dir/$name.box"
}
frame() {
    local label=$1 page=$2 dir="$root/frames/$1" offset
    mkdir -p "$dir"
    offset=$(lines)
    cli '/worldbox view info'
    wait_log "$offset" '投影 (ORTHO|PERSPECTIVE)'
    since "$offset" | grep -Ea '投影 |视角|相机|操控' >"$dir/view.log"
    printf '%s	%s	%s
' "$(date -u +%FT%T.%NZ)" "$branch" "$((offset + 1))" >"$dir/start.tsv"
    vb_get /api/state >"$dir/state.json"
    vb_get /api/screen/ui >"$dir/screen-tree.json"
    aui targets >"$dir/dom-targets.txt"
    if [[ "$page" == detail ]]; then
        read_ui "$dir" summary '#ya-detail-summary'
        read_ui "$dir" detail-status '#ya-detail-status'
        if visible '#ya-detail-exec'; then read_ui "$dir" execute '#ya-detail-exec'; fi
    else
        read_ui "$dir" tab '#wb-tab-defense'
        aui attrs '#wb-tab-defense' >"$dir/tab.attrs"
        read_ui "$dir" scope '#wb-scope'
        read_ui "$dir" verdict '#wb-verdict'
        read_ui "$dir" evidence '#wb-evidence'
        aui borderbox '#wb-brief' >"$dir/brief.box"
        if visible '#wb-relief'; then read_ui "$dir" relief '#wb-relief'; fi
        if visible '#wb-continue'; then read_ui "$dir" continue '#wb-continue'; fi
        if visible '#wb-locateCity'; then read_ui "$dir" locate-city '#wb-locateCity'; fi
        if visible '#wb-locateArmy'; then read_ui "$dir" locate-army '#wb-locateArmy'; fi
    fi
    vb_shot "$VB_SHOT_DIR/$label.png"
    sha256sum "$VB_SHOT_DIR/$label.png" | cut -d' ' -f1 >"$dir/sha256.txt"
    printf '%s	%s
' "$(date -u +%FT%T.%NZ)" "$(lines)" >"$dir/end.tsv"
}

join_sandbox() {
    local i
    srv '/execute as @a at @s run worldbox enter'
    for ((i=0; i<60; i++)); do
        if vb_get /api/state | jq -e '.player.dimension == "worldbox:sandbox"' >/dev/null; then return; fi
        sleep .5
    done
    die '客户端未进入沙盘维度'
}
pose() {
    srv '/execute as @a at @s run tp @s 509 285 440 0 85'
    srv '/execute as @a at @s run tp @s 509 285 440 0 85'
    sleep 2
}
branch_begin() {
    branch=$1
    mkdir -p "$root/$branch"
    branch_offset=$(lines)
    note "--- $branch $world 日志起始 $((branch_offset + 1)) ---"
}
branch_end() { since "$branch_offset" >"$root/$branch/battlefield.log"; }
finish() {
    if [[ -n "${branch_offset:-}" ]]; then branch_end; fi
}
trap finish EXIT

status() {
    local offset
    offset=$(lines)
    srv '/execute as @a at @s run worldbox game status'
    wait_log "$offset" 'game status：.*RUNNING.*第 1 局'
    srv '/worldbox sim info'
    srv '/worldbox sim city list'
}
snapshot() {
    local target="$root/$branch/$1.json" offset
    offset=$(lines)
    srv '/worldbox save now'
    wait_log "$offset" 'save now：'
    python3 "$evidence" mirror "$runner_saves/$world/data/worldbox_sim.state" >"$target"
    printf '%s	%s	%s
' "$1" "$((offset + 1))" "$(lines)" >>"$root/$branch/snapshots.tsv"
}
tick() {
    local offset
    offset=$(lines)
    srv '/worldbox sim tick 1'
    wait_log "$offset" "sim tick: .*第${1}天"
}
defense() {
    if ! aui text '#wb-tab-defense' >/dev/null 2>&1; then key V; fi
    wait_ui '#wb-tab-defense' '防务|急报'
    tap '#wb-tab-defense'
    wait_ui '#wb-scope' '防务 · 第 [0-9]+ 天'
    aui attrs '#wb-tab-defense' | grep -Eq '^class=.*wb-current'
}
close_detail() {
    key ESCAPE
    wait_ui '#wb-tab-defense' '防务|急报'
}
plan() {
    local label=$1 risk
    tap '#wb-relief'
    wait_ui '#ya-plan-risk' '将中断对.*进攻'
    risk=$(aui text '#ya-plan-risk')
    tap '#ya-plan'
    wait_ui '#ya-detail-summary' '第1军回援'
    visible '#ya-detail-exec' || die '执行计划按钮未完整出现在 854×480 原图视口内'
    frame "$label" detail
    printf '%s
' "$risk" >"$root/frames/$label/risk.txt"
}
leave_world() {
    local offset
    offset=$(lines)
    call client.leaveWorld '{}'
    wait_log "$offset" '退出前存下模拟状态'
    vb_get /api/state | jq -e '.player == null' >/dev/null
}
save_digest() {
    (cd "$1"; find . -type f ! -name session.lock -print0 | sort -z | xargs -0 sha256sum | sha256sum) | cut -d' ' -f1
}
prepare_copy() {
    local target="$runner_saves/$world_prefix-$1" source="$runner_saves/$world"
    [[ "$target" != "$source" ]]
    [[ -f "$source/level.dat" && ! -e "$target" ]]
    cp -a "$source" "$target"
    printf '%s	%s
' "$1" "$(save_digest "$target")" >>"$root/saves.tsv"
}
restore() {
    world="$world_prefix-$1"
    branch_begin "$1"
    call client.enterWorld "$(jq -nc --arg world "$world" '{world:$world, isolated:true}')"
    join_sandbox
    status
    snapshot initial
    cmp -s "$root/baseline/initial.json" "$root/$branch/initial.json" || die "$branch 恢复前后战前读数不同"
    pose
    defense
}

vb_post /api/control '{"state":"ai"}' | jq -e '.ok == true' >/dev/null
branch_begin baseline
call client.createWorld "$(jq -nc --arg name "$world" '{name:$name,seed:"20261206",gamemode:"creative",worldType:"normal"}')"
join_sandbox
srv '/worldbox game rule worldSeed 20261206'
srv '/worldbox game rule wildAiPolities 3'
srv '/worldbox game rule aiCanDeclareWarOnPlayer false'
srv '/worldbox game start'
srv '/execute as @a at @s run worldbox game place 512 512'
srv '/worldbox speed 0'
status
srv '/worldbox sim city found 405 512 1 600'
srv '/worldbox sim city found 512 315 2 350'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run gamerule doWeatherCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
srv '/execute in worldbox:sandbox run weather clear'
cli '/worldbox view godpin off'
cli '/worldbox view godhover off'
cli '/worldbox view maplayer strategic'
pose
srv '/worldbox sim stance 1 2 war'
srv '/worldbox sim attack 5 2'
srv '/worldbox sim attack 6 1'
wait_log "$branch_offset" 'sim attack:.*军#1.*兵力60.*目标#2'
wait_log "$branch_offset" 'sim attack:.*军#2.*兵力35.*目标#1'
status
wait_log "$branch_offset" '【急报】.*35 兵.*197 格.*约 50 天'
snapshot initial
defense
wait_ui '#wb-tab-defense' '^急报 1$'
frame baseline-defense defense
for _ in {1..5}; do
    key ESCAPE
    key V
    defense
done
frame baseline-reopened defense
snapshot reopened
leave_world
branch_end
printf 'source	%s
' "$(save_digest "$runner_saves/$world")" >"$root/saves.tsv"
for copy in watch recall expired; do prepare_copy "$copy"; done

replay() {
    local day label state arrived=0 battle=0
    for day in {1..52}; do
        printf -v label 'day%02d' "$day"
        tick "$day"
        snapshot "$label"
        state="$root/$branch/$label.json"
        if ((day == 1)); then
            if [[ "$branch" == recall ]]; then wait_ui '#wb-evidence' '回援途中'; fi
            frame "$branch-day01" defense
        fi
        if [[ "$branch" == recall ]] && ((arrived == 0)) && jq -e '.armies["1"] | .x == 512 and .z == 512 and .target == 0 and .marching == false' "$state" >/dev/null; then
            wait_ui '#wb-evidence' '已到城驻防'
            frame recall-arrival defense
            arrived=1
        fi
        if ((battle == 0)); then
            if [[ "$branch" == recall ]]; then
                if aui text '#wb-evidence' | grep -Eq '野战|守住本次攻城'; then
                    frame recall-battle defense
                    battle=1
                fi
            elif jq -e '.cities["1"].owner != 1 or .cities["2"].owner != 2' "$state" >/dev/null; then
                frame watch-battle defense
                battle=1
            fi
        fi
    done
    status
    pose
    frame "$branch-end" defense
    srv '/execute as @a at @s run worldbox log latest 64'
    leave_world
    branch_end
}

restore watch
frame watch-defense defense
plan watch-detail
snapshot unconfirmed
close_detail
defense
snapshot closed
tap '#wb-continue'
wait_ui '#wb-evidence' '保留原进攻令，未发新令'
frame watch-kept defense
snapshot kept
replay

restore recall
frame recall-defense defense
plan recall-detail
snapshot unconfirmed
close_detail
defense
snapshot closed
plan recall-reopened-detail
tap '#ya-detail-exec'
wait_ui '#ya-detail-status' '回执 #[0-9]+.*增援城'
frame recall-confirmed detail
snapshot confirmed
if visible '#ya-detail-exec'; then
    tap '#ya-detail-exec'
    wait_ui '#ya-detail-status' '回执 #[0-9]+.*增援城|未下令|已确认|已执行|不可重复'
else
    note '原确认按钮已不可见'
fi
snapshot repeated
frame recall-repeated detail
close_detail
defense
wait_ui '#wb-evidence' '已接回援令'
frame recall-order defense
replay

restore expired
plan expired-detail
for day in {1..4}; do tick "$day"; done
snapshot before
visible '#ya-detail-exec' || die '过期支无法尝试执行原卡'
tap '#ya-detail-exec'
wait_ui '#ya-detail-status' '过期|原防务情报已失效'
frame expired-refusal detail
snapshot after
leave_world
branch_end
note '正式局三份独立回放已采集。结果由专用门禁判定。'
