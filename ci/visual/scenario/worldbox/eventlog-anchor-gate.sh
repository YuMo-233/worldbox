#!/usr/bin/env bash
# G-EA 事件日志锚点判据（云端）。
# 被 .github/workflows/visual.yml 的薄壳通过 mc-ai-scaffold 的 reusable workflow
# （gate_script 输入）调用；环境由通用层备好：VB_SHOT_DIR / VB_OUT_DIR / VB_LIB_DIR。
#
# 两层判据（细节见 eventlog_anchor_gate.py 的文档串）：
#   1. import tools/overlay_audit/wbov_overlay_gate.py 原样复跑 G-WBOV-07 的生产判据
#      —— g1/g2 不回退，g3 用同一把尺子量（主档 vh=432、rail-full 176×106）；
#   2. 锚点判据：#eventlog left∈[0,16] / top∈[24,40] / 底边≤vh-100 / 宽≤176 /
#      与 #selpanel 不相交 / #panel 顶边 ≥ 日志底边 + 4。
# 门禁结论以脚本 verdict= 行为准，不是 stdout 的 conclusion 行。
set -uo pipefail
mkdir -p "${VB_OUT_DIR}/wbov"
. "$VB_LIB_DIR/lib.sh"
python3 -m pip install --quiet --disable-pip-version-check \
  'numpy==2.5.5' 'pillow==13.0.0' 'scipy==1.18.1' || echo '【警告】pip 装包有失败，继续'
# 判据输出同时进 artifact 与 step summary；退出码取 python 的（tee 恒 0）。
out="${VB_OUT_DIR}/wbov/anchor-gate.txt"
python3 "$(dirname "${BASH_SOURCE[0]}")/eventlog_anchor_gate.py" "${VB_OUT_DIR}/wbov" >"$out" 2>&1
code=$?
cat "$out"
{
  echo "### G-EA 事件日志锚点判据"
  echo '```'
  cat "$out"
  echo '```'
} >>"$GITHUB_STEP_SUMMARY" 2>/dev/null || true
exit $code
