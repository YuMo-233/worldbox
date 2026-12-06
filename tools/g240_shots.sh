#!/usr/bin/env bash
# G240–G244 取证：名牌高清化改后截图（工具脚本，入库）。
#
# 机位经过实机校准（2026-12-07，读 NameplateRenderer 的诊断日志挑出来的）：
#   * 透视段（_q-*）：相机 (560,120,560) 瞄准 (540,86,730) → 诊断报「牌子 7 → 候选 3 → 本帧画 3」，
#     画面里有两块牌 (278,244,222,56) 和 (407,137,209,65)，后者是选中牌。
#   * 正交段（_o-*）：相机 (520,190,730) 俯视 + /worldbox view force overview，
#     画面里有军牌胶囊 (218,328,202,55) 与两块城牌 (171,111,185,50)/(444,110,185,51)，
#     并且同一张图里带「视角被强制：OVERVIEW」提示行（SandboxHud#renderForcedBanner，
#     只在 ViewState.forced() != null 时画）——这就是 G240 的整数基准。
#   * 远景段（05-far-sprites）：相机 (520,400,730) 瞄准 (520,60,730)，G244 量像素块。
#
# 出图用 labels on/off 各拍一张，差集就是牌子屏幕矩形（tools/g240_plate_boxes.py），
# G240 量文字密度、G241 量外框、G243 数金圈都不靠肉眼。
#
# 注意：/worldbox view 是客户端命令树（ViewCommands），必须用 client.command；
# /worldbox ui 走服务端树，用 mc.runCommand。发反了会 10 秒超时。
# 用法：bash tools/g240_shots.sh [serial]，输出 docs/debug_shots/nameplate-hd/
set -eu
ROOT="C:/Users/Administrator/orca/workspaces/小游戏mod/geoduck"
M="/d/app/mc-ai-scaffold/bin/mcadb.cmd"
S="${1:-${MCADB_SERIAL:-Dev}}"
OUT="$ROOT/docs/debug_shots/nameplate-hd"
TMP="$ROOT/.tmp-hd"
mkdir -p "$OUT" "$TMP"

ccmd() { "$M" -s "$S" call client.command "{\"command\":\"$1\"}" >/dev/null 2>&1; }
scmd() { "$M" -s "$S" call mc.runCommand "{\"command\":\"$1\"}" >/dev/null 2>&1; }
shot() { "$M" -s "$S" shot -o "$1" >/dev/null 2>&1; }

echo "== 冻结世界 =="
scmd "/gamemode spectator"
scmd "/gamerule doDaylightCycle false"
scmd "/gamerule doWeatherCycle false"
scmd "/time set 6000"
scmd "/weather clear"
scmd "/worldbox ui labels on"

# 对准函数：给相机与目标格，算 yaw/pitch 再 /tp（MC 的 yaw/pitch 与 atan2 的符号见 tools/g240_aim.py）
aim() {
  python "$ROOT/tools/g240_aim.py" "$1" "$2" "$3" "$4" "$5" "$6" --serial "$S" >/dev/null
}

echo "== _q 透视名牌（两块牌 + 选中牌金圈） =="
aim 560 120 560 540 86 730
sleep 2
scmd "/worldbox ui select none"; sleep 1
scmd "/worldbox ui labels off"; sleep 1
shot "$TMP/_q-off.png"
shot "$OUT/_q-off.png"
scmd "/worldbox ui labels on"; sleep 1
shot "$OUT/_q-on.png"
shot "$TMP/_q-on.png"
echo "-- _q 差集（牌子矩形） --"
python "$ROOT/tools/g240_plate_boxes.py" "$TMP/_q-off.png" "$TMP/_q-on.png"

echo "== _o 正交名牌 + 提示行 =="
ccmd "/worldbox view force overview"; sleep 2
aim 520 190 730 520 86 730
sleep 2
scmd "/worldbox ui labels off"; sleep 1
shot "$OUT/_o-off.png"
shot "$TMP/_o-off.png"
scmd "/worldbox ui labels on"; sleep 1
shot "$OUT/_o-on.png"
shot "$TMP/_o-on.png"
echo "-- _o 差集（牌子矩形） --"
python "$ROOT/tools/g240_plate_boxes.py" "$TMP/_o-off.png" "$TMP/_o-on.png"
# 提示行基准（G240 的整数倍对照）：同图里的「视角被强制」横幅
shot "$OUT/02-ortho.png"

echo "== _s 选中态（金圈随选中走） =="
aim 560 120 560 540 86 730
scmd '/worldbox ui select "army:1"'; sleep 1
shot "$OUT/_s-army.png"
scmd '/worldbox ui select "city:1"'; sleep 1
shot "$OUT/_s-city.png"
scmd "/worldbox ui select none"; sleep 1
shot "$OUT/_s-none.png"

echo "== 05 远景精灵（G244：像素层不被牵连） =="
aim 520 400 730 520 60 730
shot "$OUT/05-far-sprites.png"
sleep 1
shot "$OUT/_05-far-sprites-again.png"

echo "== 收尾：恢复 auto，回安全机位 =="
ccmd "/worldbox view force auto"
scmd "/worldbox ui labels on"
echo "== 文件 =="
ls -la "$OUT" | grep -a png
