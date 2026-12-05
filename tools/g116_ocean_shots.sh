#!/bin/bash
# G116 取证：盘外海回字形三张机位。只落盘，不 Read 图。
set -u
ADB="D:/app/mc-ai-scaffold/bin/mcadb.cmd -s Dev-30976"
adbc() { D:/app/mc-ai-scaffold/bin/mcadb.cmd -s Dev-30976 "$@"; }
SHOTS=docs/debug_shots/ocean
mkdir -p "$SHOTS"
LOG=run/logs/latest.log
ccmd() { adbc call client.command "{\"command\":\"$1\"}" >/dev/null 2>&1; }
scmd() { adbc call mc.runCommand "{\"command\":\"$1\"}" >/dev/null 2>&1; }
tp() { ccmd "/tp @s $1 $2 $3 ${4:-0} ${5:-0}"; }
shot() { adbc shot -o "$SHOTS/$1" >/dev/null 2>&1 && echo "  shot $SHOTS/$1"; }
logu() { iconv -f GBK -t UTF-8 -c "$LOG" 2>/dev/null; }
report() {
    logu | grep -a "视角状态：" | tail -1 | sed 's/^/  视角 /'
    logu | grep -a "远景 LOD" | tail -1 | sed 's/^/  LOD  /'
}
pos() { printf '%s %s %s yaw=%s pitch=%s
' "$1" "$2" "$3" "${4:-0}" "${5:-0}"; tp "$1" "$2" "$3" "${4:-0}" "${5:-0}"; sleep 6; }

echo "== 01 high-oblique (y=190, pitch -45, overview)"
pos 512.5 190 512.5 0 45
ccmd "/worldbox view force overview"
sleep 3
report
shot 01-high-oblique.png

echo "== 02 high-top (y=900, pitch -90, overview)"
pos 512.5 900 512.5 0 90
ccmd "/worldbox view force overview"
sleep 2
report
shot 02-high-top.png

echo "== 03 shore-near (y=92, z=40, pitch -12, near)"
pos 512.5 92 40 0 12
ccmd "/worldbox view force near"
sleep 2
report
shot 03-shore-near.png

echo "完成"
