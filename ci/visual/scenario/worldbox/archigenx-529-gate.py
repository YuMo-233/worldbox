#!/usr/bin/env python3
"""Item 529 判据：两组对比图的代码侧判定（图像本身由监工亲看）。

组 A（同群系不同阶段）：plains tier1 vs plains tier3——tier 数值符合、房屋规模随阶段不同。
组 B（不同群系同阶段）：tier3 plains/birch/jungle——tier 一致、房屋请求数一致、群系模板换皮生效。

输入：readings.json（archigenx-529 场景产出）。
"""
import json
import os
import sys

DEFAULT = os.environ.get("VB_OUT_DIR", "build/cloud-archigenx-529")


def fail(msg):
    print("门禁失败：" + msg)
    raise SystemExit(1)


def ok(msg):
    print("判据通过：" + msg)


def main():
    root = sys.argv[1] if len(sys.argv) > 1 else DEFAULT
    path = os.path.join(root, "readings.json")
    if not os.path.isfile(path):
        fail("缺 readings.json：%s" % path)
    data = json.loads(open(path, encoding="utf-8").read())
    cities = {c["tag"]: c for c in data["cities"]}
    for tag in ("t1-plains", "t3-plains", "t3-birch", "t3-jungle"):
        if tag not in cities:
            fail("缺城市 %s" % tag)

    for tag, c in cities.items():
        tier = c.get("tier")
        if not c.get("growth_done"):
            fail("%s 生长未完成 growth=%s" % (tag, c.get("growth")))
        if tier is None:
            fail("%s 拿不到 tier" % tag)
        if not c.get("houses_placed") or c["houses_placed"] < 1:
            fail("%s 没建成任何房屋 houses_placed=%s" % (tag, c.get("houses_placed")))
        close = (c.get("shots") or {}).get("closeup") or {}
        if (close.get("file") or "").endswith(".png") is False:
            fail("%s 缺近景图 shots=%s" % (tag, c.get("shots")))
        if not (c.get("first_house") or {}):
            fail("%s 拿不到首栋坐标" % tag)

    # 组 A：同群系不同阶段
    a1, a3 = cities["t1-plains"], cities["t3-plains"]
    if a1["tier"] != 1 or a3["tier"] != 3:
        fail("组A tier 不符：t1-plains=%s t3-plains=%s" % (a1["tier"], a3["tier"]))
    if a1["biome"] != a3["biome"]:
        fail("组A 群系不同：%s vs %s" % (a1["biome"], a3["biome"]))
    if not a3["houses_placed"] > a1["houses_placed"]:
        fail("组A 规模未随阶段增长：tier1=%s tier3=%s" % (a1["houses_placed"], a3["houses_placed"]))
    if a1["block_count"] == a3["block_count"]:
        fail("组A 落块数相同（阶段未改规模）：%s" % a1["block_count"])
    if a1["template"] == a3["template"] and a1["template"] not in ("default", "timber", "sand"):
        fail("组A 平原模板异常：%s" % a1["template"])

    # 组 B：不同群系同阶段
    b = [cities["t3-plains"], cities["t3-birch"], cities["t3-jungle"]]
    for c in b:
        if c["tier"] != 3:
            fail("组B %s tier=%s != 3" % (c["tag"], c["tier"]))
    caps = set(c.get("houses_requested") for c in b)
    if len(caps) != 1:
        fail("组B 同阶段房位请求数不一致：%s" % caps)
    templates = {c["template"] for c in b}
    if len(templates) != 3:
        fail("组B 群系模板未区分：%s" % templates)
    for c, expect in zip(b, ("default", "birch", "jungle")):
        if c["template"] != expect and expect in ("birch", "jungle") and c["template"] != expect:
            fail("组B %s 模板=%s != %s" % (c["tag"], c["template"], expect))
    if cities["t3-birch"]["template"] != "birch":
        fail("组B 白桦城未走 birch 模板：%s" % cities["t3-birch"]["template"])
    if cities["t3-jungle"]["template"] != "jungle":
        fail("组B 丛林城未走 jungle 模板：%s" % cities["t3-jungle"]["template"])

    # 木料分类器（辅助确认换皮）：同一场景内跨城比较。硬判据只用红棕木（jungle_wood）
    # 分离度：丛林城 >= 3 倍白桦城（实测两轮 15~23 倍，跨 537 地形改动稳定）。浅木
    # （light_wood）降为辅助打印：分类器对白桦浅色系不敏感，读数在 0.001~0.005 抖动，
    # 537 地形改动后曾把跨城排序翻掉一次（0.0011 < 0.0025 假红），不再作硬门禁。
    # 模板路由本身已由上方 readings 硬门禁（birch/jungle 模板必须匹配），分类器只需
    # 证明「丛林城真渲染出红棕木、白桦城没有偷穿丛林木」即可。
    for kind in ("panorama", "closeup"):
        bw = (cities["t3-birch"]["shots"].get(kind, {}) or {}).get("wood") or {}
        jw = (cities["t3-jungle"]["shots"].get(kind, {}) or {}).get("wood") or {}
        bj = float(bw.get("jungle_wood", 0))
        jj = float(jw.get("jungle_wood", 0))
        if jj < 3.0 * bj:
            fail("丛林城红棕木占比不足白桦城 3 倍（%s）：白桦=%s 丛林=%s" % (kind, bw, jw))
        ok("木料分类器（%s）：红棕木 白桦 %.4f / 丛林 %.4f（%.0f 倍分离）；浅木读数 白桦 %.4f / 丛林 %.4f（辅助）" % (
            kind, bj, jj, (jj / bj if bj > 0 else float("inf")),
            float(bw.get("light_wood", 0)), float(jw.get("light_wood", 0))))

    ok("组A：plains tier1(%d 栋) vs tier3(%d 栋) 阶段差异成立" % (
        a1["houses_placed"], a3["houses_placed"]))
    ok("组B：tier3 三城 %s 房位一致、模板换皮生效" % (sorted(templates),))
    print("529 视觉门禁全过；对比图见 SHOTS/（t1-plains/t3-plains/t3-birch/t3-jungle closeup）")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
