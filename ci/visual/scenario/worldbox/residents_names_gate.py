#!/usr/bin/env python3
"""G330/G331 判据：KING/LEADER 才有名牌，且名牌上是中文名（云端拍图门禁）。

场景见同目录 residents-names.sh：同机位（799 121 807 yaw180 pitch10）、同一块灰混凝土背墙，
只换「台上站的是 CITIZEN 还是 KING」，各拍一张。本判据只吃像素，不读游戏状态。

口径：
  1. 用无实体参照帧 names-bg.png 与实体帧差分，8 连通域里挑「人形剪影」（面积/高度过门限），
     按 x 从小到大排 = human(798) / zombie(800) / skeleton(802)。剪影 bbox 顶边就是头顶；
  2. 头顶条带 = 头顶向上 3~30 px、左右各 40 px。工单先写的是 14~30 px，按云端实测改成 3~30：
     人形 90 px 高（约 50 px/格），名牌字形实测落在头顶上方 4~20 px（human 12~4 px、
     zombie 19~12 px、skeleton 20~13 px），14 px 下限会把 human 的字切掉一半；
  3. **近白像素** = R,G,B 三通道都 ≥ 200。背景是灰混凝土（≈128 三通道）与天空，
     名牌字是纯白（`font.drawInBatch(..., -1, ...)`）；所以「条带有近白像素」= 画了白字；
  4. G330：CITIZEN 三条带近白像素必须**都为 0**；
     G331：KING 三条带近白像素必须**都 > 0**，且三条带里近白像素的水平跨度 ≤ 60 px ——
     裸翻译键 `entity.worldbox.human_resident` 是 30 个 ASCII 字符（每字符 6 字体像素、
     0.15 格 ≈ 6.4 px），整串宽度 ≈ 190 px，绝不可能塞进 60 px；2~3 个汉字约 20~30 px。
     这条把「画出来的到底是不是裸键」按宽度卡死，不依赖 OCR。

只输出数字与结论，不打印图片本体。用法：
  python3 residents_names_gate.py --dir <图目录> --out <输出目录>
退出码：两组全成立 = 0，否则 1。
"""
from __future__ import annotations

import argparse
import importlib.util
import os
import sys
from pathlib import Path

# ---- 场景常量（与 residents-names.sh 一一对应，改场景必须同步改这里）---------
RACES = ("human", "zombie", "skeleton")
ENT_X = {"human": 798, "zombie": 800, "skeleton": 802}
# 名字（ResidentNames.name(20261206L, 7, 11001..11003) 实算值），报告里用来对照
EXPECTED_NAME = {"human": "粟桂玲", "zombie": "秦杰", "skeleton": "华梦晨"}

# ---- 像素阈值 ---------------------------------------------------------------
DIFF_CHANNEL = 24        # 与 residents_gate.py 同一门限：任一通道差 > 24 记为实体像素
MIN_BODY_AREA = 400      # 人形剪影至少 400 px（云端单人特写实测 1000+）
MIN_BODY_HEIGHT = 40     # 1.8 格人形在云端实测 90 px，40 px 是底线
BODY_CLUSTER_DX = 30     # 同一实体被拆成几块时（骨架骨头之间有缝），按 cx 距离并回去；相邻实体 cx 差 ~85 px
BAND_UP_FROM = 3         # 条带：头顶向上 3 px（避开头顶抗锯齿）
BAND_UP_TO = 30          # 条带：头顶向上 30 px（云端实测名牌字形落在头顶上方 4~20 px）
BAND_HALF_WIDTH = 40     # 条带：左右各 40 px
WHITE_LEVEL = 200        # 近白：三通道都 ≥ 200
MAX_TEXT_SPAN_PX = 60    # 2~3 个汉字 ≈ 20~30 px；裸键 30 字符 ≈ 190 px
MIN_WHITE_PIXELS = 8     # 字号 9~10 px 的三个汉字，抗锯齿后至少几十个近白像素；8 是底线


# ---------------------------------------------------------------------------
# 读图：优先 PIL，没有就用通用层 png_stats._decode_png（纯 python）
# ---------------------------------------------------------------------------
def load_decoder(repo_root: Path):
    candidates = []
    if os.environ.get("VB_LIB_DIR"):
        candidates.append(Path(os.environ["VB_LIB_DIR"]) / "png_stats.py")
    candidates.append(repo_root / "ci" / "visual" / "png_stats.py")
    for path in candidates:
        if path.is_file():
            spec = importlib.util.spec_from_file_location("vb_png_stats_n", path)
            module = importlib.util.module_from_spec(spec)
            spec.loader.exec_module(module)
            return module._decode_png
    return None


