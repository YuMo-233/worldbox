#!/usr/bin/env bash
# worldbox 专属判据入口：疆域色块与边界改造（Item 166）。
# 由 .github/workflows/visual.yml 的薄壳经 mc-ai-scaffold reusable workflow 的
# gate_script 输入调用。环境：VB_SHOT_DIR / VB_OUT_DIR / VB_LIB_DIR 由通用层备好。
# 判据见 tools/territory_blocks_gate.py：只出数字，硬判据不过就 exit 1。
set +e
mkdir -p "${VB_OUT_DIR}"
python3 -m pip install --quiet --disable-pip-version-check \
  'numpy==2.5.5' 'pillow==13.0.0' 'scipy==1.18.1' || echo '【警告】pip 装包有失败，继续'

python3 tools/territory_blocks_gate.py \
  --dir "${VB_SHOT_DIR}" --out "${VB_OUT_DIR}" \
  --run "${VB_TERRITORY_RUN:-before}"
code=$?
echo "territory_blocks_gate 退出码=$code"
exit "$code"
