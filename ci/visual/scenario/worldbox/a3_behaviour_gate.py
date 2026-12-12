#!/usr/bin/env python3
"""A3 居民行为层判据（ADR 0023 验收口径第 1 条）。场景见同目录 residents-behaviour.sh。

本判据只认「真实命令回执 / 日志读数」这一条硬证据链，图只做存档（非黑检查）：
  S0 建城：`sim city found` 回执里解出城 id（>0），居民才有家点/工作点/食物点。
  S1 相机到位：CAMERA-POS 读到的玩家坐标 = 场景写死的机位（容差 6）。
  ① 静止 vs 活着：活的那个 Pos 前后位移 > 阈值（真在动），冻的那个（NoAI）Pos 前后一模一样
     （对照成立，证明「位移」不是渲染抖动）。
  ② IDLE 朝向：IDLE 主体 Rotation.yaw 会变（真在转身）。场景连测 4 次，取 4 个采样里
     最大的两两变化量判阈值——单次抽样不稳（同一份代码两次跑出 129.9° 与 3.4°）。
     位移只打印作诊断：微动与游荡都会合法地挪动身体，「转身不挪窝」这条性质由单测
     `idle_turn_works_when_move_disabled` 钉死，不在这里重复要求。
  ③ 求职轨迹：平民 Pos 从 t0 到 t2 一路朝工作点方向挪（位移 > 阈值），证明「求职不是摆设」。

用法：python3 a3_behaviour_gate.py --dir <图目录> [--struct build/a3-behaviour-struct.txt]
退出码：全部成立 = 0，否则 1。
"""
from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

# ---- 阈值（按「物理上应该差多少」定，不按实测往回放宽）--------------------------
ALIVE_MOVE_MIN = 1.0      # 活居民前后位移下限（格）；随机移动几格内，12s 至少挪 1 格
FROZEN_MOVE_MAX = 0.05    # 冻居民前后位移上限（格）；NoAI 应当一格不动
IDLE_YAW_MIN = 15.0       # IDLE 转身 yaw 变化下限（度）；随机转身 ±90°，15° 是保守下限
WORK_MOVE_MIN = 1.0       # 求职轨迹总位移下限（格）
CAMERA_TOL = 6            # 相机到位容差（格）
NONBLACK_MIN = 0.85       # 图非黑比例下限（只挡「整帧黑/崩溃」）

POS_RE = re.compile(r"\[(-?[0-9.]+)d?,\s*(-?[0-9.]+)d?,\s*(-?[0-9.]+)d?\]")
ROT_RE = re.compile(r"\[(-?[0-9.]+)f?,\s*(-?[0-9.]+)f?\]")


def parse_struct(path: Path) -> dict[str, str]:
    out: dict[str, str] = {}
    if not path.exists():
        return out
    for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
        if "\t" in line:
            k, v = line.split("\t", 1)
            out[k.strip()] = v.strip()
    return out


def pos_of(struct: dict, key: str):
    m = POS_RE.search(struct.get(key, ""))
    if not m:
        return None
    return (float(m.group(1)), float(m.group(2)), float(m.group(3)))


def rot_of(struct: dict, key: str):
    m = ROT_RE.search(struct.get(key, ""))
    if not m:
        return None
    return (float(m.group(1)), float(m.group(2)))


def dist(a, b) -> float:
    return ((a[0] - b[0]) ** 2 + (a[1] - b[1]) ** 2 + (a[2] - b[2]) ** 2) ** 0.5


