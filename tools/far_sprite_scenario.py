#!/usr/bin/env python3
"""运行合成精灵场景，核对连续帧 G58 和同机位证据。"""
import argparse
import csv
import hashlib
import io
import json
import math
from pathlib import Path
import re
import shutil
import time
from urllib.error import URLError
from urllib.request import Request, urlopen


PHASES = ("cold", "setup", "hold", "switch", "rebuild")
LIMIT_NS = 3_000_000
HOLD_NS = 3_000_000_000
SEED = 20261206
VIEW = {"wide": (210.0, "overview", "on"), "near": (118.0, "near", "off")}
METRICS = (
    "g58_ns", "pass_ns", "frame_tail_ns", "poll_ns", "atlas_lookup_ns", "city_views_ns",
    "tree_bake_ns", "house_bake_ns", "city_dot_bake_ns", "upload_ns", "buffer_submit_ns",
    "emit_ns", "iris_buffer_ns", "texture_ns", "texture_miss_ns", "anchor_ns", "anchors", "texture_misses",
)
REBUILDS = ("tree_rebuilds", "house_rebuilds", "city_dot_rebuilds")
COLUMNS = {"frame", "elapsed_ns", "phase", "path", "passes", "ready", "trees", "houses", "tree_dots",
           "city_dots", "details", "anchor_clock", "view_progress", *METRICS, *REBUILDS}


def summarize(source, commit, kind, detail="frames"):
    meta = list(csv.reader([source.readline(), source.readline()]))
    if meta != [["commit", commit], ["dropped", "0"]]:
        raise ValueError("采样提交不符，或缓冲区有丢帧")
    reader = csv.DictReader(source)
    if reader.fieldnames is None or set(reader.fieldnames) != COLUMNS or len(reader.fieldnames) != len(COLUMNS):
        raise ValueError("采样列不完整或重复")
    groups = {phase: [] for phase in PHASES}
    previous = None
    for raw in reader:
        if set(raw) != COLUMNS or any(value is None for value in raw.values()):
            raise ValueError("采样行不完整")
        row = {key: int(value) for key, value in raw.items()}
        if any(value < 0 for value in row.values()) or row["phase"] >= len(PHASES):
            raise ValueError("采样值非法")
        if (row["details"], row["anchor_clock"]) != (int(detail != "frames"), int(detail == "anchors")):
            raise ValueError("分段计时模式与请求不符")
        if row["passes"] not in (0, 1) or row["ready"] not in (0, 1) or row["ready"] > row["passes"]:
            raise ValueError("同一渲染帧有多次精灵调用或帧状态非法")
        if row["path"] != ({"classic": 1, "iris": 2}[kind] if row["passes"] else 0):
            raise ValueError("实测绘制路径与请求不符")
        if row["pass_ns"] < row["g58_ns"] or row["upload_ns"] < row["buffer_submit_ns"]:
            raise ValueError("分段计时超出外层计时")
        if row["texture_miss_ns"] > row["texture_ns"] or row["iris_buffer_ns"] > row["emit_ns"]:
            raise ValueError("贴图或切批计时超出外层计时")
        if row["passes"] != int(row["g58_ns"] > 0) or row["view_progress"] > 1000:
            raise ValueError("调用帧缺计时，或投影进度非法")
        if previous is not None and (row["frame"] != previous["frame"] + 1
                                     or row["elapsed_ns"] <= previous["elapsed_ns"]
                                     or row["phase"] < previous["phase"]):
            raise ValueError("帧号、时钟或阶段存在断层")
        previous = row
        groups[PHASES[row["phase"]]].append(row)

    if any(not rows for rows in groups.values()):
        raise ValueError("缺冷启动、布置、静止、热切换或重建阶段")
    first_house = next((row for phase in ("cold", "setup") for row in groups[phase]
                       if row["ready"] and row["houses"]), None)
    if first_house is None:
        raise ValueError("冷启动没有采到房屋首帧")
    hold = groups["hold"]
    if hold[-1]["elapsed_ns"] - hold[0]["elapsed_ns"] < HOLD_NS:
        raise ValueError("静止采样不足三秒")
    if any(not row["ready"] or not row["houses"] or not row["trees"] for row in hold):
        raise ValueError("静止期间精灵缺帧，或缺树与房屋负载")
    if any(row[key] for row in hold for key in REBUILDS):
        raise ValueError("静止三秒期间发生重建")
    switching = [row["view_progress"] for row in groups["switch"] if row["ready"]]
    if 0 not in switching or 1000 not in switching[switching.index(0) + 1:]:
        raise ValueError("热切换缺近景或返回俯瞰的绘制帧")
    rebuilt = next((row for row in groups["rebuild"] if row["ready"] and row["trees"] and row["houses"]
                    and row["tree_rebuilds"] and row["house_rebuilds"]), None)
    if rebuilt is None:
        raise ValueError("未采到树和房屋一起重建的有载帧")

    all_passes = [row for rows in groups.values() for row in rows if row["passes"]]
    slowest = max(all_passes, key=lambda row: row["g58_ns"])
    first_texture_miss = next((row for row in all_passes if row["texture_misses"]), None)
    phase_stats = {}
    for phase, rows in groups.items():
        phase_stats[phase] = {
            "frames": len(rows), "ready": sum(row["ready"] for row in rows),
            "skipped": sum(not row["passes"] for row in rows),
            "max_trees": max(row["trees"] for row in rows),
            "max_houses": max(row["houses"] for row in rows),
            "max": {key: max(row[key] for row in rows) for key in METRICS},
            "total": {key: sum(row[key] for row in rows) for key in (*REBUILDS, "texture_misses")},
        }
    return {"commit": commit, "path": kind, "detail": detail, "first_house": first_house,
            "first_house_matches_789_counts": first_house["trees"] == 0 and first_house["houses"] == 11,
            "first_texture_miss": first_texture_miss, "rebuilt": rebuilt, "slowest": slowest,
            "phases": phase_stats, "limit_ns": LIMIT_NS, "g58_pass": slowest["g58_ns"] <= LIMIT_NS}


