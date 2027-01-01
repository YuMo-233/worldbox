#!/usr/bin/env python3
"""用指定 mcadb 实例走完 WorldBox 单人试玩和问策。只操作 _debug_ 世界。"""

import argparse
from contextlib import contextmanager
import importlib.util
import json
import os
from pathlib import Path
import re
import sys
import time
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener
from uuid import uuid4


PROJECT = Path(__file__).resolve().parents[1]
DEBUG_WORLD = re.compile(r"_debug_[A-Za-z0-9_-]+")
PHASE = re.compile(r"阶段[：:]\s*(\w+)")
CITY_LIST = re.compile(r"\[worldbox\] sim city list · 第(\d+)天 · 共(\d+)座")
CITY_ROW = "[worldbox] sim city: "
CITY_DETAILS = re.compile(r"#(?P<id>\d+) (?P<name>.*) 国(?P<polity>\d+) @(?P<x>-?\d+),(?P<z>-?\d+) 人口(?P<population>\d+) 等级(?P<tier>\d+) ")
NEW_WORLD = ("Create New World", "创建新的世界", "新建世界", "创建新世界")


class DriveError(RuntimeError):
    pass


class Driver:
    def __init__(self, port, run_dir, aui_port, timeout, log_encoding):
        self.url = f"http://127.0.0.1:{port}"
        self.run_dir = run_dir
        self.aui_port = aui_port
        self.timeout = timeout
        self.log_encoding = log_encoding
        self.http = build_opener(ProxyHandler({}))
        self.token = os.environ.get("MCADB_TOKEN", "")

    def request(self, path, body=None):
        data = None if body is None else json.dumps(body, ensure_ascii=False).encode("utf-8")
        headers = {"Content-Type": "application/json"}
        if self.token:
            headers["X-Scaffold-Token"] = self.token
        try:
            with self.http.open(Request(self.url + path, data, headers), timeout=self.timeout) as reply:
                result = json.load(reply)
        except HTTPError as exc:
            raise DriveError(f"mcadb {path} HTTP {exc.code}，请核对端口与实例配置") from exc
        except (OSError, ValueError) as exc:
            raise DriveError(f"mcadb {path} 请求失败：{exc}。请先检查当前界面和状态再继续。") from exc
        if not isinstance(result, dict) or result.get("ok") is False:
            raise DriveError(f"mcadb {path} 返回失败：{result}")
        return result

    def read_state(self):
        state = self.request("/api/state")
        if state.get("side") != "client":
            raise DriveError("请指定 Minecraft 客户端的 mcadb 端口")
        return state

    @staticmethod
    def screen(state):
        return (state["screen"].get("name") or "").rsplit(".", 1)[-1]

    def debug_state(self):
        state = self.read_state()
        name = (state.get("world") or {}).get("name")
        if not state.get("player") or not name or not DEBUG_WORLD.fullmatch(name):
            raise DriveError("当前客户端未进入单人 _debug_ 测试世界")
        return state

    def wait(self, description, probe):
        deadline = time.monotonic() + self.timeout
        while True:
            observation = probe()
            if observation:
                return observation
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise DriveError(f"等不到{description}。请检查目标客户端界面和日志。")
            time.sleep(min(0.25, remaining))

    def native_widgets(self, screen):
        tree = self.request("/api/screen/ui")
        tree = tree.get("result", tree)
        if (tree.get("screen") or "").rsplit(".", 1)[-1] != screen:
            return []
        return tree["widgets"]

    def native_widget(self, screen, predicate):
        matches = [widget for widget in self.native_widgets(screen) if predicate(widget)]
        if len(matches) > 1:
            raise DriveError(f"{screen} 中有多个匹配控件：{matches}")
        return matches[0] if matches else None

    def button(self, screen, *labels, active=True, kind="Action"):
        return self.native_widget(screen, lambda item: item["type"].endswith(kind)
                                  and item["text"] in labels and (not active or item["active"]))

    def has_native_action(self, screen, *labels):
        return any(widget["type"].endswith("Action") and widget["text"] in labels
                   for widget in self.native_widgets(screen))

    def tap(self, widget):
        return self.request("/api/input/tap", {"x": widget["x"] + widget["w"] // 2,
                                                "y": widget["y"] + widget["h"] // 2})

    def key(self, key):
        return self.request("/api/input/key", {"key": key})

    def create(self, name=None):
        name = name or f"_debug_counsel_{uuid4().hex[:10]}"
        if not DEBUG_WORLD.fullmatch(name):
            raise DriveError("存档名须以 _debug_ 开头，后接英文字母、数字、下划线或连字符")
        state = self.read_state()
        if state.get("world") or self.screen(state) != "TitleScreen":
            raise DriveError("请先让指定客户端停在 Minecraft 标题界面")
        if (self.run_dir / "saves" / name).exists():
            raise DriveError(f"同名测试存档已存在：{name}")
        single = self.button("TitleScreen", "Singleplayer", "单人游戏", kind="Button")
        if single:
            self.tap(single)
            screen = self.wait("世界列表或新建世界页", self.create_screen)
            if screen == "SelectWorldScreen":
                create = self.wait("新建世界按钮", lambda: self.button(screen, *NEW_WORLD, kind="Button"))
                self.tap(create)
            self.configure_create(name)
        else:
            self.request("/api/game/create", {"name": name, "gamemode": "creative"})
        def entered():
            current = self.read_state()
            if current.get("world") and current["world"].get("name") != name:
                raise DriveError(f"进了非预期世界：{current['world'].get('name')}")
            if current.get("world") and current.get("player") and current["screen"].get("inputReady"):
                return current
            return None
        return self.wait("新建的单人世界可操作", entered)

    def create_screen(self):
        name = self.screen(self.read_state())
        return name if name in ("SelectWorldScreen", "CreateWorldScreen") else None

    def configure_create(self, name):
        screen = "CreateWorldScreen"
        edit = lambda: self.native_widget(screen, lambda widget: widget["type"].endswith("EditBox"))
        name_box = self.wait("世界名称输入框", edit)
        self.tap(name_box)
        self.wait("世界名称已聚焦", lambda: (edit() or {}).get("focused"))
        self.key("END")
        for _ in name_box["text"]:
            self.key("BACKSPACE")
        self.request("/api/input/text", {"text": name})
        self.wait("世界名称回显", lambda: (edit() or {}).get("text") == name)

        def mode():
            return self.native_widget(screen, lambda item: item["type"].endswith("CycleButton")
                                      and item["text"].startswith(("Game Mode", "游戏模式")))
        current = self.wait("游戏模式按钮", mode)
        for _ in range(4):
            if current["text"].endswith(("Creative", "创造", "创造模式")):
                break
            old = current["text"]
            self.tap(current)
            def mode_changed():
                candidate = mode()
                return candidate if candidate and candidate["text"] != old else None
            current = self.wait("游戏模式切换", mode_changed)
        else:
            raise DriveError("新建世界页没有切换到创造模式")
        button = self.wait("创建世界按钮", lambda: self.button(screen, *NEW_WORLD, kind="Button"))
        self.tap(button)
        after = self.wait("离开新建世界页", lambda: (s := self.screen(self.read_state())) != screen and s)
        if after == "ConfirmScreen":
            self.tap(self.wait("确认创建测试世界", lambda: self.button(after, "是", "Yes", kind="Button")))

    @contextmanager
    def aui(self):
        # 复用云端同一套 Apricity 调试协议，凭据从目标实例本地读取。
        spec = importlib.util.spec_from_file_location("wb_aui_dom", PROJECT / "ci/visual/aui_dom.py")
        helper = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(helper)
        settings = self.run_dir / "apricity" / "debug.json"
        if not settings.is_file():
            raise DriveError(f"找不到 {settings}，请为该实例开启 Apricity 的 remoteDebug")
        config = json.loads(settings.read_text(encoding="utf-8-sig"))
        if not config.get("token"):
            raise DriveError("Apricity 调试配置缺少该实例的连接凭据")
        helper.run_dir = lambda: str(self.run_dir)
        helper.PORT = self.aui_port or config.get("port") or int(os.environ.get("AUI_PORT", "25321"))
        try:
            ws = helper.WS.connect()
        except (helper.NoServer, OSError) as exc:
            raise DriveError(f"连接目标实例的 Apricity 调试端口 {helper.PORT} 失败：{exc}") from exc
        try:
            ws.sock.settimeout(self.timeout)
            yield ws
        except helper.NoServer as exc:
            raise DriveError(f"Apricity 调试连接中断：{exc}。请核对界面后再继续。") from exc
        finally:
            ws.sock.close()

    @staticmethod
    def document(ws, selector):
        for target in ws.call("Target.list").get("targets", []):
            if not target.get("active"):
                continue
            session = ws.call("Target.attach", {"targetId": target["targetId"]})["sessionId"]
            doc = Document(ws, session)
            if doc.query(selector):
                return doc
        return None

    def act_and_wait(self, action, description, probe):
        # 操作回执超时后仍可能生效，只回读结果，避免重发。
        try:
            action()
        except RuntimeError as action_error:
            try:
                return self.wait(description, probe)
            except (OSError, RuntimeError) as read_error:
                raise DriveError(f"{action_error}；回读{description}失败：{read_error}") from action_error
        return self.wait(description, probe)

    def start(self):
        state = self.debug_state()
        screen = self.screen(state)
        if screen == "TrialHallScreen":
            return {"screen": screen}
        if screen not in ("", "GameSetupScreen") or state["world"]["dimension"] != "minecraft:overworld":
            raise DriveError("请在测试世界主世界落地后，从空白界面或对局设置页发起试玩")
        with self.aui() as ws:
            if not screen:
                self.act_and_wait(lambda: self.key("J"), "对局设置界面",
                                  lambda: self.screen(self.debug_state()) == "GameSetupScreen")

            def trial_button_ready():
                selector = "#ui-start-trial"
                doc = self.document(ws, selector)
                if doc and "wb-btn-off" not in doc.classes(doc.require(selector)):
                    return doc
                return None

            doc = self.wait("发起试玩按钮可用", trial_button_ready)
            self.act_and_wait(lambda: doc.click("#ui-start-trial"), "试玩报名大厅",
                              lambda: self.screen(self.debug_state()) == "TrialHallScreen")
        return {"screen": "TrialHallScreen"}

    def land(self):
        screen = "TrialHallScreen"
        if self.screen(self.debug_state()) != screen:
            raise DriveError("请先用 start 打开试玩报名大厅")
        native_labels = ("参战", "国家资料", "看候选点", "上一处", "下一处",
                         "确认首都", "本国首都已确认", "准备", "取消准备")
        landed = lambda: self.landed(self.debug_state())
        if self.has_native_action(screen, *native_labels):
            self.land_native(screen)
            self.wait("试玩完成首都落地", landed)
        else:
            with self.aui() as ws:
                def painted_hall():
                    doc = self.document(ws, "#trial")
                    return doc if doc and doc.enabled("#atlas") else None

                self.land_aui(self.wait("试玩大厅页面已就绪", painted_hall), landed)
        result = self.status()
        if result["phase"] != "RUNNING" or not result["cities"]:
            raise DriveError(f"试玩离开大厅后未核实进行中且有城：{result}")
        return result

    def land_aui(self, doc, landed):
        def label(selector):
            return doc.text(doc.query(selector))

        if label("#fighter") != "参战 · 已选":
            if doc.enabled("#identity"):
                self.act_and_wait(lambda: doc.click("#identity"), "身份选择页",
                                  lambda: not doc.enabled("#identity"))
            self.act_and_wait(lambda: doc.click("#role-participate"), "参战身份回读",
                              lambda: label("#fighter") == "参战 · 已选")

        if label("#ready") == "取消准备":
            self.wait("已准备的试玩完成首都落地", landed)
            return

        if not label("#guide").startswith("首都已选 ·"):
            def atlas_open():
                return "wb-btn-on" in doc.classes(doc.require("#atlas"))

            def atlas_location():
                return label("#location") if atlas_open() else None

            if atlas_open():
                location = self.wait("候选点位置提示", atlas_location)
            else:
                location = self.act_and_wait(lambda: doc.click("#atlas"), "候选点位置提示", atlas_location)
            seen = set()
            while location.startswith("点击标记") or label("#confirm-start") == "已占用":
                if location in seen:
                    raise DriveError("已浏览一轮候选点，未找到可确认的首都")
                seen.add(location)
                self.wait("下一处候选点按钮可用", lambda: doc.enabled("#start-next"))

                def changed_location():
                    current = atlas_location()
                    return current if current and current != location else None

                location = self.act_and_wait(lambda: doc.click("#start-next"), "候选点位置变化", changed_location)
            if label("#confirm-start") != "已确认":
                self.wait("确认首都按钮可用", lambda: doc.enabled("#confirm-start"))
                self.act_and_wait(lambda: doc.click("#confirm-start"), "首都已确认",
                                  lambda: label("#confirm-start") == "已确认")

        self.wait("准备按钮可用", lambda: label("#ready") == "准备" and doc.enabled("#ready"))
        self.act_and_wait(lambda: doc.click("#ready"), "试玩完成首都落地", landed)

    def land_native(self, screen):
        join = self.button(screen, "参战")
        if join:
            self.tap(join)
            self.wait("参战身份回读", lambda: self.has_native_action(screen, "国家资料", "看候选点"))
        profile_page = self.button(screen, "看候选点")
        if profile_page:
            self.tap(profile_page)
            self.wait("候选点页面", lambda: self.button(screen, "上一处", active=False))
        if not self.button(screen, "本国首都已确认", active=False):
            confirm = self.button(screen, "确认首都")
            if not confirm:
                next_site = self.wait("可预览的首都候选点", lambda: self.button(screen, "下一处"))
                self.tap(next_site)
                confirm = self.wait("确认首都按钮可用", lambda: self.button(screen, "确认首都"))
            self.tap(confirm)
            self.wait("首都已确认", lambda: self.button(screen, "本国首都已确认", active=False))
        if not self.button(screen, "取消准备", active=False):
            self.tap(self.wait("准备按钮可用", lambda: self.button(screen, "准备")))

    @classmethod
    def landed(cls, state):
        return (not cls.screen(state) and state["screen"].get("inputReady")
                and state["player"]["dimension"] == "worldbox:sandbox")

    def status(self):
        state = self.debug_state()
        game = self.probe_log("worldbox game status", lambda text: text_after(text, "[worldbox] game status："))
        phase = PHASE.search(game)
        if not phase:
            raise DriveError(f"无法识别对局阶段：{game}")
        phase = phase[1]
        result = {"phase": phase, "game": game, "world": state["world"], "player": state["player"], "cities": []}
        if phase in {"RUNNING", "ENDED"}:
            residents = self.probe_log("worldbox sim residents", lambda text: text_after(text, "[worldbox] sim residents: "))
            result["residents"] = residents
            if not re.search(r"城0座", residents):
                result.update(self.probe_log("worldbox sim city list", parse_cities))
        return result

    def probe_log(self, command, parse):
        log = self.run_dir / "logs" / "latest.log"
        with log.open("rb") as handle:
            handle.seek(0, os.SEEK_END)
            self.request("/api/call", {"name": "mc.runCommand", "args": {"command": command}})
            def read_reply():
                offset = handle.tell()
                data = handle.read()
                handle.seek(offset)
                complete_lines = data[:data.rfind(b"\n") + 1]
                return parse(decode_log(complete_lines, self.log_encoding))
            return self.wait(f" {command} 的当前日志回执", read_reply)

    def open(self):
        state = self.debug_state()
        with self.aui() as ws:
            if not self.document(ws, "#wb-side"):
                if not self.landed(state):
                    raise DriveError("打开问策前请先落地，并关闭其他界面")
                self.key("V")
                self.wait("问策界面", lambda: self.document(ws, "#wb-side"))
        return {"screen": "问策"}

    def submit(self, message):
        message = message.strip()
        if not message or any(ord(ch) < 32 for ch in message):
            raise DriveError("请输入一行非空问策文字")
        self.debug_state()
        with self.aui() as ws:
            def view():
                doc = self.document(ws, "#wb-side")
                if not doc:
                    raise DriveError("请先用 open 打开问策")
                return doc
            doc = view()
            before = doc.turn()
            if before["busy"]:
                raise DriveError("上一轮问策仍在进行")
            doc.fill("#ya-input", message)
            doc.click("#ya-send")
            def accepted():
                current = view().turn()
                if current["error"] and current["error"] != before["error"]:
                    raise DriveError(current["error"])
                if current["prompt"] == message and (current != before or current["busy"]):
                    return {"submitted": message, "status": current["status"]}
                return None
            return self.wait("本轮文字出现在问策记录", accepted)

    def result(self):
        self.debug_state()
        with self.aui() as ws:
            def read_result():
                doc = self.document(ws, "#wb-side")
                if not doc:
                    raise DriveError("读取结果时请保持问策面板打开")
                turn = doc.turn()
                if turn["error"]:
                    raise DriveError(f"问策返回错误：{turn['error']}")
                if turn["prompt"] and turn["reply"] and not turn["busy"]:
                    return {key: turn[key] for key in ("prompt", "reply", "status")}
                return None
            return self.wait("最新一轮问策完成", read_result)


class Document:
    def __init__(self, ws, session):
        self.ws = ws
        self.session = session

    def call(self, method, **params):
        return self.ws.call(f"DOM.{method}", {"sessionId": self.session, **params})

    def query(self, selector):
        return self.call("query", selector=selector).get("nodeId")

    def require(self, selector):
        node = self.query(selector)
        if not node:
            raise DriveError(f"当前界面找不到 {selector}")
        return node

    def text(self, node):
        return self.call("getText", nodeId=node).get("text", "").strip() if node else ""

    def attributes(self, node):
        return self.call("getAttributes", nodeId=node).get("attributes") or {}

    def classes(self, node):
        return self.attributes(node).get("class", "").split()

    def enabled(self, selector):
        attrs = self.attributes(self.require(selector))
        return attrs.get("aria-disabled") == "false" and "wb-btn-off" not in attrs.get("class", "").split()

    def click(self, selector):
        self.call("click", nodeId=self.require(selector))

    def fill(self, selector, value):
        result = self.call("fill", nodeId=self.require(selector), value=value)
        if result.get("value") != value:
            raise DriveError("问策输入框内容未按原文回显")

    def turn(self):
        status = self.text(self.query("#ya-status"))
        busy = bool(self.query("#ya-live")) or status.startswith(("正在回复", "AI 正在想", "节点忙"))
        error = self.text(self.query("#ya-log .ya-error"))
        rows = self.call("queryAll", selector="#ya-log .ya-row").get("nodeIds", [])
        replies = []
        prompt = ""
        for row in reversed(rows):
            classes = self.classes(row)
            if "ya-self" in classes:
                prompt = self.text(row)
                break
            if "ya-other" in classes:
                replies.append(self.text(row))
        return {"prompt": prompt, "reply": "\n".join(reversed(replies)), "status": status,
                "busy": busy, "error": error, "row_count": len(rows)}


def decode_log(data, encoding):
    if encoding != "auto":
        return data.decode(encoding, errors="replace")
    try:
        return data.decode("utf-8")
    except UnicodeDecodeError:
        return data.decode("gbk", errors="replace")


def text_after(text, marker):
    for line in reversed(text.splitlines()):
        if marker in line:
            return line.split(marker, 1)[1]
    return None


def parse_cities(text):
    batch = list(CITY_LIST.finditer(text))
    if not batch:
        return None
    header = batch[-1]
    day, count = map(int, header.groups())
    rows = [line.split(CITY_ROW, 1)[1] for line in text[header.end():].splitlines() if CITY_ROW in line]
    if len(rows) < count:
        return None
    cities = []
    for row in rows[:count]:
        match = CITY_DETAILS.match(row)
        if not match:
            raise DriveError(f"无法读取城市明细：{row}")
        city = {key: value if key == "name" else int(value) for key, value in match.groupdict().items()}
        cities.append({**city, "summary": row})
    return {"sim_day": day, "city_count": count, "cities": cities}


def port_number(value):
    port = int(value)
    if not 1 <= port <= 65535:
        raise argparse.ArgumentTypeError("端口须在 1 到 65535 之间")
    return port


def timeout_seconds(value):
    timeout = float(value)
    if not 0 < timeout < float("inf"):
        raise argparse.ArgumentTypeError("超时须是有限的正秒数")
    return timeout


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=port_number, required=True, help="目标游戏客户端的 mcadb 端口")
    parser.add_argument("--run-dir", type=Path, default=PROJECT / "run", help="该实例的运行目录，默认仓库的 run")
    parser.add_argument("--aui-port", type=port_number, help="该实例的 Apricity 调试端口")
    parser.add_argument("--timeout", type=timeout_seconds, default=120, help="单步超时，单位为秒")
    parser.add_argument("--log-encoding", choices=("auto", "utf-8", "gbk"), default="auto")
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("create", help="从标题创建单人测试世界").add_argument("--name")
    commands.add_parser("start", help="从设置页打开试玩报名大厅")
    commands.add_parser("land", help="参战、确认首都、准备并等待城市落地")
    commands.add_parser("status", help="读取当前回合阶段、城市和人口")
    commands.add_parser("open", help="打开问策面板")
    commands.add_parser("submit", help="提交一行文字").add_argument("text")
    commands.add_parser("result", help="等待并读取最近一轮问策")
    play = commands.add_parser("play", help="从标题到问策结果依次执行全部步骤")
    play.add_argument("--name")
    play.add_argument("--text", required=True)
    args = parser.parse_args(argv)
    driver = Driver(args.port, args.run_dir.resolve(), args.aui_port, args.timeout, args.log_encoding)
    try:
        if args.command == "play":
            driver.create(args.name)
            driver.start()
            settlement = driver.land()
            driver.open()
            driver.submit(args.text)
            result = {"settlement": settlement, "counsel": driver.result()}
        elif args.command == "create":
            result = driver.create(args.name)
        elif args.command == "submit":
            result = driver.submit(args.text)
        else:
            result = getattr(driver, args.command)()
    except (OSError, RuntimeError, ValueError) as exc:
        print(f"执行失败：{exc}", file=sys.stderr)
        return 1
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
