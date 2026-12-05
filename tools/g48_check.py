#!/usr/bin/env python3
# G48 判定：升降切换的截图序列里，任何一帧远景都没有整屏缺失，也没有突然跳变。
#
# 远景层缺掉的时候画面会整屏退回真方块/天空色，所以用两个可机器判的指标：
#   1. 远景像素占比 = 非背景像素占比（背景 = 全序列出现次数最多的颜色，通常是天空/海平线外的底色）。
#      要求每帧 > 0，且不低于序列下限的合理比例。
#   2. 帧间跳变 = 相邻两帧的平均像素差，要求没有一帧突然远超中位数（渐变应该是平滑的）。
#
# 用法：python tools/g48_check.py <帧目录> [--min-share 0.02] [--jump-factor 3]
import glob
import os
import struct
import sys
import zlib

sys.stdout.reconfigure(encoding="utf-8", errors="replace")


def read_png(path):
    data = open(path, "rb").read()
    pos = 8
    width = height = bit_depth = color_type = None
    idat = b""
    while pos < len(data):
        (length,) = struct.unpack(">I", data[pos:pos + 4])
        ctype = data[pos + 4:pos + 8]
        chunk = data[pos + 8:pos + 8 + length]
        if ctype == b"IHDR":
            width, height, bit_depth, color_type = struct.unpack(">IIBB", chunk[:10])
        elif ctype == b"IDAT":
            idat += chunk
        elif ctype == b"IEND":
            break
        pos += 12 + length
    raw = zlib.decompress(idat)
    channels = {0: 1, 2: 3, 3: 1, 4: 2, 6: 4}[color_type]
    assert bit_depth == 8, f"{path}: 只处理 8 位，实际 {bit_depth}"
    stride = width * channels
    prev = bytearray(stride)
    out = []
    pos = 0
    for _y in range(height):
        filt = raw[pos]
        pos += 1
        line = bytearray(raw[pos:pos + stride])
        pos += stride
        if filt == 1:
            for i in range(channels, stride):
                line[i] = (line[i] + line[i - channels]) & 0xFF
        elif filt == 2:
            for i in range(stride):
                line[i] = (line[i] + prev[i]) & 0xFF
        elif filt == 3:
            for i in range(stride):
                left = line[i - channels] if i >= channels else 0
                line[i] = (line[i] + ((left + prev[i]) >> 1)) & 0xFF
        elif filt == 4:
            for i in range(stride):
                a = line[i - channels] if i >= channels else 0
                b = prev[i]
                c = prev[i - channels] if i >= channels else 0
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                pr = a if (pa <= pb and pa <= pc) else (b if pb <= pc else c)
                line[i] = (line[i] + pr) & 0xFF
        out.append(bytes(line))
        prev = line
    return width, height, channels, out


def frame_pixels(path):
    width, height, channels, lines = read_png(path)
    colors = {}
    for y, line in enumerate(lines):
        for x in range(width):
            i = x * channels
            px = bytes(line[i:i + 3]) if channels >= 3 else bytes(line[i:i + 1]) * 3
            colors[px] = colors.get(px, 0) + 1
    return width * height, colors


def main():
    argv = sys.argv[1:]
    min_share = 0.02
    jump_factor = 3.0
    d = ".tmp-g48"
    i = 0
    while i < len(argv):
        if argv[i] == "--min-share":
            min_share = float(argv[i + 1])
            i += 2
        elif argv[i] == "--jump-factor":
            jump_factor = float(argv[i + 1])
            i += 2
        else:
            d = argv[i]
            i += 1
    files = sorted(glob.glob(os.path.join(d, "*.png")), key=lambda p: int(os.path.splitext(os.path.basename(p))[0].lstrip("f") or 0))
    if not files:
        print(f"{d} 下没有 png")
        return 1
    counts = []
    for path in files:
        total, colors = frame_pixels(path)
        counts.append((path, total, colors))
    # 背景 = 全序列出现次数最多的颜色
    total_by_color = {}
    for _p, _t, colors in counts:
        for px, n in colors.items():
            total_by_color[px] = total_by_color.get(px, 0) + n
    background = max(total_by_color, key=total_by_color.get)
    grand_total = sum(t for _p, t, _c in counts)
    print(f"帧数 {len(counts)}，尺寸 {counts[0][1]} 像素，背景色 #{background.hex()}")
    shares = []
    diffs = []
    prev = None
    for path, total, colors in counts:
        bg = colors.get(background, 0)
        share = (total - bg) / total
        shares.append(share)
        diff = 0.0
        if prev is not None:
            keys = set(colors) | set(prev)
            diff = sum(abs(colors.get(k, 0) - prev.get(k, 0)) for k in keys) / (total * 3)
            diffs.append(diff)
        prev = colors
        print(f"  {os.path.basename(path):>10}  远景占比 {share * 100:5.2f}%  帧间差 {diff * 100:6.2f}%")
    median_share = sorted(shares)[len(shares) // 2]
    min_share_actual = min(shares)
    jump_ratio = 0.0
    if diffs:
        s = sorted(diffs)
        med = s[len(s) // 2]
        jump_ratio = max(diffs) / med if med else 0.0
    ok = min_share_actual > 0 and min_share_actual >= min_share and jump_ratio < jump_factor
    print(f"\n最低远景占比 {min_share_actual * 100:.2f}%（要求 >0 且 ≥{min_share * 100:.1f}%），中位数 {median_share * 100:.2f}%")
    print(f"最大帧间跳变比 {jump_ratio:.2f}× 中位数（要求 <{jump_factor}×）")
    print("G48 " + ("通过" if ok else "不通过"))
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
