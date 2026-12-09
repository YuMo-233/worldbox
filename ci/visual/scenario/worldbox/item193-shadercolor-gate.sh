#!/usr/bin/env bash
# Item 193 判据：TerritoryOverlayRenderer 的 shaderColor 泄漏把整层 GUI 乘上 0.78 透明度。
#
# 跑在 visual.yml 的「判据脚本（调用方）」步（if: always()，场景跑完就调），读同场景的读数：
#   面板带（#ya-hud-panel × guiScale）  底色 #0e1013 占比 ≥ 0.60、带内最大亮度 ≤ 48
#   #place 带（#place × guiScale）      白字峰值（最大通道值）≥ 230
# 修前基线 0.8396 / 40.0 / 247，泄漏帧 0.0735 / 57.8 / 214；判定细节与常量依据见
# docs/reports/item193-shadercolor-leak.md 与 tools/item193_gui_alpha_measure.py 顶部。
#
# 读数与画面/几何无关的部分才是判据：只读像素与 RECT，不看 client.log 文本。
set -u

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../.." && pwd)"

# 场景名以调用方传入的 VB_OUT_DIR 为准（云端 = ci-visual-out/<scene>）；
# 本机复跑时退到场景脚本默认输出目录。
OUT="${VB_OUT_DIR:-$REPO/docs/debug_shots/place-look}"
IMG="$OUT/shots/place-look-confirm.png"
RECTS="$OUT/place-look-rects.txt"

say() { echo "[item193] $*"; }

# python3 一定要真跑一次再定：Windows 上 `command -v python3` 会命中商店的
# WindowsApps 占位程序（能查到、跑不动，静默退出 49），本机复跑会假红。
py=""
for cand in python3 python; do
  if command -v "$cand" >/dev/null 2>&1 && "$cand" -c "import sys; sys.exit(0)" >/dev/null 2>&1; then
    py="$cand"
    break
  fi
done
if [ -z "$py" ]; then
  say "FAIL 找不到能用的 python3/python"
  exit 1
fi

if [ ! -f "$IMG" ]; then
  say "FAIL 找不到确认框截图：$IMG（场景没跑到拍图那一步？）"
  exit 1
fi
if [ ! -f "$RECTS" ]; then
  say "FAIL 找不到 RECT 读数：$RECTS（没法把元素矩形换算成物理像素带）"
  exit 1
fi

TOOL="$REPO/tools/item193_gui_alpha_measure.py"
image_arg="$IMG"
rects_arg="$RECTS"
tool_arg="$TOOL"
if command -v cygpath >/dev/null 2>&1; then
  image_arg=$(cygpath -w "$IMG")
  rects_arg=$(cygpath -w "$RECTS")
  tool_arg=$(cygpath -w "$TOOL")
fi

say "截图=$IMG"
say "RECT=$RECTS"
"$py" "$tool_arg" "$image_arg" --rects "$rects_arg" --json "$OUT/item193-readings.json" \
  | tee "$OUT/item193-readings.txt"
code=${PIPESTATUS[0]}
say "读数已落盘：$OUT/item193-readings.txt / $OUT/item193-readings.json"
if [ "$code" -ne 0 ]; then
  say "FAIL 三条读数有一项没过（GUI 又被乘了透明度？）"
  exit "$code"
fi
say "PASS 三条读数全过"
exit 0