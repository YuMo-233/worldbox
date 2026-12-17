#!/usr/bin/env bash
# Item 138 云端读数：右键拖 200 物理像素 → 相机 XZ 位移。
#
# 走模组自己的拖拽取证口 `/worldbox view drag gesture right 200 0`（客户端指令）：
# 它调 SandboxInputHandler.debugGesture，也就是真鼠标按键进 GLFW 之后走的**同一条状态机**
# （按下 → dragTo → 松开）。云端没有真鼠标，但这口子不需要真鼠标，所以读数与真机等价。
#
# 预期 318.6 格的前提是「正交半高 ≈ 382.35 格」：
#   worldPerPixel = 2 × halfHeight / 屏幕高度像素(480) = 1.5931
#   halfHeight    = (相机高度 − 海平面) × tan(fov/2)
# 云端 fov 与真机不同（options fov:0 → 70°），所以先按读到的活 fov 反解相机高度，
# 迭代到 halfHeight 落在 382.344±0.5，再看 200×worldPerPixel 是不是 318.6。
# 这一手只改**机位**，不改任何判据常量。
#
# 输出：$VB_OUT_DIR/drag-assertions.tsv
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
SP_RESULT="${VB_OUT_DIR:-build/cloud-sandbox}/drag-assertions.tsv"
# shellcheck source=sandbox-probe.sh
. "$HERE/sandbox-probe.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-cloud-drag138}"
TARGET_HALF=382.344   # 真机 baseline（docs/reports/item114-sandbox-controls-v2.md:112、SandboxDragButtonsTest）
TARGET_WPP=1.5931
TARGET_MOVE=318.62
TOL_PCT=2             # 位移容差 ±2%（TASK 书）

sp_note() {
    printf '%s\t-\t%s\tINFO\t%s\n' "$1" "$2" "${3:-}" >>"$SP_RESULT"
    printf '  [INFO] %s：%s%s\n' "$1" "$2" "${3:+（$3）}"
}

num() {
    case "$1" in
        '' | *[!0-9.eE+-]*) echo nan ;;
        *) awk -v v="$1" 'BEGIN{printf "%.6f", v}' ;;
    esac
}
fabs() { awk -v a="$1" -v b="$2" 'BEGIN{ d=a-b; if (d<0) d=-d; printf "%.6f", d }'; }
tan_deg() { awk -v f="$1" 'BEGIN{ r=f*3.14159265358979/360; printf "%.6f", sin(r)/cos(r) }'; }

echo "== Item 138：右键拖 200px → 相机 XZ 位移（云端） =="
sp_setup_world "$WORLD" "$SEED" || true

echo
echo "== 0) 起点读数 =="
if ! sp_info; then
    sp_check 00-view-info "view info 可读" "读不到" FAIL "客户端没响应"
    sp_summary
    exit 0
fi
sp_state || sp_check 00-state "/api/state 可读" "读不到" FAIL "脚手架状态接口没回"
sp_anchor
sp_show
sp_check 00-sandbox "dimension=worldbox:sandbox" "$ST_DIM" \
    "$([ "$ST_DIM" = worldbox:sandbox ] && echo PASS || echo FAIL)" ""
sp_note 01-env "fov=$SP_FOV active=$SP_ACTIVE sea=$SP_SEA" "云端活 fov 与真机 77° 不同，靠它反解机位"
sp_note 02-cursor "$(vb_call client.cursor 2>/dev/null | head -c 200)" "脚手架光标快照（只读），看 grabbed 字段"

# ---------------------------------------------------------------- 摆机位
echo
echo "== 1) 抬到「正交半高 ≈ $TARGET_HALF 格」的机位（俯瞰段） =="
REL=$(awk -v f="$SP_FOV" -v h="$TARGET_HALF" 'BEGIN{
    r=f*3.14159265358979/360; t=sin(r)/cos(r);
    if (t <= 0) { print 546.05 } else { printf "%.3f", h/t } }')
echo "  按 fov=$SP_FOV 反解：离海平面 $REL 格（海平面 $SP_SEA）"
for i in 1 2 3 4; do
    sp_tp_height "$REL" 0 90
    sleep 2
    if ! sp_info; then echo "  view info 第 $i 轮没回" >&2; continue; fi
    HH=$(num "${SP_HALF:-nan}")
    echo "  第 $i 轮：离海平面 $REL → halfHeight=$SP_HALF fov=$SP_FOV 视角段=$SP_PHASE"
    OK=$(awk -v a="$HH" -v b="$TARGET_HALF" 'BEGIN{ d=a-b; if (d<0) d=-d; print (d<=0.5)?1:0 }')
    [ "$OK" = 1 ] && break
    REL=$(awk -v r="$REL" -v a="$HH" -v b="$TARGET_HALF" 'BEGIN{ if (a<=0) print r; else printf "%.3f", r*b/a }')
