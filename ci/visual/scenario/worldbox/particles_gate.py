#!/usr/bin/env python3
"""Item 384 Phase C 门禁：粒子层（浪缘水花 / 浮尘 / 交战火花）+ 体积光 + 帧时间 + 反例自检。"""
from __future__ import annotations

import argparse
import re
import shutil
import tempfile
from pathlib import Path

import numpy as np
from PIL import Image


def load_rgb(path):
    return np.asarray(Image.open(str(path)).convert("RGB"), dtype=np.float64)


def luma(img):
    return 0.299 * img[..., 0] + 0.587 * img[..., 1] + 0.114 * img[..., 2]


def non_black(img):
    return float((luma(img) > 10.0).mean())


def water_mask(img):
    r = img[..., 0]
    b = img[..., 2]
    return ((b - r) > 30.0) & (b > 100.0)


def warm_bright(img):
    r = img[..., 0]
    g = img[..., 1]
    b = img[..., 2]
    return (r >= 225.0) & (g >= 185.0) & (b <= 175.0) & ((r - b) >= 85.0)


NAMES = ["particles-off.png", "particles-water-on.png", "particles-dust-on.png",
         "particles-spark-on.png", "particles-rays-on.png", "particles-shock-on.png",
         "particles-all-on.png", "particles-off-end.png"]


