#!/usr/bin/env python3
"""Item 423 门禁：俯瞰相机视角倾角（默认 15/-10 vs 倾角 0 两张图）。"""
from __future__ import annotations

import argparse
import re
from pathlib import Path

import numpy as np
from PIL import Image

# ---- 写死的判据阈值：默认倾角 vs 倾角 0 必须「明显不同」----
MIN_MEAN_ABS = 25.0       # 全图平均绝对差（0-255）
MIN_CHANGED_FRAC = 0.35   # 变化像素占比（任一通道 |diff| > 12）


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
    ap.add_argument("--dir", default="build/cloud-overview-tilt/shots")
    ap.add_argument("--out", default="build/cloud-overview-tilt")
    ap.add_argument("--reference", default="", help="可选：改动前基线的倾角 0 图（逐像素一致对照）")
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

    d_path = shot_dir / "overview-tilt-default.png"
    z_path = shot_dir / "overview-tilt-zero.png"
    if not d_path.is_file() or not z_path.is_file():
        check("图片齐全", False, "缺 overview-tilt-default.png 或 overview-tilt-zero.png（%s）" % shot_dir)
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
    check("像素档位 NEAR（倾角生效档）", "近段(NEAR)" in readings,
          "读数含 像素档位 近段(NEAR) 行")
    check("默认倾角生效（俯仰 75 / 偏航 170）", "俯仰75° 偏航170°" in readings,
          "机位读数含 俯仰75° 偏航170°")
    check("热重载生效（俯仰 90 / 偏航 180）",
          "俯仰90°" in readings and ("偏航180°" in readings or "偏航-180°" in readings),
          "热重载后机位读数含 俯仰90° 与 偏航180°（或 -180°）")

    diff = np.abs(d - z)
    mean_abs = float(diff.mean())
    changed_frac = float((diff.max(axis=2) > 12.0).mean())
    check("默认倾角 vs 倾角 0 明显不同",
          mean_abs >= MIN_MEAN_ABS and changed_frac >= MIN_CHANGED_FRAC,
          "mean_abs=%.2f (>=%.1f) changed_frac=%.3f (>=%.2f)"
          % (mean_abs, MIN_MEAN_ABS, changed_frac, MIN_CHANGED_FRAC))

    if args.reference:
        r_path = Path(args.reference)
        if r_path.is_file():
            r = load_rgb(r_path)
            if r.shape == z.shape:
                rdiff = np.abs(r - z)
                max_d = float(rdiff.max())
                check("倾角 0 与改动前基线逐像素一致", max_d == 0.0,
                      "zero vs baseline max_diff=%.1f" % max_d)
            else:
                check("倾角 0 与改动前基线逐像素一致", False, "基线与倾角 0 尺寸不一致")
        else:
            check("倾角 0 与改动前基线逐像素一致", False, "基线图不存在：%s" % r_path)
    else:
        lines.append("INFO 未提供 --reference：倾角 0 与改动前逐像素一致由 OverviewTiltTest 与代码路径保证")

    return finish(out_dir, checks, lines)


def finish(out_dir: Path, checks, lines) -> int:
    ok = all(c[1] for c in checks)
    verdict = "PASS" if ok else "FAIL"
    txt = ["overview_tilt_gate verdict=%s" % verdict] + lines
    (out_dir / "overview-tilt-gate.txt").write_text("\n".join(txt) + "\n", encoding="utf-8")
    summary = ["## Item 423 俯瞰相机视角倾角门禁：%s" % verdict, ""] + ["- " + l for l in lines]
    (out_dir / "overview-tilt-summary.md").write_text("\n".join(summary) + "\n", encoding="utf-8")
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(main())
