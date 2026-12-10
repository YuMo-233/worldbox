#!/usr/bin/env bash
# item 188 **改前基线**（before 分支）的判据：只证「没有衰减」这一条。
#
# 为什么单独一份：before 分支的产品代码停在主线起点——没有头像、没有皇冠角标、没有军旗、
# 没有淡出。拿 after 的判据去跑它，必然三项全红（"头像区没有皮肤头" / "头像右边没有军旗" /
# "越远越淡趋势不成立"）。那不是产品缺陷，是「改前本来就没有这个功能」，
# 所以 before 有**自己的期望值**，别让 before 去满足 after 的判据（2026-12-10 踩过）。
#
# before 只判两件事：
#   1. 牌还在、且是老样子：单行、王国色文字（工具：tools/item188_plate_readings.py，
#      只出 `--require --require-line --require-kingdom`，不点头像/皇冠/军旗）；
#   2. 三档齐平：01-near / 03-mid / 04-far / 05-ortho 的牌身开/关混合比例差不多相等
#      （工具：tools/item188_fade_ratio.py --expect flat）。同时要求 after 的淡出判据
#      在这份产物上**不成立**——否则这条对照没意义。
#
# 不判的项（都有理由，别加回来）：
#   * 诊断行对账（tools/item188_diag_readings.py）：改前客户端 jar 的诊断行里没有
#     「淡化 / 模式 / 正交权重」字段，读它只会全红「客户端 jar 是旧的」；
#   * 头像 / 皇冠角标 / 军旗：改前没有这些像素。
#
# 环境与 after 那份一致：VB_OUT_DIR（输出根）、VB_SHOT_DIR（截图落地目录）、GITHUB_STEP_SUMMARY。
set +e

mkdir -p "${VB_OUT_DIR}"

OUT="${VB_OUT_DIR}/item188-gate-before.txt"
: >"$OUT"
code=0
READINGS=tools/item188_plate_readings.py
SHOTS="${VB_SHOT_DIR:-${VB_OUT_DIR}/shots}"
DIAG_TSV="${SHOTS}/item188-diag.tsv"

echo "== 装判据依赖（numpy / pillow） ==" | tee -a "$OUT"
if [ "${VB_SKIP_PIP:-0}" = "1" ]; then
    echo "【跳过】VB_SKIP_PIP=1，不装包" >>"$OUT"
else
    python3 -m pip install --quiet --disable-pip-version-check \
        'numpy==2.5.5' 'pillow==13.0.0' >>"$OUT" 2>&1 \
        || echo '【警告】pip 装包有失败，继续' | tee -a "$OUT"
fi

if [ ! -f "$DIAG_TSV" ]; then
    echo "【红】没有 $DIAG_TSV（场景脚本没跑？）" | tee -a "$OUT"
    cat "$OUT"
    exit 1
fi

box() {  # box <帧名> <城|军> <首|普通> → 打印 "x,y,w,h"；找不到退出 1
    python3 - "$DIAG_TSV" "$1" "$2" "$3" <<'PY'
import re, sys
path, frame, kind, cap = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]
pat = re.compile(r"#(\d+) (城|军) (-?\d+)/(-?\d+) (\d+)x(\d+)( 首)?")
try:
    lines = open(path, encoding="utf-8", errors="replace").read().splitlines()
except OSError:
    sys.exit(1)
best = None
for line in lines:
    name, _, diag = line.partition("\t")
    if name != frame:
        continue
    for m in pat.finditer(diag):
        if m.group(2) != kind:
            continue
        if (cap == "首") != bool(m.group(7)):
            continue
        w, h = int(m.group(5)), int(m.group(6))
        if best is None or w * h > best[0]:
            best = (w * h, "%s,%s,%s,%s" % (m.group(3), m.group(4), w, h))
if best is None:
    sys.exit(1)
print(best[1])
PY
}

gui_scale() {  # gui_scale <帧名> → 诊断行里的 `GUI×N`；读不到回 1
    python3 - "$DIAG_TSV" "$1" <<'PY'
import re, sys
path, frame = sys.argv[1], sys.argv[2]
pat = re.compile(r"GUI×(\d+)")
try:
    lines = open(path, encoding="utf-8", errors="replace").read().splitlines()
except OSError:
    sys.exit(1)
for line in lines:
    name, _, diag = line.partition("\t")
    if name != frame:
        continue
    m = pat.search(diag)
    print(m.group(1) if m else 1)
    sys.exit(0)
sys.exit(1)
PY
}

judge_plate() {  # judge_plate <标签> <帧名> <box 或 ->
    local label="$1" frame="$2" b="$3"
    local on="${SHOTS}/${frame}-on.png" off="${SHOTS}/${frame}-off.png"
    echo "--- $label（$frame）---" >>"$OUT"
    if [ ! -f "$on" ] || [ ! -f "$off" ]; then
        echo "【红】缺对照组 ${frame}-on.png / -off.png" >>"$OUT"
        code=1
        return
    fi
    local args=("$on" --off "$off" --require --require-line --require-kingdom)
    if [ -n "$b" ] && [ "$b" != "-" ]; then
        args+=(--box "$b" --gui-scale "$(gui_scale "$frame")")
        echo "  牌面矩形（诊断行的 GUI 像素）：${b}　GUI×$(gui_scale "$frame")" >>"$OUT"
    fi
    python3 "$READINGS" "${args[@]}" >>"$OUT" 2>&1
    local rc=$?
    echo "  退出码 $rc" >>"$OUT"
    [ "$rc" -ne 0 ] && code=1
}

echo "== 1/3 牌还在（单行 + 王国色文字；头像/皇冠/军旗改前没有，不判） ==" | tee -a "$OUT"
judge_plate "近景（41 格）" 01-near "$(box 01-near 城 首)"
judge_plate "中途（139 格）" 03-mid "$(box 03-mid 城 首)"
judge_plate "远景（265 格）" 04-far "$(box 04-far 城 首)"
judge_plate "沙盘俯瞰" 05-ortho "$(box 05-ortho 城 首)"

echo >>"$OUT"
echo "== 2/3 沙盘军牌（改前也有军牌，只是没有军旗图标：只判牌在） ==" | tee -a "$OUT"
judge_plate "沙盘军牌" 05-ortho "$(box 05-ortho 军 普通)"

echo >>"$OUT"
echo "== 3/3 三档齐平：改前基线不该有衰减 ==" | tee -a "$OUT"
FADE_TXT="${VB_OUT_DIR}/item188-fade-before.txt"
python3 tools/item188_fade_ratio.py --shots "$SHOTS" --expect flat >"$FADE_TXT" 2>&1
fade_rc=$?
tee -a "$OUT" <"$FADE_TXT"
echo "  旁证退出码 $fade_rc" >>"$OUT"
[ "$fade_rc" -ne 0 ] && code=1

verdict=RED
[ "$code" -eq 0 ] && verdict=GREEN
{
    echo "### Item 188 改前基线（只证没有衰减）"
    echo '```'
    cat "$OUT"
    echo '```'
    echo "verdict=${verdict}"
} >>"${GITHUB_STEP_SUMMARY:-/dev/null}"

echo
cat "$OUT"
echo "verdict=${verdict}"
exit "$code"
