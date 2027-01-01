#!/usr/bin/env python3
"""用已经启动的隔离 Minecraft 客户端验收军师，不启动游戏或模型。"""

import argparse
from contextlib import contextmanager
import json
import os
from pathlib import Path
import re
import sys
import time

sys.dont_write_bytecode = True
from counsel_playcheck import (
    DEBUG_WORLD, PROJECT, DriveError, Driver, decode_log, port_number, text_after, timeout_seconds,
)


COUNSEL = "#wb-side"
ATTACHMENT = "#ya-attachments .ya-attachment"
VIEWFINDER = "[yumoai-ai] 取景框已画出："
DAYS = 10


class CivicDriver(Driver):
    def __init__(self, args):
        super().__init__(args.port, args.run_dir.resolve(), args.aui_port, args.timeout, args.log_encoding)
        self.world_name = args.world
        self.port = args.port
        self.instance = None

    def debug_state(self):
        state = super().debug_state()
        if state["world"]["name"] != self.world_name:
            raise DriveError("当前世界与 --world 不符，已停止")
        if state["player"]["dimension"] != "worldbox:sandbox":
            raise DriveError("请先进入已经落地的隔离沙盘")
        return state

    def verify_instance(self):
        health = self.request("/api/health")
        if health.get("port") != self.port or not health.get("client") or not health.get("instance"):
            raise DriveError("mcadb 端口没有报告客户端实例")
        self.instance = health["instance"]
        self.debug_state()
        settings = json.loads((self.run_dir / "apricity" / "debug.json").read_text(encoding="utf-8-sig"))
        if settings.get("port", 25321) != self.aui_port or not settings.get("token"):
            raise DriveError("Apricity 调试端口或凭据与指定运行目录不符")
        # 只有目标客户端的只读指令确实写进该运行目录，才允许操作问策。
        self.client_probe("worldbox view aim status", "[worldbox] 瞄准态 ")

    def request(self, path, body=None):
        if body is not None:
            health = super().request("/api/health")
            if health.get("instance") != self.instance or health.get("port") != self.port:
                raise DriveError("mcadb 实例已更换，已停止")
            self.debug_state()
        return super().request(path, body)

    @contextmanager
    def fresh_log(self):
        with (self.run_dir / "logs" / "latest.log").open("rb") as handle:
            start = handle.seek(0, os.SEEK_END)

            def read_lines():
                handle.seek(start)
                data = handle.read()
                complete_lines = data[:data.rfind(b"\n") + 1]
                return decode_log(complete_lines, self.log_encoding)

            yield read_lines

    def client_probe(self, command, marker):
        with self.fresh_log() as read_lines:
            self.request("/api/clientcommand", {"command": command})
            return self.wait(f"客户端回执 {marker}", lambda: text_after(read_lines(), marker))

    def chat_doc(self, ws):
        if self.screen(self.debug_state()) not in ("ChatScreen", "YumoAiUi$ChatScreen"):
            raise DriveError("目标 mcadb 客户端没有打开问策界面")
        doc = self.document(ws, COUNSEL)
        if not doc:
            raise DriveError("问策面板已关闭")
        return doc

    @staticmethod
    def latest(doc):
        turn = doc.turn()
        # 比较自方消息数，避免相同文字或旧回复被识别为新一轮。
        turns = doc.call("queryAll", selector="#ya-log .ya-row.ya-self").get("nodeIds", [])
        photo_rows = doc.call("queryAll", selector="#ya-log .ya-photo-bubble").get("nodeIds", [])
        turn["sent_count"] = len(turns)
        turn["photo_count"] = len(photo_rows)
        return turn

    def send(self, message, *, photo=False):
        with self.aui() as ws:
            doc = self.chat_doc(ws)
            before = self.latest(doc)
            if before["busy"]:
                raise DriveError("上一轮问策仍在进行")
            if bool(doc.query(ATTACHMENT)) != photo:
                raise DriveError("附件草稿与本轮模式不符，请先在问策面板核对草稿")
            doc.fill("#ya-input", message)
            self.debug_state()
            doc.click("#ya-send")

            def completed():
                try:
                    current = self.latest(self.chat_doc(ws))
                except RuntimeError as error:
                    # The assistant redraws rows when replacing a pending response. Retry only the read.
                    if "Node is detached" in str(error):
                        return None
                    raise
                if current["error"] and not current["busy"]:
                    raise DriveError(current["error"])
                if current["prompt"] != message or current["busy"] or not current["reply"]:
                    return None
                if current["sent_count"] <= before["sent_count"] and current == before:
                    return None
                if photo and current["photo_count"] <= before["photo_count"]:
                    raise DriveError("聊天记录未显示新的图片气泡")
                return current

            return self.wait("本轮真实问策回复", completed)

    def close(self):
        with self.aui() as ws:
            state = self.debug_state()
            if self.document(ws, COUNSEL):
                if self.latest(self.chat_doc(ws))["busy"]:
                    raise DriveError("问策正在回复，请等本轮完成")
                self.key("ESCAPE")
            elif not self.landed(state):
                raise DriveError("请先关闭其它 Minecraft 界面")
            self.wait("问策关闭且沙盘可操作", lambda: self.landed(self.debug_state())
                      and not self.document(ws, COUNSEL))

    def gui_point(self, x, y):
        state = self.debug_state()
        if not self.landed(state):
            raise DriveError("当前沙盘未准备好接收世界点击")
        screen = state["screen"]
        if not (0 <= x < screen["width"] and 0 <= y < screen["height"]):
            raise DriveError(f"GUI 坐标超出当前 {screen['width']}×{screen['height']} 视口")
        return screen

    def point(self, x, y, world_x, world_z):
        self.close()
        screen = self.gui_point(x, y)
        if screen.get("mouseGrabbed"):
            raise DriveError("请先把视角切到能自由移动光标的俯瞰段")
        aim = self.client_probe("worldbox view aim status", "[worldbox] 瞄准态 ")
        if not aim.startswith(("active=off ", "active=false ")):
            raise DriveError("请先退出上帝能力瞄准")
        if self.status()["phase"] != "RUNNING":
            raise DriveError("请先进入正在进行的对局")
        placement = self.client_probe("worldbox view place info", "[worldbox] 放置 ")
        if not placement.startswith("选点=否 预览=否 "):
            raise DriveError("请先退出放置或选址模式")
        with self.aui() as ws:
            for selector in ("#status", "#ctl", "#god", "#eventlog", "#selpanel"):
                doc = self.document(ws, selector)
                if doc:
                    bounds = doc.call("getBoxModel", nodeId=doc.require(selector))["border"]
                    left, top = bounds["x"], bounds["y"]
                    if left <= x < left + bounds["width"] and top <= y < top + bounds["height"]:
                        raise DriveError(f"点击点落在 {selector} 控件内，请选无遮挡的地块")

            def selection():
                doc = self.document(ws, "#selpanel")
                return doc.text(doc.query("#sel-title")) if doc else ""

            expected = f"{world_x}, {world_z}"
            if selection() == expected:
                raise DriveError("该地块已经选中，再点会取消，请先点击别处")
            self.gui_point(x, y)
            # 此入口投递 GUI 左键短按，由游戏的点击、HUD 命中和地块射线自行处理。
            receipt = self.client_probe(f"worldbox view aim tap 0 {x} {y}", "[worldbox] 瞄准态 短按 ")
            if receipt != f"button=0 点={x},{y} 被接管=true":
                raise DriveError(f"沙盘未接管短按：{receipt}")
            self.wait(f"地块面板显示 {expected}", lambda: self.debug_state() and selection() == expected)
        self.open()
        return {"gui": [x, y], "world": [world_x, world_z]}

    def photo(self, message, x=None, y=None):
        self.open()
        with self.aui() as ws, self.fresh_log() as read_lines:
            doc = self.chat_doc(ws)
            if self.latest(doc)["busy"] or doc.query(ATTACHMENT):
                raise DriveError("请先等回复结束并清空未发送的照片草稿")
            doc.click("#ya-photo")
            self.wait("进入取景并画出取景框", lambda: self.landed(self.debug_state())
                      and not self.document(ws, COUNSEL) and VIEWFINDER in read_lines())
            screen = self.debug_state()["screen"]
            if x is None:
                x, y = screen["width"] // 2, screen["height"] // 2
            self.gui_point(x, y)
            receipt = self.request("/api/input/tap", {"x": x, "y": y})
            if receipt.get("mode") != "hook":
                raise DriveError(f"快门没有被拍照模式接管：{receipt}")

            def captured():
                self.debug_state()
                current = self.document(ws, COUNSEL)
                return current and current.query(ATTACHMENT)

            self.wait("实拍照片进入问策草稿", captured)
        return {"shutter_gui": [x, y], "chat": self.send(message, photo=True)}

    def clock(self, doc):
        if not self.landed(self.debug_state()):
            raise DriveError("等待期间问策或其它界面被打开，已停止计时")
        day_node = doc.require("#day")
        hour_node = doc.require("#countdown")
        day = doc.text(day_node)
        hour = doc.text(hour_node)
        # 跨日可能发生在两次 DOM 读取之间，重新读取边界样本。
        if day != doc.text(day_node):
            return None
        if not day.isdecimal() or not re.fullmatch(r"(?:[01][0-9]|2[0-3]):00", hour):
            raise DriveError(f"没有读到单人试玩时钟：第 {day} 天 {hour}")
        return int(day), int(hour[:2])

    def ten_days(self, timeout):
        before = self.status()
        if before["phase"] != "RUNNING" or "sim_day" not in before:
            raise DriveError("请先进入正在进行、已有城市的单人试玩")
        self.open()
        self.close()
        with self.aui() as ws:
            doc = self.wait("沙盘状态栏", lambda: self.document(ws, "#status #countdown"))
            start = self.wait("试玩时钟", lambda: self.clock(doc))
            target = (start[0] + DAYS, start[1])
            deadline = time.monotonic() + timeout
            current = start
            while current < target:
                current = self.clock(doc) or current
                if current < start:
                    raise DriveError(f"试玩时钟倒退：{start} → {current}")
                if current >= target:
                    break
                remaining = deadline - time.monotonic()
                if remaining <= 0:
                    raise DriveError(f"试玩时钟未到 {target}（日、时），最后读数 {current}。请检查是否暂停或结束。")
                time.sleep(min(0.5, remaining))
        self.open()
        after = self.status()
        if after.get("sim_day", -1) < target[0]:
            raise DriveError(f"服务端没有确认模拟已到第 {target[0]} 天")
        with self.aui() as ws:
            chat = self.latest(self.chat_doc(ws))
        return {"start_day_hour": start, "end_day_hour": current, "before": before, "after": after, "chat": chat}


