#!/usr/bin/env python3
"""765 独立复验。默认离线。live 仅供已就绪的合成世界，绝不启动、上传或更改客户端配置。
三档分别在中英文运行。俯瞰、未选城、无瞄准、已开工具权限、世界至少一城、九槽含下令。
可在开局页单独运行 setup，检查两次真实命中并留图，箭头方向及文字需人工核对。
"""

import argparse
import hashlib
import io
import json
from pathlib import Path
import re
import subprocess
import time
import urllib.request

from PIL import Image


TIERS = {"A": (854, 480, 1), "B": (854, 480, 2), "C": (1536, 864, 3)}
ORDERS = ("order.expand", "order.attack")
SPEEDS = ["ctl-speed-" + x for x in "01248"]
PROMPT = {"zh_cn": "请先选中一座城", "en_us": "Select a city first"}
BOX = r" x=([-.0-9]+) y=([-.0-9]+) w=([-.0-9]+) h=([-.0-9]+)"


def require(ok, label):
    if not ok:
        raise ValueError(label)


def capture(pattern, text):
    matches = re.findall(pattern, text)
    require(matches, "缺少本次读数 " + pattern)
    return matches[-1]


def viewport(tier):
    w, h, scale = TIERS[tier]
    return (w + scale - 1) // scale, (h + scale - 1) // scale


def rects(text, tier, lang):
    w, h, scale = TIERS[tier]
    x, y = viewport(tier)
    header = f"RECT-BEGIN guiScale={scale} window={w}x{h} gui={x}x{y} lang={lang}"
    require(text.count("RECT-BEGIN") == text.count("RECT-END") == 1 and header in text
            and text.index(header) < text.index("RECT-END"), "档位、语言或采集次数不符")
    block = text.split(header)[1].split("RECT-END")[0]
    return {name: tuple(map(float, dims)) for name, *dims in
            re.findall(r"RECT doc=\S+ el=(?:#|[\w-]+:)([\w-]+)" + BOX, block)}


def centers(boxes, ids, tier):
    width, height = viewport(tier)
    used, result = [], {}
    for name in ids:
        require(name in boxes, "缺框 " + name)
        x, y, w, h = boxes[name]
        minimum = 28 if name.startswith(("god-cell-", "god-slot-")) else 24
        require(min(w, h) >= minimum, "热区过小 " + name)
        require(0 <= x < x+w <= width and 0 <= y < y+h <= height, "越界 " + name)
        for a, b, c, d in used:
            require(x+w <= a or a+c <= x or y+h <= b or b+d <= y, "热区重叠 " + name)
        used.append((x, y, w, h))
        result[name] = (int(x+w/2), int(y+h/2))
    return result


def panel(text):
    row = capture(r"上帝面板 来源=AUI [^\r\n]+", text)
    slots = capture(r"快捷栏格=n=9 slots=9 ids=(\S+)", row).split(",")
    require(len(set(slots)) == len(slots) == 9 and "视角段=OVERVIEW" in row, "俯瞰或九格未就绪")
    return slots, capture(r"选中能力=(\S+)", row), capture(r"分类=(\S+)", row)


def check_action(text, action, source, blocked, slot=None):
    require("已发 能力=" not in text, "意外发送世界动作")
    if blocked:
        require(f"[god-blocked] id={action} source={source} reason=need_city" in text, "未拦截 " + action)
        for tag in ("[god-select]", "瞄准 进入", "[god-toast] slot="):
            require(tag not in text, "灰格触发 " + tag)
    else:
        require("[god-blocked]" not in text, "可用工具被拦截")
        actual = capture(r"\[god-select\] id=(\S+) group=\S+ slot=(\d+) source=(\w+) changed=[01]", text)
        require(actual[0] == action and actual[2] == source, "选错工具或入口")
        if slot is not None:
            require(actual[1] == str(slot) and f"[god-toast] slot={slot} name=" in text, "快捷栏槽位或提示错误")
        require("瞄准 进入 能力=" + action in text, "未进入瞄准")


