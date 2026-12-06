#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""`tools/g240_banner.py` 的自检：合成图上「找横幅汉字基准框」能不能对、会不会假绿。

合成图按实机几何造（`SandboxHud.java:158-171`）：
guiScale=2 → 854×480 设备像素，横幅底色带 y=68..92（fill 从 y-2 到 y+LINE_HEIGHT），
文字基线 y=72，文本 = 6 个满格汉字（16 设备像素宽、相邻紧贴）+ 8 个 ASCII 字母（10 宽、间隔 3）。

三组用例：
1 正常横幅 + 牌框在下方 → 通过，汉字框恰好罩住开头那段汉字；
2 牌框压到汉字框上 → 必须判「基准里混进名牌像素」；
3 没有横幅 → 必须判找不到。

用法：python tools/g240_banner_selftest.py   退出码 0 = 三组都符合预期。
"""
import json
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
TOOL = os.path.join(HERE, "g240_banner.py")

W, H, GS = 854, 480, 2
BAND_Y0, BAND_Y1 = 34 * GS, 46 * GS      # fill(y-2 .. y+10)，y = 6+30 = 36
TEXT_Y = 36 * GS
CJK_CELL, CJK_COUNT = 16, 6
CHAR_W, CHAR_GAP = 12, 2
CJK_ASCII_GAP = 2
ASCII_COUNT = 16


def make_shot(path, with_banner=True):
    rng = np.random.default_rng(7)
    img = (90 + rng.integers(0, 70, size=(H, W, 3))).astype(np.uint8)
    if not with_banner:
        Image.fromarray(img).save(path)
        return None
    # 底色带：场景 × 0.25（0xC0000000 的合成结果）
    img[BAND_Y0:BAND_Y1, :, :] = (img[BAND_Y0:BAND_Y1, :, :].astype(np.int32) * 25 // 100).astype(np.uint8)
    text_w = CJK_CELL * CJK_COUNT + CJK_ASCII_GAP + ASCII_COUNT * CHAR_W + (ASCII_COUNT - 1) * CHAR_GAP
    x = (W - text_w) // 2
    cjk_x0 = x
    # 汉字：满格 1 设备像素笔画（相邻紧贴），模拟 unifont 满格字形
    for i in range(CJK_COUNT):
        gx = x + i * CJK_CELL
        img[TEXT_Y:TEXT_Y + 16, gx:gx + CJK_CELL, :] = 0
        img[TEXT_Y:TEXT_Y + 16, gx:gx + 1, :] = 255           # 左竖（1 像素笔画，贴格连到下一字）
        img[TEXT_Y:TEXT_Y + 16, gx + CJK_CELL - 1:gx + CJK_CELL, :] = 255  # 右竖
        img[TEXT_Y + 2:TEXT_Y + 3, gx:gx + CJK_CELL, :] = 255  # 横（1 像素笔画）
        img[TEXT_Y + 13:TEXT_Y + 14, gx:gx + CJK_CELL, :] = 255
    x += CJK_CELL * CJK_COUNT + CJK_ASCII_GAP
    # ASCII：2 设备像素粗笔画（GUI 缩放 2 时 1 字体像素 = 2 设备像素），间隔 2 像素
    for i in range(ASCII_COUNT):
        img[TEXT_Y:TEXT_Y + 14, x:x + CHAR_W, :] = 0
        img[TEXT_Y:TEXT_Y + 14, x:x + 2, :] = 255
        img[TEXT_Y:TEXT_Y + 14, x + CHAR_W - 2:x + CHAR_W, :] = 255
        x += CHAR_W + CHAR_GAP
    Image.fromarray(img).save(path)
    return cjk_x0


def run(shot, plates_path):
    cmd = [sys.executable, TOOL, "--shot", shot, "--gui-scale", str(GS)]
    if plates_path:
        cmd += ["--plates", plates_path]
    p = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    return p.returncode, p.stdout + p.stderr


def main():
    tmp = tempfile.mkdtemp(prefix="g240banner-")
    shot_ok = os.path.join(tmp, "ok.png")
    shot_none = os.path.join(tmp, "none.png")
    cjk_x0 = make_shot(shot_ok, True)
    make_shot(shot_none, False)
    plates_far = os.path.join(tmp, "plates_far.txt")
    plates_hit = os.path.join(tmp, "plates_hit.txt")
    with open(plates_far, "w", encoding="utf-8") as f:
        f.write("军牌 218,328,202,55 面积 10476\n城牌 171,111,185,50 面积 9250\n")
    with open(plates_hit, "w", encoding="utf-8") as f:
        f.write("军牌 %d,70,60,24 面积 1440\n" % (cjk_x0 + 4))
    results = []

    code, text = run(shot_ok, plates_far)
    js = os.path.join(tmp, "ok.json")
    subprocess.run([sys.executable, TOOL, "--shot", shot_ok, "--gui-scale", str(GS),
                    "--plates", plates_far, "--json", js], capture_output=True)
    data = json.load(open(js, encoding="utf-8"))
    box = data.get("cjk_box") or [0, 0, 0, 0]
    ok1 = (code == 0 and abs(box[0] - (cjk_x0 - 1)) <= 1
           and abs(box[2] - (CJK_CELL * CJK_COUNT + 2)) <= 2)
    results.append(("1 正常横幅 → 找准汉字段", ok1,
                    "exit=%d cjk_box=%s 期望 x≈%d w≈%d" %
                    (code, box, cjk_x0 - 1, CJK_CELL * CJK_COUNT + 2)))

    code2, text2 = run(shot_ok, plates_hit)
    ok2 = code2 != 0 and "相交" in text2
    results.append(("2 牌框压住汉字框 → 判失败", ok2, "exit=%d" % code2))

    code3, text3 = run(shot_none, plates_far)
    ok3 = code3 != 0 and "没找到" in text3
    results.append(("3 没有横幅 → 判失败", ok3, "exit=%d" % code3))

    print("==== g240_banner 自检 ====")
    for name, ok, detail in results:
        print("[%s] %s（%s）" % ("PASS" if ok else "FAIL", name, detail))
    all_ok = all(ok for _, ok, _ in results)
    print("总判定：%s" % ("判据有区分力" if all_ok else "自检不通过"))
    if not all_ok:
        print("---- 最后一次正常用例输出 ----")
        print(text)
    return 0 if all_ok else 1


if __name__ == "__main__":
    sys.exit(main())