def evaluate(shot, repo, verbose=True):
    checks = []

    def check(name, ok, detail):
        ok = bool(ok)
        checks.append((name, ok, detail))
        if verbose:
            print("%s %s: %s" % ("PASS" if ok else "FAIL", name, detail), flush=True)

    miss = [n for n in NAMES if not (shot / n).is_file()]
    if miss:
        check("图片齐全", False, "缺 " + ",".join(miss))
        return checks
    check("图片齐全", True, "%d 张" % len(NAMES))

    off = load_rgb(shot / NAMES[0])
    h, w, _ = off.shape
    same = all(load_rgb(shot / n).shape == off.shape for n in NAMES[1:])
    check("尺寸一致", same, "%dx%d" % (w, h))
    nb = non_black(off)
    check("基线非黑", nb >= 0.9, "非黑=%.3f" % nb)

    # ---- 读数：四个开关都真的被命令拨过 ----
    readings = ""
    rf = shot / "fx-readings.txt"
    if rf.is_file():
        readings = rf.read_text(encoding="utf-8", errors="replace")
    for tok in ["pwater=1", "pdust=1", "pspark=1", "rays=1"]:
        check("读数 " + tok, tok in readings, "fx-readings 含 " + tok)
    end_line = ""
    for ln in readings.splitlines():
        if ln.startswith("end\t") or ln.startswith("end "):
            end_line = ln
    check("收尾读数全关",
          all(t in end_line for t in ["pwater=0", "pdust=0", "pspark=0", "rays=0"]),
          "end 行=%s" % (end_line[-120:] if end_line else "（缺 end 行）"))

    # ---- 1) 全关 = Phase B 基线：收尾帧与基线帧逐像素一致 ----
    off_end = load_rgb(shot / "particles-off-end.png")
    max_diff = float(np.abs(off_end - off).max())
    check("全关=基线逐像素", max_diff == 0.0,
          "maxAbsDiff=%.0f（容差 0：同机位同冻结时间、四个开关全关时像素路径与 Phase B 一致）" % max_diff)

    Loff = luma(off)
    wm = water_mask(off)
    nw = int(wm.sum())
    ys, xs = np.mgrid[0:h, 0:w]
    ux = (xs + 0.5) / w * 2.0 - 1.0
    uy = (ys + 0.5) / h * 2.0 - 1.0
    rr = np.sqrt(ux * ux + uy * uy)
    corner = rr >= 1.25
    cdisk = rr <= 0.22  # 中心 0.22 * 半对角 ≈ 60px 半径

    # ---- 2) 浪缘水花：只在有水的像素上变，且不是把整片水刷白 ----
    water = load_rgb(shot / "particles-water-on.png")
    d_any = np.abs(water - off).max(axis=2)
    changed = d_any > 6.0
    w_chg = float(changed[wm].sum()) / max(1, nw) if nw else 0.0
    out_chg = float(changed[~wm].sum()) / max(1, int((~wm).sum()))
    check("水花 水面掩膜", nw >= 3000, "water px=%d (%.3f)" % (nw, nw / float(w * h)))
    check("水花 只在靠岸水面改像素", 0.002 <= w_chg <= 0.060,
          "水面改像素占比=%.4f 水面外=%.4f" % (w_chg, out_chg))
    check("水花 不改陆地", out_chg <= 0.010, "水面外改像素占比=%.4f" % out_chg)
    if wm.any():
        up = float((luma(water) - Loff)[wm & changed].mean()) if (wm & changed).any() else 0.0
        check("水花 是提亮（白水花）", up >= 4.0, "水面改动处平均 Δluma=%+.2f" % up)

    # ---- 3) 浮尘微粒：稀疏、很淡、铺满全屏 ----
    dust = load_rgb(shot / "particles-dust-on.png")
    dl = luma(dust) - Loff
    dchg = dl > 3.0
    d_ratio = float(dchg.mean())
    d_max = float(np.abs(dl).max())
    tile_hit = 0
    for ty in range(0, h, 64):
        for tx in range(0, w, 64):
            if dchg[ty:ty + 64, tx:tx + 64].any():
                tile_hit += 1
    check("浮尘 改像素占比（密度上限）", 0.0002 <= d_ratio <= 0.010,
          "占比=%.5f 峰值Δ=%.1f" % (d_ratio, d_max))
    check("浮尘 很淡（单点提亮有上限）", d_max <= 60.0, "峰值 Δluma=%.1f" % d_max)
    check("浮尘 铺满全屏（不是一坨）", tile_hit >= 20, "64px 块命中=%d" % tile_hit)

    # ---- 4) 交战火花：中心一簇亮暖点，且不叠白色暗角 ----
    spark = load_rgb(shot / "particles-spark-on.png")
    ws_all = warm_bright(spark) & cdisk
    ws_off = warm_bright(off) & cdisk
    n_spark = int(ws_all.sum())
    n_off = int(ws_off.sum())
    corner_d = float((luma(spark) - Loff)[corner].mean())
    check("火花 中心亮暖点数（有上限）", 5 <= n_spark <= 400,
          "spark px=%d 基线=%d" % (n_spark, n_off))
    check("火花 基线没有这种点", n_off <= 2, "基线亮暖点=%d" % n_off)
    check("火花 不叠白色暗角", abs(corner_d) <= 2.0, "四角平均 Δluma=%+.2f" % corner_d)

    # ---- 5) 体积光：整屏轻抬 + 有光柱结构 + 光源侧更亮 ----
    rays = load_rgb(shot / "particles-rays-on.png")
    rl = luma(rays) - Loff
    mean_r = float(rl.mean())
    std_r = float(rl.std())
    sun = rr >= 0.0
    near_sun = (ux >= 0.3) & (uy >= 0.3)
    far_sun = (ux <= -0.3) & (uy <= -0.3)
    d_near = float(rl[near_sun].mean())
    d_far = float(rl[far_sun].mean())
    check("体积光 整屏轻抬且不发白", 0.3 <= mean_r <= 5.0, "全屏平均 Δluma=%+.2f" % mean_r)
    check("体积光 是条纹不是均匀提亮", std_r >= 0.4, "Δluma 标准差=%.2f" % std_r)
    check("体积光 光源侧更亮", d_near > d_far + 0.2,
          "近光源 Δ=%+.2f 远光源 Δ=%+.2f" % (d_near, d_far))

    # ---- 6) 白色暗角对照：只看 Shock 时四角变白且没有火花 ----
    shock = load_rgb(shot / "particles-shock-on.png")
    corner_sh = float((luma(shock) - Loff)[corner].mean())
    n_shock_warm = int((warm_bright(shock) & cdisk).sum())
    check("暗角 四角提亮", corner_sh >= 4.0, "四角平均 Δluma=%+.2f" % corner_sh)
    check("暗角 与火花可分（无亮暖点）", n_shock_warm <= 2, "亮暖点=%d" % n_shock_warm)

    # ---- 7) 全开：四路信号同时还在，不互相吃掉 ----
    allf = load_rgb(shot / "particles-all-on.png")
    a_d = np.abs(allf - off).max(axis=2) > 6.0
    a_w = float(a_d[wm].sum()) / max(1, nw) if nw else 0.0
    a_dust = float((luma(allf) - Loff > 3.0).mean())
    a_spark = int((warm_bright(allf) & cdisk).sum())
    a_rays = float((luma(allf) - Loff).mean())
    check("全开 四路都在", a_w >= 0.002 and a_dust >= 0.0002 and a_spark >= 5 and a_rays >= 0.3,
          "水=%.4f 尘=%.5f 火=%d 光=%+.2f" % (a_w, a_dust, a_spark, a_rays))

    # ---- 8) 帧时间：全开相对全关增量 ≤ 15ms ----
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
    if perf.get("off") and perf.get("all"):
        off_ms = min(perf["off"])
        all_ms = min(perf["all"])
        delta = all_ms - off_ms
        check("fps 开销可控", delta <= 15.0,
              "off=%.2fms all=%.2fms 增量=%.2fms 上限=15.00ms（llvmpipe 854x480 实测）"
              % (off_ms, all_ms, delta))
    else:
        check("fps 开销可控", False, "缺 perf 读数（off=%s all=%s）" % (perf.get("off"), perf.get("all")))

    # ---- 9) 关态源码守卫：默认值全 false + 分支门控 + 早退条件 ----
    cfg = (Path(repo) / "src/main/java/com/yumo233/worldbox/Config.java")
    src_cfg = cfg.read_text(encoding="utf-8", errors="replace") if cfg.is_file() else ""
    for key in ["sandbox.waterParticles", "sandbox.dustParticles",
                "sandbox.sparkParticles", "sandbox.godRays"]:
        m = re.search(re.escape('"' + key + '"') + r"\s*,\s*(true|false)", src_cfg)
        check("默认关 " + key, bool(m) and m.group(1) == "false",
              "Config.java 里 = %s" % (m.group(1) if m else "没找到"))
    sh = Path(repo) / "src/main/resources/assets/worldbox/shaders"
    fx = (sh / "program/sandbox_fx.fsh").read_text(encoding="utf-8", errors="replace")
    post = (sh / "core/sandbox_post.fsh").read_text(encoding="utf-8", errors="replace")
    far = (sh / "core/far_voxel.fsh").read_text(encoding="utf-8", errors="replace")
    check("门控 dust", "if (DustParticles > 0.5)" in fx, "sandbox_fx.fsh")
    check("门控 rays", "if (GodRays > 0.5)" in fx, "sandbox_fx.fsh")
    check("门控 spark", "if (SparkParticles > 0.5" in post, "sandbox_post.fsh")
    check("门控 water", "if (WaterParticles > 0.5)" in far, "far_voxel.fsh")
    check("早退条件含水花", "WaterFoam < 0.5 && WaterParticles < 0.5" in far,
          "far_voxel.fsh 关着水花时仍走原样直出的快路径")
    return checks


