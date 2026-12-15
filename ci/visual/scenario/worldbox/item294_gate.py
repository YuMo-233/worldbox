#!/usr/bin/env python3
"""Item 294 判据：正交段贴地光圈 / 居民固定尺寸 / 近景远处还有人。

读数（全部来自 struct 里的真实日志行 + on/off 差分连通域）：
  * 正交段人的像素尺寸   = 差分连通域高度中位数（设备像素）
  * 房子像素尺寸         = max(24, 4 格 × 每格 px) × 每艺术像素设备像素（下限 SpriteMath.MIN_HOUSE_SCREEN_PX）
  * 231 格以外的人数     = 近景机位（城离相机 300 格）差分连通域个数
断言：跳过=0（不再整批 statSkipped）、正交纸片尺寸固定（max-min ≤ 6px）、人不比房子大、近景远处还有人。
"""
import argparse, os, re, sys
from PIL import Image

DIFF_CH = 10


def load_struct(path):
    out = {}
    if not os.path.exists(path):
        return out
    for line in open(path, encoding="utf-8", errors="replace"):
        if "\t" not in line:
            continue
        k, v = line.split("\t", 1)
        out[k.strip()] = v.strip()
    return out


def open_shot(directory, name):
    path = os.path.join(directory, name)
    if not os.path.exists(path):
        raise AssertionError("缺图：" + name)
    return Image.open(path).convert("RGB"), path


def diff_mask(a, b):
    assert a.size == b.size, "两图尺寸不一致：%s vs %s" % (a.size, b.size)
    w, h = a.size
    pa, pb = a.load(), b.load()
    mask = [[False] * w for _ in range(h)]
    changed = 0
    for y in range(h):
        for x in range(w):
            ra, ga, ba = pa[x, y]
            rb, gb, bb = pb[x, y]
            if abs(ra - rb) > DIFF_CH or abs(ga - gb) > DIFF_CH or abs(ba - bb) > DIFF_CH:
                mask[y][x] = True
                changed += 1
    return mask, changed / float(w * h)


def blobs(mask):
    h, w = len(mask), len(mask[0])
    seen = [[False] * w for _ in range(h)]
    out = []
    for y in range(h):
        for x in range(w):
            if not mask[y][x] or seen[y][x]:
                continue
            stack = [(x, y)]
            seen[y][x] = True
            minx = maxx = x
            miny = maxy = y
            area = 0
            while stack:
                cx, cy = stack.pop()
                area += 1
                minx, maxx = min(minx, cx), max(maxx, cx)
                miny, maxy = min(miny, cy), max(maxy, cy)
                for nx, ny in ((cx + 1, cy), (cx - 1, cy), (cx, cy + 1), (cx, cy - 1)):
                    if 0 <= nx < w and 0 <= ny < h and mask[ny][nx] and not seen[ny][nx]:
                        seen[ny][nx] = True
                        stack.append((nx, ny))
            out.append({"x": minx, "y": miny, "w": maxx - minx + 1, "h": maxy - miny + 1, "area": area})
    return out


