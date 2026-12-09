#!/usr/bin/env python
"""item 188：读一张「名牌开 / 名牌关」同机位差分图，量出头像 / 皇冠角标 / 军旗 / 淡出读数。

认牌口径完全复用 `tools/item184_plate_readings.py`（同差分阈值、同尺寸区间、同单行 /
王国色文字判据），在此基础上补四类新图元的读数：

* **头像区**（牌面像素 x∈[4,22]、纵向居中 18 格，`NameplateLayout.AVATAR_*`）：
  - `left_colors`：框内（只算差分掩膜里的像素）量化色桶数。纯王国色纹章盘 2~4 桶，
    玩家皮肤头 >= 6 桶（18 张官方默认皮的脸都是 6~12 桶）。
  - `white_px`：三通道都 >= 235 的像素数。18 张官方默认皮的脸都有白眼白 (255,255,255)，
    而王国色纹章盘 / 王冠图标 / 军旗图标里一个近白都没有 —— 这是「纹章盘换成了皮肤头」
    最硬的判据，且不依赖王国色是什么颜色。
  - `skin_px`：皮肤色像素（r>=110、r>g>=b、r-b>=35）。18 张默认皮里 17 张命中，
    唯一例外是深肤色的 makena，所以只当读数、不当判据。
* **皇冠角标区**（头像右上角 8×8 牌面像素）：`gold_corner_px` = 金色像素
  （r>=200、g>=150、b<=140；`icons/crown.png` 主色 255/204/77）。
* **军旗区**（头像右边缘往右，牌面像素 x∈[24,36]、纵向居中 12 格）：
  `flag_red_px`（r>=150、r-g>=60、b<=130；`icons/army.png` 主色 221/46/68）、
  `flag_pole_px`（灰蓝旗杆：|r-g|<=45、b>=g、80<=r<=175）。牌身是王国色 ×0.25
  （每通道 <= 63），亮度门槛把牌身本身排除在外；军牌的文字从 38 牌面像素才起，
  所以这条竖带里除了军旗不会有字。
* **`fade_cover`**：整块牌的有效不透明度（0~1），用**回归斜率**估，不被背景亮度污染。
  合成公式 `on = a·C + (1−a)·off`（C = 牌面自身颜色，a = 整牌 alpha）对 `off` 求斜率
  就是 `1−a`，所以 `cover = clamp(1 − slope, 0, 1)`。牌身是同一个王国色压暗后的常数，
  C 不随像素变，斜率估得住；`off`（地形/天空亮度）逐帧不同也照样成立 —— 这是必须的，
  因为 `contrast` / `fade_mean` 那类绝对差量会被背景亮度带偏（真机上 01-near 89 → 03-mid 52
  → 04-far 75 反弹：远景天光比近景地面亮得多）。
  只取牌面矩形**内部**（上下各切 15%、右端切掉 15% 尖端外接边形的空白）避开边角。读数口径：
  `fade_cover` 改前恒 ≈ 1.0（不做淡化），改后应随距离单调下降（near ≈ 1.0、far ≈ 0.3~0.5）。
* `contrast` / `fade_mean`：绝对差量，只作辅助读数（见上，会被背景亮度带偏，别当判据）。

牌面像素 → 设备像素只用「牌高 = 20 个牌面像素（`NameplateLayout.PLATE_HEIGHT_PIXELS`）」
一条换算：`u = h / 20`。透视段牌子是等角尺寸（1 < 距离 < 256 格时牌高恒 ≈25 设备像素，
见 `NameplateLayout.worldPerPixel` 的距离夹取），所以读数与机位远近无关。

用法：
    python tools/item188_plate_readings.py <名牌开.png> --off <名牌关.png>
        [--json] [--require] [--require-line] [--require-kingdom]
        [--require-avatar | --require-no-avatar] [--require-crown] [--require-flag]
        [--box x,y,w,h] [--gui-scale N] [--zoom-out <输出.png>] [--zoom 4]

`--box` 里的矩形是**诊断行打出来的 GUI 像素**，截图是设备像素：诊断行同时给了
`GUI×N`，用 `--gui-scale N` 让它乘 N 换算（不传就当 N=1）。
退出码：0 = 通过；1 = 缺图 / 尺寸不一致；3 = 没认到牌；4 = 不是单行；5 = 文字非王国色；
        6 = 头像区不是皮肤头；7 = 皇冠角标不在头像右上角；8 = 军旗区没有军旗；
        9 = 普通城却戴了皮肤头。
"""

from __future__ import annotations

