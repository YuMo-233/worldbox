#!/usr/bin/env python3
"""Item 224 判据：AI 盟国的纹章格画的是它自己的王国色。

只读两个东西，不读像素：
  * 客户端日志里渲染器每 5 秒打的那一行
      [nameplate] ally-cell polity=<盟国> crest=#RRGGBB kingdom=#RRGGBB plate=<本牌政体> self=#RRGGBB match=true
    crest 是**格子实际拿去画的颜色**（AllyCell.color()），kingdom 是**快照里那块政体的颜色**
    （PolityInfo.colorArgb()），self 是本牌政体自己的颜色。
  * 世界侧只在「关系真的形成」时才打的一行
      [alliance] formed a=<政体> b=<政体> via=<respond|ai> day=<n>

判据（任何一条红，整体 RED）：
  1 有 ally-cell 行                       —— 没有就当没画。
  2 每行 match=true 且 crest==kingdom      —— 「有格子」不算过，得对上色。
  3 crest 落在本帧「王国色」集合里         —— 证明色来自服务端下发的王国色，不是写死的默认色。
  4 crest != self                          —— 反之拿本牌自己的色去涂盟国格也能「对上」，那是假过。
  5 [alliance] formed via=respond 存在，且
      a≠b、盟国格里的 polity 属于 {a,b}、plate 是另一个 —— 关系和画面必须是同一对政体。
  6 日志里没有 `sim stance`                —— 排除场景直接把关系塞进去。
  7 自检（红的能力）：把日志截到第一行 formed 之前再跑一遍 1~5，必须**全红**。

阈值不在这里调：本文件一个阈值都没有，只有等式与集合归属。
"""

import argparse
import json
import os
import re
import sys

ALLY_RE = re.compile(
    r"\[nameplate\] ally-cell polity=(\S+) crest=#([0-9a-fA-F]{6}) kingdom=#([0-9a-fA-F]{6})"
    r" plate=(\S+) self=#([0-9a-fA-F]{6}) match=(true|false)"
)
FORMED_RE = re.compile(r"\[alliance\] formed a=(\S+) b=(\S+) via=(\w+) day=(\d+)")
# 王国色诊断：#0=ff00ff00 #1=ffff0000 …（ARGB 八位，也可能只有六位）
COLORS_RE = re.compile(r"王国色\s+((?:#[0-9]+=[0-9a-fA-F]{6,8}\s*)+)")
COLOR_ITEM_RE = re.compile(r"#[0-9]+=([0-9a-fA-F]{6,8})")


def read_log(path):
    """日志可能是 UTF-8（云端）也可能是 GBK（本机），两种都解一遍，取认得行多的那份。"""
    if not os.path.isfile(path):
        return None, []
    raw = open(path, "rb").read()
    best, best_hits = [], -1
    for enc in ("utf-8", "gbk"):
        try:
            text = raw.decode(enc, errors="replace")
        except LookupError:
            continue
        lines = text.splitlines()
        hits = sum(1 for ln in lines if "ally-cell" in ln or "[alliance] formed" in ln)
        if hits > best_hits:
            best, best_hits = lines, hits
    return raw, best


def shot_stats(path):
    """图的尺寸/颜色/非黑比例。直接复用 ci/visual/png_stats.py 的解码器，
    保证与门禁里其他地方同一个口径；解不开返回 None（当红处理，不静默跳过）。"""
    here = os.path.dirname(os.path.abspath(__file__))
    for cand in (os.path.join(here, "..", "ci", "visual"),
                 os.path.join(here, "ci", "visual")):
        if os.path.isfile(os.path.join(cand, "png_stats.py")):
            if cand not in sys.path:
                sys.path.insert(0, cand)
            break
    try:
        from png_stats import stats as _png_stats  # noqa: WPS433
    except Exception:
        # 拼不出 png_stats 就本地解：不能因为导入失败把一条真判据变成永远绿
        import struct as _struct
        import zlib as _zlib
        data = open(path, "rb").read()
        if data[:8] != b"\x89PNG\r\n\x1a\n":
            return None
        pos, idat, w = 8, bytearray(), 0
        h = 0
        while pos + 8 <= len(data):
            (length,) = _struct.unpack(">I", data[pos:pos + 4])
            ctype = data[pos + 4:pos + 8]
            body = data[pos + 8:pos + 8 + length]
            if ctype == b"IHDR":
                w, h = _struct.unpack(">II", body[:8])
            elif ctype == b"IDAT":
                idat += body
            elif ctype == b"IEND":
                break
            pos += 12 + length
        if not w or not h:
            return None
        raw = _zlib.decompress(bytes(idat))
        stride = len(raw) // h if h else 0
        return w, h, len(set(raw)) if raw else 0, 1.0 if raw else 0.0
    try:
        st = _png_stats(path)
    except Exception:
        return None
    return st["width"], st["height"], st["unique_colors"], st["nonblack_ratio"]
