#!/usr/bin/env python3
"""G211-4~10 判据：俯瞰段「同一批人显示成用皮肤渲染的纸片」。

场景见同目录 residents-paper.sh。本判据拿两类证据：

【结构断言】
  S0 机位：/data get 读到相机实测坐标与场景机位一致；投影行读到 ORTHO、pitch=90、yaw=0。
  S1 三族居民实体：/data get 读到三族 Pos，与场景坐标对齐（悬空 y=130.03）。
  S2 纸片统计行：`居民 活跃=3 近景=0 纸片=3 跳过=0`（纸片来自实体层，不是快照名册）。
  S3 俯瞰段：viewHalfHeight 反解出的相机离海平面 > 120（ViewState 的 OVERVIEW 阈值）。

【像素断言】（俯瞰档 off/on 差分）
  P1 关→开差分有 3 块成规模连通域，落在三族预期屏幕位置（±10 px）。
  P2 每块纸片高度 ≈ MinSpritePixels×dist/(eyeY−sea)×scale，容差 ±45%。
  P3 每块纸片头带颜色分族（human 暖 / zombie 绿 / skeleton 灰）。
  P4 每块纸片整段颜色与关帧同位置地形色不同（最大通道差 ≥30）。
  P5 阴性对照 on vs on2 差分 ≤0.05% 且无 ≥40 px 连通域。

用法：
  python3 residents_paper_gate.py --dir <图目录> --out <输出目录> [--struct ...]
退出码：上述全成立 = 0，否则 1。只输出数字与结论，不打印图片本体。
"""
from __future__ import annotations

import argparse
import math
import re
import sys
from pathlib import Path

# ---- 场景常量（与 residents-paper.sh 一一对应）--------------------------------
CAMERA = (799.0, 190.0, 807.0)
SEA = 66.0
RESIDENT_X = {"human": 787.0, "zombie": 799.0, "skeleton": 811.0}
RESIDENT_Z = 807.0
RESIDENT_Y = 130.03
RESIDENT_ID = {"human": 12001, "zombie": 12002, "skeleton": 12003}
RACES = ("human", "zombie", "skeleton")

MIN_SPRITE_PIXELS = 8.0     # == ResidentRenderer.OVERVIEW_MIN_PIXELS
SCREEN_W, SCREEN_H = 854, 480

DIFF_CH = 10                # 单通道差 >10 才算纸影像素
MIN_BLOB_AREA = 20          # 纸片在 854×480 上面积下限（px²）；约 8×16 的实心块
MATCH_TOL_X = 10.0
MATCH_TOL_Y = 10.0
HEIGHT_TOL = 0.45
HEAD_BAND = 0.28
DIFF_MEAN_MIN = 30          # 整段纸片 vs 关帧地形 通道差下限
NEG_RATIO_MAX = 0.0005      # 阴性对照允许的差异像素占比
NEG_BLOB_MAX = 40


def parse_struct(path: Path) -> dict[str, list[str]]:
    rows: dict[str, list[str]] = {}
    if not path.is_file():
        return rows
    for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
        if "\t" not in line:
            continue
        key, val = line.split("\t", 1)
        rows.setdefault(key.strip(), []).append(val)
    return rows


def last(rows: dict, key: str) -> str:
    vals = rows.get(key) or []
    if not vals:
        return ""
    return vals[-1].split(" ‖ ")[-1]


def load_img(path: Path):
    from PIL import Image
    with Image.open(path) as im:
        im = im.convert("RGB")
        w, h = im.size
        data = im.tobytes()
        return w, h, data


# ---- 差分 / 连通域（纯 python，854×480 可接受）--------------------------------
def diff_mask(w1, h1, a, w2, h2, b, ch=DIFF_CH):
    if (w1, h1) != (w2, h2):
        return None
    mask = bytearray(w1 * h1)
    for i in range(w1 * h1):
        j = i * 3
        if (abs(a[j] - b[j]) > ch or abs(a[j + 1] - b[j + 1]) > ch
                or abs(a[j + 2] - b[j + 2]) > ch):
            mask[i] = 1
    return mask


def components(mask: bytearray, w: int, h: int) -> list[dict]:
    seen = bytearray(len(mask))
    out = []
    for start in range(len(mask)):
        if not mask[start] or seen[start]:
            continue
        seen[start] = 1
        stack = [start]
        area = 0
        x0, y0, x1, y1 = w, h, -1, -1
        sx = sy = 0
        while stack:
            i = stack.pop()
            area += 1
            y, x = divmod(i, w)
            sx += x
            sy += y
            if x < x0:
                x0 = x
            if x > x1:
                x1 = x
            if y < y0:
                y0 = y
            if y > y1:
                y1 = y
            for dy in (-1, 0, 1):
                ny = y + dy
                if ny < 0 or ny >= h:
                    continue
                for dx in (-1, 0, 1):
                    nx = x + dx
                    if nx < 0 or nx >= w:
                        continue
                    j = ny * w + nx
                    if mask[j] and not seen[j]:
                        seen[j] = 1
                        stack.append(j)
        out.append({"area": area, "bbox": (x0, y0, x1, y1),
                    "cx": sx / area, "cy": sy / area})
    out.sort(key=lambda c: -c["area"])
    return out


