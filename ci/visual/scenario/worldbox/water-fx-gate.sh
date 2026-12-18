#!/usr/bin/env bash
# Item 384 Phase A 水体门禁壳：跑 water_fx_gate.py，打 verdict。
set +e
mkdir -p "${VB_OUT_DIR}"
python3 -m pip install --quiet --disable-pip-version-check \
  'numpy==2.5.5' 'pillow==13.0.0' || echo '【警告】pip 装包有失败，继续'
python3 ci/visual/scenario/worldbox/water_fx_gate.py \
  --dir "${VB_SHOT_DIR}" --out "${VB_OUT_DIR}"
code=$?
echo "water_fx_gate 退出码=$code"
[ -f "${VB_OUT_DIR}/water-fx-gate.txt" ] && cat "${VB_OUT_DIR}/water-fx-gate.txt"
[ -f "${VB_OUT_DIR}/water-fx-summary.md" ] && cat "${VB_OUT_DIR}/water-fx-summary.md"
exit "$code"
