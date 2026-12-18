#!/usr/bin/env bash
# Item 384 判据入口：Iris 光影兼容（Plan A）。
# 判红绿：客户端日志出现 [iris-compat] active=true + MakeUp 光影包使用 + terrain pass-through，
# 且无「光影管线创建失败/禁用光影/崩溃」标记；两张图（俯瞰/近景）非黑、亮度达标。
set +e
mkdir -p "${VB_OUT_DIR}"
python3 -m pip install --quiet --disable-pip-version-check \
  'numpy==2.5.5' 'pillow==13.0.0' 'scipy==1.18.1' || echo '【警告】pip 装包有失败，继续'

python3 ci/visual/scenario/worldbox/iris_gate.py \
  --dir "${VB_SHOT_DIR}" --out "${VB_OUT_DIR}" --repo-root .
code=$?
echo "iris_gate 退出码=$code"
[ -f "${VB_OUT_DIR}/iris-gate.txt" ] && cat "${VB_OUT_DIR}/iris-gate.txt"
[ -f "${VB_OUT_DIR}/iris-gate-summary.md" ] && cat "${VB_OUT_DIR}/iris-gate-summary.md" >>"$GITHUB_STEP_SUMMARY"
exit "$code"
