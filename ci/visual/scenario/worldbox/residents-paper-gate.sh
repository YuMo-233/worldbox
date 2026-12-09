#!/usr/bin/env bash
# worldbox 专属判据入口：G211-4~10 俯瞰段居民皮肤纸片（云端拍图门禁）。
# 由 .github/workflows/visual.yml 的 gate_script 输入调用；环境 VB_SHOT_DIR / VB_OUT_DIR 由通用层备好。
# 与 residents-gate.sh 不同：本门禁**要判红绿**——结构断言或像素断言任一不成立就 exit 1。
set +e
mkdir -p "${VB_OUT_DIR}"
# 本判据只用 Pillow（连通域是纯 python 写的），别再钉 numpy/scipy：
# 曾经照隔壁门禁抄了 'numpy==2.5.5' + 'scipy==1.13.1'，pip 解冲突失败 → 整行不装 → 缺 PIL 崩在 import。
python3 -m pip install --quiet --disable-pip-version-check 'pillow==13.0.0' \
  || echo '【警告】pip 装包有失败，继续'
if ! python3 -c 'import PIL' >/dev/null 2>&1; then
  echo '【失败】判据依赖 Pillow 装不上（先看上面 pip 的报错）——这是环境问题，不是画面不达标'
  exit 3
fi

python3 ci/visual/scenario/worldbox/residents_paper_gate.py \
  --dir "${VB_SHOT_DIR}" --out "${VB_OUT_DIR}" \
  --struct "${VB_OUT_DIR:-build}/g211-struct.txt" --repo-root .
code=$?
echo "residents_paper_gate 退出码=$code"
[ -f "${VB_OUT_DIR}/g211-paper-summary.md" ] && cat "${VB_OUT_DIR}/g211-paper-summary.md" >>"$GITHUB_STEP_SUMMARY"
exit "$code"