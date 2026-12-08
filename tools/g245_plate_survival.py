#!/usr/bin/env python3
"""G245：距离剔除没把牌悄悄干掉。

判据只用渲染器自己的诊断行（每 5 秒一条）：
    worldbox 名牌诊断: 模式 PERSPECTIVE，相机 540/86/730 俯仰… GUI×2 可读门槛24×10设备像素，
    牌子 7 块 → 候选 3 块 → 本帧画 3 块（距离剔除 0 块）重叠避让：移动 2 块，丢弃 0 块…

三种用法（都在同一份 latest.log 上跑）：
  --near  近处机位（G168 278 格这一档）：要求「距离剔除 0」且「本帧画 ≥ --min-drawn」——牌不许被剔。
  --far   远处机位：要求至少一帧「距离剔除 ≥ --min-culled」且该帧「本帧画 ≥ --min-drawn」——
          远的剔、近的照画。
  --parity 同机位不许变少：把 --baseline 里的「本帧画」数当基线，当前日志出现的最小「本帧画」
          不许小于基线（改代码后牌被悄悄剔掉就是这里红）。

日志有两份来源：`run/logs/latest.log`（GBK）与 grep 出来的纯文本，编码自动嗅探。

退出码：0 通过；1 判据不过；2 日志里没有诊断行；3 参数不成立（比如 --parity 缺 --baseline）。
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

DIAG_RE = re.compile(
    r"名牌诊断: 模式\s*(?P<mode>[A-Z]+)，相机\s*(?P<cam>-?\d+/-?\d+/-?\d+).*?"
    r"牌子\s*(?P<plates>\d+)\s*块\s*→\s*候选\s*(?P<cands>\d+)\s*块\s*→\s*本帧画\s*(?P<drawn>\d+)\s*块"
    r"（距离剔除\s*(?P<culled>\d+)\s*块）"
)


def read_text(path: str) -> str:
    raw = Path(path).read_bytes()
    for encoding in ("utf-8", "gbk", "latin-1"):
        try:
            return raw.decode(encoding)
        except UnicodeDecodeError:
            continue
    return raw.decode("utf-8", "replace")


def parse(path: str, mode_filter: str | None, camera_filter: str | None = None) -> list[dict]:
    frames = []
    for line in read_text(path).splitlines():
        match = DIAG_RE.search(line)
        if not match:
            continue
        if mode_filter and match.group("mode") != mode_filter:
            continue
        if camera_filter and camera_filter not in match.group("cam"):
            continue
        frames.append({
            "mode": match.group("mode"),
            "camera": match.group("cam"),
            "plates": int(match.group("plates")),
            "candidates": int(match.group("cands")),
            "drawn": int(match.group("drawn")),
            "culled": int(match.group("culled")),
        })
    return frames


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser(description="G245 距离剔除没有把牌悄悄干掉")
    ap.add_argument("--log", required=True, help="latest.log 或 grep 出来的诊断行文本")
    ap.add_argument("--mode", choices=["PERSPECTIVE", "ORTHO"], help="只看某种投影的帧")
    ap.add_argument("--camera", metavar="X/Y/Z", help="只看某台相机的帧（子串匹配，如 560/122/560）；"
                                                   "同一份日志里既有近机位又有远机位时必须给")
    mode = ap.add_mutually_exclusive_group(required=True)
    mode.add_argument("--near", action="store_true", help="近处机位：剔除必须为 0")
    mode.add_argument("--far", action="store_true", help="远处机位：必须剔了远处的、近处还画")
    mode.add_argument("--culled-out", action="store_true",
                      help="远处机位：整块不画（每帧本帧画必须 0，且距离剔除 ≥ --min-culled）")
    mode.add_argument("--parity", action="store_true", help="同机位牌数不许比基线少")
    ap.add_argument("--baseline", help="--parity 的基线日志（改前那份）")
    ap.add_argument("--baseline-mode", choices=["PERSPECTIVE", "ORTHO"], help="基线只看某种投影")
    ap.add_argument("--min-drawn", type=int, default=1, help="本帧画至少几块（默认 1）")
    ap.add_argument("--min-culled", type=int, default=1, help="远处机位至少要剔几块（默认 1）")
    ap.add_argument("--json", metavar="FILE", help="把结论写成 JSON")
    args = ap.parse_args(argv)

    frames = parse(args.log, args.mode, args.camera)
    if not frames:
        print(f"[FAIL] 日志里没有名牌诊断行：{args.log}"
              + (f"（相机筛选 {args.camera}）" if args.camera else ""))
        return 2

    ok = True
    verdicts: list[dict] = []

    def add(name: str, passed: bool, detail: str) -> None:
        nonlocal ok
        ok = ok and passed
        verdicts.append({"check": name, "pass": passed, "detail": detail})
        print(f"[{'PASS' if passed else 'FAIL'}] {name}：{detail}")

    if args.near:
        active = [f for f in frames if f["plates"] > 0]
        worst = min((f["drawn"] for f in active), default=0)
        culls = max(f["culled"] for f in frames)
        add("近处不剔牌", culls == 0, f"{len(frames)} 帧里最大距离剔除 {culls} 块（要求 0）")
        add("近处照画", worst >= args.min_drawn,
            f"{len(active)} 个带牌帧里本帧画最少 {worst} 块（要求 ≥{args.min_drawn}），"
            f"相机 {frames[-1]['camera']}")
    elif args.far:
        candidates = [f for f in frames if f["culled"] >= args.min_culled]
        add("远处该剔", bool(candidates),
            f"{len(frames)} 帧里剔除 ≥{args.min_culled} 块的有 {len(candidates)} 帧"
            + (f"，相机 {candidates[-1]['camera']} 剔了 {candidates[-1]['culled']} 块" if candidates else ""))
        if candidates:
            still = max(f["drawn"] for f in candidates)
            add("近的仍画", still >= args.min_drawn,
                f"被剔的那些帧里本帧画最多 {still} 块（要求 ≥{args.min_drawn}），"
                f"牌子总数 {candidates[-1]['plates']} 块")
    elif args.culled_out:
        # 监工 2026-12-08 口径：600 格以上必须「整块不画」——不是「画了但小」。
        # 判据同时看两头：本帧画必须恒 0，距离剔除必须 ≥ --min-culled。
        # 只数「有牌快照」的帧：teleport 途中快照还是空的（牌子 0 块、剔除 0 块），
        # 拿它算最少剔除会把 7 块全剔的帧冲成 0。
        active = [f for f in frames if f["plates"] > 0]
        worst_drawn = max(f["drawn"] for f in frames)
        add("整块不画", worst_drawn == 0,
            f"{len(frames)} 帧里本帧画最多 {worst_drawn} 块（要求 0 块），相机 {frames[-1]['camera']}")
        if not active:
            add("确实按距离剔掉", False,
                f"{len(frames)} 帧里没有带牌的快照（牌子 0 块），没法证明剔除发生过")
        else:
            worst_cull = min(f["culled"] for f in active)
            add("确实按距离剔掉", worst_cull >= args.min_culled,
                f"{len(active)} 个带牌帧里距离剔除最少 {worst_cull} 块（要求 ≥{args.min_culled}），"
                f"牌子总数 {active[-1]['plates']} 块")
    else:
        if not args.baseline:
            print("[FATAL] --parity 需要 --baseline")
            return 3
        base_frames = parse(args.baseline, args.baseline_mode, args.camera)
        if not base_frames:
            print(f"[FAIL] 基线日志里没有诊断行：{args.baseline}")
            return 2
        base_min = min(f["drawn"] for f in base_frames)
        now_min = min(f["drawn"] for f in frames)
        add("同机位牌数不回退", now_min >= base_min,
            f"改前本帧画最少 {base_min} 块，改后最少 {now_min} 块")

    print("总判定：" + ("通过" if ok else "不通过"))
    if args.json:
        Path(args.json).write_text(json.dumps({"pass": ok, "checks": verdicts}, ensure_ascii=False, indent=2),
                                   encoding="utf-8")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.exit(main(sys.argv[1:]))
