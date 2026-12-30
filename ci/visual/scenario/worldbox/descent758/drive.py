"""单客户端。脚手架负责建局与控制权，真实平台滚轮负责全部高度变化。"""
import argparse
import json
import os
from pathlib import Path
import subprocess
import time
from urllib.request import Request, urlopen

from native import Native
from route import LEGS, MODES, SITES, aligned, pan, require, stable


def api(path, body=None):
    data = None if body is None else json.dumps(body).encode()
    req = Request("http://127.0.0.1:" + str(int(os.environ["VB_PORT"])) + "/api/" + path,
                  data=data, headers={"Content-Type": "application/json"})
    with urlopen(req, timeout=300) as response:
        value = json.load(response)
    require(value.get("ok") is True, "mc-adb 未确认 " + path)
    return value


def control(state):
    require(api("control", {"state": state})["state"] == state
            and api("control")["state"] == state, "控制权未切换")


def server(command):
    api("call", {"name": "mc.runCommand", "args": {"command": command}})


def wait_for(fn, seconds, label):
    limit = time.monotonic() + seconds
    while time.monotonic() < limit:
        result = fn()
        if result:
            return result
        time.sleep(.015)
    raise TimeoutError(label)


class Frames:
    def __init__(self, path, revision):
        self.folder = path
        self.revision = revision
        self.key = "off"
        self.src = None
        self.partial = b""
        self.previous = 0

    def command(self, key):
        self.key = key
        tmp = self.folder / "next"
        tmp.write_text(key, encoding="ascii")
        tmp.replace(self.folder / "request")

    def read(self, until):
        while time.monotonic() < until:
            line = self.src.readline()
            if not line:
                time.sleep(.002)
                continue
            self.partial += line
            if line.endswith(bytes([10])):
                row = json.loads(self.partial)
                self.partial = b""
                require(row["revision"] == self.revision, "探针与检出提交不同")
                require(not self.previous or row["frame"] == self.previous + 1, "丢失交换帧")
                self.previous = row["frame"]
                if row["tag"] == self.key:
                    return row
        raise TimeoutError("未收到目标呈现帧 " + self.key)

    def wait(self, predicate, seconds=30):
        until = time.monotonic() + seconds
        while True:
            row = self.read(until)
            if predicate(row):
                return row

    def mark(self, key):
        self.command(key)
        return self.wait(lambda r: True)


def aim(device):
    control("human")
    try:
        wait_for(lambda: api("state")["screen"]["mouseGrabbed"], 12, "原版未抓取鼠标")
        for _ in range(12):
            if api("state")["player"]["pitch"] >= 89.99:
                return
            device.look_down()
            time.sleep(.22)
        raise RuntimeError("入局前原生鼠标未能固定俯仰")
    finally:
        control("ai")


def new_world(seed, mode, device, trace):
    state = api("state")
    require(state["side"] == "client" and state.get("player") is None and state.get("world") is None,
            "只允许从空标题页创建合成局")
    control("ai")
    name = "descent758-" + mode + "-" + str(time.time_ns())
    resp = api("game/create", {"name": name, "seed": str(seed),
                               "gamemode": "creative", "worldType": "normal"})
    require(resp["inputReady"] and resp["seed"] == seed and resp["world"] == name, "合成局回读不符")
    aim(device)
    server("/execute as @a run worldbox enter")
    wait_for(lambda: (api("state").get("player") or {}).get("dimension") == "worldbox:sandbox",
             90, "未进入沙盘")
    if api("state")["player"]["gamemode"] != "spectator":
        server("/execute as @a run gamemode spectator @s")
    for command in ("gamerule doDaylightCycle false", "gamerule doWeatherCycle false",
                    "time set 6000", "weather clear"):
        server("/execute in worldbox:sandbox run " + command)
    server("/worldbox sim speed 0")
    trace.mark(mode + "-idle")
    row = trace.wait(lambda r: stable(r, "OVERVIEW"), 120)
    require(row["seed"] == seed and set(row["sites"]) == set(SITES), "真实高度图缺目标或种子错误")
    return row["sites"]


def reposition(trace, site):
    row = trace.wait(lambda r: stable(r, "OVERVIEW"))
    if aligned(row, site):
        return
    dx, dy = pan(row, site)
    cmd = f"/worldbox view drag gesture right {dx:.6f} {dy:.6f}"
    require(api("clientcommand", {"command": cmd})["executed"] == "client", "拖动未在客户端执行")
    trace.wait(lambda r: stable(r, "OVERVIEW") and aligned(r, site))


