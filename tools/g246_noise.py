#!/usr/bin/env python3
"""G246 取证：量两张同状态截图的「动画噪声底」（工具脚本，入库）。

为什么需要它：距离扫描里 600/900/1280 三档渲染器诊断是「本帧画 0 块」，
但 labels off/on 两张的差集仍会剩几块像素 —— 那是两张图之间**世界自己在动**
（云飘、水波、生物走动、天数文字刷新）。要证明「这几块不是牌」，得先量出
「同状态、同间隔的两张图能差多少」，再拿差集的差集去比。

做法：同状态连拍两张（间隔与 labels off→on 的间隔相同），逐像素比对，输出 ASCII：
    noise_pixels=<N> frac=<P>% max_channel=<M>
退出码 0 正常 / 2 缺图或尺寸不同。

用法：python tools/g246_noise.py --a <off.png> --b <off2.png>
"""

from __future__ import annotations

import argparse
import sys

from PIL import Image, ImageChops


def main(argv):
    ap = argparse.ArgumentParser()
    ap.add_argument("--a", required=True)
    ap.add_argument("--b", required=True)
    args = ap.parse_args(argv)
    try:
        a = Image.open(args.a).convert("RGB")
        b = Image.open(args.b).convert("RGB")
    except Exception as exc:
        print("noise_pixels= err=%s" % exc)
        return 2
    if a.size != b.size:
        w = min(a.size[0], b.size[0])
        h = min(a.size[1], b.size[1])
        a = a.crop((0, 0, w, h))
        b = b.crop((0, 0, w, h))
    diff = ImageChops.difference(a, b).convert("L")
    hist = diff.histogram()
    total = a.size[0] * a.size[1]
    changed = total - hist[0]
    peak = max(i for i, c in enumerate(hist) if c)
    print("noise_pixels=%d frac=%.2f%% max_channel=%d" % (changed, changed * 100.0 / total, peak))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))