#!/usr/bin/env bash
# Item 246 对照：同一套判据，喂「改前形态」的折行读数必须判红；喂「改后形态」一条都不许红。
#
# 为什么不在改前分支上重跑一遍云端场景：坏形态是逐 tick 正反馈收缩出来的，它依赖每一 tick
# 的渲染宽（`允许宽` 等于上一 tick 折出来的最宽行），而且字体度量每台机器都不同——重跑一遍
# 摆不出同一个环。旧产物里的行宽序列本身就是这个环的证据，所以照 item 216 的先例做对照：
# 同一份判据、同样的常量，只换输入——把改前产物里**原文照抄**的读数喂进去。
#
# 本脚本判的是「一·五·三」那五条读数各自的判定，不是整份门禁的 verdict：
# 面板几何、像素差分那几条要吃 frames / rect.tsv / boxes.tsv，这里不提供（它们有自己的对照
# item216-diplo-gate-before.sh），本来就会红，掺进来只是噪音、还会让「为什么红」说不清。
#
# 用例甲（改前形态，读数原文来自 run 的 item216-diplo 产物）：
#   alliance-line-0 的 允许宽 172.2 → 163.2 → 154.2 → 125.1，末态文本一字一行、`、` 独占一行。
#   期望 甲/乙/丙/丁/戊-2 五条**全部判红**。
# 用例乙（改后形态）：折宽 179.5 恒定、允许宽 只从 172.2 落到 163.2 一次、三行且国家名完整。
#   期望这五条**一条都不红**——证判据不是恒红的摆设。
#
# 输出：$VB_OUT_DIR/item246-wrap-gate-before.txt（含两个用例的读数原文）；
# 两个用例都符合期望 → verdict=GREEN、退出码 0。
set +e

OUT_DIR="${VB_OUT_DIR:-build}"
WORK="${OUT_DIR}/item246-before"
GATE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/item216-diplo-gate.sh"
OUT="${OUT_DIR}/item246-wrap-gate-before.txt"
mkdir -p "$OUT_DIR"
rm -rf "$WORK"
mkdir -p "$WORK/before" "$WORK/after"
: >"$OUT"
code=0
note() { echo "$*" | tee -a "$OUT"; }
bad() { echo "【红】$*" | tee -a "$OUT"; code=1; }

if [ ! -f "$GATE" ]; then
  bad "找不到判据 $GATE（本脚本必须和它在同一目录）"
  note "verdict=RED"
  exit 1
fi

# ---------------------------------------------------------------- 改前形态
cat >"$WORK/before/client.log" <<'LOG'
[00:48:42] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: [diplo-alliance] 行=alliance-line-0 渲染宽=357.0 允许宽=172.2 行数=3 该折行数=4 最宽行=163.2 截断=no 空白=pre-wrap AUI折宽=172.2 文本=乙丙盟 (level 1), members 乙国、丙国、
[00:48:42] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: 己国 · this level's bonus not 
[00:48:42] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: implemented
[00:48:43] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: [diplo-alliance] 行=alliance-line-0 渲染宽=357.0 允许宽=163.2 行数=4 该折行数=5 最宽行=154.2 截断=no 空白=pre-wrap AUI折宽=163.2 文本=乙丙盟 (level 1), members 乙国、丙国
[00:48:43] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: 、
[00:48:43] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: 己国 · this level's bonus not 
[00:48:43] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: implemented
[00:48:44] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: [diplo-alliance] 行=alliance-line-0 渲染宽=357.0 允许宽=154.2 行数=5 该折行数=6 最宽行=145.2 截断=no 空白=pre-wrap AUI折宽=154.2 文本=乙丙盟 (level 1), members 乙国、丙
[00:48:44] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: 国
[00:48:44] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: 、
[00:48:44] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: 己国 · this level's bonus not 
[00:48:44] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: implemented
[00:48:45] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: [diplo-alliance] 行=alliance-line-0 渲染宽=357.0 允许宽=125.1 行数=9 该折行数=9 最宽行=125.1 截断=no 空白=pre-wrap AUI折宽=125.1 文本=乙丙盟 (level 1), members 
[00:48:45] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: 乙
[00:48:45] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: 国
[00:48:45] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: 、
[00:48:45] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: 丙
[00:48:45] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: 国
[00:48:45] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: 、
[00:48:45] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: 己国 · this level's bonus not 
[00:48:45] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: implemented
LOG