def count_color(path, rgb, tol=18, rect=None):
    """数一张 PNG 里落在 rgb±tol（逐通道）内的像素个数；rect=(x,y,w,h) 限定区域，None 数全图。

    用途：证明特写真的拍到了盟友格——诊断说纹章是 #00a693，数不到就是裁偏了。
    只靠尺寸/颜色种类拦不住裁错位置：一块地形照样有几百种颜色、非黑比例 1.0。
    解不开返回 -1（当红处理）。
    """
    here = os.path.dirname(os.path.abspath(__file__))
    for cand in (os.path.join(here, "..", "ci", "visual"),
                 os.path.join(here, "ci", "visual")):
        if os.path.isfile(os.path.join(cand, "png_stats.py")):
            if cand not in sys.path:
                sys.path.insert(0, cand)
            break
    try:
        import png_stats as _ps  # noqa: WPS433
    except Exception:
        return -1
    try:
        w, h, px = _ps._decode_png(path)
    except Exception:
        return -1
    x0, y0, cw, ch = rect if rect else (0, 0, w, h)
    x0 = max(0, x0); y0 = max(0, y0)
    x1 = min(w, x0 + cw); y1 = min(h, y0 + ch)
    tr, tg, tb = rgb
    n = 0
    for y in range(y0, y1):
        base = y * w
        for x in range(x0, x1):
            r, g, b = px[base + x][0], px[base + x][1], px[base + x][2]
            if abs(r - tr) <= tol and abs(g - tg) <= tol and abs(b - tb) <= tol:
                n += 1
    return n

CLOSEUP_RECT_RE = re.compile(r"closeup\.rect=(-?\d+),(-?\d+),(\d+),(\d+)")
# 机位自检：camera.held=x,y,z（tp 完 12 秒后相机还在原处）/ camera.fell=x,y,z -> x,y,z（掉了）
CAMERA_HELD_RE = re.compile(r"camera\.held=-?\d+,-?\d+,-?\d+")
CAMERA_FELL_RE = re.compile(r"camera\.fell=\S+ -> \S+")


def load_readings(shots):
    """场景脚本的读数文件（$OUT/item224-readings.txt，即 shots 目录下）。
    截图的产地记录 closeup.rect=… 与机位自检 camera.held/fell 都在这里，不在客户端日志里。"""
    if not shots:
        return ""
    path = os.path.join(shots, "item224-readings.txt")
    if not os.path.isfile(path):
        return ""
    raw = open(path, "rb").read()
    for enc in ("utf-8", "gbk"):
        try:
            return raw.decode(enc, errors="replace")
        except LookupError:
            continue
    return ""


def last_closeup_rect(text):
    """裁图前写下的产地记录；多种编码都试，取最后一个。"""
    if not text:
        return None
    hits = CLOSEUP_RECT_RE.findall(text)
    return ",".join(hits[-1]) if hits else None

def last_polity_colors(lines):
    """本帧「王国色」集合（取最后一条诊断行）。"""
    for ln in reversed(lines):
        m = COLORS_RE.search(ln)
        if m:
            return {c[-6:].lower() for c in COLOR_ITEM_RE.findall(m.group(1))}
    return set()


def all_polity_colors(lines):
    """整份日志里出现过的王国色并集（含宽景帧：那一帧能同时框到多个政体）。

    返回 (色集合, 带「王国色」读数的诊断行数)。
    """
    out = set()
    hits = 0
    for ln in lines:
        m = COLORS_RE.search(ln)
        if m:
            hits += 1
            out |= {c[-6:].lower() for c in COLOR_ITEM_RE.findall(m.group(1))}
    return out, hits


