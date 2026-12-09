#!/usr/bin/env python3
"""Item 175 判据：名牌层是否真的被所有 AUI 面板压住（云端截图差分）。

被测的是什么：名牌的**文字/图标**画在 GUI 层（`NameplateOverlay`），AUI 面板在
`RenderGuiEvent.Post` 的自家 pass 里画，两者在同一个 GUI 坐标系里按 z 排。
名牌原来注册在最上层（z ≈ 200×(层数-1)），压在半透明的事件日志面板上，第 0/1 行正文被搅乱。

五张图（同一机位、冻结时间天气、只切 `/worldbox ui labels|hud`）：
  A  item175-on.png            牌压面板 + 名牌开
  A2 item175-on-dup.png        同 A，隔几秒连拍 → 量同状态噪声
  B  item175-on-off.png        牌压面板 + 名牌关
  C  item175-nopanel.png       同机位面板关 + 名牌开
  D  item175-nopanel-off.png   同机位面板关 + 名牌关
另外一对（原机位、面板开）：
  E  item175-wide.png          名牌开
  F  item175-wide-off.png      名牌关

判据：
  1. `#eventlog` 矩形仍是 x≈6 / 176×106，且调机位结论里的面板矩形与当轮 RECT 一致；
  2. 调机位结论：有一块牌**整块**落在面板矩形内（否则下面的差分断言是空转）；
  3. A vs B 在**面板矩形内**的最大通道差 ≤ 面板自身透光上限 —— 面板背景是
     rgba(9,12,20,0.74)（hud.css），名牌压在下面时白字只剩 26% 会透出来（≈64 灰阶），
     而名牌画在面板**上面**时差 ≈200。所以断言「≤ 上限」，不断言「恰为 0」；
  4. C vs D 在面板矩形内要有足够强差像素 —— 证明那块牌确实在那儿（不是牌根本没画）；
  5. E vs F 在面板矩形**外**仍有足够强差像素，且至少一个连通块整块落在面板矩形之外
     —— 证明没有一刀切把名牌全藏了。原机位全景拍这一对：调机位可能把别的牌转出屏幕，
     拿它量「面板外的牌」不牢。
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

# 名牌压在 74% 不透明的面板下面时，白字 255 的残留 ≈ 246×0.26 ≈ 64 灰阶；
# 名牌画在面板上面时差 ≈200（bug 态）。110 卡在两者中间，给反锯齿和半透明白边留余量。
GHOST_MAX = 110
GHOST_NOISE_MULT = 1.5
GHOST_CEIL = 150
NOISE_QUIET = 40
STRONG = 40
MIN_INSIDE = 200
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


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--rects", required=True, type=Path, help="当轮 #eventlog RECT 文本（g1.txt）")
    parser.add_argument("--aim", required=True, type=Path, help="调机位结论 JSON")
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
    if abs(panel[2] - eventlog_gate.LOG_WIDTH) > eventlog_gate.SIZE_DELTA:
        problems.append(f"#eventlog 宽 {panel[2]}，应 {eventlog_gate.LOG_WIDTH}")
    if abs(panel[3] - eventlog_gate.LOG_HEIGHT) > eventlog_gate.SIZE_DELTA:
        problems.append(f"#eventlog 高 {panel[3]}，应 {eventlog_gate.LOG_HEIGHT}")

    if not args.aim.is_file():
        problems.append(f"缺少调机位结论 {args.aim} —— 场景的层级取证没跑")
        return report()
    aim = json.loads(args.aim.read_text(encoding="utf-8"))
    plate = aim["plate"]
    print(f"调机位：牌 #{plate['index']}{plate['kind']} {plate['left']}/{plate['top']} "
          f"{plate['w']}x{plate['h']} 整块在面板内={aim['plate_inside_panel']} "
          f"机位 {aim['cam']} yaw={aim['yaw']:.2f} pitch={aim['pitch']:.2f}")
    if not aim.get("plate_inside_panel"):
        problems.append("调机位没把整块牌挪进面板矩形 —— 差分取证无效")
    aim_panel = tuple(float(aim["panel"][k]) for k in ("x", "y", "w", "h"))
    if max(abs(aim_panel[i] - panel[i]) for i in range(4)) > 1.0:
        problems.append(f"调机位时的面板矩形 {aim_panel} 与当轮 RECT {panel} 不一致（取证状态漂了）")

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
        problems.append("五张图尺寸不一致：" + str({tag: (w, h) for tag, (w, h, _) in images.items()}))
        return report()

    width, height, a = images["A"]
    box = dev_box(panel, block.pixel_scale, width, height)
    print(f"面板设备矩形 {box}（图 {width}x{height}，缩放 {block.pixel_scale}）")

    noise_in, noise_strong, _, _, _ = diff_frame(a, images["A2"][2], width, box, keep_mask=False)
    inside_worst, inside_strong, _, _, _ = diff_frame(a, images["B"][2], width, box, keep_mask=False)
    paneloff_worst, paneloff_strong, _, _, _ = diff_frame(
        images["C"][2], images["D"][2], width, box, keep_mask=False
    )
    outside_worst, outside_strong, _, _, outside_mask = diff_frame(
        images["E"][2], images["F"][2], width, box, keep_mask=True
    )

    limit = GHOST_MAX if noise_in <= NOISE_QUIET else min(GHOST_CEIL, int(noise_in * GHOST_NOISE_MULT))
    print(f"同状态噪声：面板内最大差 {noise_in}（强差 {noise_strong} 像素）→ 透光上限取 {limit}")
    print(f"压面板 A/B：面板内最大差 {inside_worst}、强差 {inside_strong}")
    print(f"面板关 C/D：面板内最大差 {paneloff_worst}、强差 {paneloff_strong}")
    print(f"全景 E/F：面板外最大差 {outside_worst}、强差 {outside_strong}")

    if inside_worst > limit:
        problems.append(
            f"面板矩形内还有没被面板衰减的名牌像素：最大通道差 {inside_worst} > 透光上限 {limit}"
            f"（名牌画在面板上面了；74% 不透明面板压住的白字残留应 ≤64 灰阶）"
        )
    if paneloff_strong < MIN_INSIDE:
        problems.append(f"面板关掉时面板矩形内强差像素只有 {paneloff_strong}（< {MIN_INSIDE}）"
                        f"—— 那块牌根本没画，A/B 差分说明不了层级")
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
