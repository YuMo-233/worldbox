#!/usr/bin/env python3
"""G240 / G241 取证：量「1 个字体像素 = 几个设备像素」。

原理：Minecraft 的点阵字没有抗锯齿，一个字体像素落屏后是一块 k×k 的纯色方块。
把区域里「亮色文字像素」取出来（白色字 + 深色牌底/提示条底，阴影是 25% 亮度，被阈值挡掉），
再看这些像素在 x / y 方向的边界位置：它们必然落在 x0 + k·i 的网格上，
于是「相邻边界间距的最大公约数」就是 k。k 是整数 → 字体像素 = 整数个设备像素。

用法：
    python tools/g240_text_density.py --shot docs/debug_shots/nameplate-hd/02-ortho.png \
        --region city-name=300,60,200,40 --region banner=100,20,600,20 [--json out.json]

    # 只量亮度连通块的外框（G241：文字完整可见、不出界）
    python tools/g240_text_density.py --shot a.png --region troops=250,150,200,30 --bbox

退出码：0 = 所有区域都量到整数 k；1 = 有区域的 k 不是整数（或量不出来）。
"""

import argparse
import json
import math
import sys

from PIL import Image

# Windows 控制台默认 GBK，中文/符号混排会 UnicodeEncodeError：先钉成 UTF-8
try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass

# 文字像素的亮度阈值：白色字是 255，阴影约 63，深色牌底 < 40
BRIGHT = 190


def load_pixels(path):
    image = Image.open(path).convert("RGB")
    return image


def bright_mask(image, region, bright=BRIGHT):
    x, y, w, h = region
    crop = image.crop((x, y, x + w, y + h))
    pixels = crop.load()
    mask = [[False] * w for _ in range(h)]
    for j in range(h):
        for i in range(w):
            r, g, b = pixels[i, j]
            if r >= bright and g >= bright and b >= bright:
                mask[j][i] = True
    return mask


def edges_1d(flags):
    """返回 flags 里 True/False 翻转处的下标（相对区域原点）。"""
    out = []
    for i in range(1, len(flags)):
        if flags[i] != flags[i - 1]:
            out.append(i)
    return out


def column_has(mask, w, h):
    return [any(mask[j][i] for j in range(h)) for i in range(w)]


def row_has(mask, w, h):
    return [any(mask[i][j] for j in range(w)) for i in range(h)]


def gcd_of(values):
    g = 0
    for value in values:
        g = math.gcd(g, value)
    return g


def run_histogram(flags):
    """连续 True 段的长度分布（只统计非零段）。"""
    hist = {}
    run = 0
    for flag in flags:
        if flag:
            run += 1
        elif run:
            hist[run] = hist.get(run, 0) + 1
            run = 0
    if run:
        hist[run] = hist.get(run, 0) + 1
    return dict(sorted(hist.items()))


def bbox(mask, w, h):
    xs = [i for i in range(w) if any(mask[j][i] for j in range(h))]
    ys = [j for j in range(h) if any(mask[j][i] for i in range(w))]
    if not xs:
        return None
    return (xs[0], ys[0], xs[-1], ys[-1])


def grid_offsets(mask, w, h):
    """亮像素坐标相对区域原点，按 k 取模要一致才可能是 k×k 实心块。"""
    return [(i, j) for j in range(h) for i in range(w) if mask[j][i]]


def block_test(mask, w, h, k):
    """整块判据：每个亮像素所在的 k×k 整块全部是亮的。

    网格相位取自文字外框左上角（真字体在屏幕上就是整格对齐的，所有字形共用一套网格），
    再要求**没有一个亮像素落在半像素边界上**，即整幅字确实由 k×k 实心块拼成。
    比「相邻边界间距最大公约数」硬：间距是 k 的倍数只说明「可能是 k 倍」。
    返回 (是否通过, 通过的亮像素数, 总亮像素数)。
    """
    points = grid_offsets(mask, w, h)
    if not points:
        return False, 0, 0
    box = bbox(mask, w, h)
    ox = box[0] % k
    oy = box[1] % k
    total = len(points)
    ok = 0
    judged = 0
    for i, j in points:
        bx = i - ((i - ox) % k)
        by = j - ((j - oy) % k)
        if bx < 0 or by < 0 or bx + k > w or by + k > h:
            # 整块越出裁剪区，判不了，跳过（不当作失败）
            continue
        judged += 1
        solid = True
        for a in range(k):
            for b in range(k):
                if not mask[by + b][bx + a]:
                    solid = False
                    break
            if not solid:
                break
        if not solid:
            return False, ok, total
        ok += 1
    return (judged > 0 and ok == judged), ok, total


