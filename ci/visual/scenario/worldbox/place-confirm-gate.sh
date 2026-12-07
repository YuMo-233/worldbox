#!/usr/bin/env bash
# Item 140 场景的判据汇总：断言在 place-confirm.sh 里逐条写进 place-confirm-assertions.txt，
# 这里只负责把实际读数搬进 job 日志与 step summary，不改判据、不凑绿。
set -uo pipefail
OUT="${VB_OUT_DIR:-build}"
RESULT="$OUT/place-confirm-assertions.txt"
{
  echo "## 放置确认按钮（Item 140）云端断言"
  echo
  echo '```'
  cat "$RESULT" 2>/dev/null || echo "（没有断言文件，场景没跑到断言阶段）"
  echo '```'
} | tee "$OUT/place-confirm-summary.md"
[ -f "$OUT/place-confirm-summary.md" ] && cat "$OUT/place-confirm-summary.md" >>"$GITHUB_STEP_SUMMARY"
if grep -q '^FAIL' "$RESULT" 2>/dev/null; then
  echo "结论：有断言 FAIL（见上，实得/期望都在行里）"
else
  echo "结论：已执行的断言全 PASS；SKIP 行代表未覆盖的路径"
fi
exit 0
