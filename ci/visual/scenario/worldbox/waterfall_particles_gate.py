#!/usr/bin/env python3
"""Item 426 门禁：世界域边缘瀑布粒子层（落点水花/水雾/丝状水束）——
「只水幕帧 vs 双开帧」的差分证明粒子可见、流动、关开关无残留，结构读数证明四类都在跑且池不越限，
全景英雄机位帧直接证明落点水花/雾气可见，外加源码守卫与五条反例自检。"""
from __future__ import annotations

import argparse
import json
import re
import shutil
import tempfile
from pathlib import Path

import numpy as np
from PIL import Image, ImageFilter

# 机位坐标（waterfall-particles.sh 里写死）：NEAR = 亮段近景机位（Item 426 打回后验证过，
# 六帧非黑 ≥0.99）；HERO = Item 426 新增全景机位（z=-594 抬头 10.6°，肩口白沫到落点整条瀑布）。
NEAR = (0.0, 16.0, -534.0, 0.0, -43.2)
HERO = (512.0, 34.0, -594.0, 0.0, -10.6)
HERO_NONBLACK_FLOOR = 0.85

# Item 426 返工：摩尔纹（超高频混叠）判据。去均值 + Hanning 窗后做 2D FFT，
# 统计径向归一化频率 r = sqrt(fx^2+fy^2)/0.5 >= MOIRE_R（波长 <= 4px）的能量占
# 除 DC 外总能量的比例；旧竖丝三正弦 20/34/48 rad/block 时四帧实测 0.107~0.254。
MOIRE_R = 0.5
MOIRE_MAX = 0.08
WATER_FRAMES = ["p-curtain.png", "p-on.png", "p-hero-curtain.png", "p-hero.png"]

SETS = ["p-off.png", "p-curtain.png", "p-on.png", "p-flow-a.png", "p-flow-b.png",
        "p-hero-curtain.png", "p-hero.png", "p-off-end.png"]


def load_rgb(path: Path) -> np.ndarray:
    return np.asarray(Image.open(str(path)).convert("RGB"), dtype=np.float64)

def luma(img: np.ndarray) -> np.ndarray:
    return 0.2126 * img[..., 0] + 0.7152 * img[..., 1] + 0.0722 * img[..., 2]

def nonblack(img: np.ndarray) -> float:
    return float((luma(img) > 6.0).mean())

def region_mask(a: np.ndarray, b: np.ndarray, thr: float = 6.0) -> np.ndarray:
    return np.abs(b - a).max(axis=2) > thr


def hf_energy_ratio(img: np.ndarray) -> float:
    """超高频（波长 <= 4px）能量占比：摩尔纹 / 高频竖丝混叠的数值指纹。"""
    y = luma(img)
    h, w = y.shape
    z = (y - y.mean()) * np.outer(np.hanning(h), np.hanning(w))
    sp = np.abs(np.fft.fftshift(np.fft.fft2(z))) ** 2
    fy = np.fft.fftshift(np.fft.fftfreq(h))[:, None]
    fx = np.fft.fftshift(np.fft.fftfreq(w))[None, :]
    r = np.sqrt(fx * fx + fy * fy) / 0.5
    return float(sp[r >= MOIRE_R].sum() / max(sp[r > 0].sum(), 1e-9))


