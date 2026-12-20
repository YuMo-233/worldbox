#!/usr/bin/env bash
# Item 440 判据入口：远景 LOD 接 Iris 光影（差分证据）。
set +e
mkdir -p "${VB_OUT_DIR}"
python3 -m pip install --quiet --disable-pip-version-check \
  'numpy==2.5.5' 'pillow==13.0.0' || echo '【警告】pip 装包有失败，继续'

python3 ci/visual/scenario/worldbox/lod440_gate.py \
  --dir "${VB_SHOT_DIR}" --out "${VB_OUT_DIR}" --repo-root .
code=$?
echo "lod440_gate 退出码=$code"
[ -f "${VB_OUT_DIR}/lod440-gate.txt" ] && cat "${VB_OUT_DIR}/lod440-gate.txt"
[ -f "${VB_OUT_DIR}/lod440-gate-summary.md" ] && cat "${VB_OUT_DIR}/lod440-gate-summary.md" >>"$GITHUB_STEP_SUMMARY"
exit "$code"