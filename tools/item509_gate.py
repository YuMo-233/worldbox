#!/usr/bin/env python3
# Item 509 像素门禁：国土填充完整性（①）+ 边界转角衔接（②）。
#
# 度量口径（沿用 Item 166 的差分法，不猜色相）：
#   同机位「疆域开 / 关」两帧逐像素差分 = 疆域掩膜（填充 + 边界 + 角片 + 线型都在里面）。
#   「洞」= 掩膜补集里与画面边缘不连通的背景块 —— 填充被深度裁掉、边界在转角处断口，
#   在掩膜上都会落成被包围的地形色空洞。修复后几何逐格取平屋顶高度、贴在渲染顶面之上，
#   理论上不该有内部洞，阈值只留调色板吸附与抗锯齿的余量。
#
# 硬判据：
#   01 俯瞰：疆域确实画进画面（差分像素量）+ 内部洞占比 <= HOLE_SHARE_MAX_WIDE（①）
#   02 转角局部：疆域确实画进画面 + 内部洞占比 <= HOLE_SHARE_MAX_DIAG（②）
# 其余（连通块数、王国色像素）只出 READ 读数，方便对比改造前后。
import argparse
import io
import os
import sys

import numpy as np

# 复用 Item 166 门禁的成熟度量（同仓库 tools/，避免两份实现漂移）。
from territory_blocks_gate import (clean_mask, component_count, enclosed_hole_share,
                                   kingdom_mask, largest_component_share, load,
                                   nonblack_ratio)

HOLE_SHARE_MAX_WIDE = 0.08   # ① 俯瞰帧内部洞占比上限（修复后约 0，旧版双线性沉面会远超）
HOLE_SHARE_MAX_DIAG = 0.12   # ② 转角帧内部洞占比上限（画面更局部，留稍大余量）
MIN_DIFF_WIDE = 5000         # 俯瞰帧差分像素下限（疆域确实画在画面里）
MIN_DIFF_DIAG = 1500         # 转角帧差分像素下限（局部帧画面小，阈值相应低）


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", required=True, help="截图目录")
    ap.add_argument("--out", default="", help="读数输出目录（写 tsv 文本）")
    ap.add_argument("--run", default="after", choices=("after", "before"),
                    help="before=改造前那支代码，只出读数不硬判")
    args = ap.parse_args()

    before = args.run == "before"
    results: list[str] = []
    hard_fail = False

    # 世界区域判据的两个系数：底部 15% 是聊天回显 / 提示文字带，整条排除；
    # 世界区域差分至少要达到总阈值的一半，才算「疆域本尊在画面里」。
    WORLD_KEEP_ROWS = 0.85
    WORLD_DIFF_RATIO = 0.5

    def record(ok: bool, text: str, hard: bool | None = None) -> None:
        """hard=None 表示「这条对 before 也该过」；before 上放宽的判据显式传 False。"""
        enforce = (not before) if hard is None else (hard and not before)
        if enforce and not ok:
            nonlocal hard_fail
            hard_fail = True
        results.append(("PASS " if ok else "FAIL ") + text)

    def img(name: str) -> np.ndarray | None:
        path = os.path.join(args.dir, name)
        if not os.path.exists(path):
            record(False, f"缺少截图 {name}")
            return None
        return load(path)

    def pair_mask(on_name: str, off_name: str, min_diff: int, hole_max: float,
                  label: str) -> None:
        """同机位开/关帧差分取掩膜：量差分规模（硬）+ 内部洞占比（硬）+ 连通块（读数）。"""
        on = img(on_name)
        off = img(off_name)
        if on is None:
            return
        record(nonblack_ratio(on) >= 0.99,
               f"{label} 非黑比例 {nonblack_ratio(on):.4f} >= 0.99")
        if off is None:
            record(False, f"{label} 缺少对照帧 {off_name}，掩膜取不了")
            return
        diff = np.abs(on - off).mean(axis=-1) > 6.0
        mask = clean_mask(diff, 64)
        px = int(mask.sum())
        record(int(diff.sum()) > min_diff,
               f"{label} 疆域开关差分像素 {int(diff.sum())} > {min_diff}（疆域确实画在画面里）",
               hard=True)
        # 防假绿：界面开关（hud / panel / 聊天回显）也在两帧之间变，那些像素全挤在屏幕底部。
        # 只看总数的话，底部文字一变就能冒充「疆域画出来了」。所以再去掉底部聊天带单独数一遍，
        # 世界区域里必须仍有足量差分，才说明疆域本尊确实进入画面而被关掉过。
        h = diff.shape[0]
        world = diff[: int(h * WORLD_KEEP_ROWS), :]
        world_px = int(world.sum())
        record(world_px > min_diff * WORLD_DIFF_RATIO,
               f"{label} 世界区域差分像素 {world_px} > {int(min_diff * WORLD_DIFF_RATIO)}"
               f"（去掉底部 {int((1 - WORLD_KEEP_ROWS) * 100)}% 聊天带后仍要有疆域，防界面文字冒充）",
               hard=True)
        hole = enclosed_hole_share(mask)
        record(hole <= hole_max,
               f"{label} 内部洞占比 {hole:.4f} <= {hole_max}"
               "（①填充漏洞 / ②转角断口都落成被包围的地形色空洞）",
               hard=True)
        results.append(f"READ {label} 差异掩膜 {px} 像素（洗掉散点后）/ 原始 {int(diff.sum())} 像素")
        results.append(f"READ {label} 连通块 {component_count(mask)} 个 / 最大块占比 "
                       f"{largest_component_share(mask):.3f}")
        results.append(f"READ {label} 王国色像素 {int(kingdom_mask(on).sum())}")

    # ① 俯瞰帧：一整块疆域的填充完整性。
    pair_mask("01-wide-ortho.png", "01b-wide-off.png", MIN_DIFF_WIDE,
              HOLE_SHARE_MAX_WIDE, "01 俯瞰")
    # ② 转角帧：斜向边界转角局部，画面同时含转角与填充区。
    pair_mask("02-diagonal-closeup.png", "02b-diagonal-off.png", MIN_DIFF_DIAG,
              HOLE_SHARE_MAX_DIAG, "02 转角")

    summary = "\n".join(results)
    print(summary)
    if args.out:
        tag = "after" if args.run == "after" else "before"
        os.makedirs(args.out, exist_ok=True)
        io.open(os.path.join(args.out, f"item509_gate_{tag}.tsv"), "w",
                encoding="utf-8").write(summary + "\n")
    return 1 if hard_fail else 0


if __name__ == "__main__":
    sys.exit(main())