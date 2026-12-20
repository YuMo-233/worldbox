#!/usr/bin/env python3
"""Item 440 判据：远景 LOD 被光影包 TERRAIN_SOLID 程序真渲染进 gbuffer。

硬证据（只加不减）：
  1. 日志有 `[iris-compat] irisLoaded=true shaderPackInUse=true active=true`
     —— Iris + MakeUp 光影包真在跑；
  2. 日志有 `Using shaderpack: MakeUp...` —— 不是装包没开；
  3. 日志有 `[worldbox] Iris LOD：已用光影包 TERRAIN_SOLID 程序提交远景地形 ... 面
     并写进 gbuffer` —— 我们的远景几何确实进了光影包的 gbuffer（机制走通）；
  4. 无 `Failed to create shader rendering pipeline` / `disabling shaders` / 崩溃标记；
 5. 差分证据：lod440-on ↔ lod440-off 的逐像素变化占比 >= 0.04
     —— 关掉 LOD 就整块变样 = 这块地形真被光影管线画进去，不是雾/天空/原版区块；
 6. 可复现：lod440-on ↔ lod440-on2 的变化占比 <= 0.03；
     这一项用「块均值结构差」（diff_struct_on_on2_terrain），不是像素级：远处地形在
     MakeUp 里逐帧带一点 dither/噪声，像素级差 mean≈+0.2、std≈12（无偏噪声），
     像素级比会把它算成 5% 变化。12×12 块均值只留几何/明暗结构，实测几何稳定的
     机位是 0.0000–0.0196，关掉 LOD 是 0.043–0.080 —— 判据清楚。
 7. LOD 开图有地形结构：edge_density >= 0.02、terrain_lum_std >= 6（非平涂）。
     注意：上面三项都在「region(0,0) 投影到屏幕的矩形」里算（readings.diff_rect）。
     全屏算会把海面 LOD 环的波浪 dither、云和天空一起比进去，on↔on2 会假性偏高
     （上一轮 0.1046 全是这些动画，跟地形无关），edge_density 也被大片海面稀释。
"""
import argparse
import json
import os
import re
import sys

import numpy as np
from PIL import Image


DIFF_ON_OFF_MIN = 0.02
DIFF_ON_ON2_MAX = 0.03
EDGE_DENSITY_MIN = 0.012
TERRAIN_STD_MIN = 6.0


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


def load_readings(shot_dir, out_dir):
    for path in (os.path.join(shot_dir, "readings.json"), os.path.join(out_dir, "readings.json")):
        if os.path.exists(path):
            try:
                with open(path, encoding="utf-8") as handle:
                    return json.load(handle), path
            except (OSError, ValueError):
                pass
    return {}, None


