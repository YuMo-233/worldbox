#!/usr/bin/env python3
"""Item 384 判据：Iris 光影兼容（Plan A）结构烟测 + 非黑图。

判据（只加不减）：
  1. 客户端日志有 `[iris-compat] irisLoaded=true shaderPackInUse=true active=true`
     —— IrisCompat 真检测到光影包在跑；
  2. 客户端日志有 MakeUp 光影包使用行（`Using shaderpack: MakeUp...`）
     —— 不是「Iris 装着但光影没开」的假阳性；
  3. 客户端日志有 `[iris-compat] terrain pass-through`
     —— LevelRendererMixin 的放行分支真走到（原版地形层不再被 HIDE_REAL_BLOCKS 取消）；
  4. 无 `Failed to create shader rendering pipeline` / `disabling shaders` / 崩溃标记；
  5. 两张图（iris-overview.png / iris-near.png）都存在、分辨率够、非黑、亮度达标。
  6. 语义判据（只加不减）：overview 必须真的看见地形（terrain_frac >= 0.15、
     edge_density >= 0.03、terrain_lum_std >= 12）；near 必须有地形明暗/阴影对比
     （terrain_frac >= 0.15、edge_density >= 0.03、shadow_frac >= 0.03、bright_frac >= 0.02）。
     灰雾空图/纯色图即使 non_black、mean_lum 很高也判红。

图阈值与 far-tint-gate 对齐：非黑占比 >= 0.5 且平均亮度 >= 20 ——
光影下正常地形/天空应占画面大半且明显亮于黑屏；只靠非黑不够（纯色未渲染也可能非黑），
平均亮度再兜一道。llvmpipe 软件渲染下光影画面偏暗是可能的，但「全黑 / 近黑」一律判红。
"""
import argparse
import json
import os
import re
import sys

import numpy as np
from PIL import Image


TERRAIN_SAT_MIN = 0.22
TERRAIN_LUM_MIN = 20.0
OVERVIEW_TERRAIN_FRAC_MIN = 0.15
OVERVIEW_EDGE_DENSITY_MIN = 0.03
OVERVIEW_TERRAIN_STD_MIN = 12.0
NEAR_TERRAIN_FRAC_MIN = 0.15
NEAR_EDGE_DENSITY_MIN = 0.03
NEAR_SHADOW_FRAC_MIN = 0.03
NEAR_BRIGHT_FRAC_MIN = 0.02


def terrain_semantics(name, arr):
    height, width = arr.shape[:2]
    lum = 0.299 * arr[:, :, 0] + 0.587 * arr[:, :, 1] + 0.114 * arr[:, :, 2]
    maxc = arr.max(axis=2)
    minc = arr.min(axis=2)
    sat = (maxc - minc) / np.maximum(maxc, 1.0)
    gx = np.abs(np.diff(lum, axis=1, prepend=lum[:, :1]))
    gy = np.abs(np.diff(lum, axis=0, prepend=lum[:1, :]))
    grad = np.hypot(gx, gy)
    terrain = (sat >= TERRAIN_SAT_MIN) & (lum >= TERRAIN_LUM_MIN)
    terrain_frac = float(terrain.mean())
    edge_density = float((grad >= 25.0).mean())
    tv = lum[terrain]
    if tv.size:
        med = float(np.median(tv))
        shadow_frac = float((tv < med * 0.55).mean())
        bright_frac = float((tv > med * 1.25).mean())
        terrain_std = float(tv.std())
    else:
        med = 0.0
        shadow_frac = 0.0
        bright_frac = 0.0
        terrain_std = 0.0
    return {
        "terrain_frac": round(terrain_frac, 4),
        "edge_density": round(edge_density, 4),
        "terrain_lum_median": round(med, 2),
        "terrain_lum_std": round(terrain_std, 2),
        "shadow_frac": round(shadow_frac, 4),
        "bright_frac": round(bright_frac, 4),
    }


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


def find_client_log(repo_root, out_dir, shot_dir, readings):
    candidates = []
    env_log = os.environ.get("VB_RUN_LOG")
    if env_log:
        candidates.append(env_log)
    candidates.append(os.path.join(out_dir, "client.log"))
    run_dir = os.environ.get("VB_RUN_DIR", "run")
    candidates.append(os.path.join(run_dir, "logs", "latest.log"))
    candidates.append(os.path.join(repo_root, "run", "client.log"))
    candidates.append(os.path.join(repo_root, "run", "logs", "latest.log"))
    candidates.append(os.path.join(shot_dir, "client.log"))
    if readings:
        logged = readings.get("log_path")
        if logged:
            candidates.append(logged)
    for path in candidates:
        if path and os.path.exists(path):
            return path
    return None


