#!/usr/bin/env python
"""item 188：核对每帧「名牌诊断」里的距离淡出读数，外加正交段不衰减这一条。

场景脚本 `ci/visual/scenario/worldbox/item188-nameplate.sh` 每拍到一帧就把当时那条诊断行
落进 `item188-diag.tsv`（两列：帧名 \\t 诊断行）。本工具逐帧：

1. 从诊断行取 `淡化 近{}格 远{}格 最低{}`（= `worldbox-common.toml` 的三个配置项读回值）、
   `本帧最虚 {}`、`本帧最近 {}格 最远 {}格`、`正交权重{}`；
2. 按 `NameplateLayout.fadeAlpha` + `viewAlpha` 的同一套公式重算「这一帧本来就该是多少」：
   `alpha(d) = fadeAlpha(d) * (1 - orthoWeight) + 1.0 * orthoWeight`；
3. 断言诊断报的 `最虚`（本帧所有牌里最小的 alpha）**恰好**等于 `alpha(最远那块)`。

像素门禁只能证明「图元画出来了」，透明度衰减得靠这条对账：它同时验证「公式进了渲染路径」
和「沙盘正交段恒 1.0」。**主人口径：沙盘（俯瞰正交）不做任何透明度衰减，alpha 恒 1.0，
过渡按相位线性混合，不许硬跳** —— `fadeAlpha * (1-w) + 1.0 * w` 就是这条过渡。

用法：
    python tools/item188_diag_readings.py --tsv build/item188-diag.tsv
        [--near 60] [--far 160] [--min-alpha 0.25] [--tolerance 0.02]
退出码：0 = 全部成立；1 = 有帧对不上；2 = tsv 读不到 / 没有可判的帧。
"""

from __future__ import annotations

import argparse
import re
import sys

# 本机 Git Bash 的 stdout 是 GBK：云端 UTF-8 无碍，本机直接 print 会撞 UnicodeEncodeError。
try:
    sys.stdout.reconfigure(errors="replace")
    sys.stderr.reconfigure(errors="replace")
except (AttributeError, ValueError):
    pass

DIAG_MARK = "名牌诊断"
FADE_RE = re.compile(
    r"淡化\s*近(-?\d+)格\s*远(-?\d+)格\s*最低([0-9.]+)，本帧最虚\s*([0-9.]+)，"
    r"本帧最近\s*(-?\d+)格\s*最远\s*(-?\d+)格")
MODE_RE = re.compile(r"模式\s*([A-Z]+)")
ORTHO_RE = re.compile(r"正交权重\s*([0-9.]+)")
DRAWN_RE = re.compile(r"本帧画\s*(\d+)\s*块")
CAPITAL_RE = re.compile(r"首都牌面\s*(\S+)")

# 帧名 → 这一帧必须成立的额外口径。`perspective` 帧统一对账「最虚 == alpha(最远)」。
RULES = {
    "01-near": {"mode": "PERSPECTIVE", "nearest_max": 60, "why": "41 格，全实"},
    "02-closeup": {"mode": "PERSPECTIVE", "nearest_max": 60, "why": "26 格，放大特写"},
    "03-mid": {"mode": "PERSPECTIVE", "nearest_max": None, "why": "139 格，中途"},
    "04-far": {"mode": "PERSPECTIVE", "nearest_max": None, "have_far_floor": True,
               "why": "265 格，压到最低 alpha"},
    "05-ortho": {"mode": "ORTHO", "alpha_one": True, "why": "沙盘俯瞰，不衰减"},
    "06-army": {"mode": "PERSPECTIVE", "nearest_max": 60, "why": "军牌怼近拍"},
    "07-normal": {"mode": "PERSPECTIVE", "nearest_max": 60, "why": "普通城，只留纹章"},
    "08-ortho-near": {"mode": "ORTHO", "alpha_one": True, "why": "沙盘俯瞰拉近，仍不衰减"},
}


def fade_alpha(distance: float, near: float, far: float, min_alpha: float) -> float:
    """与 `NameplateLayout.fadeAlpha` 同一套：near 内全实、中间线性降、far 外压到 minAlpha。"""
    if far <= near:
        return 1.0 if distance < near else min_alpha
    if distance <= near:
        return 1.0
    if distance >= far:
        return min_alpha
    ratio = (distance - near) / (far - near)
    return 1.0 - ratio * (1.0 - min_alpha)


