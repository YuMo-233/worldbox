#!/usr/bin/env python3
# worldbox 视觉门禁：两帧差分的「真身掩膜」统计（Item 548 视觉验收收紧判据用）。
#
# 为什么要有这个：非黑比例、世界距离都证明不了「真身被画进画面里」——
# 一片天空加云，独色照样上千；相机朝天时更是只有天空。要证明「生物/居民确实在
# 画面里、而且在画面中央」，只能拿同一机位的两帧做差分：A = 真身在，B = 真身
# 移除（杀光 / 移出画面），差出来的那团像素就是这批真身实际落在屏幕上的投影。
#
# 用法：python3 entity_mask.py <a.png> <b.png>
# 输出 JSON：frac / centroid / center_frac / bbox / w / h。
# 退出码：0 = 算完；2 = 文件读不了或两帧尺寸不同。
import json
import sys

import numpy as np
from PIL import Image

THR = 12  # 与 frame_diff.py 的 frac_gt_12 同一口径


def main() -> int:
    if len(sys.argv) < 3:
        print(json.dumps({"error": "usage: entity_mask.py <a.png> <b.png>"}))
        return 2
    try:
        a = np.asarray(Image.open(sys.argv[1]).convert("RGB"), dtype=np.int16)
        b = np.asarray(Image.open(sys.argv[2]).convert("RGB"), dtype=np.int16)
    except Exception as exc:  # noqa: BLE001 - 门禁要数字，不要 traceback
        print(json.dumps({"error": str(exc)}))
        return 2
    if a.shape != b.shape:
        print(json.dumps({"error": "size_mismatch", "a": list(a.shape[:2]), "b": list(b.shape[:2])}))
        return 2

    mask = np.abs(a - b).max(axis=2) > THR
    h, w = mask.shape
    total = int(mask.sum())
    out = {"w": w, "h": h, "frac": round(total / float(w * h), 6)}
    if total == 0:
        out.update({"centroid": [0.5, 0.5], "center_frac": 0.0, "bbox": [0, 0, 0, 0]})
        print(json.dumps(out))
        return 0

    ys, xs = np.nonzero(mask)
    xa, xb = int(w * 0.25), max(int(w * 0.75), int(w * 0.25) + 1)
    ya, yb = int(h * 0.25), max(int(h * 0.75), int(h * 0.25) + 1)
    inside = int(mask[ya:yb, xa:xb].sum())
    out.update({
        "cu": round(float(xs.mean()) / w, 4),
        "cv": round(float(ys.mean()) / h, 4),
        "centroid": [round(float(xs.mean()) / w, 4), round(float(ys.mean()) / h, 4)],
        "center_frac": round(inside / float(total), 4),
        "bbox": [int(xs.min()), int(ys.min()), int(xs.max()), int(ys.max())],
    })
    print(json.dumps(out))
    return 0


if __name__ == "__main__":
    sys.exit(main())
