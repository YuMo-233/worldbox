#!/usr/bin/env bash
# Item 425 世界域边缘水幕瀑布门禁壳：跑 waterfall_gate.py（带 --selftest 跑三条反例），打 verdict。
set +e
mkdir -p "${VB_OUT_DIR}"
python3 -m pip install --quiet --disable-pip-version-check \
  'numpy==2.5.5' 'pillow==13.0.0' || echo '【警告】pip 装包有失败，继续'
python3 ci/visual/scenario/worldbox/waterfall_gate.py \
  --dir "${VB_SHOT_DIR}" --out "${VB_OUT_DIR}" --repo "." --selftest
code=$?
echo "waterfall_gate 退出码=$code"
[ -f "${VB_OUT_DIR}/waterfall-gate.txt" ] && cat "${VB_OUT_DIR}/waterfall-gate.txt"
[ -f "${VB_OUT_DIR}/waterfall-summary.md" ] && cat "${VB_OUT_DIR}/waterfall-summary.md"
exit "$code"
