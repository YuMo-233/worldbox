#!/usr/bin/env python3
"""Item 384 Phase B 门禁：大气（云影 / 晨昏色调 / 距离雾）+ 后处理（高光软压缩 / 移轴景深）+ 帧时间。"""
from __future__ import annotations

import argparse
import re
from pathlib import Path

import numpy as np
from PIL import Image


def load_rgb(path):
    return np.asarray(Image.open(str(path)).convert("RGB"), dtype=np.float64)


def luma(img):
    return 0.299 * img[..., 0] + 0.587 * img[..., 1] + 0.114 * img[..., 2]


def non_black(img):
    return float((luma(img) > 10.0).mean())


def band_var(img, y0, y1):
    return float(luma(img)[y0:y1, :].var())


def grad_max(img):
    L = luma(img)
    gx = np.zeros_like(L)
    gy = np.zeros_like(L)
    gx[:, 1:-1] = np.abs(L[:, 2:] - L[:, :-2])
    gy[1:-1, :] = np.abs(L[2:, :] - L[:-2, :])
    return np.maximum(gx, gy)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", default="build/cloud-atmos/shots")
    ap.add_argument("--out", default="build/cloud-atmos")
    a = ap.parse_args()
    shot = Path(a.dir)
    out = Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    checks = []
    lines_out = []

    def check(name, ok, detail):
        ok = bool(ok)
        checks.append((name, ok, detail))
        lines_out.append(("%s %s: %s" % ("PASS" if ok else "FAIL", name, detail)))
        print(lines_out[-1], flush=True)

    names = ["atmos-off.png", "atmos-cloud-on.png", "atmos-tint-on.png",
             "atmos-haze-on.png", "atmos-tonemap-on.png", "atmos-dof-on.png"]
    miss = [n for n in names if not (shot / n).is_file()]
    if miss:
        check("图片齐全", False, "缺 " + ",".join(miss))
        return finish(out, checks, lines_out)

    off = load_rgb(shot / names[0])
    h, w, _ = off.shape
    check("两图尺寸一致", all(load_rgb(shot / n).shape == off.shape for n in names[1:]),
          "%dx%d" % (w, h))
    nb = non_black(off)
    check("画面非黑", nb >= 0.9, "非黑=%.3f" % nb)

    readings = ""
    rf = shot / "fx-readings.txt"
    if rf.is_file():
        readings = rf.read_text(encoding="utf-8", errors="replace")
    for tok in ["haze=1", "cloud=1", "tint=1", "tonemap=1", "dof=1"]:
        check("读数 " + tok, tok in readings, "fx-readings 含 " + tok)

    # ---- 1) 云影：地形上被均匀压暗，且压暗是空间性的而非全局调暗 ----
    cloud = load_rgb(shot / "atmos-cloud-on.png")
    Loff = luma(off)
    Lon = luma(cloud)
    r = off[..., 0]
    b = off[..., 2]
    water = ((b - r) > 30.0) & (b > 100.0)
    terrain = (Loff > 12.0) & (Loff < 200.0) & (~water)
    nter = int(terrain.sum())
    diff = Loff - Lon
    clouded = terrain & (diff > 2.5)
    flat = terrain & (np.abs(diff) < 1.0)
    frac = float(clouded.sum()) / max(1, nter)
    mean_d = float(diff[clouded].mean()) if clouded.any() else 0.0
    flat_frac = float(flat.sum()) / max(1, nter)
    check("云影 陆地掩膜", nter >= 8000, "terrain px=%d" % nter)
    check("云影 压暗像素占比", 0.10 <= frac <= 0.95,
          "clouded=%d (%.3f) 未压暗=%.3f" % (int(clouded.sum()), frac, flat_frac))
    check("云影 平均压暗", 2.5 <= mean_d <= 50.0, "mean diff=%.2f" % mean_d)
    check("云影 空间不均", flat_frac >= 0.10, "未压暗占比=%.3f" % flat_frac)

    # ---- 2) 晨昏色调：关=暖沙(1.04/0.94)，开=白(1/1)，红蓝比相对移位约 0.096 ----
    tint = load_rgb(shot / "atmos-tint-on.png")
    mask = Loff > 12.0
    nmask = int(mask.sum())
    if nmask >= 50000:
        ro = float(off[..., 0][mask].mean())
        bo = float(off[..., 2][mask].mean())
        rn = float(tint[..., 0][mask].mean())
        bn = float(tint[..., 2][mask].mean())
        ratio_off = ro / max(1e-9, bo)
        ratio_on = rn / max(1e-9, bn)
        rel = ratio_on / max(1e-9, ratio_off)
        shift = abs(rel - 1.0)
        check("色调 红蓝比移位", 0.04 <= shift <= 0.30,
              "ratio_off=%.4f ratio_on=%.4f 相对=%.4f 移位=%.4f" % (ratio_off, ratio_on, rel, shift))
    else:
        check("色调 红蓝比移位", False, "非黑掩膜不足=%d" % nmask)

    # ---- 3) 距离雾：只影响外圈（中心不变），外圈改像素占比与亮度抬升同时出现 ----
    haze = load_rgb(shot / "atmos-haze-on.png")
    ys, xs = np.mgrid[0:h, 0:w]
    ux = (xs + 0.5) / w * 2.0 - 1.0
    uy = (ys + 0.5) / h * 2.0 - 1.0
    rr = np.sqrt(ux * ux + uy * uy)
    ring = rr >= 0.85
    center = rr <= 0.45
    dmax = np.abs(haze - off).max(axis=2)
    ring_mad = float(dmax[ring].mean())
    center_mad = float(dmax[center].mean())
    ring_changed = float((dmax[ring] > 4.0).mean())
    center_changed = float((dmax[center] > 4.0).mean())
    shift_l = float(luma(haze)[ring].mean() - Loff[ring].mean())
    check("雾 中心不受影响", center_mad <= 2.0,
          "center meanAbsDiff=%.2f changed=%.3f" % (center_mad, center_changed))
    check("雾 外圈有变化", ring_mad >= 3.0, "ring meanAbsDiff=%.2f" % ring_mad)
    check("雾 外圈改像素占比", 0.10 <= ring_changed <= 0.55,
          "changed=%.3f center=%.3f" % (ring_changed, center_changed))
    check("雾 外圈向雾色变亮", shift_l >= 4.0, "lum shift=%+.2f" % shift_l)
    check("雾 外圈强于中心", ring_changed > center_changed + 0.08,
          "ring=%.3f center=%.3f" % (ring_changed, center_changed))

    # ---- 4) 高光软压缩：峰值下降、均值不升且降幅≤15%、强边仍在 ----
    tm = load_rgb(shot / "atmos-tonemap-on.png")
    Ltm = luma(tm)
    max_off = float(Loff.max())
    max_on = float(Ltm.max())
    mean_off = float(Loff.mean())
    mean_on = float(Ltm.mean())
    drop = (mean_off - mean_on) / max(1e-9, mean_off)
    g_off = grad_max(off)
    g_on = grad_max(tm)
    strong = g_off > 30.0
    nstrong = int(strong.sum())
    if nstrong >= 2000:
        keep = float((strong & (g_on > 10.0)).sum()) / nstrong
    else:
        keep = 1.0
    check("软压缩 峰值下降", max_on < max_off - 0.5, "max off=%.1f on=%.1f" % (max_off, max_on))
    check("软压缩 均值不升且降≤15%", mean_on <= mean_off and drop <= 0.15,
          "mean off=%.2f on=%.2f 降=%.2f%%" % (mean_off, mean_on, drop * 100.0))
    check("软压缩 硬边仍在", keep >= 0.6, "强边保留=%.3f (强边 %d)" % (keep, nstrong))

    # ---- 5) 移轴景深：中心带清晰、上下带模糊变差下降 ----
    dof = load_rgb(shot / "atmos-dof-on.png")
    c0 = int(round(0.30 * h))
    c1 = int(round(0.70 * h))
    t1 = int(round(0.12 * h))
    b0 = int(round(0.88 * h))
    vc_off = band_var(off, c0, c1)
    vc_on = band_var(dof, c0, c1)
    ve_off = float(np.concatenate([luma(off)[0:t1, :].ravel(), luma(off)[b0:h, :].ravel()]).var())
    ve_on = float(np.concatenate([luma(dof)[0:t1, :].ravel(), luma(dof)[b0:h, :].ravel()]).var())
    c_rel = abs(vc_on - vc_off) / max(1e-9, vc_off)
    e_red = (ve_off - ve_on) / max(1e-9, ve_off)
    check("景深 中心带清晰", c_rel <= 0.15,
          "中心带方差 off=%.2f on=%.2f 变化=%.2f%%" % (vc_off, vc_on, c_rel * 100.0))
    check("景深 上下带有细节", ve_off >= 1.0, "上下带方差 off=%.2f" % ve_off)
    check("景深 上下带模糊", e_red >= 0.10,
          "上下带方差 off=%.2f on=%.2f 降=%.2f%%" % (ve_off, ve_on, e_red * 100.0))

    # ---- 6) 帧时间：任一新效果开启的 frameMs 相对全关增量 ≤ max(30%, 8ms) ----
    perf = {}
    pf = shot / "perf.txt"
    if pf.is_file():
        for ln in pf.read_text(encoding="utf-8", errors="replace").splitlines():
            if "|" not in ln:
                continue
            lab, rest = ln.split("|", 1)
            m = re.search(r"frameMs=([0-9.]+)", rest)
            if m:
                perf.setdefault(lab.strip(), []).append(float(m.group(1)))
    off_ms = min(perf["off"]) if perf.get("off") else None
    on_labels = [l for l in ["cloud", "tint", "haze", "tonemap", "dof"] if perf.get(l)]
    if off_ms is not None and on_labels:
        worst = max(on_labels, key=lambda l: min(perf[l]))
        on_ms = min(perf[worst])
        delta = on_ms - off_ms
        limit = max(0.30 * off_ms, 8.0)
        check("fps 开销可控", delta <= limit,
              "off=%.2fms %s=%.2fms 增量=%.2fms 上限=%.2fms" % (off_ms, worst, on_ms, delta, limit))
    else:
        check("fps 开销可控", False, "缺 perf 读数（off=%s labels=%s）" % (off_ms, on_labels))

    return finish(out, checks, lines_out)


def finish(out, checks, lines_out):
    ok = all(c[1] for c in checks)
    verdict = "PASS" if ok else "FAIL"
    txt = ["atmos_gate verdict=%s" % verdict] + lines_out
    (out / "atmos-gate.txt").write_text("\n".join(txt) + "\n", encoding="utf-8")
    summary = ["## Item 384 Phase B 大气/后处理门禁：%s" % verdict, ""] + ["- " + l for l in lines_out]
    (out / "atmos-summary.md").write_text("\n".join(summary) + "\n", encoding="utf-8")
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(main())