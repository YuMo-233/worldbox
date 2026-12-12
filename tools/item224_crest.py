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
        print("verdict=RED")
        return 1

    code = 0
    print("日志 %s（%d 行，%d 字节）" % (args.log, len(lines), len(raw)))

    print("\n-- 判据 1~6 --")
    rows = evaluate(lines)
    for num, title, ok, detail in rows:
        print("  [%d] %s %s  %s" % (num, "√" if ok else "【红】", title, detail))
        if not ok:
            code = 1

    # 7 红的能力：同一份日志截到结盟之前，1~5 必须全红
    print("\n-- 判据 7：同一份日志截到第一行 formed 之前，1~5 必须全红 --")
    cut = next((i for i, ln in enumerate(lines) if FORMED_RE.search(ln)), len(lines))
    prefix = lines[:cut]
    pre_rows = {num: ok for num, _t, ok, _d in evaluate(prefix)}
    green = [n for n in (1, 2, 3, 4, 5) if pre_rows.get(n)]
    if cut == len(lines):
        print("  【红】整份日志里没有 formed 行，截断前后是一样的，自检不成立")
        code = 1
    elif green:
        print("  【红】截到第 %d 行之前，判据 %s 仍然是绿的 —— 这些判据对「没结盟」不敏感"
              % (cut, green))
        code = 1
    else:
        print("  √ 截到第 %d 行（结盟之前）后，判据 1~5 全红：门禁确实能变红" % cut)

    # 交付物的三张图在不在（只查文件，不读数）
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

    if args.json:
        with open(args.json, "w", encoding="utf-8") as fh:
            json.dump({"rows": [{"n": n, "title": t, "ok": o, "detail": d} for n, t, o, d in rows]},
                      fh, ensure_ascii=False, indent=2)

    print("\nverdict=%s" % ("GREEN" if code == 0 else "RED"))
    return code


if __name__ == "__main__":
    sys.exit(main())