def leg(trace, device, key, steps, arrivals):
    trace.mark(key + ".start")
    row = trace.mark(key + ".run")
    require(row["clean"] and row["range"] == [80, 120, 300], "机位未就绪或阈值改变")
    # 只有上一步在相机中生效才继续。首次越界需等产品自己的输入锁释放。
    for i, delta in enumerate(steps):
        before = row["camera"][1]
        sent = time.perf_counter_ns()
        device.wheel(delta)
        arrivals.append([key, i, delta, sent])
        hit = trace.wait(lambda r: r["input"], 8)
        require(len(hit["input"]) == 1, "额外输入")
        ev = hit["input"][0]
        require(ev["delta"] == delta and "end" in ev, "滚轮未被相机接收")
        phase = row["phase"]
        if ev["to"] - row["sea"] < 80:
            phase = "NEAR"
        elif ev["to"] - row["sea"] > 120:
            phase = "OVERVIEW"

        def observed(r):
            if r["eye"] <= ev["end"] or (before - r["camera"][1]) * delta <= 0:
                return False
            if key.endswith("reverse") and i == 5:
                return True
            return stable(r, phase) and abs(r["camera"][1] - ev["to"]) < .01

        row = hit if observed(hit) else trace.wait(observed, 15)
    # 留出最长帧前后各一帧，结尾整图不计入无截图的时序。
    for _ in range(3):
        trace.wait(lambda r: stable(r, phase))
    trace.mark(key + ".end")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("lang", nargs="?", choices=("zh_cn", "en_us"), default="zh_cn")
    parser.add_argument("--local-time", action="store_true")
    args = parser.parse_args()
    cloud = os.environ.get("GITHUB_ACTIONS") == "true"
    require(not cloud or not args.local_time, "云端必须两轮")
    modes = ("time",) if args.local_time else MODES
    rev = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
    require(not cloud or rev == os.environ["GITHUB_SHA"], "提交不匹配")
    seed = int(os.environ["VB_WORLD_SEED"])
    require(seed != 0, "须指定非零数字种子")
    out = Path(os.environ["VB_OUT_DIR"]) / "descent758"
    out.mkdir(parents=True, exist_ok=False)
    run = Path(os.environ["VB_RUN_DIR"]) / "descent758"
    run.mkdir(exist_ok=False)
    trace = Frames(run, rev)
    manifest = {"seed": seed, "revision": rev, "modes": modes, "arrivals": [], "sites": {},
                "complete": False, "created": [], "scene": "worldbox/descent758",
                "language": args.lang, "shots": "shots"}
    try:
        require(Path(os.environ["VB_SHOT_DIR"]).resolve() == (out.parent / "shots").resolve(),
                "VB_SHOT_DIR 必须是场景输出目录下的 shots")
        if cloud:
            require(os.environ["VB_SCENE"] == manifest["scene"], "场景 id 错误")
        print("758", manifest["scene"], args.lang, "shots/", rev, seed, flush=True)
        trace.command("ready")
        wait_for(lambda: (run / "window").is_file() and (run / "frames.jsonl").is_file(),
                 30, "诊断模组未装载")
        device = Native(int((run / "window").read_text()))
        manifest["backend"] = device.backend
        with (run / "frames.jsonl").open("rb") as trace.src:
            trace.wait(lambda r: True)
            for mode in modes:
                sites = new_world(seed, mode, device, trace)
                manifest["created"].append(mode)
                manifest["sites"][mode] = sites
                last = None
                for name, steps in LEGS:
                    site = name.split(".")[0]
                    key = mode + "." + name
                    print("758", key, sites[site], flush=True)
                    if site != last:
                        reposition(trace, sites[site])
                        last = site
                    control("human")
                    try:
                        leg(trace, device, key, steps, manifest["arrivals"])
                        trace.mark(mode + "-idle")
                    finally:
                        control("ai")
                trace.mark("reset")
                api("game/leave", {})
                wait_for(lambda: api("state").get("player") is None, 45, "合成局未退出")
                trace.mark("ready")
            manifest["complete"] = True
    except Exception as error:
        manifest["failure"] = {"tag": trace.key, "frame": trace.previous, "type": type(error).__name__}
        raise
    finally:
        trace.command("off")
        (out / "run.json").write_text(json.dumps(manifest, indent=2), encoding="utf8")


if __name__ == "__main__":
    main()