done
if sp_wait_phase OVERVIEW 60; then
    sp_check 10-phase-overview "视角段=OVERVIEW（右拖只在俯瞰段被接管）" "$SP_PHASE" PASS "$SP_PROJ_RAW"
else
    sp_check 10-phase-overview "视角段=OVERVIEW" "${SP_PHASE:-读不到}" FAIL "抬到半高机位后没进俯瞰段"
fi
sleep 1
DH=$(fabs "${SP_HALF:-nan}" "$TARGET_HALF")
sp_check 11-half-height "|halfHeight-$TARGET_HALF| ≤ 0.5" "$SP_HALF（差 $DH）" \
    "$(awk -v d="$DH" 'BEGIN{print (d<=0.5)?"PASS":"FAIL"}')" "机位前提，不是产品判据"
sp_state
BEFORE_X="$ST_X"
BEFORE_Z="$ST_Z"
sp_show

# ---------------------------------------------------------------- 右键拖
echo
echo "== 2) 右键拖 200px =="
MARK=$(sp_log_lines)
vb_cmd '/worldbox view drag gesture right 200 0' >/dev/null 2>&1
GEST=$(sp_wait_line "$MARK" '\[worldbox\] 拖拽手势 side=right' 30) || GEST=''
if [ -z "$GEST" ]; then
    sp_check 12-gesture-log "日志出现「拖拽手势 side=right」" "没有" FAIL "命令没跑到 SandboxInputHandler"
else
    printf '  原文：%s\n' "$GEST"
    G=$(DG="$GEST" python3 - <<'PY'
import os
import re

t = os.environ.get("DG", "")
tail = t.split("相机XZ ", 1)[1] if "相机XZ " in t else ""


def g(pat, s, d="?"):
    m = re.search(pat, s)
    return m.group(1) if m else d


rows = {
    "G_TAKEN": g(r"被接管=(\w+)", t),
    "G_BX": g(r"^\((-?[\d.]+),", tail),
    "G_BZ": g(r"^\(-?[\d.]+,(-?[\d.]+)\)", tail),
    "G_AX": g(r"→\((-?[\d.]+),", tail),
    "G_AZ": g(r"→\(-?[\d.]+,(-?[\d.]+)\)", tail),
    "G_DX": g(r"位移=\((-?[\d.]+),", tail),
    "G_DZ": g(r"位移=\(-?[\d.]+,(-?[\d.]+)\)", tail),
}
for k, v in rows.items():
    print("%s=%s" % (k, v))
PY
)
    eval "$G"
    sp_check 12-taken "被接管=true" "$G_TAKEN" "$([ "$G_TAKEN" = true ] && echo PASS || echo FAIL)" "右键在俯瞰段该平移相机"
    DIST=$(awk -v a="$G_DX" -v b="$G_DZ" 'BEGIN{ printf "%.3f", sqrt(a*a+b*b) }')
    LIMIT=$(awk -v m="$TARGET_MOVE" -v p="$TOL_PCT" 'BEGIN{ printf "%.3f", m*p/100 }')
    DIFF=$(awk -v a="$DIST" -v b="$TARGET_MOVE" 'BEGIN{ d=a-b; if (d<0) d=-d; printf "%.3f", d }')
    sp_check 13-displacement "相机XZ 位移 $TARGET_MOVE ± $TOL_PCT%（±$LIMIT）" "$DIST（差 $DIFF，位移=($G_DX,$G_DZ)）" \
        "$(awk -v d="$DIFF" -v l="$LIMIT" 'BEGIN{print (d<=l)?"PASS":"FAIL"}')" "真机 baseline 318.62 = 200px × 1.5931"
    sp_check 14-before-coords "拖前 XZ 与 /api/state 一致" "手势 ($G_BX,$G_BZ) / state ($BEFORE_X,$BEFORE_Z)" \
        "$(awk -v a="$G_BX" -v b="$BEFORE_X" -v c="$G_BZ" -v d="$BEFORE_Z" \
            'BEGIN{ e1=a-b; if(e1<0)e1=-e1; e2=c-d; if(e2<0)e2=-e2; printf "%.3f\n", e1+e2 }' | \
            awk '{print ($1<=0.05)?"PASS":"FAIL"}')" "两条读数互相印证"
    PAN=$(sp_wait_line "$MARK" '\[worldbox\] 拖拽平移 dx=200' 10) || PAN=''
    if [ -z "$PAN" ]; then
        sp_check 15-pan-log "日志出现「拖拽平移 dx=200.0」" "没有" FAIL "被接管了却没走 panPixels？"
    else
        printf '  原文：%s\n' "$PAN"
        P=$(DP="$PAN" python3 - <<'PY'
import os
import re

t = os.environ.get("DP", "")


def g(pat, d="?"):
    m = re.search(pat, t)
    return m.group(1) if m else d


rows = {
    "P_WPP": g(r"worldPerPixel=(-?[\d.]+)"),
    "P_HALF": g(r"半高=(-?[\d.]+)"),
    "P_FOV": g(r"fov=([\d.]+)"),
    "P_X": g(r"相机XZ=\((-?[\d.]+),"),
    "P_Z": g(r"相机XZ=\(-?[\d.]+,(-?[\d.]+)\)"),
}
for k, v in rows.items():
    print("%s=%s" % (k, v))
PY
)
        eval "$P"
        DWP=$(fabs "$P_WPP" "$TARGET_WPP")
        sp_check 15b-world-per-pixel "worldPerPixel ≈ $TARGET_WPP（差 ≤0.002）" "$P_WPP（差 $DWP，半高=$P_HALF fov=$P_FOV）" \
            "$(awk -v d="$DWP" 'BEGIN{print (d<=0.002)?"PASS":"FAIL"}')" "真机读数 1.5931"
        sp_state
        DSTATE=$(awk -v a="$P_X" -v b="$ST_X" -v c="$P_Z" -v d="$ST_Z" \
            'BEGIN{ e1=a-b; if(e1<0)e1=-e1; e2=c-d; if(e2<0)e2=-e2; printf "%.3f\n", e1+e2 }')
        sp_check 16-after-coords "拖后 XZ 与 /api/state 一致" "手势 ($P_X,$P_Z) / state ($ST_X,$ST_Z)（差 $DSTATE）" \
            "$(awk -v d="$DSTATE" 'BEGIN{print (d<=0.05)?"PASS":"FAIL"}')" ""
    fi
