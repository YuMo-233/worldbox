#!/usr/bin/env bash
# Item 188 v4「头像积木块」云端判据（薄壳）：判据本体全在 tools/item188_ally_block.py，
# 这里只负责「文件齐不齐 + 装 pillow + 跑判据 + 写报告」。
#
# 判据要的东西（三对帧，各三张 PNG + 一行诊断）：
#   01-dev-solo / 03-dev-ally     Dev 的城：结盟前 0 盟友 → 结盟后 1 盟友（块 2 格 = 城主 + 盟友，1×2）
#   02-alex-solo / 04-alex-ally   Alex 的城：结盟前 0 盟友 → 结盟后 3 盟友（块 4 格，2×2）
#   05-ai-kingdom                 AI 王国自己的城：第 0 格是纹章格，且铺的就是该王国的王国色（--ai-frame）
#
# 每对同机位、同世界时间，所以「结盟前 vs 结盟后」的差就是盟友块本身。
# 为什么纹章格要单独一帧：现机制下 AI 王国进不了玩家的盟友表（diplo respond 的应答方由执行者
# 玩家推出，op 没法代 AI 应答；SandboxSim.updateAiDiplomacy 对涉及玩家政体的对子直接 continue，
# 且只推进 PEACE→TENSION→WAR，没有产出 ALLIANCE 的分支），所以「AI 盟友出现在别人的盟友格里」
# 这张帧造不出来 —— 那一条本轮未验证，等机制侧让 AI 王国能结盟后再补验。
# 旧产物（没有 05 帧）上跑就设 VB_AI_FRAME="" 关掉这一档，其余断言照旧。
#
# 同一个脚本也要能吃**旧产物**（PR #86 那版右对齐小格带的图与诊断行）：把帧名换掉即可，
# 例（旧 run 48570179686 的 artifact 解包目录）：
#   VB_SHOT_DIR=<解包目录>/shots VB_DIAG_TSV=<解包目录>/shots/item188-ally-diag.tsv \
#   VB_PAIRS="01-solo:02-ally 01-solo:02-ally" VB_EXPECT="1,3" VB_AI_FRAME="" \
#   bash ci/visual/scenario/worldbox/item188-ally-gate.sh
# 旧产物上必须判红（没有块几何/逐格读数、块起点还是 24 不是 4、牌宽增量只有一格 11、块没凸出飘带），
# 这是「格子是不是真画成了新块」唯一说得清的对照。
set +e

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../.." && pwd)"
cd "$REPO" || exit 1

OUT="${VB_OUT_DIR:-build/item188-ally}"
SHOTS="${VB_SHOT_DIR:-$OUT/shots}"
DIAG_TSV="${VB_DIAG_TSV:-$SHOTS/item188-ally-diag.tsv}"
REPORT="$OUT/item188-ally-gate.txt"
JSON_OUT="$OUT/item188-ally-block.json"

: >"$REPORT"
say() { printf '%s\n' "$*" | tee -a "$REPORT"; }

say "== Item 188 盟友头像块判据 == （shots=$SHOTS，tsv=$DIAG_TSV）"

MISS=0
for f in 01-dev-solo-on 01-dev-solo-dup 01-dev-solo-off \
         02-alex-solo-on 02-alex-solo-dup 02-alex-solo-off \
         03-dev-ally-on 03-dev-ally-dup 03-dev-ally-off \
         04-alex-ally-on 04-alex-ally-dup 04-alex-ally-off \
         05-ai-kingdom-on 05-ai-kingdom-dup 05-ai-kingdom-off; do
    [ -f "$SHOTS/$f.png" ] || { MISS=1; say "【不达标】缺截图 $SHOTS/$f.png"; }
done
[ -f "$DIAG_TSV" ] || { MISS=1; say "【不达标】缺诊断行 $DIAG_TSV"; }
if [ "$MISS" = 1 ]; then
    say "verdict=RED"
    exit 1
fi

if [ "${VB_SKIP_PIP:-0}" != 1 ]; then
    python3 -m pip install --quiet --disable-pip-version-check 'pillow==13.0.0' 2>/dev/null \
        || say "【警】装 pillow 没成功，判据量不了像素"
fi

export PYTHONUTF8=1 PYTHONIOENCODING=utf-8

PAIR_ARGS=()
for p in ${VB_PAIRS:-}; do
    PAIR_ARGS+=(--pair "$p")
done
EXPECT="${VB_EXPECT:-2,4}"

PY_OUT=$(python3 tools/item188_ally_block.py --tsv "$DIAG_TSV" --shots "$SHOTS" \
    --expect "$EXPECT" "${PAIR_ARGS[@]}" --ai-frame "${VB_AI_FRAME-05-ai-kingdom}" --json --require 2>&1)
PY_RC=$?

printf '%s\n' "$PY_OUT" | tee -a "$REPORT"

# 报告里的 JSON 段单独存一份，方便脚本取数（--json 打在 stdout 末尾）
printf '%s\n' "$PY_OUT" | python3 - "$JSON_OUT" <<'PY' 2>/dev/null
import json, sys
from pathlib import Path
text = sys.stdin.read()
start = text.find('{\n  "pairs"')
if start < 0:
    sys.exit(0)
try:
    data = json.loads(text[start:])
except Exception:
    sys.exit(0)
Path(sys.argv[1]).write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
PY

echo "" | tee -a "$REPORT"
if [ "$PY_RC" = 0 ]; then
    say "verdict=GREEN（判据脚本退出码 $PY_RC）"
    rc=0
else
    say "verdict=RED（判据脚本退出码 $PY_RC：1 = 有红，2 = 输入不全）"
    rc=1
fi

if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
    { echo "### Item 188 盟友头像块判据"; echo '```'; cat "$REPORT"; echo '```'; } >>"$GITHUB_STEP_SUMMARY"
fi
exit "$rc"