def evaluate(shot: Path, repo: Path, verbose: bool = True):
    checks = []

    def check(name, ok, detail):
        ok = bool(ok)
        checks.append((name, ok, detail))
        if verbose:
            print("%s %s: %s" % ("PASS" if ok else "FAIL", name, detail), flush=True)

    missing = [n for n in SETS if not (shot / n).is_file()]
    if missing:
        check("图片齐全", False, "缺 " + ",".join(missing))
        return checks
    check("图片齐全", True, "%d 张" % len(SETS))

    imgs = {n: load_rgb(shot / n) for n in SETS}
    off = imgs["p-off.png"]
    curtain = imgs["p-curtain.png"]
    on = imgs["p-on.png"]
    h, w, _ = off.shape
    check("尺寸一致", all(im.shape == off.shape for im in imgs.values()), "%dx%d" % (w, h))
    nb = {n: nonblack(im) for n, im in imgs.items()}
    # 阈值与 shot_valid 的 0.99 对齐（three-cities.sh:92）：取景对了的画面幕面占九成、
    # 世界外虚空不露，亮段六帧都在 0.99 以上；旧机位那种 0.75 的画面必须判红。
    # 英雄帧例外：取景刻意包含落点区（背景是盘外虚空），非黑天然偏低，单独用实测下限。
    band = [v for n, v in nb.items() if n not in ("p-hero-curtain.png", "p-hero.png")]
    hero_v = [v for n, v in nb.items() if n in ("p-hero-curtain.png", "p-hero.png")]
    check("亮段画面非黑", all(v >= 0.99 for v in band),
          "最小=%.3f（%s）" % (min(band), min(nb, key=nb.get)))
    check("英雄帧非黑", all(v >= HERO_NONBLACK_FLOOR for v in hero_v),
          "最小=%.3f（下限 %.2f；落点区背景是盘外虚空）" % (min(hero_v), HERO_NONBLACK_FLOOR))

    # ---- 摩尔纹判据：水幕帧的超高频（波长 <=4px）功率占比 ----
    hf = {n: hf_energy_ratio(imgs[n]) for n in WATER_FRAMES}
    check("摩尔纹超高频占比", all(v <= MOIRE_MAX for v in hf.values()),
          "r>=%.1f 占比 %s（全部 <=%.2f）" % (MOIRE_R,
              " ".join("%s=%.3f" % (n.replace(".png", ""), v) for n, v in hf.items()), MOIRE_MAX))

    readings = ""
    rf = shot / "fx-readings.txt"
    if rf.is_file():
        readings = rf.read_text(encoding="utf-8", errors="replace")
    check("开关读数 开", "wpart=1" in readings, "fx-readings.txt 含 wpart=1")
    check("开关读数 关", "wpart=0" in readings, "fx-readings.txt 含 wpart=0")
    last_w = [ln for ln in readings.splitlines() if "wpart=" in ln]
    check("收尾读数关", bool(last_w) and "wpart=0" in last_w[-1],
          "最后一行含 wpart=0" if last_w and "wpart=0" in last_w[-1] else "缺收尾关读数")

    # ---- 结构读数：四类粒子计数 + 池硬上限 ----
    struct_ok, struct_detail = False, "没找到 瀑布粒子 结构读数行"
    cap_ok, cap_detail = False, ""
    mstruct = None
    for ln in readings.splitlines():
        if "瀑布粒子" in ln:
            mstruct = ln
    if mstruct:
        m = re.search(r"splash=(\d+)\s+mist=(\d+)\s+streak=(\d+)\s+crest=(\d+)\s+sheet=(\d+)\s+layers=(\d+)\s+active=(\d+)/(\d+)", mstruct)
        if m:
            splash, mist, streak, crest, sheet, layers, active, cap = (int(x) for x in m.groups())
            struct_ok = (splash > 0 and mist > 0 and streak > 0 and crest > 0
                         and sheet > 0 and layers >= 2)
            struct_detail = "splash=%d mist=%d streak=%d crest=%d sheet=%d layers=%d active=%d/%d" % (
                splash, mist, streak, crest, sheet, layers, active, cap)
            cap_ok = cap == 2000 and active <= 2000
            cap_detail = "池上限=%d（硬上限 2000），活跃=%d（≤上限）" % (cap, active)
        else:
            struct_detail = "结构读数行格式不匹配：" + mstruct
    check("结构读数五类齐全（含多层水幕块）", struct_ok, struct_detail)
    check("粒子池硬上限", cap_ok, cap_detail)

    # ---- 视觉：只水幕 vs 双开 = 粒子层自己的像素 ----
    reg = region_mask(curtain, on)
    n_reg = int(reg.sum())

    # ---- 像素水块状读感（Item 426 返工新增，郁酱要求：画面必须读起来是像素水）----
    # 度量：硬边率 = 区域里「与右邻或下邻差 >2」的像素占比。原版水纹素按屏幕像素格铺开 →
    # 画面是硬边小方块，硬边率很高；平滑渐变几乎没有硬边。阈值按云端真实帧标定：
    #   p-curtain=0.63 p-on=0.63（像素水，云端 2026-12-22 实测）
    #   高斯模糊 3px=0.11 / 线性渐变=0.00 / 区域外背景=0.04（平滑对照）
    # 英雄远景帧实测 0.33（格子被距离拉大到 4 格以上，硬边率天然变低），只做非黑判据、不参与本项。
    def hard_edge_rate(img, mask):
        rgb = img.astype(np.int16)
        dx = np.zeros(rgb.shape[:2], dtype=bool)
        dy = np.zeros(rgb.shape[:2], dtype=bool)
        dx[:, :-1] = np.abs(rgb[:, 1:] - rgb[:, :-1]).max(axis=2) > 2
        dy[:-1, :] = np.abs(rgb[1:] - rgb[:-1]).max(axis=2) > 2
        hard = mask & (dx | dy)
        if not mask.any():
            return 0.0
        return float(hard.sum()) / float(mask.sum())

    PIXEL_EDGE_MIN = 0.25
    edge = {
        "curtain": hard_edge_rate(imgs["p-curtain.png"], region_mask(off, imgs["p-curtain.png"])),
        "on": hard_edge_rate(imgs["p-on.png"], region_mask(off, imgs["p-on.png"])),
    }
    check("像素水块状读感", all(v >= PIXEL_EDGE_MIN for v in edge.values()),
          "硬边率 %s（下限 %.2f；平滑渐变约 0.00-0.11）"
          % (" ".join("%s=%.2f" % (k, v) for k, v in edge.items()), PIXEL_EDGE_MIN))

    # ---- 水幕必须是亮水（Item 426 返工新增的画风判据）----
    # 原版像素水是亮蓝白，瀑布落在海面上必须比海更亮；幕面被压成深蓝墙就是画风崩了。
    # 第一版真图实测幕面亮度 30.9 / 海面 107.3 = 0.29（判红），据此把幕面按原版水色提亮。
    lr = region_mask(off, imgs["p-curtain.png"])
    lc = float(luma(imgs["p-curtain.png"])[lr].mean())
    lo = float(luma(off)[lr].mean())
    bright_ratio = lc / max(lo, 1e-6)
    # 色相与亮度绑在同一条判据：幕面必须同时「比海亮」且「够蓝」。
    # 只抬亮度会把高亮纹素裁到纯白、色调映射压掉饱和度，换来「更亮更灰」——
    # 郁酱要的是原版水蓝，不是灰。海面 B/R 作色相基准，幕面 B/R 须达到其 60%。
    cb = imgs["p-curtain.png"][lr]
    ob = off[lr]
    br_c = float(cb[..., 2].mean()) / max(float(cb[..., 0].mean()), 1e-6)
    br_o = float(ob[..., 2].mean()) / max(float(ob[..., 0].mean()), 1e-6)
    hue_ok = br_c >= 0.6 * br_o
    check("水幕亮蓝（原版亮水：比海亮且够蓝）", bright_ratio >= 1.2 and hue_ok,
          "幕面/海面亮度 %.1f/%.1f=%.2f（≥1.20）｜幕面 B/R=%.2f，海面 B/R=%.2f，幕面须 ≥%.2f（海面 60%%）"
          % (lc, lo, bright_ratio, br_c, br_o, 0.6 * br_o))

    check("粒子区存在", n_reg >= 150,
          "只水幕/双开 差分像素=%d（≥150）" % n_reg)

    strong = region_mask(off, on, thr=60.0)
    n_strong = int(strong.sum())
    if n_strong >= 40:
        d_on = float(np.abs(on - off)[strong].mean())
        d_eo = float(np.abs(imgs["p-off-end.png"] - off)[strong].mean())
        ratio = d_eo / max(d_on, 1e-6)
        check("关开关无残留", ratio <= 0.60,
              "强水幕区 %d px｜关态收尾变化=%.2f / 双开自身变化=%.2f，比值=%.3f（≤0.60）"
              % (n_strong, d_eo, d_on, ratio))
    else:
        check("关开关无残留", False, "强水幕区过小（%d px < 40），无法确认关态无残留" % n_strong)

    if n_reg >= 40:
        flow_diff = region_mask(imgs["p-flow-a.png"], imgs["p-flow-b.png"])
        n_flow = int((flow_diff & reg).sum())
        frac = n_flow / max(1, n_reg)
        check("粒子流动", n_flow >= 30 and frac >= 0.10,
              "flow-a/flow-b 在粒子区变化像素=%d（占比 %.3f）" % (n_flow, frac))
        hl = luma(on) - luma(curtain)
        n_bright = int(((hl[reg] >= 10.0)).sum())
        check("粒子区提亮", n_bright >= 8,
              "粒子区 双开相对只水幕 提亮≥10 的像素=%d" % n_bright)
    else:
        check("粒子流动", False, "粒子区过小（%d px < 40），无法确认流动" % n_reg)
        check("粒子区提亮", False, "粒子区过小（%d px < 40）" % n_reg)

    # ---- Item 426 全景英雄机位：整条瀑布，落点水花/雾气直接可见 ----
    hero_c = imgs["p-hero-curtain.png"]
    hero = imgs["p-hero.png"]
    h_reg = region_mask(hero_c, hero)
    n_h_reg = int(h_reg.sum())
    check("英雄帧粒子区存在", n_h_reg >= 150,
          "全景 只水幕/双开 差分像素=%d（≥150）" % n_h_reg)
    if n_h_reg >= 40:
        h_hl = luma(hero) - luma(hero_c)
        n_h_bright = int(((h_hl[h_reg] >= 10.0)).sum())
        check("英雄帧水花雾气提亮", n_h_bright >= 25,
              "全景粒子区 双开相对只水幕 提亮≥10 的像素=%d（≥25）" % n_h_bright)
    else:
        check("英雄帧水花雾气提亮", False, "全景粒子区过小（%d px < 40）" % n_h_reg)

    # ---- 源码守卫 ----
    def src(rel):
        f = repo / rel
        return f.read_text(encoding="utf-8", errors="replace") if f.is_file() else ""

    wp = src("src/main/java/com/yumo233/worldbox/far/WaterfallParticles.java")
    check("池硬上限常量", "public static final int MAX_PARTICLES = 2000;" in wp,
          "WaterfallParticles.MAX_PARTICLES = 2000 写死")
    check("超上限复用最老", "stamps[i] < stamps[oldest]" in wp,
          "池满时按生成序号挑最老粒子复用，不新建")
    check("alpha 曲线沿用 425", "WaterfallCurtain.alphaAtDrop(t)" in wp,
          "粒子透明度取 WaterfallCurtain 的落差衰减曲线")

    wc = src("src/main/java/com/yumo233/worldbox/far/WaterfallCurtain.java")
    mtop = re.search(r"ALPHA_TOP\s*=\s*([\d.]+)f", wc)
    mbot = re.search(r"ALPHA_BOTTOM\s*=\s*([\d.]+)f", wc)
    malpha = re.search(r"float a\s*=\s*ALPHA_TOP\s*\+\s*\(\s*ALPHA_BOTTOM\s*-\s*ALPHA_TOP\s*\)\s*\*\s*t", wc)
    check("425 衰减曲线未动", bool(mtop) and bool(mbot) and bool(malpha),
          "ALPHA_TOP=%s / ALPHA_BOTTOM=%s / 递减表达式=%s"
          % (mtop.group(1) if mtop else "?", mbot.group(1) if mbot else "?", malpha is not None))

    wr = src("src/main/java/com/yumo233/worldbox/client/render/WaterfallParticlesRenderer.java")
    check("关开关零 GL 早退", "if (!ViewFx.waterfall() || !ViewFx.waterfallParticles())" in wr,
          "WaterfallParticlesRenderer.draw 首行门控")

    ftc = src("src/main/java/com/yumo233/worldbox/client/FarTerrainClient.java")
    check("粒子挂在水幕后画", "WaterfallParticlesRenderer.draw(modelView, wide);" in ftc,
          "drawWaterfall 在水幕 draw 之后调粒子层")
    check("池随世界重建", "WaterfallParticlesRenderer.upload(seaLevel(), map.size());" in ftc,
          "upload/release 接到换世界生命周期")

    vc = src("src/main/java/com/yumo233/worldbox/client/ViewCommands.java")
    check("命令口 waterfall-particles", '"waterfall-particles"' in vc,
          "/worldbox view fx water waterfall-particles on|off")

    cfg = src("src/main/java/com/yumo233/worldbox/Config.java")
    check("配置键存在", "sandbox.waterfallParticles" in cfg, "Config 里定义了 sandbox.waterfallParticles")

    sh = repo / "src/main/resources/assets/worldbox/shaders/core"
    jf = sh / "waterfall_particles.json"
    declared = set()
    if jf.is_file():
        try:
            declared = {u["name"] for u in json.loads(jf.read_text(encoding="utf-8")).get("uniforms", [])}
        except Exception as e:
            check("shader json 可解析", False, str(e))
    check("shader json 可解析", jf.is_file() and bool(declared), "uniforms=%d" % len(declared))
    undeclared = []
    for name in ("waterfall_particles.vsh", "waterfall_particles.fsh"):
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

    fsh = (sh / "waterfall.fsh").read_text(encoding="utf-8", errors="replace")

    # Item 426 返工：瀑布主体是多层翻滚水幕块（不再是贴图竖丝）
    check("多层翻滚水幕块（源码）", "TYPE_SHEET" in wp and "SHEET_LAYERS" in wp and "angleAt" in wp,
          "WaterfallParticles 有 TYPE_SHEET / 五层 / 翻滚角")
    check("水幕块带渲染器自转", "particles.angleAt(i)" in wr,
          "WaterfallParticlesRenderer 用 angleAt 旋转广告牌（风滚草式翻滚）")
    # Item 426 返工（像素水）：底幕改成直接采样原版水纹素 + 按屏幕像素格量化，
    # 正弦 / 值噪声 / 菲涅尔这些平滑渐变全部移除（owner：要像素水，不要平滑贴图）。
    check("底幕采样原版水纹素（源码）",
          "texture(Sampler0" in fsh and "floor(" in fsh and "vnoise" not in fsh and "hash21" not in fsh,
          "waterfall.fsh 用 Sampler0 原版水纹素 + floor 像素格，无值噪声/哈希渐变")

    return checks