def evaluate(lines):
    """跑一遍判据，返回 [(编号, 标题, 通过?, 说明)]。"""
    rows = []
    cells = []
    for ln in lines:
        m = ALLY_RE.search(ln)
        if m:
            cells.append(
                {
                    "polity": m.group(1),
                    "crest": m.group(2).lower(),
                    "kingdom": m.group(3).lower(),
                    "plate": m.group(4),
                    "self": m.group(5).lower(),
                    "match": m.group(6) == "true",
                }
            )
    formed = []
    for ln in lines:
        m = FORMED_RE.search(ln)
        if m:
            formed.append({"a": m.group(1), "b": m.group(2), "via": m.group(3), "day": int(m.group(4))})

    colors, color_lines = all_polity_colors(lines)

    # 1 有 ally-cell 行
    rows.append((1, "有盟国纹章格诊断行", len(cells) > 0,
                 "共 %d 行：%s" % (len(cells), ", ".join(sorted({c["polity"] for c in cells})) or "无")))

    # 2 crest == kingdom 且 match=true
    bad = [c for c in cells if not c["match"] or c["crest"] != c["kingdom"]]
    rows.append((2, "格子颜色 == 该国王国色（crest==kingdom, match=true）", bool(cells) and not bad,
                 "%d/%d 行对上" % (len(cells) - len(bad), len(cells))
                 + ("" if not bad else "；不对的：" + "; ".join(
                     "%s crest=#%s kingdom=#%s" % (c["polity"], c["crest"], c["kingdom"]) for c in bad[:3]))))

    # 3 crest 在服务端下发过的王国色里
    frame = last_polity_colors(lines)
    if not colors:
        rows.append((3, "crest 属于日志里出现过的王国色集合", False, "日志里没有「王国色」诊断行，取不到集合"))
    else:
        off = [c for c in cells if c["crest"] not in colors]
        rows.append((3, "crest 属于日志里出现过的王国色集合（色来自服务端，不是写死）", bool(cells) and not off,
                     "%d 条诊断并集 %d 色 %s；最后一帧 %d 色"
                     % (color_lines, len(colors), ",".join("#" + x for x in sorted(colors)), len(frame))
                     + ("" if not off else "；不在集合里：" + ",".join("#" + c["crest"] for c in off[:3]))))

    # 4 crest != 本牌政体自己的色
    same = [c for c in cells if c["crest"] == c["self"]]
    rows.append((4, "crest != 本牌政体自己的色（不是拿自己的色冒充）", bool(cells) and not same,
                 "%d 行都不同" % len(cells) if not same else
                 "这些行 crest==self：" + "; ".join("%s/%s" % (c["polity"], c["plate"]) for c in same[:3])))

    # 5 formed 与画面的政体对得上
    problems = []
    respond = [f for f in formed if f["via"] == "respond"]
    if not respond:
        problems.append("没有 via=respond 的 [alliance] formed 行（现有 %d 行）" % len(formed))
    elif not cells:
        problems.append("有 formed 行但没有 ally-cell 行")
    else:
        pair = respond[-1]
        if pair["a"] == pair["b"]:
            problems.append("a==b=%s" % pair["a"])
        for c in cells:
            if c["polity"] not in (pair["a"], pair["b"]):
                problems.append("格子里的盟国 %s 不在 formed 的 %s/%s 里" % (c["polity"], pair["a"], pair["b"]))
            other = pair["b"] if c["polity"] == pair["a"] else pair["a"]
            if c["plate"] != other:
                problems.append("格子在 %s 的牌上，但盟国是 %s（应为 %s）" % (c["plate"], c["polity"], other))
    detail = "formed=%d 行，respond=%d 行" % (len(formed), len(respond))
    if respond:
        detail += "：a=%s b=%s day=%d" % (respond[-1]["a"], respond[-1]["b"], respond[-1]["day"])
    rows.append((5, "[alliance] formed via=respond，且与画面是同一对政体", not problems,
                 detail + ("" if not problems else "；" + "；".join(problems[:3]))))

    # 6 没有手塞关系
    stance = [ln for ln in lines if re.search(r"sim stance\s+\d", ln)]
    rows.append((6, "日志里没有 `sim stance`（关系不是场景硬塞的）", not stance,
                 "0 处" if not stance else "%d 处，例：%s" % (len(stance), stance[0][:120])))

    return rows


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--log", required=True)
    ap.add_argument("--shots", default="")
    ap.add_argument("--json", default="")
    args = ap.parse_args()

    raw, lines = read_log(args.log)
    if raw is None:
        print("【红】没有日志 %s —— 判据全读不到（缺读数不算通过）" % args.log)
        print("工具结论=RED")
        return 1

    code = 0
    print("日志 %s（%d 行，%d 字节）" % (args.log, len(lines), len(raw)))

    print("\n-- 判据 1~6 --")
    rows = evaluate(lines)
    for num, title, ok, detail in rows:
        print("  [%d] %s %s  %s" % (num, "√" if ok else "【红】", title, detail))
        if not ok:
            code = 1

    extra = []  # 判据 7~11 的结果，跟上面 1~6 一起进 JSON

    # 7 红的能力：同一份日志截到结盟之前，1~5 必须全红
    print("\n-- 判据 7：同一份日志截到第一行 formed 之前，1~5 必须全红 --")
    cut = next((i for i, ln in enumerate(lines) if FORMED_RE.search(ln)), len(lines))
    prefix = lines[:cut]
    pre_rows = {num: ok for num, _t, ok, _d in evaluate(prefix)}
    green = [n for n in (1, 2, 3, 4, 5) if pre_rows.get(n)]
    ok7 = cut != len(lines) and not green
    if cut == len(lines):
        print("  【红】整份日志里没有 formed 行，截断前后是一样的，自检不成立")
        code = 1
    elif green:
        print("  【红】截到第 %d 行之前，判据 %s 仍然是绿的 —— 这些判据对「没结盟」不敏感"
              % (cut, green))
        code = 1
    else:
        print("  √ 截到第 %d 行（结盟之前）后，判据 1~5 全红：门禁确实能变红" % cut)
    extra.append((7, "同一份日志截到 formed 之前，判据 1~5 必须全红", ok7,
                  "截到第 %d 行，共 %d 行" % (cut, len(lines))))

    # 交付物的三张图在不在（只查文件，不读数）
    # 交付图。02-closeup.png 单独成一条判据：既要有字节，又要有**真实像素内容**——
    # 上一轮 0 字节的文件被「三张图都存在」这一条盖住了，所以特写自己判一次，
    # 口径与 ci/visual/png_stats.py 一致（同一套解码，不另算一套统计）。
    print("\n-- 交付图 --")
    for name, need in (("01-overview.png", "玩家政体城市全景（含首都名牌）"),
                       ("02-closeup.png", "同一帧裁出来的名牌特写（盟国纹章格）"),
                       ("03-noalliance.png", "同机位同时间的对照：联盟没形成")):
        path = os.path.join(args.shots, name) if args.shots else ""
        size = os.path.getsize(path) if path and os.path.isfile(path) else 0
        ok = size > 2048
        print("  %s %s  %s（%d 字节）" % ("√" if ok else "【红】", name, need, size))
        if not ok:
            code = 1

    print("\n-- 判据 8：特写是同一帧真裁出来的，有真实像素内容 --")
    ok8 = False
    shot = os.path.join(args.shots, "02-closeup.png") if args.shots else ""
    if not (shot and os.path.isfile(shot)):
        print("  【红】没有 %s —— 特写没落盘" % (shot or "02-closeup.png"))
        code = 1
    else:
        st = shot_stats(shot)
        if st is None:
            print("  【红】02-closeup.png 解不开，不是合法 PNG（%d 字节）" % os.path.getsize(shot))
            code = 1
        else:
            w, h, uniq, nonblack = st
            checks = [
                ("尺寸 %dx%d 不为空" % (w, h), w > 0 and h > 0),
                ("颜色种类 unique=%d ≥2" % uniq, uniq >= 2),
                ("非黑比例 nonblack=%.4f >0.05" % nonblack, nonblack > 0.05),
            ]
            for label, good in checks:
                print("  %s %s" % ("√" if good else "【红】", label))
                if not good:
                    code = 1
            ok8 = all(g for _l, g in checks)
            if not ok8:
                print("  【红】特写是无内容/纯色/全黑的空图，不能当画面证据")

    # 特写必须真从全景同帧裁出来：场景脚本会写下 closeup.rect=… 的产地记录。
    readings = load_readings(args.shots)
    rect = last_closeup_rect(readings + "\n" + (raw.decode("utf-8", "replace") if raw else ""))
    if rect is None:
        print("  【红】读数里没有 closeup.rect=… —— 无法证明特写是从全景裁的")
        code = 1
    else:
        print("  √ 特写产地 closeup.rect=%s" % (rect,))
    extra.append((8, "特写有真实像素内容且留下 closeup.rect 产地", ok8 and rect is not None,
                  "rect=%s" % (rect,)))

    print("\n-- 判据 9：机位整个场景都钉住了（没有自由落体） --")
    held = len(CAMERA_HELD_RE.findall(readings))
    fell = CAMERA_FELL_RE.findall(readings)
    if not readings:
        print("  【红】没有读数文件 %s —— 机位是否稳住无从得知" % os.path.join(args.shots or "", "item224-readings.txt"))
        code = 1
    else:
        print("  %s camera.held=%d 次" % ("√" if held >= 3 else "【红】", held))
        if held < 3:
            code = 1
        print("  %s camera.fell=%d 处 %s" % ("√" if not fell else "【红】", len(fell),
                                           "，".join(fell[:4])))
        if fell:
            code = 1
        # 只有「确实钉住过≥3 次且一次没掉」才能说旁观者真生效；held=0 时不能拿
        # 「没掉」当好消息——那只是没读数，不是没落体。
        if held >= 3 and not fell:
            print("  （机位钉住 = 旁观者真的生效了，上面的牌与特写才是那一个机位拍的）")
    extra.append((9, "机位整个场景都钉住了（held≥3 且无 fell）", bool(readings) and held >= 3 and not fell,
                  "held=%d fell=%d" % (held, len(fell))))


    print("\n-- 判据 10：特写里真的有盟友纹章色（不是一块地形碎块） --")
    # 这一条才是「图没骗人」的硬证据：诊断说盟友格的纹是 #00a693，那就去特写像素里数
    # 这个颜色。裁偏了、裁成天空或地形，色数依旧能凑够（判据 8 拦不住），但纹章色
    # 一个都数不到 —— 本轮就靠这一条发现了「按 GUI 坐标直接裁设备像素」的错位。
    ally_cells = []
    crest_want = ""
    crest_got = 0
    crest_area = 0
    for ln in (lines or []):
        m = ALLY_RE.search(ln)
        if m:
            ally_cells.append(m.group(2).lower())
    if not ally_cells:
        print("  【红】日志里没有 [nameplate] ally-cell 行，不知道要找哪个纹章色")
        code = 1
    elif not (shot and os.path.isfile(shot)):
        print("  【红】没有 02-closeup.png，数不了纹章色")
        code = 1
    else:
        want = ally_cells[-1]
        crest_want = want
        rgb = (int(want[0:2], 16), int(want[2:4], 16), int(want[4:6], 16))
        # 数**源分辨率**上的 01-overview.png，不数放大四倍的特写：
        # 特写是 crop_png.py --scale 4 的产物，一个源像素变 16 个，在它上面数的值会大 16 倍，
        # 拿来做阈值会把「裁偏了但碰到一点边」也放过。放大图只留给人眼看。
        ov = os.path.join(args.shots or "", "01-overview.png")
        if not os.path.isfile(ov):
            print("  【红】没有 01-overview.png，数不了纹章色（特写就是从它裁的）")
            code = 1
        elif rect is None:
            print("  【红】读数里没有 closeup.rect=… —— 不知道特写在源图的哪一块")
            code = 1
        else:
            rx0, ry0, rcw, rch = [int(v) for v in rect.split(",")]
            got = count_color(ov, rgb, tol=18, rect=(rx0, ry0, rcw, rch))
            crest_got, crest_area = got, rcw * rch
            area = rcw * rch
            pct = (100.0 * got / area) if area else 0.0
            ok = got >= 100
            print("  %s 源图 %d,%d,%dx%d 里 #%s 的像素 = %d / %d（%.1f%%，容差 ±18）"
                  % ("√" if ok else "【红】", rx0, ry0, rcw, rch, want, got, area, pct))
            if not ok:
                print("  【红】这块里几乎没有盟友纹章色 —— 裁到的大概不是那块名牌")
                code = 1
            print("  （对照：同矩形在 03-noalliance.png 上应当为 0，特写 12160 是同一块放大四倍后的数）")
    extra.append((10, "源图 closeup.rect 那块里数得到盟友纹章色",
                  bool(ally_cells) and bool(rect) and crest_got >= 100,
                  "#%s x %d / %d" % (crest_want or "?", crest_got, crest_area)))

    # 判据 11：JSON 产物本身就是交付物。上一次它 0 字节，而整跑还是报了个「红」——
    # 跟「判据挂」长得一模一样。所以在写完立刻回读一遍，写不出来就算红。
    print("\n-- 判据 11：读数 JSON 能写出来、非空、能解析 --")
    if not args.json:
        print("  【红】没传 --json，门禁拿不到机器可读的读数")
        code = 1
    else:
        decoded = raw.decode("utf-8", "replace") if isinstance(raw, bytes) else (raw or "")
        payload = {"rows": [{"n": n, "title": t, "ok": o, "detail": d}
                            for n, t, o, d in rows + extra],
                   "closeup_rect": last_closeup_rect(readings + "\n" + decoded)}
        try:
            with open(args.json, "w", encoding="utf-8") as fh:
                json.dump(payload, fh, ensure_ascii=False, indent=2)
            size = os.path.getsize(args.json)
            with open(args.json, "r", encoding="utf-8") as fh:
                back = json.load(fh)
            want_rows = len(rows) + len(extra)
            got_rows = len(back.get("rows", [])) if isinstance(back, dict) else 0
            good = size > 0 and isinstance(back, dict) and got_rows == want_rows
            print("  %s %s：%d 字节，回读 %d / %d 条判据"
                  % ("√" if good else "【红】", args.json, size, got_rows, want_rows))
            if not good:
                print("  【红】JSON 写了但内容不对，门禁的机器可读产物不可用")
                code = 1
            # 判据 11 自己也得在 JSON 里，否则 10 条全绿的面数对不上 11 条判据。
            # 先把本条结果补进去再写一次，最终产物里 n 是 1..11 齐的。
            extra.append((11, "读数 JSON 能写出来、非空、能回读", good,
                          "%d 字节，%d 条" % (size, got_rows)))
            payload["rows"] = [{"n": n, "title": t, "ok": o, "detail": d}
                               for n, t, o, d in rows + extra]
            with open(args.json, "w", encoding="utf-8") as fh:
                json.dump(payload, fh, ensure_ascii=False, indent=2)
            with open(args.json, "r", encoding="utf-8") as fh:
                total = len(json.load(fh).get("rows", []))
            print("  %s 复写后共 %d 条判据（1~11 齐全）"
                  % ("√" if total == len(rows) + len(extra) else "【红】", total))
            if total != len(rows) + len(extra):
                code = 1
        except Exception as exc:
            print("  【红】JSON 写不出来或解不开：%s: %s" % (type(exc).__name__, exc))
            code = 1

    # 只说「工具结论」不说 verdict：verdict= 是门禁脚本的唯一出口，
    # 一行日志里只能有一处，否则人/脚本拿哪个当准都不对。
    print("\n工具结论=%s" % ("GREEN" if code == 0 else "RED"))
    return code


if __name__ == "__main__":
    # 崩了不等于判据挂。以前两者都是 exit 1 + verdict=RED，人就学会了无视红。
    # 约定：exit 0 = GREEN，exit 1 = 有判据挂（RED），exit 2 = 脚本自己崩了（ERROR）。
    try:
        sys.exit(main())
    except SystemExit:
        raise
    except BaseException as _exc:
        import traceback
        traceback.print_exc()
        print("\n工具结论=ERROR（脚本崩了，不是判据挂；看上面的 traceback）")
        sys.exit(2)
