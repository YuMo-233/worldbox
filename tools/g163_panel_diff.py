#!/usr/bin/env python3
"""G163：同机位「选中 vs 取消选中」截图差分，证明同一时刻只有一套选中面板。

用法：
    python tools/g163_panel_diff.py <select.png> <deselect.png>

判定（854x480、GUI scale 2 的固定机位）：
  1. 差分包围盒必须同时压到左上「旧面板」矩形与右上「新面板」矩形 —— 说明差分确实
     落在面板区域，而不是镜头抖动/场景变化。
  2. 选中态：左上矩形的面板底色占比必须很低（旧面板让位没画），右上矩形必须有面板底色
     （新面板在场）。即同一时刻只有一套。
  3. 取消选中：左上矩形面板底色恢复（旧面板回来），右上为 0（新面板不画）。
面板底色是 rgba(9,12,20,0.80) 的半透明深色块，用「很暗且偏蓝」的像素占比近似。
"""
import sys

import numpy as np
from PIL import Image

# 实测固定位（854x480 截图）：旧面板 left:8 top:44 width:210；新面板 right:8 width:200。
LEFT_BOX = (4, 30, 220, 150)    # x0,y0,x1,y1，只取旧面板本体（不含左侧中部日志面板）
RIGHT_BOX = (700, 24, 854, 140)  # 新面板本体
DIFF_THRESHOLD = 20
SELECT_LEFT_MAX = 0.05   # 选中态左上残留旧面板底色占比上限
SELECT_RIGHT_MIN = 0.30  # 选中态右上必须有新面板
DESELECT_LEFT_MIN = 0.15  # 取消选中后旧面板恢复
DESELECT_RIGHT_MAX = 0.05  # 取消选中后新面板不画


def load(path):
    return np.asarray(Image.open(path).convert("RGB")).astype(int)


def panel_ratio(img, box):
    x0, y0, x1, y1 = box
    p = img[y0:y1, x0:x1]
    m = (p[:, :, 0] <= 70) & (p[:, :, 1] <= 70) & (p[:, :, 2] <= 90) & (p[:, :, 2] + 8 >= p[:, :, 0])
    return float(m.mean())


def diff_bbox(a, b, thr=DIFF_THRESHOLD):
    if a.shape != b.shape:
        raise SystemExit(f"两张图尺寸不一致：{a.shape} vs {b.shape}")
    d = np.abs(a - b).max(axis=2)
    ys, xs = np.where(d > thr)
    if len(xs) == 0:
        return None, 0
    return (int(xs.min()), int(ys.min()), int(xs.max()), int(ys.max())), int(len(xs))


def overlap(bbox, box):
    x0, y0, x1, y1 = bbox
    bx0, by0, bx1, by1 = box
    return x0 <= bx1 and bx0 <= x1 and y0 <= by1 and by0 <= y1


def main():
    if len(sys.argv) != 3:
        raise SystemExit(__doc__)
    sel = load(sys.argv[1])
    des = load(sys.argv[2])
    bb, changed = diff_bbox(sel, des)
    sl, sr = panel_ratio(sel, LEFT_BOX), panel_ratio(sel, RIGHT_BOX)
    dl, dr = panel_ratio(des, LEFT_BOX), panel_ratio(des, RIGHT_BOX)
    h = sel.shape[0]
    print(f"size={sel.shape[1]}x{h}")
    print(f"diff: changed={changed} bbox={bb}")
    print(f"panel-dark ratio: select_left={sl:.3f} select_right={sr:.3f} deselect_left={dl:.3f} deselect_right={dr:.3f}")

    ok = True
    if bb is None:
        print("FAIL 两张截图完全一样，差分没能定位到面板区域")
        ok = False
    else:
        for name, box in (("左上旧面板", LEFT_BOX), ("右上选中面板", RIGHT_BOX)):
            if overlap(bb, box):
                print(f"ok 差分压到{name}区域")
            else:
                print(f"FAIL 差分没压到{name}区域")
                ok = False
    checks = [
        ("选中态左上旧面板已让位", sl <= SELECT_LEFT_MAX, f"{sl:.3f} <= {SELECT_LEFT_MAX}"),
        ("选中态右上选中面板在场", sr >= SELECT_RIGHT_MIN, f"{sr:.3f} >= {SELECT_RIGHT_MIN}"),
        ("取消选中后左上旧面板恢复", dl >= DESELECT_LEFT_MIN, f"{dl:.3f} >= {DESELECT_LEFT_MIN}"),
        ("取消选中后右上选中面板隐藏", dr <= DESELECT_RIGHT_MAX, f"{dr:.3f} <= {DESELECT_RIGHT_MAX}"),
    ]
    for label, cond, detail in checks:
        print(("ok " if cond else "FAIL ") + f"{label}（{detail}）")
        ok = ok and cond
    print("G163", "PASS" if ok else "FAIL")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
