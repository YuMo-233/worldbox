#!/usr/bin/env python3
# worldbox 视觉门禁：两帧差分的「真身掩膜」统计（Item 548 视觉验收收紧判据用）。
#
# 为什么要有这个：非黑比例、世界距离都证明不了「真身被画进画面里」——
# 一片天空加云，独色照样上千；相机朝天时更是只有天空。要证明「生物/居民确实在
# 画面里、而且在画面中央」，只能拿同一机位的两帧做差分：A = 真身在，B = 真身
# 移除（杀光 / 移出画面），差出来的那团像素就是这批真身实际落在屏幕上的投影。
#
# 用法：python3 entity_mask.py <a.png> <b.png> [--thr N] [--window y0,y1,x0,x1]
#   --thr    差分阈值（默认 12，与 frame_diff.py 的 frac_gt_12 同口径）；
#            25 能滤掉帧间噪声（云动 / 草动 / HUD），实测把「在/不在」的区分度
#            从约 1.4 倍拉到 7 倍以上。
#   --window 可选，把统计限制在画面中央某个框里（坐标是整图比例）。全画面差分会被
#            前景动画摊薄，收到中央框后掩膜占比才是「真身画在画面正中」的硬证据。
#
# 输出 JSON：全画面 frac/cu/cv/centroid/center_frac/bbox；给了 --window 时另出
#   frac_w/cu_w/cv_w（窗口内）。
# 退出码：0 = 算完；2 = 参数不对、文件读不了或两帧尺寸不同。
import json
import sys

import numpy as np
from PIL import Image

DEFAULT_THR = 12
SEP = ','


def parse_window(text):
    parts = [float(x) for x in text.split(SEP)]
    if len(parts) != 4:
        return None
    y0, y1, x0, x1 = parts
    if not (0.0 <= y0 < y1 <= 1.0 and 0.0 <= x0 < x1 <= 1.0):
        return None
    return y0, y1, x0, x1


def window_stats(mask, window):
    y0, y1, x0, x1 = window
    sub = mask[int(mask.shape[0] * y0):int(mask.shape[0] * y1),
               int(mask.shape[1] * x0):int(mask.shape[1] * x1)]
    total = int(sub.sum())
    if total == 0:
        return {'frac_w': 0.0, 'cu_w': 0.5, 'cv_w': 0.5}
    ys, xs = np.nonzero(sub)
    return {'frac_w': round(total / float(sub.shape[0] * sub.shape[1]), 6),
            'cu_w': round(float(xs.mean()) / sub.shape[1], 4),
            'cv_w': round(float(ys.mean()) / sub.shape[0], 4)}


def main():
    args = sys.argv[1:]
    thr = DEFAULT_THR
    window = None
    rest = []
    i = 0
    while i < len(args):
        if args[i] == '--thr' and i + 1 < len(args):
            thr = int(args[i + 1])
            i += 2
            continue
        if args[i] == '--window' and i + 1 < len(args):
            window = parse_window(args[i + 1])
            if window is None:
                print(json.dumps({'error': 'bad_window'}))
                return 2
            i += 2
            continue
        rest.append(args[i])
        i += 1
    if len(rest) < 2:
        print(json.dumps({'error': 'usage: entity_mask.py <a.png> <b.png> [--thr N] [--window ..]'}))
        return 2
    try:
        a = np.asarray(Image.open(rest[0]).convert('RGB'), dtype=np.int16)
        b = np.asarray(Image.open(rest[1]).convert('RGB'), dtype=np.int16)
    except Exception as exc:
        print(json.dumps({'error': str(exc)}))
        return 2
    if a.shape != b.shape:
        print(json.dumps({'error': 'size_mismatch',
                          'a': list(a.shape[:2]), 'b': list(b.shape[:2])}))
        return 2

    mask = np.abs(a - b).max(axis=2) > thr
    h, w = mask.shape
    total = int(mask.sum())
    if total == 0:
        out = {'w': w, 'h': h, 'frac': 0.0, 'cu': 0.5, 'cv': 0.5,
               'centroid': [0.5, 0.5], 'center_frac': 0.0, 'bbox': [0, 0, 0, 0]}
    else:
        ys, xs = np.nonzero(mask)
        xa, xb = int(w * 0.25), max(int(w * 0.75), int(w * 0.25) + 1)
        ya, yb = int(h * 0.25), max(int(h * 0.75), int(h * 0.25) + 1)
        inside = int(mask[ya:yb, xa:xb].sum())
        out = {'w': w, 'h': h, 'frac': round(total / float(w * h), 6),
               'cu': round(float(xs.mean()) / w, 4),
               'cv': round(float(ys.mean()) / h, 4),
               'centroid': [round(float(xs.mean()) / w, 4),
                            round(float(ys.mean()) / h, 4)],
               'center_frac': round(inside / float(total), 4),
               'bbox': [int(xs.min()), int(ys.min()), int(xs.max()), int(ys.max())]}
    # 掩膜区像素的均值 RGB 与「紫黑棋盘」占比：贴图缺失 / 坏图时 MC 渲染成紫黑棋盘，
    # 均值会漂到高 R 高 B 低 G，这两项把它单独判出来（emoji billboard 门禁用）。
    if total:
        px = a[mask]
        out['mean_a'] = [round(float(v), 1) for v in px.mean(axis=0)]
        mag = (px[..., 0] > 200) & (px[..., 1] < 80) & (px[..., 2] > 200)
        out['magenta_frac'] = round(float(mag.mean()), 5)
    else:
        out['mean_a'] = [0.0, 0.0, 0.0]
        out['magenta_frac'] = 0.0
    if window is not None:
        out.update(window_stats(mask, window))
    print(json.dumps(out))
    return 0


if __name__ == '__main__':
    sys.exit(main())
