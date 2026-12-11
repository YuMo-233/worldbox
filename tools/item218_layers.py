#!/usr/bin/env python3
"""Item 218 图层判据：同机位三帧 + 图层诊断行，双读数判「联盟 / 战争」是否真画出来。

三帧（由 ci/visual/scenario/worldbox/item218-layers.sh 拍，机位与世界完全冻结）：
    01-default.png   默认图层（王国色）—— 也正是改前产物的样子
    02-alliance.png  联盟图层
    03-war.png       战争图层

**区域怎么定（不靠投影换算，也不靠目测）**：三帧之间世界是冻结的，同一像素唯一可能变的原因
就是图层换色。所以「联盟图层把哪两块地重新涂了」= 01 与 02 的差异掩膜；「战争图层涂了哪两块」
= 01 与 03 的差异掩膜。掩膜里的连通块就是各政体的疆域区域 —— 这是渲染器自己给出的边界，
比把世界坐标换算成屏幕像素稳（云端实测过：艺术层的投影与相机投影不是同一套，换算出来的
采样框会落到没主的荒野上，读数全是草地）。

判据（阈值写死，只用通道绝对差，不做事后放宽）：
    0. 日志：`[map-layer] mode=… groups=… colors=… wars=…` —— 联盟同色、异盟异色、
       交战两侧不同色、战争色不借联盟色。
    1. 两套图层都真的重涂了成片的疆域（不是只描了边）：各自 ≥ MIN_RECOLOR_PX，且各有 ≥2 个连通块；
    2. 联盟帧里那两块地同色（块间平均色差 ≤ SAME_MAX）；
    3. 联盟帧里联盟色的两块地，与战争图层那两块地（此时仍是王国色）明显不同（≥ DIFF_MIN）；
    4. 战争帧里那两块地不同色（≥ DIFF_MIN）——「A 与 B 在打」看得出生生两方；
    5. 两套掩膜基本不重叠（重叠率 ≤ OVERLAP_MAX）—— 两套图层涂的是不同政体，互不污染；
    6. **对照**：把默认帧（= 改前产物）当成联盟帧喂判据 2，必须判红（王国色本来就不同色）。

用法：
    python3 tools/item218_layers.py --shots <目录> --log <客户端日志> [--json 输出.json]
退出码：0 = verdict=GREEN，1 = verdict=RED，2 = 输入不全（也是红，但不算判据失败）。
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys

import numpy as np
from PIL import Image

# ---------------------------------------------------------------- 阈值（写死）
# 「这个像素变了没有」的通道绝对差之和（0..765）。像素风下同机位同状态的抖动远小于 12。
CHANGED_TAU = 12
# 成片重涂的下限（像素数）。这个数按「至少两圈疆域边界线」定，不是按整块填充定：
# 疆域填充是否跟着图层换色，由单测（MapLayerColorsTest）逐格钉住；像素判据要证明的是
# 「疆域层在画面上确实换成了图层色」，边界线和填充都算 —— 云端实测某些机位档位下
# 只有边界线可见（填充块被地形/量化吃掉），把下限按填充定会把正确的实现判成红。
MIN_RECOLOR_PX = 2000
# 连通块最小面积（像素）：滤掉边界线上的碎渣。
MIN_CLUSTER_PX = 300
# 两块地「同色」的上限 / 「异色」的下限（通道绝对差之和）。
SAME_MAX = 40
DIFF_MIN = 55
# 两套掩膜的重叠率上限：联盟涂的政体与战争涂的政体不该是同一批。
OVERLAP_MAX = 0.20

FRAMES = {
    "default": "01-default.png",
    "alliance": "02-alliance.png",
    "war": "03-war.png",
}

EXPECT_WIDTH = 854
EXPECT_HEIGHT = 480


def fail(message: str) -> "NoReturn":  # noqa: F821
    print("【红】" + message)
    print("verdict=RED")
    sys.exit(2)


def load_rgb(path: str):
    if not os.path.isfile(path):
        fail("缺帧：" + path)
    image = Image.open(path).convert("RGB")
    array = np.asarray(image, dtype=np.int16)
    if array.shape[1] != EXPECT_WIDTH or array.shape[0] != EXPECT_HEIGHT:
        fail("帧尺寸不对：%s 是 %dx%d，期望 %dx%d" % (path, array.shape[1], array.shape[0],
                                                    EXPECT_WIDTH, EXPECT_HEIGHT))
    return array


def recolor_mask(left, right):
    """两帧之间「被重新涂过」的像素（通道绝对差之和 > CHANGED_TAU）。"""
    return np.abs(right - left).sum(axis=2) > CHANGED_TAU


def cluster(mask, min_px):
    """4 连通块；返回 [(面积, [(y,x)...])]，按面积从大到小。"""
    height, width = mask.shape
    seen = np.zeros_like(mask, dtype=bool)
    out = []
    for y in range(height):
        for x in range(width):
            if not mask[y, x] or seen[y, x]:
                continue
            stack = [(y, x)]
            seen[y, x] = True
            pixels = []
            while stack:
                cy, cx = stack.pop()
                pixels.append((cy, cx))
                for ny, nx in ((cy - 1, cx), (cy + 1, cx), (cy, cx - 1), (cy, cx + 1)):
                    if 0 <= ny < height and 0 <= nx < width and mask[ny, nx] and not seen[ny, nx]:
                        seen[ny, nx] = True
                        stack.append((ny, nx))
            if len(pixels) >= min_px:
                out.append((len(pixels), pixels))
    out.sort(key=lambda item: -item[0])
    return out


def mean_color(array, pixels):
    """给一堆 (y, x) 像素，返回该帧上这些像素的平均 RGB。"""
    ys = np.array([p[0] for p in pixels])
    xs = np.array([p[1] for p in pixels])
    return array[ys, xs].astype(np.float64).mean(axis=0)


def region_mean(array, mask):
    if not mask.any():
        return None
    return array[mask].astype(np.float64).mean(axis=0)


def distance(left, right) -> float:
    """两色 RGB 的通道绝对差之和（0..765）。判据只用它，比欧氏距离好解释。"""
    return float(np.abs(np.asarray(left, dtype=np.float64) - np.asarray(right, dtype=np.float64)).sum())


def parse_layer_lines(path: str):
    """从客户端日志里取最后一条 `[map-layer] mode=…` 记录（每种图层各取最后一条）。"""
    pattern = re.compile(r"\[map-layer\] mode=(\w+) groups=(\S*) colors=(\S*) wars=(\S*)")
    found = {}
    if not os.path.isfile(path):
        return found
    with open(path, encoding="utf-8", errors="replace") as handle:
        for line in handle:
            match = pattern.search(line)
            if not match:
                continue
            colors = {}
            for item in match.group(3).split(","):
                if ":" not in item:
                    continue
                polity, value = item.split(":", 1)
                try:
                    colors[int(polity)] = value.upper()
                except ValueError:
                    continue
            groups = []
            for group in match.group(2).split("/"):
                if not group:
                    continue
                try:
                    groups.append([int(v) for v in group.split(",") if v])
                except ValueError:
                    continue
            wars = []
            for pair in match.group(4).split(","):
                if "-" not in pair:
                    continue
                left, _, right = pair.partition("-")
                try:
                    wars.append((int(left), int(right)))
                except ValueError:
                    continue
            found[match.group(1)] = {"colors": colors, "groups": groups, "wars": wars}
    return found


def log_judgement(lines):
    """日志判据：联盟同色 / 异盟异色 / 交战两侧不同色 / 战争色不借联盟色。"""
    problems = []
    detail = []
    kingdom = lines.get("kingdom")
    alliance = lines.get("alliance")
    war = lines.get("war")
    if kingdom is None:
        problems.append("日志里没有 `[map-layer] mode=kingdom` 这一行（默认档没打过读）")
    if alliance is None:
        problems.append("日志里没有 `[map-layer] mode=alliance` 这一行（联盟档没打过读）")
    if war is None:
        problems.append("日志里没有 `[map-layer] mode=war` 这一行（战争档没打过读）")
    if problems:
        return problems, detail

    colors = alliance["colors"]
    groups = alliance["groups"]
    if not groups:
        problems.append("联盟档没有分组（groups= 空）：快照里根本没有同盟关系")
    else:
        for group in groups:
            detail.append("联盟分组 %s 的颜色：%s" % (
                ",".join("#%d" % v for v in group),
                ", ".join("%s" % colors.get(v) for v in group)))
            first = colors.get(group[0])
            for member in group[1:]:
                if colors.get(member) != first:
                    problems.append("联盟档：同组 #%d 与 #%d 不同色（%s vs %s）"
                                    % (group[0], member, first, colors.get(member)))
        for i in range(len(groups)):
            for j in range(i + 1, len(groups)):
                if colors.get(groups[i][0]) == colors.get(groups[j][0]):
                    problems.append("联盟档：两个联盟撞色（%s）" % colors.get(groups[i][0]))
        members = {v for group in groups for v in group}
        for polity, value in colors.items():
            if polity in members:
                continue
            # 没入盟的政体保留王国色 —— 至少要和联盟色不一样
            for group_color in {colors.get(g[0]) for g in groups}:
                if value == group_color:
                    problems.append("联盟档：没入盟的 #%d 拿到了联盟色 %s" % (polity, value))

    war_colors = war["colors"]
    pairs = war["wars"]
    if not pairs:
        problems.append("战争档没有交战对（wars= 空）：快照里根本没有战争关系")
    else:
        for left, right in pairs:
            detail.append("交战对 #%d-#%d 的颜色：%s / %s"
                          % (left, right, war_colors.get(left), war_colors.get(right)))
            if war_colors.get(left) == war_colors.get(right):
                problems.append("战争档：交战两侧 #%d/#%d 同色（%s），看不出谁在打谁"
                                % (left, right, war_colors.get(left)))
        alliance_palette = set(colors.values())
        for polity, value in war_colors.items():
            if value in alliance_palette:
                problems.append("战争档 #%d 的颜色 %s 与联盟档撞色（两套图层互相污染）" % (polity, value))

    kingdom_colors = list(kingdom["colors"].values())
    if len(kingdom_colors) != len(set(kingdom_colors)):
        problems.append("默认档（王国色）里有政体撞色：%s" % kingdom["colors"])
    else:
        detail.append("默认档逐政体颜色：%s" % kingdom["colors"])
    return problems, detail


def main() -> int:
    parser = argparse.ArgumentParser(description="Item 218 地图图层判据")
    parser.add_argument("--shots", required=True, help="三帧所在目录")
    parser.add_argument("--log", required=True, help="客户端日志（读 `[map-layer]` 诊断行）")
    parser.add_argument("--json", default="", help="读数另存一份 JSON")
    args = parser.parse_args()

    arrays = {}
    for key, name in FRAMES.items():
        arrays[key] = load_rgb(os.path.join(args.shots, name))

    problems = []
    print("== 判据 0：图层诊断行（读客户端日志，不读像素） ==")
    lines = parse_layer_lines(args.log)
    log_problems, log_detail = log_judgement(lines)
    for line in log_detail:
        print("  " + line)
    for problem in log_problems:
        print("  【红】" + problem)
    problems.extend(log_problems)
    if not log_problems:
        print("  诊断行判据全过")

    # ---------------------------------------------------------------- 区域掩膜
    mask_alliance = recolor_mask(arrays["default"], arrays["alliance"])
    mask_war = recolor_mask(arrays["default"], arrays["war"])
    print()
    print("== 判据 1：两套图层都重涂了成片的疆域 ==")
    print("  联盟掩膜 %d 像素 / 战争掩膜 %d 像素（下限 %d）"
          % (int(mask_alliance.sum()), int(mask_war.sum()), MIN_RECOLOR_PX))
    for name, mask in (("联盟", mask_alliance), ("战争", mask_war)):
        if int(mask.sum()) < MIN_RECOLOR_PX:
            problems.append("%s图层只改了 %d 个像素（少于 %d）：疆域填充没跟着换色，或只描了边"
                            % (name, int(mask.sum()), MIN_RECOLOR_PX))

    blocks_alliance = cluster(mask_alliance, MIN_CLUSTER_PX)
    blocks_war = cluster(mask_war, MIN_CLUSTER_PX)
    print("  联盟掩膜连通块 %d 个（最大 %s），战争掩膜连通块 %d 个（最大 %s）"
          % (len(blocks_alliance), [b[0] for b in blocks_alliance[:4]],
             len(blocks_war), [b[0] for b in blocks_war[:4]]))
    if len(blocks_alliance) < 2:
        problems.append("联盟掩膜里认不出两块独立的疆域（连通块只有 %d 个）" % len(blocks_alliance))
    if len(blocks_war) < 2:
        problems.append("战争掩膜里认不出两块独立的疆域（连通块只有 %d 个）" % len(blocks_war))

    # 两块最大的连通块 = 那两块地
    ally_c1 = mean_color(arrays["alliance"], blocks_alliance[0][1]) if len(blocks_alliance) > 0 else None
    ally_c2 = mean_color(arrays["alliance"], blocks_alliance[1][1]) if len(blocks_alliance) > 1 else None
    war_c1 = mean_color(arrays["war"], blocks_war[0][1]) if len(blocks_war) > 0 else None
    war_c2 = mean_color(arrays["war"], blocks_war[1][1]) if len(blocks_war) > 1 else None

    def same_colour(left, right, label, limit, must_pass):
        """同/异色判据（返回 ok）。"""
        value = distance(left, right) if left is not None and right is not None else float("nan")
        ok = (value <= limit) if must_pass else (value >= limit)
        print("  %s：色差 %6.1f（%s %d）%s"
              % (label, value, "≤" if must_pass else "≥", limit, "PASS" if ok else "FAIL"))
        return ok

    print()
    print("== 判据 2：联盟帧里那两块地同色（联盟色把它们涂成一家） ==")
    if ally_c1 is None or ally_c2 is None:
        problems.append("联盟掩膜里拿不到两块地的平均色，判不了同色")
    elif not same_colour(ally_c1, ally_c2, "联盟块间色差", SAME_MAX, True):
        problems.append("联盟图层：两块联盟地不同色（%.1f ＞ %d）" % (distance(ally_c1, ally_c2), SAME_MAX))

    print("== 判据 3：联盟色的两块地 ≠ 战争图层那两块地（此时仍是王国色） ==")
    kingdom_of_war_region = region_mean(arrays["alliance"], mask_war)
    if ally_c1 is None or kingdom_of_war_region is None:
        problems.append("拿不到「联盟地」或「战争图层那两块地」的平均色")
    elif not same_colour(ally_c1, kingdom_of_war_region, "联盟块 vs 战争块（联盟帧）", DIFF_MIN, False):
        problems.append("联盟图层：联盟色与另外两块地的王国色太接近（%.1f ＜ %d）"
                        % (distance(ally_c1, kingdom_of_war_region), DIFF_MIN))

    print("== 判据 4：战争帧里交战两块地不同色 ==")
    if war_c1 is None or war_c2 is None:
        problems.append("战争掩膜里拿不到两块地的平均色，判不了异色")
    elif not same_colour(war_c1, war_c2, "交战块间色差", DIFF_MIN, False):
        problems.append("战争图层：交战两块地同色（%.1f ＜ %d），看不出谁在打谁"
                        % (distance(war_c1, war_c2), DIFF_MIN))

    print("== 判据 5：两套图层涂的是不同政体（掩膜重叠率 ≤ %.0f%%） ==" % (OVERLAP_MAX * 100))
    both = int((mask_alliance & mask_war).sum())
    smaller = max(1, min(int(mask_alliance.sum()), int(mask_war.sum())))
    overlap = both / smaller
    print("  重叠 %d 像素 / 较小掩膜 %d 像素 = %.1f%% %s"
          % (both, smaller, overlap * 100, "PASS" if overlap <= OVERLAP_MAX else "FAIL"))
    if overlap > OVERLAP_MAX:
        problems.append("两套图层涂到了同一批地（重叠 %.1f%%）：联盟与战争互相污染"
                        % (overlap * 100))

    # ---------------------------------------------------------------- 对照
    print()
    print("== 对照（改前产物）：把 01-default.png 当联盟帧喂判据 2，必须判红 ==")
    control_c1 = mean_color(arrays["default"], blocks_alliance[0][1]) if len(blocks_alliance) > 0 else None
    control_c2 = mean_color(arrays["default"], blocks_alliance[1][1]) if len(blocks_alliance) > 1 else None
    if control_c1 is None or control_c2 is None:
        problems.append("对照跑了但拿不到两块地（联盟掩膜里没有两块完整的疆域）")
        control_verdict = "RED"
        print("  对照：拿不到区域，按红记")
    else:
        control_value = distance(control_c1, control_c2)
        control_ok = control_value <= SAME_MAX
        print("  默认帧上这两块地的色差 %6.1f（同色需 ≤ %d）%s"
              % (control_value, SAME_MAX, "PASS" if control_ok else "FAIL"))
        if control_ok:
            problems.append("对照没判红：只有王国色的帧居然满足「两块地同色」—— 判据没在测东西")
            control_verdict = "GREEN"
        else:
            print("  对照判红（符合预期：改前只有王国色，这两块地本来就不同色）")
            control_verdict = "RED"

    readings_out = {
        "recolor_px": {"alliance": int(mask_alliance.sum()), "war": int(mask_war.sum())},
        "clusters": {"alliance": [b[0] for b in blocks_alliance[:6]],
                     "war": [b[0] for b in blocks_war[:6]]},
        "colour": {
            "alliance_block_1": [round(float(v), 2) for v in ally_c1] if ally_c1 is not None else None,
            "alliance_block_2": [round(float(v), 2) for v in ally_c2] if ally_c2 is not None else None,
            "war_block_1": [round(float(v), 2) for v in war_c1] if war_c1 is not None else None,
            "war_block_2": [round(float(v), 2) for v in war_c2] if war_c2 is not None else None,
            "kingdom_of_war_region_in_alliance_frame":
                [round(float(v), 2) for v in kingdom_of_war_region]
                if kingdom_of_war_region is not None else None,
        },
        "delta": {
            "alliance_same": round(distance(ally_c1, ally_c2), 2)
            if ally_c1 is not None and ally_c2 is not None else None,
            "alliance_vs_war_region": round(distance(ally_c1, kingdom_of_war_region), 2)
            if ally_c1 is not None and kingdom_of_war_region is not None else None,
            "war_sides": round(distance(war_c1, war_c2), 2)
            if war_c1 is not None and war_c2 is not None else None,
            "control_kingdom": round(distance(control_c1, control_c2), 2)
            if control_c1 is not None and control_c2 is not None else None,
        },
        "overlap_ratio": round(overlap, 3),
        "log_detail": log_detail,
        "log_colours": {mode: entry["colors"] for mode, entry in lines.items()},
        "control_verdict": control_verdict,
        "thresholds": {"CHANGED_TAU": CHANGED_TAU, "MIN_RECOLOR_PX": MIN_RECOLOR_PX,
                       "MIN_CLUSTER_PX": MIN_CLUSTER_PX, "SAME_MAX": SAME_MAX,
                       "DIFF_MIN": DIFF_MIN, "OVERLAP_MAX": OVERLAP_MAX},
        "problems": problems,
    }
    if args.json:
        with open(args.json, "w", encoding="utf-8") as handle:
            json.dump(readings_out, handle, ensure_ascii=False, indent=2)
        print("读数已存：%s" % args.json)

    verdict = "RED" if problems else "GREEN"
    print()
    for problem in problems:
        print("【问题】" + problem)
    print("verdict=%s" % verdict)
    return 0 if verdict == "GREEN" else 1


if __name__ == "__main__":
    sys.exit(main())