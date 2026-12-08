#!/usr/bin/env python3
"""G240/G241 前置：用 labels on/off 两张截图的差集框出名牌矩形（不靠肉眼、不靠暗度阈值）。

为什么要差集而不是暗度：牌底是半透明黑压在画面上，暗度随地形变；而 /worldbox ui labels off
只关名牌、不动世界，两张图的差集恰好就是「这一帧画出来的牌」的像素集合，连文字、图标、
选中金圈都算在内 —— 这就是 G241 要的「四段文字完整可见」的判定区域。

用法：
    python tools/g240_plate_boxes.py docs/debug_shots/nameplate-hd/_01-labels-off.png \
                                    docs/debug_shots/nameplate-hd/01-perspective.png

输出每块：x y w h area（设备像素），按面积从大到小。
"""

import sys

from PIL import Image

try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass


def boxes(a_path, b_path, min_area=200):
    a = Image.open(a_path).convert("RGB")
    b = Image.open(b_path).convert("RGB")
    if a.size != b.size:
        raise SystemExit("两张图尺寸不同：%s %s" % (a.size, b.size))
    w, h = a.size
    pa = a.load()
    pb = b.load()
    mask = [[False] * w for _ in range(h)]
    for j in range(h):
        for i in range(w):
            if pa[i, j] != pb[i, j]:
                mask[j][i] = True
    seen = [[False] * w for _ in range(h)]
    out = []
    for j0 in range(h):
        for i0 in range(w):
            if not mask[j0][i0] or seen[j0][i0]:
                continue
            stack = [(i0, j0)]
            seen[j0][i0] = True
            x0 = x1 = i0
            y0 = y1 = j0
            area = 0
            while stack:
                i, j = stack.pop()
                area += 1
                x0 = min(x0, i)
                x1 = max(x1, i)
                y0 = min(y0, j)
                y1 = max(y1, j)
                # 8 邻域：字体描边/抗锯齿会把斜边连成一条，4 邻域会把一块牌拆成碎片
                for di in (-1, 0, 1):
                    for dj in (-1, 0, 1):
                        ni, nj = i + di, j + dj
                        if 0 <= ni < w and 0 <= nj < h and mask[nj][ni] and not seen[nj][ni]:
                            seen[nj][ni] = True
                            stack.append((ni, nj))
            if area >= min_area:
                out.append((x0, y0, x1 - x0 + 1, y1 - y0 + 1, area))
    out.sort(key=lambda box: -box[4])
    return out


def main(argv):
    if len(argv) != 2:
        raise SystemExit("用法：g240_plate_boxes.py <labels-off.png> <labels-on.png>")
    found = boxes(argv[0], argv[1])
    if not found:
        print("没找到任何差异块（两张图完全相同？）")
        return 1
    for x, y, w, h, area in found:
        print("x=%d y=%d w=%d h=%d area=%d" % (x, y, w, h, area))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
