#!/usr/bin/env bash
# Item 437 最远段(FAR) 俯瞰倾角门禁壳：跑 overview-tilt-far-gate.py，打 verdict。
set +e
mkdir -p "${VB_OUT_DIR}"
python3 -m pip install --quiet --disable-pip-version-check \
  "numpy==2.5.5" "pillow==13.0.0" || echo "【警告】pip 装包有失败，继续"
python3 ci/visual/scenario/worldbox/overview-tilt-far-gate.py \
  --dir "${VB_SHOT_DIR}" --out "${VB_OUT_DIR}"
code=$?
echo "overview_tilt_far_gate 退出码=$code"
[ -f "${VB_OUT_DIR}/overview-tilt-far-gate.txt" ] && cat "${VB_OUT_DIR}/overview-tilt-far-gate.txt"
[ -f "${VB_OUT_DIR}/overview-tilt-far-summary.md" ] && cat "${VB_OUT_DIR}/overview-tilt-far-summary.md"
exit "$code"