def make_loader(repo_root: Path):
    decode = load_decoder(repo_root)

    def load(path: Path):
        try:
            from PIL import Image
            with Image.open(path) as im:
                im = im.convert("RGB")
                w, h = im.size
                data = im.tobytes()
                return w, h, list(zip(data[0::3], data[1::3], data[2::3]))
        except Exception as exc:
            if decode is None:
                raise SystemExit(f"读不了 {path}：{exc}，且找不到 png_stats.py") from exc
            return decode(str(path))

    return load


def diff_mask(w1, h1, a, w2, h2, b):
    if (w1, h1) != (w2, h2):
        return None
    mask = bytearray(w1 * h1)
    for i in range(w1 * h1):
        pa, pb = a[i], b[i]
        if (abs(pa[0] - pb[0]) > DIFF_CHANNEL or abs(pa[1] - pb[1]) > DIFF_CHANNEL
                or abs(pa[2] - pb[2]) > DIFF_CHANNEL):
            mask[i] = 1
    return mask


def components(mask, w, h):
    """8 连通域，只回 bbox/面积/质心。"""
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
                row = ny * w
                for dx in (-1, 0, 1):
                    nx = x + dx
                    if nx < 0 or nx >= w:
                        continue
                    j = row + nx
                    if mask[j] and not seen[j]:
                        seen[j] = 1
                        stack.append(j)
        out.append({"area": area, "x0": x0, "y0": y0, "x1": x1, "y1": y1,
                    "cx": sx / area, "cy": sy / area})
    return out


def bodies(comps):
    """挑出人形剪影，并把同一实体被拆开的几块按 cx 距离并回去（骨架骨头之间有缝）。

    云端实测：人形长 90 px、宽 ~45 px，相邻实体 cx 相差 ~85 px；骨架会裂成上下两块，
    cx 只差 5 px。所以「cx 距离 ≤ 30 px 视为同一实体」不会把邻居并错。
    """
    picked = [c for c in comps
              if c["area"] >= MIN_BODY_AREA and (c["y1"] - c["y0"] + 1) >= MIN_BODY_HEIGHT]
    picked.sort(key=lambda c: c["cx"])
    clusters: list[dict] = []
    for comp in picked:
        if clusters and abs(comp["cx"] - clusters[-1]["cx"]) <= BODY_CLUSTER_DX:
            cluster = clusters[-1]
            total = cluster["area"] + comp["area"]
            cluster["cx"] = (cluster["cx"] * cluster["area"] + comp["cx"] * comp["area"]) / total
            cluster["area"] = total
            cluster["y0"] = min(cluster["y0"], comp["y0"])
            cluster["y1"] = max(cluster["y1"], comp["y1"])
            cluster["x0"] = min(cluster["x0"], comp["x0"])
            cluster["x1"] = max(cluster["x1"], comp["x1"])
            cluster["parts"] += 1
        else:
            clusters.append(dict(comp, parts=1))
    clusters.sort(key=lambda c: c["cx"])
    return clusters