def load_scene_readings(shot_dir, out_dir):
    for path in (os.path.join(shot_dir, "readings.json"), os.path.join(out_dir, "readings.json")):
        if os.path.exists(path):
            try:
                with open(path, encoding="utf-8") as handle:
                    return json.load(handle), path
            except (OSError, ValueError):
                pass
    return {}, None


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--dir", required=True)
    parser.add_argument("--out", required=True)
    parser.add_argument("--repo-root", default=".")
    args = parser.parse_args()
    shot_dir = args.dir
    out_dir = args.out
    repo_root = args.repo_root

    readings, readings_path = load_scene_readings(shot_dir, out_dir)
    log_path = find_client_log(repo_root, out_dir, shot_dir, readings)
    lines = []
    fails = []

    def check(ok, text):
        lines.append(("PASS " if ok else "FAIL ") + text)
        if not ok:
            fails.append(text)
        return ok

    if not log_path:
        check(False, "找不到客户端日志（VB_RUN_LOG / out/client.log / run/logs/latest.log）")
        log_text = ""
    else:
        log_text = read_tail(log_path)
        check(True, "读客户端日志：%s（%d 字节尾部）" % (log_path, len(log_text)))

    compat = re.search(r"\[iris-compat\][^\n]*irisLoaded=true[^\n]*shaderPackInUse=true[^\n]*active=true",
                       log_text)
    check(compat is not None, "日志有 [iris-compat] active=true：%s" % (compat.group(0).strip() if compat else "无"))

    shader = re.search(r"Using shaderpack:[^\n]*MakeUp", log_text, re.I)
    check(shader is not None, "日志有 MakeUp 光影包使用行：%s" % (shader.group(0).strip() if shader else "无"))

    passthrough = re.search(r"\[iris-compat\] terrain pass-through", log_text)
    check(passthrough is not None,
          "日志有 terrain pass-through（LevelRendererMixin 放行分支）：%s"
          % (passthrough.group(0).strip() if passthrough else "无"))

    bad_markers = [r"Failed to create shader rendering pipeline", r"disabling shaders",
                   r"---- Minecraft Crash Report ----", r"EXCEPTION_ACCESS_VIOLATION"]
    bad_hits = [m for m in bad_markers if re.search(m, log_text, re.I)]
    check(not bad_hits, "日志无光影失败/崩溃标记：%s" % (bad_hits if bad_hits else "干净"))

    shot_stats = {}
    for name in ("iris-overview.png", "iris-near.png"):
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
        height, width = arr.shape[:2]
        lum = 0.299 * arr[:, :, 0] + 0.587 * arr[:, :, 1] + 0.114 * arr[:, :, 2]
        non_black = float((lum > 18).mean())
        mean_lum = float(lum.mean())
        shot_stats[name] = {"width": int(width), "height": int(height),
                            "non_black": round(non_black, 4), "mean_lum": round(mean_lum, 2)}
        sem = terrain_semantics(name, arr)
        shot_stats[name].update(sem)
        check(width >= 320 and height >= 240,
              "截图 %s 分辨率够：%dx%d" % (name, width, height))
        check(non_black >= 0.5 and mean_lum >= 20.0,
              "截图 %s 非黑/亮度合格：non_black=%.4f mean_lum=%.2f" % (name, non_black, mean_lum))
        if name == "iris-overview.png":
            check(sem["terrain_frac"] >= OVERVIEW_TERRAIN_FRAC_MIN,
                  "俯瞰图真的看见地形：terrain_frac=%.4f (>=%.2f)"
                  % (sem["terrain_frac"], OVERVIEW_TERRAIN_FRAC_MIN))
            check(sem["edge_density"] >= OVERVIEW_EDGE_DENSITY_MIN,
                  "俯瞰图有地形边缘密度：edge_density=%.4f (>=%.2f)"
                  % (sem["edge_density"], OVERVIEW_EDGE_DENSITY_MIN))
            check(sem["terrain_lum_std"] >= OVERVIEW_TERRAIN_STD_MIN,
                  "俯瞰图地形有亮度方差：terrain_lum_std=%.2f (>=%.2f)"
                  % (sem["terrain_lum_std"], OVERVIEW_TERRAIN_STD_MIN))
        elif name == "iris-near.png":
            check(sem["terrain_frac"] >= NEAR_TERRAIN_FRAC_MIN,
                  "近景图有地形主体：terrain_frac=%.4f (>=%.2f)"
                  % (sem["terrain_frac"], NEAR_TERRAIN_FRAC_MIN))
            check(sem["edge_density"] >= NEAR_EDGE_DENSITY_MIN,
                  "近景图有地形边缘密度：edge_density=%.4f (>=%.2f)"
                  % (sem["edge_density"], NEAR_EDGE_DENSITY_MIN))
            check(sem["shadow_frac"] >= NEAR_SHADOW_FRAC_MIN,
                  "近景图可测出阴影暗区：shadow_frac=%.4f (>=%.2f)"
                  % (sem["shadow_frac"], NEAR_SHADOW_FRAC_MIN))
            check(sem["bright_frac"] >= NEAR_BRIGHT_FRAC_MIN,
                  "近景图可测出受光亮点：bright_frac=%.4f (>=%.2f)"
                  % (sem["bright_frac"], NEAR_BRIGHT_FRAC_MIN))

    gate = {
        "verdict": "PASS" if not fails else "FAIL",
        "client_log": log_path,
        "scene_readings": readings_path,
        "log_checks": {
            "iris_compat_active": compat is not None,
            "makeup_pack_used": shader is not None,
            "terrain_pass_through": passthrough is not None,
            "no_failure_markers": not bad_hits,
        },
        "shots": shot_stats,
        "fails": fails,
    }

    out_readings = dict(readings) if readings else {}
    out_readings["gate"] = gate
    for path in (os.path.join(out_dir, "readings.json"), os.path.join(shot_dir, "readings.json")):
        try:
            with open(path, "w", encoding="utf-8") as handle:
                json.dump(out_readings, handle, ensure_ascii=False, indent=2)
        except OSError:
            pass

    txt_path = os.path.join(out_dir, "iris-gate.txt")
    with open(txt_path, "w", encoding="utf-8") as handle:
        handle.write("\n".join(lines) + "\n")
        handle.write("verdict=%s\n" % gate["verdict"])
    with open(os.path.join(out_dir, "iris-gate-summary.md"), "w", encoding="utf-8") as handle:
        handle.write("### Iris 光影兼容 gate\n```\n")
        handle.write("\n".join(lines) + "\n")
        handle.write("verdict=%s\n```\n" % gate["verdict"])
    print("\n".join(lines))
    print("verdict=%s" % gate["verdict"])
    sys.exit(0 if not fails else 1)


if __name__ == "__main__":
    main()
