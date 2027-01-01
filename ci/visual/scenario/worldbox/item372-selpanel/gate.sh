#!/usr/bin/env bash
# Item 372 门禁：三档 GUI 缩放下验点击跟随、离屏隐藏、原目标回屏，以及面板配色。
# 用法：bash ci/visual/scenario/worldbox/item372-selpanel-gate.sh [readings.txt]
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../../.." && pwd)"
RESULT="${1:-${VB_OUT_DIR:-$REPO/build}/item372-selpanel-readings.txt}"
SHOT_DIR="${VB_SHOT_DIR:-$REPO/docs/debug_shots/item372-selpanel}"
HUD_CSS="$REPO/src/main/resources/worldbox/pages/hud/hud.css"
PANEL_HTML="$REPO/src/main/resources/worldbox/pages/hud/panel.html"
PYTHON="${PYTHON:-python3}"
PASS_N=0; FAIL_N=0
ok()  { PASS_N=$((PASS_N + 1)); echo "  PASS $*"; }
bad() { FAIL_N=$((FAIL_N + 1)); echo "  FAIL $*"; }

if [ ! -s "$RESULT" ]; then
    echo "【致命】读数文件缺失或为空：$RESULT"
    echo "verdict=FAIL"
    exit 1
fi

css_of() {
    local tag="$1" prop="$2" sel="$3" line
    line=$(grep -aF "  $tag $prop $sel " "$RESULT" | head -1)
    line="${line#* $prop $sel }"
    echo "$line"
}

contrast_ratio() {
    "$PYTHON" - "$1" "$2" <<'PY'
import re, sys
def parse(s):
    s = (s or '').strip()
    m = re.search(r'rgba?\(\s*([0-9.]+)\s*,\s*([0-9.]+)\s*,\s*([0-9.]+)', s)
    if m:
        return tuple(float(x) for x in m.groups())
    m = re.search(r'#([0-9a-fA-F]{6})', s)
    if m:
        h = m.group(1)
        return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16))
    raise ValueError(s)
def chan(v):
    c = v / 255.0
    return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4
def lum(rgb):
    r, g, b = (chan(x) for x in rgb)
    return 0.2126 * r + 0.7152 * g + 0.0722 * b
try:
    fg = parse(sys.argv[1])
    bg = parse(sys.argv[2])
except Exception:
    sys.exit(2)
a, b = lum(fg), lum(bg)
hi, lo = max(a, b), min(a, b)
print('%.2f' % ((hi + 0.05) / (lo + 0.05)))
PY
}

check_contrast() {
    local label="$1" fg="$2" bg="$3" ratio
    if [ -z "$fg" ]; then bad "$label 前景色没读到"; return; fi
    if [ -z "$bg" ]; then bad "$label 背景色没读到"; return; fi
    ratio=$(contrast_ratio "$fg" "$bg" 2>/dev/null)
    if [ -z "$ratio" ]; then bad "$label 颜色格式不认识：前景「$fg」背景「$bg」"; return; fi
    if awk -v r="$ratio" 'BEGIN{exit !(r+0 >= 4.5)}'; then
        ok "$label 对比度 ${ratio}:1（前景 $fg / 背景 $bg，≥4.5）"
    else
        bad "$label 对比度只有 ${ratio}:1（前景 $fg / 背景 $bg，要求 ≥4.5）"
    fi
}

echo "== S 面板结构与配色 token =="
if grep -q 'id="selpanel"' "$PANEL_HTML" && grep -q 'id="sel-title"' "$PANEL_HTML"; then
    ok "面板保留 #selpanel 和 #sel-title"
else bad "panel.html 缺少面板或标题"; fi
if grep -q 'background-color: var(--wb-color-bg-surface)' "$HUD_CSS" && grep -q 'color: var(--wb-color-text-primary)' "$HUD_CSS"; then
    ok "浅色底与深墨字使用现有 --wb-color-* token"
else bad "缺 bg-surface / text-primary token 覆盖"; fi

echo "== C 正文对比度（WCAG 2.1） =="
PANEL_BG=$(css_of 01 "background-color" "#selpanel")
check_contrast "标题 #sel-title" "$(css_of 01 color "#sel-title")" "$PANEL_BG"
check_contrast "字段名 .wb-sel .wb-key" "$(css_of 01 color ".wb-sel .wb-key")" "$PANEL_BG"
check_contrast "数值 .wb-sel .wb-val" "$(css_of 01 color ".wb-sel .wb-val")" "$PANEL_BG"

echo "== F 点击跟随、离屏隐藏、回屏保持同一目标 =="
if "$PYTHON" - "$RESULT" <<'PY'
import math
import re
import sys
from pathlib import Path

lines = Path(sys.argv[1]).read_text(encoding="utf-8", errors="replace").splitlines()
errors = []


def read_line(prefix):
    matches = [line[len(prefix):] for line in lines if line.startswith(prefix)]
    if len(matches) != 1:
        raise ValueError(f"{prefix.strip()} 需要一条读数，实际 {len(matches)} 条")
    return matches[0]


