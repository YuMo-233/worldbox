#!/usr/bin/env python3
"""G242 图标判据：截一块图标区域，量「是不是 16×16 块状放大」。

三个读数：
  颜色数      —— 16×16 像素图放大后颜色数很少（≤32）；72×72 Twemoji 缩放后成百上千
  最长同色游程 —— 块状放大的特征：同一颜色沿 x 连续很多像素（≈放大倍数 × 原图块宽）
  中间色比例  —— 线性过滤缩小的特征：大量像素颜色落在两端之间，而不是非黑即白

用法：
  python tools/g242_icon_detail.py --shot <png> --region 名字=x,y,w,h [--region ...] [--json out]

退出码 0 = 至少一块图标带高清特征（颜色数 ≥ 48 且 中间色比例 ≥ 0.08），1 = 全是块状放大。
"""
import argparse
import json
import sys

from PIL import Image

try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass

MIN_COLORS = 48
MIN_MID = 0.08
# 中暗端与亮端之外算「中间色」：两端各留 12% 余量，免得把纹理自带的深色当过渡色
MID_LO = 0.12
MID_HI = 0.88


def load_pixels(path):
    image = Image.open(path).convert("RGB")
    return image.load(), image.size


def region_pixels(pixels, region):
    x, y, w, h = region
    return [[pixels[x + i, y + j] for i in range(w)] for j in range(h)]


def analyze(pixels, region):
    rows = region_pixels(pixels, region)
    h = len(rows)
    w = len(rows[0]) if h else 0
    colors = {}
    for row in rows:
        for px in row:
            colors[px] = colors.get(px, 0) + 1
    total = w * h
    # 最长同色横向游程（块状放大的指纹）
    longest = 0
    for row in rows:
        run = 1
        for i in range(1, w):
            if row[i] == row[i - 1]:
                run += 1
                longest = max(longest, run)
            else:
                run = 1
    # 中间色：亮度落在 12%~88% 之间的像素占比
    mid = 0
    for row in rows:
        for r, g, b in row:
            lum = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0
            if MID_LO <= lum <= MID_HI:
                mid += 1
    return {
        "region": list(region),
        "size": [w, h],
        "colors": len(colors),
        "top_color_share": round(max(colors.values()) / total, 4) if colors else 0.0,
        "longest_run_x": longest,
        "mid_tone_share": round(mid / total, 4) if total else 0.0,
    }


def parse_region(text):
    name, _, numbers = text.partition("=")
    if not numbers:
        raise argparse.ArgumentTypeError("区域要写成 名字=x,y,w,h：" + text)
    parts = [int(v) for v in numbers.split(",")]
    if len(parts) != 4:
        raise argparse.ArgumentTypeError("区域要 4 个整数：" + text)
    return name, tuple(parts)


def main(argv):
    parser = argparse.ArgumentParser(description="G242：图标是不是高清图缩着画")
    parser.add_argument("--shot", required=True)
    parser.add_argument("--region", action="append", required=True, type=parse_region)
    parser.add_argument("--json")
    args = parser.parse_args(argv)

    pixels, size = load_pixels(args.shot)
    print(f"截图 {args.shot} 尺寸={size}")
    ok_regions = 0
    readings = []
    for name, region in args.region:
        reading = analyze(pixels, region)
        reading["name"] = name
        readings.append(reading)
        hd = reading["colors"] >= MIN_COLORS and reading["mid_tone_share"] >= MIN_MID
        verdict = "高清" if hd else "块状放大"
        print(f"[{name}] 区域={region} 颜色数={reading['colors']} 最长同色游程={reading['longest_run_x']}"
              f" 中间色={reading['mid_tone_share']} 主色占比={reading['top_color_share']}  {verdict}")
        if hd:
            ok_regions += 1
    if args.json:
        with open(args.json, "w", encoding="utf-8") as handle:
            json.dump({"shot": args.shot, "readings": readings}, handle, ensure_ascii=False, indent=2)
    if ok_regions == 0:
        print("没量到高清图标：全是块状放大")
        return 1
    print(f"{ok_regions}/{len(args.region)} 块图标带高清特征，通过")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
