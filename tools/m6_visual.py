#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""M6 实跑门禁驱动：M6-7（截图）/ M6-8（真存档）/ M6-9（十分钟自跑）。

用法（客户端已经在跑、aiscaffold 端口已开）：

    python tools/m6_visual.py --phase 7 --board 1024
    python tools/m6_visual.py --phase 8
    python tools/m6_visual.py --phase 9 --minutes 10

客户端由 `./gradlew runClient` 起，aiscaffold 端口见 `run/config/aiscaffold.toml`（本仓库用 25613）。
脚本只通过 aiscaffold 的 HTTP 接口操作（截图 / 直通指令 / 进出世界），不碰游戏源码。
判定尽量用 `run/logs/latest.log`：WorldBox 会把指令回执、三国落点、存档摘要都打进去
（`[worldbox] setup status：…`、`[worldbox] save info：…`、`[worldbox] setup three：…`），
截图只作人看。

两件事要记住：
* 世界里鼠标是被抓住的，注入层没有「移动鼠标」这条路（`tap`/`swipe` 在世界内退化成点击），
  所以改朝向靠 `/tp @s x y z yaw pitch`，悬停格跟着准星走。
* 选点模式下左键就是「放下部落」。想点东西先确认不在选点状态，否则会多一座城。

`--dry-run` 只打印每一步要发的指令，不发。
"""

import argparse
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request

DEFAULT_PORT = 25613
SHOT_DIR = os.path.join("docs", "debug_shots")
LOG_FILE = os.path.join("run", "logs", "latest.log")
WORLD = "_debug_m6"
WORLD_SEED = "12345"


class Client:
    def __init__(self, port=DEFAULT_PORT, dry_run=False):
        self.base = "http://127.0.0.1:%d" % port
        self.dry_run = dry_run
        self.world = WORLD

    # ---------------------------------------------------------------- 基础

    def _get(self, path, timeout=20):
        with urllib.request.urlopen(self.base + path, timeout=timeout) as response:
            return response.read()

    def _post(self, path, body, timeout=120):
        data = json.dumps(body).encode("utf-8")
        request = urllib.request.Request(self.base + path, data=data,
                                         headers={"Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(request, timeout=timeout) as response:
                return response.read().decode("utf-8", "replace")
        except urllib.error.HTTPError as error:
            return error.read().decode("utf-8", "replace")

    def health(self, timeout=5):
        try:
            return json.loads(self._get("/api/health", timeout).decode("utf-8", "replace"))
        except Exception:
            return None

    def state(self):
        try:
            return json.loads(self._get("/api/state").decode("utf-8", "replace"))
        except Exception:
            return None

    def wait_up(self, timeout=900):
        deadline = time.time() + timeout
        while time.time() < deadline:
            if self.health() is not None:
                print("[m6] aiscaffold 上线：%s" % self.base)
                return True
            time.sleep(3)
        print("[m6] 等 aiscaffold 超时（%d 秒）" % timeout)
        return False

    def in_world(self):
        state = self.state() or {}
        return bool(state.get("world"))

    def dimension(self):
        state = self.state() or {}
        world = state.get("world") or {}
        return world.get("dimension")

    # ---------------------------------------------------------------- 动作

    def command(self, command, wait=2.0):
        print("[m6] 指令：/%s" % command)
        if self.dry_run:
            return None
        body = self._post("/api/clientcommand", {"command": command})
        if wait:
            time.sleep(wait)
        return body

    def shot(self, name):
        path = os.path.join(SHOT_DIR, "m6-%s.png" % name)
        print("[m6] 截图：%s" % path)
        if self.dry_run:
            return path
        data = self._get("/api/screen/shot", timeout=60)
        os.makedirs(SHOT_DIR, exist_ok=True)
        with open(path, "wb") as handle:
            handle.write(data)
        print("[m6]   %d 字节" % len(data))
        return path

    def create_world(self, world=WORLD, seed=WORLD_SEED):
        print("[m6] 新建存档：%s（创造模式 = 带作弊，自己是第一个 op）" % world)
        if self.dry_run:
            return world
        body = self._post("/api/game/create", {"name": world, "seed": seed,
                                               "gamemode": "creative", "worldType": "normal"},
                          timeout=300)
        print("[m6]   %s" % body)
        try:
            actual = json.loads(body).get("world") or world
        except Exception:
            actual = world
        self.world = actual
        self.wait_in_world()
        time.sleep(10)
        return actual

    def enter_world(self, world=None):
        world = world or getattr(self, "world", WORLD)
        print("[m6] 进入存档：%s" % world)
        if self.dry_run:
            return
        body = self._post("/api/game/enter", {"world": world}, timeout=300)
        print("[m6]   %s" % body)
        self.dismiss_backup_confirm()
        self.wait_in_world()
        time.sleep(10)

    def screen_name(self):
        state = self.state() or {}
        return ((state.get("screen") or {}).get("name") or "")

    def click_widget(self, widget_id):
        """点 /api/screen/ui 里某个按钮的正中（坐标是 gui 坐标，Screen.mouseClicked 口径）。"""
        try:
            ui = json.loads(self._get("/api/screen/ui").decode("utf-8", "replace"))
        except Exception as error:
            print("[m6]   读界面失败：%s" % error)
            return False
        for widget in (ui.get("result") or {}).get("widgets") or []:
            if widget.get("id") != widget_id:
                continue
            x = int(widget["x"] + widget["w"] // 2)
            y = int(widget["y"] + widget["h"] // 2)
            print("[m6]   点按钮 %s (%d,%d)" % (widget_id, x, y))
            self._post("/api/input/tap", {"x": x, "y": y})
            return True
        print("[m6]   界面上没有按钮 %s" % widget_id)
        return False

    def dismiss_backup_confirm(self, tries=6):
        """旧档进世界会弹 BackupConfirmScreen；点「I know what I'm doing!」直接进（不备份）。"""
        for _ in range(tries):
            if "BackupConfirmScreen" not in self.screen_name():
                return True
            if not self.click_widget("button.i_know_what_i'm_doing!"):
                return False
            time.sleep(4)
        return "BackupConfirmScreen" not in self.screen_name()

    def current_world(self):
        state = self.state() or {}
        return (state.get("world") or {}).get("name")

    def log_size(self, log_file=LOG_FILE):
        try:
            return os.path.getsize(log_file)
        except OSError:
            return 0

    def wait_in_world(self, timeout=300):
        deadline = time.time() + timeout
        while time.time() < deadline:
            if self.in_world():
                print("[m6] 已进入世界：%s" % self.dimension())
                return True
            time.sleep(3)
        print("[m6] 等进世界超时")
        return False

    def leave_world(self):
        print("[m6] 退出世界")
        if self.dry_run:
            return
        self._post("/api/game/leave", {}, timeout=180)
        deadline = time.time() + 180
        while time.time() < deadline:
            if not self.in_world():
                print("[m6] 已回到标题界面")
                return True
            time.sleep(3)
        print("[m6] 等退出世界超时")
        return False

    def aim(self, x, y, z, yaw, pitch):
        """站到 x/y/z 并朝 (yaw, pitch) 看：世界里鼠标被抓住，改朝向只能靠 tp。"""
        self.command("tp @s %d %d %d %s %s" % (x, y, z, yaw, pitch), wait=3)


