#!/bin/bash
# fix2 第二遍实测：固定世界参考点（不是玩家脚下）+ picktest 交叉验证
set -u
export MSYS_NO_PATHCONV=1
cd "C:/Users/Administrator/orca/workspaces/小游戏mod/sandbox-controls"
M="D:/app/mc-ai-scaffold/bin/mcadb.cmd"
S="-s Dev"
c(){ "$M" $S call client.command command="$1" >/dev/null 2>&1; sleep 0.4; }
sv(){ printf '%s\n' "$1" >> .tmp-item64/marks4.txt; }
shot(){ "$M" $S shot -o "$1" >/dev/null 2>&1; echo "shot $1"; }
r(){ "$M" $S call mc.runCommand command="$1" >/dev/null 2>&1; sleep 1.5; }
: > .tmp-item64/marks4.txt

# 取一个固定的地面参考点：屏幕中心拾取到的格子（拖前）
refpick(){
  "$M" $S call client.command command="/worldbox view picktest 213 120" 2>&1 | tr -d '\r' | grep -o 'ground=([0-9-]*,[0-9-]*)' | head -1
}

one_group(){   # $1=标签
  local tag="$1"
  sv "${tag}_pick_before"
  local g=$(refpick); echo "[$tag] 拖前拾取 $g"
  local gx=$(echo "$g"|sed 's/ground=(\([0-9-]*\),.*/\1/'); local gz=$(echo "$g"|sed 's/.*,\([0-9-]*\))/\1/')
  if [ -n "${gx:-}" ] && [ -n "${gz:-}" ]; then
    sv "${tag}_project_before"; c "/worldbox view project $(awk "BEGIN{printf \"%.1f\", $gx+0.5}") 67.5 $(awk "BEGIN{printf \"%.1f\", $gz+0.5}")"
  fi
  shot "docs/debug_shots/item64-fix2-${tag}-before.png"
  sv "${tag}_drag200"; c "/worldbox view drag gesture left 200 0"
  sleep 1; shot "docs/debug_shots/item64-fix2-${tag}-after.png"
  sv "${tag}_mouse_after"; c "/worldbox view mouse"
  sv "${tag}_pick_after"; c "/worldbox view picktest 213 120"
  if [ -n "${gx:-}" ] && [ -n "${gz:-}" ]; then
    sv "${tag}_project_after"; c "/worldbox view project $(awk "BEGIN{printf \"%.1f\", $gx+0.5}") 67.5 $(awk "BEGIN{printf \"%.1f\", $gz+0.5}")"
  fi
}

echo "== health"; curl -s --max-time 3 http://127.0.0.1:25614/api/health; echo
sv "enter"; "$M" $S call client.enterWorld world=viewstate-2 >/dev/null 2>&1; sleep 3
"$M" $S call client.tap x=293 y=155 >/dev/null 2>&1; sleep 2
r "/execute as Dev at Dev run worldbox enter"; sleep 3
sv "A_mouse"; c "/worldbox view mouse"
sv "A_info"; c "/worldbox view info"

echo "== A 近景（相机 68，透视 halfHeight=8）"
one_group "near"

echo "== B 中档（沙盘内 tp 到 401，force near → 透视 halfHeight≈235）"
r "/execute as Dev at Dev run tp @s 512.5 401 512.5"
c "/worldbox view force near"; sleep 2
sv "B_info"; c "/worldbox view info"
one_group "mid"

echo "== C 同高度正交（force auto → OVERVIEW/ORTHO halfHeight≈235）"
c "/worldbox view force auto"; sleep 3
sv "C_info"; c "/worldbox view info"
one_group "ortho"

echo "== E 状态机：沙盘内 tp 400 → 66"
r "/execute as Dev at Dev run tp @s 512.5 400 512.5"; sleep 3
sv "E_tp400"; c "/worldbox view info"
r "/execute as Dev at Dev run tp @s 512.5 66 512.5"; sleep 3
sv "E_tp66"; c "/worldbox view info"

echo "== F 退出沙盘"
r "/execute as Dev at Dev run worldbox leave"; sleep 2
sv "F_info_nonSandbox"; c "/worldbox view info"
echo "== DONE"
