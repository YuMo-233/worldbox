#!/usr/bin/env bash
# Item 384 Phase C 粒子层 / 体积光门禁壳：跑 particles_gate.py（带 --selftest 跑两条反例），打 verdict。
set +e
mkdir -p "${VB_OUT_DIR}"
python3 -m pip install --quiet --disable-pip-version-check \
  "numpy==2.5.5" "pillow==13.0.0" || echo "【警告】pip 装包有失败，继续"
python3 ci/visual/scenario/worldbox/particles_gate.py \
  --dir "${VB_SHOT_DIR}" --out "${VB_OUT_DIR}" --selftest
code=$?
echo "particles_gate 退出码=$code"
[ -f "${VB_OUT_DIR}/particles-gate.txt" ] && cat "${VB_OUT_DIR}/particles-gate.txt"
[ -f "${VB_OUT_DIR}/particles-summary.md" ] && cat "${VB_OUT_DIR}/particles-summary.md"
exit "$code"