# -------------------------------------------------------------------- 日志

CITY_LINE = re.compile(r"setup three：王国 #(\d+)「(.+?)」城 #(\d+)「(.+?)」@(-?\d+),(-?\d+)")


def cities_from_log(log_file=LOG_FILE):
    """从 `run/logs/latest.log` 里捞最近一次 setup three 的落点。"""
    if not os.path.exists(log_file):
        return []
    with open(log_file, "rb") as handle:
        text = handle.read().decode("utf-8", "replace")
    found = []
    for match in CITY_LINE.finditer(text):
        found.append({"polity": int(match.group(1)), "city": int(match.group(3)),
                      "name": match.group(4), "x": int(match.group(5)), "z": int(match.group(6))})
    # 只留最后三座（日志里可能有多轮 setup three）
    return found[-3:] if found else []


CITY_LIST = re.compile(r"sim city list · 第(\d+)天 · 共(\d+)座")
CITY_ROW = re.compile(r"sim city: #(\d+) .*? 人口(\d+) ")


def population_series(log_file=LOG_FILE, since=0):
    """把日志里每一轮 sim city list 汇总成「第几天 / 几座城 / 总人口」，M6-9 用它看单调性。

    `since` 是字节偏移：只要这个偏移之后的内容，避免读到上一轮的旧行（M6-8 前后比对必须）。
    """
    if not os.path.exists(log_file):
        return []
    rows = []
    current = None
    with open(log_file, "rb") as handle:
        handle.seek(max(0, since))
        for line in handle.read().decode("utf-8", "replace").splitlines():
            match = CITY_LIST.search(line)
            if match:
                current = {"day": int(match.group(1)), "cities": int(match.group(2)), "population": 0}
                rows.append(current)
                continue
            match = CITY_ROW.search(line)
            if match and current is not None:
                current["population"] += int(match.group(2))
    return rows


def tail_log(lines=40, log_file=LOG_FILE):
    if not os.path.exists(log_file):
        print("[m6] 没有 %s" % log_file)
        return
    with open(log_file, "rb") as handle:
        data = handle.read().decode("utf-8", "replace").splitlines()
    print("[m6] %s 末 %d 行：" % (log_file, lines))
    for line in data[-lines:]:
        print("    " + line)


# -------------------------------------------------------------------- 各阶段

