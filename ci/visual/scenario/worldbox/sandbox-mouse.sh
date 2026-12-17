#!/usr/bin/env bash
# Item 146 云端结构性读数：俯瞰 ⇄ 近景切换时的鼠标交接。
#
# 验的是 master「鼠标交接」（MouseHandoff）：段切换那一帧各发一次 RELEASE_ONCE / GRAB_ONCE，
# 切换帧之外一个光标写操作都不发（不轮询）。云端没有真鼠标手感，所以**只验结构**：
#   * 段切换后 /api/state 的 screen.mouseGrabbed（脚手架读数）+ 模组「操控 鼠标grab=」两边对得上；
#   * run/logs/latest.log 里「[worldbox] 鼠标交接 段=A→B 动作=X」的条数：
#     每次切换恰好 1 条，等 6 秒不增（没有每帧重试）。
# 切段走**改相机高度**（服务端 tp）让状态机自己切，不用 /worldbox view force。
#
# 输出：$VB_OUT_DIR/mouse-assertions.tsv（判据脚本 sandbox-mouse-gate.sh 读同一份）
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
SP_RESULT="${VB_OUT_DIR:-build/cloud-sandbox}/mouse-assertions.tsv"
# shellcheck source=sandbox-probe.sh
. "$HERE/sandbox-probe.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-cloud-mouse146}"
HANDOFF='鼠标交接'

sp_key() { vb_call client.key "{\"key\":\"$1\"}"; }

# 环境读数（不算门禁红绿，只解释为什么某个 grab 读数长这样）
sp_note() {
    printf '%s\t-\t%s\tINFO\t%s\n' "$1" "$2" "${3:-}" >>"$SP_RESULT"
    printf '  [INFO] %s：%s%s\n' "$1" "$2" "${3:+（$3）}"
}

echo "== Item 146：俯瞰 ⇄ 近景 鼠标交接（云端结构读数） =="
sp_setup_world "$WORLD" "$SEED" || true

echo
echo "== 起点：进沙盘（默认近景段） =="
if ! sp_info; then
    sp_check 00-view-info "view info 可读" "读不到" FAIL "客户端没响应，后面全是未判定"
    sp_summary
    exit 0
fi
sp_state || sp_check 00-state "/api/state 可读" "读不到" FAIL "脚手架状态接口没回"
sp_anchor
sp_show
sp_check 00-sandbox "dimension=worldbox:sandbox" "$ST_DIM" \
    "$([ "$ST_DIM" = worldbox:sandbox ] && echo PASS || echo FAIL)" "后面所有读数都以在沙盘里为前提"
sp_note 01-window "$SP_ACTIVE" "投影行的 active=；false 表示 Xvfb 下窗口没焦点，vanilla grabMouse 会被 isWindowActive 挡掉（环境差异，不是交接逻辑）"
sp_note 02-sea-level "$SP_SEA" "海平面由「相机高度-离海平面」反推，用于按高度切段"
START_GRABBED="$ST_GRABBED"
sp_note 03-start-grab "$START_GRABBED" "进沙盘时的 grab（true 则第一次升段必须补一次 RELEASE_ONCE）"

MARK=$(sp_log_lines)
echo "  日志起点行号 $MARK（$SP_LOG）"

# ---------------------------------------------------------------- 第一轮：升段
echo
echo "== 第一轮：抬到离海平面 200 格 → 应自动进 OVERVIEW =="
sp_tp_height 200 0 90
if sp_wait_phase OVERVIEW 60; then
    sp_check 10-phase-overview "视角段=OVERVIEW" "$SP_PHASE" PASS "$SP_PROJ_RAW"
else
    sp_check 10-phase-overview "视角段=OVERVIEW" "${SP_PHASE:-读不到}" FAIL "抬到 sea+200 后 60s 没切段"
fi
sp_state
sp_show
sp_check 11-grab-overview "mouseGrabbed=false（脱离光标）" "$ST_GRABBED（模组 $SP_GRAB）" \
    "$([ "$ST_GRABBED" = false ] && echo PASS || echo FAIL)" "俯瞰段光标归系统"
