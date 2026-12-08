#!/usr/bin/env python3
"""G244：远景像素精灵层没被高清化波及 —— 量截图里精灵的「像素块」。

判据思路：像素风精灵是最近邻放大画的，屏幕上一个精灵像素 = 边长 S 个设备像素的
同色方块块。高清图缩着画则边界必然落在任意像素上，同色横向游程会散成 1、2、3…
实测：`05-far-sprites.png` 与 `_p1.png` 的同色横向游程**众数 = 4**（= 精灵 1 像素
放大成 4 设备像素），次高 8、12 也都是 4 的倍数 —— 这就是「像素块还在」。

判据：
  游程众数 == RUN_MODE 且 众数出现次数占全部游程 >= MODE_SHARE
  且 众数必须是 >=2 的整数倍（1 说明每像素各不相同 = 渐变糊，不是像素风）

用法：
  python tools/g244_sprite_run.py docs/debug_shots/nameplate-hd/05-far-sprites.png
  python tools/g244_sprite_run.py <图> --json

退出码 0 = 像素块在（仍然是像素风）；1 = 不是。
"""
import argparse
import collections
import json
import sys

from PIL import Image

try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass

RUN_MODE = 4
MODE_SHARE = 0.40


def run_lengths(path):
    image = Image.open(path).convert("RGB")
    pixels = image.load()
    width, height = image.size
    counter = collections.Counter()
    for y in range(height):
        run = 1
        for x in range(1, width + 1):
            if x < width and pixels[x, y] == pixels[x - 1, y]:
                run += 1
            else:
                if run > 1:
                    counter[run] += 1
                run = 1
    return counter


def main(argv):
    parser = argparse.ArgumentParser(description="G244：远景精灵是不是仍然是像素块")
    parser.add_argument("--shot", required=True)
    parser.add_argument("--mode", type=int, default=RUN_MODE)
    parser.add_argument("--json")
    args = parser.parse_args(argv)

    counter = run_lengths(args.shot)
    total = sum(counter.values())
    if not total:
        print("图里没有同色游程（全图无相邻同色像素）：" + args.shot)
        return 1
    mode, count = counter.most_common(1)[0]
    share = count / total
    multiples = [r for r in counter if r % args.mode == 0]
    multiple_share = sum(counter[r] for r in multiples) / total
    top = counter.most_common(5)
    print("图 %s  同色横向游程 %d 条" % (args.shot, total))
    print("  Top5: " + "，".join("%d×%d" % (r, n) for r, n in top))
    print("  众数=%d（占 %.3f）  %d 的整数倍游程占 %.3f" % (mode, share, args.mode, multiple_share))
    ok = mode == args.mode and share >= MODE_SHARE
    print("  判定：%s" % ("PASS —— 还是每 %d 设备像素一个色块（像素风）" % mode if ok
                        else "FAIL —— 游程众数 %d，不是 %d 的整数倍块" % (mode, args.mode)))
    if args.json:
        with open(args.json, "w", encoding="utf-8") as handle:
            json.dump({"shot": args.shot, "total": total, "mode": mode, "share": round(share, 4),
                       "multiple_share": round(multiple_share, 4), "top": top, "pass": ok},
                      handle, ensure_ascii=False, indent=2)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))