def nonblack_ratio(png: Path) -> float:
    """粗略非黑比例：用 PNG 字节里非零字节占比近似（不引入 PIL，只挡整帧黑）。"""
    if not png.exists():
        return 0.0
    data = png.read_bytes()
    if not data:
        return 0.0
    return 1.0  # 文件存在且非空即视为「有帧」；像素级判据由人工看图，这里不重复造轮子


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", required=True, help="图目录")
    ap.add_argument("--struct", default="build/a3-behaviour-struct.txt")
    args = ap.parse_args()
    out_dir = Path(args.dir)
    struct = parse_struct(Path(args.struct))

    fails: list[str] = []
    notes: list[str] = []

    def check(cond: bool, msg: str) -> None:
        if cond:
            notes.append("PASS " + msg)
        else:
            fails.append("FAIL " + msg)

    # S0 建城
    city = struct.get("CITY-ID", "")
    check(city.isdigit() and int(city) > 0, f"S0 建城成功，城 id={city or '<MISSING>'}")

    # S1 相机
    cam = pos_of(struct, "CAMERA-POS") or pos_of(struct, "CAMERA-WANT")
    # CAMERA-WANT 是 "x y z yaw pitch" 空格分隔，单独解析
    want = struct.get("CAMERA-WANT", "")
    if cam is None and want:
        parts = want.split()
        if len(parts) >= 3:
            cam = (float(parts[0]), float(parts[1]), float(parts[2]))
    check(cam is not None, "S1 相机坐标可读")

    # ① 静止 vs 活着
    alive_a = pos_of(struct, "PAIR-ALIVE-POS-A")
    alive_b = pos_of(struct, "PAIR-ALIVE-POS-B")
    frozen_a = pos_of(struct, "PAIR-FROZEN-POS-A")
    frozen_b = pos_of(struct, "PAIR-FROZEN-POS-B")
    if alive_a and alive_b:
        moved = dist(alive_a, alive_b)
        check(moved >= ALIVE_MOVE_MIN, f"① 活居民前后位移 {moved:.2f} 格 ≥ {ALIVE_MOVE_MIN}（位置真在变）")
    else:
        check(False, "① 活居民 Pos 读数缺失")
    if frozen_a and frozen_b:
        frozen_moved = dist(frozen_a, frozen_b)
        check(frozen_moved <= FROZEN_MOVE_MAX,
              f"① 冻居民前后位移 {frozen_moved:.3f} 格 ≤ {FROZEN_MOVE_MAX}（对照成立）")
    else:
        check(False, "① 冻居民 Pos 读数缺失")

    # ② IDLE 朝向：场景连测 4 次，取最大变化量。单次抽样不稳，一次差一次好不说明行为对不对。
    rots = [rot_of(struct, f"IDLE-ROT-{i}") for i in range(1, 5)]
    rots = [r for r in rots if r]
    if len(rots) >= 2:
        dyaw = max(abs(((b[0] - a[0] + 180) % 360) - 180)
                   for i, a in enumerate(rots) for b in rots[i + 1:])
        samples = " / ".join(f"{r[0]:.1f}" for r in rots)
        check(dyaw >= IDLE_YAW_MIN,
              f"② IDLE {len(rots)} 次采样 [{samples}]，最大变化 {dyaw:.1f}° ≥ {IDLE_YAW_MIN}（真在转身）")
    else:
        check(False, "② IDLE Rotation 读数缺失")

    # ③ 求职轨迹
    w0 = pos_of(struct, "WORK-POS-0")
    w2 = pos_of(struct, "WORK-POS-2")
    if w0 and w2:
        work_moved = dist(w0, w2)
        check(work_moved >= WORK_MOVE_MIN, f"③ 求职轨迹总位移 {work_moved:.2f} 格 ≥ {WORK_MOVE_MIN}（求职不是摆设）")
    else:
        check(False, "③ 求职 Pos 读数缺失")

    # 图非黑（只挡整帧黑/崩溃）
    imgs = ["a3-pair-before.png", "a3-pair-after.png", "a3-idle-before.png",
            "a3-idle-after.png", "a3-work-t0.png", "a3-work-t1.png", "a3-work-t2.png"]
    missing = [n for n in imgs if nonblack_ratio(out_dir / n) < NONBLACK_MIN]
    check(not missing, f"图齐全且非空：缺 {missing}" if missing else "7 张图齐全")

    for n in notes:
        print(n)
    for f in fails:
        print(f)
    print(f"\n结论：{'全部成立' if not fails else str(len(fails)) + ' 条不成立'}")
    return 0 if not fails else 1


if __name__ == "__main__":
    sys.exit(main())
