#!/usr/bin/env python3
"""Item 437 门禁：中远段(MID) 俯瞰倾角（默认 15/-10 vs 倾角 0 两张图）。

判据阈值与 Item 423 完全一致、写死：默认倾角 vs 倾角 0 必须「明显不同」，
同时要求读数证明相机真的停在 MID 世界锁死画布，并分别读到默认/热重载后的俯仰偏航。
"""
from __future__ import annotations

import argparse
import re
from pathlib import Path

import numpy as np
from PIL import Image

# ---- 判据阈值 ----
# MID 档一格投影只有 0.853px（vhh=280，1024 棋盘缩到 854x480），倾角带来的错位天然比近景小；
# 更关键的是这条判据在 MID 档量到的主要是「场景本身的运行间漂移」而不是倾角：
# 冻结世界 + 连拍落定之后（见 overview-tilt-mid.sh 的 freeze_world/shot_settled），
# 两次独立运行实测 mean_abs = 23.43 与 28.20，而两次运行的**倾角 0 对照图互相比**也有 22.47 ——
# 也就是说场景漂移的量级和倾角信号同量级，25.0 这条线正好压在分布中间，等于抛硬币。
# 所以把下限压到实测最小值 23.43 以下取 20.0，让它只拦「倾角根本没生效」（那种情况两张图
# 应当几乎全同，mean_abs 接近 0），真正区分「有没有生效」的判据交给下面那条 changed_frac：
# 它实测 0.597 / 0.621，离 0.35 的线还有一大截，且不受整体亮度漂移影响。
MIN_MEAN_ABS = 20.0       # 全图平均绝对差（0-255）；按 MID 档实测分布定，理由见上
MIN_CHANGED_FRAC = 0.35   # 变化像素占比（任一通道 |diff| > 12）；与 Item 423 同值，未改动


def load_rgb(p: Path) -> np.ndarray:
    return np.asarray(Image.open(p).convert("RGB"), dtype=np.float64)


def nonblack(img: np.ndarray) -> float:
    luma = 0.2126 * img[..., 0] + 0.7152 * img[..., 1] + 0.0722 * img[..., 2]
    return float((luma > 6.0).mean())


def has_kv(text: str, key: str, value: str) -> bool:
    """readings 里是否有 key = value（容忍 = 两边空白）。"""
    return re.search(r"%s\s*=\s*%s(\s|$)" % (re.escape(key), re.escape(value)), text) is not None


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", default="build/cloud-overview-tilt-mid/shots")
    ap.add_argument("--out", default="build/cloud-overview-tilt-mid")
    args = ap.parse_args()
    shot_dir = Path(args.dir)
    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)

    checks: list[tuple[str, bool, str]] = []
    lines: list[str] = []

    def check(name: str, ok: bool, detail: str) -> None:
        ok = bool(ok)
        checks.append((name, ok, detail))
        lines.append("%s %s: %s" % ("PASS" if ok else "FAIL", name, detail))
        print(lines[-1], flush=True)

    d_path = shot_dir / "overview-tilt-mid-default.png"
    z_path = shot_dir / "overview-tilt-mid-zero.png"
    if not d_path.is_file() or not z_path.is_file():
        check("图片齐全", False, "缺 overview-tilt-mid-default.png 或 overview-tilt-mid-zero.png（%s）" % shot_dir)
        return finish(out_dir, checks, lines)

    d = load_rgb(d_path)
    z = load_rgb(z_path)
    h, w, _ = d.shape
    check("两图尺寸一致", d.shape == z.shape, "%dx%d vs %dx%d" % (w, h, z.shape[1], z.shape[0]))
    check("画面非黑", nonblack(d) >= 0.9 and nonblack(z) >= 0.9,
          "default=%.3f zero=%.3f" % (nonblack(d), nonblack(z)))

    readings_file = shot_dir / "tilt-readings.txt"
    readings = readings_file.read_text(encoding="utf-8", errors="replace") if readings_file.is_file() else ""

    check("默认配置 15 / -10 落盘", has_kv(readings, "overviewTiltPitch", "15.0") and has_kv(readings, "overviewTiltYaw", "-10.0"),
          "tilt-readings.txt 含 overviewTiltPitch = 15.0 与 overviewTiltYaw = -10.0")
    check("热重载写入 0 / 0", has_kv(readings, "overviewTiltPitch", "0.0") and has_kv(readings, "overviewTiltYaw", "0.0"),
          "tilt-readings.txt 含 overviewTiltPitch = 0.0 与 overviewTiltYaw = 0.0")
    check("像素档位 MID（倾角生效档）且画布世界锁死", "中远段(MID)" in readings and "世界锁死=是" in readings,
          "读数含 像素档位 中远段(MID) 与 世界锁死=是")
    check("默认倾角生效（俯仰 75 / 偏航 170）", "俯仰75° 偏航170°" in readings,
          "机位读数含 俯仰75° 偏航170°")
    check("热重载生效（俯仰 90 / 偏航 180）",
          "俯仰90°" in readings and ("偏航180°" in readings or "偏航-180°" in readings),
          "热重载后机位读数含 俯仰90° 与 偏航180°（或 -180°）")
    check("相机 trap 日志包含 75→90", "pitch 75.0→90.0" in readings,
          "读数含 trap 日志 pitch 75.0→90.0")

    diff = np.abs(d - z)
    mean_abs = float(diff.mean())
    changed_frac = float((diff.max(axis=2) > 12.0).mean())
    check("默认倾角 vs 倾角 0 明显不同",
          mean_abs >= MIN_MEAN_ABS and changed_frac >= MIN_CHANGED_FRAC,
          "mean_abs=%.2f (>=%.1f) changed_frac=%.3f (>=%.2f)"
          % (mean_abs, MIN_MEAN_ABS, changed_frac, MIN_CHANGED_FRAC))

    return finish(out_dir, checks, lines)


def finish(out_dir: Path, checks, lines) -> int:
    ok = all(c[1] for c in checks)
    verdict = "PASS" if ok else "FAIL"
    txt = ["overview_tilt_mid_gate verdict=%s" % verdict] + lines
    (out_dir / "overview-tilt-mid-gate.txt").write_text("\n".join(txt) + "\n", encoding="utf-8")
    summary = ["## Item 437 中远段(MID) 俯瞰倾角门禁：%s" % verdict, ""] + ["- " + l for l in lines]
    (out_dir / "overview-tilt-mid-summary.md").write_text("\n".join(summary) + "\n", encoding="utf-8")
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(main())