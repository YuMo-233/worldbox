#!/usr/bin/env bash
# Item 384 Phase D 无光影回归判据入口（单跑结构检查）。
#
# 真正的逐像素回归 = 同一场景在 feat 与 master 各跑一遍，下载产物后用
#   python3 tools/noshader_diff.py --feat <dirA> --base <dirB>
# 比对（写死容差 MEAN_DIFF_MAX/PIXEL_FRAC_DIFF_MAX，见脚本头部）。
# 本入口只保证这次拍的图存在、可解码、非黑，产物能交给 diff 用。
set +e
mkdir -p "${VB_OUT_DIR}"
python3 -m pip install --quiet --disable-pip-version-check \
  'numpy==2.5.5' 'pillow==13.0.0' || echo '【警告】pip 装包有失败，继续'
python3 - "${VB_SHOT_DIR}" <<'PY'
import os, sys
import numpy as np
from PIL import Image

shot_dir = sys.argv[1]
fails = []
lines = []
for name in ("iris-overview.png", "iris-near.png"):
    path = os.path.join(shot_dir, name)
    if not (os.path.exists(path) and os.path.getsize(path) > 1000):
        fails.append("缺图或无内容：%s" % path)
        lines.append("FAIL 缺图或无内容：%s" % path)
        continue
    with Image.open(path) as img:
        arr = np.asarray(img.convert("RGB"), dtype=np.float32)
    lum = 0.299 * arr[:, :, 0] + 0.587 * arr[:, :, 1] + 0.114 * arr[:, :, 2]
    non_black = float((lum > 18).mean())
    mean_lum = float(lum.mean())
    h, w = arr.shape[:2]
    lines.append("PASS %s %dx%d non_black=%.4f mean_lum=%.2f" % (name, w, h, non_black, mean_lum))
    if w < 320 or h < 240:
        fails.append("%s 分辨率不够" % name)
    if non_black < 0.5 or mean_lum < 20.0:
        fails.append("%s 非黑/亮度不达标" % name)

txt = "\n".join(lines) + "\nverdict=%s\n" % ("PASS" if not fails else "FAIL")
print(txt)
with open(os.path.join(os.environ.get("VB_OUT_DIR", "."), "noshader-gate.txt"), "w", encoding="utf-8") as fh:
    fh.write(txt)
sys.exit(0 if not fails else 1)
PY
code=$?
echo "noshader_gate 退出码=$code"
exit "$code"