REL1=$(sp_count "$MARK" "动作=RELEASE_ONCE")
GRB1=$(sp_count "$MARK" "动作=GRAB_ONCE")
if [ "$START_GRABBED" = true ]; then
    sp_check 12-release-once "RELEASE_ONCE 恰好 1 次" "$REL1 次" \
        "$([ "$REL1" = 1 ] && echo PASS || echo FAIL)" "切换帧发一次，不重试"
else
    sp_check 12-release-once "RELEASE_ONCE 恰好 0 次（起点没抓着，无需放）" "$REL1 次" \
        "$([ "$REL1" = 0 ] && echo PASS || echo FAIL)" "起点 grab=$START_GRABBED"
fi
sp_check 13-no-grab-while-overview "GRAB_ONCE 0 次" "$GRB1 次" \
    "$([ "$GRB1" = 0 ] && echo PASS || echo FAIL)" "俯瞰段不许抓光标"
sleep 6
REL1B=$(sp_count "$MARK" "动作=RELEASE_ONCE")
sp_check 14-no-poll-release "6s 后 RELEASE_ONCE 不再增加" "$REL1 → $REL1B" \
    "$([ "$REL1B" = "$REL1" ] && echo PASS || echo FAIL)" "不在切换帧之外轮询"

# ---------------------------------------------------------------- 第一轮：降段
echo
echo "== 第一轮：降到离海平面 20 格 → 应自动回 NEAR =="
sp_tp_height 20 0 20
if sp_wait_phase NEAR 60; then
    sp_check 20-phase-near "视角段=NEAR" "$SP_PHASE" PASS "$SP_PROJ_RAW"
else
    sp_check 20-phase-near "视角段=NEAR" "${SP_PHASE:-读不到}" FAIL "降到 sea+20 后 60s 没切段"
fi
sp_state
sp_show
sp_check 21-grab-near "mouseGrabbed=true（交还原版）" "$ST_GRABBED（模组 $SP_GRAB）" \
    "$([ "$ST_GRABBED" = true ] && echo PASS || echo FAIL)" "近景段抓回光标"
GRB2=$(sp_count "$MARK" "动作=GRAB_ONCE")
sp_check 22-grab-once "GRAB_ONCE 累计恰好 1 次" "$GRB2 次" \
    "$([ "$GRB2" = 1 ] && echo PASS || echo FAIL)" "overview→near 补一次 grab"
sleep 6
GRB2B=$(sp_count "$MARK" "动作=GRAB_ONCE")
sp_check 23-no-poll-grab "6s 后 GRAB_ONCE 不再增加" "$GRB2 → $GRB2B" \
    "$([ "$GRB2B" = "$GRB2" ] && echo PASS || echo FAIL)" "近景段其余时间一个光标写操作都不发"

# ---------------------------------------------------------------- 第二轮反向
echo
echo "== 第二轮：再升再降（各只该多一次动作） =="
sp_tp_height 200 0 90
if sp_wait_phase OVERVIEW 60; then
    sp_check 30-phase-overview-2 "视角段=OVERVIEW" "$SP_PHASE" PASS ""
else
    sp_check 30-phase-overview-2 "视角段=OVERVIEW" "${SP_PHASE:-读不到}" FAIL ""
fi
sp_state
REL2=$(sp_count "$MARK" "动作=RELEASE_ONCE")
GRB2C=$(sp_count "$MARK" "动作=GRAB_ONCE")
sp_check 31-grab-overview-2 "mouseGrabbed=false" "$ST_GRABBED（模组 $SP_GRAB）" \
    "$([ "$ST_GRABBED" = false ] && echo PASS || echo FAIL)" ""
sp_check 32-release-twice "RELEASE_ONCE 累计 $((REL1 + 1)) 次" "$REL2 次" \
    "$([ "$REL2" = "$((REL1 + 1))" ] && echo PASS || echo FAIL)" "第二次切段仍只加一次"