def selftest(shot, repo):
    """两条反例：判据必须判红，否则门禁形同虚设。"""
    res = []
    off = load_rgb(shot / "particles-off.png")
    # 反例 A：全关却报「开」——把浮尘帧换成全关帧（什么都没画）
    with tempfile.TemporaryDirectory() as td:
        dst = Path(td)
        for n in NAMES:
            shutil.copyfile(shot / n, dst / n)
        for extra in ["fx-readings.txt", "perf.txt"]:
            if (shot / extra).is_file():
                shutil.copyfile(shot / extra, dst / extra)
        Image.fromarray(off.astype(np.uint8)).save(dst / "particles-dust-on.png")
        failed = [n for n, ok, _ in evaluate(dst, repo, verbose=False) if not ok]
        ok = any("浮尘" in n for n in failed)
        res.append(("反例A 全关但误开", ok, "判红判据=" + (",".join(failed[:3]) or "（无，门禁没拦住）")))
    # 反例 B：超密度——合成 40% 像素提亮的假浮尘帧
    with tempfile.TemporaryDirectory() as td:
        dst = Path(td)
        for n in NAMES:
            shutil.copyfile(shot / n, dst / n)
        for extra in ["fx-readings.txt", "perf.txt"]:
            if (shot / extra).is_file():
                shutil.copyfile(shot / extra, dst / extra)
        rng = np.random.default_rng(20261206)
        fake = off.copy()
        mask = rng.random(off.shape[:2]) < 0.40
        fake[mask] = np.clip(fake[mask] + 40.0, 0.0, 255.0)
        Image.fromarray(fake.astype(np.uint8)).save(dst / "particles-dust-on.png")
        failed = [n for n, ok, _ in evaluate(dst, repo, verbose=False) if not ok]
        ok = any("浮尘" in n for n in failed)
        res.append(("反例B 超密度", ok, "判红判据=" + (",".join(failed[:3]) or "（无，门禁没拦住）")))
    return res


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", default="build/cloud-particles/shots")
    ap.add_argument("--out", default="build/cloud-particles")
    ap.add_argument("--repo", default=".")
    ap.add_argument("--selftest", action="store_true")
    a = ap.parse_args()
    shot = Path(a.dir)
    out = Path(a.out)
    out.mkdir(parents=True, exist_ok=True)

    checks = evaluate(shot, a.repo)
    lines_out = ["%s %s: %s" % ("PASS" if ok else "FAIL", n, d) for n, ok, d in checks]
    st_lines = []
    st_ok = True
    if a.selftest and all((shot / n).is_file() for n in NAMES):
        for name, ok, detail in selftest(shot, a.repo):
            st_lines.append("%s %s: %s" % ("PASS" if ok else "FAIL", name, detail))
            print(st_lines[-1], flush=True)
            st_ok = st_ok and ok
    ok = all(c[1] for c in checks) and st_ok
    verdict = "PASS" if ok else "FAIL"
    txt = ["particles_gate verdict=%s" % verdict] + lines_out + st_lines
    (out / "particles-gate.txt").write_text("\n".join(txt) + "\n", encoding="utf-8")
    summary = ["## Item 384 Phase C 粒子层 / 体积光门禁：%s" % verdict, ""] + ["- " + l for l in (lines_out + st_lines)]
    (out / "particles-summary.md").write_text("\n".join(summary) + "\n", encoding="utf-8")
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(main())
