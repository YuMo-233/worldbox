#!/usr/bin/env bash
# item 216 外交面板：云端拍一张「我的宗主 / 我的附庸 / 目标列表带状态 / 联盟不再 3 行」的全屏图。
#
# 造局交给产品自己的 `/worldbox setup diplo`（SetupService.diplo）：它摆六个王国、
# 把附庸（乙丙归甲、戊归己）、交战（甲 vs 丁）、4 个联盟与 4 段停战一次配好，并把本地玩家
# 绑定到宗主「甲」。这样判据读到的是一个固定局面，不靠脚本拼运气。
#
# 产物（落 $OUT = $VB_SHOT_DIR）：
#   item216-diplo-closed.png  面板关着时的同机位基线帧（判据拿它当「面板画出来之前」的对照）
#   item216-diplo-panel.png   外交面板打开后的整帧（交付图，只存盘不回看）
#   item216-diplo-rect.tsv    `#diplomacy` 的矩形：name \t x,y,w,h（**物理像素**，已乘 guiScale）
#
# 矩形为什么必须由本脚本当场量：判据脚本跑在客户端被杀之后，DOM 已经读不到了
# （同 ui-shots.sh 的 panel_box 注释）。
set -uo pipefail

# [i18n] 场景语言：visual.yml 把 lang 当第一个场景参数传进来（en_us|zh_cn，缺省 zh_cn）。
# 客户端启动前写进 options.txt 的 lang 行；已在跑且语言变了会重启（MC 只在启动时读 options.txt）。
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lang.sh"
LANG_CODE="$(vb_lang_code "${1:-}")"
vb_apply_scene_lang "$LANG_CODE"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=../../lib.sh
. "${VB_LIB_DIR:-$HERE/../../}/lib.sh"

SEED="${VB_WORLD_SEED:-20261206}"
WORLD="${VB_WORLD_NAME:-item216-diplo}"
OUT="${VB_SHOT_DIR:-docs/debug_shots/item216-diplo}"
RESULT="${VB_OUT_DIR:-build}/item216-diplo-readings.txt"
AUI_PY="$HERE/../../aui_dom.py"
RECT_TSV="$OUT/item216-diplo-rect.tsv"
mkdir -p "$OUT" "${VB_OUT_DIR:-build}"
: >"$RESULT"
: >"$RECT_TSV"

note() { echo "$*" | tee -a "$RESULT"; }
srv() { local r; r=$(vb_server_cmd "$1"); note "> $1 => $r"; }
key() { local r; r=$(vb_post /api/input/key "{\"key\":\"$1\"}"); note "  key $1 返回=$r"; }
shot() { vb_shot "$1" >/dev/null && note "  图 $1 ($(wc -c <"$1" 2>/dev/null || echo 0) 字节)"; }

# 客户端日志：云端是 UTF-8，本机是 GBK，两种都认（同 ui-shots.sh 的 log_text）。
log_text() {
  if [ -n "${VB_RUN_LOG:-}" ] && [ -f "$VB_RUN_LOG" ]; then
    if iconv -f UTF-8 -t UTF-8 "$VB_RUN_LOG" >/dev/null 2>&1; then cat "$VB_RUN_LOG"
    else iconv -f GBK -t UTF-8 "$VB_RUN_LOG" 2>/dev/null || cat "$VB_RUN_LOG"; fi
  fi
}
wait_log() { # pattern timeoutSeconds
  local i=0 limit=$(( ${2:-60} * 2 ))
  while [ "$i" -lt "$limit" ]; do
    log_text | grep -aq "$1" && return 0
    sleep 0.5; i=$((i + 1))
  done
  return 1
}
jget() { # json path
  python3 - "$1" "$2" <<'PY' 2>/dev/null || true
import json, sys
try:
    node = json.loads(sys.argv[1])
except Exception:
    sys.exit(0)
for part in sys.argv[2].split("."):
    if not isinstance(node, dict):
        sys.exit(0)
    node = node.get(part)
print("" if node is None else node)
PY
}

