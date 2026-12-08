#!/usr/bin/env bash
# 云端界面截图的结构门禁（不读像素观感，只读游戏状态、产品日志与请求日志）：
#   - 四张图都在、都是有效帧（png_stats.py：非黑比例与颜色数）
#   - 设置页真的开着、按钮命中框由产品自己打出（setup-hitbox ui-start）
#   - 01 与 02 的 GUI 缩放确实不同，且 02 是缩放 1
#   - 03 的 tap 由模组点击桥接走（mode=hook），服务端阶段从 IDLE 变 PLACING
#   - 04 的聊天面板按钮确实注入过（产品日志），桩模型服务在线
# 用法：bash ui-gate.sh   （读 ui-shots.sh 留在 $VB_OUT_DIR 的读数与日志）
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"

OUT="${VB_SHOT_DIR:-docs/debug_shots/ui-cloud}"
WORK="${VB_OUT_DIR:-build}"
READINGS="$WORK/ui-shots-readings.txt"
SESSION1="$WORK/ui-shots-session1.log"
STUB_LOG="${VB_OUT_DIR:-build}/stub-requests.log"
STATS_PY="${VB_LIB_DIR:-$HERE/../../}/png_stats.py"
RESULT="$WORK/ui-gate-assertions.txt"
: >"$RESULT"

VERDICT=0
ok() { echo "PASS $*" | tee -a "$RESULT"; }
bad() { echo "FAIL $*" | tee -a "$RESULT"; VERDICT=1; }
info() { echo "     $*" | tee -a "$RESULT"; }
assert_true() { if [ "$2" = 1 ]; then ok "$1"; else bad "$1（$3）"; fi; }

# 分档汇总写进 step summary，方便 gh run view 直接看
if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then exec 3>>"$GITHUB_STEP_SUMMARY"; else exec 3>/dev/null; fi
say() { echo "$*" | tee -a "$RESULT" >&3; }

say "## 界面截图结构门禁"
say ""
say "| 图 | 断言 | 结果 |"
say "|---|---|---|"

[ -f "$READINGS" ] || { bad "读数文件 $READINGS 不存在（场景没跑）"; exit 1; }
say ""

# ---------------------------------------------------------------- 1. 四张图 + 有效帧
png_ok() { # file -> png_stats.py 的一行输出
  local img="$1" py=python3 line
  command -v "$py" >/dev/null 2>&1 || py=python
  [ -s "$img" ] || return 1
  line=$("$py" "$STATS_PY" "$img" 2>/dev/null | head -1)
  echo "$line"
}
for f in 01-setup-scale2 02-setup-scale1 03-clicked-start 04-chat-buttons; do
  img="$OUT/$f.png"
  if [ ! -s "$img" ]; then bad "$f 图缺失：$img"; continue; fi
  line=$(png_ok "$img")
  uniq=$(echo "$line" | sed -n 's/.*unique=\([0-9]*\).*/\1/p')
  nb=$(echo "$line" | sed -n 's/.*nonblack=\([0-9.]*\).*/\1/p')
  info "$f $line"
  if [ -z "$nb" ]; then bad "$f 图读不出统计（不是合法 PNG？）"; continue; fi
  v=0; [ "${uniq:-0}" -ge 200 ] && [ "$(echo "$nb" | awk '{print ($1+0 >= 0.30)}')" = 1 ] && v=1
  assert_true "$f 是有效帧（unique>=200, nonblack>=0.30）" "$v" "unique=$uniq nonblack=$nb"
done

# ---------------------------------------------------------------- 2. 设置页真的开着
count_in() { # pattern files... -> 命中行数（不用 grep -c，免得文件名里的冒号搅乱解析）
  grep -ah "$1" "${@:2}" 2>/dev/null | wc -l | tr -d ' '
}
hit=$(count_in 'setup-hitbox ui-start ' "$READINGS" "$SESSION1" "$VB_RUN_LOG")
assert_true "设置页打出 ui-start 命中框（产品自算）" "$([ "${hit:-0}" -ge 1 ] && echo 1 || echo 0)" "命中行数=$hit"

