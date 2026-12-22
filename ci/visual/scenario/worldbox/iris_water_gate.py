#!/usr/bin/env python3
"""Item 428 判据：Iris 光影下「棋盘外海洋环带 = 原版海水」+「自有后处理器仍生效」。

在 iris_gate.py（Item 384 旧判据，一条不减）之后跑，只加新断言：

  1. 日志有 `[worldbox-ocean] 环带海水已生成 ... 环带宽 512 格（32 区块）...`
     —— 服务端真的在棋盘外环带铺了原版海水方块，且环带宽就是拍板的 N=32 区块（512 格）；
  2. 日志有 `[worldbox-postfx] post chain 载入` 且至少有首帧与后续帧（n=1 与 n>=100）两条
     `frame n=` 行 —— PostFxLayer 的 PostChain 在光影下仍在每帧跑（后处理器保留）；
 3. 三张图都能测到探针象限（Item 428 象限探针：Probe>1.5 只把左上 1/4 染洋红）：
    magenta_frac 落在 [0.15, 0.40] —— 后处理 pass 真的写到了主帧上（不只是日志说跑过）；
  3b. Item 522 返工：成品交付图（shots/deliver/iris-*.png，探针关着拍的）四张都要有，
     magenta_frac < 0.01 —— 给郁酱过目的图里不许再有那块探针紫；
  4. iris-sea.png（站在棋盘外环带的上空俯视海面）：去掉探针洋红像素后，水面像素占比
     water_frac >= 0.25、水面亮度方差 sea_lum_std >= 2.0 —— 环带海水被原版/Iris 水体管线
     渲染出来了（没有水方块的旧对照帧这里只有 0.1278，判红）；
  5. 无光影失败/崩溃标记。

说明：远海图（iris-far.png）的海平面带仍只记录、不断言 —— 远景 LOD 走自有渲染管线，
在 Iris 下会被光影包的程序遮罩（见 docs/reports/item428-iris-water-band-impl.md 的路线分析），
因此远海带没有可信的可断言读数，不写成假断言。
"""
import argparse
import json
import os
import re
import sys

import numpy as np
from PIL import Image

SEA_FRAC_MIN = 0.25
SEA_LUM_STD_MIN = 2.0
PROBE_FRAC_MIN = 0.15
PROBE_FRAC_MAX = 0.40
DELIVER_MAGENTA_MAX = 0.01
RING_WIDTH_BLOCKS = 512
RING_WIDTH_CHUNKS = 32

# Item 522 返工：接缝 / LOD 水体 / 近景原版水新判据。只新增，不改旧阈值（SEA_FRAC_MIN 等一字未动）。
SEAM_NEAR_WATER_MIN = 0.15   # 接缝图下半幅：近处原版水方块环带
SEAM_FAR_WATER_MIN = 0.02    # 接缝图中段：远处 LOD 海面（薄薄一条靠地平线，阈值放低只求「在场」）
SEAM_WATER_FRAC_MIN = 0.25   # 接缝图整帧水面占比（原版+LOD 合起来）
LOD_WATER_FRAC_MIN = 0.15    # LOD 水体图：蓝色水体像素占比（机位已挪进环带拍真水，不再是域外雾）
WATENEAR_WATER_FRAC_MIN = 0.25  # 近景原版水图：水面占比
WATENEAR_LUM_STD_MIN = 2.0   # 近景原版水图：水面有明暗变化
# Item 522 返工 v3（郁酱亲眼看图后）：浅蓝雾/天空不再算水。
# 实测：域外雾/天 (135,145,155) 的蓝度 (b-r)/b=0.13，天空 (145,165,179)=0.19；
# 真水（原版水方块与 LOD 海面）(59,101,124)=0.52、(84,111,142)=0.41、(88,119,144)=0.39。
# 0.25 这条线把两者完全分开：雾/天像素 0 个算水，真水几乎全保留（实测 sea 0.6849→0.6847）。
BLUE_SAT_MIN = 0.25        # 蓝色水体像素的最小蓝度 (b-r)/b
BLUE_MEAN_MIN = 60.0       # 水面像素蓝通道均值下限（真水实测 107~137）
BLUE_MEAN_MAX = 170.0      # 上限：实测真水 107~136（近景水面高光处单行可到 157），留余量给高光
FAR_WATER_FRAC_MIN = 0.15  # 远海图（已挪进环带）：整帧蓝色水体占比下限
FAR_LOWER_WATER_MIN = 0.25  # 远海图下半幅：蓝色水体占比（俯视机位的下半幅必须是真水，不能是上半天蓝）