def mean_band(img, mask, bbox, top_frac):
    """bbox 顶部 top_frac 行的掩膜像素均值。"""
    w, h, data = img
    x0, y0, x1, y1 = bbox
    y_cut = y0 + max(1, int(round((y1 - y0 + 1) * top_frac)))
    n = 0
    r = g = b = 0
    for y in range(y0, min(y_cut, h)):
        for x in range(x0, x1 + 1):
            i = y * w + x
            if mask[i]:
                j = i * 3
                r += data[j]
                g += data[j + 1]
                b += data[j + 2]
                n += 1
    if n == 0:
        return None
    return (r / n, g / n, b / n)


def mean_region(img, mask, bbox):
    w, h, data = img
    x0, y0, x1, y1 = bbox
    n = 0
    r = g = b = 0
    for y in range(y0, min(y1 + 1, h)):
        for x in range(x0, x1 + 1):
            i = y * w + x
            if mask[i]:
                j = i * 3
                r += data[j]
                g += data[j + 1]
                b += data[j + 2]
                n += 1
    if n == 0:
        return None
    return (r / n, g / n, b / n)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--struct", default="")
    ap.add_argument("--repo-root", default=".")
    args = ap.parse_args()

    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)
    struct_path = Path(args.struct) if args.struct else out_dir / "g211-struct.txt"
    rows = parse_struct(struct_path)
    img_dir = Path(args.dir)

    log: list[str] = []
    ok = True

    def fail(msg):
        nonlocal ok
        ok = False
        log.append(f"【不成立】{msg}")

    def good(msg):
        log.append(f"【成立】{msg}")

    # ---- S0 机位 ----------------------------------------------------------
    cam_raw = last(rows, "CAMERA-POS")
    m = re.search(r"\[(-?\d+(?:\.\d+)?)d?,\s*(-?\d+(?:\.\d+)?)d?,\s*(-?\d+(?:\.\d+)?)d?\]", cam_raw)
    if not m:
        fail(f"S0 读不到相机实测坐标：{cam_raw[:160]!r}")
        cam = CAMERA
    else:
        cam = (float(m.group(1)), float(m.group(2)), float(m.group(3)))
        d = max(abs(cam[i] - CAMERA[i]) for i in range(3))
        if d > 2.0:
            fail(f"S0 相机不在机位：实测 {cam} 期望 {CAMERA}，最大差 {d:.2f}")
        else:
            good(f"S0 相机实测 {cam[0]:.1f}/{cam[1]:.1f}/{cam[2]:.1f} 与机位一致")

    # ---- 投影参数 ---------------------------------------------------------
    proj = last(rows, "VIEW-PROJ")
    m = re.search(r"投影 ORTHO weight=([\d.]+) halfHeight=([\d.]+) pitch=([\d.]+) yaw=(-?[\d.]+)", proj)
    if not m:
        fail(f"读不到投影参数：{proj[:200]!r}")
        return finish(False, log, out_dir, {})
    weight, half_h, pitch, yaw = (float(m.group(i)) for i in (1, 2, 3, 4))
    if weight < 0.99 or pitch < 89.5 or abs(yaw) > 2.0 or not (8.0 < half_h < 2048.0):
        fail(f"投影参数越界：weight={weight} pitch={pitch} yaw={yaw} halfHeight={half_h}")
    else:
        good(f"投影 ORTHO weight={weight:.2f} pitch={pitch:.1f} yaw={yaw:.1f} halfHeight={half_h:.2f}")

    st = last(rows, "VIEW-STATE")
    m = re.search(r"像素 scale=(\d+)", st)
    scale = int(m.group(1)) if m else 0
    if scale < 2:
        fail(f"像素 scale 读不到或过小：{st[:200]!r}")
        return finish(False, log, out_dir, {})

    fov_deg = 77.0
    m = re.search(r"fov=([\d.]+)", proj)
    if m:
        fov_deg = float(m.group(1))
    tan_half = math.tan(math.radians(fov_deg) * 0.5)

    # ---- S3 俯瞰段高度（viewHalfHeight 反解相机离海平面）------------------
    relative = half_h / tan_half          # = eyeY - SEA
    eye_y = SEA + relative
    if relative <= 120.0:
        fail(f"S3 相机离海平面 {relative:.1f} 格 ≤ 120，不在 OVERVIEW 段")
    else:
        good(f"S3 相机离海平面 {relative:.1f} 格 > 120（OVERVIEW 段），眼高 {eye_y:.2f}")

    # ---- S1 三族居民 ------------------------------------------------------
    found = {}
    for race in RACES:
        raw = last(rows, f"POS-{race}")
        m = re.search(r"\[(-?\d+(?:\.\d+)?)d?,\s*(-?\d+(?:\.\d+)?)d?,\s*(-?\d+(?:\.\d+)?)d?\]", raw)
        if m:
            found[race] = (float(m.group(1)), float(m.group(2)), float(m.group(3)))
    if len(found) != 3:
        fail(f"S1 三族实体位置只读到 {len(found)} 条：{sorted(found)}；原始 {last(rows, 'POS-human')[:120]!r}")
    else:
        for race in RACES:
            x, y, z = found[race]
            bad = []
            if abs(x - RESIDENT_X[race]) > 0.6:
                bad.append(f"x={x}≠{RESIDENT_X[race]}")
            if abs(y - RESIDENT_Y) > 0.6:
                bad.append(f"y={y}≠{RESIDENT_Y}")
            if abs(z - RESIDENT_Z) > 0.6:
                bad.append(f"z={z}≠{RESIDENT_Z}")
            if bad:
                fail(f"S1 {race} 位置不符：{'; '.join(bad)}")
            else:
                log.append(f"  {race}: {x:.1f}/{y:.1f}/{z:.1f}")

    # ---- S2 纸片统计 ------------------------------------------------------
    resstat = last(rows, "RESSTAT")
    m = re.search(r"纸片=(\d+)", resstat)
    if not m:
        fail(f"S2 统计行读不到纸片数：{resstat[:200]!r}")
    elif int(m.group(1)) != 3:
        fail(f"S2 纸片数 = {m.group(1)}，要求 3：{resstat[:200]!r}")
    else:
        good(f"S2 统计行：{resstat[:200]}")

    # ---- P1 off / on 差分 -------------------------------------------------
    off_p, on_p, on2_p = (img_dir / "paper-off.png", img_dir / "paper-on.png",
                          img_dir / "paper-on2.png")
    for p in (off_p, on_p, on2_p):
        if not p.is_file():
            fail(f"缺图 {p.name}")
            return finish(False, log, out_dir, {})
    off = load_img(off_p)
    on = load_img(on_p)
    on2 = load_img(on2_p)

    diff = diff_mask(*off, *on)
    if diff is None:
        fail("off/on 尺寸不一致")
        return finish(False, log, out_dir, {})
    all_comps = components(diff, off[0], off[1])
    comps = [c for c in all_comps if c["area"] >= MIN_BLOB_AREA]
    log.append("  差分连通域（面积≥%d）：%s" % (
        MIN_BLOB_AREA, [(c["area"], c["bbox"]) for c in comps]))
    log.append("  差分全部连通域 top5：%s" % [(c["area"], c["bbox"]) for c in all_comps[:5]])
    if len(comps) != 3:
        fail(f"P1 off/on 差分成规模连通域 {len(comps)} 块，要求 3")
    else:
        good(f"P1 差分连通域 3 块，面积 {[c['area'] for c in comps]}")

    # 预测屏幕位置（yaw 从投影行读，不写死）
    th = math.radians(yaw)
    rightx, rightz = -math.cos(th), -math.sin(th)
    upx, upz = -math.sin(th), math.cos(th)
    ppb_png = (SCREEN_H / 2.0) / half_h          # ortho：PNG 像素/格
    preds = {}
    for race in RACES:
        dx = RESIDENT_X[race] - cam[0]
        dz = RESIDENT_Z - cam[2]
        sx = SCREEN_W / 2.0 + (dx * rightx + dz * rightz) * ppb_png
        sy = SCREEN_H / 2.0 - (dx * upx + dz * upz) * ppb_png
        dist = math.sqrt(dx * dx + (RESIDENT_Y - eye_y) ** 2 + dz * dz)
        pred_h = MIN_SPRITE_PIXELS * dist / relative * scale
        preds[race] = (sx, sy, pred_h, dist)
        log.append(f"  预测 {race}: 屏幕 x={sx:.1f} 底 y={sy:.1f} 高={pred_h:.1f}px dist={dist:.1f}")

    matched = {}
    for race, (px, pb, ph, _dist) in preds.items():
        cands = [(abs(c["cx"] - px) + abs(c["bbox"][3] - pb), c) for c in comps]
        cands.sort(key=lambda t: t[0])
        if not cands:
            continue
        c = cands[0][1]
        dx = abs(c["cx"] - px)
        dy = abs(c["bbox"][3] - pb)
        if dx <= MATCH_TOL_X and dy <= MATCH_TOL_Y:
            matched[race] = c
            log.append(f"  {race}: 纸片 bbox={c['bbox']} 质心 x={c['cx']:.1f} 期望 x={px:.1f}")
        else:
            fail(f"P1 {race} 纸片不在预期位置：质心x={c['cx']:.1f} 期望 {px:.1f}，底 y={c['bbox'][3]} 期望 {pb:.1f}")

    if len(matched) != 3:
        fail(f"P1 只有 {len(matched)} 块纸片匹配到三族")

    # ---- P2 高度 ----------------------------------------------------------
    for race, c in matched.items():
        px, pb, ph, _dist = preds[race]
        actual = c["bbox"][3] - c["bbox"][1] + 1
        lo, hi = ph * (1 - HEIGHT_TOL), ph * (1 + HEIGHT_TOL)
        if not (lo <= actual <= hi):
            fail(f"P2 {race} 纸片高 {actual} px 不在期望 {ph:.1f}±{HEIGHT_TOL:.0%}（{lo:.1f}~{hi:.1f}）")
        else:
            good(f"P2 {race} 纸片高 {actual} px ≈ 期望 {ph:.1f} px")

    # ---- P3 头带颜色 ------------------------------------------------------
    for race, c in matched.items():
        band = mean_band(on, diff, c["bbox"], HEAD_BAND)
        if band is None:
            fail(f"P3 {race} 头带读不到颜色")
            continue
        r, g, b = band
        if race == "human":
            cond = (r - g) >= 15 and r >= 80
            label = "R−G≥15 且 R≥80"
        elif race == "zombie":
            cond = (g - r) >= 20
            label = "G−R≥20"
        else:
            cond = (max(band) - min(band)) <= 25 and (max(band)) >= 140
            label = "max−min≤25 且 max≥140"
        if not cond:
            fail(f"P3 {race} 头带色 ({r:.0f},{g:.0f},{b:.0f}) 不满足 {label}")
        else:
            good(f"P3 {race} 头带色 ({r:.0f},{g:.0f},{b:.0f}) 满足 {label}")

    # ---- P4 与关帧地形色差 ------------------------------------------------
    for race, c in matched.items():
        m_on = mean_region(on, diff, c["bbox"])
        m_off = mean_region(off, diff, c["bbox"])
        if m_on is None or m_off is None:
            fail(f"P4 {race} 颜色读不到")
            continue
        dmax = max(abs(m_on[i] - m_off[i]) for i in range(3))
        if dmax < DIFF_MEAN_MIN:
            fail(f"P4 {race} 纸片与关帧地形色差最大通道 {dmax:.0f} < {DIFF_MEAN_MIN}"
                 f"（on={tuple(round(v) for v in m_on)} off={tuple(round(v) for v in m_off)}）")
        else:
            good(f"P4 {race} 纸片 vs 关帧同位置 最大通道差 {dmax:.0f}"
                 f"（on={tuple(round(v) for v in m_on)} off={tuple(round(v) for v in m_off)}）")

    # ---- P5 阴性对照 ------------------------------------------------------
    neg = diff_mask(*on, *on2)
    if neg is None:
        fail("P5 on/on2 尺寸不一致")
    else:
        changed = sum(neg)
        ratio = changed / len(neg)
        neg_comps = [c for c in components(neg, on[0], on[1]) if c["area"] >= NEG_BLOB_MAX]
        if ratio > NEG_RATIO_MAX or neg_comps:
            fail(f"P5 阴性对照差异 {changed} px（{ratio:.4%}），≥{NEG_BLOB_MAX}px 连通域 {len(neg_comps)} 块")
        else:
            good(f"P5 阴性对照差异 {changed} px（{ratio:.4%}），无大连通域")

    return finish(ok, log, out_dir, {"scale": scale, "half_h": half_h, "fov": fov_deg})


def finish(ok: bool, log: list[str], out_dir: Path, meta: dict) -> int:
    verdict = "PASS：结构 + 像素 全部成立" if ok else "FAIL：见不成立项"
    lines = ["# G211-4~10 俯瞰段纸片判据", ""] + log + ["", f"结论：{verdict}"]
    (out_dir / "g211-paper-report.txt").write_text("\n".join(lines), encoding="utf-8")
    summary = ["## G211 纸片档（俯瞰段皮肤纸片）", "",
               f"结论：**{verdict}**", ""]
    summary += [f"- {ln}" for ln in log if ln.startswith("【")]
    (out_dir / "g211-paper-summary.md").write_text("\n".join(summary), encoding="utf-8")
    try:
        print("\n".join(lines))
    except UnicodeEncodeError:
        # Windows 控制台是 GBK，打不出 U+2212 之类；报告文件已按 UTF-8 落盘，控制台降级即可
        sys.stdout.reconfigure(errors="replace")
        print("\n".join(lines))
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
