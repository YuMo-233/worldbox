#!/usr/bin/env bash
# Item 403 Phase 5 云端视觉场景：圈地拖拽选框（左键按下 → 移动越阈值 → 松手确认）。
# 云端 Xvfb 没有可用的鼠标拖拽 API，因此走 /worldbox view drag area 调试口；
# 该调试口调用 SandboxInputHandler.debugAreaDrag* → 真鼠标同一条 beginGesture / dragTo / finishGesture 状态机。
# 判据在 area-drag-gate.sh，场景脚本只造状态、发命令、拍证据图。
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# [i18n] visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn）。
. "$HERE/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
REPO=$(cd "$HERE/../../../.." && pwd)
GATE_DIR="${VB_OUT_DIR:-$REPO/build/visual-item403}"
OUT="${VB_SHOT_DIR:-$REPO/docs/debug_shots/cloud-item403}"
mkdir -p "$GATE_DIR" "$OUT"
SP_RESULT="$GATE_DIR/area-drag-assertions.tsv"
# shellcheck source=sandbox-probe.sh
. "$HERE/sandbox-probe.sh"
SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-cloud-area403}"
EVI="$GATE_DIR/area-drag-evidence.txt"
CLI_EVI="$GATE_DIR/area-drag-client.log"
: >"$EVI"
: >"$CLI_EVI"
note() { echo "$*" | tee -a "$EVI"; }
LOG_FILE="$SP_LOG"
clog() {
    [ -f "$LOG_FILE" ] || return 0
    if iconv -f UTF-8 -t UTF-8 "$LOG_FILE" >/dev/null 2>&1; then
        cat "$LOG_FILE"
    else
        iconv -f GBK -t UTF-8 -c "$LOG_FILE" 2>/dev/null || cat "$LOG_FILE"
    fi
}
log_lines() { clog | wc -l; }
wait_log() {
    local mark="$1" pat="$2" limit="${3:-30}" waited=0 hit
    while [ "$waited" -lt "$limit" ]; do
        hit=$(clog | tail -n +$((mark + 1)) | grep -aE -- "$pat" | tail -1)
        if [ -n "$hit" ]; then
            printf '%s\n' "$hit"
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

echo "== Item 403 Phase 5 圈地拖拽场景（$LANG_CODE，种子 $SEED） ==" | tee -a "$EVI"
note "  客户端日志：$LOG_FILE"
sp_setup_world "$WORLD" "$SEED" || true
sp_wait_sandbox || true
# 新世界默认处于手动选点态（SetupClientState.selecting()=true），圈选会因「瞄准态或布线态」被拒。
# 用 setup three 关闭选点（栅格推 off），setup go 走完开局后再把模拟速度压回 0。
SEL_MARK=$(log_lines)
sp_srv "/worldbox setup three $SEED" >/dev/null || true
sleep 3
sp_srv '/worldbox setup go' >/dev/null || true
sleep 3
SEL_OK=0
for _ in $(seq 1 30); do
    sp_cli '/worldbox view place info' >/dev/null || true
    if clog | tail -n +$((SEL_MARK + 1)) | grep -aq '放置 选点=否'; then SEL_OK=1; break; fi
    sleep 1
done
note "  选点开关：$([ "$SEL_OK" = 1 ] && echo '放置 选点=否' || echo '没读到 选点=否')"
sp_srv '/worldbox sim speed 0' >/dev/null || true
# 低一点、向下看，保证屏幕中部的两条射线都能打到地面。
sp_srv '/execute as @a at @s run tp @s ~ ~ ~ 0 55' >/dev/null
sleep 2
sp_cli '/worldbox view force overview' >/dev/null
if sp_wait_phase OVERVIEW 30; then :; else note '  没等到 OVERVIEW'; fi
sleep 2
sp_check 00-overview "视角段=OVERVIEW" "${SP_PHASE:-?}" \
    "$([ "${SP_PHASE:-}" = OVERVIEW ] && echo PASS || echo FAIL)" ""

# 屏幕 GUI 尺寸：从脚手架的 /api/screen/state 读；读不到按 640x400 兜底。
SCREEN_JSON=$(vb_get /api/screen/state 2>/dev/null || true)
DIMS=$(SP_JSON="$SCREEN_JSON" python3 - <<'PY'
import json, os
try:
    d = json.loads(os.environ.get('SP_JSON') or '{}')
    s = d.get('result') if isinstance(d.get('result'), dict) else d
    s = s.get('screen') if isinstance(s.get('screen'), dict) else s
    w = int(float(s.get('width') or 0)); h = int(float(s.get('height') or 0))
    if w <= 0 or h <= 0: w, h = 640, 400
    print('%d %d' % (w, h))
except Exception:
    print('640 400')
PY
)
GUIW=$(printf '%s' "$DIMS" | awk '{print $1}')
GUIH=$(printf '%s' "$DIMS" | awk '{print $2}')
X0=$((GUIW * 30 / 100)); Y0=$((GUIH * 35 / 100))
X1=$((GUIW * 65 / 100)); Y1=$((GUIH * 75 / 100))
note "  GUI=${GUIW}x${GUIH} 拖框=($X0,$Y0)->($X1,$Y1)"

# 先清掉旧区域，基线读数必须是空。
sp_cli '/worldbox area clear' >/dev/null || true
MARK=$(log_lines)
sp_cli '/worldbox area info' >/dev/null || true
BASE=$(wait_log "$MARK" '圈选 读数' 20) || BASE=''
sp_check 01-baseline-clear "area=- 且 上下文=-" "${BASE:-空}" \
    "$(printf '%s' "$BASE" | grep -q 'area=-' && printf '%s' "$BASE" | grep -q '上下文=-' && echo PASS || echo FAIL)" ""

# 左键按下 → 拖过阈值 → 松手确认。
MARK2=$(log_lines)
sp_cli "/worldbox view drag area start $X0 $Y0" >/dev/null || true
START=$(wait_log "$MARK2" '圈选调试 步骤=start' 20) || START=''
sp_check 02-start-accepted "start 被接管=true" "${START:-空}" \
    "$(printf '%s' "$START" | grep -q '被接管=true' && echo PASS || echo FAIL)" ""

sp_cli "/worldbox view drag area move $X1 $Y1" >/dev/null || true
BEGIN=$(wait_log "$MARK2" '圈选 开始 屏幕=' 20) || BEGIN=''
sp_check 03-drag-begin "越过阈值出现「圈选 开始」" "${BEGIN:-空}" \
    "$([ -n "$BEGIN" ] && echo PASS || echo FAIL)" ""
sleep 1
vb_shot "$OUT/01-area-drag-preview.png" || true
SHOT_SIZE=$(wc -c <"$OUT/01-area-drag-preview.png" 2>/dev/null || echo 0)
sp_check 04-preview-shot "预览截图存在且 >2000 字节" "${SHOT_SIZE} 字节" \
    "$([ "${SHOT_SIZE:-0}" -gt 2000 ] && echo PASS || echo FAIL)" "$OUT/01-area-drag-preview.png"

sp_cli "/worldbox view drag area end $X1 $Y1" >/dev/null || true
FINISH=$(wait_log "$MARK2" '圈选 完成 屏幕=' 20) || FINISH=''
ENDDBG=$(wait_log "$MARK2" '圈选调试 步骤=end' 20) || ENDDBG=''
sp_check 05-finish-log "松手出现「圈选 完成」" "${FINISH:-空}" \
    "$([ -n "$FINISH" ] && echo PASS || echo FAIL)" ""
sp_check 12-end-change "end 调试行报告前后变化=是" "${ENDDBG:-空}" \
    "$(printf '%s' "$ENDDBG" | grep -q '前后变化=是' && echo PASS || echo FAIL)" ""

MARK3=$(log_lines)
sp_cli '/worldbox area info' >/dev/null || true
INFO=$(wait_log "$MARK3" '圈选 读数' 20) || INFO=''
note "  FINISH=$FINISH"
note "  INFO=$INFO"
PARSED=$(FINISH="$FINISH" INFO="$INFO" python3 - <<'PY'
import os, re, shlex
fin = os.environ.get('FINISH', '')
info = os.environ.get('INFO', '')
m = re.search(r'区域=\((-?\d+),(-?\d+)\)-\((-?\d+),(-?\d+)\) 尺寸=(\d+)x(\d+)', fin)
i = re.search(r'area=\((-?\d+),(-?\d+)\)-\((-?\d+),(-?\d+)\) 尺寸=(\d+)x(\d+)', info)
if m:
    x0, z0, x1, z1, w, h = map(int, m.groups())
    area = '(%d,%d)-(%d,%d)' % (x0, z0, x1, z1)
    box_ok = (x0 <= x1 and z0 <= z1 and w == x1 - x0 + 1 and h == z1 - z0 + 1)
    print('F_AREA=%s' % shlex.quote(area))
    print('F_SIZE=%dx%d' % (w, h))
    print('F_BOX_OK=%s' % ('true' if box_ok else 'false'))
else:
    print('F_AREA='); print('F_SIZE='); print('F_BOX_OK=false')
ctx_ok = ('上下文="' in fin) and ('玩家刚圈了一片地：(' in fin)
print('F_CTX_OK=%s' % ('true' if ctx_ok else 'false'))
if i:
    a = '(%d,%d)-(%d,%d)' % tuple(map(int, i.groups()[:4]))
    print('I_AREA=%s' % shlex.quote(a))
    print('I_SIZE=%sx%s' % (i.group(5), i.group(6)))
    print('I_MATCH=%s' % ('true' if (m and a == area and i.group(5) == str(w) and i.group(6) == str(h)) else 'false'))
    print('I_CTX_OK=%s' % ('true' if ('上下文="' in info and '玩家刚圈了一片地：(' in info) else 'false'))
else:
    print('I_AREA='); print('I_SIZE='); print('I_MATCH=false'); print('I_CTX_OK=false')
PY
)
eval "$PARSED"
sp_check 06-finish-box "完成日志尺寸=归一区域宽高" "区域=${F_AREA:-空} 尺寸=${F_SIZE:-空}" \
    "$([ "${F_BOX_OK:-false}" = true ] && echo PASS || echo FAIL)" ""
sp_check 07-info-matches "area info 与完成日志区域/尺寸一致" "${I_AREA:-空} ${I_SIZE:-空}" \
    "$([ "${I_MATCH:-false}" = true ] && echo PASS || echo FAIL)" ""
sp_check 08-context "完成与读数上下文含「玩家刚圈了一片地」" "F=${F_CTX_OK:-false} I=${I_CTX_OK:-false}" \
    "$([ "${F_CTX_OK:-false}" = true ] && [ "${I_CTX_OK:-false}" = true ] && echo PASS || echo FAIL)" ""

# 取消路径：再起一次拖框，取消后区域读数必须不变、且不应再写一条完成日志。
MARK4=$(log_lines)
sp_cli "/worldbox view drag area start $((X0 + 5)) $((Y0 + 5))" >/dev/null || true
wait_log "$MARK4" '圈选调试 步骤=start' 10 >/dev/null || true
sp_cli "/worldbox view drag area move $((X1 - 5)) $((Y1 - 5))" >/dev/null || true
wait_log "$MARK4" '圈选 开始 屏幕=' 10 >/dev/null || true
sp_cli '/worldbox view drag area cancel' >/dev/null || true
CANCEL=$(wait_log "$MARK4" '圈选 取消 原因=调试取消' 20) || CANCEL=''
sp_check 09-cancel-log "取消出现「圈选 取消 原因=调试取消」" "${CANCEL:-空}" \
    "$([ -n "$CANCEL" ] && echo PASS || echo FAIL)" ""
MARK5=$(log_lines)
sp_cli '/worldbox area info' >/dev/null || true
INFO2=$(wait_log "$MARK5" '圈选 读数' 20) || INFO2=''
AREA2=$(printf '%s' "$INFO2" | sed -nE 's/.*area=(\(-?[0-9]+,-?[0-9]+\)-\(-?[0-9]+,-?[0-9]+\)).*/\1/p')
sp_check 10-cancel-keeps-area "取消后 area info 仍为原区域" "${AREA2:-空}（原 ${F_AREA:-空}）" \
    "$([ -n "$AREA2" ] && [ "$AREA2" = "${F_AREA:-}" ] && echo PASS || echo FAIL)" ""
AFTER_CANCEL=$(clog | tail -n +$((MARK4 + 1)) | grep -aE '圈选 完成 屏幕=' | wc -l | tr -d ' ')
sp_check 11-cancel-no-write "取消区间内没有新的「圈选 完成」" "${AFTER_CANCEL:-0} 条" \
    "$([ "${AFTER_CANCEL:-0}" -eq 0 ] && echo PASS || echo FAIL)" ""

note "  CANCEL=$CANCEL"
note "  INFO2=$INFO2"
clog | grep -aE '\[worldbox\].*(圈选|操控 视角段)' > "$CLI_EVI" || true
{
    echo "scene=worldbox/area-drag"
    echo "lang=$LANG_CODE"
    echo "seed=$SEED"
    echo "gui=${GUIW}x${GUIH}"
    echo "drag=($X0,$Y0)->($X1,$Y1)"
    echo "finish=$FINISH"
    echo "info=$INFO"
    echo "info_after_cancel=$INFO2"
    echo "cancel=$CANCEL"
    echo "shot=$OUT/01-area-drag-preview.png bytes=${SHOT_SIZE}"
} >>"$EVI"
sp_summary
exit 0