import argparse
import json
import os
import sys

# 本机 Git Bash 的 stdout 是 GBK：云端 UTF-8 无碍，本机直接 print 会撞 UnicodeEncodeError。
try:
    sys.stdout.reconfigure(errors="replace")
    sys.stderr.reconfigure(errors="replace")
except (AttributeError, ValueError):
    pass

import numpy as np
from PIL import Image

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import item184_plate_readings as base  # noqa: E402  （认牌口径单一来源）

# ---------------------------------------------------------------- 牌面像素几何（与 Java 常量同名同值）
PLATE_H_PX = 20.0            # NameplateLayout.PLATE_HEIGHT_PIXELS
AVATAR_X_PX = 4.0            # NameplateLayout.AVATAR_X_PIXELS
AVATAR_SIZE_PX = 18.0        # NameplateLayout.AVATAR_SIZE_PIXELS
CROWN_BADGE_PX = 6.0         # NameplateLayout.CROWN_BADGE_PIXELS
FLAG_X_PX = 24.0             # NameplateLayout.ARMY_FLAG_X_PIXELS
FLAG_SIZE_PX = 12.0          # NameplateLayout.ARMY_FLAG_PIXELS

QUANT = 32
WHITE_MIN = 235              # 眼白：三通道都 >= 235
SKIN_MIN_R = 110             # 皮肤色：r>=110、r>g>=b、r-b>=35
GOLD_MIN_R, GOLD_MIN_G, GOLD_MAX_B = 200, 150, 140
RED_MIN_R, RED_MIN_RG, RED_MAX_B = 150, 60, 130
POLE_MIN_R, POLE_MAX_R, POLE_MAX_RG = 80, 175, 45

# 判红绿门槛（改前跑一遍量出来再钉死；见 docs/reports/item188-nameplate-avatar-and-fade.md）
AVATAR_WHITE_MIN = 4         # 头像区近白像素（2/64 的脸面积在 25 设备像素高时 ≈16 像素）——头像的硬判据
AVATAR_COLORS_MIN = 5        # 头像区量化色桶数（纹章盘 2~4，皮肤头 6~12）——只报警不判红
AVATAR_COLORS_MAX = 4        # 反向读数参考（普通城纹章盘的色桶上限）
CROWN_GOLD_MIN = 3           # 皇冠角标金色像素
FLAG_RED_MIN = 3             # 军旗红像素
FLAG_POLE_MIN = 2            # 旗杆灰蓝像素