sp_check 33-grab-unchanged "GRAB_ONCE 仍是 $GRB2 次" "$GRB2C 次" \
    "$([ "$GRB2C" = "$GRB2" ] && echo PASS || echo FAIL)" ""

sp_tp_height 20 0 20
if sp_wait_phase NEAR 60; then
    sp_check 40-phase-near-2 "视角段=NEAR" "$SP_PHASE" PASS ""
else
    sp_check 40-phase-near-2 "视角段=NEAR" "${SP_PHASE:-读不到}" FAIL ""
fi
sp_state
GRB3=$(sp_count "$MARK" "动作=GRAB_ONCE")
REL3=$(sp_count "$MARK" "动作=RELEASE_ONCE")
sp_check 41-grab-near-2 "mouseGrabbed=true" "$ST_GRABBED（模组 $SP_GRAB）" \
    "$([ "$ST_GRABBED" = true ] && echo PASS || echo FAIL)" ""
sp_check 42-grab-seconds-2 "GRAB_ONCE 累计 $((GRB2 + 1)) 次" "$GRB3 次" \
    "$([ "$GRB3" = "$((GRB2 + 1))" ] && echo PASS || echo FAIL)" ""
sp_check 43-release-unchanged "RELEASE_ONCE 仍是 $REL2 次" "$REL3 次" \
    "$([ "$REL3" = "$REL2" ] && echo PASS || echo FAIL)" ""

# ---------------------------------------------------------------- 开界面再关
echo
echo "== 第三轮：近景段开界面再关，沙盘不许抢回光标 =="
sp_state
if [ "$ST_SCREEN" != null ]; then
    echo "  起手先关掉遗留界面：$ST_SCREEN"
    sp_key ESCAPE
    sleep 2
    sp_state
fi
sp_note 50-before-screen "screen=$ST_SCREEN grab=$ST_GRABBED" "开界面前的读数"
MARK2=$(sp_log_lines)

# E 在有些分段（旁观/创造）会被界面自己吃掉，兜底按 T 开聊天框；哪个开出来在断言里写明。
OPENED=''
for key in E T; do
    sp_key "$key"
    sleep 2
    sp_state
    if [ "$ST_SCREEN" != null ]; then
        OPENED="$key ($ST_SCREEN)"
        break
    fi
done
if [ -n "$OPENED" ]; then
    sp_check 51-screen-opened "开着任意界面" "$OPENED（grab=$ST_GRABBED）" PASS "按 E 开不出来时退到 T"
else
    sp_check 51-screen-opened "开着任意界面" "E/T 都没开出界面" FAIL "按键注入在云端没生效"
fi
sp_key ESCAPE
sleep 2
sp_state
sp_check 52-screen-closed "screen=null" "$ST_SCREEN" "$([ "$ST_SCREEN" = null ] && echo PASS || echo FAIL)" ""
sp_check 53-grab-after-close "mouseGrabbed=true（原版 setScreen(null) 抓回）" "$ST_GRABBED（模组 $SP_GRAB）" \
    "$([ "$ST_GRABBED" = true ] && echo PASS || echo FAIL)" "关闭界面后由原版抓回，不是沙盘"
sleep 5
sp_info
sp_state
sp_check 54-phase-still-near "视角段仍 NEAR" "$SP_PHASE" \
    "$([ "$SP_PHASE" = NEAR ] && echo PASS || echo FAIL)" "开界面不影响段"
ADD=$(sp_count "$MARK2" "$HANDOFF")
sp_check 55-no-handoff-on-screen "开/关界面期间交接动作 0 次" "$ADD 次" \
    "$([ "$ADD" = 0 ] && echo PASS || echo FAIL)" "界面期间光标归界面，沙盘不插手"

echo
echo "== 交接日志原文（本轮全部） =="
sp_since "$MARK" | grep -a "$HANDOFF" || echo "  （一条都没有）"
echo
echo "== view info 原文（最后一次） =="
printf '  %s\n  %s\n' "$SP_CTRL_RAW" "$SP_PROJ_RAW"

sp_summary
exit 0