def water_mask(arr):
    """水面像素：旧规则 + 蓝度下限。旧规则只要求 b>=r+12，把浅蓝雾/天也算成水（假阳性）。

    新增 (b-r) >= BLUE_SAT_MIN*b：雾/天空蓝度 0.13~0.19 全部判红，真水蓝度 0.39~0.66 保留。
    """
    r, g, b = arr[:, :, 0], arr[:, :, 1], arr[:, :, 2]
    lum = 0.299 * r + 0.587 * g + 0.114 * b
    mag = magenta_mask(arr)
    return (~mag) & (b >= r + 12.0) & (b >= g + 4.0) & (b >= 50.0) & (lum <= 150.0) \
        & ((b - r) >= BLUE_SAT_MIN * b)


def loose_water_mask(arr):
    """旧规则（不含蓝度下限）：只用来记录对比，不再作为判据。"""
    r, g, b = arr[:, :, 0], arr[:, :, 1], arr[:, :, 2]
    lum = 0.299 * r + 0.587 * g + 0.114 * b
    mag = magenta_mask(arr)
    return (~mag) & (b >= r + 12.0) & (b >= g + 4.0) & (b >= 50.0) & (lum <= 150.0)


def magenta_mask(arr):
    r, g, b = arr[:, :, 0], arr[:, :, 1], arr[:, :, 2]
    return (r >= 200.0) & (g <= 60.0) & (b >= 200.0)


def sea_metrics(arr):
    """whole 帧统计：探针洋红占比；蓝色水体占比/蓝通道均值/亮度方差。"""
    r, g, b = arr[:, :, 0], arr[:, :, 1], arr[:, :, 2]
    lum = 0.299 * r + 0.587 * g + 0.114 * b
    mag = magenta_mask(arr)
    water = water_mask(arr)
    loose = loose_water_mask(arr)
    total = float(arr.shape[0] * arr.shape[1])
    wl = lum[water]
    return {
        "magenta_frac": round(float(mag.sum()) / total, 4),
        "water_frac": round(float(water.sum()) / total, 4),
        "water_pixels": int(water.sum()),
        "loose_water_frac": round(float(loose.sum()) / total, 4),
        "sea_lum_mean": round(float(wl.mean()), 2) if wl.size else 0.0,
        "sea_lum_std": round(float(wl.std()), 2) if wl.size else 0.0,
        "blue_mean": round(float(b[water].mean()), 2) if wl.size else 0.0,
        "blue_frac": round(float(water.sum()) / total, 4),
        "whole_mean_lum": round(float(lum.mean()), 2),
    }


def region_water(arr, y0_frac, y1_frac):
    """取纵向 [y0_frac, y1_frac) 的横条，返回蓝色水体占比与水面亮度方差。"""
    h = arr.shape[0]
    band = arr[int(h * y0_frac):int(h * y1_frac), :, :]
    r, g, b = band[:, :, 0], band[:, :, 1], band[:, :, 2]
    lum = 0.299 * r + 0.587 * g + 0.114 * b
    mag = magenta_mask(band)
    water = water_mask(band)
    n = max(1.0, float(band.shape[0] * band.shape[1]) - float(mag.sum()))
    wl = lum[water]
    return {"water_frac": round(float(water.sum()) / n, 4),
            "sea_lum_mean": round(float(wl.mean()), 2) if wl.size else 0.0,
            "sea_lum_std": round(float(wl.std()), 2) if wl.size else 0.0,
            "blue_mean": round(float(b[water].mean()), 2) if b[water].size else 0.0,
            "blue_frac": round(float(water.sum()) / n, 4),
            "water_pixels": int(water.sum())}


def horizon_frac(arr):
    """从下往上扫，返回最顶上一行水面像素的纵向位置（0=顶,1=底）；没有水返回 None。"""
    h = arr.shape[0]
    for yy in range(h - 1, -1, -1):
        row = arr[yy]
        r, g, b = row[:, 0], row[:, 1], row[:, 2]
        lum = 0.299 * r + 0.587 * g + 0.114 * b
        mag = magenta_mask(row[None, :, :])
        water = water_mask(row[None, :, :])
        if water.any():
            return round(yy / float(h), 4)
    return None


