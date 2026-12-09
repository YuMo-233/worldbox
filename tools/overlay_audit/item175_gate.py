#!/usr/bin/env python3
"""Item 175 判据：名牌层是否真的被所有 AUI 面板压住（云端截图差分）。

被测的是什么：名牌的**文字/图标**画在 GUI 层（`NameplateOverlay`），AUI 面板在
`RenderGuiEvent.Post` 的自家 pass 里画，两者在同一个 GUI 坐标系里按 z 排。
名牌原来注册在最上层（z ≈ 200×(层数-1)），压在半透明的事件日志面板上，第 0/1 行正文被搅乱。

七张图（同一机位、冻结时间天气、只切 `/worldbox ui labels|hud`）：
  A  item175-on.png            牌压面板 + 名牌开
  A2 item175-on-dup.png        同 A，隔几秒连拍 → 量同状态噪声
  B  item175-on-off.png        牌压面板 + 名牌关
  C  item175-nopanel.png       名牌关           （对照底图：同一个牌面矩形里没有牌）
  D  item175-nopanel-off.png   面板关 + 名牌开   （主人要求：这张肉眼能看见一块名牌）
另外一对（原机位、面板开）：
  E  item175-wide.png          名牌开
  F  item175-wide-off.png      名牌关

**2026-12-09 改口径**：上一版把「面板矩形内」当成一个整体量差分，而调机位失败时那个矩形里
根本没有牌（相机被转到 −82° 朝天），于是量到的 63/74 是地形噪声，「面板开 200」的说法也就
站不住。现在牌面矩形来自**面板关、名牌开那一帧的当场诊断**（场景落盘的 item175-<tag>-nopanel-diag.txt），
所有差分断言都只在这个矩形里量，并且要求强差像素**集中**在牌面矩形内。

判据：
  1. `#eventlog` 矩形仍是 x≈6、宽高取本档位（item 160 后 g1 rail-narrow 140×44 /
     g2 rail-compact 176×73）；调机位结论里的面板矩形与当轮 RECT 一致；
  2. 面板关那一帧的诊断里，有一块牌**整块**落在面板矩形内（否则下面的差分是空转）；
     五张图是同一机位（面板开/关两条诊断的位置与 yaw/pitch 必须一致）；
  3. **牌真的在**：C vs D（只差 labels）在牌面矩形内最大通道差 ≥ 200、强差覆盖 ≥50% 面积，
     且牌面矩形里的亮像素（白字/金边）开≥8%、关≤3%；同一帧面板矩形内、**所有牌面矩形之外**
     几乎没有强差 —— 差分确实落在牌上，不是地形噪声。注意是「所有牌」：面板矩形里往往不止一块牌，
     只挖掉挑中那一块，其余牌会被这条例判成噪声（2026-12-09 第二次云端跑就是这么假红的）。
  4. **牌被压住**：A vs B 在牌面矩形内最大通道差 ≤ 面板自身透光上限（74% 不透明面板压住的白字
     只剩 ≈26% → ≈64 灰阶，名牌画在面板上面时 ≈200）。这条本身就是「层级对了」的直接读数，
     不再另设平均亮度判据 —— 面板正文正好压在牌面矩形上，平均亮度会被日志文字反过来抬高，
     那条判据跟产品缺陷无关，已删。
  5. E vs F 在面板矩形**外**仍有足够强差像素，且至少一个连通块整块落在面板矩形之外
     —— 证明没有一刀切把名牌全藏了。
只读 PNG 与文本，不打印图片内容；退出码非 0 = 判据红。
"""

from __future__ import annotations

import argparse
import json
import sys
from collections import deque
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(REPO / "ci" / "visual"))
sys.path.insert(0, str(REPO / "tools" / "overlay_audit"))

import png_stats  # noqa: E402
import eventlog_gate  # noqa: E402  （复用 RECT 解析与面板常量）
import item175_aim  # noqa: E402  （诊断行解析：和调机位脚本共用同一份，口径不会分叉）

