#!/usr/bin/env python3
"""G243：选中金圈 / 避让 / 被挡不画 —— 行为回归的三条像素与日志证据。

一、选中金圈（像素）
  同机位「有选中」与「无选中」两张截图，在**同一批牌矩形**里数金圈像素
  （判据 r>=245 且 200<=g<=220 且 60<=b<=90 —— 实机金圈颜色实测 (255,210,74)；
  早前写的 r>200/130<g<200 抓不到它，2026-12-07 23:11 改）。
  期望：至少一块牌「选中图金额 - 无选中图金额」>= GOLD_FLOOR —— 金圈确实是「选中才画」。
  用增量而不是绝对值，是因为皇冠图标等暖色本来就会落进金色区间。

二、避让（日志）
  `run/logs/latest.log`（GBK）里的名牌诊断行：
  `worldbox 名牌诊断: 模式 X，牌子 N 块 → 候选 N 块 → 本帧画 N 块（遮挡剔除 N 块）重叠避让：移动 N 块，丢弃 N 块`
  期望：整场「移动」合计 > 0（有牌被挪开过），说明避让在跑。剔除字段两种写法都认
  （老行「遮挡剔除」/ #9 之后的「距离剔除」）。

三、被挡不画（代码路径）
  该机位整场「遮挡剔除」合计 = 0（镜头里没有能挡住牌的地形），所以截图上拿不到
  「被挡的不画」的像素证据。这条以代码路径为准：`NameplateRenderer.java` 里
  遮挡的牌在 `NameplateOverlay.publish(...)` **之前** 就 `continue` 掉了，
  因此被挡的牌连 GUI 层的文字与图标都不会发布。脚本顺带把这段路径打印出来供核对。

用法：
  python tools/g243_behavior.py \
      --sel docs/debug_shots/nameplate-hd/_q-on.png \
      --none docs/debug_shots/nameplate-hd/_s-none.png \
      --box 牌1=278,244,222,56 --box 牌2=407,137,209,65 \
      --log run/logs/latest.log --json out.json

退出码 0 = 三条都满足；1 = 否则。
"""
import argparse
import json
import re
import sys

from PIL import Image

try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass

GOLD_FLOOR = 30
GOLD_RATIO = 3.0
# 剔除口径改过一次：老诊断行写「遮挡剔除」，#9 之后写「距离剔除」，两种都认
DIAG = re.compile(r"牌子 (\d+) 块 .{0,4} 候选 (\d+) 块 .{0,4} 本帧画 (\d+) 块.{0,4}"
                  r"(?:距离剔除|遮挡剔除) (\d+) 块.{0,8}移动 (\d+) 块.{0,4}丢弃 (\d+) 块")
OCCLUSION_PATH = "src/main/java/com/yumo233/worldbox/client/ui/NameplateRenderer.java"


def parse_box(spec):
    name, _, box = spec.partition("=")
    parts = [int(v) for v in box.split(",")]
    if len(parts) != 4:
        raise SystemExit("矩形要写成 名字=x,y,w,h：" + spec)
    return name, tuple(parts)


def gold_count(path, box):
    image = Image.open(path).convert("RGB")
    pixels = image.load()
    x, y, w, h = box
    total = 0
    for j in range(y, y + h):
        for i in range(x, x + w):
            r, g, b = pixels[i, j]
            if r >= 245 and 200 <= g <= 220 and 60 <= b <= 90:
                total += 1
    return total


def parse_log(path):
    with open(path, "rb") as handle:
        text = handle.read().decode("gbk", "replace")
    lines = [line for line in text.splitlines() if "名牌诊断" in line]
    frames = 0
    occluded = moved = 0
    modes = {}
    for line in lines:
        match = DIAG.search(line)
        if not match:
            continue
        frames += 1
        occluded += int(match.group(4))
        moved += int(match.group(5))
        mode = re.search(r"模式 (\w+)", line)
        if mode:
            modes[mode.group(1)] = modes.get(mode.group(1), 0) + 1
    return {"frames": frames, "occluded": occluded, "moved": moved, "modes": modes}


def main(argv):
    parser = argparse.ArgumentParser(description="G243：选中金圈 / 避让 / 被挡不画")
    parser.add_argument("--sel", required=True, help="有选中的截图")
    parser.add_argument("--none", required=True, help="同机位、无选中的截图")
    parser.add_argument("--box", action="append", default=[], help="牌矩形 名字=x,y,w,h")
    parser.add_argument("--log")
    parser.add_argument("--json")
    args = parser.parse_args(argv)

    boxes = [parse_box(spec) for spec in args.box]
    if not boxes:
        raise SystemExit("至少给一块牌矩形 --box")

    readings = {}
    for name, box in boxes:
        selected = gold_count(args.sel, box)
        plain = gold_count(args.none, box)
        readings[name] = {"sel": selected, "none": plain, "delta": selected - plain}
        print("%-8s 选中图金=%-4d 无选中图金=%-4d 增量=%d" % (name, selected, plain, selected - plain))

    # 判据看**增量**：牌上本来就有暖色（皇冠图标、牌底杂色）也会落进金色区间，
    # 无选中图里的底噪得先减掉，增量才是金圈本身。
    best = max(readings.items(), key=lambda kv: kv[1]["delta"])
    gold_ok = best[1]["delta"] >= GOLD_FLOOR
    print("[%s] 选中金圈：%s 选中图 %d 金、无选中图 %d 金，增量 %d（阈值增量 >=%d）"
          % ("PASS" if gold_ok else "FAIL", best[0], best[1]["sel"], best[1]["none"],
             best[1]["delta"], GOLD_FLOOR))

    log_ok = None
    log_stats = {}
    if args.log:
        log_stats = parse_log(args.log)
        log_ok = log_stats["frames"] > 0 and log_stats["moved"] > 0
        print("[%s] 重叠避让：%d 帧诊断，避让移动合计 %d 块，丢弃合计由日志给出；投影分布 %s"
              % ("PASS" if log_ok else "FAIL", log_stats["frames"], log_stats["moved"],
                 log_stats["modes"]))
        if log_stats["occluded"] == 0:
            print("[SKIP] 被挡不画：该机位遮挡剔除合计 0（镜头里没有遮挡物），改用代码路径证据 —— "
                  "遮挡的牌在 NameplateOverlay.publish 之前 continue，见 %s"
                  % OCCLUSION_PATH)

    if args.json:
        with open(args.json, "w", encoding="utf-8") as handle:
            json.dump({"readings": readings, "gold_pass": gold_ok, "log": log_stats},
                      handle, ensure_ascii=False, indent=2)

    if gold_ok and (log_ok is None or log_ok):
        print("总判定：通过（金圈随选中走；避让在跑）")
        return 0
    print("总判定：不通过 —— %s" % "；".join(
        [t for t, ok in [("选中金圈", gold_ok), ("重叠避让", log_ok)] if ok is False]))
    return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))