def view_alpha(fade: float, ortho_weight: float) -> float:
    """与 `NameplateLayout.viewAlpha` 同一套：正交段恒 1.0，过渡按相位线性混合。"""
    weight = min(1.0, max(0.0, ortho_weight))
    return fade * (1.0 - weight) + weight


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--tsv", required=True, help="场景脚本落盘的 item188-diag.tsv")
    parser.add_argument("--near", type=float, default=60.0, help="配置项 nameplateFadeNearBlocks 的默认值")
    parser.add_argument("--far", type=float, default=160.0, help="配置项 nameplateFadeFarBlocks 的默认值")
    parser.add_argument("--min-alpha", type=float, default=0.25,
                        help="配置项 nameplateFadeMinAlpha 的默认值")
    parser.add_argument("--tolerance", type=float, default=0.02, help="alpha 对账容差（诊断行 2 位小数）")
    args = parser.parse_args()

    try:
        with open(args.tsv, encoding="utf-8", errors="replace") as handle:
            rows = [line.rstrip("\n").split("\t", 1) for line in handle if "\t" in line]
    except OSError as error:
        print(f"读不到 {args.tsv}：{error}", file=sys.stderr)
        return 2
    # 场景脚本落盘时剥掉了日志前缀，第二列直接从「模式 PERSPECTIVE…」开头，
    # 所以不能只认 DIAG_MARK：认标记 **或** 认「模式 X」这个诊断行必有的开头。
    rows = [(name, line) for name, line in rows if DIAG_MARK in line or MODE_RE.search(line)]
    if not rows:
        print(f"{args.tsv} 里没有名牌诊断行", file=sys.stderr)
        return 2

    code = 0
    print(f"== item188 淡出对账：{len(rows)} 帧（配置默认值 近{args.near:.0f} 远{args.far:.0f} "
          f"最低{args.min_alpha:.2f}）==")
    for name, line in rows:
        rule = RULES.get(name, {})
        fade = FADE_RE.search(line)
        mode = MODE_RE.search(line)
        ortho = ORTHO_RE.search(line)
        drawn = DRAWN_RE.search(line)
        capital = CAPITAL_RE.search(line)
        if fade is None or mode is None or ortho is None:
            print(f"  【红】{name}：诊断行缺淡出/模式/正交权重字段 —— 客户端 jar 是旧的？")
            code = 1
            continue
        near_cfg, far_cfg, min_cfg, reported, nearest, farthest = (
            float(fade.group(1)), float(fade.group(2)), float(fade.group(3)),
            float(fade.group(4)), float(fade.group(5)), float(fade.group(6)))
        weight = float(ortho.group(1))
        expected = view_alpha(fade_alpha(farthest, near_cfg, far_cfg, min_cfg), weight)
        ok = abs(expected - reported) <= args.tolerance
        line_out = (f"  {name:<14} 模式={mode.group(1):<11} 正交权重={weight:.2f} "
                    f"画={drawn.group(1) if drawn else '?':>3} 块  最近={nearest:.0f} 最远={farthest:.0f} "
                    f"最虚={reported:.2f} 应为={expected:.2f} "
                    f"配置={near_cfg:.0f}/{far_cfg:.0f}/{min_cfg:.2f} "
                    f"首都={capital.group(1) if capital else '?'}")
        problems = []
        if not ok:
            problems.append(f"最虚 {reported:.2f} != 按公式算的 {expected:.2f}")
        if abs(near_cfg - args.near) > 0.5 or abs(far_cfg - args.far) > 0.5 \
                or abs(min_cfg - args.min_alpha) > 0.005:
            problems.append(f"诊断读回的配置 {near_cfg:.0f}/{far_cfg:.0f}/{min_cfg:.2f} 与期望不一致")
        if rule.get("mode") and mode.group(1) != rule["mode"]:
            problems.append(f"模式应为 {rule['mode']}")
        if rule.get("alpha_one") and abs(reported - 1.0) > args.tolerance:
            problems.append(f"沙盘段该恒 1.00，实际 {reported:.2f}")
        nearest_max = rule.get("nearest_max")
        if nearest_max is not None and nearest > nearest_max:
            problems.append(f"最近那块牌 {nearest:.0f} 格 > {nearest_max}（机位没怼到城边）")
        if rule.get("have_far_floor"):
            # 远景帧要证的是「最远那块牌压到了最低 alpha」，不是「这一帧没有近牌」——
            # 远景机位旁边若有别的城，最近距离自然会小，那不影响淡出结论。
            if farthest < args.far:
                problems.append(f"最远那块牌 {farthest:.0f} 格 < {args.far:.0f}（没到最虚档）")
            if reported > args.min_alpha + args.tolerance:
                problems.append(f"最虚 {reported:.2f} 没压到最低 {args.min_alpha:.2f}")
        if problems:
            code = 1
            print(line_out + "  ←【红】" + "；".join(problems))
        else:
            print(line_out + "  √" + (f"（{rule['why']}）" if rule.get("why") else ""))

    names = {name for name, _ in rows}
    for required in ("01-near", "03-mid", "04-far", "05-ortho"):
        if required not in names:
            print(f"  【红】缺帧 {required}（沙盘不衰减 / 近中远三档是必须出的四组图）")
            code = 1
    print("== 淡出对账：绿 ==" if code == 0 else "== 淡出对账：红 ==")
    return code


if __name__ == "__main__":
    sys.exit(main())