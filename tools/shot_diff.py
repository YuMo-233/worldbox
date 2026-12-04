"""M5-8 两张截图比对：输出尺寸、逐像素差异数、差异占比、差异包围盒。"""
import sys
from PIL import Image, ImageChops

a_path = sys.argv[1] if len(sys.argv) > 1 else "docs/debug_shots/m5-before.png"
b_path = sys.argv[2] if len(sys.argv) > 2 else "docs/debug_shots/m5-after.png"

a = Image.open(a_path).convert("RGB")
b = Image.open(b_path).convert("RGB")
print(f"before {a.size[0]}x{a.size[1]}  after {b.size[0]}x{b.size[1]}")
if a.size != b.size:
    print("尺寸不同，按左上角裁剪到公共区域再比")
    w = min(a.size[0], b.size[0])
    h = min(a.size[1], b.size[1])
    a = a.crop((0, 0, w, h))
    b = b.crop((0, 0, w, h))

diff = ImageChops.difference(a, b)
gray = diff.convert("L")
hist = gray.histogram()
total = a.size[0] * a.size[1]
changed = total - hist[0]
print(f"总像素 {total}  有差异 {changed}  占比 {changed * 100.0 / total:.2f}%")
bbox = gray.point(lambda v: 255 if v > 8 else 0).getbbox()
print(f"差异包围盒(阈值>8) {bbox}")
print(f"最大通道差 {max(i for i, c in enumerate(hist) if c)}")

# 分成 4x4 网格看差异分布，便于判断是不是整屏都在变（云/时间变化）
W, H = a.size
grid = []
for gy in range(4):
    row = []
    for gx in range(4):
        box = (gx * W // 4, gy * H // 4, (gx + 1) * W // 4, (gy + 1) * H // 4)
        ga = a.crop(box).convert("L")
        gb = b.crop(box).convert("L")
        gd = ImageChops.difference(ga, gb)
        gh = gd.histogram()
        n = sum(gh[1:])
        px = (box[2] - box[0]) * (box[3] - box[1])
        row.append(f"{n * 100.0 / px:5.1f}%")
    grid.append(" ".join(row))
print("4x4 网格差异占比：")
for r in grid:
    print("  " + r)
