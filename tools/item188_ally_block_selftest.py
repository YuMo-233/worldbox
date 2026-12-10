#!/usr/bin/env python3
"""v4 判据自检：造合成帧 + 诊断行，验判据全绿；再验旧产物必红；再验 1 行档（1 行不量凸出）。

纯源码、零云端，能重现即保留；跑法：python tools/item188_ally_block_selftest.py
（要 pillow）。输出三行 verdict：m=4 绿、m=2 绿、旧产物红。
"""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import item188_ally_block as gate
from PIL import Image

OUT = Path("build/item188-synthetic")
SHOTS = OUT / "shots"
SHOTS.mkdir(parents=True, exist_ok=True)

W, H = 960, 540
PX = (700, 300, 200, 25)          # 牌面：设备像素（GUI×1）
SOLO = (700, 300, 177, 25)        # 0 盟友（块顶替头像，牌面窄 22 设备像素 = 18 牌面像素）
U = PX[3] / gate.PLATE_H          # 1.25
CELL = 18
CELLD = 23
BLOCK = (2, 2, CELL, 36, 36, 4)   # rows, cols, cell, w, h, start
START = gate.block_start("城", True)   # 4
BX = PX[0] + int(round(START * U))
BY = PX[1] + int(round((gate.PLATE_H - 36) / 2.0 * U))
SLOTS = [(BX, BY + CELLD, CELLD), (BX + CELLD, BY + CELLD, CELLD),
         (BX, BY, CELLD), (BX + CELLD, BY, CELLD)]
ANCHOR = SLOTS[0]
CROWN = (ANCHOR[0] + ANCHOR[2] - 8, ANCHOR[1], 8)


def diag(frame, plate, allies="#0=3"):
    rects = "；牌面 #0 城 %d/%d %dx%d 首" % plate
    return ("worldbox 名牌诊断: 模式 透视，相机 700/300/1000 俯仰10° 偏航90° 正交权重0.50 GUI×1 可读门槛40×10设备像素，"
            "牌子 1 块 → 候选 1 块 → 本帧画 1 块（距离剔除 0 块）重叠避让：移动 0 块，丢弃 0 块%s；"
            "淡化 近5格 远10格 最低0.25，本帧最虚 1.00，本帧最近 30格 本帧最远 200格，首都牌面 #0 %d,%d %dx%d，盟友格 %s，"
            "盟友块 #0=%d,%d,%d,%d,%d,%d，盟友格位 #0=%s，锚点头像 #0=%d,%d,%d，王冠角标 #0=%d,%d,%d"
            % (rects, plate[0], plate[1], plate[2], plate[3], allies,
               BLOCK[0], BLOCK[1], BLOCK[2], BLOCK[3], BLOCK[4], START,
               "|".join("%d,%d,%d" % s for s in SLOTS),
               ANCHOR[0], ANCHOR[1], ANCHOR[2], CROWN[0], CROWN[1], CROWN[2]))


def render(with_block, plate, name):
    img = Image.new("RGB", (W, H), (90, 130, 70))
    x, y, w, h = plate
    for i in range(x, x + w):
        for j in range(y, y + h):
            t = (i - x) / float(w)
            img.putpixel((i, j), (int(40 + 30 * t), int(30 + 20 * t), int(60 + 40 * t)))
    if with_block:
        for sx, sy, sz in SLOTS:
            for i in range(sx, sx + sz):
                for j in range(sy, sy + sz):
                    img.putpixel((i, j), (210, 180, 140))
    img.save(SHOTS / (name + ".png"))


render(False, SOLO, "01-solo-on")
render(True, PX, "03-ally-on")
render(True, PX, "03-ally-dup")

tsv = OUT / "diag.tsv"
tsv.write_text("01-solo\t%s\n03-ally\t%s\n" % (diag("01-solo", SOLO, "#0=0"),
                                                diag("03-ally", PX)), encoding="utf-8")

sys.argv = ["item188_ally_block.py", "--tsv", str(tsv), "--shots", str(SHOTS),
            "--pair", "01-solo:03-ally", "--expect", "3", "--json", "--require"]
rc = gate.main()
print("SELFTEST_V4 rc=%d verdict=%s" % (rc, "GREEN" if rc == 0 else "RED"))
assert rc == 0, "3 盟友（m=4，2×2）那块牌必须全绿"