# 名牌压在 74% 不透明的面板下面时，白字 255 的残留 ≈ 246×0.26 ≈ 64 灰阶；
# 名牌画在面板上面时差 ≈200（bug 态）。110 卡在两者中间，给反锯齿和半透明白边留余量。
GHOST_MAX = 110
GHOST_NOISE_MULT = 1.5
GHOST_CEIL = 150
NOISE_QUIET = 40
STRONG = 40
# 面板关时牌面矩形内的差：白字/深色牌底 对 身后的地形，实测最大通道差 200+（上一轮 E/F 全景对
# 里面板外的牌就是 219），带字的像素几乎全变。所以要求「最大 ≥200 且强差覆盖半个矩形」。
MIN_PLATE_MAX = 200
MIN_PLATE_STRONG = 0.5
# 面板矩形里所有牌面之外，强差像素不得超过「面板内牌面总面积」的 10%：差分必须落在那块牌上。
MAX_RING_RATIO = 0.10
# 「文字像素」判定：亮度 ≥ 170 的算亮。名牌是白字 + 金色描边（0xFFFFD24A，亮度 ≈ 208），
# 压在地形（草地/土路，亮度 60~150）上。面板关+名牌开那一帧的牌面矩形里必须有足够的亮像素，
# 名牌关那一帧同一块矩形里几乎不能有 —— 这正是「那块区域有/没有名牌文字」的直接读数。
BRIGHT = 170
MIN_BRIGHT_PLATE = 0.08
MAX_BRIGHT_BARE = 0.03
MIN_OUTSIDE = 400
MIN_COMPONENT = 200
SHOTS = {
    "A": "item175-on.png",
    "A2": "item175-on-dup.png",
    "B": "item175-on-off.png",
    "C": "item175-nopanel.png",
    "D": "item175-nopanel-off.png",
    "E": "item175-wide.png",
    "F": "item175-wide-off.png",
}


def dev_box(rect: tuple[float, float, float, float], scale: float, width: int, height: int):
    x0 = max(0, min(width, int(round(rect[0] * scale))))
    y0 = max(0, min(height, int(round(rect[1] * scale))))
    x1 = max(0, min(width, int(round((rect[0] + rect[2]) * scale))))
    y1 = max(0, min(height, int(round((rect[1] + rect[3]) * scale))))
    return x0, y0, x1, y1


def box_area(box) -> int:
    x0, y0, x1, y1 = box
    return max(0, x1 - x0) * max(0, y1 - y0)


def diff_stats(a, b, width: int, box, skip=None):
    """在 box 内（可挖掉若干子矩形）统计最大通道差与强差像素数 → (worst, strong, area)。"""
    x0, y0, x1, y1 = box
    holes = [h for h in (skip or ()) if h[2] > h[0] and h[3] > h[1]]
    worst = strong = area = 0
    for y in range(y0, y1):
        row = y * width
        for x in range(x0, x1):
            if any(h[0] <= x < h[2] and h[1] <= y < h[3] for h in holes):
                continue
            area += 1
            pa = a[row + x]
            pb = b[row + x]
            d = max(abs(pa[0] - pb[0]), abs(pa[1] - pb[1]), abs(pa[2] - pb[2]))
            if d > worst:
                worst = d
            if d >= STRONG:
                strong += 1
    return worst, strong, area


def bright_fraction(pixels, width: int, box, threshold: int = BRIGHT) -> float:
    """box 里够亮的像素占比。名牌=白字 + 金边（0xFFFFD24A），比草地/土路亮得多；
    名牌关掉后同一块区域只剩地形，占比会掉到接近 0。这是「那块区域有文字像素」的直接读数。"""
    x0, y0, x1, y1 = box
    bright = count = 0
    for y in range(y0, y1):
        row = y * width
        for x in range(x0, x1):
            r, g, b = pixels[row + x]
            count += 1
            if (r * 299 + g * 587 + b * 114) // 1000 >= threshold:
                bright += 1
    return bright / count if count else 0.0