def buckets(pixels: np.ndarray) -> int:
    """量化色桶数（QUANT 为一格）。"""
    if pixels.size == 0:
        return 0
    grouped = np.unique(pixels.reshape(-1, 3) // QUANT, axis=0)
    return int(grouped.shape[0])


def region(rgb: np.ndarray, mask: np.ndarray, box, clip: np.ndarray):
    """切一个（可能越界的）框，返回框内落在差分掩膜里的像素。"""
    x0, y0, x1, y1 = box
    height, width = mask.shape
    x0 = max(0, min(width, x0))
    x1 = max(0, min(width, x1))
    y0 = max(0, min(height, y0))
    y1 = max(0, min(height, y1))
    if x1 <= x0 or y1 <= y0:
        return np.zeros((0, 3), dtype=np.int16)
    sub_rgb = rgb[y0:y1, x0:x1]
    keep = mask[y0:y1, x0:x1] & clip[y0:y1, x0:x1]
    return sub_rgb[keep]


def fade_cover(on: np.ndarray, off: np.ndarray, x0: int, y0: int, x1: int, y1: int):
    """整块牌的有效不透明度：对 `off` 回归 `on`，斜率就是 `1−a`。

    合成公式 `on = a·C + (1−a)·off` 里 `C`（牌面颜色）在同一块牌上是常数，所以把
    `on` 对 `off` 拟合直线，斜率天然等于 `1−a`，跟背景本身多亮完全无关 —— 这是
    `contrast` / `fade_mean` 做不到的（它们是绝对差量，远景天光亮就把读数顶回去）。

    只取矩形**内部**：上下各切 15%、右端切 15%（尖端外接多边形那块空白，不吃差分，
    混进来会把斜率往 0 拽）。返回 `(cover, slope, n)`，`cover` 夹在 [0,1]。
    """
    height, width = on.shape[:2]
    ix0 = max(0, min(width, x0 + int(round((x1 - x0) * 0.02))))
    ix1 = max(0, min(width, x0 + int(round((x1 - x0) * 0.85))))
    iy0 = max(0, min(height, y0 + int(round((y1 - y0) * 0.15))))
    iy1 = max(0, min(height, y0 + int(round((y1 - y0) * 0.85))))
    if ix1 <= ix0 or iy1 <= iy0:
        return None, None, 0
    a = on[iy0:iy1, ix0:ix1].reshape(-1, 3).mean(axis=1)
    b = off[iy0:iy1, ix0:ix1].reshape(-1, 3).mean(axis=1)
    n = int(a.size)
    denom = float(((b - b.mean()) ** 2).sum())
    if n < 64 or denom <= 1e-6:
        return None, None, n
    slope = float(((b - b.mean()) * (a - a.mean())).sum() / denom)
    return max(0.0, min(1.0, 1.0 - slope)), slope, n


def decor_readings(on: np.ndarray, mask: np.ndarray, box_plate):
    """按牌面像素框量一个牌的面子图元读数。box_plate = (plate 左上 x, plate 中心 y, 宽, 高)。"""
    px, py, w, h = box_plate
    u = h / PLATE_H_PX                      # 设备像素 / 牌面像素
    x0 = int(round(px))
    cy = float(py)

    def plate_box(a, b, c, d):
        return (x0 + int(round(a * u)), int(round(cy + b * u)),
                x0 + int(round(c * u)), int(round(cy + d * u)))

    clip = np.ones_like(mask)
    avatar_px = region(on, mask, plate_box(AVATAR_X_PX, -AVATAR_SIZE_PX / 2,
                                          AVATAR_X_PX + AVATAR_SIZE_PX, AVATAR_SIZE_PX / 2), clip)
    crown_px = region(on, mask, plate_box(AVATAR_X_PX + AVATAR_SIZE_PX - CROWN_BADGE_PX * 2,
                                         -AVATAR_SIZE_PX / 2,
                                         AVATAR_X_PX + AVATAR_SIZE_PX,
                                         -AVATAR_SIZE_PX / 2 + CROWN_BADGE_PX * 2), clip)
    flag_px = region(on, mask, plate_box(FLAG_X_PX, -FLAG_SIZE_PX / 2,
                                         FLAG_X_PX + FLAG_SIZE_PX, FLAG_SIZE_PX / 2), clip)

    def count(pixels, predicate):
        if pixels.shape[0] == 0:
            return 0
        r = pixels[:, 0].astype(int)
        g = pixels[:, 1].astype(int)
        b = pixels[:, 2].astype(int)
        return int(predicate(r, g, b).sum())

    white = count(avatar_px, lambda r, g, b: (r >= WHITE_MIN) & (g >= WHITE_MIN) & (b >= WHITE_MIN))
    skin = count(avatar_px, lambda r, g, b: (r >= SKIN_MIN_R) & (r > g) & (g >= b) & ((r - b) >= 35))
    gold = count(crown_px, lambda r, g, b:
                 (r >= GOLD_MIN_R) & (g >= GOLD_MIN_G) & (b <= GOLD_MAX_B))
    red = count(flag_px, lambda r, g, b:
                (r >= RED_MIN_R) & ((r - g) >= RED_MIN_RG) & (b <= RED_MAX_B))
    pole = count(flag_px, lambda r, g, b:
                 (r >= POLE_MIN_R) & (r <= POLE_MAX_R) & (np.abs(r - g) <= POLE_MAX_RG)
                 & (b >= g) & (b <= 220))
    return {
        "avatar_box": plate_box(AVATAR_X_PX, -AVATAR_SIZE_PX / 2,
                                AVATAR_X_PX + AVATAR_SIZE_PX, AVATAR_SIZE_PX / 2),
        "avatar_px": int(avatar_px.shape[0]),
        "left_colors": buckets(avatar_px),
        "white_px": white,
        "skin_px": skin,
        "gold_corner_px": gold,
        "flag_red_px": red,
        "flag_pole_px": pole,
        "u": round(u, 3),
    }


def measure_in_box(on: np.ndarray, off: np.ndarray, diff: np.ndarray, mask: np.ndarray,
                   saturation: np.ndarray, box_text: str, gui_scale: float = 1.0):
    """在诊断行给的牌面矩形里就地量那块牌。

    为什么不靠全局连通块挑：沙盘俯瞰帧里十几块牌横向排开，8 邻域连通块会**粘成一片**，
    谁是谁分不出来（item184 的正交帧也只出读数不下判据）。而诊断行已经把每块牌自己的
    设备像素矩形打出来了（`NameplateTextLayout.Entry` 的 left/top/width/height，就是
    overlay 实际画的位置），所以给了 `--box` 就以这个矩形**原样**当牌面：

    * 不用差分掩膜重新定边界 —— 远处牌子 alpha 只剩 0.25，边缘与牌身淡到与地形接近，
      按掩膜收缩会把矩形越收越小，头像/皇冠/军旗的牌面坐标跟着整体偏移；
    * 差分掩膜只用来确认「这块牌这帧真画了」（面积够不够）与算整牌对比度。

    **坐标系**：诊断行的 left/top/width/height 是 **GUI 像素**（overlay 按 GUI 比例画），
    截图是设备像素（GUI × guiScale）。给了 `--gui-scale` 就先乘它再当设备像素用，否则框
    整体缩了一个 guiScale 倍，装饰区一个像素都量不到（真机上踩过：GUI×2 时框偏移一倍）。
    """
    try:
        bx, by, bw, bh = (float(part) for part in box_text.replace(" ", "").split(","))
    except ValueError:
        print(f"【警告】--box 解析失败：{box_text}", file=sys.stderr)
        return None
    bx, by = bx * gui_scale, by * gui_scale
    bw, bh = bw * gui_scale, bh * gui_scale
    height, width = mask.shape
    x0 = max(0, min(width - 1, int(round(bx))))
    y0 = max(0, min(height - 1, int(round(by))))
    x1 = max(x0 + 1, min(width, int(round(bx + bw))))
    y1 = max(y0 + 1, min(height, int(round(by + bh))))
    if x1 <= x0 or y1 <= y0:
        return None
    blob = np.zeros_like(mask)
    blob[y0:y1, x0:x1] = mask[y0:y1, x0:x1]
    area = int(blob.sum())
    if area < base.MIN_AREA // 4:
        print(f"【警告】--box {box_text} 框里差分像素只有 {area}（< {base.MIN_AREA // 4}）："
              f"那块牌这帧可能没画，或机位没对上诊断行", file=sys.stderr)
        return None
    plate = base.measure_plate(blob, x0, y0, x1, y1, area, saturation, on)
    plate["contrast"] = round(float(diff[blob].mean()), 2)
    plate["fade_mean"] = round(float(diff[y0:y1, x0:x1].mean()), 2)
    cover, slope, _ = fade_cover(on, off, x0, y0, x1, y1)
    plate["fade_cover"] = None if cover is None else round(cover, 3)
    plate["fade_slope"] = None if slope is None else round(slope, 3)
    plate["picked_by"] = "box"
    plate.update(decor_readings(on, blob, (x0, (y0 + y1) / 2.0, x1 - x0, y1 - y0)))
    return plate


def pick_target(plates, box_text, gui_scale: float = 1.0):
    """挑「目标牌」：给了 `--box x,y,w,h` 就取中心离它最近的那块（顺序与诊断行的
    `牌面 #i` 对齐时最稳），没给就取面积最大的那块。坐标与 `measure_in_box` 同系
    （诊断行是 GUI 像素，`gui_scale` 统一乘完再比）。"""
    if not plates:
        return None
    if not box_text:
        return plates[0]
    try:
        bx, by, bw, bh = (float(part) for part in box_text.replace(" ", "").split(","))
    except ValueError:
        print(f"【警告】--box 解析失败：{box_text}，退回取面积最大的牌", file=sys.stderr)
        return plates[0]
    cx = (bx + bw / 2.0) * gui_scale
    cy = (by + bh / 2.0) * gui_scale

    def distance(plate):
        return ((plate["x"] + plate["w"] / 2.0 - cx) ** 2
                + (plate["y"] + plate["h"] / 2.0 - cy) ** 2)

    return min(plates, key=distance)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("on")
    parser.add_argument("--off", required=True)
    parser.add_argument("--json", action="store_true")
    parser.add_argument("--require", action="store_true", help="认到牌就够")
    parser.add_argument("--require-line", action="store_true", help="每块牌都要单行")
    parser.add_argument("--require-kingdom", action="store_true", help="每块牌的文字都要是王国色")
    parser.add_argument("--require-avatar", action="store_true", help="目标那块牌要戴皮肤头")
    parser.add_argument("--require-no-avatar",
                        action="store_true",
                        help="目标那块牌不能戴皮肤头（普通城保留圆形纹章）")
    parser.add_argument("--require-crown", action="store_true", help="目标那块牌要戴皇冠角标")
    parser.add_argument("--require-flag", action="store_true", help="目标那块牌头右侧要有军旗")
    parser.add_argument("--box",
                        help="按诊断行给的牌面矩形（x,y,w,h，**GUI 像素**）挑目标牌：取中心最近的一块。"
                             "不给就取面积最大的那块")
    parser.add_argument("--gui-scale", type=float, default=1.0,
                        help="诊断行里 `GUI×N` 的 N：--box 是 GUI 像素，乘它换算成设备像素（默认 1）")
    parser.add_argument("--zoom-out", help="把目标牌裁出来放大另存（放大特写）")
    parser.add_argument("--zoom", type=int, default=4, help="放大倍数（最近邻，默认 4）")
    args = parser.parse_args()

    try:
        on = base.load(args.on)
        off = base.load(args.off)
    except OSError as error:
        print(f"读图失败：{error}", file=sys.stderr)
        return 1
    if on.shape != off.shape:
        print(f"两图尺寸不一致：{on.shape} vs {off.shape}", file=sys.stderr)
        return 1

    diff = np.abs(on - off).max(axis=2)
    mask = diff > base.DIFF_THRESHOLD
    labels, count = base.components(mask)
    saturation = (on.max(axis=2) - on.min(axis=2)) >= base.SAT

    plates = []
    for index in range(1, count + 1):
        blob = labels == index
        area = int(blob.sum())
        if area < base.MIN_AREA:
            continue
        ys, xs = np.nonzero(blob)
        x0, x1 = int(xs.min()), int(xs.max()) + 1
        y0, y1 = int(ys.min()), int(ys.max()) + 1
        h = y1 - y0
        w = x1 - x0
        if not (base.W_RANGE[0] <= w <= base.W_RANGE[1]):
            continue
        if not (base.H_RANGE[0] <= h <= base.H_RANGE[1]):
            continue
        if w / max(1, h) < base.ASPECT_MIN:
            continue
        plate = base.measure_plate(blob, x0, y0, x1, y1, area, saturation, on)
        plate["contrast"] = round(float(diff[blob].mean()), 2)
        plate["fade_mean"] = round(float(diff[y0:y1, x0:x1].mean()), 2)
        plate.update(decor_readings(on, blob, (x0, (y0 + y1) / 2.0, w, h)))
        plates.append(plate)
    plates.sort(key=lambda plate: (-plate["area"], plate["y"], plate["x"]))

    one_line = all(plate["one_line"] for plate in plates) if plates else False
    kingdom = all(plate["text_is_kingdom_color"] for plate in plates) if plates else False
    target = None
    if args.box:
        target = measure_in_box(on, off, diff, mask, saturation, args.box, args.gui_scale)
    if target is None:
        target = pick_target(plates, args.box, args.gui_scale)
        if args.box and target is not None:
            target["picked_by"] = "nearest"
    top = target

    report = {
        "on": args.on,
        "off": args.off,
        "plates": plates,
        "plate_count": len(plates),
        "one_line": one_line,
        "kingdom_colored_text": kingdom,
        "top_plate": None if top is None else {
            "x": top["x"], "y": top["y"], "w": top["w"], "h": top["h"],
            "picked_by": top.get("picked_by"), "one_line": bool(top["one_line"]),
            "avatar_px": top["avatar_px"], "left_colors": top["left_colors"],
            "white_px": top["white_px"], "skin_px": top["skin_px"],
            "gold_corner_px": top["gold_corner_px"],
            "flag_red_px": top["flag_red_px"], "flag_pole_px": top["flag_pole_px"],
            "contrast": top["contrast"], "fade_mean": top.get("fade_mean"),
            "fade_cover": top.get("fade_cover"), "fade_slope": top.get("fade_slope"),
        },
    }

    if args.zoom_out and top is not None:
        pad = 6
        x0 = max(0, top["x"] - pad)
        y0 = max(0, top["y"] - pad)
        x1 = min(on.shape[1], top["x"] + top["w"] + pad)
        y1 = min(on.shape[0], top["y"] + top["h"] + pad)
        with Image.open(args.on) as image:
            crop = image.convert("RGB").crop((x0, y0, x1, y1))
            big = crop.resize((crop.width * args.zoom, crop.height * args.zoom),
                              Image.NEAREST)
            big.save(args.zoom_out)
        report["zoom_out"] = {"path": args.zoom_out, "x": x0, "y": y0,
                              "w": x1 - x0, "h": y1 - y0, "zoom": args.zoom}
        if not args.json:
            print(f"放大特写：{args.zoom_out}（裁 x{x0} y{y0} {x1 - x0}x{y1 - y0}，放大 {args.zoom} 倍）")

    if args.json:
        print(json.dumps(report, ensure_ascii=False))
    else:
        print(f"== item188 名牌读数：{len(plates)} 块牌，单行={one_line}，王国色文字={kingdom} ==")
        for plate in plates:
            mark = "  ← 目标" if plate is target else ""
            print(f"  x={plate['x']} y={plate['y']} w={plate['w']} h={plate['h']} "
                  f"面积={plate['area']} 行段={plate['line_bands']} "
                  f"文字色RGB={plate['dominant_rgb']} 字高={plate['ink_span_px']}{mark}")
            print(f"    头像区：{plate['avatar_px']} 像素 色桶={plate['left_colors']} "
                  f"近白={plate['white_px']} 皮肤色={plate['skin_px']} u={plate['u']}")
            print(f"    皇冠角：金色={plate['gold_corner_px']}　军旗带：红={plate['flag_red_px']} "
                  f"旗杆={plate['flag_pole_px']}　对比度={plate['contrast']}")
    if top is not None and top.get("picked_by") == "box" and not args.json:
        print(f"  目标牌（--box 框内就地量）：x={top['x']} y={top['y']} "
              f"w={top['w']} h={top['h']} 面积={top['area']} 行段={top['line_bands']} "
              f"文字色RGB={top['dominant_rgb']} 字高={top['ink_span_px']}")
        print(f"    头像区：{top['avatar_px']} 像素 色桶={top['left_colors']} "
              f"近白={top['white_px']} 皮肤色={top['skin_px']} u={top['u']}")
        print(f"    皇冠角：金色={top['gold_corner_px']}　军旗带：红={top['flag_red_px']} "
              f"旗杆={top['flag_pole_px']}　对比度={top['contrast']}")

    # -------------------------------------------------------------- 判红绿
    checks = []
    if args.require or args.require_line or args.require_kingdom:
        checks.append("plate")
    if args.require_line:
        checks.append("line")
    if args.require_kingdom:
        checks.append("kingdom")
    if args.require_avatar:
        checks.append("avatar")
    if args.require_no_avatar:
        checks.append("no-avatar")
    if args.require_crown:
        checks.append("crown")
    if args.require_flag:
        checks.append("flag")
    if not checks:
        return 0
    if not plates:
        print("【红】没认到名牌（尺寸区间 40~400 × 14~80 设备像素）")
        return 3
    if top is None:
        print("【红】没有目标牌可判（--box 框内没有差分像素，全局也没认到牌）")
        return 3
    if "line" in checks and not one_line:
        print("【红】有牌不是单行（饱和像素的行段数 > 1）")
        return 4
    if "kingdom" in checks and not kingdom:
        print("【红】有牌的文字不是王国色（最高占比颜色 max-min < 50）")
        return 5
    if "avatar" in checks:
        if top["left_colors"] < AVATAR_COLORS_MIN:
            print(f"【提示】头像区色桶 {top['left_colors']} < {AVATAR_COLORS_MIN}"
                  f"（纯色纹章盘通常是这个读数，但判据只认眼白，不在这里判红）")
        if top["white_px"] < AVATAR_WHITE_MIN:
            print(f"【红】目标牌的头像区没有皮肤头（近白像素 {top['white_px']} < "
                  f"{AVATAR_WHITE_MIN}；王国色纹章盘不会有眼白）")
            return 6
    if "no-avatar" in checks:
        if top["white_px"] >= AVATAR_WHITE_MIN:
            print(f"【红】目标牌戴上了皮肤头（近白 {top['white_px']} >= {AVATAR_WHITE_MIN}）；"
                  f"普通城应该只留圆形纹章")
            return 9
    if "crown" in checks and top["gold_corner_px"] < CROWN_GOLD_MIN:
        print(f"【红】皇冠角标不在头像右上角（金色像素 {top['gold_corner_px']} < {CROWN_GOLD_MIN}）")
        return 7
    if "flag" in checks:
        if top["flag_red_px"] < FLAG_RED_MIN or top["flag_pole_px"] < FLAG_POLE_MIN:
            print(f"【红】头像右边没有军旗（红 {top['flag_red_px']} < {FLAG_RED_MIN}，"
                  f"旗杆 {top['flag_pole_px']} < {FLAG_POLE_MIN}）")
            return 8
    print("【绿】" + "、".join(checks) + " 全部成立")
    return 0


if __name__ == "__main__":
    sys.exit(main())