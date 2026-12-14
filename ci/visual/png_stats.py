#!/usr/bin/env python3
"""通用层：PNG 画面统计（唯一颜色数 / 非黑像素比例 / 平均亮度）。

为什么不用 PIL/numpy：云端 job 上不想为「看一眼图黑没黑」再装第三方包，
标准库 zlib 就够。解码器只支持 8 bit 非隔行的 PNG —— Minecraft 的
NativeImage 写出来的就是这种（RGB 或 RGBA），够用且行为确定。

**只输出数字，不打印图片内容**：会话里贴图会把上下文撑爆，这是踩过的坑。

用法：
    python3 png_stats.py <a.png> [b.png ...] [--json]
    python3 png_stats.py <a.png> --band x,y,w,h --bg r,g,b --delta 40
        # 矩形带内「与底色差 > delta 的像素数 / 带内像素总数」，GUI 坐标按缩放后换算

输出（每个文件一行）：
    <file>  <w>x<h>  unique=<n>  nonblack=<ratio>  brightness=<0-255>  meanRGB=(r,g,b)
`--json` 时输出 JSON 数组，字段同名。

`--band` 时输出：
    <file>  band=x,y,w,h  bg=(r,g,b)  diff_gt=<n>  pixels=<n>  bg_ratio=<r>  diff_ratio=<r>
    底色占比看「矩形带里画的到底是不是这块底」（面板没画出来时带里是游戏画面，占比会掉到极低），
    差异占比看「上面到底有没有文字」。只输出数字，不打印图片内容。
"""

from __future__ import annotations

import json
import struct
import sys
import zlib

# 非黑判据：三通道最大值 > 8。留一个小的噪声容差，纯黑/近黑的压暗区域不算「画面」。
NONBLACK_THRESHOLD = 8

# 底色贴近判据：三通道 |差| 之和 ≤ 24 算「这块底画出来了」（9px 字的抗锯齿边缘不算）。
BG_TOLERANCE = 24


def _decode_png(path: str) -> tuple[int, int, list[tuple[int, int, int]]]:
    with open(path, "rb") as fh:
        data = fh.read()
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError(f"{path}: 不是 PNG")
    pos = 8
    width = height = bit_depth = color_type = interlace = None
    idat = bytearray()
    while pos + 8 <= len(data):
        (length,) = struct.unpack(">I", data[pos:pos + 4])
        ctype = data[pos + 4:pos + 8]
        body = data[pos + 8:pos + 8 + length]
        pos += 12 + length
        if ctype == b"IHDR":
            width, height, bit_depth, color_type, _comp, _filt, interlace = struct.unpack(">IIBBBBB", body)
        elif ctype == b"IDAT":
            idat += body
        elif ctype == b"IEND":
            break
    if width is None:
        raise ValueError(f"{path}: 缺 IHDR")
    if bit_depth != 8:
        raise ValueError(f"{path}: 只支持 8 bit（实得 {bit_depth}）")
    if interlace != 0:
        raise ValueError(f"{path}: 只支持非隔行（实得 interlace={interlace}）")
    if color_type == 2:
        channels = 3
    elif color_type == 6:
        channels = 4
    else:
        raise ValueError(f"{path}: 只支持 RGB/RGBA（实得 color_type={color_type}）")

    raw = zlib.decompress(bytes(idat))
    stride = width * channels
    out: list[tuple[int, int, int]] = []
    prev = bytearray(stride)
    off = 0
    for _ in range(height):
        ftype = raw[off]
        off += 1
        line = bytearray(raw[off:off + stride])
        off += stride
        if ftype == 0:
            pass
        elif ftype == 1:  # Sub
            for i in range(channels, stride):
                line[i] = (line[i] + line[i - channels]) & 0xFF
        elif ftype == 2:  # Up
            for i in range(stride):
                line[i] = (line[i] + prev[i]) & 0xFF
        elif ftype == 3:  # Average
            for i in range(stride):
                left = line[i - channels] if i >= channels else 0
                line[i] = (line[i] + ((left + prev[i]) >> 1)) & 0xFF
        elif ftype == 4:  # Paeth
            for i in range(stride):
                a = line[i - channels] if i >= channels else 0
                b = prev[i]
                c = prev[i - channels] if i >= channels else 0
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                if pa <= pb and pa <= pc:
                    pred = a
                elif pb <= pc:
                    pred = b
                else:
                    pred = c
                line[i] = (line[i] + pred) & 0xFF
        else:
            raise ValueError(f"{path}: 未知行过滤类型 {ftype}")
        prev = line
        for x in range(0, stride, channels):
            out.append((line[x], line[x + 1], line[x + 2]))
    return width, height, out


