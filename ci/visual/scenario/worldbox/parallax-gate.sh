#!/usr/bin/env bash
# Item 384 Phase A 视差门禁壳：跑 parallax_gate.py，打 verdict。
set +e
mkdir -p "${VB_OUT_DIR}"
python3 -m pip install --quiet --disable-pip-version-check \
  'numpy==2.5.5' 'pillow==13.0.0' || echo '【警告】pip 装包有失败，继续'
python3 ci/visual/scenario/worldbox/parallax_gate.py \
  --dir "${VB_SHOT_DIR}" --out "${VB_OUT_DIR}"
code=$?
echo "parallax_gate 退出码=$code"
[ -f "${VB_OUT_DIR}/parallax-gate.txt" ] && cat "${VB_OUT_DIR}/parallax-gate.txt"
[ -f "${VB_OUT_DIR}/parallax-summary.md" ] && cat "${VB_OUT_DIR}/parallax-summary.md"
exit "$code"