# 命中框必须是四个数都齐、中心点可解析（喂 tap 的前提）
line=$(grep -ah 'setup-hitbox ui-start ' "$READINGS" "$SESSION1" "$VB_RUN_LOG" 2>/dev/null | tail -1)
good=$(echo "$line" | grep -cE 'x=[0-9.-]+ y=[0-9.-]+ w=[0-9.-]+ h=[0-9.-]+ cx=[0-9.-]+ cy=[0-9.-]+')
assert_true "ui-start 命中框六项齐全可喂 tap" "$good" "$line"

# ---------------------------------------------------------------- 3. 两档缩放确实不同
s1=$(grep -a '01 视图' "$READINGS" | tail -1 | grep -oE '"scale":[0-9]+' | head -1 | cut -d: -f2)
s2=$(grep -a '02 视图' "$READINGS" | tail -1 | grep -oE '"scale":[0-9]+' | head -1 | cut -d: -f2)
info "01 scale=${s1:-无} 02 scale=${s2:-无}"
assert_true "01 与 02 的 GUI 缩放不同" "$([ -n "${s1:-}" ] && [ -n "${s2:-}" ] && [ "$s1" != "$s2" ] && echo 1 || echo 0)" "01=$s1 02=$s2"
assert_true "02 是缩放 1" "$([ "${s2:-0}" = 1 ] && echo 1 || echo 0)" "02=$s2"

# ---------------------------------------------------------------- 4. tap 走点击桥 + 阶段推进
tapline=$(grep -a 'tap 开始对局' "$READINGS" | tail -1)
info "tap 读数：$tapline"
assert_true "tap 被模组点击桥接走（mode=hook）" "$(echo "$tapline" | grep -q 'mode=hook' && echo 1 || echo 0)" "$tapline"
assert_true "tap 返回 ok（没被脚手架拒收）" "$(echo "$tapline" | grep -q '"ok"[[:space:]]*:[[:space:]]*true' && echo 1 || echo 0)" "$tapline"

statusline=$(grep -a '服务端阶段' "$READINGS" | tail -1)
info "服务端阶段：$statusline"
# 只认阶段字段本身：以前写成 'PLACING|选点'，结果被「选点进度：已选 0/0」蒙混过关
assert_true "点「开始对局」后进入选点（阶段=PLACING）" "$(echo "$statusline" | grep -q '阶段：PLACING' && echo 1 || echo 0)" "$statusline"

# ---------------------------------------------------------------- 5. 聊天面板按钮注入
inj=$(count_in '聊天面板已注入' "$READINGS" "$SESSION1" "$VB_RUN_LOG")
assert_true "04 的「标点」「拍照」按钮注入过（产品日志）" "$([ "${inj:-0}" -ge 1 ] && echo 1 || echo 0)" "注入日志行数=$inj"
info "04 打开时界面：$(grep -a '04 视图' "$READINGS" | tail -1 | head -c 300)"

# ---------------------------------------------------------------- 6. 桩模型请求日志（G268 的读数来源）
# 注意：本门禁在 client.sh stop 之后跑（reusable workflow 的固定次序），此时 HTTP 接口已关，
# 所以只读落盘证据，不再探活。
if [ -f "$STUB_LOG" ]; then
  # 桩的日志行带时间戳前缀（2026-12-08 19:49:44 messages stream=…），不能锚 ^messages
  n=$(grep -ac 'messages stream=' "$STUB_LOG" || true)
  info "桩模型收到请求 $n 条："
  grep -a 'messages stream=' "$STUB_LOG" | tail -5 | sed 's/^/       /' | tee -a "$RESULT"
  assert_true "桩模型启动并记录过请求" "$([ "${n:-0}" -ge 1 ] && echo 1 || echo 0)" "请求数=$n"
else
  info "桩请求日志 $STUB_LOG 不存在（本轮没发过对话请求）"
  bad "桩模型请求日志缺失：$STUB_LOG"
fi

say ""
if [ "$VERDICT" = 0 ]; then say "**结论：结构门禁全绿**"; else say "**结论：结构门禁有 FAIL，见 \`$RESULT\`**"; fi
say ""
say "明细写在本轮 artifact 的 \`ui-gate-assertions.txt\`；像素观感归人眼，本门禁不判。"
exit "$VERDICT"
