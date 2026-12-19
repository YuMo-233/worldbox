#!/usr/bin/env bash
# Item 428 判据入口：Iris 光影下「棋盘外环带 = 原版海水」+「自有后处理器仍生效」。
# 先跑 Item 384 的 iris_gate.py（旧判据一条不减），再跑 iris_water_gate.py 加新断言。
set +e
mkdir -p "${VB_OUT_DIR}"
python3 -m pip install --quiet --disable-pip-version-check \
  'numpy==2.5.5' 'pillow==13.0.0' 'scipy==1.18.1' || echo '【警告】pip 装包有失败，继续'

python3 ci/visual/scenario/worldbox/iris_gate.py \
  --dir "${VB_SHOT_DIR}" --out "${VB_OUT_DIR}" --repo-root .
rc1=$?
echo "iris_gate 退出码=$rc1"
[ -f "${VB_OUT_DIR}/iris-gate.txt" ] && cat "${VB_OUT_DIR}/iris-gate.txt"
[ -f "${VB_OUT_DIR}/iris-gate-summary.md" ] && cat "${VB_OUT_DIR}/iris-gate-summary.md" >>"$GITHUB_STEP_SUMMARY"

python3 ci/visual/scenario/worldbox/iris_water_gate.py \
  --dir "${VB_SHOT_DIR}" --out "${VB_OUT_DIR}" --repo-root .
rc2=$?
echo "iris_water_gate 退出码=$rc2"
[ -f "${VB_OUT_DIR}/iris-water-gate.txt" ] && cat "${VB_OUT_DIR}/iris-water-gate.txt"
[ -f "${VB_OUT_DIR}/iris-water-gate-summary.md" ] && cat "${VB_OUT_DIR}/iris-water-gate-summary.md" >>"$GITHUB_STEP_SUMMARY"

if [ "$rc1" != "0" ] || [ "$rc2" != "0" ]; then exit 1; fi
exit 0