def band_diff(path: str, x: float, y: float, w: float, h: float,
              bg: tuple[int, int, int] = (14, 16, 19), delta: int = 40) -> dict:
    """矩形带内「与底色差 > delta 的像素数」——证明「底色画出来了、上面还有东西」。

    两个读数缺一不可：`bg_ratio` 低说明这条带里根本不是那块底（面板没画，露出的是游戏画面），
    `diff_gt` 小说明底上没画字。只看后者会被「整条带都是草地」骗过去。
    """
    width, height, pixels = _decode_png(path)
    x0 = max(0, int(round(x)))
    y0 = max(0, int(round(y)))
    x1 = min(width, int(round(x + w)))
    y1 = min(height, int(round(y + h)))
    if x1 <= x0 or y1 <= y0:
        raise ValueError(f"{path}: 矩形带为空 ({x},{y},{w},{h}) @ {width}x{height}")
    br, bgc, bb = bg
    total = diff = close = 0
    for row in range(y0, y1):
        base = row * width
        for col in range(x0, x1):
            r, g, b = pixels[base + col]
            total += 1
            d = abs(r - br) + abs(g - bgc) + abs(b - bb)
            if d > delta:
                diff += 1
            if d <= BG_TOLERANCE:
                close += 1
    return {
        "file": path,
        "band": [x0, y0, x1 - x0, y1 - y0],
        "bg": list(bg),
        "delta": delta,
        "pixels": total,
        "diff_gt": diff,
        "diff_ratio": round(diff / total, 4),
        "bg_ratio": round(close / total, 4),
    }


def frame_diff(a: str, b: str) -> dict:
    """两帧差多少：只给数字。mean_abs_diff 口径与 ci/visual/frame_diff.py 一致。

    纯标准库实现：云端 runner 的 Python 只装了标准库（没装 numpy），
    依赖 numpy 的 frame_diff.py 在那儿必然 ImportError，读数就永远「测不出」。
    """
    wa, ha, pa = _decode_png(a)
    wb, hb, pb = _decode_png(b)
    if (wa, ha) != (wb, hb):
        raise ValueError(f"尺寸不同：{a} {wa}x{ha} vs {b} {wb}x{hb}")
    total = wa * ha
    if total == 0:
        raise ValueError(f"{a}: 空图")
    sum_abs = 0
    gt12 = gt30 = 0
    sum_la = sum_lb = 0.0
    for (r1, g1, b1), (r2, g2, b2) in zip(pa, pb):
        d1 = abs(r1 - r2)
        d2 = abs(g1 - g2)
        d3 = abs(b1 - b2)
        sum_abs += d1 + d2 + d3
        m = max(d1, d2, d3)
        if m > 12:
            gt12 += 1
        if m > 30:
            gt30 += 1
        sum_la += 0.2126 * r1 + 0.7152 * g1 + 0.0722 * b1
        sum_lb += 0.2126 * r2 + 0.7152 * g2 + 0.0722 * b2
    return {
        "a": a,
        "b": b,
        "width": wa,
        "height": ha,
        "pixels": total,
        "mean_abs_diff": round(sum_abs / (total * 3), 6),
        "frac_gt_12": round(gt12 / total, 6),
        "frac_gt_30": round(gt30 / total, 6),
        "mean_a": round(sum_la / total, 3),
        "mean_b": round(sum_lb / total, 3),
    }

