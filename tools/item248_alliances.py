#!/usr/bin/env python3
"""Item 248 云端判据：一局里两个联盟各自一种颜色（联盟色板独立于王国色）。

只读文本，不解码像素 —— 这样判的不是「我觉得这块看着蓝」，而是渲染器自己算出来的那张表：

  * 图层诊断行 ``[map-layer] mode=… groups=… colors=… wars=…`` 是渲染器**重建并上传完**疆域几何
    之后才打的（``TerritoryArtLayer``），所以它出现就等于「画面真的按这张表重画过」，不是算完就算了。
  * 图例行是写完 DOM 之后从 DOM 回读的（``MapLayerHud.logLegend``），名字是页面上真渲染的那段字。
  * 名册来自服务端 ``/worldbox diplo alliance list`` 的回显，是图例名字的独立来源。

判据（任何一条不成立就退出码 1）：

  1. 日志里有一条**联盟图层**的诊断行，且至少两个联盟分组；
  2. 每个分组内部成员同色（同联盟同色）；
  3. 两个分组的颜色不同 —— 这就是「异盟异色」，本次任务的正面判据；
  4. 每个盟的盟色都不等于其成员自己的王国色 —— 联盟色没有借创始国的王国色；
  5. 图例行数与分组数一致、色块齐全、颜色都来自盟色表，且**逐行颜色互不相同**（"图例上两个盟确实两种色"）；
  6. 图例里的联盟名都能在服务端名册里找到。

期望颜色一个都不硬编码：全部从同一份日志里对出来。颜色写死的话，改一次色板就得改一次判据，
判据就会慢慢变成「照抄实现」。
"""

from __future__ import annotations

import argparse
import json
import re
import sys

# ------------------------------------------------------------------ 日志行格式

# [map-layer] mode=alliance groups=1,2/3,4 colors=1:#2A6BFF,2:#2A6BFF,3:#3AAE3A,4:#3AAE3A wars=
LAYER_RE = re.compile(r"\[map-layer\] mode=(\S*) groups=(\S*) colors=(\S*) wars=(\S*)")
# [map-layer] legend=甲乙盟:#2A6BFF,丙丁盟:#3AAE3A
LEGEND_SUM_RE = re.compile(r"\[map-layer\] legend=(.*)$")
# [map-layer] legend name=甲乙盟 id=1 color=#2A6BFF swatch=yes
LEGEND_ROW_RE = re.compile(r"\[map-layer\] legend name=(.*?) id=(-?\d+) color=(\S*) swatch=(\S+)")
# 联盟 #1 甲乙盟 等级1（…） 成员 #1 甲国、#2 乙国
ROSTER_RE = re.compile(r"联盟 #(\d+)\s+(.+?)\s+等级")
MIN_GROUPS = 2

# 输出里有 ✓/✗ 和中文：云端 runner 偶尔跑在 POSIX locale 下，编码不是 UTF-8 时
# print 会直接抛 UnicodeEncodeError 把判据变成「崩了」而不是「红」。钉死成 UTF-8。
try:
    sys.stdout.reconfigure(encoding="utf-8")
except (AttributeError, ValueError):
    pass


def read_lines(path: str) -> list[str]:
    try:
        with open(path, "r", encoding="utf-8", errors="replace") as handle:
            return handle.read().splitlines()
    except OSError as error:
        print(f"【红】读不了 {path}：{error}")
        return []


def parse_colors(field: str) -> dict[int, str]:
    """``1:#2A6BFF,2:#3AAE3A`` → ``{1: '#2A6BFF', 2: '#3AAE3A'}``（色值统一成大写）。"""
    table: dict[int, str] = {}
    for item in field.split(","):
        if not item:
            continue
        polity, _, color = item.partition(":")
        if not polity.isdigit() or not color:
            continue
        table[int(polity)] = color.upper()
    return table


def parse_groups(field: str) -> list[list[int]]:
    """``1,2/3,4`` → ``[[1, 2], [3, 4]]``；空字段给空表（王国图层本来没有分组）。"""
    groups: list[list[int]] = []
    for chunk in field.split("/"):
        member = [int(part) for part in chunk.split(",") if part.isdigit()]
        if member:
            groups.append(member)
    return groups


def parse_layers(lines: list[str]) -> list[dict]:
    layers = []
    for line in lines:
        match = LAYER_RE.search(line)
        if not match:
            continue
        layers.append({
            "mode": match.group(1),
            "groups": parse_groups(match.group(2)),
            "colors": parse_colors(match.group(3)),
            "wars": match.group(4),
            "line": line.strip(),
        })
    return layers


