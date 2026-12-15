#!/usr/bin/env bash
# item 259 G280：目标行点选（选谁就是谁）。
# 判据主张：面板把可写信对象列成可点的行，点第 N 行之后，真正要寄出去的那个编号就是第 N 行
# 上印着的那个编号 —— 不是别的行，也不是输入框里残留的旧值。
# 只读产品自己吐的探针行（[diplo-target] 与 [diplo-pick]），不读像素、不点第二遍。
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
OUT="$OUT_DIR/item259-g280-gate.txt"
: >"$OUT"
note() { printf "%s\n" "$*" | tee -a "$OUT"; }

judge() { # <日志文件>；输出到 stdout，退出码 0=GREEN 1=RED
  "$PY" - "$1" <<'PY'
import re, sys

raw = open(sys.argv[1], "rb").read().decode("utf-8", "replace")
rows = []
picks = []
for line in raw.splitlines():
    if "[diplo-target] 第=" in line:
        m = re.search(r"第=(\d+) 行=target-line-(\d+) 编号=(\d+) 名字=(\S*)", line)
        if m:
            rows.append((int(m.group(2)), int(m.group(3)), m.group(4)))
    if "[diplo-pick] 编号=" in line:
        m = re.search(r"\[diplo-pick\] 编号=(\d+) 当前=(\d+) 输入=(\S*)", line)
        if m:
            picks.append((int(m.group(1)), int(m.group(2)), m.group(3)))

fails = []

def ok(msg):
    print("  通过：" + msg)

def bad(msg):
    fails.append(msg)
    print("  未过：" + msg)

print("  对象行读数 %d 条" % len(rows))
for idx, pid, name in rows:
    print("    第%d行 target-line-%d 编号=%d 名字=%s" % (idx + 1, idx, pid, name or "(空)"))
print("  点选读数 %d 条" % len(picks))
for pid, cur, typed in picks:
    print("    点到编号=%d 当前targetPolity=%d 输入框=%s" % (pid, cur, typed or "(空)"))

ids = [p for _, p, _ in rows]
if len(rows) < 2:
    bad("可点的对象行不足 2 条（判据要至少两条才谈得上「点第 N 行」）")
else:
    ok("对象行 %d 条（≥2）" % len(rows))
    if all(n not in ("", "-") for _, _, n in rows):
        ok("每条对象行都既有编号又有名字")
    else:
        bad("有对象行名字是空的：%s" % [(i, n) for i, _, n in rows if n in ("", "-")])

if len(picks) < 2:
    bad("点选读数不足 2 条：没真点过，或点完没报读数")
else:
    ok("点选读数 %d 条" % len(picks))
    mism = [(a, b) for a, b, _ in picks if a != b]
    if mism:
        bad("点完「刚点到的编号」和「真要寄出去的编号」对不上：%s" % mism)
    else:
        ok("每次点完，刚点到的编号就是要寄出去的编号")
    got = sorted({a for a, _, _ in picks})
    unknown = [g for g in got if g not in ids]
    if unknown:
        bad("点到的编号不在对象行里：%s" % unknown)
    elif len(got) < 2:
        bad("两次点的是同一行（编号 %s），证明不了逐行可点" % got)
    else:
        ok("点到了两条不同的对象行：%s，且都来自对象行清单" % got)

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
  SELF="$OUT_DIR/self-g280"
  rm -rf "$SELF"
  mkdir -p "$SELF"
  cat >"$SELF/before.log" <<'LOG'
[worldbox] [diplo-target] 第=1 行=target-line-0 编号=2 名字=乙国 立场=neutral 兵力=95 城=3 藩属=- 立场文本=中立 藩属文本=- 文本=乙国（2 号）
[worldbox] [diplo-target] 第=2 行=target-line-1 编号=3 名字=丙国 立场=my_vassal 兵力=40 城=1 藩属=2 立场文本=我是其宗主 藩属文本=- 文本=丙国（3 号）
LOG
  cat >"$SELF/after.log" <<'LOG'
[worldbox] [diplo-target] 第=1 行=target-line-0 编号=2 名字=乙国 立场=neutral 兵力=95 城=3 藩属=- 立场文本=中立 藩属文本=- 文本=乙国（2 号）
[worldbox] [diplo-target] 第=2 行=target-line-1 编号=3 名字=丙国 立场=my_vassal 兵力=40 城=1 藩属=2 立场文本=我是其宗主 藩属文本=- 文本=丙国（3 号）
[worldbox] [target-pick] 序号=1 编号=2 名字=乙国
[worldbox] [target-pick] 序号=2 编号=3 名字=丙国
[worldbox] [diplo-pick] 编号=3 当前=3 输入=3
[worldbox] [diplo-pick] 编号=2 当前=2 输入=2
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