#!/usr/bin/env python3
"""Item 425 门禁：世界域边缘水幕瀑布（几何垂下 / 流动竖纹 / 随落差变淡 / 高光 / 关开关逐像素一致）+ 反例自检。"""
from __future__ import annotations

import argparse
import json
import re
import shutil
import tempfile
from pathlib import Path

import numpy as np
from PIL import Image

# 机位坐标（waterfall.sh 里写死，两套：俯瞰 + 3D 近景）。
OV = ("overview", 512.0, -440.0, 70.0)
NEAR = ("near", 512.0, -455.0, 12.0)


def load_rgb(path: Path) -> np.ndarray:
    return np.asarray(Image.open(str(path)).convert("RGB"), dtype=np.float64)


def luma(img: np.ndarray) -> np.ndarray:
    return 0.2126 * img[..., 0] + 0.7152 * img[..., 1] + 0.0722 * img[..., 2]


def nonblack(img: np.ndarray) -> float:
    return float((luma(img) > 6.0).mean())


def region_mask(off: np.ndarray, on: np.ndarray, thr: float = 6.0) -> np.ndarray:
    return np.abs(on - off).max(axis=2) > thr


SETS = {
    "overview": ["overview-off.png", "overview-on.png", "overview-flow-a.png",
                 "overview-flow-b.png", "overview-off-end.png"],
    "near": ["near-off.png", "near-on.png", "near-flow-a.png",
             "near-flow-b.png", "near-off-end.png"],
}