class Client:
    def __init__(self, port):
        self.base = f"http://127.0.0.1:{port}"

    def ask(self, path, body=None, raw=False):
        data = None if body is None else json.dumps(body).encode()
        request = Request(self.base + path, data=data, headers={"Content-Type": "application/json"})
        with urlopen(request, timeout=5 if path == "/api/health" else 300) as reply:
            return reply.read() if raw else json.load(reply)

    def ready(self):
        try:
            return self.ask("/api/health").get("client") is True
        except (URLError, ValueError):
            return False

    def require(self, path, body, action):
        if self.ask(path, body).get("ok") is not True:
            raise ValueError(f"场景动作失败：{action}")

    def create(self, seed):
        self.require("/api/game/create", {"name": "far-sprite-profile", "seed": str(seed),
                     "gamemode": "creative", "worldType": "normal"}, "创建合成世界")

    def server(self, command):
        self.require("/api/call", {"name": "mc.runCommand", "args": {"command": command}}, command)

    def local(self, command):
        self.require("/api/clientcommand", {"command": command}, command)

    def shot(self):
        return self.ask("/api/screen/shot", raw=True)


def wait_for(read, seconds):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        result = read()
        if result:
            return result
        time.sleep(0.2)
    raise ValueError("等待客户端或合成读数超时")


def look(api, name):
    height, phase, ortho = VIEW[name]
    api.local(f"/worldbox view ortho {ortho}")
    api.local(f"/worldbox view force {phase}")
    api.server(f"/execute as @a at @s run tp @s 512.5 {height} 512.5 180 89")


def collect(api, seed, settle_seconds, pause=time.sleep):
    api.create(seed)
    pause(3.0)
    api.server("/execute in worldbox:sandbox run gamerule doDaylightCycle false")
    api.server("/execute in worldbox:sandbox run gamerule doWeatherCycle false")
    api.server("/execute in worldbox:sandbox run gamerule sendCommandFeedback false")
    api.server("/execute in worldbox:sandbox run time set 6000")
    api.server("/execute in worldbox:sandbox run weather clear")
    api.server("/execute as @a run worldbox enter")
    pause(5.0)
    api.server("/execute as @a run gamemode spectator @s")
    look(api, "wide")
    for item in ("hud", "panel", "labels"):
        api.server(f"/worldbox ui {item} off")
    api.server(f"/worldbox setup three {seed}")
    api.server("/worldbox sim speed 0")
    api.server("/execute in worldbox:sandbox run time set 6000")
    look(api, "wide")
    pause(8.0)
    api.local("/worldbox_sprite_profile setup")
    api.server("/worldbox build flush 64")
    pause(settle_seconds)
    api.local("/worldbox_sprite_profile hold")
    pause(3.6)
    api.local("/worldbox_sprite_profile switch")
    look(api, "near")
    pause(2.0)
    look(api, "near")
    pause(1.0)
    look(api, "wide")
    pause(4.0)
    api.local("/worldbox_sprite_profile rebuild")
    pause(2.0)
    api.local("/worldbox_sprite_profile stop")


def load_when_ready(path):
    def read():
        try:
            return json.loads(path.read_text(encoding="utf-8"))
        except (FileNotFoundError, json.JSONDecodeError):
            return None
    return wait_for(read, 20.0)


