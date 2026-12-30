#!/usr/bin/env python3
"""Read the runner's v16 simulation mirror and check the relief artifacts."""

import hashlib
import json
import re
import struct
import sys
import zlib
from pathlib import Path


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha256(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def read_mirror(path):
    raw = path.read_bytes()
    magic, size, crc = struct.unpack_from(">IIQ", raw)
    data = raw[16:]
    require(magic == 0x57425831 and size == len(data) and crc == zlib.crc32(data),
            "模拟镜像头、长度或 CRC 不符")
    cursor = 0

    def unpack(fmt):
        nonlocal cursor
        values = struct.unpack_from(">" + fmt, data, cursor)
        cursor += struct.calcsize(">" + fmt)
        return values

    def text():
        nonlocal cursor
        size, = unpack("H")
        value = data[cursor:cursor + size].decode("utf-8")
        cursor += size
        return value

    def records(kind):
        count, = unpack("i")
        require(0 <= count <= 4096, f"{kind} 数量超出本场景读取范围：{count}")
        return range(count)

    magic, version, seed, day, speed, spacing, march, _, player, *_ = unpack("iiqq8i")
    require(magic == 0x57425A31 and version == 16, f"模拟记录格式变化：{magic!r} v{version}")
    polities = {}
    for _ in records("国"):
        ident, = unpack("i")
        name = text()
        _, capital, _, vassal = unpack("4i")
        polities[str(ident)] = dict(name=name, capital=capital, vassal=vassal)
    cities = {}
    for _ in records("城"):
        ident, owner, x, z = unpack("4i")
        name = text()
        pop, food, troops, _, _, _, walls, _ = unpack("7iq")
        policy = text()
        unpack("id")
        cities[str(ident)] = dict(owner=owner, x=x, z=z, name=name, pop=pop, food=food,
                                  troops=troops, walls=walls, policy=policy)
    armies = {}
    for _ in records("军"):
        ident, owner, home, x, z, troops, target, marching, reinforcing = unpack("7i??")
        armies[str(ident)] = dict(owner=owner, home=home, x=x, z=z, troops=troops, target=target,
                                   marching=marching, reinforcing=reinforcing)
    return dict(seed=seed, day=day, speed=speed, spacing=spacing, march=march, player=player,
                polities=polities, cities=cities, armies=armies)


FRAMES = ("baseline-defense", "baseline-reopened", "watch-defense", "watch-detail", "watch-kept",
          "watch-day01", "watch-battle", "watch-end", "recall-defense", "recall-detail",
          "recall-confirmed", "recall-day01", "recall-arrival", "recall-battle", "recall-end",
          "expired-detail", "expired-refusal")


def check_gate(root, shots):
    def state(branch, mark):
        return json.loads((root / branch / f"{mark}.json").read_text(encoding="utf-8"))

    def proof(name, pattern, count=None):
        source = (root / name).read_text(encoding="utf-8")
        hits = re.findall(pattern, source, re.MULTILINE)
        require(bool(hits) if count is None else len(hits) == count, f"{name} 的日志不满足 {pattern}")

    def ui(label, name, pattern):
        proof(f"frames/{label}/{name}.txt", pattern)

    def city(state, ident):
        return state["cities"][str(ident)]

    def army(state, ident):
        return state["armies"].get(str(ident))

    start = state("baseline", "initial")
    own, foe = army(start, 1), army(start, 2)
    require((start["seed"], start["day"], start["speed"], start["march"], start["player"]) ==
            (20261206, 0, 0, 4, 1), "起点种子、日次、速度或玩家王国不符")
    require(tuple(map(len, (start["cities"], start["armies"], start["polities"]))) == (6, 2, 4),
            "起点不是六城两军四国")
    require(own == dict(owner=1, home=5, x=405, z=512, troops=60, target=2, marching=True, reinforcing=False)
            and foe == dict(owner=2, home=6, x=512, z=315, troops=35, target=1, marching=True, reinforcing=False),
            "战前两军读数不符")
    require([(c["owner"], c["x"], c["z"]) for c in (city(start, 1), city(start, 2))] ==
            [(1, 512, 512), (2, 612, 512)], "需守城与原进攻城不符")
    proof("baseline/battlefield.log", r"game status.*RUNNING.*第 1 局.*第 0 天")
    proof("baseline/battlefield.log", r"sim info: 模拟 第0天 · 速度0 · 城6座 · 军2支 · 国4个")
    proof("baseline/battlefield.log", r"sim attack:.*军#1 国1 家#5 @405,512 兵力60 目标#2", 1)
    proof("baseline/battlefield.log", r"sim attack:.*军#2 国2 家#6 @512,315 兵力35 目标#1", 1)
    proof("baseline/battlefield.log", r"\[CHAT\].*【急报】.*#1.*35 兵.*197 格.*约 50 天抵达", 1)
    require(state("baseline", "reopened") == start, "重复看防务改变了初态")
    for branch in ("watch", "recall", "expired"):
        require(state(branch, "initial") == start, f"{branch} 的恢复初态与原点不同")
        proof(f"{branch}/battlefield.log", r"game status.*RUNNING.*第 1 局.*第 0 天")
    proof("saves.tsv", r"^watch\t[0-9a-f]{64}$", 1)
    digests = dict(line.split("\t") for line in (root / "saves.tsv").read_text().splitlines())
    require(set(digests) == {"source", "watch", "recall", "expired"} and len(set(digests.values())) == 1,
            "同一停机存档的各副本指纹不一致")

    for branch in ("watch", "recall"):
        require(state(branch, "unconfirmed") == state(branch, "closed") == start,
                f"{branch} 未确认或关卡已经改令")
        ui(f"{branch}-detail", "summary", r"第1军回援.*#1")
        ui(f"{branch}-detail", "risk", r"将中断对.*#2.*进攻.*三天后须重新核对")
    require(state("watch", "kept") == start, "继续进攻改变了当天状态")
    ui("watch-kept", "evidence", r"保留原进攻令，未发新令")
    confirmed = state("recall", "confirmed")
    expected = json.loads(json.dumps(start))
    expected["armies"]["1"].update(target=1, reinforcing=True)
    require(confirmed == expected and state("recall", "repeated") == confirmed,
            "回援确认须原地只改军令，重复执行须保持状态")
    ui("recall-confirmed", "detail-status", r"回执 #[0-9]+.*增援城")
    proof("recall/battlefield.log", r"\[CHAT\].*回执 #[0-9]+.*第?军队 #1.*已奉命增援城.*#?1", 1)
    for branch in ("watch", "expired"):
        proof(f"{branch}/battlefield.log", r"\[CHAT\].*回执 #[0-9]+.*已奉命增援城", 0)
    stale = state("expired", "before")
    require(stale["day"] == 4 and army(stale, 1)["target"] == 2 and army(stale, 1)["marching"]
            and army(stale, 2)["target"] == 1 and army(stale, 2)["marching"]
            and stale == state("expired", "after"), "过期确认时必须仍有原军情且不能改令")
    ui("expired-refusal", "detail-status", r"过期|原防务情报已失效")
    proof("expired/battlefield.log", r"\[CHAT\].*(过期|原防务情报已失效)")

    days = {}
    for branch in ("watch", "recall"):
        days[branch] = [state(branch, f"day{day:02d}") for day in range(1, 53)]
        require(all(a["day"] == n and a["speed"] == 0 for n, a in enumerate(days[branch], 1)),
                f"{branch} 不是冻结后逐日推进")
    watch_day1, recall_day1 = (days[name][0] for name in ("watch", "recall"))
    require(army(watch_day1, 1)["target"] == 2 and army(recall_day1, 1)["target"] == 1
            and all(army(a, 1)["x"] > own["x"] for a in (watch_day1, recall_day1)),
            "首日两支应沿相同出发方向按各自军令真实行军")
    recall = days["recall"]
    arrival = next((s for s in recall if (a := army(s, 1)) and (a["x"], a["z"]) == (512, 512)
                    and not a["marching"] and a["target"] == 0), None)
    require(arrival is not None, "回援军没有实际抵达并驻防")
    ui("recall-day01", "evidence", r"回援途中")
    ui("recall-arrival", "evidence", r"已到城驻防")
    ui("watch-battle", "evidence", r"已接战攻城")
    ui("recall-battle", "evidence", r"野战|守住本次攻城")
    proof("recall/battlefield.log", r"野外交锋.*折损|一场战斗：.*损失")
    proof("watch/battlefield.log", r"一场战斗：.*损失|被.*攻下")
    watch_end, recall_end = (days[name][-1] for name in ("watch", "recall"))
    require(city(watch_end, 1)["owner"] == 2 and city(recall_end, 1)["owner"] == 1,
            "同日终点没有证明旁观失守与回援守城的差异")
    require(city(recall_end, 2)["owner"] == 2 and
            any(city(s, 2)["owner"] == 1 for s in days["watch"]),
            "没有证明回援放弃了原攻城的战果")
    require(army(recall_end, 1) is None or army(recall_end, 1)["troops"] < own["troops"],
            "回援没有独立观测到战损")
    ui("watch-end", "verdict", r"现由.*控制")
    ui("recall-end", "verdict", r"仍属我方")
    for branch in ("watch", "recall"):
        ui(f"{branch}-end", "locate-city", r"看城")

    for name in FRAMES:
        meta = root / "frames" / name
        png = shots / f"{name}.png"
        raw = png.read_bytes()
        require(raw[:8] == b"\x89PNG\r\n\x1a\n"
                and struct.unpack_from(">2I", raw, 16) == (854, 480), f"{name} 原图不是 854×480 PNG")
        require(sha256(png) == (meta / "sha256.txt").read_text().strip(), f"{name} 原图指纹不符")
        state_meta = json.loads((meta / "state.json").read_text(encoding="utf-8"))
        require(state_meta["screen"]["scale"] == 3 and state_meta["player"]["dimension"] == "worldbox:sandbox",
                f"{name} 的 GUI 缩放或维度不符")
        require(json.loads((meta / "screen-tree.json").read_text(encoding="utf-8")), f"{name} 缺屏幕树")
        require(bool((meta / "dom-targets.txt").read_text().strip()), f"{name} 缺 AUI 文档")
        require(bool((meta / "view.log").read_text(encoding="utf-8").strip()), f"{name} 缺相机日志")
    for name in ("baseline-defense", "baseline-reopened", "watch-defense", "recall-defense"):
        ui(name, "tab", r"^急报 1$")
        ui(name, "scope", r"防务 · 第 0 天")
        ui(name, "verdict", r"第2军攻向.*#1")
        ui(name, "evidence", r"第1军.*60兵.*正往.*#2")
        ui(name, "relief", r"^拟回援$")
        ui(name, "continue", r"^继续进攻$")

    def pose(name):
        frame = root / "frames" / name
        player = json.loads((frame / "state.json").read_text(encoding="utf-8"))["player"]
        lines = (frame / "view.log").read_text(encoding="utf-8")
        projection = [line.partition("投影 ")[2] for line in lines.splitlines() if "投影 " in line]
        require(bool(projection), f"{name} 缺投影读数")
        return tuple(player[k] for k in ("x", "y", "z", "yaw", "pitch")), projection[-1]

    require(pose("watch-end") == pose("recall-end"), "两路终图不在同一机位／投影")
    print(f"【PASS】正式第 1 局同源两路，第 {arrival['day']} 天实际到城驻防，第 52 天城权分化。")


def main(argv):
    try:
        if argv[1] == "mirror":
            data = read_mirror(Path(argv[2]))
            print(json.dumps(data, ensure_ascii=False, sort_keys=True, indent=2))
        elif argv[1] == "gate":
            check_gate(Path(argv[2]), Path(argv[3]))
        else:
            raise ValueError(f"未知模式：{argv[1]}")
    except (OSError, ValueError, KeyError, TypeError, struct.error) as error:
        print(f"【FAIL】{error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