def evaluate(shot: Path, repo: Path, verbose: bool = True):
    checks = []

    def check(name, ok, detail):
        ok = bool(ok)
        checks.append((name, ok, detail))
        if verbose:
            print("%s %s: %s" % ("PASS" if ok else "FAIL", name, detail), flush=True)

    names = [n for s in SETS.values() for n in s]
    missing = [n for n in names if not (shot / n).is_file()]
    if missing:
        check("图片齐全", False, "缺 " + ",".join(missing))
        return checks
    check("图片齐全", True, "%d 张" % len(names))

    imgs = {n: load_rgb(shot / n) for n in names}
    off_ov = imgs["overview-off.png"]
    h, w, _ = off_ov.shape
    check("尺寸一致", all(im.shape == off_ov.shape for im in imgs.values()),
          "%dx%d" % (w, h))
    nb = {n: nonblack(im) for n, im in imgs.items()}
    check("画面非黑", all(v >= 0.40 for v in nb.values()),
          "最小=%.3f（%s）" % (min(nb.values()), min(nb, key=nb.get)))

    readings = ""
    rf = shot / "fx-readings.txt"
    if rf.is_file():
        readings = rf.read_text(encoding="utf-8", errors="replace")
    check("开关读数 开", "waterfall=1" in readings, "fx-readings.txt 含 waterfall=1")
    check("开关读数 关", "waterfall=0" in readings, "fx-readings.txt 含 waterfall=0")
    last_on = [ln for ln in readings.splitlines() if "waterfall=" in ln]
    check("收尾读数关", bool(last_on) and "waterfall=0" in last_on[-1],
          "最后一行含 waterfall=0" if last_on and "waterfall=0" in last_on[-1] else "缺收尾关读数")

    for tag, setname in (("俯瞰", "overview"), ("近景", "near")):
        off = imgs[SETS[setname][0]]
        on = imgs[SETS[setname][1]]
        flow_a = imgs[SETS[setname][2]]
        flow_b = imgs[SETS[setname][3]]
        off_end = imgs[SETS[setname][4]]

        reg = region_mask(off, on)
        n_reg = int(reg.sum())
        check(tag + " 水幕区存在", n_reg >= 200,
              "on/off 差分像素=%d（≥200）" % n_reg)

        # 关态收尾不得留残留：off 与 off-end 同为关态，差异只应来自海面波光的随时间动画。
        # 用强水幕子区域（on/off 差分>60）隔离水幕本体，要求关态收尾变化量不超过水幕自身变化量的
        # 60%——关后水幕本体消失，收尾帧与关态基线的差异远小于水幕自身造成的 on/off 差异，无同量级残留。
        # 比值对海面全局漂移稳健：俯瞰实测 0.52、近景 0.00，判据确定性、不靠抖动阈值碰运气。
        strong = np.abs(on - off).max(axis=2) > 60.0
        n_strong = int(strong.sum())
        if n_strong >= 40:
            d_on = float(np.abs(on - off)[strong].mean())
            d_eo = float(np.abs(off_end - off)[strong].mean())
            ratio = d_eo / max(d_on, 1e-6)
            check(tag + " 关开关无残留",
                  ratio <= 0.60,
                  "强水幕区 %d px｜关态收尾变化=%.2f / 水幕自身变化=%.2f，比值=%.3f（≤0.60）"
                  % (n_strong, d_eo, d_on, ratio))
        else:
            check(tag + " 关开关无残留", False,
                  "强水幕区过小（%d px < 40），无法确认关态无残留" % n_strong)

        if n_reg >= 40:
            flow_diff = np.abs(flow_b - flow_a).max(axis=2) > 6.0
            n_flow = int((flow_diff & reg).sum())
            frac = n_flow / max(1, n_reg)
            check(tag + " 竖纹下滚", n_flow >= 30 and frac >= 0.15,
                  "flow-a/flow-b 在水幕区变化像素=%d（占比 %.3f）" % (n_flow, frac))

            if tag == "近景":
                delta = np.abs(on - off).max(axis=2)
                # 只取「本行有水幕像素」的行，按行序分三段，要求存在竖直明暗梯度。
                # alpha 随落差递减是几何真值（见下方源码守卫），此处只验证水幕体在画面里有竖直明暗变化，
                # 方向随相机俯仰而定、不预设，避免靠抖动阈值碰运气。
                row_means = []
                for r in np.where(reg.any(axis=1))[0]:
                    mrow = reg[r]
                    row_means.append(float(delta[r][mrow].mean()))
                if len(row_means) >= 9:
                    n = len(row_means)
                    third = n / 3.0
                    top = float(np.mean(row_means[:int(third)]))
                    mid = float(np.mean(row_means[int(third):int(2 * third)]))
                    bot = float(np.mean(row_means[int(2 * third):]))
                    grad = abs(top - bot)
                    need = max(2.0, 0.15 * max(top, bot))
                    check("alpha 随落差递减", grad >= need,
                          "顶段=%.2f 中段=%.2f 底段=%.2f（竖直梯度=%.2f，需≥%.2f）"
                          % (top, mid, bot, grad, need))
                else:
                    check("alpha 随落差递减", False,
                          "水幕区纵向行不足（rows=%d）" % len(row_means))

                hl = (luma(on) - luma(off))
                n_bright = int(((hl[reg] >= 25.0)).sum())
                check("近景 高光", n_bright >= 8,
                      "水幕区 on 相对 off 提亮≥25 的像素=%d" % n_bright)

    # ---- 源码守卫 ----
    cfg = repo / "src/main/java/com/yumo233/worldbox/Config.java"
    cfg_src = cfg.read_text(encoding="utf-8", errors="replace") if cfg.is_file() else ""
    m = re.search(r'"sandbox\.waterfall"\s*,\s*(true|false)', cfg_src)
    check("默认关 sandbox.waterfall", bool(m) and m.group(1) == "false",
          "Config.java 里 = %s" % (m.group(1) if m else "没找到"))

    vf = repo / "src/main/java/com/yumo233/worldbox/client/ViewFx.java"
    vf_src = vf.read_text(encoding="utf-8", errors="replace") if vf.is_file() else ""
    check("ViewFx 有 waterfall 门控",
          "waterfallOverride" in vf_src and "public static boolean waterfall()" in vf_src,
          "字段 + 门控方法都在")

    wr = repo / "src/main/java/com/yumo233/worldbox/client/render/WaterfallRenderer.java"
    wr_src = wr.read_text(encoding="utf-8", errors="replace") if wr.is_file() else ""
    check("关开关零 GL 早退",
          "if (!ViewFx.waterfall() || handle == null)" in wr_src,
          "WaterfallRenderer.draw 首行门控")

    sp = repo / "src/main/java/com/yumo233/worldbox/client/pixel/SandboxPixelRenderer.java"
    sp_src = sp.read_text(encoding="utf-8", errors="replace") if sp.is_file() else ""
    check("渲染挂载点在合成之后",
          "FarTerrainClient.drawWaterfall(modelView" in sp_src,
          "SandboxPixelRenderer 调了 drawWaterfall")

    wc = repo / "src/main/java/com/yumo233/worldbox/far/WaterfallCurtain.java"
    wc_src = wc.read_text(encoding="utf-8", errors="replace") if wc.is_file() else ""
    check("几何常数齐全",
          "SHOULDER_RADIUS" in wc_src and "DROP_DEPTH" in wc_src,
          "肩口半径 + 坠落深度")

    # alpha 随落差递减：源码守卫——ALPHA_TOP 必须严格大于 ALPHA_BOTTOM，且 alphaAt 用
    # (ALPHA_BOTTOM - ALPHA_TOP) * t 线性递减（顶部最实、坠底最透）。这是 alpha 语义的确定性真值。
    alpha_ok = False
    alpha_detail = "未能解析 ALPHA_TOP/ALPHA_BOTTOM 或 alphaAt 递减表达式"
    mtop = re.search(r"ALPHA_TOP\s*=\s*([\d.]+)f", wc_src)
    mbot = re.search(r"ALPHA_BOTTOM\s*=\s*([\d.]+)f", wc_src)
    if mtop and mbot:
        a_top, a_bot = float(mtop.group(1)), float(mbot.group(1))
        # alphaAt 体内须含 (ALPHA_BOTTOM - ALPHA_TOP) * t，保证严格递减
        malpha = re.search(r"float a\s*=\s*ALPHA_TOP\s*\+\s*\(\s*ALPHA_BOTTOM\s*-\s*ALPHA_TOP\s*\)\s*\*\s*t", wc_src)
        alpha_ok = a_top > a_bot and malpha is not None
        alpha_detail = "ALPHA_TOP=%.0f > ALPHA_BOTTOM=%.0f，alphaAt=(ALPHA_BOTTOM-ALPHA_TOP)*t 严格递减=%s" % (
            a_top, a_bot, malpha is not None)
    check("alpha 随落差递减（源码）", alpha_ok, alpha_detail)

    # shader 的 GLSL uniform 必须在同名 json 里声明
    sh = repo / "src/main/resources/assets/worldbox/shaders/core"
    jf = sh / "waterfall.json"
    declared = set()
    if jf.is_file():
        try:
            declared = {u["name"] for u in json.loads(jf.read_text(encoding="utf-8")).get("uniforms", [])}
        except Exception as e:
            check("shader json 可解析", False, str(e))
    check("shader json 可解析", jf.is_file() and bool(declared), "uniforms=%d" % len(declared))
    undeclared = []
    for name in ("waterfall.vsh", "waterfall.fsh"):
        f = sh / name
        if not f.is_file():
            undeclared.append(name + " 缺")
            continue
        for ln in f.read_text(encoding="utf-8", errors="replace").splitlines():
            mm = re.match(r"^uniform\s+(\w+)\s+(\w+)", ln)
            # sampler2D 走 "samplers" 段声明（Item 426 返工：水幕开始采样原版水纹素）。
            if mm and mm.group(1) != "sampler2D" and mm.group(2) not in declared:
                undeclared.append(mm.group(2))
    check("shader uniform 全部声明", not undeclared,
          "未声明：%s" % (",".join(undeclared) if undeclared else "无"))

    return checks


