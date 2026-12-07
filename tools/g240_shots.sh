#!/usr/bin/env bash
# G240–G244 取证：名牌高清化改后截图（工具脚本，入库）。
#
# 机位经过实机校准（2026-12-07，读 NameplateRenderer 的诊断日志挑出来的）：
#   * 透视段（_q-*）：相机 (560,120,560) 瞄准 (540,86,730)。
#   * 正交段（_o-*）：相机 (520,190,730) 俯视 + /worldbox view force overview，
#     画面里有军牌胶囊 (218,328,202,55) 与两块城牌 (171,111,185,50)/(444,110,185,51)。
#   * 远景段（05-far-sprites）：相机 (520,400,730) 瞄准 (520,60,730)，G244 量像素块。
#
# 出图用 labels on/off 各拍一张，差集就是牌子屏幕矩形（tools/g240_plate_boxes.py），
# G240 量文字密度、G241 量外框、G243 数金圈都不靠肉眼。
#
# 拍前断言（2026-12-07 监工要求：上一轮透视段的两张图牌子根本没变，差集只有 9k 像素的动画噪声，
# 结果 G241/G243 的透视数字复现不出来）：
#   * 已进沙盘（服务端日志出现 /worldbox leave 提示）、force 生效（日志 force=… / ORTHO weight=1.00）；
#   * 每对 labels on/off 图过 tools/g167_plate_shape.py --min：透视段与正交段都要
#     至少 1 块胶囊（军牌）+ 2 块矩形（城牌），且每块牌屏幕宽 >= MIN_PLATE_W 设备像素 ——
#     牌窄了 NameplateTextLayout 的竖向兜底会把第二行降到 1 设备像素/字体像素，
#     G241 的 12..24 字高判据就不成立了（推导见 GATES.md G241）。
#   * 不过断言就重拍（最多 3 次），还不过就 exit 6 停拍，绝不把废图当证据留在盘上。
#   * 每张图前重发一次 /tp（hold）：透视段相机在 y=120 的空中，玩家在沙盘里不是旁观模式
#     （gamemode 被锁、count=0），不钉住相机会在两张图之间下落，差集变成牌子的上下两条边。
#   * 两组差集图都关着 AUI HUD 拍（HUD 自带动画，会污染差集），G242 的 HUD 证据单独出 06-hud.png。
#
# 命令树（发歪就静默失效，脚本会硬失败）：
#   * /worldbox view … 是**客户端**命令树（ViewCommands，注册在 RegisterClientCommandsEvent），
#     必须走 client.command。走服务端树时 Brigadier 照样报成功，结果是 ViewState.forced() 一直是
#     null、「视角被强制」横幅不画、正交投影也不切 —— G240 的整数基准就没了。
#     所以 ccmd_checked 只认 JSON 里的 executed:"client"，连试 3 次还不对就 exit 2。
#   * /worldbox ui … 走**服务端**树，用 mc.runCommand。
#   * 生效证据不看聊天栏（措辞各版本不一样），改看 run/logs/latest.log 里 ViewCommands.info()
#     的 LOGGER.info 行：force=… 与「投影 ORTHO weight=1.00 …」（ASCII，可直接 grep）。
#     注意 latest.log 是 GBK，所以断言只用 ASCII 子串。
# 用法：bash tools/g240_shots.sh [serial]，输出 docs/debug_shots/nameplate-hd/
set -eu
ROOT="C:/Users/Administrator/orca/workspaces/小游戏mod/geoduck"
M="/d/app/mc-ai-scaffold/bin/mcadb.cmd"
S="${1:-${MCADB_SERIAL:-Dev}}"
OUT="$ROOT/docs/debug_shots/nameplate-hd"
TMP="$ROOT/.tmp-hd"
LOG="$ROOT/run/logs/latest.log"
mkdir -p "$OUT" "$TMP"

