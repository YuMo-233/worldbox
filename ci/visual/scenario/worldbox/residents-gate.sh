#!/usr/bin/env bash
# worldbox 专属判据入口：G211-3 居民真实体外观（云端拍图门禁，Item 110）。
# 由 .github/workflows/visual.yml 的薄壳经 mc-ai-scaffold reusable workflow 的
# gate_script 输入调用。环境：VB_SHOT_DIR / VB_OUT_DIR / VB_LIB_DIR 由通用层备好。
#
# 与 g167-gate.sh 不同：本门禁**要判红绿**——结构断言或主组外观任一不成立就 exit 1
# （照 terrain-occlusion-gate.sh 的口径）。阈值一个都不放宽；读数原样写进报告与 step summary。
set +e
mkdir -p "${VB_OUT_DIR}"
# 判据脚本自己解码 PNG（优先 PIL，退回 ci/visual/png_stats.py 纯 python 解码器），
# 但按既有门禁的口径先把 numpy/pillow/scipy 装上（装失败只警告，继续）。
python3 -m pip install --quiet --disable-pip-version-check \
  'numpy==2.5.5' 'pillow==13.0.0' 'scipy==1.18.1' || echo '【警告】pip 装包有失败，继续'

python3 ci/visual/scenario/worldbox/residents_gate.py \
  --dir "${VB_SHOT_DIR}" --out "${VB_OUT_DIR}" \
  --struct "${VB_OUT_DIR:-build}/g211-struct.txt" --repo-root .
code=$?
echo "residents_gate 退出码=$code"
[ -f "${VB_OUT_DIR}/g211-residents-summary.md" ] && cat "${VB_OUT_DIR}/g211-residents-summary.md" >>"$GITHUB_STEP_SUMMARY"
exit "$code"
