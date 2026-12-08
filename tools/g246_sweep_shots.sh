#!/usr/bin/env bash
# G246 取证：距离扫描截图（工具脚本，入库）。
#
# 问的问题：名牌的「距离剔除」门槛到底该卡在多少格？
#   #9 卡在 384 格（按世界层 0.8 倍小字推的，文字改到 GUI 层后前提已消失）；
#   本分支把门槛对齐到版面层 `NameplateTextLayout.layout()` 的 null 线，
#   等价到 1280 格 —— 但「版面排得下字」不等于「字还看得清」。
# 本脚本按监工要求把相机沿视线从城往后拉 50/120/300/600/900/1280 格，
# 每档拍「名牌开 / 名牌关」两张，交给 tools/g246_sweep_read.py 量牌高与字高。
#
# 机位：固定瞄准点 T=(540,86,730)，相机沿 T→(560,120,560) 的单位向量反向拉开距离 d，
#       所以 yaw/pitch 恒定、城恒在画面中心，唯一变的是距离（透视段 scale≈320/d）。
#       这个瞄准点来自 G240 实机校准（tools/g240_shots.sh 的 _q 段）。
#
# 拍前断言（与 g240_shots.sh 同口径）：已进沙盘（服务端日志出现 /worldbox leave 提示）、
# 每档差集至少 1 块牌且牌宽 >= MIN_PLATE_W 以外允许变窄（扫描本来就会变窄，不设下限）。
# 拍不出来直接 exit 7，绝不把旧图当证据留在盘上。
#
# 用法：bash tools/g246_sweep_shots.sh [serial]
# 输出：docs/debug_shots/nameplate-hd/sweep/<d>-on.png、<d>-off.png
set -eu
ROOT="C:/Users/Administrator/orca/workspaces/小游戏mod/geoduck"
M="/d/app/mc-ai-scaffold/bin/mcadb.cmd"
S="${1:-${MCADB_SERIAL:-Dev}}"
OUT="$ROOT/docs/debug_shots/nameplate-hd/sweep"
TMP="$ROOT/.tmp-hd/sweep"
LOG="$ROOT/run/logs/latest.log"
mkdir -p "$OUT" "$TMP"
# 横幅判据要按 GUI 像素量（G240 的整数倍基准就是 GUI 缩放），从 options.txt 取
GSCALE=$(grep -a "^guiScale:" "$ROOT/run/options.txt" 2>/dev/null | cut -d: -f2 | tr -d ' ')
GSCALE="${GSCALE:-2}"

TARGET=(540 86 730)
# 水平方向 = (基准相机 560,120,560 − 瞄准点) 的水平分量归一化。
# **不能沿带 +y 的斜线拉远**：相机抬高后 ViewState 的 auto 模式会判成 OVERVIEW（正交），
# 600 格以上拍的其实是「正交出框」，不是「距离剔除」（2026-12-07 23:07 实测 mode=ORTHO w=1.00）。
UDIR=(0.114604 0.194836 -0.974183)
# 相机离地高度上限：dy ≤ 40 格，保证 auto 一直判 PERSPECTIVE
CAM_RISE_MAX=40
CAM_RISE_K=0.13
DISTS="${G246_DISTS:-50 120 300 600 900 1280}"
# 冻结噪声底上限（%）：同状态连拍两张的变化像素占比。参考值 0.5%~2%
# （云/水/生物走动 + 天数文字），超过 4% 说明时间/天气/云真的在动，差集不可信。
NOISE_MAX_PCT="${NOISE_MAX_PCT:-4.0}"

