#!/usr/bin/env python3
"""通用层：PNG 取景框像素探针（G265 的云端判据）。

为什么需要它：旧版 worldbox 自己画取景框（`client/photo` 那个包，item 191 起整包删除，
取景框改由 yumoai 自己画），`/api/screen/state` 读不到，云端截图也「非黑比例=1.0000」——那是整个世界渲染在，
说明不了「取景框有没有画出来」。所以这一条直接量像素：

- 四角折线：`MARGIN=16 / CORNER=30 / THICK=3`（GUI 坐标），颜色 `0xE6FFFFFF`（白，alpha 224）；
  四角各有一段约 30x3 GUI px 的横杠 + 一段竖杠，落在窗口像素的 (margin..margin+corner)。
- 光标十字：`CROSS_RADIUS=10`，横杠长 21 GUI px，竖杠 21 GUI px，画在窗口正中；
- 顶部两行字（「拍照模式」/「第 N 天」）在 y = margin+10 / margin+24 一行带里。

**只输出数字，不打印图片内容**（会话里贴图会把上下文撑爆，这是踩过的坑）。
不依赖第三方包：解码器抄 `png_stats.py`（8bit 非隔行 PNG，Minecraft NativeImage 的格式），
云端 job 上不用为「看一眼」再装 numpy/PIL。

用法：
    python3 frame_probe.py <png> [--gui-w 427] [--gui-h 240] [--scale 2] [--json]

输出（默认文本）：
    size=854x480 gui=427x240 scale=2.0
    corners: TL=0.98 TR=0.97 BL=0.96 BR=0.98      # 四角横杠的白像素占比
    crosshair: h_run=20 v_run=19                  # 窗口正中十字的连续白像素长度
    topline: white=412 px                         # 顶部文字带里的近白像素数
判定阈值在调用方（gate），这里只报数。

退出码：0 文件解开了；2 打不开 / 未知行过滤；1 参数用错。
"""

from __future__ import annotations

import argparse
import json
import os
import struct
import sys
import zlib

# 与 png_stats.py 同一份解码器（8bit、非隔行；颜色类型 0/2/4/6）
def _decode_png(path: str) -> tuple[int, int, list[tuple[int, int, int]]]:
    with open(path, "rb") as handle:
        data = handle.read()
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError("不是 PNG：%s" % path)
    pos = 8
    width = height = 0
    bit_depth = color_type = 0
    interlace = 0
    idat = bytearray()
    while pos < len(data):
        (length,) = struct.unpack(">I", data[pos : pos + 4])
        ctype = data[pos + 4 : pos + 8]
        chunk = data[pos + 8 : pos + 8 + length]
        pos += 12 + length
        if ctype == b"IHDR":
            width, height, bit_depth, color_type, _, _, interlace = struct.unpack(">IIBBBBB", chunk[:13])
        elif ctype == b"IDAT":
            idat += chunk
        elif ctype == b"IEND":
            break
    if bit_depth != 8 or interlace != 0:
        raise ValueError("只支持 8bit 非隔行 PNG：%s" % path)
    channels = {0: 1, 2: 3, 4: 2, 6: 4}.get(color_type)
    if channels is None:
        raise ValueError("未知颜色类型 %d：%s" % (color_type, path))
    raw = zlib.decompress(bytes(idat))
    stride = width * channels
    out = []
    prev = bytearray(stride)
    for y in range(height):
        start = y * (stride + 1)
        ftype = raw[start]
        line = bytearray(raw[start + 1 : start + 1 + stride])
        if ftype == 1:
            for i in range(channels, stride):
                line[i] = (line[i] + line[i - channels]) & 0xFF
        elif ftype == 2:
            for i in range(stride):
                line[i] = (line[i] + prev[i]) & 0xFF
        elif ftype == 3:
            for i in range(stride):
                left = line[i - channels] if i >= channels else 0
                line[i] = (line[i] + ((left + prev[i]) >> 1)) & 0xFF
        elif ftype == 4:
            for i in range(stride):
                a = line[i - channels] if i >= channels else 0
                b = prev[i]
                c = prev[i - channels] if i >= channels else 0
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                pred = a if pa <= pb and pa <= pc else (b if pb <= pc else c)
                line[i] = (line[i] + pred) & 0xFF
        else:
            raise ValueError("未知行过滤类型 %d" % ftype)
        prev = line
        for x in range(0, stride, channels):
            out.append((line[x], line[x + 1], line[x + 2]))
    return width, height, out