# 把 `#diplomacy` 的 GUI 矩形换算成**物理像素**写进 tsv：判据只在像素上裁框。
# GUI 逻辑 px × guiScale = 窗口像素（见 ci/visual/aui_dom.py 头注释）。
record_panel_rect() {
  local box scale
  box=$(python3 "$AUI_PY" borderbox '#diplomacy' 2>&1)
  if [ -z "$box" ]; then
    printf '%s\t%s\n' "panel" "missing" >>"$RECT_TSV"
    note "  【红】量不到 #diplomacy 的矩形（AUI 调试协议没给框）"
    return 1
  fi
  scale=$(jget "$(vb_get /api/screen/state)" result.scale)
  [ -n "$scale" ] || scale=1
  python3 - "$box" "$scale" >>"$RECT_TSV" <<'PY'
import sys
parts = sys.argv[1].split()
x, y, w, h = (float(v) for v in parts[:4])
scale = float(sys.argv[2])
print("panel\t%d,%d,%d,%d" % (round(x * scale), round(y * scale),
                              round(w * scale), round(h * scale)))
PY
  note "  面板矩形（GUI $box，guiScale=$scale）→ 物理 $(tail -1 "$RECT_TSV" | cut -f2)"
}

echo "== 建世界（种子 $SEED，创造） =="
VB_HTTP_TIMEOUT=300 vb_post /api/game/create \
    "{\"name\":\"$WORLD\",\"seed\":\"$SEED\",\"gamemode\":\"creative\",\"worldType\":\"normal\"}"
sleep 12
srv '/gamerule fallDamage false'

echo "== 进沙盘 =="
srv '/execute as @a at @s run worldbox enter'
sleep 10

echo "== 造局：/worldbox setup diplo（甲宗主 / 乙丙附庸 / 丁交战 / 4 联盟） =="
# 必须 as @a 执行：setup diplo 要把**执行者**绑到宗主「甲」，控制台没有玩家身份，绑不上
# 的话外交面板查不到自己的王国，整块面板会是空的。
srv "/execute as @a at @s run worldbox setup diplo $SEED"
sleep 3
srv '/worldbox setup go'
sleep 3
srv '/worldbox game status'
srv '/execute in worldbox:sandbox run gamerule doDaylightCycle false'
srv '/execute in worldbox:sandbox run time set 6000'
sleep 2

echo "== 基线帧：面板还没开 =="
shot "$OUT/item216-diplo-closed.png"

echo "== 开外交面板（产品默认键 B；旧版试 L / K 兜底） =="
key B
if ! wait_log 'diplo-hitbox' 20; then
  note "  【提示】按 B 没开面板，再试 L"
  key L
  if ! wait_log 'diplo-hitbox' 20; then
    note "  【提示】按 L 也没开，再试 K"
    key K
    wait_log 'diplo-hitbox' 40 || note "  【警告】没等到 diplo-hitbox 日志"
  fi
fi
# [diplo-panel] 是面板真正把一份数据画上去时打的那行（item 216 加的），判据读它。
if wait_log '\[diplo-panel\]' 60; then
  note "  面板诊断：$(log_text | grep -a '\[diplo-panel\]' | tail -1 | sed 's/^.*\[diplo-panel\]/[diplo-panel]/')"
else
  note "  【红】60 秒内没等到 [diplo-panel] 诊断行"
fi
sleep 3
shot "$OUT/item216-diplo-panel.png"
record_panel_rect || true

# 主人打回的两处，读数也抄进本脚本的 readings（报告要用；判据另有一份自己的输出）。
note "  标签几何："
log_text | grep -a '\[diplo-label\]' | sed 's/^.*\[diplo-label\]/    [diplo-label]/' >>"$RESULT"
note "  空栏读数："
log_text | grep -a '\[diplo-col\]' | sed 's/^.*\[diplo-col\]/    [diplo-col]/' >>"$RESULT"