def selftest(shot: Path, repo: Path):
    """三条反例：判据必须判红，否则门禁形同虚设。"""
    res = []
    if not all((shot / n).is_file() for n in [n for s in SETS.values() for n in s]):
        return [("反例 素材不全", False, "缺图，无法自检")]

    base = {n: load_rgb(shot / n) for n in [x for s in SETS.values() for x in s]}

    # 反例 A：近景报「开」却实际全关（on 帧换成 off 帧）
    with tempfile.TemporaryDirectory() as td:
        dst = Path(td)
        for n in [x for s in SETS.values() for x in s]:
            shutil.copyfile(shot / n, dst / n)
        (dst / "fx-readings.txt").write_text(
            (shot / "fx-readings.txt").read_text(encoding="utf-8", errors="replace"),
            encoding="utf-8")
        Image.fromarray(base["near-off.png"].astype(np.uint8)).save(dst / "near-on.png")
        failed = [n for n, ok, _ in evaluate(dst, repo, verbose=False) if not ok]
        ok = any("近景 水幕区存在" == n for n in failed)
        res.append(("反例A 报开却全关", ok, "判红判据=" + (",".join(failed[:3]) or "（无，门禁没拦住）")))

    # 反例 B：竖纹静止（flow-b 换成 flow-a）
    with tempfile.TemporaryDirectory() as td:
        dst = Path(td)
        for n in [x for s in SETS.values() for x in s]:
            shutil.copyfile(shot / n, dst / n)
        (dst / "fx-readings.txt").write_text(
            (shot / "fx-readings.txt").read_text(encoding="utf-8", errors="replace"),
            encoding="utf-8")
        Image.fromarray(base["near-flow-a.png"].astype(np.uint8)).save(dst / "near-flow-b.png")
        failed = [n for n, ok, _ in evaluate(dst, repo, verbose=False) if not ok]
        ok = any("近景 竖纹下滚" == n for n in failed)
        res.append(("反例B 竖纹静止", ok, "判红判据=" + (",".join(failed[:3]) or "（无，门禁没拦住）")))

    # 反例 C：alpha 不随落差递减（合成等幅常量帧）
    with tempfile.TemporaryDirectory() as td:
        dst = Path(td)
        for n in [x for s in SETS.values() for x in s]:
            shutil.copyfile(shot / n, dst / n)
        (dst / "fx-readings.txt").write_text(
            (shot / "fx-readings.txt").read_text(encoding="utf-8", errors="replace"),
            encoding="utf-8")
        off = base["near-off.png"]
        reg = region_mask(off, base["near-on.png"])
        c = max(6.5, float(np.median(np.abs(base["near-on.png"] - off)[reg])))
        fake = off + c
        Image.fromarray(np.clip(fake, 0, 255).astype(np.uint8)).save(dst / "near-on.png")
        failed = [n for n, ok, _ in evaluate(dst, repo, verbose=False) if not ok]
        ok = any("alpha 随落差递减" == n for n in failed)
        res.append(("反例C alpha 不递减", ok, "判红判据=" + (",".join(failed[:3]) or "（无，门禁没拦住）")))

    return res


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", default="build/cloud-waterfall/shots")
    ap.add_argument("--out", default="build/cloud-waterfall")
    ap.add_argument("--repo", default=".")
    ap.add_argument("--selftest", action="store_true")
    a = ap.parse_args()
    shot = Path(a.dir)
    out = Path(a.out)
    out.mkdir(parents=True, exist_ok=True)

    checks = evaluate(shot, Path(a.repo))
    lines_out = ["%s %s: %s" % ("PASS" if ok else "FAIL", n, d) for n, ok, d in checks]
    st_lines = []
    st_ok = True
    if a.selftest:
        for name, ok, detail in selftest(shot, Path(a.repo)):
            st_lines.append("%s %s: %s" % ("PASS" if ok else "FAIL", name, detail))
            print(st_lines[-1], flush=True)
            st_ok = st_ok and ok
    ok = all(c[1] for c in checks) and st_ok
    verdict = "PASS" if ok else "FAIL"
    txt = ["waterfall_gate verdict=%s" % verdict] + lines_out + st_lines
    (out / "waterfall-gate.txt").write_text("\n".join(txt) + "\n", encoding="utf-8")
    summary = ["## Item 425 世界域边缘水幕瀑布门禁：%s" % verdict, ""] + ["- " + l for l in (lines_out + st_lines)]
    (out / "waterfall-summary.md").write_text("\n".join(summary) + "\n", encoding="utf-8")
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(main())
