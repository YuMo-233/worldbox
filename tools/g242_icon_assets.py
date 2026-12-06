#!/usr/bin/env python3
"""G242 图标高清：直接量源资产，不量截图。

为什么不量截图：名牌图标画在**半透明牌底**上，牌底与背后的地形/牌面分层混合，
一个 72×72 直降样图标的像素颜色会被牌底串色，颜色数与最长同色游程都失去判别力
（实测新旧图标在截图里读数区间重叠）。截图只能证明「画上去了」，证明不了「是高清图缩着画」。

判据（对每个图标源 PNG，四条全中才算高清）：
  边长      >= 64        16×16 像素图放大必然块状
  mcmeta    blur: true   线性过滤，缩小才不块状
  颜色数    >= 10        高清插画；旧 16×16 像素图只有 1~4 色
  alpha 档  >= 4         72×72 矢量转栅格必然带抗锯齿过渡；旧图像素级抠边只有 2 档（0 / 255）
  半透明占比 >= 0.003    同上，抗锯齿边的面积占比；旧图恒为 0.0000

实测分离度（2026-12-07）：新 16 张颜色 14~62 / alpha 档 7~20 / 半透明 0.0062~0.0573；
旧 16 张颜色 1~4 / alpha 档恒 2 / 半透明恒 0.0000 —— 四条阈值都落在空隙里。

用法：
  python tools/g242_icon_assets.py --dir src/main/resources/assets/worldbox/textures/gui/icons
  python tools/g242_icon_assets.py --from-git 4fc3c4f^ --expect-fail  # 自证判据有区分力（直接从 git 取旧图标）
  python tools/g242_icon_assets.py --dir <旧图目录> --expect-fail

退出码 0 = 全部达标（或 --expect-fail 时全部不达标），1 = 否则。
"""
import argparse
import glob
import json
import os
import subprocess
import sys
import tempfile

from PIL import Image

try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass

MIN_SIDE = 64
MIN_COLORS = 10
MIN_ALPHA_LEVELS = 4
MIN_TRANSLUCENT = 0.003
# 半透明像素：alpha 落在 (16, 239) 之间才算抗锯齿过渡，全透明/不透明都不算
AA_LO, AA_HI = 16, 239


def read_mcmeta(png_path):
    path = png_path + ".mcmeta"
    if not os.path.exists(path):
        return None
    with open(path, "r", encoding="utf-8") as handle:
        try:
            return json.load(handle)
        except ValueError:
            return {}


def blur_enabled(meta):
    if not meta:
        return False
    texture = meta.get("texture") or {}
    return bool(texture.get("blur"))


def analyse(png_path):
    image = Image.open(png_path).convert("RGBA")
    width, height = image.size
    pixels = image.load()
    colors = set()
    alphas = set()
    translucent = 0
    for y in range(height):
        for x in range(width):
            r, g, b, a = pixels[x, y]
            if a > 16:
                colors.add((r, g, b, a))
            alphas.add(a)
            if AA_LO < a < AA_HI:
                translucent += 1
    total = width * height
    return {
        "name": os.path.splitext(os.path.basename(png_path))[0],
        "size": [width, height],
        "colors": len(colors),
        "alpha_levels": len(alphas),
        "translucent_share": round(translucent / total, 4) if total else 0.0,
        "blur": blur_enabled(read_mcmeta(png_path)),
    }


def main(argv):
    parser = argparse.ArgumentParser(description="G242：图标源资产是不是高清图")
    parser.add_argument("--dir", help="图标目录（与 --from-git 二选一）")
    parser.add_argument("--from-git", help="从这个 git 版本导出 icons 目录再量（如 4fc3c4f^ 取旧 16×16）")
    parser.add_argument("--expect-fail", action="store_true",
                        help="反过来期望每条都不达标（用旧 16×16 图标自证判据有区分力）")
    parser.add_argument("--json")
    args = parser.parse_args(argv)

    target = args.dir
    if args.from_git:
        target = tempfile.mkdtemp(prefix="g242-old-")
        prefix = "src/main/resources/assets/worldbox/textures/gui/icons"
        listing = subprocess.run(["git", "ls-tree", "--name-only", args.from_git + ":" + prefix],
                                 capture_output=True, text=True, check=True).stdout.split()
        for name in listing:
            if not name.endswith(".png"):
                continue
            blob = subprocess.run(["git", "show", args.from_git + ":" + prefix + "/" + name],
                                  capture_output=True, check=True).stdout
            with open(os.path.join(target, name), "wb") as handle:
                handle.write(blob)
        print("（从 %s 导出 %d 张旧图标到 %s）" % (args.from_git, len(listing), target))
    if not target:
        raise SystemExit("要给 --dir 或 --from-git")
    paths = sorted(glob.glob(os.path.join(target, "*.png")))
    if not paths:
        print("目录里没有 PNG：" + target)
        return 1
    readings = []
    bad = []
    for path in paths:
        reading = analyse(path)
        readings.append(reading)
        problems = []
        if min(reading["size"]) < MIN_SIDE:
            problems.append("边长 %d < %d" % (min(reading["size"]), MIN_SIDE))
        if not reading["blur"]:
            problems.append("mcmeta 没开 blur")
        if reading["colors"] < MIN_COLORS:
            problems.append("颜色数 %d < %d" % (reading["colors"], MIN_COLORS))
        if reading["alpha_levels"] < MIN_ALPHA_LEVELS:
            problems.append("alpha 档 %d < %d" % (reading["alpha_levels"], MIN_ALPHA_LEVELS))
        if reading["translucent_share"] < MIN_TRANSLUCENT:
            problems.append("半透明占比 %.4f < %.3f"
                            % (reading["translucent_share"], MIN_TRANSLUCENT))
        reading["problems"] = problems
        reading["pass"] = not problems
        if problems:
            bad.append(reading["name"])
        print("%-12s %dx%d blur=%-5s 颜色=%-3d alpha档=%-3d 半透明=%.4f  %s%s"
              % (reading["name"], reading["size"][0], reading["size"][1],
                 str(reading["blur"]), reading["colors"], reading["alpha_levels"],
                 reading["translucent_share"],
                 "PASS" if reading["pass"] else "FAIL",
                 "" if not problems else "  <- " + "；".join(problems)))

    if args.json:
        with open(args.json, "w", encoding="utf-8") as handle:
            json.dump({"dir": target, "readings": readings}, handle, ensure_ascii=False, indent=2)

    total = len(readings)
    if args.expect_fail:
        if bad:
            print("总判定：%d/%d 条不达标 —— 判据能把旧图标判下去（有区分力）" % (len(bad), total))
            return 0
        print("总判定：旧图标居然全部达标 —— 判据没有区分力")
        return 1
    if bad:
        print("总判定：不通过 —— %d/%d 条不达标：%s" % (len(bad), total, "、".join(bad)))
        return 1
    print("总判定：通过（%d 张图标全部 >=%d 边长、blur 开、颜色 >=%d、alpha 档 >=%d、半透明 >=%.3f）"
          % (total, MIN_SIDE, MIN_COLORS, MIN_ALPHA_LEVELS, MIN_TRANSLUCENT))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))