def parse_legend(lines: list[str]) -> tuple[list[tuple[str, str]], list[dict]]:
    """返回（汇总行里的 ``(名字, 色)`` 列表, 逐行 DOM 回读列表），取**最后一批非空**的那次。

    为什么不是「最后一次」：收尾时切回王国图层会再写一次图例，那一批必然是空（联盟档才有图例）。
    直接取最后一次，就会把实测拍到的两行丢掉，整轮变假红（云端第一次真跑就是这样）。
    所以改成「记住最后一个带行的批次」，同时带它自己的汇总行，两者不会错配。
    """
    summary: list[tuple[str, str]] = []
    rows: list[dict] = []
    best_summary: list[tuple[str, str]] = []
    best_rows: list[dict] = []
    for line in lines:
        # 先认逐行读数：汇总行的正则也能匹配这几行（``legend name=...`` 里也有 ``legend=``），
        # 顺序反了就会被当成「新一批汇总开头」把刚读到的行清空。
        match = LEGEND_ROW_RE.search(line)
        if match:
            rows.append({
                "name": match.group(1),
                "id": int(match.group(2)),
                "color": match.group(3).upper(),
                "swatch": match.group(4),
            })
            continue
        match = LEGEND_SUM_RE.search(line)
        if match:
            if rows:
                best_summary, best_rows = summary, rows
            summary = []
            for item in match.group(1).split(","):
                if not item:
                    continue
                name, _, color = item.rpartition(":")
                if name:
                    summary.append((name, color.upper()))
            # 汇总行之后往往是新的一批逐行读数：清空，别把上一档的残影算进来
            rows = []
    if rows:
        best_summary, best_rows = summary, rows
    return best_summary, best_rows


def parse_roster(lines: list[str]) -> dict[int, str]:
    roster: dict[int, str] = {}
    for line in lines:
        match = ROSTER_RE.search(line)
        if match:
            roster[int(match.group(1))] = match.group(2).strip()
    return roster


# ------------------------------------------------------------------ 判据

class Verdict:
    def __init__(self) -> None:
        self.bad = 0

    def check(self, ok: bool, title: str, detail: str = "") -> bool:
        mark = "✓" if ok else "✗"
        text = f"判据 {title}：{mark}"
        if detail:
            text += f" {detail}"
        print(text)
        if not ok:
            self.bad += 1
        return ok

    def note(self, text: str) -> None:
        print(f"  {text}")