def check_pose(data, commit, kind, view):
    if data["commit"] != commit or data["path"] != kind or data["time"] != 6000:
        raise ValueError("截图版本、路径或冻结时间不符")
    if (data["ortho_density"] > 0) != (view == "wide"):
        raise ValueError("截图的投影档位不符")
    camera = [float(part) for part in data["camera"].split(",")]
    if (len(camera) != 3 or not math.isclose(camera[0], 512.5, abs_tol=0.01)
            or not math.isclose(camera[2], 512.5, abs_tol=0.01) or not VIEW[view][0] <= camera[1] <= VIEW[view][0] + 2.0):
        raise ValueError("截图的相机未到固定位置")
    if abs(math.remainder(data["yaw"] - 180, 360)) > 0.1 or not 88.9 <= data["pitch"] <= 90.0:
        raise ValueError("截图的朝向与俯角有误")
    for key in ("projection", "view"):
        matrix = json.loads(data[key])
        if len(matrix) != 16 or not all(math.isfinite(value) for value in matrix):
            raise ValueError("截图矩阵不完整")
    for candidate in ("tree", "house", "city", "city_dot"):
        if data[candidate] == "null":
            continue
        values = json.loads(data[candidate])
        if len(values) != 5 or not all(math.isfinite(value) for value in values):
            raise ValueError(f"{candidate} 锚点数据不完整")
        _, y, _, _, ground = values
        if ground < 0 or not math.isclose(y - ground, 0.03, abs_tol=0.0001):
            raise ValueError(f"{candidate} 锚点与采样顶面相差 {y - ground:.5f} 格")
    if data["tree"] == "null" or data["city"] == "null":
        raise ValueError("截图缺树或城锚点")


def capture(api, work, out, commit, kind, pause=time.sleep):
    from PIL import Image

    manifest = {}
    api.server("/tick freeze")
    for name in ("wide", "near", "return"):
        view = "wide" if name == "return" else name
        look(api, view)
        pause(1.0)
        look(api, view)
        pause(4.0)
        api.local(f"/worldbox_sprite_profile pose {name}-before")
        before = load_when_ready(work / f"{name}-before.json")
        check_pose(before, commit, kind, view)
        png = api.shot()
        api.local(f"/worldbox_sprite_profile pose {name}-after")
        after = load_when_ready(work / f"{name}-after.json")
        if before != after:
            raise ValueError(f"{name} 拍图前后相机、锚点或世界时刻变化")
        zoom_path = out / f"{name}-4x.png"
        with Image.open(io.BytesIO(png)) as image:
            image.load()
            width, height = image.size
            if image.format != "PNG" or before["framebuffer"] != f"{width}x{height}":
                raise ValueError("截图大小与帧缓冲不符")
            if image.convert("RGB").getbbox() is None:
                raise ValueError("截图全黑")
            side = min(128, width, height)
            left, top = (width - side) // 2, (height - side) // 2
            rect = (left, top, left + side, top + side)
            image.crop(rect).resize((side * 4, side * 4), Image.Resampling.NEAREST).save(zoom_path)
        (out / f"{name}.png").write_bytes(png)
        manifest[name] = {"pose": before, "crop": rect, "sha256": hashlib.sha256(png).hexdigest(),
                          "zoom_sha256": hashlib.sha256(zoom_path.read_bytes()).hexdigest()}
    if all(item["pose"]["house"] == "null" for item in manifest.values()):
        raise ValueError("这组图缺房屋锚点")
    return manifest


def write_json(path, data):
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def check(args):
    with args.samples.open(encoding="utf-8", newline="") as source:
        result = summarize(source, args.commit, args.kind, args.detail)
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0 if result["g58_pass"] else 1


def run(args):
    work = args.run_dir / "worldbox-sprite-profile"
    saves = args.run_dir / "saves"
    if not args.run_dir.is_dir() or work.exists() or (saves.exists() and any(saves.iterdir())):
        raise ValueError("采样目录必须来自本次新启动的合成客户端")
    args.out.mkdir(parents=True, exist_ok=False)
    api = Client(args.port)
    wait_for(api.ready, 300.0)
    collect(api, args.seed, args.settle_seconds)
    samples = args.out / "frames.csv"
    wait_for((work / "frames.csv").is_file, 30.0)
    shutil.copyfile(work / "frames.csv", samples)
    with samples.open(encoding="utf-8", newline="") as source:
        result = summarize(source, args.commit, args.kind, args.detail)
    result["seed"] = args.seed
    result["settle_seconds"] = args.settle_seconds
    write_json(args.out / "summary.json", result)
    if not args.timings_only:
        samples = capture(api, work, args.out, args.commit, args.kind)
        write_json(args.out / "images.json", {"seed": args.seed, "views": samples})
    worst = result["slowest"]
    print(f"最大 G58 {worst['g58_ns'] / 1e6:.3f} ms，帧 {worst['frame']}")
    return 0 if result["g58_pass"] else 1


