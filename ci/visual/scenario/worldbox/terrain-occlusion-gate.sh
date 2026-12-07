#!/usr/bin/env bash
# worldbox 专属判据入口：地形遮挡组（Item 143）。
# 由 .github/workflows/visual.yml 的薄壳经 mc-ai-scaffold reusable workflow 的
# gate_script 输入调用。环境：VB_SHOT_DIR / VB_OUT_DIR / VB_LIB_DIR 由通用层备好。
# 与 g167-gate.sh 不同：这里**要判红绿**——一组都不成立就 exit 1（规格要求逐条 exit）。
set +e
mkdir -p "${VB_OUT_DIR}"
# g167 判牌工具要 numpy/scipy；本脚本自己的差分是纯 python（见 occlusion_gate.py 头注释）。
python3 -m pip install --quiet --disable-pip-version-check \
  'numpy==2.5.5' 'pillow==13.0.0' 'scipy==1.18.1' || echo '【警告】pip 装包有失败，继续'

python3 ci/visual/scenario/worldbox/occlusion_gate.py \
  --dir "${VB_SHOT_DIR}" --out "${VB_OUT_DIR}" \
  --variants a-ridge-mid,a-ridge-high,b-ridge
code=$?
echo "occlusion_gate 退出码=$code"
[ -f "${VB_OUT_DIR}/occlusion-summary.md" ] && cat "${VB_OUT_DIR}/occlusion-summary.md" >>"$GITHUB_STEP_SUMMARY"
exit "$code"