class Client:
    def __init__(self, args):
        self.log, self.tier, self.lang = args.log, args.tier, args.lang
        self.base = f"http://127.0.0.1:{args.port}/api/"
        self.http = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        self.sha = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
        require(not subprocess.check_output(["git", "status", "--porcelain"]), "需干净的对应检出")
        self.folder = Path("docs/debug_shots/765") / self.sha / args.lang / args.tier / args.mode
        self.folder.mkdir(parents=True, exist_ok=False)
        self.frames = {}

    def api(self, path, data=None):
        req = urllib.request.Request(self.base + path, None if data is None else json.dumps(data).encode(),
                                     {"Content-Type": "application/json"})
        with self.http.open(req, timeout=15) as response:
            raw = response.read()
        if path == "screen/shot":
            return raw
        require(json.loads(raw).get("ok") is True, "接口失败 " + path)

    def step(self, command, delay=0.6):
        with self.log.open("rb") as f:
            f.seek(0, 2)
            if isinstance(command, tuple):
                self.api("input/tap", dict(zip(("x", "y"), command)))
            elif command.startswith("/"):
                self.api("clientcommand", {"command": command})
            else:
                self.api("input/key", {"key": command})
            time.sleep(delay)
            return f.read().decode("utf-8", "replace")

    def setup_log(self):
        # 仅取本次隔离客户端最近的设置页读数，不保存日志。
        with self.log.open("rb") as f:
            f.seek(max(0, self.log.stat().st_size - 1048576))
            return f.read().decode("utf-8", "replace")

    def shot(self, name):
        data = self.api("screen/shot")
        with Image.open(io.BytesIO(data)) as im:
            require(im.format == "PNG" and im.size == TIERS[self.tier][:2], "截图尺寸不符")
            im.verify()
        (self.folder / (name + ".png")).write_bytes(data)
        self.frames[name] = hashlib.sha256(data).hexdigest()

    def save(self, result):
        info = dict(checkout=self.sha, tier=self.tier, lang=self.lang, frames=self.frames, result=result)
        (self.folder / "readings.json").write_text(json.dumps(info, indent=2), encoding="utf-8")


def setup(client):
    text = client.setup_log()
    size = capture(r"setup-viewport vw=(\d+) vh=(\d+)", text)
    require(tuple(map(int, size)) == viewport(client.tier), "设置页尺寸错误")
    rects(client.step("/worldbox ui rects"), client.tier, client.lang)
    client.shot("setup-before")
    for name in ("setup-open", "setup-close"):
        dims = capture("setup-hitbox ui-advanced-toggle" + BOX, text)
        point = centers({"toggle": tuple(map(float, dims))}, ["toggle"], client.tier)["toggle"]
        response = client.step(point, 1)
        require("命中 ui-advanced-toggle 已发=true" in response, "设置页未命中")
        text += response
        client.shot(name)
    return {"hits": 2, "visual_review_required": True}


