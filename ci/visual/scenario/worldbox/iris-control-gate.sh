#!/usr/bin/env bash
# Item 384 Phase D 控制帧判据入口：跑 iris_gate.py --control。
#
# 判红绿逻辑（反转）：控制帧 = 旧世界层画法（光影下黑线、无填色），
# 新判据（国界采样区饱和度/亮度、领土填色占比）必须判红才叫控制成功。
# 退出码 0 = 控制帧正确判红（旧实现被新判据抓住）；非 0 = 旧实现居然过检，门禁失控。
set +e
mkdir -p "${VB_OUT_DIR}"
python3 -m pip install --quiet --disable-pip-version-check \
  'numpy==2.5.5' 'pillow==13.0.0' 'scipy==1.18.1' || echo '【警告】pip 装包有失败，继续'

python3 ci/visual/scenario/worldbox/iris_gate.py \
  --dir "${VB_SHOT_DIR}" --out "${VB_OUT_DIR}" --repo-root . --control
code=$?
echo "iris_gate(control) 退出码=$code（0 = 控制帧正确判红）"
[ -f "${VB_OUT_DIR}/iris-gate.txt" ] && cat "${VB_OUT_DIR}/iris-gate.txt"
[ -f "${VB_OUT_DIR}/iris-gate-summary.md" ] && cat "${VB_OUT_DIR}/iris-gate-summary.md" >>"$GITHUB_STEP_SUMMARY"
exit "$code"