def _pixel(pixels: list[tuple[int, int, int]], width: int, x: int, y: int) -> tuple[int, int, int]:
    return pixels[y * width + x]


def probe(path: str, gui_w: int, gui_h: int, scale: float) -> dict:
    width, height, pixels = _decode_png(path)

    def white_ratio(x0: int, y0: int, x1: int, y1: int) -> float:
        x0, x1 = max(0, min(x0, width)), max(0, min(x1, width))
        y0, y1 = max(0, min(y0, height)), max(0, min(y1, height))
        if x1 <= x0 or y1 <= y0:
            return 0.0
        hit = 0
        total = 0
        for y in range(y0, y1):
            for x in range(x0, x1):
                total += 1
                r, g, b = _pixel(pixels, width, x, y)
                if min(r, g, b) > 200:
                    hit += 1
        return round(hit / total, 4) if total else 0.0

    s = float(scale) if scale else max(1.0, width / float(gui_w or width))
    margin = int(round(16 * s))
    corner = int(round(30 * s))
    thick = int(round(3 * s))
    cross = int(round(10 * s))

    # 四角折线的横杠：x ∈ [margin, margin+corner)，y ∈ [margin, margin+thick)
    tl = white_ratio(margin, margin, margin + corner, margin + thick)
    tr = white_ratio(width - margin - corner, margin, width - margin, margin + thick)
    bl = white_ratio(margin, height - margin - thick, margin + corner, height - margin)
    br = white_ratio(width - margin - corner, height - margin - thick, width - margin, height - margin)

    # 十字：窗口正中的连续白像素长度（横杠 21 格、竖杠 21 格，GUI 单位）
    cx, cy = width // 2, height // 2
    h_run = 0
    for offset in range(cross * 4 + 2):
        for x in (cx - offset, cx + offset):
            if 0 <= x < width and min(_pixel(pixels, width, x, cy)) > 200:
                h_run += 1
    v_run = 0
    for offset in range(cross * 4 + 2):
        for y in (cy - offset, cy + offset):
            if 0 <= y < height and min(_pixel(pixels, width, cx, y)) > 200:
                v_run += 1

    # 顶部提示行（「拍照模式」+ liveLine）：文字带 y ∈ [margin, margin+34*scale)
    topline = 0
    y_top = margin
    y_bottom = min(height, margin + int(round(34 * s)))
    for y in range(y_top, y_bottom):
        for x in range(0, width, 1):
            if min(_pixel(pixels, width, x, y)) > 200:
                topline += 1

    return {
        "file": os.path.basename(path),
        "size": "%dx%d" % (width, height),
        "gui": "%dx%d" % (gui_w, gui_h),
        "scale": round(s, 2),
        "corners": {"TL": tl, "TR": tr, "BL": bl, "BR": br},
        "crosshair": {"h_run": h_run, "v_run": v_run, "at": "%d,%d" % (cx, cy)},
        "topline_white_px": topline,
    }


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(add_help=True, description="取景框像素探针")
    parser.add_argument("png")
    parser.add_argument("--gui-w", type=int, default=427)
    parser.add_argument("--gui-h", type=int, default=240)
    parser.add_argument("--scale", type=float, default=2.0)
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args(argv[1:])
    if not os.path.isfile(args.png):
        print("找不到 %s" % args.png, file=sys.stderr)
        return 2
    try:
        result = probe(args.png, args.gui_w, args.gui_h, args.scale)
    except Exception as exc:
        print("解不开 %s：%s" % (args.png, exc), file=sys.stderr)
        return 2
    if args.json:
        print(json.dumps(result, ensure_ascii=False))
    else:
        print("size=%s gui=%s scale=%.2f" % (result["size"], result["gui"], result["scale"]))
        c = result["corners"]
        print("corners: TL=%.2f TR=%.2f BL=%.2f BR=%.2f" % (c["TL"], c["TR"], c["BL"], c["BR"]))
        ch = result["crosshair"]
        print("crosshair: h_run=%d v_run=%d" % (ch["h_run"], ch["v_run"]))
        print("topline_white_px=%d" % result["topline_white_px"])
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