def judge(layers: list[dict], summary, rows, roster: dict[int, str]) -> int:
    verdict = Verdict()

    alliance_layers = [layer for layer in layers if layer["mode"] == "alliance"]
    kingdom_layers = [layer for layer in layers if layer["mode"] == "kingdom"]

    # 1) 联盟图层的诊断行 + 分组数
    if not verdict.check(bool(alliance_layers), "1 联盟图层诊断行",
                         "日志里没有 `mode=alliance` 的 `[map-layer]` 行" if not alliance_layers else
                         f"共 {len(alliance_layers)} 条，取最后一条"):
        return 1
    layer = alliance_layers[-1]
    verdict.note(f"诊断行：{layer['line']}")

    groups = layer["groups"]
    if not verdict.check(len(groups) >= MIN_GROUPS, "1b 联盟分组数",
                         f"{len(groups)} 组 " + " / ".join(str(group) for group in groups)):
        return 1

    # 2) 组内同色
    colors = layer["colors"]
    inside_ok = True
    for group in groups:
        seen = {colors.get(polity) for polity in group}
        if len(seen) != 1 or None in seen:
            inside_ok = False
            verdict.note(f"组 {group} 的颜色不唯一：{sorted(str(item) for item in seen)}")
    verdict.check(inside_ok, "2 同联盟同色",
                  "，".join(f"{group}→{colors.get(group[0])}" for group in groups))

    # 3) 异盟异色 —— 本次任务的正面判据
    group_colors = [colors.get(group[0]) for group in groups]
    first, second = group_colors[0], group_colors[1]
    verdict.check(first != second, "3 异盟异色",
                  f"{groups[0]}={first} vs {groups[1]}={second}")
    distinct = len(set(group_colors))
    verdict.note(f"共 {len(groups)} 个联盟、{distinct} 种盟色：{group_colors}")

    # 4) 盟色不借王国色
    kingdom = kingdom_layers[-1]["colors"] if kingdom_layers else {}
    if kingdom_layers:
        verdict.note(f"王国图层（对照）：{kingdom_layers[-1]['line']}")
    borrowed = []
    for group in groups:
        alliance_color = colors.get(group[0])
        for polity in group:
            kingdom_color = kingdom.get(polity)
            if kingdom_color is not None and kingdom_color == alliance_color:
                borrowed.append(f"#{polity} 盟色={alliance_color} 与自己的王国色相同")
    verdict.check(not borrowed, "4 盟色不借王国色",
                  "；".join(borrowed) if borrowed else
                  "，".join(f"{group}→{colors.get(group[0])}" for group in groups))

    # 5) 图例
    verdict.check(len(rows) >= MIN_GROUPS, "5 图例行数", f"{len(rows)} 行")
    if rows:
        names = [row["name"] for row in rows]
        verdict.note("图例：" + "，".join(f"{row['name']}:{row['color']}" for row in rows))
        verdict.check(all(row["swatch"] == "yes" for row in rows), "5b 图例色块齐全",
                      "；".join(f"{row['name']} swatch={row['swatch']}" for row in rows))
        verdict.check(all(row["name"] for row in rows), "5c 图例名字非空", str(names))
        # 图例行的 id 是**联盟号**（{@code MapLayerLegend.Row}），诊断行的 colors 表按**政体号**
        # 索引 —— 两套编号不是一回事，所以这里不按 id 对值，而是比颜色集合：
        # 图例里每行的色必须来自盟色表，且图例的色种数与各联盟的色种数一致。
        alliance_color_set = set(group_colors)
        strayed = [row for row in rows if row["color"] not in alliance_color_set]
        verdict.check(not strayed, "5d 图例颜色来自盟色表",
                      "；".join(f"#{row['id']}（盟号）图例={row['color']}" for row in strayed)
                      or f"{sorted(alliance_color_set)}")
        legend_colors = {row["color"] for row in rows}
        verdict.check(len(rows) == len(groups), "5e 图例行数等于联盟数",
                      f"图例 {len(rows)} 行、联盟 {len(groups)} 个")
        verdict.check(len(legend_colors) == len(rows), "5f 图例逐行颜色不同",
                      f"{sorted(legend_colors)}")
        if summary:
            verdict.note(f"图例汇总行：{summary}")

    # 6) 图例名字 vs 服务端名册
    if not roster:
        verdict.check(False, "6 联盟名册", "服务端名册为空 —— 图例名字没有独立来源可对账")
    elif not rows:
        # 根本没读到图例行时不能空着一个 ✓ 过去：那等于「名字随便写也算过」。
        verdict.check(False, "6 图例名字对上名册", "图例一行都没读到 —— 没有名字可以对账")
    else:
        unknown = [row["name"] for row in rows if row["name"] not in roster.values()]
        verdict.check(not unknown, "6 图例名字对上名册",
                      "；".join(f"名册里没有「{name}」" for name in unknown) or
                      "，".join(f"#{key} {value}" for key, value in sorted(roster.items())))

    print()
    if verdict.bad:
        print(f"【红】{verdict.bad} 条判据不成立")
        return 1
    print("【绿】联盟图层按联盟编号取色：同联盟同色、异盟异色、不借王国色，图例与服务端名册一致")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="Item 248 两个联盟异色判据")
    parser.add_argument("--log", required=True, help="客户端日志（含 [map-layer] 行）")
    parser.add_argument("--roster", required=True, help="服务端联盟名册（含 `联盟 #` 行）")
    parser.add_argument("--json", help="把读到的原始行与结论写成 JSON")
    args = parser.parse_args()

    lines = read_lines(args.log)
    if not lines:
        print(f"【红】日志是空的：{args.log}")
        return 1

    layers = parse_layers(lines)
    summary, rows = parse_legend(lines)
    roster = parse_roster(read_lines(args.roster))

    print(f"== 从 {args.log} 读到 {len(layers)} 条图层诊断行、{len(rows)} 条图例逐行读数")
    print(f"== 从 {args.roster} 读到 {len(roster)} 个联盟")
    print()
    code = judge(layers, summary, rows, roster)

    if args.json:
        payload = {
            "layers": layers,
            "legend_summary": summary,
            "legend_rows": rows,
            "roster": {str(key): value for key, value in roster.items()},
            "verdict": "GREEN" if code == 0 else "RED",
        }
        try:
            with open(args.json, "w", encoding="utf-8") as handle:
                json.dump(payload, handle, ensure_ascii=False, indent=2)
        except OSError as error:
            print(f"【警告】JSON 没写成：{error}")
    return code


if __name__ == "__main__":
    sys.exit(main())
