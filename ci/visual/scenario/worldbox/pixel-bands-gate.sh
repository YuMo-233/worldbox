#!/usr/bin/env bash
# worldbox 专属判据入口：Item 167 沙盒像素三档（云端拍图门禁）。
# 由 .github/workflows/visual.yml 的薄壳经 mc-ai-scaffold reusable workflow 的
# gate_script 输入调用。环境：VB_SHOT_DIR / VB_OUT_DIR / VB_LIB_DIR 由通用层备好。
#
# 与 g167-gate.sh 不同：本门禁**要判红绿**——六张图/读数/回字留存任一不成立就 exit 1。
# 阈值不放宽；读数原样写进 pixel-bands-gate.txt 与 step summary。
set +e
mkdir -p "${VB_OUT_DIR}"
python3 -m pip install --quiet --disable-pip-version-check \
  'numpy==2.5.5' 'pillow==13.0.0' 'scipy==1.18.1' || echo '【警告】pip 装包有失败，继续'

python3 ci/visual/scenario/worldbox/pixel-bands-gate.py \
  --dir "${VB_SHOT_DIR}" --out "${VB_OUT_DIR}" --repo-root .
code=$?
echo "pixel_bands_gate 退出码=$code"
[ -f "${VB_OUT_DIR}/pixel-bands-gate.txt" ] && cat "${VB_OUT_DIR}/pixel-bands-gate.txt"
[ -f "${VB_OUT_DIR}/pixel-bands-summary.md" ] && cat "${VB_OUT_DIR}/pixel-bands-summary.md" >>"$GITHUB_STEP_SUMMARY"
exit "$code"