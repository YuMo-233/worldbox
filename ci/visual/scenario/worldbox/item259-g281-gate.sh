#!/usr/bin/env bash
# item 259 G281：事项格逐个点选（八种各一格，单击即选）。
# 判据主张：八种信件事项各占一格、都能点；点「附庸」当前事项就变附庸，再点「解除附庸」就变解除附庸，
# 不是循环翻页只转一格，也不是点了没反应。
# 只读产品自己吐的 [diplo-kind] 探针行，不读像素、不点第二遍。
set -u
set +e
GATE_DIR="$(cd "$(dirname "$0")" && pwd)"
OUT_DIR="${VB_OUT_DIR:-$GATE_DIR/item-out}"
mkdir -p "$OUT_DIR"
PY=""
for c in python3 python; do
  if command -v "$c" >/dev/null 2>&1 && "$c" -c "import sys" >/dev/null 2>&1; then
    PY="$c"
    break
  fi
done
if [ -z "$PY" ]; then
  echo "verdict=RED"
  echo "【红】机器上没有可用的 python（判据脚本要跑）"
  exit 1
fi
OUT="$OUT_DIR/item259-g281-gate.txt"
: >"$OUT"
note() { printf "%s\n" "$*" | tee -a "$OUT"; }

judge() { # <日志文件>；输出到 stdout，退出码 0=GREEN 1=RED
  "$PY" - "$1" <<'PY'
import re, sys

raw = open(sys.argv[1], "rb").read().decode("utf-8", "replace")
kinds = []
cur = []
for line in raw.splitlines():
    if "[diplo-kind] 序号=" in line:
        m = re.search(r"序号=(\d+) 行=type-row-(\d+) 名字=(.*)$", line)
        if m:
            kinds.append((int(m.group(1)), int(m.group(2)), m.group(3)))
    if "[diplo-kind] 当前=" in line:
        m = re.search(r"\[diplo-kind\] 当前=(.+?) 当前行=type-row-(-?\d+)", line)
        if m:
            cur.append((int(m.group(2)), m.group(1)))

# 面板每帧重画，同一份读数会重复很多遍：按序号去重，保留最后一次；
# 当前事项把连续重复的合成一条，只看「变了几次、变成什么」。
by_seq = {}
for seq, idx, name in kinds:
    by_seq[seq] = (seq, idx, name)
kinds = [by_seq[s] for s in sorted(by_seq)]
merged = []
for item in cur:
    if not merged or merged[-1] != item:
        merged.append(item)
cur = merged
fails = []

def ok(msg):
    print("  通过：" + msg)

def bad(msg):
    fails.append(msg)
    print("  未过：" + msg)

print("  事项格读数 %d 条" % len(kinds))
for seq, idx, name in kinds:
    print("    序号=%d 行=type-row-%d 名字=%s" % (seq, idx, name))
print("  当前事项读数 %d 条" % len(cur))
for idx, name in cur:
    print("    当前=%s 当前行=type-row-%d" % (name, idx))

if len(kinds) != 8:
    bad("事项格不是 8 个而是 %d 个（八种事项要各占一格）" % len(kinds))
else:
    seqs = [s for s, _, _ in kinds]
    idxs = [i for _, i, _ in kinds]
    if seqs != list(range(1, 9)):
        bad("序号不是 1..8：%s" % seqs)
    elif idxs != list(range(0, 8)):
        bad("八个格子不是 type-row-0..7 各一次：%s" % idxs)
    elif any(n in ("", "-") for _, _, n in kinds):
        bad("有格子没印出事项名")
    else:
        ok("八种事项各占一格（序号 1..8，行 type-row-0..7，每格都有名字）")

if not cur:
    bad("没报「当前事项」（点完没读数）")
else:
    order = [i for i, _ in cur]
    if len(cur) < 2:
        bad("当前事项只报了 %d 次：点两下应当变两次" % len(cur))
    if 5 not in order:
        bad("点第 6 格（附庸）之后当前行没变成 type-row-5，实际序列：%s" % order)
    if 7 not in order:
        bad("点第 8 格（解除附庸）之后当前行没变成 type-row-7，实际序列：%s" % order)
    if 5 in order and 7 in order:
        if order.index(5) < order.index(7):
            ok("先点第 6 格变 type-row-5，再点第 8 格变 type-row-7（先后对）")
        else:
            bad("两次点击的先后颠倒了：%s" % order)
    # 实验段之后场景还会点一格来催面板重画（当前事项会回到 type-row-0），那不是这条门禁的读数；
    # 只看「点出 5 之后」那一段，尾巴上不属于 5/7 的读数一律算催重画的噪声剪掉。
    if 5 in order:
        seg = order[order.index(5):]
        while len(seg) > 1 and seg[-1] not in (5, 7):
            seg.pop()
        if seg and seg[-1] == 7:
            ok("最后一格停在刚点的 type-row-7（单击即选，不是循环翻页）")
        else:
            bad("点「解除附庸」之后当前事项没停在 type-row-7，那段读数是：%s" % seg)

print("工具结论=" + ("RED" if fails else "GREEN"))
sys.exit(1 if fails else 0)
PY
}

