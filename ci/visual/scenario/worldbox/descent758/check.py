"""消费同一探针写出的交换帧。正反例只调用纯判断函数，不提供替代采集入口。"""
import base64
import gzip
import json
import os
from pathlib import Path
import struct
import subprocess
import zlib

from route import LEGS, MODES, SITES, aligned, require, stable


SIDE = 24
MID = SIDE // 2 * SIDE + SIDE // 2
LAYERS = ("pre", "far", "final", "back")
RAW = (*LAYERS, "preZ", "farZ", "finalZ", "image")


def rgba(value, length=SIDE * SIDE * 4):
    data = base64.b64decode(value, validate=True)
    require(len(data) == length, "像素记录截断")
    return data


def png(path, width, height, data):
    def block(kind, payload):
        return (struct.pack(">I", len(payload)) + kind + payload
                + struct.pack(">I", zlib.crc32(kind + payload)))

    stride = width * 4
    image = b"".join(bytes(1) + data[i:i + stride] for i in range(len(data) - stride, -1, -stride))
    header = struct.pack(">2I5B", width, height, 8, 6, 0, 0, 0)
    path.write_bytes(bytes.fromhex("89504e470d0a1a0a") + block(b"IHDR", header)
                     + block(b"IDAT", zlib.compress(image)) + block(b"IEND", b""))


def material(row, kind):
    if not (row["loaded"] and row["compiled"] and "relief" in row):
        return False
    if kind == "water":
        return row["fluid"] and row["block"] == "minecraft:water" and row["top"] == row["sea"] - 1
    if row["fluid"] or not row["solid"] or row["top"] < row["sea"]:
        return False
    if kind == "slope":
        return row["block"] == "minecraft:grass_block" and row["relief"] >= 2
    return kind == "dry" and row["relief"] <= 1


def classify(row, kind):
    colors = [rgba(row[k]) for k in LAYERS]
    depths = [struct.unpack("<576f", rgba(row[k])) for k in RAW[4:7]]
    require(all(0 <= z <= 1 for layer in depths for z in layer), "无效深度")
    require(0 < row["surfaceDepth"] < 1 and len(row["viewProjection"]) == 16, "目标不在视锥内")
    x, y = row["pixel"]
    w, h = row["size"]
    require(12 <= x <= w - 12 and 12 <= y <= h - 12, "目标离屏")
    require(any(max(colors[3][i:i + 3]) > 0 for i in range(0, len(colors[3]), 4)), "交帧局部全黑")
    rgb = [list(buf[4 * MID:4 * MID + 3]) for buf in colors]
    a, b, z = [layer[MID] for layer in depths]
    row["centerRGB"] = rgb
    row["centerZ"] = [a, b, z]
    low, high = sorted(row["zBand"])
    require(0 < low <= row["surfaceDepth"] <= high < 1, "地表深度区间无效")
    row["onSurface"] = low <= z <= high
    # 保留整个局部的前后对照数，中心为固定列的见证点。
    row["changedDepthPixels"] = sum(p != q for p, q in zip(*depths[:2]))
    row["emptyPixels"] = sum(q == 1 and colors[0][i*4:i*4+3] == colors[1][i*4:i*4+3]
                             for i, q in enumerate(depths[1]))
    if a == 1 and (b < 1 or rgb[0] != rgb[1]):
        source = "far"
    elif a < 1 and a == b and rgb[0] == rgb[1]:
        source = "opaque"
    elif a < 1:
        source = "overlap"
    else:
        source = "gap"
    if z < b and rgb[1] != rgb[2]:
        source = "late"
    if row["ready"] and not row["hidden"]:
        if kind == "water" and source == "late":
            return "water"
        if kind != "water" and source == "opaque" and z == b:
            return "ground"
    return source


def diagnose(row, kind):
    s = row["source"]
    if s == "gap":
        return "784 公共边空点候选，核对同列跨 LOD 与折返"
    if s == "overlap" and row["ready"] and kind != "water":
        return "778 实面被重写候选，核对合成前后颜色和深度"
    if stable(row, "NEAR") and row["ready"]:
        if not row["onSurface"]:
            return "778 稳定近景深度不在目标地表，核查同列覆盖"
        if kind == "water" and s != "water":
            return "778 晚画水未接手候选，核对透明层前后深度"
        if kind != "water" and s != "ground":
            return "近景未保留真地表"
    return None