def run(client):
    step, tier = client.step, client.tier

    def read():
        return rects(step("/worldbox ui rects"), tier, client.lang)

    def info():
        return panel(step("/worldbox godpanel"))

    def aim(action="-"):
        state = capture(r"瞄准态 active=(on|off) 能力=(\S+)", step("/worldbox view aim status"))
        require(state == ("off" if action == "-" else "on", action), "瞄准状态异常")

    def tap(name):
        point = centers(read(), [name], tier)[name]
        response = step("/worldbox view godtap %d %d" % point)
        target = name.removeprefix("god-") if name.startswith("god-cat-") else name
        require(capture(r"\[god-tap\].* hit=(\S+)", response) == target, "未命中 " + target)
        return response

    def cancel():
        require("瞄准 取消 能力=" in step("/worldbox view aim tap 1"), "右键未取消")
        aim()

    def key(action, blocked, held="-"):
        before = info()
        slot = before[0].index(action) + 1
        check_action(step(str(slot)), action, "key", blocked, slot)
        after = info()
        require(before == after if blocked else before[0] == after[0] and after[1] == action, "数字键选中态错误")
        aim(held if blocked else action)

    aim()
    toggle = "ctl-speed-toggle"
    menu = "ctl-speed-menu"
    boxes = read()
    require(menu not in boxes, "初始速度菜单已打开")
    client.shot("speed-closed")
    step(centers(boxes, [toggle], tier)[toggle])
    boxes = read()
    require(menu in boxes, "未展开速度菜单")
    speed_boxes = {name: boxes[name] for name in [toggle, menu] + SPEEDS}
    step_point = centers(speed_boxes, [toggle] + SPEEDS, tier)[toggle]
    client.shot("speed-open")
    step(step_point)
    require(menu not in read(), "速度菜单未收起")
    dock = step("/worldbox view goddock")
    pinned = capture(r"上帝停靠 enabled=1 state=\w+ progress=[.0-9]+ pin=([01])", dock)
    step("/worldbox view godpin on", 1)
    try:
        tap("god-cat-civ")
        before = info()
        require(before[2] == "CIV", "分类未切换")
        order = next((a for a in before[0] if a in ORDERS), None)
        require(order, "九槽缺下令工具，请使用含下令的合成种子")
        ids = ["god-cell-" + a.replace(".", "-") for a in ORDERS]
        boxes = read()
        points = centers(boxes, ["god-cell-settle"] + ids, tier)
        for action, name in zip(ORDERS, ids):
            step("/worldbox view godhover off")
            hover = step("/worldbox view godhover %d %d" % points[name])
            require(f"[god-hover] id={name} name={PROMPT[client.lang]}" in hover, "缺先选城提示")
            client.shot(name + "-off")
            check_action(tap(name), action, "panel", True)
            require(info() == before, "灰格改变选择或分类")
            aim()
        step("/worldbox view godhover off")
        key(order, True)
        other = next(a for a in before[0] if a not in ORDERS and a != before[1])
        key(other, False)
        key(order, True, other)
        cancel()
        key(other, False)
        cancel()
        step("TAB", 1.5)
        city = read().get("sel-row-city")
        require(city and min(city[2:]) > 0, "TAB 没有选中城市")
        tap("god-cat-civ")
        client.shot("city-selected")
        for action, name in zip(ORDERS, ids):
            check_action(tap(name), action, "panel", False)
            require(info()[1] == action, "有城未选中")
            aim(action)
            cancel()
        key(order, False)
        cancel()
        return dict(slots=before[0], blocked=order, enabled=other, speed=speed_boxes,
                    orders={name: boxes[name] for name in ids}, viewport=viewport(tier))
    finally:
        step("/worldbox view godhover off")
        step("/worldbox view godpin " + ("on" if pinned == "1" else "off"))