# 「主人打回的两处」证据图：从面板帧里裁出「我的宗主（My overlord）」那一行 + 附庸那几行
# + 空栏的「暂无」占位行，放大 2 倍另存。裁框全部用面板自己报的读数（GUI 坐标 × guiScale，
# 空栏盒已经是物理像素）。只存盘，不回看。
crop_vassals() {
  local diag empty_diag scale rect out rc
  diag=$(log_text | grep -a '\[diplo-panel\]' | tail -1)
  if [ -z "$diag" ]; then
    note "  【红】没有 [diplo-panel] 诊断行，裁不出证据图"
    return 1
  fi
  empty_diag=$(log_text | grep -a '\[diplo-col\]' | grep -a '空栏=暂无')
  scale=$(jget "$(vb_get /api/screen/state)" result.scale)
  [ -n "$scale" ] || scale=1
  rect=$(awk -F'\t' '$1=="panel"{print $2}' "$RECT_TSV" 2>/dev/null | tail -1)
  # 场景步骤跟判据步骤是两个 shell，Pillow 不会从判据那边继承过来；
  # 少了它 python 直接 ModuleNotFoundError，而裁图失败必须看得见，所以这里自己保证依赖。
  if ! python3 -c 'import PIL' >/dev/null 2>&1; then
    note "  装 Pillow（场景步骤里没有）"
    python3 -m pip install --quiet --disable-pip-version-check 'pillow==13.0.0' >>"$RESULT" 2>&1 \
      || note "  【警告】Pillow 装不上，证据图会出不来"
  fi
  out=$(python3 - "$OUT/item216-diplo-panel.png" "$OUT/item216-diplo-proof-2x.png" \
           "$diag" "$scale" "$rect" "$(printf '%s\n' "${empty_diag:-}")" <<'PY' 2>&1
import re, sys

from PIL import Image

src, dst, diag, scale, rect = sys.argv[1], sys.argv[2], sys.argv[3], float(sys.argv[4]), sys.argv[5]
empty_log = sys.argv[6] if len(sys.argv) > 6 else ""
panel = [int(v) for v in rect.split(",")]
if len(panel) != 4:
    print("FAIL 面板矩形读数不对：%s" % rect)
    sys.exit(1)
suz = re.search(r"宗主行y=([-\d]+)", diag)
suz_h = re.search(r"宗主行高=([\d]+)", diag)
vas = re.search(r"附庸行y=([-\d]+)", diag)
vas_h = re.search(r"附庸行高=([\d]+)", diag)
scr = re.search(r"屏高=([\d]+)", diag)
if not (suz and vas and scr):
    print("FAIL 诊断行里没有几何读数：%s" % diag)
    sys.exit(1)
screen_h = int(scr.group(1))
top = max(0, int(suz.group(1)) - 2) * scale
# 下沿取「附庸那几行」与「空栏占位行」里更低的一个，再兜到整个面板底：
# 一张图要同时看清「剩下五栏的标签都完整」「空栏写了暂无」「#98 的附庸行可见」
# （主人打回的两处 + 换挂点后的可见性）。联盟/停战/目标那三个标签在面板下半截，
# 只裁到占位行的话它们进不了图，所以下沿直接放到面板底。
bottom = min(screen_h * scale, (int(vas.group(1)) + max(1, int(vas_h.group(1) if vas_h else 1)) * 3) * scale)
for one in empty_log.splitlines():
    if "空栏=暂无" not in one:
        continue
    m = re.search(r"盒=([\d,\-]+)", one)
    if m:
        parts = [int(v) for v in m.group(1).split(",")]
        if len(parts) == 4:
            bottom = max(bottom, min(screen_h * scale, parts[1] + parts[3] + 2 * scale))
bottom = max(bottom, min(screen_h * scale, panel[1] + panel[3]))
if bottom <= top:
    bottom = min(screen_h * scale, top + int(40 * scale))
img = Image.open(src).convert("RGB")
x0, y0, w, _h = panel
crop = img.crop((x0, int(top), min(img.width, x0 + w), int(bottom)))
crop = crop.resize((crop.width * 2, crop.height * 2), Image.LANCZOS)
crop.save(dst)
print("  打回两处证据图 %s（裁 %d×%d，放大 2 倍 → %d×%d）"
      % (dst, w, int(bottom) - int(top), crop.width, crop.height))
PY
)
  rc=$?
  note "${out:-（python 没有输出）}"
  if [ "$rc" -ne 0 ]; then
    note "  【红】打回两处的证据图没生成（退出码 $rc）"
    return 1
  fi
}
# ---------- item 259：G280 目标点选 / G281 事项格 / G283 威胁行不给答复键 ----------
# 三条都得「真点一下，再读游戏自己报出来的读数」。坐标一律从产品日志的 [diplo-hitbox] 行推
# （那行带着 x/y/w/h/cx/cy），绝不写死像素；读不到框就报红，不拿猜的坐标去撞。
diplo_center() { # <命中框 id> → "cx cy"（整数，GUI 坐标）
  local line cx cy
  line=$(log_text | grep -a -F "diplo-hitbox $1 " | tail -1)
  [ -z "$line" ] && return 1
  cx=$(echo "$line" | grep -oE " cx=[0-9.-]+" | tail -1 | cut -d= -f2)
  cy=$(echo "$line" | grep -oE " cy=[0-9.-]+" | tail -1 | cut -d= -f2)
  [ -n "$cx" ] && [ -n "$cy" ] || return 1
  awk -v x="$cx" -v y="$cy" "BEGIN { printf \"%d %d\\n\", int(x + 0.5), int(y + 0.5) }"
}