def band_stats(pixels, w, h, cx, head_top):
    """头顶条带（14~30 px 上方、左右各 40 px）里的近白像素统计。"""
    y_hi = head_top - BAND_UP_FROM
    y_lo = head_top - BAND_UP_TO
    xa = max(0, int(round(cx)) - BAND_HALF_WIDTH)
    xb = min(w - 1, int(round(cx)) + BAND_HALF_WIDTH)
    count = 0
    minx, maxx = None, None
    miny, maxy = None, None
    for y in range(max(0, y_lo), min(h - 1, y_hi) + 1):
        row = y * w
        for x in range(xa, xb + 1):
            p = pixels[row + x]
            if p[0] >= WHITE_LEVEL and p[1] >= WHITE_LEVEL and p[2] >= WHITE_LEVEL:
                count += 1
                if minx is None or x < minx:
                    minx = x
                if maxx is None or x > maxx:
                    maxx = x
                if miny is None or y < miny:
                    miny = y
                if maxy is None or y > maxy:
                    maxy = y
    span = (maxx - minx + 1) if minx is not None else 0
    return {"count": count, "span": span, "rows": (max(0, y_lo), min(h - 1, y_hi)),
            "dx": (xa, xb), "bbox": (minx, miny, maxx, maxy)}


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", required=True, help="图目录（names-bg/citizen/king.png）")
    ap.add_argument("--out", required=True, help="输出目录（写 g333-names.txt / g333-names.md）")
    ap.add_argument("--repo-root", default=".", help="仓库根（找 ci/visual/png_stats.py）")
    args = ap.parse_args()

    shot_dir = Path(args.dir)
    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)
    repo_root = Path(args.repo_root).resolve()
    load = make_loader(repo_root)

    lines: list[str] = []
    failures: list[str] = []

    def say(text: str = "") -> None:
        print(text)
        lines.append(text)

    def fail(text: str) -> None:
        failures.append(text)
        say(f"FAIL  {text}")

    def ok(text: str) -> None:
        say(f"PASS  {text}")

    bg_path = shot_dir / "names-bg.png"
    cit_path = shot_dir / "names-citizen.png"
    king_path = shot_dir / "names-king.png"
    for path in (bg_path, cit_path, king_path):
        if not path.is_file():
            fail(f"缺图 {path.name}")
    if failures:
        return report(out_dir, lines, failures)

    bw, bh, bg = load(bg_path)
    say(f"参照帧 {bg_path.name}: {bw}x{bh}")
    shots = {}
    for name, path in (("citizen", cit_path), ("king", king_path)):
        w, h, pixels = load(path)
        mask = diff_mask(bw, bh, bg, w, h, pixels)
        if mask is None:
            fail(f"{path.name} 尺寸 {w}x{h} 与参照帧 {bw}x{bh} 不一致，差分无从做起")
            continue
        comps = components(mask, w, h)
        found = bodies(comps)
        say(f"{path.name}: 连通域 {len(comps)} 个，人形剪影 {len(found)} 个")
        if len(found) != 3:
            fail(f"{path.name} 应有三个人形剪影，实际 {len(found)}")
            continue
        shots[name] = {"path": path, "w": w, "h": h, "pixels": pixels,
                       "bodies": found, "comps": comps}

    if failures:
        return report(out_dir, lines, failures)

    # ---- G330：CITIZEN 头顶条带近白像素必须为 0 ----------------------------
    say("")
    say("== G330 CITIZEN：头顶条带近白像素必须 = 0 ==")
    cit = shots["citizen"]
    for race, body in zip(RACES, cit["bodies"]):
        st = band_stats(cit["pixels"], cit["w"], cit["h"], body["cx"], body["y0"])
        say(f"  {race:8s} cx={body['cx']:.1f} 块={body['parts']} 头顶 y={body['y0']} "
            f"条带 y={st['rows'][0]}..{st['rows'][1]} x={st['dx'][0]}..{st['dx'][1]} "
            f"近白={st['count']} 跨度={st['span']}px")
        if st["count"] != 0:
            fail(f"G330 {race} CITIZEN 头顶条带有 {st['count']} 个近白像素（应为 0）")

    # ---- G331：KING 头顶条带近白像素必须 > 0，且跨度不可能是裸键 -------------
    say("")
    say("== G331 KING：头顶条带近白像素 > 0，且水平跨度 ≤ "
        f"{MAX_TEXT_SPAN_PX} px（裸键 ≈190 px） ==")
    king = shots["king"]
    for race, body in zip(RACES, king["bodies"]):
        st = band_stats(king["pixels"], king["w"], king["h"], body["cx"], body["y0"])
        say(f"  {race:8s} cx={body['cx']:.1f} 块={body['parts']} 头顶 y={body['y0']} "
            f"条带 y={st['rows'][0]}..{st['rows'][1]} x={st['dx'][0]}..{st['dx'][1]} "
            f"近白={st['count']} 跨度={st['span']}px 期望名={EXPECTED_NAME[race]}")
        if st["count"] < MIN_WHITE_PIXELS:
            fail(f"G331 {race} KING 头顶条带近白像素只有 {st['count']}（应 ≥ {MIN_WHITE_PIXELS}）")
        elif st["span"] > MAX_TEXT_SPAN_PX:
            fail(f"G331 {race} KING 名牌宽度 {st['span']} px > {MAX_TEXT_SPAN_PX} px："
                 "不像 2~3 个汉字，像裸翻译键")

    # ---- 反向对照：KING 多出来的近白像素只能来自名牌 -------------------------
    say("")
    say("== 对照：CITIZEN 与 KING 头顶条带近白像素之差（应 = KING 的读数） ==")
    for race, cb, kb in zip(RACES, cit["bodies"], king["bodies"]):
        cs = band_stats(cit["pixels"], cit["w"], cit["h"], cb["cx"], cb["y0"])
        ks = band_stats(king["pixels"], king["w"], king["h"], kb["cx"], kb["y0"])
        say(f"  {race:8s} CITIZEN={cs['count']:5d}  KING={ks['count']:5d}  差={ks['count'] - cs['count']}")

    return report(out_dir, lines, failures)


def report(out_dir: Path, lines: list[str], failures: list[str]) -> int:
    text = "\n".join(lines) + "\n"
    if failures:
        text += "\n结论：不成立\n" + "".join(f"  - {f}\n" for f in failures)
    else:
        text += "\n结论：G330 与 G331 都成立\n"
    (out_dir / "g333-names.txt").write_text(text, encoding="utf-8")
    md = ["### G330/G331 居民名牌（云端像素）", "```", text.rstrip(), "```", ""]
    (out_dir / "g333-names.md").write_text("\n".join(md), encoding="utf-8")
    print(text, end="")
    return 0 if not failures else 1


if __name__ == "__main__":
    sys.exit(main())