def check_chain(rows, rev, seed, sites, key):
    mode, kind, _ = key.split(".")
    prev = None
    for r in rows:
        require(r["revision"] == rev and r["seed"] == seed and r["sites"] == sites, "版本、种子或选点漂移")
        require(r["range"] == [80, 120, 300] and r["sea"] == 66, "视角阈值或海平面不符")
        require(r["boardSize"] == rows[0]["boardSize"] and r["size"] == rows[0]["size"], "分辨率或棋盘漂移")
        require(r["tag"] in (key + ".start", key + ".run", key + ".end"), "错组")
        require(r["world"] == "worldbox:sandbox" and r["clean"] and r["clear"] and r["day"] == 6000,
                "世界、模式、天气或时间不符")
        require(aligned(r, sites[kind]) and abs(r["camera"][1] - r["setupY"]) < .01, "相机偏离目标")
        if prev:
            require(prev["frame"] + 1 == r["frame"] and prev["swap"] == r["prior"], "丢帧或交换时钟断裂")
        stamps = [r[k] for k in ("prior", "eye", "stage", "composed", "levelEnd", "swapBegin", "swap")]
        require(all(a < b for a, b in zip(stamps, stamps[1:])), "阶段缺失或时序错误")
        require(r["lod"] > 0 and r["hidden"] >= 0, "缺图层观测")
        if mode == "time":
            require(not any(k in r for k in RAW) and "centerRGB" not in r, "计时轮混入截图")
        r["frameNs"] = r["swap"] - r["prior"]
        prev = r


def correlate(rows, steps):
    inputs = [(i, ev) for i, r in enumerate(rows) for ev in r["input"]]
    require(len(inputs) == len(steps), "滚轮数不符")
    moves = []
    for n, ((i, ev), delta) in enumerate(zip(inputs, steps)):
        require(rows[i]["tag"].endswith(".run") and ev["delta"] == delta
                and ev["direction"] == -delta, "滚轮方向或分组错误")
        require(rows[i]["prior"] < ev["received"] <= ev["begin"] < ev["end"] <= rows[i]["swap"],
                "滚轮未在同一交换区间内受理")
        previous = moves[-1]["to"] if moves else rows[0]["playerY"]
        require(abs(ev["from"] - previous) < .01, "滚轮之间相机发生额外高度变化")
        expected = ev["from"] - delta * max(.5, .08 * abs(ev["from"] - rows[i]["sea"]))
        require(abs(ev["to"] - expected) < .01, "实际步幅不符")
        limit = inputs[n + 1][1]["received"] if n + 1 < len(inputs) else rows[-1]["swap"]
        j = next((j for j in range(i, len(rows)) if ev["end"] < rows[j]["eye"] < limit
                  and (rows[j - 1]["camera"][1] - rows[j]["camera"][1]) * delta > 1e-5), None)
        require(j is not None and j > 0 and rows[j]["swap"] < limit, "未观察到对应方向的独立相机呈现")
        moves.append({**ev, "receivedFrame": rows[i]["frame"], "moved": rows[j]["eye"],
                      "presentFrame": rows[j]["frame"], "present": rows[j]["swap"]})
    return moves


def stack_at(r):
    samples = [s for s in r["samples"] if r["prior"] < s["ns"] <= r["swap"] and s["stack"]]
    require(samples, "最长帧无渲染线程栈样本")
    return samples


def summarize(rows, steps, key):
    mode, kind, name = key.split(".")
    is_down = steps[-1] == 1
    reverse = name == "reverse"
    start = "OVERVIEW" if is_down or reverse else "NEAR"
    finish = "NEAR" if is_down else "OVERVIEW"
    require(stable(rows[0], start) and stable(rows[-1], finish), "未到起止段")
    require(rows[0]["tag"] == key + ".start" and rows[-1]["tag"] == key + ".end", "缺端点")
    moves = correlate(rows, steps)
    if reverse:
        a, b = moves[5:7]
        require(80 < a["to"] - rows[0]["sea"] < 120, "未进迟滞带")
        require(0 < b["received"] - a["present"] < 300_000_000, "未在一个渐变周期内反向")
    else:
        require(any(r["transition"] for r in rows), "跳过交接")
        require(any(0 < r["weight"] < 1 and r["projection"] == "BLEND" for r in rows), "无中间投影帧")
    ready = next((r for r in rows if r["ready"]), None)
    require(ready, "真值或区段未就绪")
    near = [r for r in rows if stable(r, "NEAR")]
    far = [r for r in rows if stable(r, "OVERVIEW")]
    require(far and all(r["hidden"] and r["projection"] == "ORTHO" for r in far), "俯瞰未实际隐藏近景")
    if not reverse:
        require(near and all(not r["hidden"] and r["projection"] == "PERSPECTIVE" for r in near),
                "近景投影或显示层不符")
        require((near[-1] if is_down else near[0])["ready"], "目标地表未就绪")
    handoff = None
    if mode == "film":
        require(all(r["source"] == "far" for r in far), "俯瞰未观察到远景像素")
        if not reverse:
            expected = "water" if kind == "water" else "ground"
            require((near[-1] if is_down else near[0])["source"] == expected, "交接未到真实地表")
            wanted = expected if is_down else "far"
            handoff = next(r["frame"] for r in rows if r["source"] == wanted
                           and r["swap"] >= moves[0]["present"])
    return {"moves": moves, "readyFrame": ready["frame"], "readyObserved": ready["stage"],
            "readyPresent": ready["swap"],
            "handoffPresent": next((r["swap"] for r in rows if r["frame"] == handoff), None),
            "alreadyReady": ready is rows[0], "pixelHandoff": handoff,
            "start": rows[0]["frame"], "end": rows[-1]["frame"]}


