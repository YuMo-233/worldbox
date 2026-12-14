#!/usr/bin/env python3
"""Item 255 判据：沙盘命令回执（玩家看得见的成功 / 失败提示）。

输入是场景 item255-receipt.sh 落在 VB_SHOT_DIR 里的连拍帧：

    01-baseline-{1,2,3}.png   没有回执的基线（同机位、世界全冻结）
    02-success-{1,2,3}.png    worldbox god on 之后（三行 sendSuccess，白字）
    03-expired.png            再等 9 秒（应当淡没了）
    04-fail-{1,2,3}.png       worldbox territory height bogus 之后（一行 sendFailure，红字）
    05-expired-fail.png       再等 9 秒（应当淡没了）

只认画面左下角那条带子（回执 3 行 x 10px + 6px 边距，落在窗口底部 10% 内），并且
一律跟**同一批基线帧**比：绝对阈值只当「有东西 / 没东西」的下限，判断「消失了」用
三张基线两两差分的最大值当噪声地板，而不是拍脑袋的常数。

为什么是连拍三张：回执寿命 6 秒（CommandReceiptLines.LIFETIME_MILLIS），截图是下一次
客户端 tick 才回包的异步动作，云端 llvmpipe 下还可能读到半帧。判据取三张里变化量最大
的那张——不放松判据，只是保证「拍到的是那个瞬间」。

阈值全写在本文件顶部，门禁脚本一个字不改、不放宽。
"""

from __future__ import annotations

import argparse
import glob
import json
import os
import sys

import numpy as np
from PIL import Image

# ---------------------------------------------------------------- 取样窗口
# 回执画在左下角：左 6px 边距、底 6px 边距、每行 10px 高、最多 3 行。
# 换算成比例留足余量：横向 0~55%，纵向 88%~100%（1280x720 与 854x480 都盖得住）。
BAND_X = 0.55
BAND_Y0 = 0.88

# 单像素三通道最大差 > 12 才算「画面上多了东西」：0xC0000000 的底衬一压就远超过这个数，
# 而世界已冻结（时间 / 天气 / 模拟全停、机位不动），同状态两帧的差本来接近 0。
DIFF_PIXEL = 12
# 一行里至少 3 个像素变了才算一行文字（滤掉孤立噪点）。
ROW_MIN_PIXELS = 3

# ---------------------------------------------------------------- 阈值
# 帧完整性：非黑像素（任一通道 > 8）占比。云端偶发读到半帧黑带，这种帧不能拿去判定。
NONBLACK_MIN = 0.90
NONBLACK_LEVEL = 8

# 「看得见」的下限：占回执带像素的比例。三行回执比一行高，所以两个下限不同。
# 只是下限，真正做主的是 NOISE_SLACK 那条相对判据。
MIN_VISIBLE_THREE = 0.0020
MIN_VISIBLE_ONE = 0.0008
# 信号必须比同状态噪声大这么多倍，否则不算「画出来了」。
NOISE_SLACK = 3.0
# 噪声地板：基线三帧真的一模一样时噪声是 0，不能让 3*0 把判据变成白送。
NOISE_FLOOR = 0.00005

# 「到点消失」：过期帧的变化量不得超过它在时的 EXPIRE_MAX；同时不得高于噪声地板。
EXPIRE_MAX = 0.25

# 多行堆叠：三行回执占的行数必须是一行的 ROWS_RATIO 倍以上。
ROWS_RATIO = 1.8

# 红字：r - max(g, b) >= 40 且 r >= 100 记「偏红」。失败色是 0xFFFF9090
# （r-g = 111），成功色是 0xFFFFFFFF（r-g = 0），两者一测就分开。
RED_DOMINANT = 40
RED_FLOOR = 100
# 「红墨」= 回执带里既偏红、又相对基线变了的像素占比。世界背景的红棕色地形一概不算，
# 只数真被画上去的红字：成功帧白字记 0.000000，失败帧 0xFFFF9090 记 0.045525（云端实测）。
# 整个回执带的红色占比不能用来判别：底色是黄绿色地形，底衬一压反而变少。
RED_INK_MIN = 0.0040
RED_INK_RATIO = 10.0
# 成功帧红墨的上限：白字不该被算成红字。
RED_INK_OK_MAX = 0.0010
# 比红墨时给「成功帧」留的安全垫：两边都贴 0 时不让相对判据失去意义。
RED_INK_SAFETY = 0.0001

GROUPS = ("01-baseline-*.png", "02-success-*.png", "04-fail-*.png")
SINGLES = ("03-expired.png", "05-expired-fail.png")