def measure(image, name, region, bright=BRIGHT):
    x, y, w, h = region
    mask = bright_mask(image, region, bright)
    cols = column_has(mask, w, h)
    rows = row_has(mask, w, h)
    xs = edges_1d(cols)
    ys = edges_1d(rows)
    dx = [b - a for a, b in zip(xs, xs[1:])]
    dy = [b - a for a, b in zip(ys, ys[1:])]
    kx = gcd_of(dx) if dx else 0
    ky = gcd_of(dy) if dy else 0
    box = bbox(mask, w, h)
    passing = [k for k in range(1, 9) if block_test(mask, w, h, k)[0]]
    return {
        "name": name,
        "region": [x, y, w, h],
        "device_pixels_per_font_pixel_x": kx,
        "device_pixels_per_font_pixel_y": ky,
        "min_edge_gap_x": min(dx) if dx else 0,
        "min_edge_gap_y": min(dy) if dy else 0,
        "edge_gaps_x": dx,
        "edge_gaps_y": dy,
        "run_lengths_x": run_histogram(cols),
        "run_lengths_y": run_histogram(rows),
        "block_passing_k": passing,
        "text_bbox": box,
        "bright_pixels": sum(1 for j in range(h) for i in range(w) if mask[j][i]),
    }


def parse_region(text):
    name, _, numbers = text.partition("=")
    if not numbers:
        raise argparse.ArgumentTypeError("区域要写成 名字=x,y,w,h：" + text)
    parts = [int(part) for part in numbers.split(",")]
    if len(parts) != 4:
        raise argparse.ArgumentTypeError("区域要四个数（x,y,w,h）：" + text)
    return name, tuple(parts)


def main(argv):
    parser = argparse.ArgumentParser(description="量名牌 / 提示行的字体像素密度")
    parser.add_argument("--shot", required=True, help="截图 PNG")
    parser.add_argument("--region", action="append", type=parse_region, default=[],
                        help="名字=x,y,w,h（可重复）")
    parser.add_argument("--bright", type=int, default=BRIGHT, help="文字像素亮度阈值，默认 190")
    parser.add_argument("--json", help="把读数写到这个文件")
    parser.add_argument("--bbox", action="store_true", help="只报文字外框（G241 用）")
    args = parser.parse_args(argv)

    if not args.region:
        parser.error("至少要给一个 --region")

    image = load_pixels(args.shot)
    results = []
    bad = []
    for name, region in args.region:
        reading = measure(image, name, region, args.bright)
        results.append(reading)
        if args.bbox:
            print(f"[{name}] 区域={region} 亮像素={reading['bright_pixels']} 外框={reading['text_bbox']}")
            if reading["bright_pixels"] == 0:
                bad.append(name)
            continue
        kx = reading["device_pixels_per_font_pixel_x"]
        ky = reading["device_pixels_per_font_pixel_y"]
        passing = reading["block_passing_k"]
        k_min = min(passing) if passing else 0
        k_max = max(passing) if passing else 0
        # k=1 恒成立（每个像素自己就是 1×1 块），真正有信息量的是「能过到多大」
        verdict = f"整块网格 {k_max}× OK" if k_max >= 2 else "像素没对齐 FAIL"
        print(f"[{name}] 区域={region} 整块 k={passing} k_max={k_max}"
              f"  gcd x={kx} y={ky}  {verdict}"
              f"  亮像素={reading['bright_pixels']} 外框={reading['text_bbox']}")
        if k_max < 2:
            bad.append(name)

    if args.json:
        with open(args.json, "w", encoding="utf-8") as handle:
            json.dump(results, handle, ensure_ascii=False, indent=2)
        print("读数已写入 " + args.json)

    if bad:
        print("不合格区域：" + ", ".join(bad))
        return 1
    print("全部区域都是整数倍字体像素 OK")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))