def phase7(client, board=1024):
    """M6-7：选点高亮 + 悬停提示 + 三国远景。"""
    if not client.in_world():
        client.create_world()
    client.command("worldbox enter", wait=8)
    client.command("worldbox god on", wait=2)
    # 棋盘正中上方往下看：准星落在棋盘中心，选点栅格铺满视野
    client.aim(board // 2, 210, board // 2, 0, 70)
    client.command("worldbox setup start", wait=5)
    client.shot("placement")          # 绿/红栅格 + 悬停提示
    client.aim(board // 4, 190, board // 4, 35, 62)
    client.shot("placement-hover")    # 换个朝向看悬停框跟着走

    client.command("worldbox setup three 12345", wait=30)
    spots = cities_from_log()
    print("[m6] 日志里的落点：%s" % spots)
    client.aim(board // 2, 270, board // 2, 0, 50)
    client.shot("three-wide")         # 远景看三城疆域（远到能同框就同框）
    for index, spot in enumerate(spots, start=1):
        client.command("worldbox god on", wait=1)
        client.aim(spot["x"], 150, spot["z"] + 60, 0, 45)
        client.shot("city%d" % index)  # 每座城一张：城墙、宅基地、农田、名牌
    if spots:
        client.aim(spots[0]["x"], 130, spots[0]["z"] + 40, 0, 35)
        client.shot("city-close")     # 贴脸一张：看圆石基座 + 木栅栏 + 屋顶


def phase8(client):
    """M6-8：真存档——跑一段、save info / setup status、退世界、重进、再对一次。"""
    if not client.in_world():
        client.create_world()
    world = client.current_world() or client.world
    client.world = world
    print("[m6] 本轮存档名：%s" % world)
    client.command("worldbox enter", wait=6)
    client.command("worldbox setup three 12345", wait=30)
    client.command("worldbox sim speed 1", wait=2)
    # speed 1：一天 60 tick ≈ 3 秒，等它跑几天
    time.sleep(25)
    # 存档比对必须在暂停态做，否则退出前的快照和存档本身之间还会多跑几天
    client.command("worldbox sim speed 0", wait=4)
    before = snapshot_lines(client)
    client.shot("save-before")
    client.command("worldbox save now", wait=4)
    mark = client.log_size()
    client.leave_world()
    client.enter_world(world)
    client.command("worldbox sim speed 0", wait=2)
    client.command("worldbox enter", wait=8)
    after = snapshot_lines(client, since=mark)
    client.shot("save-after")
    print("[m6] 退出前：%s" % before)
    print("[m6] 重进后：%s" % after)
    print("[m6] 两串相同 = 存档往返一致；把 run/logs/latest.log 里的 `[worldbox] save info` 与 "
          "`[worldbox] setup status` 两段原文贴进 GATES.md")


def snapshot_lines(client, since=None):
    """打 save info / setup status / sim city list 三行摘要，返回文本（M6-8 前后各来一次）。"""
    if since is None:
        since = client.log_size()
    client.command("worldbox save info", wait=2)
    client.command("worldbox setup status", wait=2)
    client.command("worldbox sim city list", wait=2)
    rows = population_series(since=since)
    return "day=%s cities=%s population=%s" % (
        rows[-1]["day"] if rows else "?",
        rows[-1]["cities"] if rows else "?",
        rows[-1]["population"] if rows else "?")


def phase9(client, minutes=10):
    """M6-9：setup three + 速度 4 跑十分钟，不崩、城数与人口单调合理。"""
    if not client.in_world():
        client.enter_world()
    client.command("worldbox enter", wait=6)
    client.command("worldbox setup three 12345", wait=30)
    client.command("worldbox sim speed 4", wait=2)
    started = time.time()
    for minute in range(1, minutes + 1):
        time.sleep(60)
        client.command("worldbox sim info", wait=2)
        client.command("worldbox sim city list", wait=2)
        client.command("worldbox save info", wait=2)
        print("[m6] 已跑 %d 分钟（%.0f 秒）" % (minute, time.time() - started))
    client.shot("run-10min")
    series = population_series()
    print("[m6] 人口走势（第几天 / 城数 / 总人口）：")
    for row in series:
        print("    day=%d cities=%d population=%d" % (row["day"], row["cities"], row["population"]))
    tail_log(60)


def main(argv):
    parser = argparse.ArgumentParser()
    parser.add_argument("--phase", default="all", choices=["7", "8", "9", "all"])
    parser.add_argument("--port", type=int, default=DEFAULT_PORT)
    parser.add_argument("--board", type=int, default=1024, help="棋盘边长，用来算机位")
    parser.add_argument("--minutes", type=int, default=10, help="M6-9 跑几分钟")
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args(argv)

    client = Client(args.port, args.dry_run)
    if not args.dry_run and not client.wait_up():
        return 2

    if args.phase in ("7", "all"):
        phase7(client, args.board)
    if args.phase in ("8", "all"):
        phase8(client)
    if args.phase in ("9", "all"):
        phase9(client, args.minutes)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