def load(path):
    return np.asarray(Image.open(path).convert("RGB"), dtype=np.int16)


def nonblack(arr):
    return float((arr.max(axis=2) > NONBLACK_LEVEL).mean())


def band(arr):
    h, w = arr.shape[:2]
    y0 = int(round(h * BAND_Y0))
    x1 = int(round(w * BAND_X))
    return arr[y0:, :x1]


def diff_mask(frame_band, base_band):
    return np.abs(frame_band - base_band).max(axis=2) > DIFF_PIXEL


def red_mask(arr_band):
    r = arr_band[:, :, 0]
    gb = np.maximum(arr_band[:, :, 1], arr_band[:, :, 2])
    return (r - gb >= RED_DOMINANT) & (r >= RED_FLOOR)


def metrics(frame, base):
    fb = band(frame)
    bb = band(base)
    mask = diff_mask(fb, bb)
    return {
        "diff_ratio": float(mask.mean()),
        "text_rows": int((mask.sum(axis=1) >= ROW_MIN_PIXELS).sum()),
        "red_ink": float((red_mask(fb) & mask).mean()),
        "nonblack": nonblack(frame),
    }


def collect(shots, pattern):
    paths = sorted(glob.glob(os.path.join(shots, pattern)))
    return paths


def main(argv):
    ap = argparse.ArgumentParser()
    ap.add_argument("--shots", required=True, help="场景脚本的 $OUT（VB_SHOT_DIR）")
    ap.add_argument("--json", default="", help="读数落盘路径")
    args = ap.parse_args(argv)

    problems = []
    frames = {}
    for pattern in GROUPS:
        paths = collect(args.shots, pattern)
        if not paths:
            problems.append("缺 %s（%s 一张都没拍到）" % (pattern, args.shots))
        frames[pattern.split("-")[1]] = paths
    for name in SINGLES:
        path = os.path.join(args.shots, name)
        if not os.path.isfile(path):
            problems.append("缺 %s" % path)
        frames[name] = [path] if os.path.isfile(path) else []

    if problems:
        for item in problems:
            print("【红】" + item)
        return 1

    readings = {}
    arrays = {}
    for key, paths in frames.items():
        for path in paths:
            arrays[path] = load(path)

    # 基线：三张里挑最完整的一张当参照（黑带帧会把 diff 抬起来，不能当参照）。
    baseline_paths = frames["baseline"]
    base_path = max(baseline_paths, key=lambda p: nonblack(arrays[p]))
    if nonblack(arrays[base_path]) < NONBLACK_MIN:
        print("【红】基线帧都不完整，最干净的一张非黑比例只有 %.4f（< %.2f）：%s"
              % (nonblack(arrays[base_path]), NONBLACK_MIN, base_path))
        return 1
    base = arrays[base_path]

    # 噪声地板：基线三张两两之间的最大差分（世界已冻结，这里应该很小）。
    noise = 0.0
    for path in baseline_paths:
        noise = max(noise, metrics(arrays[path], base)["diff_ratio"])
    floor = max(noise, NOISE_FLOOR)

    base_ink = metrics(base, base)["red_ink"]
    print("== 取样窗口：横向 0~%.0f%%，纵向 %.0f%%~100%%（回执带） ==" % (BAND_X * 100, BAND_Y0 * 100))
    print("   基线参照 %s（非黑 %.4f）" % (os.path.basename(base_path), nonblack(base)))
    print("   同状态噪声：最大差分 %.6f（噪声地板 %.6f）" % (noise, floor))
    print("   基线红墨 %.6f" % base_ink)
    print()

    def pick(label):
        """连拍里挑变化量最大的一张当代表帧。"""
        best = None
        for path in frames[label]:
            m = metrics(arrays[path], base)
            m["path"] = path
            print("   %-26s 非黑 %.4f  变化 %.6f  文本行 %3d  红墨 %.6f"
                  % (os.path.basename(path), m["nonblack"], m["diff_ratio"],
                     m["text_rows"], m["red_ink"]))
            if m["nonblack"] < NONBLACK_MIN:
                print("      ↑ 黑带帧，不参与判定")
                continue
            if best is None or m["diff_ratio"] > best["diff_ratio"]:
                best = m
        return best

    print("== 02 成功回执（三行白字） ==")
    success = pick("success")
    print()
    print("== 04 失败回执（一行红字） ==")
    fail = pick("fail")
    print()

    expired = {}
    for label, name in (("expired", "03-expired.png"), ("expired_fail", "05-expired-fail.png")):
        path = frames[name][0]
        m = metrics(arrays[path], base)
        m["path"] = path
        expired[label] = m
        print("   %-26s 非黑 %.4f  变化 %.6f  文本行 %3d  红墨 %.6f"
              % (name, m["nonblack"], m["diff_ratio"], m["text_rows"], m["red_ink"]))
    print()

    for label, m in (("02-success", success), ("04-fail", fail)):
        if m is None:
            print("【红】%s 没有一张完整帧（全是黑带），判定缺读数" % label)
            return 1

    checks = []

    def check(name, ok, detail):
        checks.append({"name": name, "ok": bool(ok), "detail": detail})
        print("%s %s" % ("[通过]" if ok else "[红]  ", name))
        print("        " + detail)

    # 判据 1：成功回执真的画出来了（三行）。
    bar = max(MIN_VISIBLE_THREE, NOISE_SLACK * floor)
    check("成功回执看得见（三行）",
          success["diff_ratio"] >= bar,
          "回执带变化 %.6f >= %.6f（绝对下限 %.6f，噪声地板 x%.0f）"
          % (success["diff_ratio"], bar, MIN_VISIBLE_THREE, NOISE_SLACK))

    # 判据 2：成功回执不是红字（白字 0xFFFFFFFF）。
    check("成功回执不是红字",
          success["red_ink"] <= RED_INK_OK_MAX,
          "红墨 %.6f <= %.6f（白字记 0）" % (success["red_ink"], RED_INK_OK_MAX))

    # 判据 3：失败回执也画出来了（一行）。
    bar_fail = max(MIN_VISIBLE_ONE, NOISE_SLACK * floor)
    check("失败回执看得见（一行）",
          fail["diff_ratio"] >= bar_fail,
          "回执带变化 %.6f >= %.6f（绝对下限 %.6f）"
          % (fail["diff_ratio"], bar_fail, MIN_VISIBLE_ONE))

    # 判据 4：失败那条明显更红——成功 / 失败肉眼可分。
    red_bar = max(RED_INK_MIN, RED_INK_RATIO * max(success["red_ink"], RED_INK_SAFETY))
    check("失败回执是红字（成功 / 失败可分）",
          fail["red_ink"] >= red_bar,
          "失败红墨 %.6f >= %.6f（下限 %.6f，须为成功的 %.1f 倍）"
          % (fail["red_ink"], red_bar, RED_INK_MIN, RED_INK_RATIO))

    # 判据 5：多行堆叠——三行的行数明显多于一行，说明不是「只画最后一条」。
    rows_bar = ROWS_RATIO * max(fail["text_rows"], 1)
    check("三行堆叠（不只是最后一条）",
          success["text_rows"] >= rows_bar,
          "成功帧文本行 %d >= %.1f（= %.1f x 失败帧 %d 行）"
          % (success["text_rows"], rows_bar, ROWS_RATIO, fail["text_rows"]))

    # 判据 6 / 7：到点消失。回执寿命 6 秒，场景等 9 秒后才拍。
    for label, ref, name in (("expired", success, "成功回执到点消失"),
                             ("expired_fail", fail, "失败回执到点消失")):
        m = expired[label]
        limit = max(EXPIRE_MAX * ref["diff_ratio"], NOISE_SLACK * floor)
        check(name,
              m["diff_ratio"] <= limit,
              "过期帧变化 %.6f <= %.6f（当时的 %.0f%%）"
              % (m["diff_ratio"], limit, EXPIRE_MAX * 100))

    verdict = "GREEN" if all(c["ok"] for c in checks) else "RED"
    readings = {
        "verdict": verdict,
        "band": {"x": BAND_X, "y0": BAND_Y0},
        "baseline": {"path": os.path.basename(base_path), "nonblack": nonblack(base),
                     "red_ink": base_ink},
        "noise": {"max_diff": noise, "floor": floor},
        "success": {k: v for k, v in success.items() if k != "path"},
        "fail": {k: v for k, v in fail.items() if k != "path"},
        "expired": {k: v for k, v in expired["expired"].items() if k != "path"},
        "expired_fail": {k: v for k, v in expired["expired_fail"].items() if k != "path"},
        "checks": checks,
    }
    if args.json:
        os.makedirs(os.path.dirname(os.path.abspath(args.json)), exist_ok=True)
        with open(args.json, "w", encoding="utf-8") as handle:
            json.dump(readings, handle, ensure_ascii=False, indent=2)

    print()
    print("verdict=%s" % verdict)
    return 0 if verdict == "GREEN" else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