def compare(args):
    reports = [json.loads((root / "summary.json").read_text(encoding="utf-8")) for root in args.dirs]
    for root, report in zip(args.dirs, reports):
        with (root / "frames.csv").open(encoding="utf-8", newline="") as source:
            actual = summarize(source, report["commit"], report["path"], report["detail"])
        if any(report.get(key) != value for key, value in actual.items()):
            raise ValueError("原始计时与对照清单不符")
    baseline, candidate = reports
    for key in ("seed", "path", "detail", "settle_seconds", "limit_ns"):
        if baseline[key] != candidate[key]:
            raise ValueError(f"前后运行条件不同：{key}")
    if baseline["commit"] == candidate["commit"]:
        raise ValueError("前后用了同一个提交")
    for phase in PHASES:
        before, after = [item["phases"][phase]["max"]["g58_ns"] / 1e6 for item in reports]
        print(f"{phase} 的最大 G58：{before:.3f} → {after:.3f} ms")
    for key in ("first_house", "rebuilt"):
        fields = ("trees", "houses", "tree_dots", "city_dots")
        prior, new = [tuple(item[key][field] for field in fields) for item in reports]
        if prior != new:
            raise ValueError(f"{key} 的树、房屋或点负载不同：{prior} 与 {new}")
    if args.timings_only:
        return 0 if candidate["g58_pass"] else 1

    before, after = [json.loads((root / "images.json").read_text(encoding="utf-8")) for root in args.dirs]
    if before["seed"] != baseline["seed"] or after["seed"] != candidate["seed"]:
        raise ValueError("图像与采样种子不同")
    identical = True
    for name in ("wide", "near", "return"):
        records = [item["views"][name] for item in (before, after)]
        for root, item, report in zip(args.dirs, records, reports):
            check_pose(item["pose"], report["commit"], report["path"], "wide" if name == "return" else name)
            for suffix, key in ((".png", "sha256"), ("-4x.png", "zoom_sha256")):
                if hashlib.sha256((root / (name + suffix)).read_bytes()).hexdigest() != item[key]:
                    raise ValueError(f"{name}{suffix} 内容和清单不符")
        poses = [{key: value for key, value in item["pose"].items() if key != "commit"} for item in records]
        if poses[0] != poses[1] or records[0]["crop"] != records[1]["crop"]:
            raise ValueError(f"{name} 的矩阵、锚点或取样条件前后不同")
        same = records[0]["sha256"] == records[1]["sha256"]
        identical &= same
        status = "相同" if same else "不同，待检查原图和局部"
        print(f"{name} 同机位、同时间、同锚点，整图 SHA-256 {status}")
    return 0 if identical and candidate["g58_pass"] else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="action", required=True)
    launch = commands.add_parser("run")
    verify = commands.add_parser("check")
    pair = commands.add_parser("compare")
    pair.add_argument("dirs", type=Path, nargs=2)
    pair.add_argument("--timings-only", action="store_true")
    pair.set_defaults(handle=compare)
    for command in (launch, verify):
        command.add_argument("--commit", required=True)
        command.add_argument("--kind", choices=("classic", "iris"), required=True)
        command.add_argument("--detail", choices=("frames", "stages", "anchors"), default="frames")
    launch.add_argument("--seed", type=int, default=SEED)
    launch.add_argument("--settle-seconds", type=int, default=24)
    launch.add_argument("--port", type=int, default=25599)
    launch.add_argument("--run-dir", type=Path, required=True)
    launch.add_argument("--out", type=Path, required=True)
    launch.add_argument("--timings-only", action="store_true")
    launch.set_defaults(handle=run)
    verify.add_argument("samples", type=Path)
    verify.set_defaults(handle=check)
    args = parser.parse_args()
    if args.action == "run" and args.settle_seconds < 1:
        parser.error("--settle-seconds 要求正整数")
    if hasattr(args, "commit") and not re.fullmatch(r"[0-9a-f]{40}", args.commit):
        parser.error("--commit 要求完整小写提交号")
    try:
        return args.handle(args)
    except (OSError, ValueError, KeyError) as error:
        parser.exit(2, f"精灵场景证据不足：{error}\n")


if __name__ == "__main__":
    raise SystemExit(main())
