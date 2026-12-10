#!/usr/bin/env bash
# 工单 worldbox-place-confirm-fix 的判据汇总：断言在 place-confirm-look.sh 里逐条写进
# place-look-assertions.txt，这里只把实际读数搬进 job 日志与 step summary，不改判据、不凑绿。
set -uo pipefail
OUT="${VB_OUT_DIR:-build}"
RESULT="$OUT/place-look-assertions.txt"
{
  echo "## 放置确认框观感（G-PCF-03/04/04b/05/07/08）云端断言"
  echo
  echo '```'
  cat "$RESULT" 2>/dev/null || echo "（没有断言文件，场景没跑到断言阶段）"
  echo '```'
} | tee "$OUT/place-look-summary.md"
[ -f "$OUT/place-look-summary.md" ] && cat "$OUT/place-look-summary.md" >>"$GITHUB_STEP_SUMMARY"
if grep -q '^FAIL' "$RESULT" 2>/dev/null; then
  echo "结论：有断言 FAIL（见上，实得/期望都在行里）"
else
  echo "结论：已执行的断言全 PASS；SKIP 行代表未覆盖的路径"
fi
exit 0