fi

# ---------------------------------------------------------------- 左键对照组
echo
echo "== 3) 左键拖 200px（对照组：不该被接管、相机不许动） =="
MARK2=$(sp_log_lines)
sp_state
LX0="$ST_X"
LZ0="$ST_Z"
vb_cmd '/worldbox view drag gesture left 200 0' >/dev/null 2>&1
GEST2=$(sp_wait_line "$MARK2" '\[worldbox\] 拖拽手势 side=left' 30) || GEST2=''
if [ -z "$GEST2" ]; then
    sp_check 20-left-log "日志出现「拖拽手势 side=left」" "没有" FAIL ""
else
    printf '  原文：%s\n' "$GEST2"
    LT=$(DG="$GEST2" python3 - <<'PY'
import os
import re

t = os.environ.get("DG", "")
tail = t.split("相机XZ ", 1)[1] if "相机XZ " in t else ""


def g(pat, s, d="?"):
    m = re.search(pat, s)
    return m.group(1) if m else d


rows = {
    "L_TAKEN": g(r"被接管=(\w+)", t),
    "L_DX": g(r"位移=\((-?[\d.]+),", tail),
    "L_DZ": g(r"位移=\(-?[\d.]+,(-?[\d.]+)\)", tail),
}
for k, v in rows.items():
    print("%s=%s" % (k, v))
PY
)
    eval "$LT"
    sp_check 20-left-not-taken "被接管=false" "$L_TAKEN" "$([ "$L_TAKEN" = false ] && echo PASS || echo FAIL)" "左键不归平移管（ADR 0021）"
    LD=$(awk -v a="$L_DX" -v b="$L_DZ" 'BEGIN{ printf "%.3f", sqrt(a*a+b*b) }')
    sp_check 21-left-no-move "相机位移 0（≤0.01）" "$LD" \
        "$(awk -v d="$LD" 'BEGIN{print (d<=0.01)?"PASS":"FAIL"}')" ""
fi
sp_state
LN=$(awk -v a="$LX0" -v b="$LZ0" -v c="$ST_X" -v d="$ST_Z" \
    'BEGIN{ printf "%.3f", sqrt((c-a)*(c-a)+(d-b)*(d-b)) }')
sp_check 22-left-state-still "state XZ 不动（≤0.01）" "($LX0,$LZ0)→($ST_X,$ST_Z) 位移 $LN" \
    "$(awk -v d="$LN" 'BEGIN{print (d<=0.01)?"PASS":"FAIL"}')" ""

echo
echo "== 4) 机位回位（收尾读数） =="
sp_info && sp_show
sp_summary
exit 0