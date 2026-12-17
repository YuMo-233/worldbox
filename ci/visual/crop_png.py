#!/usr/bin/env python3
"""把一张 PNG 按矩形裁下来、可选整数倍放大（最近邻），另存一张。

为什么要有这个：云端拍图只存盘不回看（会话撑不住），但「面板细节」这种证据需要一张
裁切放大的特写，人眼一看就知道按钮 / 分类排布对不对。判据仍然读 DOM 读数与像素统计，
**特写只用于给人看**，不参与任何断言。

纯标准库（zlib + 自己那份 png_stats 解码器），与 ci/visual/png_stats.py 同一套口径，
不引 PIL / numpy：runner 上装没装都不能影响门禁。

用法：
  python3 ci/visual/crop_png.py --in a.png --out b.png --rect 6,180,200,60 [--scale 3]
  python3 ci/visual/crop_png.py --in a.png --out b.png --rect 6,180,200,60 --dry-run

--dry-run 只打印裁切后的几何（给场景脚本留读数），不写文件。
退出码：0 成功；2 参数有问题（矩形出界 / 文件读不出来）。
"""
from __future__ import annotations

import argparse
import struct
import sys
import zlib

sys.path.insert(0, str(__import__("os").path.dirname(__file__)))

from png_stats import _decode_png  # noqa: E402  （同一套解码，保证读数口径一致）


def _encode_png(path: str, width: int, height: int, pixels: list[tuple[int, int, int]]) -> None:
    """把 RGB 像素写成 8 位真彩 PNG（无隔行、无调色板）。"""
    raw = bytearray()
    for y in range(height):
        raw.append(0)  # filter type 0（None），逐行不滤波
        base = y * width
        for x in range(width):
            r, g, b = pixels[base + x]
            raw.extend((r & 0xFF, g & 0xFF, b & 0xFF))

    def chunk(kind: bytes, payload: bytes) -> bytes:
        return (struct.pack(">I", len(payload)) + kind + payload
                + struct.pack(">I", zlib.crc32(kind + payload) & 0xFFFFFFFF))

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    with open(path, "wb") as handle:
        handle.write(b"\x89PNG\r\n\x1a\n")
        handle.write(chunk(b"IHDR", ihdr))
        handle.write(chunk(b"IDAT", zlib.compress(bytes(raw), 6)))
        handle.write(chunk(b"IEND", b""))


def _parse_rect(text: str) -> tuple[int, int, int, int]:
    parts = [p for p in text.replace("x", ",").split(",") if p.strip()]
    if len(parts) != 4:
        raise ValueError("rect 要四个数：x,y,w,h（收到 %r）" % text)
    return tuple(int(round(float(p))) for p in parts)  # type: ignore[return-value]


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(add_help=True)
    parser.add_argument("--in", dest="source", required=True)
    parser.add_argument("--out", dest="target", required=True)
    parser.add_argument("--rect", required=True, help="x,y,w,h（设备像素）")
    parser.add_argument("--scale", type=int, default=1, help="整数倍放大，默认 1")
    parser.add_argument("--filter", dest="resample", choices=("nearest", "smooth"), default="nearest",
                        help="放大方式：nearest=最近邻（默认，像素类证据）；smooth=双线性（文字特写别变成 4×4 方块）")
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args(argv)

    try:
        src_width, src_height, pixels = _decode_png(args.source)
    except Exception as error:  # noqa: BLE001 —— 读不出来就是退出码 2，别抛栈
        print("[crop] 读不出来 %s：%s" % (args.source, error))
        return 2

    try:
        x, y, w, h = _parse_rect(args.rect)
    except ValueError as error:
        print("[crop] %s" % error)
        return 2

    # 夹到图内：面板贴着底边时 y+h 很容易多出几像素
    x = max(0, min(x, src_width - 1))
    y = max(0, min(y, src_height - 1))
    w = min(w, src_width - x)
    h = min(h, src_height - y)
    if w <= 0 or h <= 0:
        print("[crop] 矩形落在图外：%s 在 %dx%d 上" % (args.rect, src_width, src_height))
        return 2

    scale = max(1, args.scale)
    print("[crop] 源 %dx%d → 裁 %d,%d,%d,%d ×%d → %dx%d → %s"
          % (src_width, src_height, x, y, w, h, scale, w * scale, h * scale, args.target))
    if args.dry_run:
        return 0

    out: list[tuple[int, int, int]] = []
    if args.resample == "smooth" and scale > 1:
        # 双线性：像素中心对齐取样，13px 汉字放大 4 倍后笔画还是连着的，不会变成一方块一方块
        xs = []
        for ox in range(w * scale):
            sx = (ox + 0.5) / scale - 0.5
            sx = 0.0 if sx < 0 else (w - 1 if sx > w - 1 else sx)
            x0 = int(sx)
            xs.append((x0, min(x0 + 1, w - 1), sx - x0))
        for oy in range(h * scale):
            sy = (oy + 0.5) / scale - 0.5
            sy = 0.0 if sy < 0 else (h - 1 if sy > h - 1 else sy)
            y0 = int(sy)
            y1 = min(y0 + 1, h - 1)
            fy = sy - y0
            base0 = (y + y0) * src_width + x
            base1 = (y + y1) * src_width + x
            for x0, x1, fx in xs:
                p00 = pixels[base0 + x0]
                p01 = pixels[base0 + x1]
                p10 = pixels[base1 + x0]
                p11 = pixels[base1 + x1]
                out.append(tuple(
                    int(round(p00[i] * (1 - fx) * (1 - fy) + p01[i] * fx * (1 - fy)
                              + p10[i] * (1 - fx) * fy + p11[i] * fx * fy))
                    for i in range(3)))
    else:
        for dy in range(h):
            row = (y + dy) * src_width
            for _ in range(scale):
                for dx in range(w):
                    value = pixels[row + x + dx]
                    out.extend([value] * scale)
    try:
        _encode_png(args.target, w * scale, h * scale, out)
    except OSError as error:
        print("[crop] 写不出来 %s：%s" % (args.target, error))
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))