class Synthetic:
    """只模拟命令回执，复用现场流程和解析器，无游戏连接。"""
    def __init__(self, tier, lang, fault=None):
        self.tier, self.lang, self.fault = tier, lang, fault
        self.city = self.menu = False
        self.held = self.selected = "-"
        self.slots = ["settle", "sculpt.raise", "sculpt.lower", "sculpt.undo", "sculpt.flatten",
                      "disaster.fire", "disaster.quake", "disaster.plague", "order.attack"]
        if tier == "C":
            self.slots.reverse()
        self.frames = []

    def setup_log(self):
        w, h = viewport(self.tier)
        return (f"setup-viewport vw={w} vh={h}\n"
                "setup-hitbox ui-advanced-toggle x=100 y=10 w=40 h=24")

    def shot(self, name):
        self.frames.append(name)

    def step(self, cmd, delay=0):
        if cmd == (120, 22):
            return "设置页点击 命中 ui-advanced-toggle 已发=true"
        if isinstance(cmd, tuple):
            require(cmd == (25, 22), "速度坐标错误")
            self.menu = not self.menu
        elif cmd == "/worldbox ui rects":
            w, h, scale = TIERS[self.tier]
            x, y = viewport(self.tier)
            if self.fault == "档位":
                scale += 1
            lines = [f"RECT-BEGIN guiScale={scale} window={w}x{h} gui={x}x{y} lang={self.lang}",
                     "RECT doc=status el=#ctl-speed-toggle x=5 y=10 w=40 h=24"]
            if self.menu:
                lines.append("RECT doc=status el=#ctl-speed-menu x=0 y=40 w=200 h=30")
                for i, name in enumerate(SPEEDS):
                    lines.append(f"RECT doc=status el=#{name} x={i*30} y=41 w=28 h=24")
            if self.city:
                lines.append("RECT doc=panel el=wb-row:sel-row-city x=2 y=95 w=88 h=14")
            for i, name in enumerate(("cat-civ", "cell-settle", "cell-order-expand", "cell-order-attack")):
                left = i*40 if self.fault != "重叠" else 0
                lines.append(f"RECT doc=god el=wb-god-{name.split('-')[0]}:god-{name} x={left} y=150 w=32 h=32")
            return "\n".join(lines + ["RECT-END"])
        elif cmd == "/worldbox view goddock":
            return "上帝停靠 enabled=1 state=closed progress=0.000 pin=0"
        elif cmd == "/worldbox godpanel":
            return (f"上帝面板 来源=AUI 分类=CIV 视角段=OVERVIEW 快捷栏格=n=9 slots=9 ids={','.join(self.slots)}"
                    f" 选中能力={self.selected}")
        elif cmd == "/worldbox view aim status":
            return "瞄准态 active=" + ("off" if self.held == "-" else "on") + " 能力=" + self.held
        elif cmd == "/worldbox view aim tap 1":
            if self.fault != "取消失效":
                self.held = "-"
            return "瞄准 取消 能力=" + self.selected
        elif cmd == "TAB":
            self.city = True
        elif cmd.isdigit():
            return self.choose(self.slots[int(cmd)-1], "key")
        elif cmd.startswith(("/worldbox view godhover ", "/worldbox view godtap ")) and not cmd.endswith("off"):
            x, y = map(int, cmd.split()[-2:])
            require(y == 166 and x in (16, 96, 136), "能力格坐标错误")
            if x == 16:
                return "[god-tap] full=true hit=cat-civ"
            action = ORDERS[0 if x == 96 else 1]
            name = "god-cell-" + action.replace(".", "-")
            if "godhover" in cmd:
                return f"[god-hover] id={name} name={PROMPT[self.lang]}"
            return f"[god-tap] full=true hit={name}\n" + self.choose(action, "panel")
        return ""

    def choose(self, action, source):
        if not self.city and action in ORDERS and self.fault != "灰格可选":
            if self.fault == "误清瞄准":
                self.held = "-"
            return f"[god-blocked] id={action} source={source} reason=need_city"
        if self.fault == "快捷键失效" and source == "key":
            return ""
        changed = int(self.selected != action)
        self.held = self.selected = action
        slot = self.slots.index(action)+1 if action in self.slots else 0
        return (f"瞄准 进入 能力={action}\n[god-select] id={action} group=CIV slot={slot} source={source} changed={changed}"
                f"\n[god-toast] slot={slot} name=tool")


def replay():
    for tier in TIERS:
        for lang in PROMPT:
            client = Synthetic(tier, lang)
            setup(client)
            run(client)
            require(len(client.frames) == 8, "缺图")
            print("合成回执通过", tier, lang, viewport(tier))
    for fault in ("档位", "重叠", "灰格可选", "误清瞄准", "快捷键失效", "取消失效"):
        try:
            run(Synthetic("B", "zh_cn", fault))
        except ValueError as error:
            print("已拒绝", fault, error)
        else:
            raise ValueError("反例漏过 " + fault)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", nargs="?", choices=["offline", "setup", "live"], default="offline")
    parser.add_argument("--tier", choices=TIERS)
    parser.add_argument("--lang", choices=PROMPT)
    parser.add_argument("--port", type=int)
    parser.add_argument("--log", type=Path)
    args = parser.parse_args()
    if args.mode == "offline":
        replay()
        return
    if not (args.tier and args.lang and args.port and args.log and args.log.is_file()):
        parser.error("现场模式需要 --tier --lang --port --log，限合成世界独立客户端")
    client = Client(args)
    client.save(setup(client) if args.mode == "setup" else run(client))
    print("操作完成，图像需复核", client.folder)


if __name__ == "__main__":
    main()
