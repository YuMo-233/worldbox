#!/usr/bin/env bash
# worldbox 专属：Item 537 地形语义门禁。
# 判据：从近景透视帧（08-perspective-near）的像素亮度结构判断「分级台地」是否存在。
# 全部满足才 exit 0（不学 g167 的「只出数字」宽松约定）：
#   1) 天空掩膜剔除后地面像素占比足够；
#   2) 地面亮度直方图显著峰数 >= 3（每级台地一个受光台阶，平操场单峰）；
#   3) 地面亮度标准差 >= 阈值；
#   4) 行均值平滑后台阶跳变 >= 2 次。
# 被 .github/workflows/visual.yml 的薄壳经 mc-adb reusable workflow（gate_script 输入）调用；
# 环境由通用层备好：VB_SHOT_DIR / VB_OUT_DIR / VB_LIB_DIR。
mkdir -p "${VB_OUT_DIR}"
set +e
. "$VB_LIB_DIR/lib.sh"
python3 -m pip install --quiet --disable-pip-version-check \
  'numpy==2.5.5' 'pillow==13.0.0' || echo '【警告】pip 装包有失败，继续'
SHOT="${VB_SHOT_DIR}/08-perspective-near-labels-off.png"
JSON_OUT="${VB_OUT_DIR}/terrain537-gate.json"
if [ ! -f "$SHOT" ]; then
  echo "== 缺近景帧：$SHOT ==" | tee "${VB_OUT_DIR}/terrain537-gate.txt"
  echo "TERRAIN_GATE=FAIL（缺图）" >>"${VB_OUT_DIR}/terrain537-gate.txt"
  exit 1
fi
out=$(python3 tools/terrain537_terrain_gate.py --png "$SHOT" --out "$JSON_OUT" 2>&1)
code=$?
printf '%s\n' "$out" >"${VB_OUT_DIR}/terrain537-gate.txt"
echo "-> terrain537 gate exit=$code" >>"${VB_OUT_DIR}/terrain537-gate.txt"
{
  echo '### Item 537 地形语义门禁（近景透视帧 08-perspective-near）'
  echo '```'
  cat "${VB_OUT_DIR}/terrain537-gate.txt"
  echo '```'
} >>"$GITHUB_STEP_SUMMARY"
exit $code