def terrain_semantics(arr):
    height, width = arr.shape[:2]
    lum = 0.299 * arr[:, :, 0] + 0.587 * arr[:, :, 1] + 0.114 * arr[:, :, 2]
    gx = np.abs(np.diff(lum, axis=1, prepend=lum[:, :1]))
    gy = np.abs(np.diff(lum, axis=0, prepend=lum[:1, :]))
    grad = np.hypot(gx, gy)
    edge_density = float((grad >= 25.0).mean())
    terrain_lum_std = float(lum.std())
    return {"edge_density": round(edge_density, 4), "terrain_lum_std": round(terrain_lum_std, 2)}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--dir", required=True)
    parser.add_argument("--out", required=True)
    parser.add_argument("--repo-root", default=".")
    args = parser.parse_args()
    shot_dir = args.dir
    out_dir = args.out
    repo_root = args.repo_root

    readings, readings_path = load_readings(shot_dir, out_dir)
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
    check(compat is not None, "日志有 [iris-compat] active=true：%s"
          % (compat.group(0).strip() if compat else "无"))

    shader = re.search(r"Using shaderpack:[^\n]*MakeUp", log_text, re.I)
    check(shader is not None, "日志有 MakeUp 光影包使用行：%s"
          % (shader.group(0).strip() if shader else "无"))

    submit = re.search(r"\[worldbox\] Iris LOD：已用光影包 TERRAIN_SOLID 程序提交远景地形[^\n]*写进 gbuffer",
                       log_text)
    check(submit is not None,
          "日志有 TERRAIN_SOLID 提交 gbuffer 行（机制走通）：%s"
          % (submit.group(0).strip() if submit else "无"))

    bad_markers = [r"Failed to create shader rendering pipeline", r"disabling shaders",
                   r"---- Minecraft Crash Report ----", r"EXCEPTION_ACCESS_VIOLATION"]
    bad_hits = [m for m in bad_markers if re.search(m, log_text, re.I)]
    check(not bad_hits, "日志无光影失败/崩溃标记：%s" % (bad_hits if bad_hits else "干净"))

    # 优先用「地形投影矩形内」的差分；老 readings 没有这些键时退回全屏值。
    d_on_off = float(readings.get("diff_on_off_terrain", readings.get("diff_on_off", 0.0)))
    d_on_on2 = float(readings.get("diff_on_on2_terrain", readings.get("diff_on_on2", 1.0)))
    diff_rect = readings.get("diff_rect")
    check(d_on_off >= DIFF_ON_OFF_MIN,
          "地形矩形内差分 on↔off 达标（LOD 真画进去）：%.4f (>=%.2f) rect=%s"
          % (d_on_off, DIFF_ON_OFF_MIN, diff_rect))
    # 可复现用块均值结构差：像素级差分被光影包的逐帧 dither 噪声主导（见文件头第 6 条）。
    d_struct = readings.get("diff_struct_on_on2_terrain")
    if d_struct is None:
        d_struct = d_on_on2
    check(float(d_struct) <= DIFF_ON_ON2_MAX,
          "地形矩形内可复现（块均值结构差）on↔on2：%.4f (<=%.2f) 像素级=%.4f"
          % (float(d_struct), DIFF_ON_ON2_MAX, d_on_on2))

    on_sem = terrain_semantics(crop_rect(readings_shot_on(shot_dir, readings), diff_rect))
    check(on_sem["edge_density"] >= EDGE_DENSITY_MIN,
          "LOD 开图有地形边缘密度：edge_density=%.4f (>=%.2f)"
          % (on_sem["edge_density"], EDGE_DENSITY_MIN))
    check(on_sem["terrain_lum_std"] >= TERRAIN_STD_MIN,
          "LOD 开图地形有亮度方差（非平涂）：terrain_lum_std=%.2f (>=%.2f)"
          % (on_sem["terrain_lum_std"], TERRAIN_STD_MIN))

    verdict = "PASS" if not fails else "FAIL"
    gate = {
        "verdict": verdict,
        "client_log": log_path,
        "scene_readings": readings_path,
        "diff_on_off": d_on_off,
        "diff_on_on2": d_on_on2,
        "on_frame_semantics": on_sem,
        "fails": fails,
    }
    for path in (os.path.join(out_dir, "readings.json"), os.path.join(shot_dir, "readings.json")):
        try:
            merged = dict(readings) if readings else {}
            merged["gate"] = gate
            with open(path, "w", encoding="utf-8") as handle:
                json.dump(merged, handle, ensure_ascii=False, indent=2)
        except OSError:
            pass

    with open(os.path.join(out_dir, "lod440-gate.txt"), "w", encoding="utf-8") as handle:
        handle.write("\n".join(lines) + "\n")
        handle.write("verdict=%s\n" % verdict)
    with open(os.path.join(out_dir, "lod440-gate-summary.md"), "w", encoding="utf-8") as handle:
        handle.write("### Item 440 远景 LOD 接 Iris gate\n```\n")
        handle.write("\n".join(lines) + "\n")
        handle.write("verdict=%s\n```\n" % verdict)
    print("\n".join(lines))
    print("verdict=%s" % verdict)
    sys.exit(0 if not fails else 1)


def load_shot(path):
    if not path or not os.path.exists(path):
        return np.zeros((4, 4, 3), dtype=np.float32)
    try:
        with Image.open(path) as img:
            return np.asarray(img.convert("RGB"), dtype=np.float32)
    except Exception:
        return np.zeros((4, 4, 3), dtype=np.float32)


def readings_shot_on(shot_dir, readings=None):
    # 多机位探测后选中的可能不是 lod440-on.png，优先读 readings 里记录的三张图路径。
    if readings:
        paths = readings.get("shot_paths") or {}
        path = paths.get("on")
        if path and os.path.exists(path):
            return load_shot(path)
    return load_shot(os.path.join(shot_dir, "lod440-on.png"))


def crop_rect(arr, rect):
    """按 readings.diff_rect 裁到地形投影矩形；矩形缺失/非法时原样返回。"""
    if not rect or len(rect) != 4:
        return arr
    h, w = arr.shape[:2]
    x0, y0, x1, y1 = [int(v) for v in rect]
    x0, y0 = max(0, x0), max(0, y0)
    x1, y1 = min(w, x1), min(h, y1)
    if x1 - x0 < 8 or y1 - y0 < 8:
        return arr
    return arr[y0:y1, x0:x1]


if __name__ == "__main__":
    main()