def save_patch(out, row):
    prefix = str(row["frame"])
    for layer in LAYERS:
        png(out / f"{prefix}-{layer}.png", SIDE, SIDE, rgba(row[layer]))
        if layer != "back":
            (out / f"{prefix}-{layer}.f32").write_bytes(rgba(row[layer + "Z"]))


def evidence(rows, out, key, shots, problems, same_step=None):
    mode, kind, _ = key.split(".")
    for r in rows:
        r["ready"] = material(r, kind)
        if mode == "film":
            r["source"] = classify(r, kind)
            if "image" in r:
                w, h = r["size"]
                frame = rgba(r["image"], w*h*4)
                require(any(frame[0::4]) or any(frame[1::4]) or any(frame[2::4]), "整帧全黑")
                png(shots / (r["tag"] + ".png"), w, h, frame)
        else:
            r["source"] = "near-hidden" if r["hidden"] else "near-allowed"
    first = next(i for i, r in enumerate(rows) if r["input"])
    active = [i for i, r in enumerate(rows) if i >= first and r["tag"] == key + ".run"]
    require(active and active[0] > 0 and active[-1] < len(rows) - 1, "缺活动段或前后帧")
    idx = max(active, key=lambda i: rows[i]["frameNs"])
    peak = rows[idx]
    if mode == "film":
        require("image" in rows[0] and any("image" in r for r in rows if r["tag"].endswith(".end")),
                "缺少首末整帧")
        keep = {idx, first}
        if same_step is not None:
            match = next(i for i, r in enumerate(rows) if r["frame"] == same_step)
            keep.add(match)
        for i, r in enumerate(rows):
            if i and r["source"] != rows[i - 1]["source"]:
                keep.add(i)
            reason = diagnose(r, kind)
            if reason:
                problems.append([key, r["frame"], reason])
                keep.add(i)
        for i in sorted({i + j for i in keep for j in (-1, 0, 1) if 0 <= i + j < len(rows)}):
            save_patch(out, rows[i])
    return {"frame": peak["frame"], "ns": peak["frameNs"], "samples": stack_at(peak),
            "afterInput": sum(len(r["input"]) for r in rows[:idx + 1]),
            "adjacent": [rows[j]["frame"] for j in (idx - 1, idx, idx + 1)]}


def groups(path):
    last, group = None, []
    with path.open("rb") as f:
        for line in f:
            row = json.loads(line)
            if not row["tag"].startswith(("time.", "film.")):
                require(not row["input"], "段外输入")
                continue
            key = row["tag"].rsplit(".", 1)[0]
            if last and key != last:
                yield last, group
                group = []
            group.append(row)
            last = key
    if group:
        yield last, group


def validate_run(info, modes, rev, seed):
    require(info["complete"] and info["revision"] == rev and info["seed"] == seed, "缺少完整合成局")
    require(info["modes"] == info["created"] == list(modes), "计时或采图缺轮次")
    require(info["backend"] in ("XTest", "WM_MOUSEWHEEL"), "缺原生事件来源")
    sites = info["sites"]["time"]
    require(set(sites) == set(SITES) and all(info["sites"][m] == sites for m in modes), "目标遗漏或换点")
    require(len({tuple(p[:2]) for p in sites.values()}) == 3, "复用机位代替新地点")
    expected = [(m + "." + name, i, v) for m in modes for name, steps in LEGS for i, v in enumerate(steps)]
    require([tuple(p[:3]) for p in info["arrivals"]] == expected, "输入清单不符")
    sent = [p[3] for p in info["arrivals"]]
    require(all(a < b for a, b in zip(sent, sent[1:])), "投递时序错误")
    return sites


