#!/usr/bin/env bash
# worldbox 专属判据入口：G330/G331 居民名牌（云端拍图门禁）。
# 由 .github/workflows/visual.yml 的薄壳经 mc-ai-scaffold reusable workflow 的
# gate_script 输入调用。环境：VB_SHOT_DIR / VB_OUT_DIR / VB_LIB_DIR 由通用层备好。
#
# 与 g167-gate.sh 不同：本门禁**要判红绿**——CITIZEN 头顶有条带内近白像素、
# 或 KING 头顶没有白字 / 字宽像裸翻译键，任一成立就 exit 1。读数原样进 step summary。
set +e
mkdir -p "${VB_OUT_DIR}"
python3 -m pip install --quiet --disable-pip-version-check \
  'numpy==2.5.5' 'pillow==13.0.0' 'scipy==1.18.1' || echo '【警告】pip 装包有失败，继续'

python3 ci/visual/scenario/worldbox/residents_names_gate.py \
  --dir "${VB_SHOT_DIR}" --out "${VB_OUT_DIR}" --repo-root .
code=$?
echo "residents_names_gate 退出码=$code"
[ -f "${VB_OUT_DIR}/g333-names.md" ] && cat "${VB_OUT_DIR}/g333-names.md" >>"$GITHUB_STEP_SUMMARY"
exit "$code"