def diff_frame(a, b, width: int, box, keep_mask: bool):
    """整帧差分，拆成「面板矩形内 / 外」两份统计（外加面板外的强差像素掩码）。"""
    x0, y0, x1, y1 = box
    height = len(a) // width
    inside_worst = inside_strong = outside_worst = outside_strong = 0
    mask: set[int] = set()
    for y in range(height):
        row = y * width
        in_y = y0 <= y < y1
        for x in range(width):
            pa = a[row + x]
            pb = b[row + x]
            d = max(abs(pa[0] - pb[0]), abs(pa[1] - pb[1]), abs(pa[2] - pb[2]))
            if d == 0:
                continue
            if in_y and x0 <= x < x1:
                if d > inside_worst:
                    inside_worst = d
                if d >= STRONG:
                    inside_strong += 1
            else:
                if d > outside_worst:
                    outside_worst = d
                if d >= STRONG:
                    outside_strong += 1
                    if keep_mask:
                        mask.add(row + x)
    return inside_worst, inside_strong, outside_worst, outside_strong, mask


def components(mask: set[int], width: int, box, min_pixels: int):
    """4-连通块 → [(x, y, w, h, area)]，只留「整块落在面板矩形之外」且够大的，按面积降序。"""
    x0, y0, x1, y1 = box
    seen: set[int] = set()
    found = []
    for start in mask:
        if start in seen:
            continue
        seen.add(start)
        queue = deque([start])
        area = 0
        left = right = start % width
        top = bottom = start // width
        while queue:
            cur = queue.popleft()
            area += 1
            cx, cy = cur % width, cur // width
            left = min(left, cx)
            right = max(right, cx)
            top = min(top, cy)
            bottom = max(bottom, cy)
            for nxt in (cur - 1, cur + 1, cur - width, cur + width):
                nx = nxt % width
                if abs(nx - cx) + abs(nxt // width - cy) != 1:
                    continue  # 行首/行尾别绕到隔壁行
                if nxt in mask and nxt not in seen:
                    seen.add(nxt)
                    queue.append(nxt)
        if area < min_pixels:
            continue
        if right < x0 or left >= x1 or bottom < y0 or top >= y1:
            found.append((left, top, right - left + 1, bottom - top + 1, area))
    found.sort(key=lambda item: -item[4])
    return found


def diag_state(path: Path):
    """场景落盘的那一条名牌诊断 → 相机姿态 + 牌面矩形（必须带偏航，2026-12-09 起才有）。"""
    text = path.read_text(encoding="utf-8", errors="replace")
    line = next((ln for ln in reversed(text.splitlines()) if "名牌诊断" in ln), None)
    state = item175_aim.parse(line)
    if state is None:
        raise SystemExit(f"{path} 里没有可解析的名牌诊断行：{(line or '空文件')[:200]}")
    if state["yaw"] is None:
        raise SystemExit(f"{path} 的诊断行没有「偏航」字段 —— 客户端 jar 是旧的，层位取证口径不成立")
    return state


def pose_close(a: dict, b: dict, pos_tol: float = 1.5, angle_tol: float = 1.0) -> bool:
    if max(abs(x - y) for x, y in zip(a["cam"], b["cam"])) > pos_tol:
        return False
    if abs(item175_aim.normalize(a["yaw"] - b["yaw"])) > angle_tol:
        return False
    return abs(a["pitch"] - b["pitch"]) <= angle_tol


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--rects", required=True, type=Path, help="当轮 #eventlog RECT 文本（g1.txt）")
    parser.add_argument("--aim", required=True, type=Path, help="调机位结论 JSON")
    parser.add_argument("--diag", required=True, type=Path, help="面板关、名牌开那一帧落盘的名牌诊断")
    parser.add_argument("--diag-on", required=True, type=Path, help="面板开、名牌开那一帧落盘的名牌诊断")
    parser.add_argument("--shots", required=True, type=Path)
    args = parser.parse_args()

    problems: list[str] = []

    def report() -> int:
        print(f"verdict={not problems}")
        for problem in problems:
            print(f"FAIL {problem}")
        return 0 if not problems else 1

    block = eventlog_gate.last_block(args.rects)
    if block is None:
        problems.append("切片里没有 RECT-BEGIN —— /worldbox ui rects 没跑到")
        return report()
    panel = block.get("#eventlog")
    if panel is None:
        problems.append("没有 #eventlog 的 RECT —— 事件日志没显示")
        return report()
    print(f"RECT window={block.window_w}x{block.window_h} gui={block.gui_w}x{block.gui_h} "
          f"guiScale={block.gui_scale}  #eventlog x={panel[0]} y={panel[1]} w={panel[2]} h={panel[3]}")
    if abs(panel[0] - eventlog_gate.LOG_LEFT) > eventlog_gate.LOG_LEFT_DELTA:
        problems.append(f"#eventlog x={panel[0]}，应贴左 {eventlog_gate.LOG_LEFT}")
    # 日志宽高自 item 160 起按档位走 OverlayBudget（g1 rail-narrow 140×44 / g2 rail-compact
    # 176×73），老的固定 LOG_WIDTH/LOG_HEIGHT 已不存在；这里按当轮 RECT 的窗口尺寸反查档位。
    tier = next((t for t in eventlog_gate.TIERS.values()
                 if (t["window"][0], t["window"][1]) == (block.window_w, block.window_h)), None)
    if tier is None:
        problems.append(
            f"窗口 {block.window_w}x{block.window_h} 在 eventlog_gate.TIERS 里没有对应档位，"
            "量不了日志框宽高")
    else:
        if abs(panel[2] - tier["w"]) > eventlog_gate.SIZE_DELTA:
            problems.append(f"#eventlog 宽 {panel[2]}，{tier['form']} 档应 {tier['w']:.0f}±{eventlog_gate.SIZE_DELTA}")
        if abs(panel[3] - tier["h"]) > eventlog_gate.SIZE_DELTA:
            problems.append(f"#eventlog 高 {panel[3]}，{tier['form']} 档应 {tier['h']:.0f}±{eventlog_gate.SIZE_DELTA}")

    # —— 牌面矩形：只认「面板关、名牌开」那一帧的当场诊断 ——
    if not args.diag.is_file():
        problems.append(f"缺少面板关状态的诊断 {args.diag} —— 场景没落盘，层位取证不成立")
        return report()
    state = diag_state(args.diag)
    print(f"面板关·牌开诊断：画 {state['drawn']} 块，机位 {state['cam']} "
          f"yaw={state['yaw']:.1f} pitch={state['pitch']:.1f}")
    inside = [p for p in state["plates"] if item175_aim.fits(p, {"x": panel[0], "y": panel[1],
                                                                "w": panel[2], "h": panel[3]})]
    if not inside:
        problems.append(
            "面板关那一帧里没有一块牌整块落在面板矩形内（牌面 "
            + item175_aim.rects_text(state["plates"]) + "）—— 下面的差分是空转"
        )
        return report()
    plate = max(inside, key=lambda p: item175_aim.inset(
        p, {"x": panel[0], "y": panel[1], "w": panel[2], "h": panel[3]}))
    print(f"牌面 #{plate['index']}{plate['kind']} GUI {plate['left']:.0f}/{plate['top']:.0f} "
          f"{plate['w']:.0f}x{plate['h']:.0f}，最近边距 "
          f"{item175_aim.inset(plate, {'x': panel[0], 'y': panel[1], 'w': panel[2], 'h': panel[3]}):.0f} GUI 像素")

    if not args.aim.is_file():
        problems.append(f"缺少调机位结论 {args.aim} —— 场景的层级取证没跑")
        return report()
    aim = json.loads(args.aim.read_text(encoding="utf-8"))
    aim_plate = aim["plate"]
    print(f"调机位：牌 #{aim_plate['index']}{aim_plate['kind']} {aim_plate['left']}/{aim_plate['top']} "
          f"{aim_plate['w']}x{aim_plate['h']} 整块在面板内={aim['plate_inside_panel']} "
          f"机位 {aim['cam']} yaw={aim['yaw']:.2f} pitch={aim['pitch']:.2f} 动相机={aim['moved']}")
    if not aim.get("plate_inside_panel"):
        problems.append("调机位没把整块牌挪进面板矩形 —— 差分取证无效")
    aim_panel = tuple(float(aim["panel"][k]) for k in ("x", "y", "w", "h"))
    if max(abs(aim_panel[i] - panel[i]) for i in range(4)) > 1.0:
        problems.append(f"调机位时的面板矩形 {aim_panel} 与当轮 RECT {panel} 不一致（取证状态漂了）")
    drift = max(abs(aim_plate[k] - plate[k]) for k in ("left", "top", "w", "h"))
    if drift > 6:
        print(f"注意：调机位那一刻的牌面与拍图时差了 {drift:.0f} GUI 像素（以拍图时诊断为准）")

    if not args.diag_on.is_file():
        problems.append(f"缺少面板开状态的诊断 {args.diag_on}")
        return report()
    state_on = diag_state(args.diag_on)
    if not pose_close(state_on, state):
        problems.append(
            "面板开/关两张不是同一机位：{},{} → {},{}".format(
                state_on["cam"], (state_on["yaw"], state_on["pitch"]),
                state["cam"], (state["yaw"], state["pitch"]))
        )
    else:
        print(f"同一机位核对：面板开 {state_on['cam']} yaw={state_on['yaw']:.1f} pitch={state_on['pitch']:.1f} "
              f"= 面板关")

    images = {}
    for tag, name in SHOTS.items():
        path = args.shots / name
        if not path.is_file():
            problems.append(f"缺少截图 {path}")
        else:
            width, height, pixels = png_stats._decode_png(str(path))
            images[tag] = (width, height, pixels)
    if len(images) != len(SHOTS):
        return report()
    if len({(w, h) for w, h, _ in images.values()}) != 1:
        problems.append("七张图尺寸不一致：" + str({tag: (w, h) for tag, (w, h, _) in images.items()}))
        return report()

    width, height, a = images["A"]
    box = dev_box(panel, block.pixel_scale, width, height)
    panel_rect = {"x": panel[0], "y": panel[1], "w": panel[2], "h": panel[3]}
    plate_box = dev_box((plate["left"], plate["top"], plate["w"], plate["h"]),
                        block.pixel_scale, width, height)
    # 面板矩形里可能有好几块牌（实测 8 块里 3 块压在面板上）：差分要给**每一块**都开洞，
    # 只挖挑中的那块会把别的牌当成噪声。
    plate_boxes = []
    for other in state["plates"]:
        other_box = dev_box((other["left"], other["top"], other["w"], other["h"]),
                            block.pixel_scale, width, height)
        if not box_area(other_box):
            continue
        if other_box[0] < box[2] and other_box[2] > box[0] and other_box[1] < box[3] and other_box[3] > box[1]:
            plate_boxes.append(other_box)
    plates_area = sum(box_area(pb) for pb in plate_boxes)
    print(f"面板设备矩形 {box}；牌面设备矩形 {plate_box}（图 {width}x{height}，缩放 {block.pixel_scale}，"
          f"牌面面积 {box_area(plate_box)} px）")
    print(f"面板矩形内一共 {len(plate_boxes)} 块牌，牌面总面积 {plates_area} px"
          f"（诊断里共 {len(state['plates'])} 块）")
    if not box_area(plate_box):
        problems.append("牌面设备矩形是空的 —— guiScale 或牌面单位对不上")
        return report()
    if not (box[0] <= plate_box[0] and box[1] <= plate_box[1]
            and plate_box[2] <= box[2] and plate_box[3] <= box[3]):
        problems.append(f"牌面设备矩形 {plate_box} 没落在面板矩形 {box} 里")

    noise_in, noise_strong, _, _, _ = diff_frame(a, images["A2"][2], width, box, keep_mask=False)
    on_worst, on_strong, _ = diff_stats(a, images["B"][2], width, plate_box)
    off_worst, off_strong, off_area = diff_stats(
        images["C"][2], images["D"][2], width, plate_box
    )
    ring_worst, ring_strong, _ = diff_stats(
        images["C"][2], images["D"][2], width, box, skip=plate_boxes
    )
    _, _, outside_worst, outside_strong, outside_mask = diff_frame(
        images["E"][2], images["F"][2], width, box, keep_mask=True
    )
    bright_plate = bright_fraction(images["D"][2], width, plate_box)
    bright_bare = bright_fraction(images["C"][2], width, plate_box)

    limit = GHOST_MAX if noise_in <= NOISE_QUIET else min(GHOST_CEIL, int(noise_in * GHOST_NOISE_MULT))
    ratio_off = off_strong / off_area if off_area else 0.0
    print(f"同状态噪声：面板内最大差 {noise_in}（强差 {noise_strong} 像素）→ 透光上限取 {limit}")
    print(f"面板关 C/D 牌面矩形内：最大通道差 {off_worst}、强差 {off_strong}/{off_area} 像素"
          f"（{ratio_off * 100:.0f}%）")
    print(f"面板关 C/D 面板矩形内·所有牌面之外：最大通道差 {ring_worst}、强差 {ring_strong} 像素"
          f"（上限 {MAX_RING_RATIO * 100:.0f}% × 牌面总面积 = {plates_area * MAX_RING_RATIO:.0f}）")
    print(f"压面板 A/B 牌面矩形内：最大通道差 {on_worst}、强差 {on_strong} 像素（透光上限 {limit}）")
    print(f"文字像素：牌面矩形里 名牌开 {bright_plate * 100:.1f}% vs 名牌关 {bright_bare * 100:.1f}%"
          f"（亮度≥{BRIGHT}；要求 开≥{MIN_BRIGHT_PLATE * 100:.0f}%、关≤{MAX_BRIGHT_BARE * 100:.0f}%）")
    print(f"全景 E/F：面板外最大差 {outside_worst}、强差 {outside_strong}")

    if off_worst < MIN_PLATE_MAX:
        problems.append(
            f"面板关时牌面矩形内最大通道差只有 {off_worst}（< {MIN_PLATE_MAX}）"
            f"—— 那块牌没画在判定位置，C/D 差分量到的不是牌"
        )
    if ratio_off < MIN_PLATE_STRONG:
        problems.append(f"牌面矩形里强差像素只占 {ratio_off * 100:.0f}%（< {MIN_PLATE_STRONG * 100:.0f}%）"
                        f"—— 只有零星像素在变，不像整块牌")
    if ring_strong > plates_area * MAX_RING_RATIO:
        problems.append(f"面板矩形内、所有牌面之外还有 {ring_strong} 个强差像素"
                        f"（> 面板内牌面总面积的 {MAX_RING_RATIO * 100:.0f}%）—— 差分没落在牌上")
    if bright_plate < MIN_BRIGHT_PLATE:
        problems.append(f"面板关+名牌开那一帧，牌面矩形里只有 {bright_plate * 100:.1f}% 的亮像素"
                        f"（< {MIN_BRIGHT_PLATE * 100:.0f}%）—— 那块区域没有名牌文字")
    if bright_bare > MAX_BRIGHT_BARE:
        problems.append(f"名牌关那一帧，同一个牌面矩形里还有 {bright_bare * 100:.1f}% 的亮像素"
                        f"（> {MAX_BRIGHT_BARE * 100:.0f}%）—— 对照底图不干净")
    if on_worst > limit:
        problems.append(
            f"面板压着牌的那一帧里，牌面矩形内还有没被衰减的名牌像素：最大通道差 {on_worst} > "
            f"透光上限 {limit}（名牌画在面板上面了；74% 不透明面板压住的白字残留应 ≤64 灰阶）"
        )
    if outside_strong < MIN_OUTSIDE:
        problems.append(f"面板外（名牌开/关）强差像素只有 {outside_strong}（< {MIN_OUTSIDE}）"
                        f"—— 名牌被一刀切藏掉了")
    boxes = components(outside_mask, width, box, MIN_COMPONENT)
    print(f"面板外连通块（≥{MIN_COMPONENT} px 且整块在面板外）：{len(boxes)} 个，最大 {boxes[0] if boxes else '无'}")
    if not boxes:
        problems.append("没有一个整块落在面板矩形之外的牌连通块 —— 证明不了「面板外的牌仍可见」")
    return report()


if __name__ == "__main__":
    raise SystemExit(main())