run_judge() { # <日志> <说明>
  local out rc
  out=$(judge "$1")
  rc=$?
  note "—— $2 ——"
  printf "%s\n" "$out" | tee -a "$OUT"
  return "$rc"
}

if [ "$#" -gt 0 ] && [ "$1" = "--check-self" ]; then
  SELF="$OUT_DIR/self-g281"
  rm -rf "$SELF"
  mkdir -p "$SELF"
  cat >"$SELF/before.log" <<'LOG'
[worldbox] [diplo-kind] 当前=宣战 当前行=type-row-0
LOG
  cat >"$SELF/after.log" <<'LOG'
[worldbox] [diplo-kind] 序号=1 行=type-row-0 名字=宣战
[worldbox] [diplo-kind] 序号=2 行=type-row-1 名字=求和
[worldbox] [diplo-kind] 序号=3 行=type-row-2 名字=结盟
[worldbox] [diplo-kind] 序号=4 行=type-row-3 名字=解除同盟
[worldbox] [diplo-kind] 序号=5 行=type-row-4 名字=背叛
[worldbox] [diplo-kind] 序号=6 行=type-row-5 名字=附庸
[worldbox] [diplo-kind] 序号=7 行=type-row-6 名字=威胁
[worldbox] [diplo-kind] 序号=8 行=type-row-7 名字=解除附庸
[worldbox] [diplo-kind] 当前=附庸 当前行=type-row-5
[worldbox] [diplo-kind] 当前=解除附庸 当前行=type-row-7
LOG
  run_judge "$SELF/before.log" "自身检查①改动前的日志（应当判红）"
  rc_before=$?
  run_judge "$SELF/after.log" "自身检查②改动后的日志（应当判绿）"
  rc_after=$?
  note ""
  note "自身检查：改动前退出码=$rc_before（判红要求 1，不能是 2=崩溃），改动后退出码=$rc_after（判绿要求 0）"
  self=0
  if [ "$rc_before" -ne 1 ]; then note "【红】改动前那条没有判红，或退出码是 2"; self=1; fi
  if [ "$rc_after" -ne 0 ]; then note "【红】改动后那条没有判绿"; self=1; fi
  exit "$self"
fi

LOG="${VB_RUN_LOG:-}"
if [ -z "$LOG" ] || [ ! -f "$LOG" ]; then
  note "【红】拿不到运行日志（VB_RUN_LOG=$LOG）"
  echo "verdict=RED"
  exit 1
fi
run_judge "$LOG" "实跑读数"
rc=$?
if [ "$rc" -eq 0 ]; then
  echo "verdict=GREEN"
  exit 0
fi
echo "verdict=RED"
exit 1