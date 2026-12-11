#!/usr/bin/env bash
# Item 220「+N 展开看盟友名单」云端判据（薄壳）：判据本体全在 tools/item220_allylist_gate.py，
# 这里只负责「文件齐不齐 + 装 pillow + 跑判据 + 写报告 + verdict/退出码」。
#
# 判据要的东西（三帧，各两张 PNG + 一行诊断）：
#   01-folds   鼠标不在 +N 角标上        → 名单关着
#   02-open    鼠标怼在 +N 角标上        → 名单展开（[allylist] 展开=开）
#   03-closed  鼠标收掉                  → 名单关回去
#
# 为什么这三帧就能判死：三帧同机位同世界时间，中间只动「鼠标在不在角标上」。
# 于是「展开 vs 折叠」的差就是名单本身，「关闭 vs 折叠」应该回到 0。
#
# **改前对照**：把同一份判据喂「改前产物」（只有 +N 角标、点不开）必须判红 ——
# 改前产物没有 [allylist] 诊断行（展开/可见性/内容/N 全红），也没有名单矩形（像素这条红）。
# 用法（拿一次改前 run 的 artifact 解包目录复跑）：
#   VB_SHOT_DIR=<解包目录>/shots VB_DIAG_TSV=<解包目录>/shots/item220-allylist-diag.tsv \
#   VB_FOLDS=01-folds VB_OPEN=02-open VB_CLOSED=03-closed \
#   bash ci/visual/scenario/worldbox/item220-allylist-gate.sh
set +e

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../.." && pwd)"
cd "$REPO" || exit 1

OUT="${VB_OUT_DIR:-build/item220-allylist}"
SHOTS="${VB_SHOT_DIR:-$OUT/shots}"
DIAG_TSV="${VB_DIAG_TSV:-$SHOTS/item220-allylist-diag.tsv}"
REPORT="$OUT/item220-allylist-gate.txt"
JSON_OUT="$OUT/item220-allylist-gate.json"

FOLDS="${VB_FOLDS:-01-folds}"
OPEN="${VB_OPEN:-02-open}"
CLOSED="${VB_CLOSED:-03-closed}"

: >"$REPORT"
say() { printf '%s\n' "$*" | tee -a "$REPORT"; }

say "== Item 220 名单判据 == （shots=$SHOTS，tsv=$DIAG_TSV）"
say "  帧：折叠=$FOLDS 展开=$OPEN 关闭=$CLOSED"

MISS=0
for f in "$FOLDS" "$OPEN" "$CLOSED"; do
    for suf in on dup; do
        [ -f "$SHOTS/$f-$suf.png" ] || { MISS=1; say "【不达标】缺截图 $SHOTS/$f-$suf.png"; }
    done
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

PY_OUT=$(python3 tools/item220_allylist_gate.py --tsv "$DIAG_TSV" --shots "$SHOTS" \
    --folds "$FOLDS" --open "$OPEN" --closed "$CLOSED" --json --require 2>&1)
PY_RC=$?

printf '%s\n' "$PY_OUT" | tee -a "$REPORT"

# 报告里的 JSON 段单独存一份，方便脚本取数（--json 打在 stdout 末尾）
printf '%s\n' "$PY_OUT" | python3 - "$JSON_OUT" <<'PY' 2>/dev/null
import json, sys
from pathlib import Path
text = sys.stdin.read()
start = text.find('{\n  "frames"')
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
    { echo "### Item 220 名单判据"; echo '```'; cat "$REPORT"; echo '```'; } >>"$GITHUB_STEP_SUMMARY"
fi
exit "$rc"