def selftest(shot: Path, repo: Path):
    """四条反例：判据必须判红，否则门禁形同虚设。"""
    res = []
    if not all((shot / n).is_file() for n in SETS):
        return [("反例 素材不全", False, "缺图，无法自检")]
    base = {n: load_rgb(shot / n) for n in SETS}

    def copy_all(dst: Path):
        for n in SETS:
            shutil.copyfile(shot / n, dst / n)
        if (shot / "fx-readings.txt").is_file():
            (dst / "fx-readings.txt").write_text(
                (shot / "fx-readings.txt").read_text(encoding="utf-8", errors="replace"),
                encoding="utf-8")

    # 反例 A：双开帧其实没有粒子（换成只水幕帧）
    with tempfile.TemporaryDirectory() as td:
        dst = Path(td)
        copy_all(dst)
        Image.fromarray(base["p-curtain.png"].astype(np.uint8)).save(dst / "p-on.png")
        failed = [n for n, ok, _ in evaluate(dst, repo, verbose=False) if not ok]
        ok = any("粒子区存在" == n for n in failed)
        res.append(("反例A 报开却无粒子", ok, "判红判据=" + (",".join(failed[:3]) or "（无，门禁没拦住）")))

    # 反例 B：粒子静止（flow-b 换成 flow-a）
    with tempfile.TemporaryDirectory() as td:
        dst = Path(td)
        copy_all(dst)
        Image.fromarray(base["p-flow-a.png"].astype(np.uint8)).save(dst / "p-flow-b.png")
        failed = [n for n, ok, _ in evaluate(dst, repo, verbose=False) if not ok]
        ok = any("粒子流动" == n for n in failed)
        res.append(("反例B 粒子静止", ok, "判红判据=" + (",".join(failed[:3]) or "（无，门禁没拦住）")))

    # 反例 C：结构读数缺失（删掉 瀑布粒子 行）
    with tempfile.TemporaryDirectory() as td:
        dst = Path(td)
        copy_all(dst)
        rf = dst / "fx-readings.txt"
        rf.write_text("\n".join(ln for ln in rf.read_text(encoding="utf-8").splitlines()
                                  if "瀑布粒子" not in ln) + "\n", encoding="utf-8")
        failed = [n for n, ok, _ in evaluate(dst, repo, verbose=False) if not ok]
        ok = any("结构读数五类齐全" in n for n in failed)
        res.append(("反例C 结构读数缺失", ok, "判红判据=" + (",".join(failed[:3]) or "（无，门禁没拦住）")))

    # 反例 D：池超上限（结构读数改成 active=9999/9999）
    with tempfile.TemporaryDirectory() as td:
        dst = Path(td)
        copy_all(dst)
        rf = dst / "fx-readings.txt"
        txt = rf.read_text(encoding="utf-8")
        # 场景会把 瀑布粒子 结构行追加多次，门禁只读最后一行 —— 必须把所有
        # active= 出现处都改掉，否则反例 D 改的是第一行，门禁读的还是原行。
        txt, nsub = re.subn(r"active=\d+/\d+", "active=9999/9999", txt)
        if nsub > 0:
            rf.write_text(txt, encoding="utf-8")
            failed = [n for n, ok, _ in evaluate(dst, repo, verbose=False) if not ok]
            ok = any("粒子池硬上限" == n for n in failed)
            res.append(("反例D 池超上限", ok, "判红判据=" + (",".join(failed[:3]) or "（无，门禁没拦住）")))
        else:
            res.append(("反例D 池超上限", False, "读数里没有 active= 行，自检无法构造"))

    # 反例 E：往干净水幕帧注入 2px 周期高频竖丝（模拟摩尔纹）→ 摩尔纹判据必须判红
    with tempfile.TemporaryDirectory() as td:
        dst = Path(td)
        copy_all(dst)
        arr = base["p-on.png"].copy()
        xs = np.arange(arr.shape[1], dtype=np.float64)
        arr = np.clip(arr + (18.0 * np.cos(xs * np.pi)).ravel()[None, :, None], 0, 255)  # 周期 2px 光栅
        Image.fromarray(arr.astype(np.uint8)).save(dst / "p-on.png")
        failed = [n for n, ok, _ in evaluate(dst, repo, verbose=False) if not ok]
        ok = any("摩尔纹超高频占比" == n for n in failed)
        res.append(("反例E 注入高频竖丝", ok,
                    "判红判据=" + (",".join(failed[:3]) or "（无，门禁没拦住）")))

    # 反例 F：把水幕帧糊成平滑渐变（模拟回到「一块平滑贴图」的老毛病）→ 像素水块状读感必须判红
    with tempfile.TemporaryDirectory() as td:
        dst = Path(td)
        copy_all(dst)
        for name in ("p-curtain.png", "p-on.png"):
            im = Image.open(str(dst / name)).convert("RGB").filter(ImageFilter.GaussianBlur(3))
            im.save(dst / name)
        failed = [n for n, ok, _ in evaluate(dst, repo, verbose=False) if not ok]
        ok = any("像素水块状读感" == n for n in failed)
        res.append(("反例F 水幕糊成平滑渐变", ok,
                    "判红判据=" + (",".join(failed[:3]) or "（无，门禁没拦住）")))

    # 反例 G：把水幕整体压暗成深蓝墙（画风崩，海比瀑布亮）→ 「水幕比海亮」必须判红
    with tempfile.TemporaryDirectory() as td:
        dst = Path(td)
        copy_all(dst)
        for name in ("p-curtain.png", "p-on.png"):
            arr = np.asarray(Image.open(str(dst / name)).convert("RGB"), dtype=np.float64) * 0.45
            Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8)).save(dst / name)
        failed = [n for n, ok, _ in evaluate(dst, repo, verbose=False) if not ok]
        ok = any("水幕亮蓝（原版亮水：比海亮且够蓝）" == n for n in failed)
        res.append(("反例G 幕面压成深蓝墙", ok,
                    "判红判据=" + (",".join(failed[:3]) or "（无，门禁没拦住）")))

    # 反例 H：把幕面去饱和（向灰拉）但保持亮度 → 「水幕亮蓝」必须因色相判红。
    # 这条防的就是上一版「更亮更灰」：亮度还在、只是没了蓝调，必须被拦下。
    with tempfile.TemporaryDirectory() as td:
        dst = Path(td)
        copy_all(dst)
        for name in ("p-curtain.png", "p-on.png"):
            arr = np.asarray(Image.open(str(dst / name)).convert("RGB"), dtype=np.float64)
            g = luma(arr)[..., None]
            arr = arr * 0.15 + g * 0.85
            Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8)).save(dst / name)
        failed = [n for n, ok, _ in evaluate(dst, repo, verbose=False) if not ok]
        ok = any("水幕亮蓝（原版亮水：比海亮且够蓝）" == n for n in failed)
        res.append(("反例H 幕面去饱和成灰", ok,
                    "判红判据=" + (",".join(failed[:3]) or "（无，门禁没拦住）")))

    return res


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", default="build/cloud-waterfall-particles/shots")
    ap.add_argument("--out", default="build/cloud-waterfall-particles")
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
    txt = ["waterfall_particles_gate verdict=%s" % verdict] + lines_out + st_lines
    (out / "waterfall-particles-gate.txt").write_text("\n".join(txt) + "\n", encoding="utf-8")
    summary = ["## Item 426 世界域边缘瀑布粒子门禁：%s" % verdict, ""]
    summary += ["- " + l for l in (lines_out + st_lines)]
    (out / "waterfall-particles-summary.md").write_text("\n".join(summary) + "\n", encoding="utf-8")
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(main())
