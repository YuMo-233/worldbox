#!/usr/bin/env python3
"""烧痕覆盖色的定向差分：只在「这把火真的改过」的像素上比。

为什么不能只用整图 mean_abs_diff：沙盘的像素风着色器（Moss 调色板 + bayer 抖动 + 量化）
会把很小的色差吸到不同的调色板档上，重进一次远景网格重建后整图会多出 4~5% 的杂乱差
（事件日志面板、名牌、树梢都在变），把火那点信号（整图 2%）盖掉。

所以先拿「烧前 vs 烧后」的差找出火改过的像素（默认阈值 20），再在这些像素上分别比
「烧后 vs 重进」和「烧前 vs 重进」：覆盖色真被抄回来时，前者应明显小于后者。

用法：python fire_mask_diff.py <烧前.png> <烧后.png> <重进.png> [阈值]
输出（每行一个 key=value，便于脚本 sed 取）：
  mask_px=…                  火改过的像素数
  on_mask_before_burned=…    这些像素上的 火信号（越大越说明火真改了画面）
  on_mask_burned_reenter=…   这些像素上 烧后 vs 重进（覆盖色抄回来 → 应接近 0）
  on_mask_before_reenter=…   这些像素上 烧前 vs 重进（覆盖色丢了 → 会和上一个一样大）
"""
import os
import sys

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
import png_stats  # noqa: E402  （同目录树里的解码器，纯标准库）


def mean_diff(a, b, idx):
    if not idx:
        return float("nan")
    total = 0
    for i in idx:
        pa = a[i]
        pb = b[i]
        total += (abs(pa[0] - pb[0]) + abs(pa[1] - pb[1]) + abs(pa[2] - pb[2])) / 3.0
    return total / len(idx)


def main(argv):
    if len(argv) < 4:
        print(__doc__, file=sys.stderr)
        return 2
    before_png, burned_png, reenter_png = argv[1], argv[2], argv[3]
    threshold = float(argv[4]) if len(argv) > 4 else 20.0
    wb, hb, before = png_stats._decode_png(before_png)
    wu, hu, burned = png_stats._decode_png(burned_png)
    wr, hr, reenter = png_stats._decode_png(reenter_png)
    if (wb, hb) != (wu, hu) or (wb, hb) != (wr, hr):
        print("三张图尺寸不一致：%s %s %s" % ((wb, hb), (wu, hu), (wr, hr)), file=sys.stderr)
        return 1
    mask = [i for i in range(wb * hb)
            if (abs(before[i][0] - burned[i][0]) + abs(before[i][1] - burned[i][1])
                + abs(before[i][2] - burned[i][2])) / 3.0 > threshold]
    print("mask_px=%d" % len(mask))
    print("on_mask_before_burned=%.4f" % mean_diff(before, burned, mask))
    print("on_mask_burned_reenter=%.4f" % mean_diff(burned, reenter, mask))
    print("on_mask_before_reenter=%.4f" % mean_diff(before, reenter, mask))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))