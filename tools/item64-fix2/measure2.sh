#!/bin/bash
# fix2 实测：拖 200/400 px → 参考点屏幕位移（近景 / 中档=高空透视 / 正交对照）+ 状态机 + 非沙盘读数
set -u
export MSYS_NO_PATHCONV=1   # 否则 /execute 会被 Git Bash 改写成本机路径
cd "C:/Users/Administrator/orca/workspaces/小游戏mod/sandbox-controls"
M="D:/app/mc-ai-scaffold/bin/mcadb.cmd"
S="-s Dev"
c(){ "$M" $S call client.command command="$1" >/dev/null 2>&1; sleep 0.4; }
sv(){ printf '%s\n' "$1" >> .tmp-item64/marks.txt; }
shot(){ "$M" $S shot -o "$1" >/dev/null 2>&1; echo "shot $1"; }
: > .tmp-item64/marks.txt

echo "== health"; curl -s --max-time 3 http://127.0.0.1:25614/api/health; echo
echo "== 进世界 / 进沙盘"
"$M" $S call client.enterWorld world=viewstate-2 >/dev/null 2>&1; sleep 3
"$M" $S call client.tap x=293 y=155 >/dev/null 2>&1; sleep 3
"$M" $S call mc.runCommand command="/execute as Dev at Dev run worldbox enter" >/dev/null 2>&1; sleep 4
sv "A_near_enter"; c "/worldbox view mouse"; c "/worldbox view info"

echo "== A 近景（相机 68，halfHeight=8，透视）拖 200 / 再拖 400"
shot docs/debug_shots/item64-fix2-near-before.png
sv "A_pick_before"; c "/worldbox view picktest 213 120"
sv "A_near_drag200"; c "/worldbox view drag gesture left 200 0"
sleep 1; shot docs/debug_shots/item64-fix2-near-after.png
c "/worldbox view mouse"
sv "A_pick_after"; c "/worldbox view picktest 213 120"
sv "A_near_drag400"; c "/worldbox view drag gesture left 400 0"
c "/worldbox view mouse"

echo "== B 中档（升到高空后 force near，halfHeight≈235，画面里有三座城）拖 200"
c "/worldbox view wheel up 64"
c "/worldbox view force overview"; sleep 2
c "/worldbox view force near"; sleep 2
sv "B_mid_info"; c "/worldbox view info"
shot docs/debug_shots/item64-fix2-mid-before.png
sv "B_pick_before"; c "/worldbox view picktest 213 120"
sv "B_mid_drag200"; c "/worldbox view drag gesture left 200 0"
sleep 1; shot docs/debug_shots/item64-fix2-mid-after.png
c "/worldbox view mouse"
sv "B_pick_after"; c "/worldbox view picktest 213 120"
sv "B_mid_drag400"; c "/worldbox view drag gesture left 400 0"
c "/worldbox view mouse"

echo "== C 同机位正交对照（force auto）拖 200"
c "/worldbox view force auto"; sleep 2
sv "C_ortho_info"; c "/worldbox view info"
shot docs/debug_shots/item64-fix2-ortho-before.png
sv "C_pick_before"; c "/worldbox view picktest 213 120"
sv "C_ortho_drag200"; c "/worldbox view drag gesture left 200 0"
sleep 1; shot docs/debug_shots/item64-fix2-ortho-after.png
c "/worldbox view mouse"
sv "C_pick_after"; c "/worldbox view picktest 213 120"

echo "== E 状态机：沙盘内 tp 到 400 → 回 66"
"$M" $S call mc.runCommand command="/execute as Dev at Dev run tp @s 512.5 400 512.5" >/dev/null 2>&1; sleep 4
sv "E_tp400"; c "/worldbox view info"
"$M" $S call mc.runCommand command="/execute as Dev at Dev run tp @s 512.5 66 512.5" >/dev/null 2>&1; sleep 4
sv "E_tp66"; c "/worldbox view info"

echo "== F 退出沙盘 → 非沙盘读数"
"$M" $S call mc.runCommand command="/execute as Dev at Dev run worldbox leave" >/dev/null 2>&1; sleep 3
sv "F_leave"; c "/worldbox view info"
echo "== DONE"