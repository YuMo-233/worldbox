#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""g240_text_density.py 的自检：判据能不能把「整数倍放大」和「1.875 倍放大」分开。

做法：拿一段假字形（随机但固定的 5×9 点阵），分别按 2.000×（整数）和 1.875×（旧版的非整数）
用最近邻放大到同一高度，写成临时 PNG，再交给 g240_text_density.py 量。
期望：2.000× 报 even=1.00 / pair=1.000 并 PASS；1.875× 报 even<0.9 或 pair<0.9 并 FAIL。

用法：python tools/g240_text_density_selftest.py   （退出码 0 = 判据有区分力）
"""
import os
import subprocess
import sys
import tempfile

import numpy as np
from PIL import Image

try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass

HERE = os.path.dirname(os.path.abspath(__file__))
TOOL = os.path.join(HERE, "g240_text_density.py")


def synth(scale, path):
    rng = np.random.default_rng(20261207)
    glyphs = np.zeros((9, 60), dtype=bool)
    for i in range(10):                       # 10 个 6 列宽的字形
        g = rng.random((7, 6)) > 0.45
        glyphs[1:8, i * 6:i * 6 + 6] = g
    h, w = glyphs.shape
    out_h, out_w = int(round(h * scale)), int(round(w * scale))
    img = np.zeros((out_h, out_w), dtype=np.uint8)
    for y in range(out_h):
        for x in range(out_w):
            sy, sx = int(y / scale), int(x / scale)
            if sy < h and sx < w and glyphs[sy, sx]:
                img[y, x] = 255
    rgb = np.stack([img] * 3, axis=2)
    Image.fromarray(rgb).save(path)


def run(path, thr):
    cmd = [sys.executable, TOOL, "--shot", path, "--region", "text=0,0,9999,9999", "--thr", str(thr),
           "--no-edge"]
    p = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    line = [l for l in p.stdout.splitlines() if "even=" in l]
    return p.returncode, (line[0].strip() if line else p.stdout.strip())


def main():
    tmp = tempfile.mkdtemp(prefix="g240self_")
    ok = True
    cases = [("2.000x", 2.0, True), ("1.875x", 1.875, False), ("3.000x", 3.0, True), ("1.500x", 1.5, False)]
    for name, scale, expect_pass in cases:
        path = os.path.join(tmp, "syn_%s.png" % name.replace(".", "_"))
        synth(scale, path)
        rc, detail = run(path, 128)
        got_pass = rc == 0
        verdict = "OK" if got_pass == expect_pass else "BAD"
        if got_pass != expect_pass:
            ok = False
        print("[%s] %-7s 期望 %s 实得 %s" % (verdict, name, "PASS" if expect_pass else "FAIL",
                                             "PASS" if got_pass else "FAIL"))
        print("        " + detail)
    print("自检总判定：%s" % ("判据有区分力" if ok else "判据无效"))
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