def pair(text, count):
    values = tuple(float(part) for part in text.split(","))
    if len(values) != count or not all(math.isfinite(value) for value in values):
        raise ValueError(f"坐标格式错误：{text}")
    return values


def follow(scale, stage, visible, kind, city_id):
    context = f"GUI {scale} {stage}"
    text = read_line(f"follow {scale} {stage} ")
    match = re.fullmatch(
        r"selfollow visible=(true|false) kind=([0-9]+) id=([0-9]+)"
        r"(?: anchor=([^ ]+) box=([^ ]+) right=(true|false))?",
        text,
    )
    if match is None:
        raise ValueError(f"{context} 读数格式错误：{text}")
    found, actual_kind, actual_id, anchor, box, right = match.groups()
    if (found == "true", int(actual_kind), int(actual_id)) != (visible, kind, city_id):
        raise ValueError(f"{context} 可见状态或选中目标不符：{text}")
    if not visible:
        if anchor is not None:
            raise ValueError(f"{context} 离屏后仍有布局：{text}")
        return None
    if anchor is None:
        raise ValueError(f"{context} 可见但没有布局：{text}")
    return pair(anchor, 2), pair(box, 4), right == "true"


for scale in (1, 2, 3):
    try:
        viewport = read_line(f"layout {scale} ")
        match = re.fullmatch(r"guiScale=([0-9]+) viewport=([0-9]+)x([0-9]+)", viewport)
        if match is None:
            raise ValueError(f"未读到运行中的界面布局：{viewport}")
        actual_scale, width, height = map(int, match.groups())
        if actual_scale != scale or min(width, height) <= 0:
            raise ValueError(f"运行中的 GUI 档位或视口不符：{viewport}")

        follow(scale, "before", False, 0, 0)
        clicked = follow(scale, "clicked", True, 1, 1)
        moved = follow(scale, "moved", True, 1, 1)
        follow(scale, "offscreen", False, 1, 1)
        returned = follow(scale, "returned", True, 1, 1)
        for stage, layout in (("clicked", clicked), ("moved", moved), ("returned", returned)):
            (ax, ay), (x, y, w, h), right = layout
            if not (0 <= ax <= width and 0 <= ay <= height):
                raise ValueError(f"{stage} 目标锚点越界：{layout}")
            if not (w > 0 and h > 0 and x >= -1 and y >= -1 and x + w <= width + 1 and y + h <= height + 1):
                raise ValueError(f"{stage} 面板越出 {width}×{height}：{layout}")
            if math.dist((w, h), clicked[1][2:]) > 1:
                raise ValueError(f"{stage} 面板跟随时改变了尺寸：{clicked[1][2:]} → {(w, h)}")
            gap = x - ax if right else ax - (x + w)
            # 名牌可见时，间距从锚点中心量起，包含半块名牌。
            if not (0 < gap <= min(160, width / 4)):
                raise ValueError(f"{stage} 面板与目标之间的横向间距异常：{layout}")

        anchor_shift = moved[0][0] - clicked[0][0]
        panel_shift = moved[1][0] - clicked[1][0]
        same_side = clicked[2] == moved[2]
        if abs(anchor_shift) < 20 or abs(panel_shift) < 20 or (same_side and anchor_shift * panel_shift <= 0):
            raise ValueError(f"横移时面板未随目标移动：锚点 Δ{anchor_shift:.1f}，面板 Δ{panel_shift:.1f}")
        if math.dist(clicked[0], returned[0]) > 2 or math.dist(clicked[1][:2], returned[1][:2]) > 2:
            raise ValueError(f"回到原机位后锚点或面板没有复位：{clicked} → {returned}")
        print(f"    GUI {scale}，布局 {width}×{height}，锚点 Δ{anchor_shift:.1f}，面板 Δ{panel_shift:.1f}")
    except ValueError as exc:
        errors.append(f"    GUI {scale}：{exc}")

if errors:
    for error in errors:
        print(error, file=sys.stderr)
    sys.exit(1)
PY
then ok "三档 GUI 均通过点击、跟随、离屏和回屏检查"
else bad "点击跟随读数未通过"; fi

echo "== E 1 档整帧留档 =="
check_shot() {
    local file="$SHOT_DIR/$1" size
    if [ ! -f "$file" ]; then bad "$1 不存在"; return; fi
    size=$(wc -c <"$file")
    if [ "$size" -ge 100000 ]; then ok "$1（$size 字节）"; else bad "$1 只有 $size 字节"; fi
}
check_shot 01-sel-after-click.png
check_shot 02-sel-camera-moved.png
check_shot 03-sel-back-in-view.png

echo "判据汇总：PASS $PASS_N / FAIL $FAIL_N"
if [ "$FAIL_N" -eq 0 ]; then
    echo "verdict=PASS"
    exit 0
fi
echo "verdict=FAIL"
exit 1