# ---------------------------------------------------------------- 改后形态
cat >"$WORK/after/client.log" <<'LOG'
[00:48:52] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: [diplo-alliance] 行=alliance-line-0 渲染宽=329.0 允许宽=172.2 折宽=179.5 行数=3 该折行数=3 最宽行=163.2 截断=no 空白=pre-wrap AUI折宽=163.2 文本=乙丙盟 (level 1), members 乙国、丙国、
[00:48:52] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: 己国 · this level's bonus not 
[00:48:52] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: implemented
[00:48:53] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: [diplo-alliance] 行=alliance-line-0 渲染宽=329.0 允许宽=163.2 折宽=179.5 行数=3 该折行数=3 最宽行=163.2 截断=no 空白=pre-wrap AUI折宽=163.2 文本=乙丙盟 (level 1), members 乙国、丙国、
[00:48:53] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: 己国 · this level's bonus not 
[00:48:53] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: implemented
[00:48:54] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: [diplo-alliance] 行=alliance-line-0 渲染宽=329.0 允许宽=163.2 折宽=179.5 行数=3 该折行数=3 最宽行=163.2 截断=no 空白=pre-wrap AUI折宽=163.2 文本=乙丙盟 (level 1), members 乙国、丙国、
[00:48:54] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: 己国 · this level's bonus not 
[00:48:54] [Render thread/INFO] [co.yu.wo.cl.ui.DiplomacyScreen/]: implemented
LOG

run_case() { # <用例目录名> <日志> → 打印判据报告路径
  local dir="$1" log="$2"
  # 内层门禁的输出单独落到用例目录：它自己也要打一行 verdict=，混进本报告会让「本报告的 verdict」
  # 读成红的（它还要吃截图 / 矩形 / 像素读数，这里没给，那几条本来就红）。
  VB_OUT_DIR="$WORK/$dir" VB_SHOT_DIR="$WORK/$dir/shots" VB_RUN_LOG="$log" VB_SKIP_PIP=1 \
    bash "$GATE" >"$WORK/$dir/gate-stdout.txt" 2>&1
  # 这里不能走 note()：note 会同时写 stdout，而被 $(run_case) 摘走的就是 stdout，
  # 多一行就会让调用方把「路径 + 这一行」当成文件名。
  printf '  -- 内层判据（item216-diplo-gate.sh，同一份）自报 %s\n' \
    "$(grep -a -m1 '^verdict=' "$WORK/$dir/gate-stdout.txt" 2>/dev/null || echo 'verdict=?')" >>"$OUT"
  echo "$WORK/$dir/item216-diplo-gate.txt"
}

check_tag() { # <报告> <判据标签> <该是 red 还是 notred>
  local file="$1" tag="$2" must="$3" line verdict
  line=$(grep -a -F -- "$tag" "$file" 2>/dev/null | head -1)
  if [ -z "$line" ]; then
    bad "报告里找不到「$tag」这条读数（判据被改名或没跑到？）"
    return
  fi
  case "$line" in
    *【红】*) verdict=red ;;
    *) verdict=notred ;;
  esac
  if [ "$verdict" = "$must" ]; then
    note "  ok $tag → $verdict（该 $must）"
  else
    bad "$tag → $verdict，该 $must：$line"
  fi
}

dump_section() { # <报告> <用例名>
  local file="$1" name="$2" l
  note "  ---- $name 的「一·五·三」读数原文 ----"
  grep -a -e '重建读数' -e '甲 非末行' -e '乙 无孤立分隔符' -e '丙 乙国同在一行' \
    -e '丁 联盟行' -e '戊-1 折宽恒等' -e '戊-2 允许宽不逐 tick 收缩' \
    -e '附 入参原文' "$file" 2>/dev/null \
    | while IFS= read -r l; do note "    $l"; done
}

TAGS='甲 非末行>=2字
乙 无孤立分隔符
丙 乙国同在一行
丁 联盟行<=4行
戊-2 允许宽不逐 tick 收缩'

note "== 改前形态对照：同一套判据，只换输入 =="
REP=$(run_case before "$WORK/before/client.log")
if [ ! -f "$REP" ]; then
  bad "用例甲没产出判据报告（判据自己崩了？看上面的输出）"
else
  note "用例甲 改前形态（允许宽 172.2 → 163.2 → 154.2 → 125.1，末态一字一行）：五条都该红"
  while IFS= read -r tag; do
    [ -n "$tag" ] && check_tag "$REP" "$tag" red
  done <<<"$TAGS"
  dump_section "$REP" "改前形态"
fi

note ""
note "== 改后形态对照：同一段判据，输入换成修好后的读数 =="
REP=$(run_case after "$WORK/after/client.log")
if [ ! -f "$REP" ]; then
  bad "用例乙没产出判据报告（判据自己崩了？看上面的输出）"
else
  note "用例乙 改后形态（折宽 179.5 恒定、允许宽 只落一次、三行且乙国完整）：五条一条都不该红"
  while IFS= read -r tag; do
    [ -n "$tag" ] && check_tag "$REP" "$tag" notred
  done <<<"$TAGS"
  dump_section "$REP" "改后形态"
fi

verdict=RED
[ "$code" -eq 0 ] && verdict=GREEN
# 报告文件里只留一行 verdict=，且是本脚本的结论；内层的已经单独落到用例目录了。
printf 'verdict=%s\n' "$verdict" >>"$OUT"
{
  echo "### Item 246 改前形态对照"
  echo '```'
  cat "$OUT"
  echo '```'
  echo "verdict=${verdict}"
} >>"${GITHUB_STEP_SUMMARY:-/dev/null}"

echo
cat "$OUT"
echo "verdict=${verdict}"
exit "$code"
