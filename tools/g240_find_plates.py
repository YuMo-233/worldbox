#!/usr/bin/env python3
"""G240 前置：在截图里找名牌（暗底矩形）与顶部提示行（横幅暗条）的屏幕区域。

给 tools/g240_text_density.py 提供 --region 用的坐标，免得靠肉眼估。
判据（不靠肉眼）：
  * 牌底是 BG_ALPHA=191 的黑底压在画面上，像素亮度 < 70；地形/精灵是亮色，一般不落进来。
  * 城牌 = 148×40 牌面像素、军牌 = 162×44，按 G240 那轮 guiScale=2 折算成设备像素后是
    370×100 / 405×110（改前 kokanee 那张 guiScale=1 的老图则是 185×50 / 203×55）。
    所以这里不写死尺寸：给一组「宽高范围」按缩放系数缩放，比例固定，尺寸随缩放变。
  * 提示行是顶部横贯的一条暗条（宽 ≥ 240 设备像素、高 20–60），文字在其内部居中。

用法：
    python tools/g240_find_plates.py --shot 02-ortho.png --scale 2
    python tools/g240_find_plates.py --shot 01-perspective.png --scale 2 --json boxes.json
"""

import argparse
import json

from PIL import Image

DARK = 70


def mask_dark(image):
    w, h = image.size
    px = image.load()
    return [[px[i, j][0] < DARK and px[i, j][1] < DARK and px[i, j][2] < DARK for i in range(w)] for j in range(h)]


def components(mask, w, h, min_area=2000):
    """4 邻域连通块（用栈而不是递归，牌子多的时候也不会爆栈）。"""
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
                x0 = min(x0, i); x1 = max(x1, i)
                y0 = min(y0, j); y1 = max(y1, j)
                for di, dj in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                    ni, nj = i + di, j + dj
                    if 0 <= ni < w and 0 <= nj < h and mask[nj][ni] and not seen[nj][ni]:
                        seen[nj][ni] = True
                        stack.append((ni, nj))
            if area >= min_area:
                out.append({"x": x0, "y": y0, "w": x1 - x0 + 1, "h": y1 - y0 + 1, "area": area})
    return out


def classify(boxes, scale):
    """按牌面比例分类：城牌 148:40、军牌 162:44（都容许 ±15%）。"""
    plates, banner, other = [], [], []
    for b in boxes:
        aspect = b["w"] / b["h"]
        city = 148 / 40
        army = 162 / 44
        if abs(aspect - city) / city < 0.18 or abs(aspect - army) / army < 0.18:
            plates.append(b)
        elif b["w"] >= 240 * scale and b["h"] <= 60 * scale and b["y"] <= 120 * scale:
            banner.append(b)
        else:
            other.append(b)
    return plates, banner, other


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--shot", required=True)
    ap.add_argument("--scale", type=float, default=2.0, help="GUI 缩放（设备像素 = GUI 像素 × scale）")
    ap.add_argument("--json", help="把结果写进这个文件")
    args = ap.parse_args()

    image = Image.open(args.shot).convert("RGB")
    w, h = image.size
    mask = mask_dark(image)
    boxes = components(mask, w, h)
    plates, banner, other = classify(boxes, args.scale)

    print(f"image={args.shot} size={w}x{h} scale={args.scale:g}")
    for name, group in (("plate", plates), ("banner", banner), ("other-dark", other)):
        for b in group:
            print(f"  {name:10s} x={b['x']:4d} y={b['y']:4d} w={b['w']:4d} h={b['h']:4d} area={b['area']} aspect={b['w']/b['h']:.2f}")
    if args.json:
        with open(args.json, "w", encoding="utf-8") as fh:
            json.dump({"image": args.shot, "scale": args.scale, "plates": plates, "banner": banner, "other": other}, fh, ensure_ascii=False, indent=2)
        print(f"  -> {args.json}")


if __name__ == "__main__":
    main()