def read_tail(path, nbytes=4_000_000):
    try:
        with open(path, "rb") as handle:
            handle.seek(0, os.SEEK_END)
            size = handle.tell()
            handle.seek(max(0, size - nbytes))
            blob = handle.read()
    except OSError:
        return ""
    for enc in ("utf-8", "gb18030"):
        try:
            return blob.decode(enc)
        except UnicodeDecodeError:
            continue
    return blob.decode("utf-8", "replace")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--dir", required=True)
    parser.add_argument("--out", required=True)
    parser.add_argument("--repo-root", default=".")
    args = parser.parse_args()
    shot_dir, out_dir, repo_root = args.dir, args.out, args.repo_root

    readings = {}
    for cand in (os.path.join(shot_dir, "readings.json"), os.path.join(out_dir, "readings.json")):
        if os.path.exists(cand):
            try:
                with open(cand, encoding="utf-8") as handle:
                    readings = json.load(handle)
                break
            except (OSError, ValueError):
                pass

    log_path = None
    for cand in (os.environ.get("VB_RUN_LOG"), os.path.join(out_dir, "client.log"),
                 os.path.join(repo_root, "run", "client.log"),
                 os.path.join(shot_dir, "client.log"), readings.get("log_path")):
        if cand and os.path.exists(cand):
            log_path = cand
            break
    log_text = read_tail(log_path) if log_path else ""

    lines = []
    fails = []

    def check(ok, text):
        lines.append(("PASS " if ok else "FAIL ") + text)
        if not ok:
            fails.append(text)
        return ok

    # 1. 环带海水真的生成了，环带宽就是 N=32 区块 / 512 格。
    ocean = re.search(r"\[worldbox-ocean\] 环带海水已生成[^\n]*", log_text)
    check(ocean is not None, "日志有环带海水生成留痕：%s" % (ocean.group(0).strip() if ocean else "无"))
    ring_ok = ocean is not None and ("环带宽 %d 格（%d 区块）" % (RING_WIDTH_BLOCKS, RING_WIDTH_CHUNKS)) in ocean.group(0)
    check(ring_ok, "环带宽 = N=%d 区块（%d 格）：%s" % (RING_WIDTH_CHUNKS, RING_WIDTH_BLOCKS,
                 (ocean.group(0).strip() if ocean else "无")))
    sea_level_ok = ocean is not None and ("水面 y=66" in ocean.group(0))
    check(sea_level_ok, "环带水面 y=66（海平面）：%s" % (ocean.group(0).strip() if ocean else "无"))

    # 2. 后处理器仍在跑（PostChain 载入 + 至少首帧与后续帧）。
    post_load = re.search(r"\[worldbox-postfx\] post chain 载入[^\n]*", log_text)
    check(post_load is not None, "日志有后处理链载入：%s" % (post_load.group(0).strip() if post_load else "无"))
    frame_ns = sorted(set(int(m) for m in re.findall(r"\[worldbox-postfx\] frame n=(\d+)", log_text)))
    check(any(n == 1 for n in frame_ns), "后处理首帧有留痕 n=1：%s" % (frame_ns[:6] or "无"))
    check(any(n >= 100 for n in frame_ns),
          "后处理持续在跑（有 n>=100 的帧留痕）：%s" % (frame_ns[-4:] or "无"))

    bad_markers = [r"Failed to create shader rendering pipeline", r"disabling shaders",
                   r"---- Minecraft Crash Report ----", r"EXCEPTION_ACCESS_VIOLATION"]
    bad_hits = [m for m in bad_markers if re.search(m, log_text, re.I)]
    check(not bad_hits, "日志无光影失败/崩溃标记：%s" % (bad_hits if bad_hits else "干净"))

    # 3/4. 截图：三张都要有探针象限；海面图要量到被渲染的水面像素。
    stats = {}
    for name in ("iris-overview.png", "iris-near.png", "iris-sea.png", "iris-far.png",
                 "iris-seam.png", "iris-lod.png", "iris-watenear.png"):
        path = os.path.join(shot_dir, name)
        exists = os.path.exists(path) and os.path.getsize(path) > 1000
        check(exists, "截图存在且非空：%s" % path)
        if not exists:
            continue
        try:
            with Image.open(path) as img:
                arr = np.asarray(img.convert("RGB"), dtype=np.float32)
        except Exception as exc:  # noqa: BLE001
            check(False, "截图 %s 无法解码：%s" % (name, exc))
            continue
        m = sea_metrics(arr)
        stats[name] = m
        check(PROBE_FRAC_MIN <= m["magenta_frac"] <= PROBE_FRAC_MAX,
              "%s 探针象限可见（后处理画到了主帧）：magenta_frac=%.4f (%.2f~%.2f)"
              % (name, m["magenta_frac"], PROBE_FRAC_MIN, PROBE_FRAC_MAX))

    sea = stats.get("iris-sea.png")

    # Item 522：成品交付图（探针关掉后拍的，放 shots/deliver/）必须没有探针洋红。
    deliver_stats = {}
    deliver_dir = os.path.join(shot_dir, "deliver")
    for name in ("iris-overview.png", "iris-near.png", "iris-sea.png", "iris-far.png",
                 "iris-seam.png", "iris-lod.png", "iris-watenear.png"):
        path = os.path.join(deliver_dir, name)
        exists = os.path.exists(path) and os.path.getsize(path) > 1000
        check(exists, "成品交付图存在且非空：%s" % path)
        if not exists:
            continue
        try:
            with Image.open(path) as img:
                d_arr = np.asarray(img.convert("RGB"), dtype=np.float32)
        except Exception as exc:  # noqa: BLE001
            check(False, "成品交付图 %s 无法解码：%s" % (name, exc))
            continue
        dm = sea_metrics(d_arr)
        deliver_stats[name] = dm
        check(dm["magenta_frac"] < DELIVER_MAGENTA_MAX,
              "%s 成品图无探针紫块：magenta_frac=%.4f (<%.2f)"
              % (name, dm["magenta_frac"], DELIVER_MAGENTA_MAX))

    if sea is not None:
        check(sea["water_frac"] >= SEA_FRAC_MIN,
              "海面图量到被渲染的海水：water_frac=%.4f (>=%.2f) 松判据=%.4f"
              % (sea["water_frac"], SEA_FRAC_MIN, sea["loose_water_frac"]))
        check(BLUE_MEAN_MIN <= sea["blue_mean"] <= BLUE_MEAN_MAX,
              "海面图水面蓝通道均值落在真水区间：blue_mean=%.1f (%.1f~%.1f)"
              % (sea["blue_mean"], BLUE_MEAN_MIN, BLUE_MEAN_MAX))
        check(sea["sea_lum_std"] >= SEA_LUM_STD_MIN,
              "海面有明暗变化（不是纯色块）：sea_lum_std=%.2f (>=%.2f) sea_lum_mean=%.1f"
              % (sea["sea_lum_std"], SEA_LUM_STD_MIN, sea["sea_lum_mean"]))

    # Item 522 返工：LOD 海面 draw 日志（证明 LOD 海面真的在画，而不只是代码里有这条路径）。
    lod_draw = re.search(r"\[worldbox\] 光影下画远景海面 LOD[^\n]*", log_text)
    check(lod_draw is not None,
          "日志有 LOD 海面 draw 留痕：[worldbox] 光影下画远景海面 LOD：%s"
          % (lod_draw.group(0).strip() if lod_draw else "无"))

    seam = stats.get("iris-seam.png")
    lod = stats.get("iris-lod.png")
    watenear = stats.get("iris-watenear.png")
    seam_regions = {}

    # 接缝图：近处原版水（下半幅）与远处 LOD 海面（中段）都得有水面像素。
    seam_path = os.path.join(shot_dir, "iris-seam.png")
    if os.path.exists(seam_path):
        try:
            with Image.open(seam_path) as img:
                s_arr = np.asarray(img.convert("RGB"), dtype=np.float32)
            near = region_water(s_arr, 0.60, 1.0)
            far = region_water(s_arr, 0.25, 0.55)
            seam_regions = {"near": near, "far": far, "horizon": horizon_frac(s_arr)}
            check(sea_metrics(s_arr)["water_frac"] >= SEAM_WATER_FRAC_MIN,
                  "接缝图整帧有水面（原版+LOD）：water_frac=%.4f (>=%.2f)"
                  % (sea_metrics(s_arr)["water_frac"], SEAM_WATER_FRAC_MIN))
            check(near["water_frac"] >= SEAM_NEAR_WATER_MIN,
                  "接缝图下半幅量到近处原版水方块：water_frac=%.4f (>=%.2f)"
                  % (near["water_frac"], SEAM_NEAR_WATER_MIN))
            check(far["water_frac"] >= SEAM_FAR_WATER_MIN,
                  "接缝图中段量到远处 LOD 海面：water_frac=%.4f (>=%.2f)"
                  % (far["water_frac"], SEAM_FAR_WATER_MIN))
            check(BLUE_MEAN_MIN <= sea_metrics(s_arr)["blue_mean"] <= BLUE_MEAN_MAX,
                  "接缝图水面蓝通道均值落在真水区间：blue_mean=%.1f (%.1f~%.1f)"
                  % (sea_metrics(s_arr)["blue_mean"], BLUE_MEAN_MIN, BLUE_MEAN_MAX))
        except Exception as exc:  # noqa: BLE001
            check(False, "接缝图无法解码：%s" % exc)
    else:
        check(False, "接缝图不存在：%s" % seam_path)

    # LOD 水体图：LOD 海面像素占比（证明 LOD 水面在画面里，不是只有天空）。
    if lod is not None:
        check(lod["water_frac"] >= LOD_WATER_FRAC_MIN,
              "LOD 水体图量到 LOD 海面：water_frac=%.4f (>=%.2f) blue_mean=%.1f"
              % (lod["water_frac"], LOD_WATER_FRAC_MIN, lod["blue_mean"]))
        check(BLUE_MEAN_MIN <= lod["blue_mean"] <= BLUE_MEAN_MAX,
              "LOD 水体图水面蓝通道均值落在真水区间：blue_mean=%.1f (%.1f~%.1f)"
              % (lod["blue_mean"], BLUE_MEAN_MIN, BLUE_MEAN_MAX))
        check(lod["water_frac"] >= lod["loose_water_frac"] * 0.5,
              "LOD 水体图不是浅蓝雾凑数：蓝水占比=%.4f 松判据=%.4f（比值>=0.5）"
              % (lod["water_frac"], lod["loose_water_frac"]))
    far = stats.get("iris-far.png")
    if far is not None:
        check(far["water_frac"] >= FAR_WATER_FRAC_MIN,
              "远海图量到真水：water_frac=%.4f (>=%.2f) 松判据=%.4f blue_mean=%.1f"
              % (far["water_frac"], FAR_WATER_FRAC_MIN, far["loose_water_frac"], far["blue_mean"]))
        check(BLUE_MEAN_MIN <= far["blue_mean"] <= BLUE_MEAN_MAX,
              "远海图水面蓝通道均值落在真水区间：blue_mean=%.1f (%.1f~%.1f)"
              % (far["blue_mean"], BLUE_MEAN_MIN, BLUE_MEAN_MAX))
        check(far["water_frac"] >= far["loose_water_frac"] * 0.5,
              "远海图不是浅蓝雾凑数：蓝水占比=%.4f 松判据=%.4f（比值>=0.5）"
              % (far["water_frac"], far["loose_water_frac"]))
    # 近景原版水图：水面占比 + 明暗变化（1 格水方块的水面）。
    if watenear is not None:
        check(watenear["water_frac"] >= WATENEAR_WATER_FRAC_MIN,
              "近景原版水图量到水面：water_frac=%.4f (>=%.2f)"
              % (watenear["water_frac"], WATENEAR_WATER_FRAC_MIN))
        check(watenear["sea_lum_std"] >= WATENEAR_LUM_STD_MIN,
              "近景原版水图水面有明暗变化：sea_lum_std=%.2f (>=%.2f)"
              % (watenear["sea_lum_std"], WATENEAR_LUM_STD_MIN))

    # Item 522 返工 v3：far/lod 的「蓝水占比」再补一条下半幅下限——这两张图上半幅可能含天
    # （天空在部分光影下偏蓝），下半幅朝水才是铁证：地平线以下必须有蓝色水体。
    for name, key in (("iris-far.png", "far"), ("iris-lod.png", "lod")):
        p = os.path.join(shot_dir, name)
        if not os.path.exists(p):
            continue
        try:
            with Image.open(p) as img:
                a = np.asarray(img.convert("RGB"), dtype=np.float32)
            rb = region_water(a, 0.55, 1.0)
            check(rb["water_frac"] >= FAR_LOWER_WATER_MIN,
                  "%s 下半幅有蓝色水体（地平线以下）：water_frac=%.4f (>=%.2f)"
                  % (name, rb["water_frac"], FAR_LOWER_WATER_MIN))
        except Exception as exc:  # noqa: BLE001
            check(False, "%s 无法解码：%s" % (name, exc))

    # Item 522 返工 v3：远海机位已挪进环带（1288,100,512），地平线下方带 = 远景 LOD 海面
    # 区域，整帧有蓝色水体才算数——旧版停在域外拍雾、靠松判据蒙混的时代已结束。
    far_band = None
    far_path = os.path.join(shot_dir, "iris-far.png")
    if os.path.exists(far_path):
        try:
            with Image.open(far_path) as img:
                far_arr = np.asarray(img.convert("RGB"), dtype=np.float32)
            hh = far_arr.shape[0]
            band = far_arr[int(hh * 0.30):int(hh * 0.60), :, :]
            br, bg, bb = band[:, :, 0], band[:, :, 1], band[:, :, 2]
            blum = 0.299 * br + 0.587 * bg + 0.114 * bb
            bmag = magenta_mask(band)
            bwater = (~bmag) & (bb >= br + 12.0) & (bb >= bg + 4.0) & (bb >= 50.0) & (blum <= 150.0)
            bn = float(band.shape[0] * band.shape[1])
            far_band = {
                "water_frac": round(float(bwater.sum()) / bn, 4),
                "magenta_frac": round(float(bmag.sum()) / bn, 4),
                "mean_rgb": [round(float(band[:, :, i].mean()), 1) for i in range(3)],
                "mean_lum": round(float(blum.mean()), 2),
                "blue_mean": round(float(bb[bwater].mean()), 2) if bwater.any() else 0.0,
            }
        except Exception as exc:  # noqa: BLE001
            check(False, "远海图无法解码：%s" % exc)

    gate = {
        "verdict": "PASS" if not fails else "FAIL",
        "client_log": log_path,
        "log_checks": {
            "ocean_band_generated": ocean is not None,
            "ocean_ring_width": ring_ok,
            "ocean_water_level": sea_level_ok,
            "postfx_loaded": post_load is not None,
            "postfx_frames": frame_ns[-6:],
            "no_failure_markers": not bad_hits,
            "lod_ocean_draw": lod_draw is not None,
            "lod_ocean_draw_line": lod_draw.group(0).strip() if lod_draw else None,
        },
        "shots": stats,
        "deliver_shots": deliver_stats,
        "seam_regions": seam_regions,
        "far_band": far_band,
       "thresholds": {"SEA_FRAC_MIN": SEA_FRAC_MIN, "SEA_LUM_STD_MIN": SEA_LUM_STD_MIN,
                       "PROBE_FRAC_MIN": PROBE_FRAC_MIN, "PROBE_FRAC_MAX": PROBE_FRAC_MAX,
                       "DELIVER_MAGENTA_MAX": DELIVER_MAGENTA_MAX,
                       "BLUE_SAT_MIN": BLUE_SAT_MIN, "BLUE_MEAN_MIN": BLUE_MEAN_MIN,
                       "BLUE_MEAN_MAX": BLUE_MEAN_MAX, "FAR_WATER_FRAC_MIN": FAR_WATER_FRAC_MIN,
                       "SEAM_WATER_FRAC_MIN": SEAM_WATER_FRAC_MIN,
                       "SEAM_NEAR_WATER_MIN": SEAM_NEAR_WATER_MIN,
                       "SEAM_FAR_WATER_MIN": SEAM_FAR_WATER_MIN,
                       "LOD_WATER_FRAC_MIN": LOD_WATER_FRAC_MIN,
                       "WATENEAR_WATER_FRAC_MIN": WATENEAR_WATER_FRAC_MIN,
                       "WATENEAR_LUM_STD_MIN": WATENEAR_LUM_STD_MIN,
                       "RING_WIDTH_BLOCKS": RING_WIDTH_BLOCKS, "RING_WIDTH_CHUNKS": RING_WIDTH_CHUNKS},
        "fails": fails,
    }

    out_readings = dict(readings) if readings else {}
    out_readings["water_gate"] = gate
    for path in (os.path.join(out_dir, "readings.json"), os.path.join(shot_dir, "readings.json")):
        try:
            with open(path, "w", encoding="utf-8") as handle:
                json.dump(out_readings, handle, ensure_ascii=False, indent=2)
        except OSError:
            pass

    with open(os.path.join(out_dir, "iris-water-gate.txt"), "w", encoding="utf-8") as handle:
        handle.write("\n".join(lines) + "\n")
        handle.write("verdict=%s\n" % gate["verdict"])
    with open(os.path.join(out_dir, "iris-water-gate-summary.md"), "w", encoding="utf-8") as handle:
        handle.write("### Iris 环带海水 + 后处理 gate (Item 428)\n```\n")
        handle.write("\n".join(lines) + "\n")
        handle.write("verdict=%s\n```\n" % gate["verdict"])
    print("\n".join(lines))
    print("verdict=%s" % gate["verdict"])
    sys.exit(0 if not fails else 1)


if __name__ == "__main__":
    main()