def stats(path: str) -> dict:
    width, height, pixels = _decode_png(path)
    total = width * height
    unique = len(set(pixels))
    nonblack = 0
    sum_r = sum_g = sum_b = 0
    sum_lum = 0.0
    for r, g, b in pixels:
        if max(r, g, b) > NONBLACK_THRESHOLD:
            nonblack += 1
        sum_r += r
        sum_g += g
        sum_b += b
        # Rec.709 亮度权重：比简单平均更接近人眼对暗部的感受
        sum_lum += 0.2126 * r + 0.7152 * g + 0.0722 * b
    return {
        "file": path,
        "width": width,
        "height": height,
        "pixels": total,
        "unique_colors": unique,
        "nonblack_pixels": nonblack,
        # 比例直接给 0-1，和 GATES 里历史读数（99.0% / 1.32%）口径一致，乘 100 看百分数
        "nonblack_ratio": round(nonblack / total, 6),
        "mean_brightness": round(sum_lum / total, 3),
        "mean_rgb": [round(sum_r / total, 2), round(sum_g / total, 2), round(sum_b / total, 2)],
        "black": nonblack == 0,
    }


def _quad(value: str) -> list[float]:
    parts = [p for p in value.split(",") if p != ""]
    if len(parts) != 4:
        raise ValueError(f"--band 要 x,y,w,h 四个数：{value}")
    return [float(p) for p in parts]


def _triple(value: str) -> tuple[int, int, int]:
    parts = [p for p in value.split(",") if p != ""]
    if len(parts) != 3:
        raise ValueError(f"--bg 要 r,g,b 三个数：{value}")
    return (int(parts[0]), int(parts[1]), int(parts[2]))


def main(argv: list[str]) -> int:
    as_json = False
    diff_mode = False
    band = None
    bg = (14, 16, 19)
    delta = 40
    files: list[str] = []
    args = argv[1:]
    i = 0
    while i < len(args):
        a = args[i]
        if a == "--json":
            as_json = True
        elif a == "--band":
            i += 1
            band = _quad(args[i])
        elif a.startswith("--band="):
            band = _quad(a.split("=", 1)[1])
        elif a == "--bg":
            i += 1
            bg = _triple(args[i])
        elif a.startswith("--bg="):
            bg = _triple(a.split("=", 1)[1])
        elif a == "--delta":
            i += 1
            delta = int(args[i])
        elif a.startswith("--delta="):
            delta = int(a.split("=", 1)[1])
        elif a == "--diff":
            diff_mode = True
        else:
            files.append(a)
        i += 1
    if not files:
        print(__doc__.strip())
        return 2
    if diff_mode:
        if len(files) != 2:
            print(f"--diff 正好要两张图，实得 {len(files)} 张", file=sys.stderr)
            return 2
        try:
            d = frame_diff(files[0], files[1])
        except Exception as exc:
            # 读不了 / 尺寸不同 → 把原因打出来，别让调用方只看到「测不出」
            print(f"差分失败：{exc}", file=sys.stderr)
            return 2
        if as_json:
            print(json.dumps(d, ensure_ascii=False, indent=2))
            return 0
        print(
            f"mean_abs_diff={d['mean_abs_diff']}  frac_gt_12={d['frac_gt_12']}  "
            f"frac_gt_30={d['frac_gt_30']}  mean_a={d['mean_a']}  mean_b={d['mean_b']}  "
            f"{d['width']}x{d['height']}"
        )
        return 0

    if band is not None:

        results = [band_diff(f, band[0], band[1], band[2], band[3], bg=bg, delta=delta) for f in files]
        if as_json:
            print(json.dumps(results, ensure_ascii=False, indent=2))
            return 0
        for s in results:
            print(
                f"{s['file']}  band={','.join(str(v) for v in s['band'])}  "
                f"bg=({s['bg'][0]},{s['bg'][1]},{s['bg'][2]})  "
                f"diff_gt={s['diff_gt']}  pixels={s['pixels']}  "
                f"bg_ratio={s['bg_ratio']:.4f}  diff_ratio={s['diff_ratio']:.4f}"
            )
        return 0
    results = [stats(f) for f in files]
    if as_json:
        print(json.dumps(results, ensure_ascii=False, indent=2))
        return 0
    for s in results:
        print(
            f"{s['file']}  {s['width']}x{s['height']}  "
            f"unique={s['unique_colors']}  "
            f"nonblack={s['nonblack_ratio']:.4f}  "
            f"brightness={s['mean_brightness']:.2f}  "
            f"meanRGB=({s['mean_rgb'][0]},{s['mean_rgb'][1]},{s['mean_rgb'][2]})"
            + ("  [全黑!]" if s["black"] else "")
        )
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))