def single_line(value):
    value = value.strip()
    if not value or any(ord(char) < 32 for char in value):
        raise argparse.ArgumentTypeError("请输入一行非空问策文字")
    return value


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", required=True, type=port_number, help="隔离客户端的 mcadb 端口")
    parser.add_argument("--aui-port", required=True, type=port_number, help="同一实例的 Apricity 调试端口")
    parser.add_argument("--run-dir", required=True, type=Path, help="本工作树内该实例的绝对运行目录")
    parser.add_argument("--world", required=True, help="已进的确切 _debug_ 世界名")
    parser.add_argument("--timeout", type=timeout_seconds, default=120, help="单步超时秒数")
    parser.add_argument("--log-encoding", choices=("auto", "utf-8", "gbk"), default="auto")
    commands = parser.add_subparsers(dest="action", required=True)
    commands.add_parser("status", help="回读沙盘阶段、居民和城市")
    commands.add_parser("latest", help="打开问策并读当前最新聊天")
    send = commands.add_parser("send", help="逐句发送，每句等回复完成")
    send.add_argument("text", type=single_line, nargs="+")
    wait = commands.add_parser("wait-ten", help="关问策，按试玩时钟走十天，再打开")
    wait.add_argument("--wait-timeout", type=timeout_seconds, default=420, help="等待十天的总超时秒数")
    point = commands.add_parser("point", help="按 GUI 坐标点地，确认世界坐标，再发送一句")
    point.add_argument("--gui", nargs=2, required=True, type=int, metavar=("X", "Y"))
    point.add_argument("--at", nargs=2, required=True, type=int, metavar=("X", "Z"))
    point.add_argument("text", type=single_line)
    photo = commands.add_parser("photo", help="实拍一张，随文字一起发送")
    photo.add_argument("--gui", nargs=2, type=int, metavar=("X", "Y"), help="取景 GUI 点，默认视口中央")
    photo.add_argument("text", type=single_line)
    args = parser.parse_args()
    if not DEBUG_WORLD.fullmatch(args.world):
        parser.error("--world 必须是完整的 _debug_ 测试世界名")
    if args.port == args.aui_port:
        parser.error("mcadb 与 Apricity 端口必须不同")
    if not args.run_dir.is_absolute() or not args.run_dir.resolve().is_relative_to(PROJECT):
        parser.error("--run-dir 必须是本工作树内的绝对路径")
    world_dir = (args.run_dir / "saves" / args.world).resolve()
    if not world_dir.is_relative_to(args.run_dir.resolve()) or not world_dir.is_dir():
        parser.error("指定运行目录内没有同名的隔离测试世界目录")

    def emit(value):
        print(json.dumps(value, ensure_ascii=False), flush=True)

    driver = CivicDriver(args)
    try:
        driver.verify_instance()
        if args.action == "status":
            emit(driver.status())
        elif args.action == "latest":
            driver.open()
            with driver.aui() as ws:
                emit(driver.latest(driver.chat_doc(ws)))
        elif args.action == "send":
            driver.open()
            for message in args.text:
                emit(driver.send(message))
        elif args.action == "wait-ten":
            emit(driver.ten_days(args.wait_timeout))
        elif args.action == "point":
            selected = driver.point(*args.gui, *args.at)
            emit({"selected": selected, "chat": driver.send(args.text)})
        else:
            emit(driver.photo(args.text, *(args.gui or (None, None))))
    except (OSError, ValueError, RuntimeError) as exc:
        print(f"实机验收停止：{exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