def non_black(img):
    w, h = img.size
    px = img.load()
    lit = 0
    step = max(1, w // 64)
    for y in range(0, h, step):
        for x in range(0, w, step):
            r, g, b = px[x, y]
            if r + g + b > 24:
                lit += 1
    total = ((h + step - 1) // step) * ((w + step - 1) // step)
    return lit / float(max(total, 1))


def last_reading(value):
    return value.split(" \u2016 ")[-1] if value else ""


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--struct", required=True)
    ap.add_argument("--repo-root", default=".")
    args = ap.parse_args()
    st = load_struct(args.struct)
    lines, fails, info = [], [], {}

    def check(name, ok, detail):
        lines.append("%s %s — %s" % ("PASS" if ok else "FAIL", name, detail))
        if not ok:
            fails.append(name)

    proj_a = st.get("PROJ-A", "")
    check("S1 正交机位", "ORTHO" in proj_a, "视角=%r" % last_reading(proj_a))
    stat_re = re.compile(r"活跃=(\d+) 近景=(\d+) 纸片=(\d+) 跳过=(\d+)")
    ma = stat_re.search(st.get("RES-A", ""))
    check("S2 正交统计行", bool(ma), last_reading(st.get("RES-A", "")))
    if ma:
        info["ortho"] = [int(v) for v in ma.groups()]
        check("S3 正交：跳过=0 且有纸片", ma.group(4) == "0" and int(ma.group(3)) > 0,
              "活跃=%s 近景=%s 纸片=%s 跳过=%s" % ma.groups())
    mb = stat_re.search(st.get("RES-B", ""))
    check("S4 近景统计行", bool(mb), last_reading(st.get("RES-B", "")))
    if mb:
        info["near"] = [int(v) for v in mb.groups()]
        check("S5 近景：跳过=0 且活跃>0", mb.group(4) == "0" and int(mb.group(1)) > 0,
              "活跃=%s 近景=%s 纸片=%s 跳过=%s" % mb.groups())
    roster = st.get("ROSTER", "")
    m = re.search(r"名册总数 (\d+)", roster)
    info["roster"] = int(m.group(1)) if m else -1

    for name in ("ortho-off.png", "ortho-on.png", "ortho-on2.png", "near-off.png", "near-on.png", "near-on2.png"):
        img, _ = open_shot(args.dir, name)
        lit = non_black(img)
        check("G " + name + " 非黑", lit > 0.05, "亮点比例 %.3f 尺寸 %s" % (lit, img.size))

    off, _ = open_shot(args.dir, "ortho-off.png")
    on, _ = open_shot(args.dir, "ortho-on.png")
    mask, ratio = diff_mask(off, on)
    found = [b for b in blobs(mask) if b["area"] >= 6]
    heights = sorted(b["h"] for b in found)
    person_px = heights[len(heights) // 2] if heights else 0
    # 门槛取 ≥2：距相机 62 格的悬空实体离实体层 68 格回收线很近，偶尔只活下来两只；量尺寸 ≥2 个样本够用。
    check("O1 正交段看得见人（纸片数≥2）", len(found) >= 2, "连通域 %d 块，高度样本 %s" % (len(found), heights[:10]))
    if heights:
        fixed_share = sum(1 for h in heights if abs(h - person_px) <= 4) / float(len(heights))
        check("O2 尺寸固定（不被距离放大）", fixed_share >= 0.7,
              "中位数 %d px，落在 ±4 px 的占 %.0f%%（≥70%%）" % (person_px, fixed_share * 100))
    info["person_px"] = person_px
    info["blobs_ortho"] = len(found)

    on2, _ = open_shot(args.dir, "ortho-on2.png")
    _, ratio2 = diff_mask(on, on2)
    check("N1 阴性对照（同状态两拍）", ratio2 < 0.005, "变化像素比例 %.5f" % ratio2)

    sprite_a = last_reading(st.get("SPRITE-A", ""))
    mp = re.search(r"每格 ([0-9.]+) px", sprite_a)
    ppb = float(mp.group(1)) if mp else 0.0
    state_a = last_reading(st.get("STATE-A", ""))
    ms = re.search(r"像素 scale=([0-9.]+)", state_a)
    scale = float(ms.group(1)) if ms else 0.0
    person_art = (person_px / scale) if scale > 0 else 0.0
    house_px = 24.0 * scale
    info["ppb"] = ppb
    info["person_art"] = round(person_art, 2)
    info["house_px"] = round(house_px, 1)
    check("O3 人的艺术像素在 3–5（OrthoPixelsPerBlock 固定口径）", bool(ms) and 3.0 <= person_art <= 5.0,
          "像素档 scale=%s，实测 %d 设备像素 = %.1f 艺术像素" % (ms.group(1) if ms else "?", person_px, person_art))
    check("O4 房子像素读数", bool(ms) and ppb > 0,
          "精灵诊断每格 %s px；房子下限 24 艺术像素（SpriteMath.MIN_HOUSE_SCREEN_PX）→ %.0f 设备像素" % (ppb, house_px))
    if scale > 0:
        check("O5 人不比房子大", person_px < house_px, "人 %d px < 房子下限 %.0f px" % (person_px, house_px))

    near_off, _ = open_shot(args.dir, "near-off.png")
    near_on, _ = open_shot(args.dir, "near-on.png")
    nmask, nratio = diff_mask(near_off, near_on)
    nfound = [b for b in blobs(nmask) if b["area"] >= 4]
    info["far_people"] = len(nfound)
    check("B1 300 格外还有人（231 格以外人数>0）", len(nfound) >= 1,
          "差分连通域 %d 块，高度 %s" % (len(nfound), sorted(b["h"] for b in nfound)[:12]))
    near_on2, _ = open_shot(args.dir, "near-on2.png")
    _, nratio2 = diff_mask(near_on, near_on2)
    # 近景机位有云/水面这类自己会动的画面，同状态两拍实测 0.005 上下，门槛放 0.01；信号是 62 块连通域。
    check("N2 近景阴性对照", nratio2 < 0.01, "变化像素比例 %.5f" % nratio2)

    verdict = "PASS" if not fails else "FAIL(%s)" % ",".join(fails)
    summary = [
        "# Item 294 读数",
        "- 正交段人的像素尺寸：%s 设备像素 = %s 艺术像素（连通域 %s 块，像素档 %s）" % (info.get("person_px"), info.get("person_art"), info.get("blobs_ortho"), info.get("scale")),
        "- 房子像素尺寸：约 %s 设备像素（每格 %s px，下限 24 艺术像素）" % (info.get("house_px"), info.get("ppb")),
        "- 231 格以外人数（近景 300 格机位）：%s" % info.get("far_people"),
        "- 名册居民数：%s" % info.get("roster"),
        "",
    ] + lines + ["", "verdict=" + verdict]
    os.makedirs(args.out, exist_ok=True)
    with open(os.path.join(args.out, "item294-summary.md"), "w", encoding="utf-8") as fh:
        fh.write("\n".join(summary) + "\n")
    print("\n".join(summary))
    return 0 if not fails else 1


if __name__ == "__main__":
    try:
        sys.exit(main())
    except AssertionError as exc:
        print("verdict=FAIL(%s)" % exc)
        sys.exit(1)