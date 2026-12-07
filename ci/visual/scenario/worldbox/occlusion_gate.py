#!/usr/bin/env python3
"""地形遮挡组判据（Item 143）。

对每个机位读四张图，回答三个问题：
  1) 空测自检：clean-off 与 occluded-off 在牌 bbox 内的差异像素比例 ≥30%？
     （<30% = 山脊根本没盖到牌，那一组是空测，不算证据）
  2) 牌完整性：occluded 组判出的牌与 clean 组同位置那块相比，
     宽/高差 ≤10%、文字区亮像素 ≥85%、形状不翻（不 AMBIGUOUS、不换型）。
  3) 参照有效：clean 组本身判得出牌，否则这组没有参照可言。

牌的判定复用 tools/g167_plate_shape.py（它要 numpy/scipy，gate 脚本已装）。
**本文件自己不用第三方包**：像素差分用纯 python 逐点算，PNG 解码直接复用
ci/visual/png_stats.py（通用层，脚手架侧 .github/visual/png_stats.py）的 _decode_png。
只输出数字与结论，绝不打印图片本体。

用法：
  python3 occlusion_gate.py --dir <图目录> --out <输出目录> \
      --variants a-ridge-mid,a-ridge-high,b-ridge [--g167 tools/g167_plate_shape.py]
退出码：至少一组「自检有效 + 牌完整 + 参照有效」= 0，否则 1。
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import subprocess
import sys
from pathlib import Path

DIFF_THRESHOLD = 30      # 两通道差超过这个值算「这块像素变了」
OCCLUSION_MIN = 0.30     # 牌 bbox 内差异像素 ≥30% 才算遮挡物真的盖到了
SIZE_TOLERANCE = 0.10    # 牌宽/高与参照差 ≤10%
TEXT_MIN_RATIO = 0.85    # 文字区亮像素 ≥参照的 85%
MATCH_MAX_DIST = 40.0    # 同一块牌的 bbox 中心允许漂移（像素）


def load_decoder(repo_root: Path):
    """通用层 png_stats.py：VB_LIB_DIR 指到脚手架时用它，否则用仓库里那份。"""
    import os
    candidates = []
    if os.environ.get("VB_LIB_DIR"):
        candidates.append(Path(os.environ["VB_LIB_DIR"]) / "png_stats.py")
    candidates.append(repo_root / "ci" / "visual" / "png_stats.py")
    for path in candidates:
        if path.is_file():
            spec = importlib.util.spec_from_file_location("vb_png_stats", path)
            module = importlib.util.module_from_spec(spec)
            spec.loader.exec_module(module)
            return module._decode_png
    raise SystemExit("找不到 png_stats.py（VB_LIB_DIR 或 ci/visual/ 下）")


def g167(repo_root: Path, g167_script: str, on: Path, off: Path) -> dict:
    proc = subprocess.run(
        [sys.executable, str(repo_root / g167_script), str(on), "--off", str(off), "--json"],
        capture_output=True, text=True, encoding="utf-8", errors="replace", cwd=repo_root)
    payload = proc.stdout
    try:
        data, _ = json.JSONDecoder().raw_decode(payload.lstrip())
    except ValueError:
        return {"exit": proc.returncode, "plates": [], "error": payload[-400:]}
    data["exit"] = proc.returncode
    return data


def center(bbox):
    return ((bbox[0] + bbox[2]) / 2.0, (bbox[1] + bbox[3]) / 2.0)


def bbox_diff_fraction(decode, clean_off: Path, occ_off: Path, bbox) -> float:
    """纯 python：牌 bbox 内 |通道差| > 阈值 的像素占比。"""
    w1, h1, a = decode(str(clean_off))
    w2, h2, b = decode(str(occ_off))
    if (w1, h1) != (w2, h2):
        return -1.0
    x0 = max(0, int(bbox[0])); y0 = max(0, int(bbox[1]))
    x1 = min(w1, int(bbox[2]) + 1); y1 = min(h1, int(bbox[3]) + 1)
    if x1 <= x0 or y1 <= y0:
        return -1.0
    changed = 0
    total = (x1 - x0) * (y1 - y0)
    for y in range(y0, y1):
        row = y * w1
        for x in range(x0, x1):
            pa = a[row + x]; pb = b[row + x]
            if max(abs(pa[0] - pb[0]), abs(pa[1] - pb[1]), abs(pa[2] - pb[2])) > DIFF_THRESHOLD:
                changed += 1
    return changed / total


def judge_variant(decode, repo_root: Path, g167_script: str, directory: Path, name: str) -> dict:
    paths = {k: directory / f"{name}-{k}.png" for k in
             ("clean-on", "clean-off", "occluded-on", "occluded-off")}
    result = {"name": name, "lines": [], "pass": False}
    log = result["lines"].append
    missing = [str(p) for p in paths.values() if not p.is_file()]
    if missing:
        log(f"缺图：{missing}")
        return result

    clean = g167(repo_root, g167_script, paths["clean-on"], paths["clean-off"])
    occ = g167(repo_root, g167_script, paths["occluded-on"], paths["occluded-off"])
    result["clean"] = clean
    result["occluded"] = occ
    log(f"clean 组：exit={clean.get('exit')} 牌 {len(clean.get('plates', []))} 块；"
        f"occluded 组：exit={occ.get('exit')} 牌 {len(occ.get('plates', []))} 块")
    for plate in clean.get("plates", []):
        log(f"  clean 牌 {plate['shape']} bbox={plate['bbox']} text={plate['text_pixels']}")
    for plate in occ.get("plates", []):
        log(f"  occluded 牌 {plate['shape']} bbox={plate['bbox']} text={plate['text_pixels']}")

    clean_plates = [p for p in clean.get("plates", []) if p["shape"] != "AMBIGUOUS"]
    occ_plates = list(occ.get("plates", []))
    if not clean_plates:
        log("参照无效：clean 组一块能用的牌都判不出来")
        return result

    intact = 0        # 牌完整
    occluded = 0      # 且自检证明被地形盖过
    for plate in clean_plates:
        cx, cy = center(plate["bbox"])
        best = None
        best_dist = MATCH_MAX_DIST
        for other in occ_plates:
            ox, oy = center(other["bbox"])
            dist = ((cx - ox) ** 2 + (cy - oy) ** 2) ** 0.5
            if dist < best_dist:
                best, best_dist = other, dist
        cb = plate["bbox"]
        fraction = bbox_diff_fraction(decode, paths["clean-off"], paths["occluded-off"], cb)
        log(f"  自检 bbox={cb}：clean-off vs occluded-off 差异像素比例 "
            f"{fraction:.4f}（门槛 {OCCLUSION_MIN}）")
        if best is None:
            log(f"  【不完整】{cb} 这块牌在 occluded 组找不到对得上的牌")
            continue
        ob = best["bbox"]
        cw, ch = cb[2] - cb[0], cb[3] - cb[1]
        ow, oh = ob[2] - ob[0], ob[3] - ob[1]
        w_ratio = abs(ow - cw) / cw if cw else 1.0
        h_ratio = abs(oh - ch) / ch if ch else 1.0
        text_ratio = best["text_pixels"] / plate["text_pixels"] if plate["text_pixels"] else 0.0
        same_shape = best["shape"] == plate["shape"]
        ok = (w_ratio <= SIZE_TOLERANCE and h_ratio <= SIZE_TOLERANCE
              and text_ratio >= TEXT_MIN_RATIO and same_shape)
        log(f"  完整性 {cb} vs {ob}：宽差 {w_ratio:.3f} 高差 {h_ratio:.3f} "
            f"文字比 {text_ratio:.3f} 形状 {plate['shape']}→{best['shape']} "
            f"（{ '通过' if ok else '不通过'}）")
        if ok:
            intact += 1
            if fraction >= OCCLUSION_MIN:
                occluded += 1
    log(f"小结：完整牌 {intact}/{len(clean_plates)}，其中自检确认被地形盖到的 {occluded} 块")
    result["intact"] = intact
    result["occluded"] = occluded
    result["pass"] = intact == len(clean_plates) and occluded >= 1
    return result


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--variants", required=True)
    ap.add_argument("--g167", default="tools/g167_plate_shape.py")
    ap.add_argument("--repo-root", default=".")
    args = ap.parse_args()
    repo_root = Path(args.repo_root).resolve()
    decode = load_decoder(repo_root)
    directory = Path(args.dir)
    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)

    results = []
    for name in args.variants.split(","):
        name = name.strip()
        if not name:
            continue
        result = judge_variant(decode, repo_root, args.g167, directory, name)
        results.append(result)

    lines = ["# 地形遮挡组判据（Item 143）", ""]
    any_pass = False
    for result in results:
        verdict = "PASS：地形挡住但牌完整" if result["pass"] else "不成立"
        any_pass = any_pass or result["pass"]
        lines.append(f"## {result['name']} —— {verdict}")
        lines.extend(result["lines"])
        lines.append("")
    report = "\n".join(lines)
    (out_dir / "occlusion-report.txt").write_text(report, encoding="utf-8")
    print(report)
    summary = ["## 地形遮挡组（Item 143）", "",
               "| 机位 | 结论 | 完整牌 | 自检确认被遮挡 |", "| --- | --- | --- | --- |"]
    for result in results:
        summary.append(f"| {result['name']} | {'PASS' if result['pass'] else '不成立'} "
                       f"| {result.get('intact', 0)} | {result.get('occluded', 0)} |")
    (out_dir / "occlusion-summary.md").write_text("\n".join(summary), encoding="utf-8")
    print(f"总结论：{'至少一组成立' if any_pass else '没有任何一组成立'}")
    return 0 if any_pass else 1


if __name__ == "__main__":
    sys.exit(main())
