"""G115 过渡中间态判读：比较每帧的「中心块」与「四角块」分别更像旧画面还是新画面。

几何口径（与 ViewFadeMath / view_fade.fsh 一致）：屏幕中心为原点、半高为 1、
x 按宽高比拉伸；遮罩是圆，半径 = progress * sqrt(aspect^2 + 1)。

要判「中间态」，采样块必须落在遮罩洞的内外两侧：
  - 中心块取屏幕正中最内 16% x 16%（ndc 半宽 0.08）→ 对角距离 ~0.16，
    p >= 0.08 就整块进洞（露新画面）。
  - 四角块取每个角最外 8% x 8%（ndc 0.92..1.0）→ 最近角距离 ~1.88，
    p <= 0.92 时整块仍在洞外（画旧画面并按 (1-p) 淡出）。

用法: python tools/g115_fade_check.py --old ref.png --new post.png <frames...>
"""

from __future__ import annotations

import struct
import sys
import zlib


def read_png(path: str) -> tuple:
    with open(path, "rb") as fh:
        data = fh.read()
    if len(data) < 8 or data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError(f"not a png: {path} ({len(data)} bytes)")
    pos = 8
    width = height = depth = ctype = 0
    idat = b""
    while pos < len(data):
        (length,) = struct.unpack(">I", data[pos : pos + 4])
        ctag = data[pos + 4 : pos + 8]
        chunk = data[pos + 8 : pos + 8 + length]
        if ctag == b"IHDR":
            width, height, depth, ctype = struct.unpack(">IIBB", chunk[:10])
        elif ctag == b"IDAT":
            idat += chunk
        elif ctag == b"IEND":
            break
        pos += 12 + length
    if depth != 8 or ctype not in (2, 6):
        raise ValueError(f"unsupported png depth={depth} ctype={ctype}")
    channels = 3 if ctype == 2 else 4
    raw = zlib.decompress(idat)
    stride = width * channels
    out = bytearray(width * height * 3)
    prev = bytearray(stride)
    p = 0
    for y in range(height):
        f = raw[p]
        p += 1
        line = bytearray(raw[p : p + stride])
        p += stride
        if f == 1:
            for i in range(channels, stride):
                line[i] = (line[i] + line[i - channels]) & 0xFF
        elif f == 2:
            for i in range(stride):
                line[i] = (line[i] + prev[i]) & 0xFF
        elif f == 3:
            for i in range(stride):
                left = line[i - channels] if i >= channels else 0
                line[i] = (line[i] + ((left + prev[i]) >> 1)) & 0xFF
        elif f == 4:
            for i in range(stride):
                a = line[i - channels] if i >= channels else 0
                b = prev[i]
                c = prev[i - channels] if i >= channels else 0
                pa, pb, pc = abs(b - c), abs(a - c), abs(a + b - 2 * c)
                pr = a if (pa <= pb and pa <= pc) else (b if pb <= pc else c)
                line[i] = (line[i] + pr) & 0xFF
        base = y * width * 3
        for x in range(width):
            s = x * channels
            d = base + x * 3
            out[d] = line[s]
            out[d + 1] = line[s + 1]
            out[d + 2] = line[s + 2]
        prev = line
    return width, height, out


def block(img: tuple, fx0: float, fy0: float, fx1: float, fy1: float) -> list:
    width, height, px = img
    x0, x1 = int(fx0 * width), max(int(fx1 * width), int(fx0 * width) + 1)
    y0, y1 = int(fy0 * height), max(int(fy1 * height), int(fy0 * height) + 1)
    acc = [0.0, 0.0, 0.0]
    n = 0
    for y in range(y0, y1):
        base = y * width * 3
        for x in range(x0, x1):
            d = base + x * 3
            acc[0] += px[d]
            acc[1] += px[d + 1]
            acc[2] += px[d + 2]
            n += 1
    return [v / max(n, 1) for v in acc]


def diff(a: list, b: list) -> float:
    return sum(abs(a[i] - b[i]) for i in range(3)) / 3.0


def regions(img: tuple) -> dict:
    return {
        "center": block(img, 0.42, 0.42, 0.58, 0.58),
        "tl": block(img, 0.0, 0.0, 0.08, 0.08),
        "tr": block(img, 0.92, 0.0, 1.0, 0.08),
        "bl": block(img, 0.0, 0.92, 0.08, 1.0),
        "br": block(img, 0.92, 0.92, 1.0, 1.0),
    }


def main() -> int:
    args = sys.argv[1:]
    old_path = new_path = None
    frames = []
    i = 0
    while i < len(args):
        if args[i] == "--old":
            old_path = args[i + 1]
            i += 2
        elif args[i] == "--new":
            new_path = args[i + 1]
            i += 2
        else:
            frames.append(args[i])
            i += 1
    if not (old_path and new_path and frames):
        print(__doc__)
        return 2

    old = read_png(old_path)
    new = read_png(new_path)
    ro, rn = regions(old), regions(new)
    corners_o = [ro[k] for k in ("tl", "tr", "bl", "br")]
    corners_n = [rn[k] for k in ("tl", "tr", "bl", "br")]

    scale_c = diff(ro["center"], rn["center"])
    scale_k = sum(diff(corners_o[j], corners_n[j]) for j in range(4)) / 4.0
    print(f"尺寸 {old[0]}x{old[1]}")
    print(f"参考对比度 中心={scale_c:.2f} 四角={scale_k:.2f}")
    print("file\tcenter@old\tcenter@new\tcorner@old\tcorner@new\tverdict")
    verdicts = []
    for path in frames:
        try:
            r = regions(read_png(path))
        except Exception as exc:  # noqa: BLE001
            print(f"{path}\tERROR {exc}")
            continue
        c_old = diff(r["center"], ro["center"])
        c_new = diff(r["center"], rn["center"])
        k_old = sum(diff(r[k], ro[k]) for k in ("tl", "tr", "bl", "br")) / 4.0
        k_new = sum(diff(r[k], rn[k]) for k in ("tl", "tr", "bl", "br")) / 4.0
        # 遮罩洞内 = 纯新；洞外 = 旧帧按 (1-p) 叠在新画面上 = 新旧都像一点。
        # 中间态的特征：中心几乎就是新画面，四角既不像纯旧也不像纯新。
        if scale_c > 4 and scale_k > 4:
            mid = (
                c_new < 0.15 * scale_c
                and k_new > 0.15 * scale_k
                and k_old > 0.15 * scale_k
            )
        else:
            mid = False
        if c_old < 1.5 and k_old < 1.5:
            verdict = "纯旧"
        elif c_new < 1.5 and k_new < 1.5:
            verdict = "纯新"
        elif mid:
            verdict = "中间态"
        else:
            verdict = "混杂"
        verdicts.append(verdict)
        cn = c_new / scale_c if scale_c else 0.0
        kn = k_new / scale_k if scale_k else 0.0
        ko = k_old / scale_k if scale_k else 0.0
        print(f"{path}\t{c_old:.2f}\t{c_new:.2f}\t{k_old:.2f}\t{k_new:.2f}\t{verdict}"
              f"\t中心新={cn:.2f} 四角旧={ko:.2f} 四角新={kn:.2f}")
    print(f"中间态帧数: {verdicts.count('中间态')}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
