#!/usr/bin/env python3
"""Item 175 判据：事件日志换行 / 左锚点 / 金色动词（云端中英各跑一次）。

**2026-12-09 起锚点换到「城市信息下面」**（主人看图拍板，覆盖 item 175 阶段二的
「固定 176×106 + 左侧正中」）：`#panel` 顶边统一 26，日志顶边 = 面板底 + 4 =
26 + 档位高 + 4；日志宽高重新走 OverlayBudget 的 RAIL 形态，所以两组窗口的尺寸
**不再相同**（旧的「两组 x/宽/高一致」断言在本条之后会假红，已按档位改写）：

  g1 854×480@gui2 → GUI 视口 427×240（小视口）→ rail-narrow 140×44，顶边 74
  g2 1536×864@gui3 → GUI 视口 512×288（小视口）→ rail-compact 176×73，顶边 103

判据（两组各按自己的档位查）：
  1. 窗口真是这一组的窗口 → fml.toml 的 earlyWindowWidth/Height 生效了。
  2. `#eventlog` 左锚点 x = 6（±2）、宽高 = 本组档位（±2）、顶边 = 26 + 高 + 4（±2）。
  3. RECT-BEGIN 的 `lang=` 等于本轮的 options.txt → 证明这一轮真的跑在目标语言。
  4. 至少 3 行 `wb-log-row` → Java 的 EventLogPanel 保底 MIN_ROWS=3。窄档 44px 装不下
     「标题 + 3 行」，第 3 行由 overflow-y:hidden 裁在框内（像素上看不到，但布局盒在框外，
     见第 6 条）。框下带的像素判据在 G-WBOV-07 / G-EA 里跑，本判据只查布局盒。
  5. 长句换行：至少一行包围盒高 ≥ 13（两行文字），不是单行裁掉。
  6. 行不许画到框外：每行都从框内开始（y ≥ 框顶−1）；**最多 1 行**可以超出框底，且超出量
     ≤ 一个行高（13）—— 那正是第 4 条保底的第 3 行。多行超出或超出过多都判红。
  7. 日志框裁片里出现金色像素（≈ #ffd24a）→ §6/§r 段真的渲染成金色。
     软件渲染（llvmpipe）下字形有抗锯齿，因此按容差匹配并要求至少 8 个像素。

只读 RECT 切片与 PNG，不打印图片内容。退出码非 0 = 判据红。
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(REPO / "ci" / "visual"))

import png_stats  # noqa: E402  （复用 PNG 解码器，云端不装第三方包）

BEGIN_RE = re.compile(
    r"RECT-BEGIN guiScale=(\d+) window=(\d+)x(\d+) gui=(\d+)x(\d+)(?: lang=(\S+))?"
)
RECT_RE = re.compile(
    r"RECT doc=(\S+) el=(\S+) x=(-?[\d.]+) y=(-?[\d.]+) w=([\d.]+) h=([\d.]+)"
)

LOG_LEFT = 6.0
LOG_LEFT_DELTA = 2.0
SIZE_DELTA = 2.0
# 日志顶边 = 面板顶 26 + 本档位高 + 缝 4（hud.css 的 .wb-log: top:calc(30px + --wb-ov-h)）
TOP_BASE = 26.0
TOP_GAP = 4.0
MIN_ROWS = 3
WRAP_ROW_HEIGHT = 13.0
# 保底第 3 行允许超出一个行高，且只允许 1 行超出
MAX_ROWS_BELOW = 1
ROW_OVERFLOW_LIMIT = 13.0
GOLD = (255, 210, 74)
GOLD_DELTA = 30
GOLD_MIN_PIXELS = 8

# 两组窗口 → 本组预算落点（OverlayBudget.Kind.RAIL 的小视口形态表）。
TIERS = {
    "g1": {"window": (854, 480), "gui": (427, 240), "form": "rail-narrow", "w": 140.0, "h": 44.0},
    "g2": {"window": (1536, 864), "gui": (512, 288), "form": "rail-compact", "w": 176.0, "h": 73.0},
}


class Block:
    def __init__(self, header: re.Match[str]) -> None:
        self.gui_scale = int(header.group(1))
        self.window_w = int(header.group(2))
        self.window_h = int(header.group(3))
        self.gui_w = int(header.group(4))
        self.gui_h = int(header.group(5))
        self.lang = header.group(6) or ""
        self.rects: dict[str, tuple[float, float, float, float]] = {}

    @property
    def pixel_scale(self) -> float:
        return self.window_w / self.gui_w if self.gui_w else self.gui_scale

    def get(self, label: str) -> tuple[float, float, float, float] | None:
        return self.rects.get(label)


def last_block(path: Path) -> Block | None:
    lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
    begin = -1
    for index, line in enumerate(lines):
        if "RECT-BEGIN" in line:
            begin = index
    if begin < 0:
        return None
    header = BEGIN_RE.search(lines[begin])
    if header is None:
        return None
    block = Block(header)
    for line in lines[begin + 1:]:
        if "RECT-END" in line:
            break
        match = RECT_RE.search(line)
        if match is None:
            continue
        # 同一个 label 出现多次时保留第一次（探针按 根 → 行 的顺序打，只会出现一次）
        block.rects.setdefault(
            match.group(2),
            (float(match.group(3)), float(match.group(4)), float(match.group(5)), float(match.group(6))),
        )
    return block


def gold_pixels(shot: Path, block: Block, log_rect: tuple[float, float, float, float]) -> int:
    width, height, pixels = png_stats._decode_png(str(shot))
    scale = block.pixel_scale
    x0 = max(0, int(round(log_rect[0] * scale)))
    y0 = max(0, int(round(log_rect[1] * scale)))
    x1 = min(width, int(round((log_rect[0] + log_rect[2]) * scale)))
    y1 = min(height, int(round((log_rect[1] + log_rect[3]) * scale)))
    count = 0
    for y in range(y0, y1):
        row = y * width
        for x in range(x0, x1):
            r, g, b = pixels[row + x]
            if abs(r - GOLD[0]) <= GOLD_DELTA and abs(g - GOLD[1]) <= GOLD_DELTA and abs(b - GOLD[2]) <= GOLD_DELTA:
                count += 1
    return count


def fail(message: str) -> None:
    print(f"FAIL {message}")


def check_group(tag: str, block: Block | None, shot: Path, expected_lang: str) -> list[str]:
    problems: list[str] = []
    tier = TIERS[tag]
    if block is None:
        problems.append(f"{tag}: 切片里没有 RECT-BEGIN —— /worldbox ui rects 没跑到")
        return problems
    print(f"[{tag}] window={block.window_w}x{block.window_h} gui={block.gui_w}x{block.gui_h} "
          f"guiScale={block.gui_scale} lang={block.lang}")
    if expected_lang and block.lang != expected_lang:
        problems.append(f"{tag}: 客户端语言是 {block.lang or '空'}，这一轮要求 {expected_lang}")
    # 窗口不对，本组档位数字就没意义（fml.toml / options 没生效）
    want_window = tier["window"]
    if (block.window_w, block.window_h) != want_window:
        problems.append(f"{tag}: 窗口 {block.window_w}x{block.window_h} ≠ 本组 "
                        f"{want_window[0]}x{want_window[1]}（fml.toml 的 earlyWindowWidth/Height 没生效）")
    log_rect = block.get("#eventlog")
    if log_rect is None:
        problems.append(f"{tag}: 没有 #eventlog 的 RECT —— 事件日志没显示")
        return problems
    x, y, w, h = log_rect
    want_top = TOP_BASE + tier["h"] + TOP_GAP
    print(f"  #eventlog x={x} y={y} w={w} h={h}"
          f"（本组档位 {tier['form']} {tier['w']:.0f}x{tier['h']:.0f}，顶边应 {want_top:.0f}）")
    if abs(x - LOG_LEFT) > LOG_LEFT_DELTA:
        problems.append(f"{tag}: #eventlog x={x}，应贴左 {LOG_LEFT}±{LOG_LEFT_DELTA}")
    if abs(w - tier["w"]) > SIZE_DELTA:
        problems.append(f"{tag}: #eventlog 宽 {w}，本组档位 {tier['form']} 应 {tier['w']:.0f}±{SIZE_DELTA}")
    if abs(h - tier["h"]) > SIZE_DELTA:
        problems.append(f"{tag}: #eventlog 高 {h}，本组档位 {tier['form']} 应 {tier['h']:.0f}±{SIZE_DELTA}")
    if abs(y - want_top) > SIZE_DELTA:
        problems.append(f"{tag}: #eventlog 顶边 {y}，应 = {TOP_BASE:.0f} + 档位高 {tier['h']:.0f} + "
                        f"{TOP_GAP:.0f} = {want_top:.0f}±{SIZE_DELTA}（城市信息下面的顺延位置）")

    rows = [(label, rect) for label, rect in block.rects.items()
            if label.startswith("wb-log-row") and rect[3] > 0.5]
    rows.sort(key=lambda item: item[1][1])
    if len(rows) < MIN_ROWS:
        problems.append(f"{tag}: 只探到 {len(rows)} 行日志（至少 {MIN_ROWS} 行）")
    tallest = max((rect[3] for _, rect in rows), default=0.0)
    print(f"  行数={len(rows)} 最高行={tallest}")
    if rows and tallest < WRAP_ROW_HEIGHT:
        problems.append(f"{tag}: 最高的一行只有 {tallest}px（< {WRAP_ROW_HEIGHT}）——长句没换行/被裁成单行")
    below: list[str] = []
    spill_limit = y + h + 2 + ROW_OVERFLOW_LIMIT
    for label, (rx, ry, rw, rh) in rows:
        if ry < y - 1:
            problems.append(f"{tag}: {label} 从框上方开始 y={ry}（框 y={y}）")
        if ry + rh > y + h + 2:
            below.append(label)
            if ry + rh > spill_limit:
                problems.append(f"{tag}: {label} 超出框底太多（底 {ry + rh:.1f} > {spill_limit:.1f}，"
                                f"框底 {y + h:.1f} + 一个行高 {ROW_OVERFLOW_LIMIT:.0f}）")
    if len(below) > MAX_ROWS_BELOW:
        problems.append(f"{tag}: {len(below)} 行超出框底（最多允许保底的第 {MIN_ROWS} 行超出一行高）："
                        f"{', '.join(below)}")
    elif below:
        print(f"  超出框底的布局行 {len(below)} 行（保底 {MIN_ROWS} 行，被 overflow 裁在框内）：{below[0]}")
    if shot.is_file():
        gold = gold_pixels(shot, block, log_rect)
        print(f"  金色像素={gold}（{shot.name}）")
        if gold < GOLD_MIN_PIXELS:
            problems.append(f"{tag}: 日志框里金色像素只有 {gold}（< {GOLD_MIN_PIXELS}）——§6/§r 没渲染成金色")
    else:
        problems.append(f"{tag}: 找不到截图 {shot}")
    return problems


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--rect-dir", required=True, type=Path)
    parser.add_argument("--shots", required=True, type=Path)
    parser.add_argument("--lang", default="")
    args = parser.parse_args()

    problems: list[str] = []
    blocks: dict[str, Block | None] = {}
    for tag in ("g1", "g2"):
        blocks[tag] = last_block(args.rect_dir / f"{tag}.txt")
        problems.extend(check_group(tag, blocks[tag], args.shots / f"eventlog-{tag}.png", args.lang))

    # 两组各按自己的档位查过了；这里只把读数并排打出来，方便人对一眼
    summary = []
    for tag in ("g1", "g2"):
        rect = blocks[tag].get("#eventlog") if blocks[tag] is not None else None
        if rect:
            summary.append(f"{tag} {TIERS[tag]['form']} x={rect[0]} y={rect[1]} w={rect[2]} h={rect[3]}")
    if summary:
        print("两组读数：" + "；".join(summary))

    print(f"verdict={len(problems) == 0}")
    for problem in problems:
        fail(problem)
    return 0 if not problems else 1


if __name__ == "__main__":
    raise SystemExit(main())