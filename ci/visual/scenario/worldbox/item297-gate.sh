#!/usr/bin/env bash
# Item 297 判据入口：房人比例 / FAR 居民走像素管线 / 盘内盘外海断口（云端拍图门禁）。
# 任一断言不成立就 exit 1；末尾打印 verdict= 行（只认这一行）。
set +e
mkdir -p "${VB_OUT_DIR}"
python3 -m pip install --quiet --disable-pip-version-check 'pillow==13.0.0' \
  || echo '【警告】pip 装包有失败，继续'
if ! python3 -c 'import PIL' >/dev/null 2>&1; then
  echo '【失败】判据依赖 Pillow 装不上（先看上面 pip 的报错）——这是环境问题，不是画面不达标'
  exit 3
fi
python3 ci/visual/scenario/worldbox/item297_gate.py \
  --dir "${VB_SHOT_DIR}" --out "${VB_OUT_DIR}" \
  --struct "${VB_OUT_DIR:-build}/item297-struct.txt" --repo-root .
code=$?
echo "item297_gate 退出码=$code"
[ -f "${VB_OUT_DIR}/item297-summary.md" ] && cat "${VB_OUT_DIR}/item297-summary.md" >>"$GITHUB_STEP_SUMMARY"
exit "$code"
