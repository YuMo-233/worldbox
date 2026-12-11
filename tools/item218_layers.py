#!/usr/bin/env python3
"""Item 218 图层判据：在「同机位三帧」上按已知疆域区域采样，判联盟 / 战争图层。

三帧（由 ci/visual/scenario/worldbox/item218-layers.sh 拍）：
    01-default.png   默认图层（王国色）—— 这也正是「改前产物」的样子
    02-alliance.png  联盟图层
    03-war.png       战争图层

区域怎么定（不靠肉眼、也不用猜投影）：
    场景脚本在客户端敲 `/worldbox view picktest <sx> <sy>`（仓库现成的屏幕→地面反解口），
    把「屏幕像素 → 世界坐标」的三组对应点写进 calib 文件；本工具用这三组点解出仿射变换、
    再求逆，就得到「世界坐标 → 屏幕像素」。于是「A、B、C、D 各自疆域在哪块像素」是算出来的，
    不是目测的。

判据（阈值写死，见下方常量；只用通道绝对差，不做事后放宽）：
    1. 联盟图层：A 与 B 区域平均色差 ≤ SAME_MAX（同色）；
    2. 联盟图层：A 与 C、A 与 D 区域平均色差 ≥ DIFF_MIN（异色）；
    3. 联盟图层：C 与 D 也 ≥ DIFF_MIN（两个没入盟的国保留各自王国色，不该被涂成一家）；
    4. 战争图层：C 与 D 区域平均色差 ≥ DIFF_MIN（看得出「互相交战」）；
    5. 战争图层：C、D 相对默认帧都变了 ≥ DIFF_MIN（战争色真的上了疆域，不是没画）；
    6. 对照（改前产物）：把 01-default.png 当成联盟图层喂给判据 1/2 —— 必须判红。
       改前只有王国色，A、B 本来就不同色，所以「喂改前产物必红」是这条判据不虚的证明。

用法：
    python3 tools/item218_layers.py --shots <目录> --calib <校准文件> [--json 输出.json]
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
# 通道绝对差之和（0..765）。疆域填充 alpha 是 0.55（TerritoryClaim.ART_ALPHA=140），
# 混过地形后色差按 0.55 缩水：色板间距 134 → 屏上约 74，488 → 约 268。所以：
#   SAME_MAX 40：同色两块的差异只该来自地形本身（同一片草原），实测抖动远低于 40；
#   DIFF_MIN 55：再低就会把「地形差异」当成「颜色不同」，再高会把最弱的那对（蓝 vs 紫，约 74）判红。
SAME_MAX = 40
DIFF_MIN = 55

# 「这一格有没有被换色」：同机位三帧之间世界是冻结的（时间 / 天气 / 模拟速度全钉死），
# 同一像素在两帧之间的差**只可能来自图层换色**，地形差异被精确抵消。
# 换到联盟色 / 战争色的格子位移远大于 REPAINT_MIN；没被换色的格子位移应接近 0（UNTOUCHED_MAX）。
REPAINT_MIN = 40
UNTOUCHED_MAX = 20

# 采样方框半径（像素）：29×29。相机 420 格高空时 1 像素约 1 格，
# 29 像素约 24 格见方，落在疆域内部（半径 90 格），不碰城址也不碰边界窄条。
BOX_RADIUS = 14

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


def parse_calib(path: str):
    """读场景脚本落的校准文件。"""
    picks = []      # [(sx, sy, wx, wz)]
    samples = {}    # label -> (wx, wz)
    polities = {}   # label -> polity id
    camera = None   # (cx, cy, cz)
    if not os.path.isfile(path):
        fail("没有校准文件：" + path)
    with open(path, encoding="utf-8", errors="replace") as handle:
        for line in handle:
            parts = line.split()
            if not parts:
                continue
            if parts[0] == "PICK" and len(parts) >= 5:
                picks.append(tuple(float(v) for v in parts[1:5]))
            elif parts[0] == "SAMPLE" and len(parts) >= 4:
                samples[parts[1]] = (float(parts[2]), float(parts[3]))
            elif parts[0] == "POLITY" and len(parts) >= 3:
                polities[parts[1]] = int(parts[2])
            elif parts[0] == "CAMERA" and len(parts) >= 4:
                camera = tuple(float(v) for v in parts[1:4])
    # 去重：同一个 (屏幕, 地面) 只算一个点 —— 日志里会有聊天栏回显的重复行。
    unique = []
    seen = set()
    for point in picks:
        key = tuple(round(v, 3) for v in point)
        if key in seen:
            continue
        seen.add(key)
        unique.append(point)
    picks = unique
    if len(picks) < 3:
        fail("不同的校准点不足 3 个（%d）：判不出屏幕→世界的仿射，多半是 picktest 那句没跑成"
             "或日志里只有重复的回显行" % len(picks))
    if len(samples) < 4:
        fail("采样点不足 4 个（%d）" % len(samples))
    for label in ("A", "B", "C", "D"):
        if label not in samples:
            fail("校准文件里没有 %s 的采样点" % label)
    return picks, samples, polities, camera


def fit_affine(picks):
    """解 屏幕→世界 的仿射：world = M * screen + t（2×3）。点多了就走最小二乘。"""
    src = np.array([[p[0], p[1], 1.0] for p in picks], dtype=np.float64)
    dst = np.array([[p[2], p[3]] for p in picks], dtype=np.float64)
    solution, *_ = np.linalg.lstsq(src, dst, rcond=None)   # (3, 2)
    matrix = np.zeros((2, 3), dtype=np.float64)
    matrix[0] = solution[:, 0]
    matrix[1] = solution[:, 1]
    # 反解：world = M * [sx, sy, 1] → screen
    forward = np.array([[matrix[0][0], matrix[0][1]],
                        [matrix[1][0], matrix[1][1]]], dtype=np.float64)
    if abs(np.linalg.det(forward)) < 1e-9:
        fail("校准点的仿射矩阵不可逆（picktest 三个点共线？）")
    inverse = np.linalg.inv(forward)
    offset = np.array([matrix[0][2], matrix[1][2]], dtype=np.float64)
    return forward, inverse, offset


def to_screen(inverse, offset, world_x, world_z):
    """世界坐标 → 屏幕像素。"""
    delta = np.array([world_x, world_z], dtype=np.float64) - offset
    screen = inverse @ delta
    return float(screen[0]), float(screen[1])


def load_rgb(path: str):
    if not os.path.isfile(path):
        fail("缺帧：" + path)
    image = Image.open(path).convert("RGB")
    array = np.asarray(image, dtype=np.float64)
    if array.shape[1] != EXPECT_WIDTH or array.shape[0] != EXPECT_HEIGHT:
        fail("帧尺寸不对：%s 是 %dx%d，期望 %dx%d" % (path, array.shape[1], array.shape[0],
                                                    EXPECT_WIDTH, EXPECT_HEIGHT))
    return array


def sample_mean(array, sx: float, sy: float):
    """在 (sx, sy) 附近取 BOX_RADIUS 方框的平均 RGB；出界就夹到画面内。"""
    height, width = array.shape[0], array.shape[1]
    x0 = int(round(sx)) - BOX_RADIUS
    x1 = int(round(sx)) + BOX_RADIUS + 1
    y0 = int(round(sy)) - BOX_RADIUS
    y1 = int(round(sy)) + BOX_RADIUS + 1
    x0 = max(0, min(width - 1, x0))
    x1 = max(x0 + 1, min(width, x1))
    y0 = max(0, min(height - 1, y0))
    y1 = max(y0 + 1, min(height, y1))
    return array[y0:y1, x0:x1].reshape(-1, 3).mean(axis=0)


def color_distance(left, right) -> float:
    """两色 RGB 的通道绝对差之和（0..765）。判据只用它，比欧氏距离好解释。"""
    return float(np.abs(np.asarray(left) - np.asarray(right)).sum())


def parse_layer_lines(path: str):
    """从客户端日志里取最后一条 `[map-layer] mode=…` 记录（每种图层各取最后一条）。

    渲染器在疆域几何重建时打这一行（{@code TerritoryArtLayer} / {@code TerritoryOverlayRenderer}），
    所以切图层之后最先看到的那条就是当前档的读数。返回 {mode: {"colors": {id: "#RRGGBB"},
    "groups": [[id,…]], "wars": [(a,b)]}}。
    """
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


def log_judgement(lines, polities):
    """日志判据：联盟同色 / 异盟异色 / 交战两侧不同色 / 战争色不借用联盟色。"""
    problems = []
    detail = []
    alliance = lines.get("alliance")
    war = lines.get("war")
    kingdom = lines.get("kingdom")
    if kingdom is None:
        problems.append("日志里没有 `[map-layer] mode=kingdom` 这一行（默认档没打过读）")
    if alliance is None:
        problems.append("日志里没有 `[map-layer] mode=alliance` 这一行（联盟档没打过读）")
    if war is None:
        problems.append("日志里没有 `[map-layer] mode=war` 这一行（战争档没打过读）")
    if problems:
        return problems, detail

    colors = alliance["colors"]

    def color_of(mode_lines, label):
        polity = polities.get(label, -1)
        return mode_lines["colors"].get(polity)

    kill = {label: color_of(alliance, label) for label in ("A", "B", "C", "D")}
    detail.append("联盟档逐政体颜色：" + ", ".join(
        "%s(#%s)=%s" % (label, polities.get(label, -1), kill[label]) for label in ("A", "B", "C", "D")))
    if kill["A"] is None or kill["B"] is None or kill["C"] is None or kill["D"] is None:
        problems.append("联盟档诊断行里缺 A/B/C/D 的颜色（政体号对不上？）")
    else:
        if kill["A"] != kill["B"]:
            problems.append("联盟档：A 与 B 不同色（%s vs %s）" % (kill["A"], kill["B"]))
        for other in ("C", "D"):
            if kill["A"] == kill[other]:
                problems.append("联盟档：A 与 %s 撞色（%s）" % (other, kill["A"]))
        if kill["C"] == kill["D"]:
            problems.append("联盟档：两个没入盟的国被涂成同色（%s）" % kill["C"])
        if alliance["groups"]:
            detail.append("联盟分组：" + "/".join(",".join(str(v) for v in g) for g in alliance["groups"]))
        else:
            problems.append("联盟档诊断行里没有分组（groups=），说明快照里根本没有同盟关系")

    war_colors = {label: color_of(war, label) for label in ("C", "D")}
    detail.append("战争档逐政体颜色：" + ", ".join(
        "%s(#%s)=%s" % (label, polities.get(label, -1), war_colors[label]) for label in ("C", "D")))
    if war_colors["C"] is None or war_colors["D"] is None:
        problems.append("战争档诊断行里缺 C/D 的颜色")
    else:
        if war_colors["C"] == war_colors["D"]:
            problems.append("战争档：交战两方同色（%s），看不出谁在打谁" % war_colors["C"])
        alliance_palette = set(alliance["colors"].values())
        for label, value in war_colors.items():
            if value in alliance_palette:
                problems.append("战争档 %s 的颜色 %s 与联盟档撞色（两套图层互相污染）" % (label, value))
    if not war["wars"]:
        problems.append("战争档诊断行里没有交战对（wars=），说明快照里根本没有战争关系")
    else:
        detail.append("交战对：" + ", ".join("%d-%d" % pair for pair in war["wars"]))

    kingdom_colors = [color_of(kingdom, label) for label in ("A", "B", "C", "D")]
    if len(set(kingdom_colors)) != 4:
        problems.append("默认档（王国色）里 A/B/C/D 不是四种不同颜色：%s" % kingdom_colors)
    else:
        detail.append("默认档逐政体颜色：" + ", ".join(
            "%s=%s" % (label, value) for label, value in zip(("A", "B", "C", "D"), kingdom_colors)))
    return problems, detail


def main() -> int:
    parser = argparse.ArgumentParser(description="Item 218 地图图层判据")
    parser.add_argument("--shots", required=True, help="三帧所在目录")
    parser.add_argument("--calib", required=True, help="场景脚本落的校准文件")
    parser.add_argument("--log", default="", help="客户端日志（读 `[map-layer]` 诊断行）")
    parser.add_argument("--json", default="", help="读数另存一份 JSON")
    args = parser.parse_args()

    picks, samples, polities, camera = parse_calib(args.calib)
    forward, inverse, offset = fit_affine(picks)

    print("== 校准（屏幕 → 世界，仿射） ==")
    for point in picks:
        print("  屏幕 (%g,%g) -> 地面 (%g,%g)" % point)
    blocks_per_pixel = float(np.sqrt(abs(np.linalg.det(forward))))
    print("  投影比：1 像素 ~ %.3f 格（仿射行列式开方）" % blocks_per_pixel)

    # 自检一：三个校准点必须真的张成一片面积（挤在一起 / 共线时仿射虽然可逆，外推会飞）。
    span_x = max(p[0] for p in picks) - min(p[0] for p in picks)
    span_y = max(p[1] for p in picks) - min(p[1] for p in picks)
    print("  校准点跨度 %g x %g 像素" % (span_x, span_y))
    if max(span_x, span_y) < 30:
        fail("校准点挤在一起（跨度 %g x %g 像素）：仿射外推到画面远端会偏得离谱" % (span_x, span_y))

    # 自检二：正俯视下「画面中心」应当落在相机脚下。这条专治「标定能算、但坐标空间搞错」
    # （云端实测过一次：picktest 吃的是 GUI 缩放坐标，按窗口物理像素传参时标定照样能算，
    #  但整张图偏了半屏，采样点全跑出画面）。
    if camera is not None:
        center_x, center_z = to_screen(inverse, offset, camera[0], camera[2])
        miss = max(abs(center_x - EXPECT_WIDTH / 2.0), abs(center_z - EXPECT_HEIGHT / 2.0))
        print("  自检：相机脚下 (%g,%g) 投到画面 (%d,%d)，画面中心 (%d,%d)，偏差 %d 像素"
              % (camera[0], camera[2], round(center_x), round(center_z),
                 EXPECT_WIDTH // 2, EXPECT_HEIGHT // 2, round(miss)))
        if miss > 60:
            fail("标定坐标系不对：相机正下方的地面点在画面里偏了 %d 像素（期望 ≤ 60）"
                 % round(miss))

    arrays = {}
    for key, name in FRAMES.items():
        arrays[key] = load_rgb(os.path.join(args.shots, name))

    print("== 采样区域（世界坐标 → 屏幕像素） ==")
    boxes = {}
    for label in ("A", "B", "C", "D"):
        world_x, world_z = samples[label]
        sx, sy = to_screen(inverse, offset, world_x, world_z)
        boxes[label] = (sx, sy)
        polity = polities.get(label, -1)
        print("  %s（政体 #%d）世界 (%g,%g) -> 屏幕 (%d,%d)" % (label, polity, world_x, world_z,
                                                              round(sx), round(sy)))
        if not (BOX_RADIUS <= sx < EXPECT_WIDTH - BOX_RADIUS
                and BOX_RADIUS <= sy < EXPECT_HEIGHT - BOX_RADIUS):
            fail("%s 的采样点 (%d,%d) 跑出画面，这张图什么都没采到" % (label, round(sx), round(sy)))

    means = {}
    for key, array in arrays.items():
        means[key] = {label: sample_mean(array, boxes[label][0], boxes[label][1])
                      for label in ("A", "B", "C", "D")}
        pretty = ", ".join("%s=(%3.0f,%3.0f,%3.0f)" % (label, *means[key][label])
                           for label in ("A", "B", "C", "D"))
        print("  %-8s %s" % (key, pretty))

    def readings(frame: str):
        got = means[frame]
        return {
            "AB": color_distance(got["A"], got["B"]),
            "AC": color_distance(got["A"], got["C"]),
            "AD": color_distance(got["A"], got["D"]),
            "CD": color_distance(got["C"], got["D"]),
        }

    def alliance_judgement(frame: str):
        """联盟图层的四条判据：A=B 同色、A 与 C/D 异色、C/D 自己没被换色。返回 (ok, 文本)。"""
        values = readings(frame)
        same_ok = values["AB"] <= SAME_MAX
        diff_ac = values["AC"] >= DIFF_MIN
        diff_ad = values["AD"] >= DIFF_MIN
        text = "A-B=%6.1f（同色需 ≤ %d）%s  A-C=%6.1f A-D=%6.1f（异色需 ≥ %d）%s%s" % (
            values["AB"], SAME_MAX, "PASS" if same_ok else "FAIL",
            values["AC"], values["AD"], DIFF_MIN,
            "PASS" if diff_ac else "FAIL", "PASS" if diff_ad else "FAIL")
        return same_ok and diff_ac and diff_ad, text

    def frame_shift(frame: str, label: str):
        """相对默认帧的位移（= 换色量）：世界冻结时地形差异被抵消，剩下的就是图层换色。"""
        return color_distance(means[frame][label], means["default"][label])

    problems = []
    log_detail = []
    log_found = {}
    print()
    print("== 判据 0：图层诊断行（读客户端日志，不读像素） ==")
    if not args.log:
        problems.append("没给 --log：读不到 `[map-layer]` 诊断行，图层选择无法对账")
        print("  【红】没有 --log")
    else:
        log_found = parse_layer_lines(args.log)
        log_problems, log_detail = log_judgement(log_found, polities)
        for line in log_detail:
            print("  " + line)
        for problem in log_problems:
            print("  【红】" + problem)
        problems.extend(log_problems)
        if not log_problems:
            print("  诊断行判据全过")

    print("== 判据 1/2：联盟图层（02-alliance.png） ==")
    ok, text = alliance_judgement("alliance")
    print("  " + text)
    if not ok:
        problems.append("联盟图层：A/B 没有同色，或 A 与 C/D 没区分开")

    values = readings("alliance")
    print("== 判据 3：联盟图层里两个没入盟的国仍是自己的色（C-D ≥ %d） ==" % DIFF_MIN)
    print("  C-D=%6.1f %s" % (values["CD"], "PASS" if values["CD"] >= DIFF_MIN else "FAIL"))
    if values["CD"] < DIFF_MIN:
        problems.append("联盟图层把两个没入盟的国涂成了同色（C-D 太近）")

    # 判据 2b：换色到底落在谁身上。A、B 必须都真的被涂成联盟色（位移大），
    # C、D 必须一点没动（位移≈0）。世界冻结 ⇒ 这个位移里没有地形噪声，
    # 因此它也顺带证明「采样框确实压在各自疆域上」：框若压错格子，位移会对不上。
    shift_a_all = frame_shift("alliance", "A")
    shift_b_all = frame_shift("alliance", "B")
    shift_c_all = frame_shift("alliance", "C")
    shift_d_all = frame_shift("alliance", "D")
    repainted = (shift_a_all >= REPAINT_MIN and shift_b_all >= REPAINT_MIN
                 and shift_c_all <= UNTOUCHED_MAX and shift_d_all <= UNTOUCHED_MAX)
    print("== 判据 2b：联盟图层只重涂 A、B（位移 ≥ %d），C、D 不动（≤ %d） ==" % (REPAINT_MIN,
                                                                              UNTOUCHED_MAX))
    print("  A 位移=%6.1f  B 位移=%6.1f  C 位移=%6.1f  D 位移=%6.1f  %s" % (
        shift_a_all, shift_b_all, shift_c_all, shift_d_all, "PASS" if repainted else "FAIL"))
    if not repainted:
        problems.append("联盟图层换色的落点不对：A、B 应当被重涂而 C、D 不该变"
                        "（采样框压错格子，或该换的没换）")

    print("== 判据 4/5：战争图层（03-war.png） ==")
    war = readings("war")
    c_shift = frame_shift("war", "C")
    d_shift = frame_shift("war", "D")
    print("  C-D=%6.1f（交战两侧需 ≥ %d）%s" % (war["CD"], DIFF_MIN,
                                              "PASS" if war["CD"] >= DIFF_MIN else "FAIL"))
    print("  C 相对默认帧变了 %6.1f、D 变了 %6.1f（需 ≥ %d）%s" % (
        c_shift, d_shift, REPAINT_MIN,
        "PASS" if (c_shift >= REPAINT_MIN and d_shift >= REPAINT_MIN) else "FAIL"))
    if war["CD"] < DIFF_MIN:
        problems.append("战争图层里交战两方没有分开（看不出谁在打谁）")
    if c_shift < REPAINT_MIN or d_shift < REPAINT_MIN:
        problems.append("战争图层没真的换色（C/D 相对默认帧没变）")

    # 联盟 / 战争两套图层不许互相污染：战争帧里 C 的颜色不该等于联盟帧里 A/B 的颜色
    cross = color_distance(means["war"]["C"], means["alliance"]["A"])
    print("== 判据 6：战争色不等于联盟色（战争帧 C vs 联盟帧 A ≥ %d） ==" % DIFF_MIN)
    print("  差值 %6.1f %s" % (cross, "PASS" if cross >= DIFF_MIN else "FAIL"))
    if cross < DIFF_MIN:
        problems.append("战争图层的颜色和联盟图层撞了（两套图层互相污染）")

    # 对照：把默认帧（= 改前产物）喂给联盟判据，必须判红
    print()
    print("== 对照（改前产物）：把 01-default.png 当联盟图层喂进去，必须判红 ==")
    control_ok, control_text = alliance_judgement("default")
    print("  " + control_text)
    if control_ok:
        problems.append("对照没判红：只有王国色的帧居然通过了联盟判据 —— 判据没在测东西，"
                        "或者采样点根本没落在各自疆域上")
    else:
        print("  对照判红（符合预期：改前只有王国色，A、B 本来就不同色）")
    control_verdict = "GREEN" if control_ok else "RED"
    print("  control_verdict=%s（期望 RED）" % control_verdict)

    readings_out = {
        "boxes": {label: [round(boxes[label][0], 2), round(boxes[label][1], 2)]
                  for label in boxes},
        "means": {key: {label: [round(float(v), 2) for v in means[key][label]]
                        for label in means[key]} for key in means},
        "readings": {key: readings(key) for key in FRAMES},
        "c_shift_war": round(c_shift, 2),
        "d_shift_war": round(d_shift, 2),
        "a_shift_alliance": round(shift_a_all, 2),
        "b_shift_alliance": round(shift_b_all, 2),
        "c_shift_alliance": round(shift_c_all, 2),
        "d_shift_alliance": round(shift_d_all, 2),
        "cross_war_alliance": round(cross, 2),
        "log_detail": log_detail,
        "log_found": {mode: lines["colors"] for mode, lines in log_found.items()},
        "control_verdict": control_verdict,
        "thresholds": {"SAME_MAX": SAME_MAX, "DIFF_MIN": DIFF_MIN, "BOX_RADIUS": BOX_RADIUS,
                       "REPAINT_MIN": REPAINT_MIN, "UNTOUCHED_MAX": UNTOUCHED_MAX},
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