#!/usr/bin/env python3
"""G164：事件日志面板布局门禁 —— 左侧中部、不出屏、不压聊天栏。

用法：
    python tools/g164_log_layout.py <log_on.png> <log_off.png>

判定（854x480、GUI scale 2）：
  1. 开/关日志面板的差分必须落在左半屏（x < 1/3 宽）且宽度 >= 150、高度 >= 80，
     说明定位到的是日志面板本体而不是零散文字。
  2. 面板完整在屏内：x>=0、y>=0、右下角不越界。
  3. 面板底边必须高于聊天栏文字起始线（实测聊天首行 y≈296，取 480 的 0.62 倍作上限）。
  4. 面板竖直位置在屏幕中部：顶边 >= 屏幕高度 25%，底边 <= 屏幕高度 62%。
"""
import sys

import numpy as np
from PIL import Image

DIFF_THRESHOLD = 20
MIN_WIDTH = 150
MIN_HEIGHT = 80
CHAT_TOP_RATIO = 0.62
TOP_RATIO = 0.25


def load(path):
    return np.asarray(Image.open(path).convert("RGB")).astype(int)


def main():
    if len(sys.argv) != 3:
        raise SystemExit(__doc__)
    on = load(sys.argv[1])
    off = load(sys.argv[2])
    if on.shape != off.shape:
        raise SystemExit(f"两张图尺寸不一致：{on.shape} vs {off.shape}")
    h, w = on.shape[0], on.shape[1]
    d = np.abs(on - off).max(axis=2)
    ys, xs = np.where(d > DIFF_THRESHOLD)
    print(f"size={w}x{h} changed={len(xs)}")
    ok = True
    if len(xs) == 0:
        print("FAIL 开/关日志面板两张图完全一样，面板没画出来")
        ok = False
        bb = None
    else:
        bb = (int(xs.min()), int(ys.min()), int(xs.max()), int(ys.max()))
        x0, y0, x1, y1 = bb
        print(f"log panel bbox={bb}")
        checks = [
            ("差分在左半屏", x1 < w / 3, f"x1={x1} < {w/3:.0f}"),
            ("宽度 >= 150", x1 - x0 + 1 >= MIN_WIDTH, f"{x1-x0+1}px"),
            ("高度 >= 80", y1 - y0 + 1 >= MIN_HEIGHT, f"{y1-y0+1}px"),
            ("不出屏（左上）", x0 >= 0 and y0 >= 0, f"({x0},{y0})"),
            ("不出屏（右下）", x1 < w and y1 < h, f"({x1},{y1})"),
            ("顶边在屏幕中部以上", y0 >= h * TOP_RATIO, f"y0={y0} >= {h*TOP_RATIO:.0f}"),
            ("底边不压聊天栏", y1 <= h * CHAT_TOP_RATIO, f"y1={y1} <= {h*CHAT_TOP_RATIO:.0f}"),
        ]
        for label, cond, detail in checks:
            print(("ok " if cond else "FAIL ") + f"{label}（{detail}）")
            ok = ok and cond
    print("G164", "PASS" if ok else "FAIL")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