json_esc() { local s="$1"; s=${s//\\/\\\\}; s=${s//\"/\\\"}; printf '%s' "$s"; }
scmd() { "$M" -s "$S" call mc.runCommand "{\"command\":\"$(json_esc "$1")\"}" >/dev/null 2>&1; }
scmd_soft() { "$M" -s "$S" call mc.runCommand "{\"command\":\"$(json_esc "$1")\"}" >/dev/null 2>&1 || true; }

shot() { # 先删再拍：客户端死了会留上一轮的旧图当证据
  rm -f "$1"
  "$M" -s "$S" shot -o "$1" >/dev/null 2>&1 || true
  [ -s "$1" ] || { echo "  [FATAL] 截图失败（客户端死了？）：$1" >&2; exit 7; }
  # 每张图都留一枚诊断指纹：只有「这张图拍完那一秒」的诊断行才算这档的读数。
  # 原先拿日志最后一行诊断当整档读数，会把 5 秒节拍错开后的 0 牌脏行读进来。
  # 记日志字节偏移：日志是 GB18030，中文模式 grep 永远 0 行，不能靠行号数
  local off; off=$(stat -c%s "$LOG" 2>/dev/null || echo 0)
  printf '%s	%s
' "$1" "${off:-0}" >>"$TMP/diaglines.tsv"
}

# 取某张图拍完那一刻之前的最后一条诊断行（按字节偏移截断再解码，不靠中文 grep）。
# 解析全在 tools/g246_diag.py 里（日志 GB18030，中文字面经 shell 变量必成乱码），
# 这里只回 ASCII 六字段：<模式> <相机> <牌子> <候选> <画> <剔除>。
diag_at() { # 参数：截图文件
  local off; off=$(awk -F'	' -v f="$1" '$1==f{print $2}' "$TMP/diaglines.tsv" | tail -1)
  [ -n "${off:-}" ] || return 0
  python "$ROOT/tools/g246_diag.py" --log "$LOG" --offset "$off" --shell 2>/dev/null || true
}

# 诊断行 5 秒一条：落位后等满一个节拍再读，读到的才是「这个机位」那一帧
diag_fresh() {
  local off; off=$(stat -c%s "$LOG" 2>/dev/null || echo 0)
  python "$ROOT/tools/g246_diag.py" --log "$LOG" --offset "${off:-0}" --shell 2>/dev/null || true
}

ccmd_checked() {
  local cmd="$1" out exec i
  for i in 1 2 3; do
    out=$("$M" -s "$S" call client.command "{\"command\":\"$cmd\"}" 2>/dev/null || true)
    # 内联多行 python 在 bash 单引号里会断成语法错（2026-12-08 实测），改用独立脚本
    exec=$(printf '%s' "$out" | python "$ROOT/tools/g246_json.py" --field executed 2>/dev/null || true)
    if [ "$exec" = "client" ]; then echo "  [ok] $cmd → executed=client"; return 0; fi
    sleep 1
  done
  echo "  [FATAL] $cmd 3 次都没落到客户端命令树：$out" >&2
  exit 2
}

log_mark() { wc -l < "$LOG" | tr -d ' '; }
log_assert() {
  local pat="$1" desc="$2" mark="$3"
  sleep 1
  if tail -n +"$(($mark + 1))" "$LOG" | grep -a -q "$pat"; then
    echo "  [ok] 日志里出现 $pat（$desc）"
  else
    echo "  [FATAL] 日志里没出现 $pat（$desc）" >&2
    exit 3
  fi
}

# 横幅在场断言（监工 2026-12-08 要求）：on 图里必须能定位出「视角被强制」横幅，
# 定位不到就说明这一档 force=near 没生效、拍的可能不是透视段 → 整档废图。
# 横幅由 SandboxHud.renderForcedBanner 无条件画（/worldbox ui hud off 关不掉它），
# 所以关 HUD 的扫描图里照样有，判据与 g240_shots.sh 的正交段同一套。
banner_assert() { # 参数：on 图  距离
  local shot_file="$1" d="$2"
  if ! python "$ROOT/tools/g240_banner.py" --shot "$shot_file" --gui-scale "$GSCALE" \
       --banner-only --json "$TMP/banner-${d}.json" >"$TMP/banner-${d}.txt" 2>&1; then
    echo "  [FATAL] ${d} 格 on 图里定位不到「视角被强制」横幅，这一档废图（详见 $TMP/banner-${d}.txt）" >&2
    BANNER_BAD=1
  else
    echo "  [ok] ${d} 格 on 图横幅在场：$(grep -a '横幅带' "$TMP/banner-${d}.txt" | head -1)"
  fi
}

# 冻结复核（监工 2026-12-08 要求）：远档同状态再拍一张 off2，量「动画噪声底」。
# 时间/天气/云/天数在两张之间动没动，就是这个数；噪声底超标说明差集不可信。
noise_floor() { # 参数：距离  off 图  off2 图
  local d="$1" a="$2" b="$3" out frac
  out=$(python "$ROOT/tools/g246_noise.py" --a "$a" --b "$b" 2>/dev/null || true)
  [ -n "$out" ] || { echo "  [warn] ${d} 格噪声底量不出来（off2 缺失？）" >&2; return 0; }
  frac=$(printf '%s' "$out" | sed -n 's/.*frac=\([0-9.]*\)%.*/\1/p')
  echo "  [info] ${d} 格冻结噪声底（off vs off2，同状态同间隔）：$out"
  printf '%s\t%s\n' "$d" "$out" >>"$TMP/noise.tsv"
  if [ -n "$frac" ] && awk -v f="$frac" -v m="$NOISE_MAX_PCT" 'BEGIN{exit !(f>=m)}'; then
    echo "  [FATAL] ${d} 格噪声底 ${frac}% ≥ ${NOISE_MAX_PCT}%：时间/天气/云在两张之间动了，差集不可信" >&2
    NOISE_BAD=1
  fi
}

echo "== 进世界（sandbox 存档 shape） =="
# 已经在世界内就别再 enterWorld：重复调用会把玩家丢回主世界、sandbox 状态与投影一起失效
# （2026-12-07 实测：g240_shots.sh 刚跑完时再 enterWorld，随后 view info 报 active=false）。
already=$("$M" -s "$S" call mc.getWorldInfo 2>/dev/null || true)
if echo "$already" | grep -q '"dimension"'; then
  echo "  [ok] 已在世界内，跳过 enterWorld"
else
  "$M" -s "$S" call client.enterWorld world=shape >/dev/null 2>&1 || true
  for i in $(seq 1 40); do
    info=$("$M" -s "$S" call mc.getWorldInfo 2>/dev/null || true)
    if echo "$info" | grep -q '"dimension"'; then
      echo "  [ok] 世界已加载（第 $i 次探测）"; break
    fi
    sleep 2
    [ "$i" = 40 ] && { echo "  [FATAL] 80 秒还没进世界：$info" >&2; exit 4; }
  done
fi
sleep 3

echo "== 冻结世界、进沙盘 =="
scmd_soft "/execute as @a run gamemode spectator"
scmd "/gamerule doDaylightCycle false"
scmd "/gamerule doWeatherCycle false"
scmd "/time set 6000"
scmd "/weather clear"
scmd_soft "/execute as @a run data merge entity @s {NoGravity:1b}"
scmd "/worldbox ui hud off"
scmd "/worldbox ui select none"
scmd "/worldbox ui labels on"
# 事件日志 / 选中面板必须关：EventLogPanel 每 tick 在 AUI 里 Document.create 一份，
# 客户端堆几分钟就 OutOfMemoryError 掉出世界（2026-12-07 实测，栈顶 EventLogPanel.ensureDocument:126）。
scmd "/worldbox log off"
scmd "/worldbox ui panel off"
# 进沙盘要重试：刚换世界/刚被回收过时第一发 /worldbox enter 偶尔不落地（source 不对或还没 tick）
SANDBOX_OK=0
for i in $(seq 1 10); do
  # mark 必须在发命令**之前**取：/worldbox leave 那句是 enter 的输出，取晚了就永远匹配不到
  # （2026-12-07 22:01 实测，十次全假红）
  MARK0=$(log_mark)
  scmd "/execute as @a run worldbox enter"; sleep 2
  ccmd_checked "/worldbox view info"
  sleep 1.5
  if tail -n +"$(($MARK0 + 1))" "$LOG" | grep -a -q "/worldbox leave"; then
    echo "  [ok] 已进沙盘、投影激活（第 $i 次）"; SANDBOX_OK=1; break
  fi
  echo "  [warn] 第 $i 次还没进沙盘（/worldbox leave 提示未出现），重试"
done
[ "$SANDBOX_OK" = 1 ] || { echo "  [FATAL] 10 次都没进沙盘：/worldbox enter 一直没触发 /worldbox leave 提示" >&2; exit 3; }
ccmd_checked "/worldbox view force auto"
sleep 2

echo "== 距离扫描（$DISTS 格）=="
: >"$TMP/modes.tsv"
: >"$TMP/diaglines.tsv"
# 每档一行（TAB，全 ASCII）：距离 模式 相机 牌子 候选 画 剔除 差集块数 → g246_sweep_read.py 出表
: >"$TMP/diag.tsv"
MODE_BAD=0
CULL_BAD=0
BANNER_BAD=0
NOISE_BAD=0
# 每档一行（TAB）：距离  <g246_noise.py 的整行读数> → 报告里当冻结证据
: >"$TMP/noise.tsv"
for D in $DISTS; do
  read -r CX CY CZ < <(python - "$D" "${TARGET[@]}" "${UDIR[@]}" "$CAM_RISE_MAX" "$CAM_RISE_K" <<'PY'
import sys, math
d = float(sys.argv[1])
tx, ty, tz = (float(v) for v in sys.argv[2:5])
ux, uy, uz = (float(v) for v in sys.argv[5:8])
rise_max, rise_k = float(sys.argv[8]), float(sys.argv[9])
# 只取水平分量：相机沿地面平移，抬高量封顶 → auto 模式不会切到正交
h = math.hypot(ux, uz) or 1.0
print("%.2f %.2f %.2f" % (tx + ux / h * d, ty + min(rise_max, rise_k * d), tz + uz / h * d))
PY
)
  echo "-- ${D} 格：相机 ($CX, $CY, $CZ) → 瞄准 (${TARGET[0]}, ${TARGET[1]}, ${TARGET[2]})"
  # 模式钉死：auto 会随相机距离/高度自己切正交，必须每档显式 force near（NEAR 就是透视段）
  MARKF=$(log_mark)
  ccmd_checked "/worldbox view force near"
  sleep 2   # force 的渐变 300 ms；force= 只在 info 行里，必须再发一次 info 才能断言
  ccmd_checked "/worldbox view info"
  log_assert "force=near" "钉死透视段投影" "$MARKF"
  sleep 1
  python "$ROOT/tools/g240_aim.py" --serial "$S" -- "$CX" "$CY" "$CZ" "${TARGET[0]}" "${TARGET[1]}" "${TARGET[2]}" >/dev/null
  sleep 2
  python "$ROOT/tools/g240_aim.py" --serial "$S" -- "$CX" "$CY" "$CZ" "${TARGET[0]}" "${TARGET[1]}" "${TARGET[2]}" >/dev/null
  # 诊断行 5 秒一条：落位后等满一个节拍，读到的才是「这个机位」那一帧
  sleep 5.5
  read -r MODE CAM PLATES CANDS DRAWN CULLED <<<"$(diag_fresh)"
  MODE=${MODE:-}; CAM=${CAM:-?}
  PLATES=${PLATES:-0}; CANDS=${CANDS:-0}; DRAWN=${DRAWN:-0}; CULLED=${CULLED:-0}
  if [ "$MODE" != "PERSPECTIVE" ]; then
    echo "  [FATAL] ${D} 格投影模式是 ${MODE:-未知}（相机 $CAM）：这一档测的是出框不是剔除，读数作废" >&2
    MODE_BAD=1
  fi
  # 600/900/1280 必须「整块不画」：本帧画 0 且距离剔除 >=1，不接受「画了但小」
  if [ "$D" -ge 600 ] && ! { [ "$DRAWN" -eq 0 ] && [ "$CULLED" -ge 1 ]; }; then
    echo "  [FATAL] ${D} 格该整块不画（画 0 / 剔 >=1），实测 画 $DRAWN / 剔 $CULLED —— 门槛没生效" >&2
    CULL_BAD=1
  fi
  # 50/120/300 近档必须有牌在画（牌宽/字高由 g246_sweep_read.py 量图断言）
  if [ "$D" -le 300 ] && [ "$DRAWN" -lt 1 ]; then
    echo "  [FATAL] ${D} 格本帧画 0 块：近处不该被剔除" >&2
    CULL_BAD=1
  fi
  # 远档两张差集要干净：拍前再钉一次时间与天气（天锁了也不改画质，但天数/云动了会污染差集）
  if [ "$D" -ge 600 ]; then
    scmd "/time set 6000"; scmd "/weather clear"; sleep 1
  fi
  scmd "/worldbox ui labels off"; sleep 1
  shot "$OUT/${D}-off.png"
  if [ "$D" -ge 600 ]; then
    # 同状态再拍一张（间隔与 off→on 同量级）：量出来的就是动画噪声底（云/水/生物/天数），
    # 没有这张，差集里剩下几块碎块就分不清是「还在画的小牌」还是「世界在动」。
    sleep 1.2
    shot "$OUT/${D}-off2.png"
    noise_floor "$D" "$OUT/${D}-off.png" "$OUT/${D}-off2.png"
  fi
  scmd "/worldbox ui labels on"; sleep 1.2
  shot "$OUT/${D}-on.png"
  # 横幅不在 = 这一档根本不是透视段（可能是 auto 切到了正交），整档废图
  banner_assert "$OUT/${D}-on.png" "$D"
  python "$ROOT/tools/g240_plate_boxes.py" "$OUT/${D}-off.png" "$OUT/${D}-on.png" >"$TMP/${D}-boxes.txt" 2>&1 || true
  NB=$(grep -ac 'x=' "$TMP/${D}-boxes.txt" || true)
  echo "  [info] ${D} 格：差集 ${NB} 块牌"
  tail -n 1 "$TMP/${D}-boxes.txt" | sed 's/^/    /'
  diag_at "$OUT/${D}-on.png" | sed 's/^/    /' || true
  [ "${NB:-0}" -ge 1 ] || echo "  [warn] ${D} 格差集里没有牌（超出剔除线或跑出画面都可能是原因，读数表会写）"
  # 第 8 列 = 差集块数（0 表示这一档画面上根本没有牌）
  printf '%s	%s	%s	%s	%s	%s	%s	%s
' "$D" "$MODE" "$CAM" \
    "$PLATES" "$CANDS" "$DRAWN" "$CULLED" "${NB:-0}" >>"$TMP/diag.tsv"
done

echo "== 收尾：恢复重力与名牌开关 =="
scmd_soft "/execute as @a run data merge entity @s {NoGravity:0b}"
scmd_soft "/worldbox view force auto"
scmd "/worldbox log on"
scmd "/worldbox ui panel on"
scmd "/worldbox ui labels on"
scmd "/worldbox ui hud on"
echo "== 文件 =="
ls -la "$OUT" | grep -a png || true
if [ "$MODE_BAD" = 1 ]; then
  echo "  [FATAL] 有档位的投影模式不是 PERSPECTIVE（见 $TMP/modes.tsv），整批扫描作废" >&2
  exit 1
fi

if [ "${CULL_BAD:-0}" = 1 ]; then
  echo "  [FATAL] 有档位的画牌数/剔除数不符合新门槛（见上），整批扫描作废" >&2
  exit 8
fi
if [ "${BANNER_BAD:-0}" = 1 ]; then
  echo "  [FATAL] 有档位的 on 图里定位不到「视角被强制」横幅，透视段没钉住，整批扫描作废" >&2
  exit 9
fi
if [ "${NOISE_BAD:-0}" = 1 ]; then
  echo "  [FATAL] 有档位的冻结噪声底超标（见下），差集被时间/天气/云污染，整批扫描作废" >&2
  exit 10
fi
echo "== 每档冻结噪声底（$TMP/noise.tsv，远档才有）=="
cat "$TMP/noise.tsv"
echo "== 每档诊断读数（$TMP/diag.tsv）=="
cat "$TMP/diag.tsv"
