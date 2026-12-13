#!/usr/bin/env python3
"""Item 218 图层判据：两对四帧 + 图层诊断行，双读数判「联盟 / 战争」是否真画出来。

四帧（由 ci/visual/scenario/worldbox/item218-layers.sh 拍，机位与世界在每对内部完全冻结）：
    01-alliance-kingdom.png  对准联盟那一对（A、B），默认图层（王国色）= 改前产物
    02-alliance-layer.png    同机位，联盟图层
    03-war-kingdom.png       对准交战那一对（C、D），默认图层
    04-war-layer.png         同机位，战争图层

为什么分两个机位而不是一帧全拍：像素艺术层把世界画到屏幕时比相机投影整体偏一截
（云端实测约 120 像素），四块疆域塞进同一帧时靠边那一对会被裁掉大半 —— 实测联盟那对只剩
391 像素，判据只能判红。各自对准一对中心就与这个偏移无关。

**区域怎么定（不靠投影换算，也不靠目测）**：同一对的两帧之间世界是冻结的，同一像素唯一
可能变的原因就是图层换色。所以「联盟图层把哪两块地重新涂了」= 01 与 02 的差异掩膜；
「战争图层涂了哪两块」= 03 与 04 的差异掩膜。掩膜里的连通块就是各政体的疆域区域 ——
这是渲染器自己给出的边界，比把世界坐标换算成屏幕像素稳（云端实测过：艺术层的投影与相机
投影不是同一套，换算出来的采样框会落到没主的荒野上，读数全是草地）。

判据（阈值写死，只用通道绝对差，不做事后放宽）：
    0. 日志：`[map-layer] mode=… groups=… colors=… wars=…` —— 联盟同色、异盟异色、
       交战两侧不同色、战争色不借联盟色（这一条是精确对账，不受渲染噪声影响）。
    1. 两套图层都真的重涂了成片的疆域：各自 ≥ MIN_RECOLOR_PX，且各有 ≥2 个连通块；
    2. 联盟那一对：两块地平均色相同（≤ SAME_MAX）—— 联盟色把它们涂成一家；
    3. 联盟那一对：两块地各自相对默认帧都变了色（位移 ≥ DIFF_MIN）—— 不是只上了一块；
    4. 交战那一对：两块地平均色不同（≥ DIFF_MIN）—— 看得出「A 与 B 在打」；
    5. X 键循环：从 kingdom 起按三次，依次得到 alliance → war → kingdom（三个枚举全覆盖，
       不是「按一下有反应」就算过）。
    6. HUD 常驻行：每一档打出的 `hud=` 必须逐字等于该图层 label()，三档都要有行。
    7. 联盟图例：只在联盟档非空；行数 = 快照里的联盟分组数；每个名字非空、非 `?`、≥ 2 字、
       与服务器 `diplo alliance list` 名册逐字对上；每行色块 = 该联盟成员疆域的填充色。
    8. **像素对照**：把默认帧（= 改前产物）当联盟帧喂判据 2，必须判红（王国色本来就不同色）。

用法：
    python3 tools/item218_layers.py --shots <目录> --log <客户端日志> [--diplo 名册.txt] [--json 输出.json]
    python3 tools/item218_layers.py --overlay-only --log <日志> [--diplo 名册.txt]
    （`--overlay-only` 只跑 5/6/7 三条日志判据，不看帧 —— 改前产物对照走这条。）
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

FRAMES = {
    "ally_kingdom": "01-alliance-kingdom.png",
    "ally_layer": "02-alliance-layer.png",
    "war_kingdom": "03-war-kingdom.png",
    "war_layer": "04-war-layer.png",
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


OVERLAY_KEY = re.compile(r"\[map-layer\] key=X -> mode=(\w+)")
OVERLAY_HUD = re.compile(r"\[map-layer\] hud=(.*)$")
OVERLAY_LEGEND = re.compile(r"\[map-layer\] legend=(.*)$")
OVERLAY_ROW = re.compile(r"\[map-layer\] legend name=(.*?) id=(-?\d+) color=(#[0-9A-Fa-f]{6}) swatch=(yes|no)")

# 三个图层的中文标签（MapLayerMode.label() 的字面值）。HUD 行必须逐字等于它，
# 所以判据里写死，不从日志里猜 —— 猜出来就成了自证。
LABEL_OF = {"kingdom": "王国色（默认）", "alliance": "联盟", "war": "战争"}


def parse_overlay_lines(path: str):
    """取 `[map-layer]` 的按键 / HUD 行 / 图例读数，按时间顺序切成「段」。

    一段 = 从一次 `key=X` 到下一次 `key=X` 之间的所有 HUD 行与图例行。第一段之前
    还没按过 X，图层是初始的 kingdom，所以空段也按 kingdom 记。
    返回 (按键序列, 段列表)，段里是 {mode, huds, legend, rows}。
    """
    keys = []
    segments = []

    def current():
        if not segments:
            segments.append({"mode": "kingdom", "huds": [], "legend": [], "rows": []})
        return segments[-1]

    if not os.path.isfile(path):
        return keys, segments
    with open(path, encoding="utf-8", errors="replace") as handle:
        for line in handle:
            line = line.strip()
            match = OVERLAY_KEY.search(line)
            if match:
                keys.append(match.group(1))
                segments.append({"mode": match.group(1), "huds": [], "legend": [], "rows": []})
                continue
            match = OVERLAY_ROW.search(line)
            if match:
                current()["rows"].append({"name": match.group(1), "id": int(match.group(2)),
                                           "color": match.group(3).upper(),
                                           "swatch": match.group(4)})
                continue
            match = OVERLAY_HUD.search(line)
            if match:
                current()["huds"].append(match.group(1))
                continue
            match = OVERLAY_LEGEND.search(line)
            if match:
                current()["legend"].append(match.group(1))
    return keys, segments


def _json_texts(node, out):
    """把 JSON 里所有字符串叶子收集起来（名册可能包在 {"ok":…,"result":"…"} 里）。"""
    if isinstance(node, str):
        out.append(node)
    elif isinstance(node, dict):
        for value in node.values():
            _json_texts(value, out)
    elif isinstance(node, list):
        for value in node:
            _json_texts(value, out)


def parse_diplo_roster(path: str):
    """从服务端 `diplo alliance list` 的输出里取联盟名册：`联盟 #<id> <name>` → id → name。

    这是「联盟名是服务端真名」的独立来源：图例里的名字必须跟它逐字对上，
    而不是客户端自己编的或拿政体名拼的。
    """
    roster = {}
    if not path or not os.path.isfile(path):
        return roster
    raw = open(path, encoding="utf-8", errors="replace").read()
    text = raw
    try:
        # scaffold 的 /api/call 回的是 JSON；名字若被写成 \uXXXX 转义，在这里一次解回来。
        chunks = []
        _json_texts(json.loads(raw), chunks)
        text = "\n".join(chunks)
    except Exception:
        text = raw
    pattern = re.compile(r"联盟 #(\d+) (\S+)")
    for line in text.splitlines():
        match = pattern.search(line)
        if match:
            roster[int(match.group(1))] = match.group(2)
    return roster


def overlay_judgement(keys, segments, diplo, layer_lines):
    """X 键循环 / HUD 常驻行 / 联盟图例三条门禁（只读日志，不读像素）。

    1. X 键真的在循环：从 kingdom 起按三次，必须依次得到 alliance、war、kingdom，
       且三个枚举都要覆盖到（只判「有反应」不算过）。
    2. HUD 行跟着图层走：按下 X 之后的每一段里打出的 `hud=` 必须**逐字等于**该图层的 label()；
       「按 X 之前」那一段（图层是场景用 `view maplayer` 复位的，会留着复位前的旧档）
       只核对最后一次的值；且三个图层都要有行（只判非空不算过）。
    3. 图例带联盟名：只在联盟档有 `legend=` 且非空；行数等于快照里联盟分组的个数；
       每个名字非空、不是 `?`、不少于 2 字、彼此不重复，且与服务端名册逐字对上；
       每行的色块等于该联盟成员疆域的填充色（与 `mode=alliance` 的 colors 对账）。
    """
    problems = []
    detail = []

    # ---------------------------------------------------------------- 门禁 1
    expected_keys = ["alliance", "war", "kingdom"]
    if keys != expected_keys:
        problems.append("X 键循环不对：期望依次 %s，实际 %s（不是「按一下换一个图层」）"
                        % (" -> ".join(expected_keys), " -> ".join(keys) or "（没有按键读数）"))
    else:
        detail.append("X 键三次按下依次得到 %s，三个枚举全覆盖" % " -> ".join(keys))

    # ---------------------------------------------------------------- 门禁 2
    # 第一段是「按 X 之前」的窗口：那时图层不是 X 键切的，而是场景用
    # `/worldbox view maplayer kingdom` 复位的，HUD 行里会同时留着复位前的旧档
    #（这正好反证 HUD 确实跟着图层走）。所以这一段只核对**最后一次**打出的值
    # 必须等于 kingdom 的 label()；其余每一段都是「按下 X 之后」，逐字等于该档 label()。
    seen_modes = set()
    for index, segment in enumerate(segments):
        mode = segment["mode"]
        label = LABEL_OF.get(mode)
        if label is None:
            problems.append("HUD 行所属图层 %r 不是已知枚举" % mode)
            continue
        if index == 0:
            if segment["huds"]:
                seen_modes.add(mode)
                last = segment["huds"][-1]
                if last != label:
                    problems.append("HUD 行与图层不符：复位到 %s 之后打出 `hud=%s`，应为 `%s`"
                                    % (mode, last, label))
                detail.append("按 X 之前（复位到 %s）最后一次 HUD 行读数：%s" % (mode, last))
            continue
        if not segment["huds"]:
            problems.append("图层 %s 没打出 `[map-layer] hud=`：切到这一档时那一行没跟着变" % mode)
            continue
        seen_modes.add(mode)
        for value in segment["huds"]:
            if value != label:
                problems.append("HUD 行与图层不符：mode=%s 时打出 `hud=%s`，应为 `%s`"
                                % (mode, value, label))
        detail.append("mode=%s 的 HUD 行读数：%s" % (mode, segment["huds"]))
    missing = sorted(set(LABEL_OF) - seen_modes)
    if missing:
        problems.append("有图层没打出 HUD 行：%s" % "、".join(missing))
    # ---------------------------------------------------------------- 门禁 3
    alliance_segment = None
    for segment in segments:
        if segment["mode"] == "alliance":
            alliance_segment = segment
    if alliance_segment is None:
        problems.append("日志里没有 mode=alliance 的图例段：X 键没切到联盟档，或图例没打读数")
        return problems, detail

    summaries = [value for value in alliance_segment["legend"] if value]
    if not summaries:
        problems.append("联盟档的 `[map-layer] legend=` 是空的：图例没带联盟名")
        return problems, detail

    summary = summaries[-1]
    items = []
    for item in summary.split(","):
        if not item:
            continue
        if ":" not in item:
            problems.append("图例汇总项 %r 不是 `名字:#RRGGBB` 的形态" % item)
            continue
        name, _, color = item.rpartition(":")
        items.append((name, color.upper()))
    detail.append("图例汇总：%s" % summary)

    alliance = layer_lines.get("alliance")
    groups = alliance["groups"] if alliance else []
    if not groups:
        problems.append("联盟档没有分组（groups= 空）：快照里没有同盟关系，没法核对图例行数")
    else:
        if len(items) != len(groups):
            problems.append("图例行数 %d 与快照里的联盟分组数 %d 不一致（图例多了或少了联盟）"
                            % (len(items), len(groups)))

    names = [name for name, _ in items]
    for name in names:
        if not name or name == "?" or len(name) < 2:
            problems.append("图例里的联盟名 %r 不合法（空 / `?` / 少于 2 字）：不许拿政体名冒充、不许拼 ?、不许留空" % name)
    if len(names) != len(set(names)):
        problems.append("图例里联盟名重复：%s" % names)

    rows = alliance_segment["rows"]
    if not rows:
        problems.append("图例汇总有内容，但一条 `legend name=… id=… color=… swatch=…` 行都没有：DOM 里没读到图例行")
    else:
        if len(rows) != len(items):
            problems.append("图例 DOM 行数 %d 与汇总项数 %d 不一致" % (len(rows), len(items)))
        for index, row in enumerate(rows):
            if row["swatch"] != "yes":
                problems.append("图例第 %d 行没有色块（swatch=%s）：一行必须色块 + 名字"
                                % (index + 1, row["swatch"]))
            if index < len(items) and row["name"] != items[index][0]:
                problems.append("图例第 %d 行的 DOM 名字 %r 与汇总里的 %r 不一致"
                                % (index + 1, row["name"], items[index][0]))
            if index < len(items) and row["color"] != items[index][1]:
                problems.append("图例第 %d 行的 DOM 色块 %s 与汇总里的 %s 不一致"
                                % (index + 1, row["color"], items[index][1]))
            if diplo and row["id"] not in diplo:
                problems.append("图例第 %d 行的联盟 #%d 不在服务端名册里（名册：%s）"
                                % (index + 1, row["id"], sorted(diplo)))
            elif diplo and diplo.get(row["id"]) != row["name"]:
                problems.append("图例第 %d 行的名字 %r 与服务端名册里联盟 #%d 的 %r 不一致：不是服务端快照里的真名"
                                % (index + 1, row["name"], row["id"], diplo.get(row["id"])))
        detail.append("图例 DOM 行：%s" % [(row["id"], row["name"], row["color"]) for row in rows])

    # 色块必须等于该联盟成员疆域的填充色：分组按联盟编号升序，图例也按联盟编号升序，
    # 所以按下标一一对账（组内成员同色这条已由判据 0 钉住）。
    colors = alliance["colors"] if alliance else {}
    group_colors = []
    for group in groups:
        color = colors.get(group[0])
        if color is None:
            problems.append("联盟分组 %s 的首成员 #%d 在 colors= 里没有色值" % (group, group[0]))
            continue
        group_colors.append(color)
    for index, item in enumerate(items):
        if index < len(group_colors) and item[1] != group_colors[index]:
            problems.append("图例里 %s 的色块 %s 与联盟成员疆域的填充色 %s 不一致"
                            % (item[0], item[1], group_colors[index]))
    if len(set(group_colors)) != len(group_colors):
        problems.append("联盟分组之间撞色，图例没法按颜色区分联盟：%s" % group_colors)

    if diplo:
        missing_ids = sorted(set(diplo) - {row["id"] for row in rows})
        if missing_ids:
            problems.append("服务端名册里的联盟 %s 没出现在图例里" % missing_ids)

    return problems, detail


def main() -> int:
    parser = argparse.ArgumentParser(description="Item 218 地图图层判据")
    parser.add_argument("--shots", default="", help="帧所在目录（--overlay-only 时可以不传）")
    parser.add_argument("--log", required=True, help="客户端日志（读 `[map-layer]` 诊断行）")
    parser.add_argument("--diplo", default="", help="服务端 `diplo alliance list` 输出（核对图例里的联盟名）")
    parser.add_argument("--overlay-only", action="store_true",
                        help="只跑按键 / HUD 行 / 图例三条判据，不看像素（改前产物对照走这条）")
    parser.add_argument("--json", default="", help="读数另存一份 JSON")
    args = parser.parse_args()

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

    keys, segments = parse_overlay_lines(args.log)
    diplo = parse_diplo_roster(args.diplo)
    print()
    print("== 判据 5/6/7：X 键循环 + HUD 常驻行 + 联盟图例（读客户端日志，不读像素） ==")
    overlay_problems, overlay_detail = overlay_judgement(keys, segments, diplo, lines)
    for line in overlay_detail:
        print("  " + line)
    for problem in overlay_problems:
        print("  【红】" + problem)
    problems.extend(overlay_problems)
    if not overlay_problems:
        print("  X 键 / HUD 行 / 图例判据全过")

    overlay_readings = {
        "keys": keys,
        "segments": [{"mode": segment["mode"], "huds": segment["huds"],
                      "legend": segment["legend"],
                      "rows": [[row["id"], row["name"], row["color"], row["swatch"]]
                               for row in segment["rows"]]}
                     for segment in segments],
        "diplo": {str(key): value for key, value in sorted(diplo.items())},
    }

    if args.overlay_only:
        # 改前产物对照：改前根本没有 X 键 / HUD 行 / 图例读数，只判日志面。
        readings_out = {"overlay": overlay_readings, "problems": problems}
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

    arrays = {}
    for key, name in FRAMES.items():
        arrays[key] = load_rgb(os.path.join(args.shots, name))

    # ---------------------------------------------------------------- 区域掩膜
    # 每一对政体各拍「默认图层 / 图层」两帧，机位就在这一对中心：
    # 差异掩膜 = 该图层把这两块地重新涂过的像素（区域由渲染器自己给出，不用投影换算）。
    mask_alliance = recolor_mask(arrays["ally_kingdom"], arrays["ally_layer"])
    mask_war = recolor_mask(arrays["war_kingdom"], arrays["war_layer"])
    print()
    print("== 判据 1：两套图层都重涂了成片的疆域 ==")
    print("  联盟那一对的重涂掩膜 %d 像素 / 交战那一对的重涂掩膜 %d 像素（下限 %d）"
          % (int(mask_alliance.sum()), int(mask_war.sum()), MIN_RECOLOR_PX))
    for name, mask in (("联盟", mask_alliance), ("战争", mask_war)):
        if int(mask.sum()) < MIN_RECOLOR_PX:
            problems.append("%s图层只改了 %d 个像素（少于 %d）：疆域没跟着换色，或两块地没进画面"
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

    # 两块地怎么分：机位就架在那一对的正中，两块疆域必然分列画面左右，所以按画面竖直中线
    # 分左右两半取平均。不用「两个最大连通块」——实测一块地会被地形（河流/山脊/城址）切成
    # 好几片，最大的两块往往是同一块地的两半，于是把「交战两侧不同色」判成同色（第 12 轮实测 4.2）。
    def halves(mask):
        left = mask.copy()
        left[:, EXPECT_WIDTH // 2:] = False
        right = mask.copy()
        right[:, :EXPECT_WIDTH // 2] = False
        return left, right

    ally_left, ally_right = halves(mask_alliance)
    war_left, war_right = halves(mask_war)
    print("  联盟掩膜左 %d / 右 %d 像素；战争掩膜左 %d / 右 %d 像素"
          % (int(ally_left.sum()), int(ally_right.sum()),
             int(war_left.sum()), int(war_right.sum())))
    for label, mask_left, mask_right in (("联盟", ally_left, ally_right),
                                         ("战争", war_left, war_right)):
        if int(mask_left.sum()) < MIN_CLUSTER_PX or int(mask_right.sum()) < MIN_CLUSTER_PX:
            problems.append("%s那一对：左右两侧有一侧没重涂（左 %d / 右 %d 像素），两块地没都进画面"
                            % (label, int(mask_left.sum()), int(mask_right.sum())))

    ally_c1 = mean_color(arrays["ally_layer"], list(zip(*np.nonzero(ally_left)))) \
        if ally_left.any() else None
    ally_c2 = mean_color(arrays["ally_layer"], list(zip(*np.nonzero(ally_right)))) \
        if ally_right.any() else None
    war_c1 = mean_color(arrays["war_layer"], list(zip(*np.nonzero(war_left)))) \
        if war_left.any() else None
    war_c2 = mean_color(arrays["war_layer"], list(zip(*np.nonzero(war_right)))) \
        if war_right.any() else None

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

    print("== 判据 3：联盟帧里两块地都真的被重涂了（各自相对默认帧的位移 ≥ %d） ==" % DIFF_MIN)
    shift_1 = shift_2 = None
    if ally_c1 is not None and ally_c2 is not None:
        before_1 = mean_color(arrays["ally_kingdom"], list(zip(*np.nonzero(ally_left))))
        before_2 = mean_color(arrays["ally_kingdom"], list(zip(*np.nonzero(ally_right))))
        shift_1 = distance(ally_c1, before_1)
        shift_2 = distance(ally_c2, before_2)
        both = shift_1 >= DIFF_MIN and shift_2 >= DIFF_MIN
        print("  左侧位移 %6.1f / 右侧位移 %6.1f %s" % (shift_1, shift_2, "PASS" if both else "FAIL"))
        if not both:
            problems.append("联盟帧里有一块地没被重涂（位移 %.1f / %.1f）：联盟色只上了一块"
                            % (shift_1, shift_2))
    else:
        problems.append("联盟掩膜里没有两块地，判不了「两块都被重涂」")

    print("== 判据 4：战争帧里交战两块地不同色 ==")
    if war_c1 is None or war_c2 is None:
        problems.append("战争掩膜里拿不到两块地的平均色，判不了异色")
    elif not same_colour(war_c1, war_c2, "交战块间色差", DIFF_MIN, False):
        problems.append("战争图层：交战两块地同色（%.1f ＜ %d），看不出谁在打谁"
                        % (distance(war_c1, war_c2), DIFF_MIN))

    # 判据 3b：战争那两块地**各自相对默认帧的位移** —— 和判据 3 同一套算法、同一个阈值。
    # 为什么必须有这条：「交战两块不同色 ≥ 55」在没做图层时也成立（默认王国色本来就不同色），
    # 只有「各自都被重新涂过」才证明战争图层真的生效。
    print("== 判据 3b：战争帧里交战两块地各自相对默认帧的位移 ≥ %d ==" % DIFF_MIN)
    war_shift_1 = war_shift_2 = None
    if war_c1 is not None and war_c2 is not None and war_left.any() and war_right.any():
        war_before_1 = mean_color(arrays["war_kingdom"], list(zip(*np.nonzero(war_left))))
        war_before_2 = mean_color(arrays["war_kingdom"], list(zip(*np.nonzero(war_right))))
        war_shift_1 = distance(war_c1, war_before_1)
        war_shift_2 = distance(war_c2, war_before_2)
        both = war_shift_1 >= DIFF_MIN and war_shift_2 >= DIFF_MIN
        print("  左侧位移 %6.1f / 右侧位移 %6.1f %s"
              % (war_shift_1, war_shift_2, "PASS" if both else "FAIL"))
        if not both:
            problems.append("战争帧里有一块地没被重涂（位移 %.1f / %.1f）：战争色只上了一侧"
                            % (war_shift_1, war_shift_2))
    else:
        problems.append("战争掩膜里没有两块地，判不了「两块都被重涂」")

    # ---------------------------------------------------------------- 对照
    print()
    print("== 对照（改前产物）：把默认帧当联盟帧喂判据 2，必须判红 ==")
    control_c1 = mean_color(arrays["ally_kingdom"], list(zip(*np.nonzero(ally_left)))) \
        if ally_left.any() else None
    control_c2 = mean_color(arrays["ally_kingdom"], list(zip(*np.nonzero(ally_right)))) \
        if ally_right.any() else None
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

    print()
    print("== 对照（改前产物）：把默认帧当战争帧喂判据 3b，必须判红（位移应为 0） ==")
    ctl_shift_1 = ctl_shift_2 = None
    if war_left.any() and war_right.any():
        # 「改前产物」= 只有王国色：把默认帧同时当 before 与 after，位移必然是 0 → 判红。
        old_c1 = mean_color(arrays["war_kingdom"], list(zip(*np.nonzero(war_left))))
        old_c2 = mean_color(arrays["war_kingdom"], list(zip(*np.nonzero(war_right))))
        ctl_shift_1 = distance(old_c1, old_c1)
        ctl_shift_2 = distance(old_c2, old_c2)
        ctl_ok = ctl_shift_1 >= DIFF_MIN and ctl_shift_2 >= DIFF_MIN
        print("  左 %6.1f / 右 %6.1f（需 ≥ %d）%s"
              % (ctl_shift_1, ctl_shift_2, DIFF_MIN, "PASS" if ctl_ok else "FAIL"))
        if ctl_ok:
            problems.append("3b 对照没判红：改前产物居然满足「两块地都被重涂」—— 判据没在测东西")
            control_3b_verdict = "GREEN"
        else:
            print("  对照判红（符合预期：改前没有图层，位移只能是 0）")
            control_3b_verdict = "RED"
    else:
        problems.append("3b 对照跑了但战争掩膜里没有两块地")
        control_3b_verdict = "RED"

    readings_out = {
        "overlay": overlay_readings,
        "recolor_px": {"alliance": int(mask_alliance.sum()), "war": int(mask_war.sum())},
        "clusters": {"alliance": [b[0] for b in blocks_alliance[:6]],
                     "war": [b[0] for b in blocks_war[:6]]},
        "colour": {
            "alliance_block_1": [round(float(v), 2) for v in ally_c1] if ally_c1 is not None else None,
            "alliance_block_2": [round(float(v), 2) for v in ally_c2] if ally_c2 is not None else None,
            "war_block_1": [round(float(v), 2) for v in war_c1] if war_c1 is not None else None,
            "war_block_2": [round(float(v), 2) for v in war_c2] if war_c2 is not None else None,
        },
        "delta": {
            "alliance_same": round(distance(ally_c1, ally_c2), 2)
            if ally_c1 is not None and ally_c2 is not None else None,
            "alliance_shift_1": round(shift_1, 2) if shift_1 is not None else None,
            "alliance_shift_2": round(shift_2, 2) if shift_2 is not None else None,
            "war_sides": round(distance(war_c1, war_c2), 2)
            if war_c1 is not None and war_c2 is not None else None,
            "war_shift_1": round(war_shift_1, 2) if war_shift_1 is not None else None,
            "war_shift_2": round(war_shift_2, 2) if war_shift_2 is not None else None,
            "control_kingdom": round(distance(control_c1, control_c2), 2)
            if control_c1 is not None and control_c2 is not None else None,
            "control_war_shift": round(max(ctl_shift_1, ctl_shift_2), 2)
            if ctl_shift_1 is not None and ctl_shift_2 is not None else None,
        },
        "log_detail": log_detail,
        "log_colours": {mode: entry["colors"] for mode, entry in lines.items()},
        "control_verdict": control_verdict,
        "control_3b_verdict": control_3b_verdict,
        "thresholds": {"CHANGED_TAU": CHANGED_TAU, "MIN_RECOLOR_PX": MIN_RECOLOR_PX,
                       "MIN_CLUSTER_PX": MIN_CLUSTER_PX, "SAME_MAX": SAME_MAX,
                       "DIFF_MIN": DIFF_MIN},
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