# JSON 里塞命令：参数本身可能带双引号（`ui select "army:1"` 的目标是 StringArgumentType.string()，
# 必须带引号），所以先把反斜杠和双引号转义，否则 JSON 会被拼坏、服务端收到怪 target。
json_esc() { local s="$1"; s=${s//\\/\\\\}; s=${s//\"/\\\"}; printf '%s' "$s"; }
scmd() { "$M" -s "$S" call mc.runCommand "{\"command\":\"$(json_esc "$1")\"}" >/dev/null 2>&1; }
# 可能会失败但失败也不算错的（沙盘里 gamemode 被锁，count=0）
scmd_soft() { "$M" -s "$S" call mc.runCommand "{\"command\":\"$(json_esc "$1")\"}" >/dev/null 2>&1 || true; }

# 截图：先删再拍（不删的话客户端死了会留下上一轮的旧图当证据），拍不出来直接停
shot() {
  rm -f "$1"
  "$M" -s "$S" shot -o "$1" >/dev/null 2>&1 || true
  [ -s "$1" ] || { echo "  [FATAL] 截图失败（客户端死了？）：$1" >&2; exit 7; }
}

# 客户端命令树：拿 JSON，断言 executed=="client"，重试 3 次，全错就硬退出（宁可停拍不拍错证）
ccmd_checked() {
  local cmd="$1" out exec i
  for i in 1 2 3; do
    out=$("$M" -s "$S" call client.command "{\"command\":\"$cmd\"}" 2>/dev/null || true)
    exec=$(printf '%s' "$out" | python -c 'import sys,json
try:
    d=json.load(sys.stdin); print(d.get("executed",""))
except Exception:
    print("")' 2>/dev/null || true)
    if [ "$exec" = "client" ]; then echo "  [ok] $cmd  → executed=client"; return 0; fi
    echo "  [warn] $cmd 第 $i 次没走客户端树（executed=$exec）"
    sleep 1
  done
  echo "  [FATAL] $cmd 3 次都没落到客户端命令树（ViewCommands）；ViewState.forced() 不会变、横幅不画" >&2
  echo "          最后一次返回：$out" >&2
  exit 2
}

# latest.log 里 ViewCommands.info() 打的两行：force=… 与「投影 … weight=1.00」
log_mark() { wc -l < "$LOG" | tr -d ' '; }
log_assert() { # 参数：ASCII 子串  说明  mark
  # 重试 10 秒：客户端的 logback 写盘不一定在命令返回那一刻就落好，
  # 2026-12-07 23:06 就出现过命令成功、日志行晚 5 秒才出现，sleep 1 一次判死（假红）。
  local pat="$1" desc="$2" mark="$3" i
  for i in $(seq 1 10); do
    if tail -n +"$(($mark + 1))" "$LOG" | grep -a -q "$pat"; then
      echo "  [ok] 日志里出现 $pat（$desc）"
      return 0
    fi
    sleep 1
  done
  echo "  [FATAL] 日志里没出现 $pat（$desc）" >&2
  exit 3
}

# 横幅是 G240 的整数倍基准：拍完必须能定位出来，定位不出就说明 force 没生效，硬退出
verify_banner() { # 参数：截图  牌矩形文件
  local shot_file="$1" boxes="$2"
  python "$ROOT/tools/g240_banner.py" --shot "$shot_file" --gui-scale "$GSCALE" --plates "$boxes" \
    --json "$TMP/banner.json" --crop-out "$TMP/_banner-crop.png" >/dev/null
  echo "  [ok] 横幅已定位：$TMP/banner.json"
  python "$ROOT/tools/g240_banner.py" --shot "$shot_file" --gui-scale "$GSCALE" --plates "$boxes" | grep -a 汉字基准框
}

# 牌宽下限：牌宽 >=160 设备像素时 u=牌宽/牌面宽 >=0.94，两行字都拿到 2 设备像素/字体像素
# （城牌 148x40、军牌 162x44；竖向兜底 (18u-1)//8 >=2 与 (14u-1)//8 >=2 的交点就在这附近）
MIN_PLATE_W=160

# 两张图的差异像素数（诊断「相机/世界在不在动」，不参与判定）
diffcount() {
  python - "$1" "$2" <<'PY'
import sys
import numpy as np
from PIL import Image
a = np.asarray(Image.open(sys.argv[1]).convert("RGB")).astype(int)
b = np.asarray(Image.open(sys.argv[2]).convert("RGB")).astype(int)
print(int((np.abs(a - b).max(axis=2) > 12).sum()))
PY
}

# 拍前断言：形状数量（不少于）+ 每块牌宽度
plate_check() { # 参数：on off 期望min 段名
  local on="$1" off="$2" want="$3" seg="$4"
  local json="$TMP/shape-$seg.json"
  # PYTHONIOENCODING：控制台是 cp936，--json 里带中文路径，不钉 utf-8 的话下面 load 会炸
  PYTHONIOENCODING=utf-8 python "$ROOT/tools/g167_plate_shape.py" "$on" --off "$off" --min "$want" --json >"$json" 2>/dev/null || true
  python "$ROOT/tools/g167_plate_shape.py" "$on" --off "$off" --min "$want" 2>&1 | tail -n 1
  python - "$json" "$MIN_PLATE_W" <<'PY'
import json
import sys
raw = open(sys.argv[1], "rb").read()
try:
    report = json.loads(raw.decode("utf-8"))
except UnicodeDecodeError:
    report = json.loads(raw.decode("gb18030"))
low = int(sys.argv[2])
plates = report.get("plates") or []
if not plates:
    sys.exit(1)
widths = [p["size"][0] for p in plates]
print("  牌宽 %s（下限 %d 设备像素）" % (widths, low))
sys.exit(0 if min(widths) >= low else 1)
PY
}

# labels on/off 各拍一张 + 断言。不过就等 2 秒重拍，最多 3 次
capture_pair() { # 参数：段名 期望min on off
  local seg="$1" want="$2" on="$3" off="$4" attempt
  for attempt in 1 2 3; do
    scmd "/worldbox ui labels off"; sleep 1
    hold; sleep 0.4; shot "$off"
    scmd "/worldbox ui labels on"; sleep 1.5
    hold; sleep 0.4; shot "$on"
    if plate_check "$on" "$off" "$want" "$seg"; then
      echo "  [ok] $seg 拍前断言通过（第 $attempt 次）：$want"
      hold; sleep 0.4; shot "$TMP/${seg}-still.png"
      echo "  [info] $seg 同状态静帧差异 $(diffcount "$on" "$TMP/${seg}-still.png") 像素（偏大说明相机或世界在动）"
      return 0
    fi
    echo "  [warn] $seg 第 $attempt 次拍前断言不过，2 秒后重拍"
    sleep 2
  done
  echo "  [FATAL] $seg：三次都没通过拍前断言（画面里没有预期数量的牌，或牌太小）" >&2
  exit 6
}

# 依次试候选机位，第一个通过断言的就留下
try_aims() { # 参数：段名 期望min on off 然后每 6 个数一个机位
  local seg="$1" want="$2" on="$3" off="$4"
  shift 4
  while [ $# -ge 6 ]; do
    echo "  机位 ($1,$2,$3) → ($4,$5,$6)"
    aim "$1" "$2" "$3" "$4" "$5" "$6"
    sleep 2
    if capture_pair "$seg" "$want" "$on" "$off"; then return 0; fi
    echo "  [warn] 这个机位不合格，换下一个"
    shift 6
  done
  echo "  [FATAL] $seg：所有候选机位都没通过拍前断言" >&2
  exit 6
}

echo "== 进世界（sandbox 存档 shape；新起的客户端停在标题界面，不进去连 HUD 都没有） =="
"$M" -s "$S" call client.enterWorld world=shape >/dev/null 2>&1 || true
# getWorldInfo 是服务端口子，标题界面上会失败/没维度；拿到「dimension」就说明世界加载完了
for i in $(seq 1 40); do
  info=$("$M" -s "$S" call mc.getWorldInfo 2>/dev/null || true)
  if echo "$info" | grep -q '"dimension"'; then
    echo "  [ok] 世界已加载（第 $i 次探测）：$(echo "$info" | tr -d '[:space:]' | cut -c1-120)"; break
  fi
  sleep 2
  [ "$i" = 40 ] && { echo "  [FATAL] 80 秒还没进世界，最后返回：$info" >&2; exit 4; }
done
sleep 3

echo "== 冻结世界 =="
GSCALE=$(grep -a "^guiScale:" "$ROOT/run/options.txt" | cut -d: -f2 | tr -d ' ')
GSCALE="${GSCALE:-2}"
echo "  GUI 缩放 $GSCALE（G240 的字号 = 该值的整数倍，写在 GATES.md）"
# 存档刚打开时玩家在**主世界**，不是沙盘维度：SandboxHud 与 view 状态机都只在沙盘里工作
# （ViewStateClient 每帧对着非沙盘维度调 forget()，会把 forced 一起清掉），必须先真的进沙盘。
# 服务端控制台执行 /worldbox enter 时 source 不是玩家（count=0 不生效），要 execute as @a 借玩家当 source。
# 沙盘维度加载要几秒，一次不一定成，所以带重试；每次用自己的日志 mark 判「进沙盘」。
# 判据必须用服务端那句提示（结尾是 ASCII 的 "/worldbox leave"），**不能用 view info 的 active**：
# 那里的 active 是 minecraft.isWindowActive()（窗口有没有焦点），自动化跑起来窗口无焦点恒为 false，
# 拿它当「在不在沙盘」会把已经进沙盘的正常状态判成失败（2026-12-07 21:38 实测）。
SBOK=0
for i in $(seq 1 10); do
  MARK0=$(log_mark)
  scmd "/execute as @a run worldbox enter"
  sleep 2
  ccmd_checked "/worldbox view info"
  sleep 1.5
  if tail -n +"$MARK0" "$LOG" 2>/dev/null | grep -a "/worldbox leave" >/dev/null 2>&1; then
    echo "  [ok] 第 $i 次进沙盘成功（服务端已回 /worldbox leave 提示）"; SBOK=1; break
  fi
  echo "  [warn] 第 $i 次还没进沙盘（没等到 /worldbox leave 提示）"
done
[ "$SBOK" = "1" ] || { echo "  [FATAL] 十次都没进沙盘（view info 始终 active=false）" >&2; exit 3; }
# 沙盘里 gamemode 被锁（/execute as @a run gamemode spectator 也是 count=0），所以只尽力而为
scmd_soft "/execute as @a run gamemode spectator"
scmd "/gamerule doDaylightCycle false"
scmd "/gamerule doWeatherCycle false"
scmd "/time set 6000"
scmd "/weather clear"
# 玩家不许下落：透视段相机在 y=120 空中，两张图之间掉几个格差集就废了（NoGravity 收尾恢复）
scmd_soft "/execute as @a run data merge entity @s {NoGravity:1b}"
scmd "/worldbox ui labels on"
# 事件日志 / 选中信息面板一律关：EventLogPanel.tick 每 tick 在 AUI 里 Document.create 一份
# （SandboxHud.onClientTick 无条件调它，与 hud 开关无关），客户端堆 8 分钟就 OutOfMemoryError
# 掉出世界（2026-12-07 18:54 实测，栈顶 EventLogPanel.ensureDocument:126）。拍照不需要它们。
scmd "/worldbox log off"
scmd "/worldbox ui panel off"
# 投影状态读数留档（active 字段是窗口焦点，别拿来判断在不在沙盘）
MARK0=$(log_mark)
ccmd_checked "/worldbox view info"

# 对准函数：给相机与目标格，算 yaw/pitch 再 /tp（MC 的 yaw/pitch 与 atan2 的符号见 tools/g240_aim.py）
# hold：把相机钉回上一个机位，/tp 会把速度清零（详见文件头「拍前断言」）
CAM=()
# 坐标可能是负数（扫描段 z 会跑到 -146），`--` 之后才不会被 argparse 当成选项
aim() { CAM=("$1" "$2" "$3" "$4" "$5" "$6"); python "$ROOT/tools/g240_aim.py" --serial "$S" -- "${CAM[@]}" >/dev/null; }
hold() { if [ ${#CAM[@]} -eq 6 ]; then python "$ROOT/tools/g240_aim.py" --serial "$S" -- "${CAM[@]}" >/dev/null || true; fi; }

echo "== _q 透视名牌（军牌胶囊 + 两块城牌） =="
# 透视段关 AUI HUD：HUD 自带动画，差集里会混进几百个碎块（正交段关着 HUD 时差集是干净的三块）
scmd "/worldbox ui hud off"; sleep 1
scmd "/worldbox ui select none"; sleep 1
try_aims q "CAPSULE:1,RECTANGLE:2" "$OUT/_q-on.png" "$OUT/_q-off.png" \
  480 120 600 540 86 760 \
  620 120 640 560 86 800 \
  560 120 560 540 86 730
cp "$OUT/_q-on.png" "$OUT/01-perspective.png"
echo "-- _q 差集（牌子矩形） --"
python "$ROOT/tools/g240_plate_boxes.py" "$OUT/_q-off.png" "$OUT/_q-on.png" | tee "$TMP/q_boxes.txt"

echo "== _o 正交名牌 + 提示行（G240 的整数基准必须在这里） =="
MARK=$(log_mark)
ccmd_checked "/worldbox view force overview"
sleep 2   # force 里写的是「下一次渲染帧开始 300 ms 渐变」
ccmd_checked "/worldbox view info"
log_assert "force=overview" "force 生效" "$MARK"
log_assert "ORTHO weight=1.00" "投影已切到 ORTHO" "$MARK"
aim 520 190 730 520 86 730
sleep 2
# HUD 与 labels 是两个开关；两组差集图都关 HUD 拍（见文件头）
scmd "/worldbox ui hud off"; sleep 1
# 拍前断言：G240 的整数基准就是横幅那行「视角被强制：OVERVIEW」。横幅不在场时整条 G240
# 没有读数依据——这时一张正式图都不发，直接停（宁可空手回，也不拿别的文字冒充基准）。
echo "-- 拍前断言：横幅在场 --"
shot "$TMP/_pre-banner.png"
if ! python "$ROOT/tools/g240_banner.py" --shot "$TMP/_pre-banner.png" --gui-scale "$GSCALE" \
     --banner-only --json "$TMP/pre-banner.json" >/dev/null 2>"$TMP/pre-banner.err"; then
  echo "  [FATAL] 横幅不在这场上（$(tail -n 1 "$TMP/pre-banner.err" 2>/dev/null)）：正交正式图一张都不发" >&2
  exit 4
fi
echo "  [ok] 横幅在场（基准可取自这帧）"
capture_pair o "CAPSULE:1,RECTANGLE:2" "$OUT/_o-on.png" "$OUT/_o-off.png"
cp "$OUT/_o-on.png" "$OUT/02-ortho.png"
echo "-- _o 差集（牌子矩形） --"
python "$ROOT/tools/g240_plate_boxes.py" "$OUT/_o-off.png" "$OUT/_o-on.png" | tee "$TMP/o_boxes.txt"
NB=$(grep -ac "x=" "$TMP/o_boxes.txt" || true)
[ "${NB:-0}" -ge 3 ] || { echo "  [FATAL] 正交段只量到 ${NB:-0} 块牌矩形（拍前断言过了却是 3 块以下，机位或世界变了）" >&2; exit 5; }
echo "  [ok] 正交段牌矩形 $NB 块"
# 提示行基准：横幅汉字自己（G240 --ref-region）。横幅框若落在任何牌框上说明切段错了，脚本会失败
verify_banner "$OUT/02-ortho.png" "$TMP/o_boxes.txt"
MARK2=$(log_mark)
ccmd_checked "/worldbox view info"
log_assert "ORTHO weight=1.00" "拍 02-ortho 时确实是正交段" "$MARK2"

echo "== _s 选中态（金圈随选中走；与 _o 同机位、同正交投影，判据用 _o 的牌矩形） =="
box_args() { awk -F'[ =]' '/^ *x=/{printf "--box 牌%d=%s,%s,%s,%s ", ++n, $2, $4, $6, $8}' "$1"; }
# 选中目标是 StringArgumentType.string()，必须带双引号（裸 army:1 会被当成命令语法错，
# 日志里是 `...elect army:1<--[HERE]`，服务端根本没执行）。
# 引号由 scmd 的 json_esc 转义，别自己再拼 JSON。
md5of() { md5sum "$1" | awk '{print $1}'; }
scmd_soft "/worldbox ui select none"; sleep 1
hold; sleep 0.3; shot "$OUT/_s-none.png"
NONE_SUM=$(md5of "$OUT/_s-none.png")
for SPEC in "army:1 _s-army" "city:1 _s-city"; do
  ENTITY=${SPEC% *}
  FILE=${SPEC#* }
  SELOK=0
  for ATTEMPT in 1 2; do
    scmd_soft "/worldbox ui select \"$ENTITY\""
    sleep 1.2; hold; sleep 0.3
    shot "$OUT/$FILE.png"
    if [ "$(md5of "$OUT/$FILE.png")" != "$NONE_SUM" ]; then SELOK=1; break; fi
    echo "  [warn] $FILE 第 $ATTEMPT 次选 $ENTITY 后画面没变，重试"
  done
  [ "$SELOK" = "1" ] || { echo "  [FATAL] $FILE：选 $ENTITY 两次画面都没变（select 没生效）" >&2; exit 8; }
  python "$ROOT/tools/g243_behavior.py" --sel "$OUT/$FILE.png" --none "$OUT/_s-none.png"     $(box_args "$TMP/o_boxes.txt") --log "$LOG" >"$TMP/g243-$FILE.txt" 2>&1 || true
  grep -a "选中金圈" "$TMP/g243-$FILE.txt" || { echo "  [FATAL] $FILE 金圈判据没跑出结果" >&2; exit 9; }
done
scmd "/worldbox ui select none"; sleep 1
cp "$OUT/_s-army.png" "$OUT/03-select-army.png"
cp "$OUT/_s-city.png" "$OUT/04-select-city.png"
# 三张必须互不相同：同图说明 select 命令没生效，G243 的金圈证据就是假的
MD5S=$(md5sum "$OUT/_s-army.png" "$OUT/_s-city.png" "$OUT/_s-none.png" | awk '{print $1}' | sort -u | wc -l)
[ "$MD5S" -eq 3 ] || { echo "  [FATAL] 三张选中态图只有 $MD5S 种（select 没生效）" >&2; exit 8; }
echo "  [ok] 选中态三张互不相同"

echo "== 05 远景精灵（G244：像素层不被牵连） =="
# 远景精灵照自然透视拍（正交段把投影钉在 overview，要先放回 auto，否则拍出来和线上观感不一样）
MARK3=$(log_mark)
ccmd_checked "/worldbox view force auto"
sleep 2   # force 里写的是「下一次渲染帧开始 300 ms 渐变」；force= 只出现在 info 行，必须再发一次 info
ccmd_checked "/worldbox view info"
log_assert "force=auto" "05 远景精灵按自动投影拍" "$MARK3"
aim 520 400 730 520 60 730
sleep 2
shot "$OUT/05-far-sprites.png"
cp "$OUT/05-far-sprites.png" "$OUT/05-far.png"
sleep 1
shot "$OUT/_05-far-sprites-again.png"

echo "== 06 AUI HUD（G242 的 HUD 图标证据；HUD 开着拍） =="
scmd "/worldbox ui hud on"; sleep 1
aim 560 120 560 540 86 730
sleep 2
scmd "/worldbox ui labels on"; sleep 1
hold; sleep 0.3; shot "$OUT/06-hud.png"

echo "== 收尾：恢复 auto 与重力，回安全机位 =="
MARK=$(log_mark)
ccmd_checked "/worldbox view force auto"
sleep 2
ccmd_checked "/worldbox view info"
log_assert "force=auto" "恢复自动投影" "$MARK"
scmd_soft "/execute as @a run data merge entity @s {NoGravity:0b}"
scmd "/worldbox ui labels on"
scmd "/worldbox ui panel on"
scmd "/worldbox log on"
echo "== 文件 =="
ls -la "$OUT" | grep -a png
