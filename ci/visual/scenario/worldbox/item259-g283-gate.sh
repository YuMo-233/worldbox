#!/usr/bin/env bash
# item 259 G283：威胁信不给接受 / 拒绝键（带阳性对照）。
# 判据主张：收件箱里「威胁」那一行不摆接受 / 拒绝键，而同一屏里的普通信摆着 —— 两半同时成立才算数
# （只有阴性会假绿，只有阳性说不清，所以一次运行里两半都要看到）。
# 只读产品自己吐的 [diplo-inbox] 探针行，不读像素、不点第二遍。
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
OUT="$OUT_DIR/item259-g283-gate.txt"
: >"$OUT"
note() { printf "%s\n" "$*" | tee -a "$OUT"; }

judge() { # <日志文件>；输出到 stdout，退出码 0=GREEN 1=RED
  "$PY" - "$1" <<'PY'
import re, sys

raw = open(sys.argv[1], "rb").read().decode("utf-8", "replace")
rows = []
for line in raw.splitlines():
    if "[diplo-inbox] 行=" in line:
        m = re.search(r"行=(\d+) 事项=(\S*) 接受键=(true|false) 拒绝键=(true|false) 反提键=(true|false)", line)
        if m:
            rows.append((int(m.group(1)), m.group(2), m.group(3) == "true", m.group(4) == "true", m.group(5) == "true"))

fails = []

def ok(msg):
    print("  通过：" + msg)

def bad(msg):
    fails.append(msg)
    print("  未过：" + msg)

print("  收件箱按键读数 %d 条" % len(rows))
for r, kind, acc, rej, cnt in rows:
    print("    行%d 事项=%s 接受键=%s 拒绝键=%s 反提键=%s" % (r, kind, acc, rej, cnt))

threats = [r for r in rows if r[1] == "threat"]
others = [r for r in rows if r[1] != "threat"]
if not rows:
    bad("收件箱一条读数都没有：种不出邮件，或面板没画收件箱")
if not threats:
    bad("收件箱里没有威胁信（事项=threat），阴性样本缺失，这条断言不成立")
else:
    if all((not acc) and (not rej) for _, _, acc, rej, _ in threats):
        ok("威胁信不给接受 / 拒绝键（%d 封都为空）" % len(threats))
    else:
        bad("威胁信上仍摆着键：%s" % [(r, a, j) for r, _, a, j, _ in threats if a or j])
    if all(cnt for _, _, _, _, cnt in threats):
        ok("威胁信那一行本身画出来了（反提键可点，说明不是整行没渲染）")
    else:
        bad("威胁行连反提键都不可点，多半整行没渲染（这条阴性就成了假绿）")
if not others:
    bad("收件箱里没有普通信（阳性对照缺失）：证不了「只有威胁不给答」")
else:
    good = [r for r, _, acc, rej, _ in others if acc and rej]
    if good:
        ok("阳性对照成立：普通信（事项=%s）接受 / 拒绝键都在" % others[[i for i, r in enumerate(others) if r[2] and r[3]][0]][1])
    else:
        bad("普通信也不给接受 / 拒绝键：判据区分不出「威胁特殊」和「全都不给」")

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
  SELF="$OUT_DIR/self-g283"
  rm -rf "$SELF"
  mkdir -p "$SELF"
  cat >"$SELF/before.log" <<'LOG'
[worldbox] [diplo-inbox] 行=1 事项=threat 接受键=true 拒绝键=true 反提键=true
[worldbox] [diplo-inbox] 行=2 事项=peace 接受键=true 拒绝键=true 反提键=true
LOG
  cat >"$SELF/after.log" <<'LOG'
[worldbox] [diplo-inbox] 行=1 事项=threat 接受键=false 拒绝键=false 反提键=true
[worldbox] [diplo-inbox] 行=2 事项=peace 接受键=true 拒绝键=true 反提键=true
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