# --- 场景 B：1 盟友（m=2，1×2）→ 1 行不量凸出，仍须全绿 --------------------------------
SOLO2 = (700, 300, 177, 25)
PX2 = (700, 300, 200, 25)
CELLD2 = 23
BX2 = PX2[0] + int(round(gate.block_start("城", True) * U))
BY2 = PX2[1] + int(round((gate.PLATE_H - 18) / 2.0 * U))
SLOTS2 = [(BX2, BY2, CELLD2), (BX2 + CELLD2, BY2, CELLD2)]


def diag2(plate, allies):
    rects = "；牌面 #0 城 %d/%d %dx%d 首" % plate
    return ("worldbox 名牌诊断: 模式 透视，相机 700/300/1000 俯仰10° 偏航90° 正交权重0.50 GUI×1 可读门槛40×10设备像素，"
            "牌子 1 块 → 候选 1 块 → 本帧画 1 块（距离剔除 0 块）重叠避让：移动 0 块，丢弃 0 块%s；"
            "淡化 近5格 远10格 最低0.25，本帧最虚 1.00，本帧最近 30格 本帧最远 200格，首都牌面 #0 %d,%d %dx%d，盟友格 %s，"
            "盟友块 #0=1,2,18,36,18,%d，盟友格位 #0=%s，锚点头像 #0=%d,%d,%d，王冠角标 #0=%d,%d,%d"
            % (rects, plate[0], plate[1], plate[2], plate[3], allies, gate.block_start("城", True),
               "|".join("%d,%d,%d" % s for s in SLOTS2),
               SLOTS2[0][0], SLOTS2[0][1], SLOTS2[0][2],
               SLOTS2[0][0] + SLOTS2[0][2] - 8, SLOTS2[0][1], 8))


def render2(with_block, plate, name):
    img = Image.new("RGB", (W, H), (90, 130, 70))
    x, y, w, h = plate
    for i in range(x, x + w):
        for j in range(y, y + h):
            t = (i - x) / float(w)
            img.putpixel((i, j), (int(40 + 30 * t), int(30 + 20 * t), int(60 + 40 * t)))
    if with_block:
        for sx, sy, sz in SLOTS2:
            for i in range(sx, sx + sz):
                for j in range(sy, sy + sz):
                    img.putpixel((i, j), (210, 180, 140))
    img.save(SHOTS / (name + ".png"))


render2(False, SOLO2, "11-solo-on")
render2(True, PX2, "12-ally-on")
render2(True, PX2, "12-ally-dup")
tsv2 = OUT / "diag2.tsv"
tsv2.write_text("11-solo\t%s\n12-ally\t%s\n" % (diag2(SOLO2, "#0=0"), diag2(PX2, "#0=1")), encoding="utf-8")
sys.argv = ["item188_ally_block.py", "--tsv", str(tsv2), "--shots", str(SHOTS),
            "--pair", "11-solo:12-ally", "--expect", "1", "--json", "--require"]
rc2 = gate.main()
print("SELFTEST_V4_M2 rc=%d verdict=%s" % (rc2, "GREEN" if rc2 == 0 else "RED"))
assert rc2 == 0, "1 盟友（m=2，1×2，1 行不量凸出）那块牌必须全绿"

# --- 场景 C：旧产物（v3 口径 27 / 起点 24 / 只有盟友格）必须判红 ------------------------
old = ("worldbox 名牌诊断: 模式 透视，相机 700/300/1000 俯仰10° 偏航90° 正交权重0.50 GUI×1 可读门槛40×10设备像素，"
       "牌子 1 块 → 候选 1 块 → 本帧画 1 块（距离剔除 0 块）重叠避让：移动 0 块，丢弃 0 块；牌面 #0 城 700/300 200x25 首；"
       "淡化 近5格 远10格 最低0.25，本帧最虚 1.00，本帧最近 30格 本帧最远 200格，首都牌面 #0 700,300 200x25，盟友格 #0=1，"
       "盟友块 #0=1,1,27,27,27,24，盟友格位 #0=704,300,34，锚点头像 #0=704,300,23")
tsv3 = OUT / "diag-old.tsv"
tsv3.write_text("01-solo\t%s\n03-ally\t%s\n" % (old.replace("盟友格 #0=1", "盟友格 #0=0"), old),
                encoding="utf-8")
sys.argv = ["item188_ally_block.py", "--tsv", str(tsv3), "--shots", str(SHOTS),
            "--pair", "01-solo:03-ally", "--expect", "1", "--json", "--require"]
rc3 = gate.main()
print("SELFTEST_V4_OLD rc=%d verdict=%s" % (rc3, "GREEN" if rc3 == 0 else "RED"))
assert rc3 != 0, "旧产物（v3 口径）必须判红"

print("SELFTEST_V4_ALL OK")

