#!/usr/bin/env python3
"""G241 字形尺寸不回退：一块牌上的四段文字各自完整、互不重叠、不贴牌边。

做法：给牌框和四段文字的取样框，量每段的墨迹包围盒（ink bbox），然后判三件事：
  1. 每段都有墨迹（ink > 0），且墨迹高度落在 12..24 设备像素（完整字形，不是被切掉一半）
  2. 每段墨迹框完全落在牌框内、离牌边 >= MARGIN 设备像素（没被牌边截断）
  3. 任意两段墨迹框不相交（没重叠）

用法：
  python tools/g241_segments.py --shot <png> --plate 牌名=x,y,w,h \
      --seg 城名=x,y,w,h@阈值 --seg 人口=... --seg 兵力=... --seg 目标=...
  阈值省略时按 220；纯白城名用 245、暗白第二行用 220。

退出码 0 = 全部通过，1 = 有段不合格。
"""
import argparse
import json
import sys

from PIL import Image

try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass

MARGIN = 1          # 墨迹离牌边至少这么多设备像素（牌框由差集块量出，自带 1 像素误差）
MIN_GLYPH_H = 12    # 完整字形的最小墨迹高
MAX_GLYPH_H = 24    # 完整字形的最大墨迹高
DEFAULT_THR = 220


def load_lum(path):
    # 与 tools/g240_text_density.py 一致用「最大通道」当亮度：暗白文字（最大通道 233、
    # 加权亮度只有 221）在加权亮度下阈值一高就整体消失。
    image = Image.open(path).convert("RGB")
    width, height = image.size
    pixels = image.load()
    lum = [[max(pixels[x, y]) for x in range(width)] for y in range(height)]
    return lum, width, height


def parse_box(text, with_thr):
    name, _, numbers = text.partition("=")
    if not numbers:
        raise argparse.ArgumentTypeError("取样框要写成 名字=x,y,w,h：" + text)
    thr = DEFAULT_THR
    if "@" in numbers:
        numbers, _, raw_thr = numbers.partition("@")
        thr = int(raw_thr)
    parts = [int(v) for v in numbers.split(",")]
    if len(parts) != 4:
        raise argparse.ArgumentTypeError("取样框要 4 个整数：" + text)
    return (name, tuple(parts), thr) if with_thr else (name, tuple(parts))


def ink_bbox(lum, W, H, box, thr):
    x, y, w, h = box
    x0, y0 = max(0, x), max(0, y)
    x1, y1 = min(W, x + w), min(H, y + h)
    min_x = min_y = None
    max_x = max_y = -1
    ink = 0
    for yy in range(y0, y1):
        row = lum[yy]
        for xx in range(x0, x1):
            if row[xx] >= thr:
                ink += 1
                if min_x is None or xx < min_x:
                    min_x = xx
                if min_y is None or yy < min_y:
                    min_y = yy
                if xx > max_x:
                    max_x = xx
                if yy > max_y:
                    max_y = yy
    if min_x is None:
        return {"ink": 0, "bbox": None, "height": 0}
    return {"ink": ink, "bbox": (min_x, min_y, max_x + 1, max_y + 1), "height": max_y - min_y + 1}


def overlaps(a, b):
    ax0, ay0, ax1, ay1 = a
    bx0, by0, bx1, by1 = b
    return ax0 < bx1 and bx0 < ax1 and ay0 < by1 and by0 < ay1


def main(argv):
    parser = argparse.ArgumentParser(description="G241：四段文字完整、不截断、不重叠")
    parser.add_argument("--shot", required=True)
    parser.add_argument("--plate", required=True, type=lambda t: parse_box(t, False))
    parser.add_argument("--seg", action="append", required=True, type=lambda t: parse_box(t, True))
    parser.add_argument("--json")
    parser.add_argument("--min-glyph-h", type=int, default=MIN_GLYPH_H,
                        help="墨迹高下限（默认 %d）；牌窄于约 160 设备像素时最下面一行字会按"
                             "NameplateTextLayout 的竖向兜底降到 1 设备像素/字体像素，"
                             "此时用 --min-glyph-h 显式给出按牌宽算出的下限" % MIN_GLYPH_H)
    parser.add_argument("--max-glyph-h", type=int, default=MAX_GLYPH_H,
                        help="墨迹高上限（默认 %d）" % MAX_GLYPH_H)
    args = parser.parse_args(argv)

    lo, hi = args.min_glyph_h, args.max_glyph_h
    plate_name, (px, py, pw, ph) = args.plate
    plate = (px, py, px + pw, py + ph)
    lum, W, H = load_lum(args.shot)
    print("截图 %s 尺寸=%dx%d  牌 %s=(%d,%d,%d,%d)  字高判据 %d..%d"
          % (args.shot, W, H, plate_name, px, py, pw, ph, lo, hi))

    readings = []
    failures = []
    for name, box, thr in args.seg:
        reading = ink_bbox(lum, W, H, box, thr)
        reading.update({"name": name, "box": box, "thr": thr, "problems": []})
        problems = reading["problems"]
        if reading["ink"] == 0:
            problems.append("没量到墨迹（阈值 %d 太高或这段没画）" % thr)
        else:
            x0, y0, x1, y1 = reading["bbox"]
            reading["abs_bbox"] = [x0, y0, x1, y1]
            if not (lo <= reading["height"] <= hi):
                problems.append("墨迹高 %d 不在 %d..%d（字形可能被切掉）"
                                % (reading["height"], lo, hi))
            if x0 < plate[0] + MARGIN or x1 > plate[2] - MARGIN:
                problems.append("横向越界：墨迹 x=%d..%d，牌内允许 %d..%d"
                                % (x0, x1, plate[0] + MARGIN, plate[2] - MARGIN))
            if y0 < plate[1] + MARGIN or y1 > plate[3] - MARGIN:
                problems.append("纵向越界：墨迹 y=%d..%d，牌内允许 %d..%d"
                                % (y0, y1, plate[1] + MARGIN, plate[3] - MARGIN))
        reading["pass"] = not problems
        readings.append(reading)
        if problems:
            failures.append(name)
        bbox_text = "无" if reading["bbox"] is None else "%d,%d..%d,%d" % reading["bbox"]
        print("[%s] %s 阈值=%d 墨迹=%d 框=%s 字高=%d"
              % ("PASS" if reading["pass"] else "FAIL", name, thr, reading["ink"], bbox_text, reading["height"]))
        for problem in problems:
            print("     - " + problem)

    # 两两不重叠
    boxes = [(r["name"], r["bbox"]) for r in readings if r["bbox"]]
    for i in range(len(boxes)):
        for j in range(i + 1, len(boxes)):
            if overlaps(boxes[i][1], boxes[j][1]):
                failures.append("%s×%s 重叠" % (boxes[i][0], boxes[j][0]))
                print("[FAIL] %s 与 %s 的墨迹框相交" % (boxes[i][0], boxes[j][0]))

    if args.json:
        with open(args.json, "w", encoding="utf-8") as handle:
            json.dump({"shot": args.shot, "plate": plate, "segments": readings}, handle,
                      ensure_ascii=False, indent=2)
    if failures:
        print("总判定：不通过 —— " + "；".join(failures))
        return 1
    print("总判定：通过（%d 段全部完整、不越界、不重叠）" % len(readings))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))