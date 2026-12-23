#!/usr/bin/env python3
# 526 返工：居民手臂上下段语义判据（肩=袖色、前臂=肉色）。
#
# 只做语义判定，不碰 UV / 几何：把截图逐像素分类成「袖色」（Steve 青蓝袖、Alex 绿袖）与「肉色」，
# 再数「上为袖色、正下方为肉色」的竖向相邻像素对。手臂自然下垂时袖在上、前臂在下，竖向相邻就是
# 最直接的语义证据；若「肉色在上、袖色在下」占多数，说明上下段反了。
#
# 不引 PIL / numpy：解码复用 ci/visual/png_stats.py 的标准库 PNG 解码器，云端 runner 装没装
# 第三方包都不影响（与 png_stats.py / crop_png.py 同一套约束）。
#
# 用法：residents-arm-gate.py <截图.png> [最少相邻对数]
from __future__ import annotations

import os
import sys

sys.path.insert(0, os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..")))
from png_stats import _decode_png  # noqa: E402  标准库 PNG 解码，仓库内共用

DEFAULT_MIN_PAIRS = 20


def is_sleeve(r: int, g: int, b: int) -> bool:
    """袖色：Steve 青蓝 (0,175,175) / Alex 绿 (140,190,138) 这类绿通道独高的衬衫色。"""
    return g > 120 and (g - min(r, b)) > 40


def is_skin(r: int, g: int, b: int) -> bool:
    """肉色：红通道最高、红>=绿>蓝，且红足够亮（排除衬衫、头发、暗色块）。"""
    return r > 120 and r >= g and g > b and (r - g) >= 20 and (g - b) >= 5


def main() -> int:
    png = sys.argv[1]
    min_pairs = int(sys.argv[2]) if len(sys.argv) > 2 else DEFAULT_MIN_PAIRS
    width, height, pixels = _decode_png(png)
    sleeve = skin = pairs_down = pairs_up = 0
    for y in range(height - 1):
        row = y * width
        below = row + width
        for x in range(width):
            cr, cg, cb = pixels[row + x]
            nr, ng, nb = pixels[below + x]
            if is_sleeve(cr, cg, cb):
                sleeve += 1
                if is_skin(nr, ng, nb):
                    pairs_down += 1
            if is_skin(cr, cg, cb):
                skin += 1
                if is_sleeve(nr, ng, nb):
                    pairs_up += 1
    print('[526臂] 图像 %dx%d：袖色像素=%d 肉色像素=%d 袖上肉下=%d 肉上袖下=%d'
          % (width, height, sleeve, skin, pairs_down, pairs_up))
    if pairs_down < min_pairs:
        print('[526臂] ✗ 竖向「袖在上、肉在下」相邻对只有 %d（需 >= %d）：手臂上下段语义不对'
              % (pairs_down, min_pairs), file=sys.stderr)
        return 1
    if pairs_up >= pairs_down:
        print('[526臂] ✗ 肉上袖下对数 %d 不少于袖上肉下对数 %d：上下段疑似反了'
              % (pairs_up, pairs_down), file=sys.stderr)
        return 1
    print('[526臂] ✓ 竖向「袖在上、肉在下」相邻对=%d（>= %d，肩蓝袖 / 前臂肉色）'
          % (pairs_down, min_pairs))
    return 0


if __name__ == '__main__':
    sys.exit(main())