def main():
    out = Path(os.environ["VB_OUT_DIR"]) / "descent758"
    trace = Path(os.environ["VB_RUN_DIR"]) / "descent758" / "frames.jsonl"
    shots = Path(os.environ["VB_SHOT_DIR"])
    require(shots.resolve() == (out.parent / "shots").resolve(), "截图路径不符")
    shots.mkdir(parents=True, exist_ok=True)
    info = json.loads((out / "run.json").read_text(encoding="utf8"))
    require(info["scene"] == "worldbox/descent758" and info["shots"] == "shots"
            and info["language"] in ("zh_cn", "en_us"), "场景回执不符")
    rev = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
    seed = int(os.environ["VB_WORLD_SEED"])
    cloud = os.environ.get("GITHUB_ACTIONS") == "true"
    modes = MODES if cloud or info["modes"] != ["time"] else ("time",)
    if cloud:
        require(rev == os.environ["GITHUB_SHA"] and info["backend"] == "XTest", "云端来源错误")
    problems, results = [], {}
    try:
        sites = validate_run(info, modes, rev, seed)
    except ValueError as error:
        problems.append(["run", str(error)])
        sites = info["sites"].get("time")
    expected = {m + "." + name: steps for m in modes for name, steps in LEGS}
    with gzip.open(out / "frames.jsonl.gz", "wt", encoding="utf8") as data:
        previous_frame = 0
        for key, rows in groups(trace):
            if key in results or key not in expected:
                problems.append([key, "重复或未知路段"])
            results[key] = {}
            try:
                check_chain(rows, rev, seed, sites, key)
                require(all(r["language"] == info["language"] and r["terrainSeed"] == seed for r in rows),
                        "实际语言或沙盘种子与请求不符")
                require(rows[0]["frame"] > previous_frame, "交换帧号回退")
                previous_frame = rows[-1]["frame"]
                same_step = None
                if key.startswith("film."):
                    timing = results.get("time." + key[5:], {})
                    if "peak" in timing:
                        marks = [i for i, r in enumerate(rows) if r["input"]]
                        ordinal = timing["peak"]["afterInput"]
                        if 0 < ordinal <= len(marks):
                            hit = rows[marks[ordinal - 1]]
                            same_step = hit["frame"]
                            timing["matchingFilmReceiptFrame"] = same_step
                results[key]["peak"] = evidence(rows, out, key, shots, problems, same_step)
                results[key].update(summarize(rows, expected[key], key))
            except (ValueError, KeyError, IndexError, StopIteration, TypeError) as error:
                problems.append([key, type(error).__name__, str(error)])
            finally:
                for row in rows:
                    print(json.dumps({k: v for k, v in row.items() if k not in RAW and k != "samples"}),
                          file=data)
    if list(results) != list(expected):
        problems.append(["run", "丢失、乱序或重复路段"])
    if len(modes) == 2 and not problems:
        for name, _ in LEGS:
            timing, film = results["time." + name], results["film." + name]
            heights = zip(timing["moves"], film["moves"])
            if any(abs(a["to"] - b["to"]) > .01 for a, b in heights):
                problems.append([name, "两轮高度路线不同"])
            timing["matchingFilmMovementFrame"] = film["moves"][timing["peak"]["afterInput"] - 1]["presentFrame"]
    expected_png = {f"film.{name}.{end}.png" for name, _ in LEGS for end in ("start", "end")}
    if "film" in modes and {p.name for p in shots.glob("*.png")} != expected_png:
        problems.append(["run", "shots/ 首末帧清单不符"])
    summary = {"revision": rev, "seed": seed, "legs": results, "errors": problems,
               "language": info["language"], "shots": sorted(p.name for p in shots.glob("*.png")),
               "scope": "paired" if len(modes) == 2 else "local-time-only"}
    (out / "summary.json").write_text(json.dumps(summary, indent=2, ensure_ascii=False), encoding="utf8")
    for error in problems[:12]:
        print("758", *error)
    require(not problems, f"758 证据不完整或发现异常，共 {len(problems)} 项")
    print("758", summary["scope"], len(results), "段证据完整", rev)


if __name__ == "__main__":
    main()
