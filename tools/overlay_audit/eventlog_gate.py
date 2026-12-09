#!/usr/bin/env python3
"""Item 175 阶段二判据：事件日志换行 / 左锚点 / 金色动词（云端中英各跑一次）。

判据（两组窗口都查）：
  1. `#eventlog` 左锚点 x = 6（±2），宽 176（±2）、高 106（±2）；
     两组（854×480@2 与 1536×864@3）的 x/宽/高一致 → 「任意窗口尺寸都在左侧同一位置」。
  2. RECT-BEGIN 的 `lang=` 等于本轮的 options.txt → 证明这一轮真的跑在目标语言。
  3. 至少一行 `wb-log-row` 的包围盒高 ≥ 13（两行文字）→ 长句换行生效，不是单行裁掉。
  4. 所有可见行都落在日志框内（y ≥ 框顶-1，y+h ≤ 框底+2）→ 没有画到框外。
  5. 日志框裁片里出现金色像素（≈ #ffd24a）→ §6/§r 段真的渲染成金色。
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
LOG_WIDTH = 176.0
LOG_HEIGHT = 106.0
SIZE_DELTA = 2.0
MIN_ROWS = 3
WRAP_ROW_HEIGHT = 13.0
GOLD = (255, 210, 74)
GOLD_DELTA = 30
GOLD_MIN_PIXELS = 8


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
    if block is None:
        problems.append(f"{tag}: 切片里没有 RECT-BEGIN —— /worldbox ui rects 没跑到")
        return problems
    print(f"[{tag}] window={block.window_w}x{block.window_h} gui={block.gui_w}x{block.gui_h} "
          f"guiScale={block.gui_scale} lang={block.lang}")
    if expected_lang and block.lang != expected_lang:
        problems.append(f"{tag}: 客户端语言是 {block.lang or '空'}，这一轮要求 {expected_lang}")
    log_rect = block.get("#eventlog")
    if log_rect is None:
        problems.append(f"{tag}: 没有 #eventlog 的 RECT —— 事件日志没显示")
        return problems
    x, y, w, h = log_rect
    print(f"  #eventlog x={x} y={y} w={w} h={h}")
    if abs(x - LOG_LEFT) > LOG_LEFT_DELTA:
        problems.append(f"{tag}: #eventlog x={x}，应贴左 {LOG_LEFT}±{LOG_LEFT_DELTA}")
    if abs(w - LOG_WIDTH) > SIZE_DELTA:
        problems.append(f"{tag}: #eventlog 宽 {w}，应 {LOG_WIDTH}±{SIZE_DELTA}")
    if abs(h - LOG_HEIGHT) > SIZE_DELTA:
        problems.append(f"{tag}: #eventlog 高 {h}，应 {LOG_HEIGHT}±{SIZE_DELTA}")

    rows = [(label, rect) for label, rect in block.rects.items()
            if label.startswith("wb-log-row") and rect[3] > 0.5]
    rows.sort(key=lambda item: item[1][1])
    if len(rows) < MIN_ROWS:
        problems.append(f"{tag}: 只探到 {len(rows)} 行日志（至少 {MIN_ROWS} 行）")
    tallest = max((rect[3] for _, rect in rows), default=0.0)
    print(f"  行数={len(rows)} 最高行={tallest}")
    if rows and tallest < WRAP_ROW_HEIGHT:
        problems.append(f"{tag}: 最高的一行只有 {tallest}px（< {WRAP_ROW_HEIGHT}）——长句没换行/被裁成单行")
    for label, (rx, ry, rw, rh) in rows:
        if ry < y - 1 or ry + rh > y + h + 2:
            problems.append(f"{tag}: {label} 画出日志框外 y={ry} h={rh}（框 y={y} h={h}）")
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

    first, second = blocks.get("g1"), blocks.get("g2")
    if first is not None and second is not None:
        r1, r2 = first.get("#eventlog"), second.get("#eventlog")
        if r1 and r2:
            if abs(r1[0] - r2[0]) > 1.0 or abs(r1[2] - r2[2]) > SIZE_DELTA or abs(r1[3] - r2[3]) > SIZE_DELTA:
                problems.append(
                    f"两组窗口下日志框不一致：g1 x={r1[0]} w={r1[2]} h={r1[3]}，"
                    f"g2 x={r2[0]} w={r2[2]} h={r2[3]}"
                )

    print(f"verdict={len(problems) == 0}")
    for problem in problems:
        fail(problem)
    return 0 if not problems else 1


if __name__ == "__main__":
    raise SystemExit(main())