tap_diplo() { # <命中框 id> <说明>
  local pt x y rep
  if ! pt=$(diplo_center "$1"); then
    note "  【红】日志里没有 [diplo-hitbox] $1 这一行，点不了"
    return 1
  fi
  x=${pt% *}
  y=${pt#* }
  rep=$(vb_post /api/input/tap "{\"x\":$x,\"y\":$y}")
  note "  点 $2 → $1 @($x,$y) 回包 $(printf "%s" "$rep" | tr -d "\n" | cut -c1-100)"
  sleep 1
  return 0
}

echo "== item 259 G280：点对象行，读拾到的编号 =="
note "  G280 对象行读数："
log_text | grep -aF "[diplo-target]" | sed "s/^.*\[diplo-target\]/[diplo-target]/" | tail -8 >>"$RESULT"
tap_diplo target-line-1 "对象行第 2 行" || true
tap_diplo target-line-0 "对象行第 1 行" || true
sleep 1
note "  G280 点选读数："
log_text | grep -aF "[diplo-pick]" | sed "s/^.*\[diplo-pick\]/[diplo-pick]/" | tail -6 >>"$RESULT"

echo "== item 259 G281：点事项格，读当前事项 =="
note "  G281 事项格读数（点之前）："
log_text | grep -aF "[diplo-kind]" | sed "s/^.*\[diplo-kind\]/[diplo-kind]/" | tail -10 >>"$RESULT"
tap_diplo type-row-5 "事项格「附庸」" || true
sleep 1
tap_diplo type-row-7 "事项格「解除附庸」" || true
sleep 1
note "  G281 事项格读数（点之后）："
log_text | grep -aF "[diplo-kind]" | sed "s/^.*\[diplo-kind\]/[diplo-kind]/" | tail -14 >>"$RESULT"

echo "== item 259 G283：播种收件箱，验证威胁信不给接受 / 拒绝 =="
# 判据要同时看到「威胁信」和「收件箱里本来能答复的信」（阳性对照）。
# mc.runCommand 只回 {"ok":true,"count":N}，不含命令正文，所以收件箱列表里抠不出编号；
# 编号改从产品自己吐的面板探针读：玩家发出去的信落在发件箱，探针行带 编号=。
# 时序：面板每帧按快照重画，探针行可能比 respond 晚才出现，所以读编号前先等行出现，
# 读不到就点一个事项格硬催一次重画（不用 key B，已证实会回 client tick did not run）。
outbox_latest_id() {
  # 发件箱里最新那封编号最大（产品按编号递增分配）：多行时日志最后一行是旧那封，
  # 所以要取最大值，不能取日志末行。
  log_text | grep -aF "[diplo-outbox]" | grep -oE "编号=[0-9]+" | cut -d= -f2 | sort -n | tail -1
}
wait_outbox_id() { # <超时秒> → 等到带编号的发件箱行出现，把编号打到 stdout；超时返回 1
  local id i=0 limit=$(( ${1:-30} * 2 ))
  while [ "$i" -lt "$limit" ]; do
    id=$(outbox_latest_id)
    [ -n "$id" ] && { printf "%s" "$id"; return 0; }
    sleep 0.5; i=$((i + 1))
  done
  return 1
}
wait_outbox_id_diff() { # <排除的旧编号> <超时秒> → 等到发件箱里出现「与旧编号不同」的最大编号，打到 stdout；超时返回 1
  local id i=0 limit=$(( ${2:-30} * 2 ))
  while [ "$i" -lt "$limit" ]; do
    id=$(outbox_latest_id)
    if [ -n "$id" ] && [ "$id" != "$1" ]; then printf "%s" "$id"; return 0; fi
    sleep 0.5; i=$(( i + 1 ))
  done
  return 1
}
pick_outbox_id() { # <说明> → 打印编号；先等行出现，读不到就催一次重画再等，仍读不到返回空
  local id
  if ! id=$(wait_outbox_id 30); then
    tap_diplo type-row-0 "催重画（$1）" >/dev/null 2>&1 || true
    id=$(wait_outbox_id 20) || id=""
  fi
  printf "%s" "$id"
}
AI_POLITY=$(log_text | grep -aF "[diplo-pick]" | tail -1 | grep -oE "编号=[0-9]+" | head -1 | cut -d= -f2)
if [ -z "$AI_POLITY" ]; then
  note "  【红】日志里读不到任何目标王国编号，收件箱样本种不出来"
else
  note "  G283 用 AI 王国 #$AI_POLITY 播种"
  G283_SEED=1
  rep=$(vb_server_cmd "/execute as @a at @s run worldbox diplo send THREAT $AI_POLITY")
  note "  玩家发 THREAT #$AI_POLITY → $rep"
  if ! echo "$rep" | grep -qE "count=[1-9]"; then
    note "  【红】首封 THREAT 没寄出（count=0），收件箱样本种不出来"
    G283_SEED=0
  else
    note "  G283 首封发出去的类型=THREAT（反提它做成威胁信）"
    m=$(pick_outbox_id "首封")
    note "  玩家 → 发件箱读到首封 id=$m（类型=THREAT）"
    if [ -n "$m" ]; then
      rep=$(vb_server_cmd "/worldbox diplo respond $m counter THREAT $AI_POLITY")
      note "  反提 #$m → THREAT（阴性样本）→ $rep"
    else
      note "  【红】面板读不到玩家刚发那封的编号，反提做不了"
      G283_SEED=0
    fi
  fi
  CANDS=$( { log_text | grep -aF "[diplo-pick]" | grep -oE "编号=[0-9]+" | cut -d= -f2; log_text | grep -aF "[diplo-target]" | grep -oE "编号=[0-9]+" | cut -d= -f2; } | grep -v -F -x "$AI_POLITY" | sort -u )
  note "  G283 阳性对照候选政体：${CANDS:-（无）}"
  SECOND_POLITY=""
  for c in $CANDS; do
    rep=$(vb_server_cmd "/execute as @a at @s run worldbox diplo send THREAT $c")
    note "  玩家试发 THREAT #$c（阳性对照候选）→ $rep"
    if echo "$rep" | grep -qE "count=[1-9]"; then SECOND_POLITY="$c"; break; fi
  done
  if [ -z "$SECOND_POLITY" ]; then
    SECOND_POLITY="$AI_POLITY"
    note "  【警告】候选政体都没寄出，阳性对照回退到首封政体 #$AI_POLITY（换时机）"
    rep=$(vb_server_cmd "/execute as @a at @s run worldbox diplo send THREAT $SECOND_POLITY")
    note "  玩家发 THREAT #$SECOND_POLITY（回退，阳性对照）→ $rep"
    if ! echo "$rep" | grep -qE "count=[1-9]"; then
      note "  【红】阳性对照的 THREAT 没寄出（count=0），阳性对照缺失"
      G283_SEED=0
    fi
  fi
  if [ "$G283_SEED" = 1 ]; then
    note "  G283 第二封发出去的类型=THREAT（阳性对照，政体=#$SECOND_POLITY）"
    # 第二封的编号必须比首封大（产品按编号递增分配）：等它出现且 != 首封编号，
    # 避免读件箱还没重画时的旧那封。
    if ! m2=$(wait_outbox_id_diff "$m" 30); then
      tap_diplo type-row-0 "催重画（第二封）" >/dev/null 2>&1 || true
      m2=$(wait_outbox_id_diff "$m" 20) || m2=""
    fi
    note "  玩家 → 发件箱读到第二封 id=$m2（类型=THREAT）"
    if [ -n "$m2" ] && [ "$m2" != "$m" ]; then
      rep=$(vb_server_cmd "/worldbox diplo respond $m2 counter PEACE $SECOND_POLITY")
      note "  反提 #$m2 → PEACE（阳性对照）→ $rep"
    else
      note "  【红】第二封没种出来或编号与首封相同（id=$m2，首封 id=$m），阳性对照缺失"
      G283_SEED=0
    fi
  fi
  if ! wait_log 'diplo-inbox' 40; then
    tap_diplo type-row-0 "催重画（收件箱）" >/dev/null 2>&1 || true
    wait_log 'diplo-inbox' 20 || true
  fi
  sleep 2
  tap_diplo type-row-0 "事项格第一格（再催一次重画）" || note "  【警告】催重画的点击没打上"
  sleep 2
  note "  G283 收件箱按键读数："
  log_text | grep -aF "[diplo-inbox]" | tail -20 | tee -a "$RESULT"
  note "  G283 发件箱读数："
  log_text | grep -aF "[diplo-outbox]" | tail -20 | tee -a "$RESULT"
fi
crop_vassals || true

echo "== 场景结束，产物 =="
ls -l "$OUT"