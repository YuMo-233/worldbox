#!/usr/bin/env python3
"""在已落地的隔离试玩中顺序重放 JSON 步骤，逐步保存真实观察。

--steps 文件示例：
[{"say": "现在城里有多少粮？"}, {"city": null}, {"click": "#ya-trial-open"},
 {"click": "#wb-do-research", "reveal": true, "expect": "待确认"}, {"click": "#ya-plan"},
 {"click": "#ya-detail-cancel", "expect": "已撤回"},
 {"click": "#ya-detail-close"}, {"city": 1}]
say 等本轮回复。重复答应可用 allow_silent 记录新输入和可能为空的回复。
open 打开真实 V 键问策。click 点一次节点，expect 可指定当前状态或新回执包含的文字。
手动办事按钮可加 "reveal": true。按钮中心被面板裁切时，用实例内 TAB 导航，实测可点后再点击。
open、observe、say、click 支持 check，例如 {"panel": "manual", "office_city": 2}，
也可检查 trial_open_visible、plan_visible 和 model（missing、integration、qualified）。
say 可用 trace 断言同一轮的来源与结果，例如 {"FunctionGemma": "query", "Qwen": "answer"}。
city 读服务端城市数据，null 表示全部。{"observe": true} 读当前界面。
observe 也可带 expect，等待状态区域包含指定的文字。
point 接收 [GUI横, GUI纵, 世界X, 世界Z]，只在真实点击得到匹配标点后继续。
--export-steps 场景 --output 路径 离线导出 UTF-8 JSON，不连接游戏。
ordinary 使用普通沙盘，no-model 使用缺模型的试玩，integration 使用开发联测试玩。
integration 需要开启 worldbox.trialLife.validateModel，并在问策前选中本国城。
有两座本国城时，可在手动页用 #wb-next 和 check.office_city 核对切城，再用派工按钮和 expect 核对回执。
实际确认步骤可用 #ya-detail-exec 和 expect: "命令已受理"。city 可用 policy 指定预期城策。
hold、withdraw、research 需先在试玩里选中本国城。mine、settle 需保持实测点位的镜头。
research、mine、settle 导出的最后一步打开详情，供玩家核对后决定是否执行。
"""

import argparse
from datetime import datetime, timezone
import json
from math import isfinite
import os
from pathlib import Path
import re
import sys
from uuid import uuid4

sys.dont_write_bytecode = True
from civic_playcheck import ATTACHMENT, CivicDriver
from counsel_playcheck import DEBUG_WORLD, PROJECT, DriveError, port_number, timeout_seconds


CHAT = "#wb-side"
MANUAL = "#wb-trial-orders"
OFFICE_SCREEN = "TrialOfficeScreen"
OFFICE_BUTTON = re.compile(r"#wb-(?:previous|next|return|do-[a-z0-9_-]+)")
BOX_FIELDS = ("x", "y", "width", "height")
DETAIL = ".ya-detail-panel"
PLAN = "#ya-plan"
CHAT_STATUS = ("#ya-status", "#ya-trial-status", "#ya-plan-summary", "#ya-plan-state")
MANUAL_STATUS = ("#wb-office-status", "#wb-office-city", "#wb-office-point")
DETAIL_STATUS = ("#ya-detail-summary", "#ya-detail-status")
DETAIL_TEXT = ("#ya-detail-risk", "#ya-detail-chain", "#ya-detail-hint")
WAITING_RECEIPT = ("已确认，等待", "已下令，等待回执", "军师正在想", "等待服务器回执", "等待回执")
MODEL_STATUS = {
    "missing": ("试玩模型未安装", "试玩模型引擎未安装"),
    "integration": ("试玩模型可用（开发联测）",),
    "qualified": ("试玩模型可用",),
}
OFFICE_CITY = re.compile(r"(?P<name>.+?)\s+#(?P<id>[1-9][0-9]*)\s+·\s+[0-9]+\s+人$")
CITY_SELECTORS = ("#wb-previous", "#wb-next")
SMOKE_SCENARIOS = ("ordinary", "no-model", "integration")
SCENARIO_ORDERS = {
    "hold": "把这座城改成守城吧。",
    "withdraw": "把这座城的发展重点改成科研",
    "research": "把这座城的发展重点改成科研",
    "mine": "在这里建矿场",
    "settle": "在这里建一座分城",
}
CLICK_NODE = re.compile(r"#(?:ya-trial-open|ya-plan|ya-detail-(?:exec|cancel|close)|wb-(?:previous|next|return|do-[a-z0-9_-]+))")
TRACE = re.compile(r"(?:^|: )\[trial-talk\] turn=([0-9a-f]{1,16}) source=(FunctionGemma|Qwen|game) "
                   r"result=([a-zA-Z0-9_-]{1,64})[ \t\r]*$", re.MULTILINE)
CITY_VALUES = re.compile(
    r" 粮(?P<food>-?\d+) 幸福(?P<happiness>-?\d+) 科技(?P<tech>-?\d+)"
    r" 兵(?P<troops>-?\d+) 墙(?P<walls>-?\d+) 策(?P<policy>.+)$"
)
SECRET_LABEL = re.compile(r"(?i)\b(?:authorization|api[-_ ]?key|[a-z0-9_-]*token|password|secret)\b[\s\x27\x22]*[:=]|\bbearer\s+|\bsk-[a-z0-9_-]{12,}")
ENCODED_IMAGE = re.compile(r"(?i)data\s*:\s*image/|[a-z0-9+/_-]{256,}={0,2}")


def single_line(value):
    return (isinstance(value, str) and bool(value) and value == value.strip()
            and value.isprintable())


def read_steps(path):
    return validate_steps(json.loads(path.read_text(encoding="utf-8-sig")))


def valid_point(point):
    return (isinstance(point, list) and len(point) == 4
            and all(type(value) is int for value in point) and min(point[:2]) >= 0)


def city_number(value):
    return type(value) is int and value > 0


def valid_check(check):
    if not isinstance(check, dict):
        return False
    for key, value in check.items():
        if key == "panel" and value in ("manual", "detail", "chat"):
            continue
        if key in ("trial_open_visible", "plan_visible", "detail_can_confirm", "detail_can_cancel") and type(value) is bool:
            continue
        if key == "office_city" and city_number(value):
            continue
        if key == "model" and isinstance(value, str) and value in MODEL_STATUS:
            continue
        return False
    return True


def valid_trace(trace):
    return (isinstance(trace, dict) and all(
        source in ("FunctionGemma", "Qwen", "game") and isinstance(result, str)
        and re.fullmatch(r"[a-zA-Z0-9_-]{1,64}", result) for source, result in trace.items()))


def valid_click(step):
    selector = step["click"]
    if not isinstance(selector, str) or not CLICK_NODE.fullmatch(selector):
        return False
    return ("reveal" not in step
            or type(step["reveal"]) is bool and OFFICE_BUTTON.fullmatch(selector) is not None)


def validate_steps(steps):
    if not isinstance(steps, list) or not steps:
        raise DriveError("步骤必须是非空 JSON 数组")
    for index, step in enumerate(steps, 1):
        if isinstance(step, dict):
            ui_keys = {"expect", "check"}
            ui_ok = single_line(step.get("expect", "可见")) and valid_check(step.get("check", {}))
            keys = set(step)
            if ui_ok:
                if (keys - ui_keys - {"allow_silent", "trace"} == {"say"} and single_line(step["say"])
                        and type(step.get("allow_silent", False)) is bool and valid_trace(step.get("trace", {}))):
                    continue
                if keys - ui_keys - {"reveal"} == {"click"} and valid_click(step):
                    continue
                if any(keys - ui_keys == {action} and step[action] is True for action in ("open", "observe")):
                    continue
            if keys == {"point"} and valid_point(step["point"]):
                continue
            if (keys == {"city"} and (step["city"] is None or city_number(step["city"]))
                    or keys == {"city", "policy"} and city_number(step["city"]) and single_line(step["policy"])):
                continue
        raise DriveError(f"第 {index} 步格式不对，请检查操作和断言字段")
    return steps


def export_steps(scenario, words, point, silent_turns=()):
    if (scenario == "original") != bool(words):
        raise DriveError("original 场景必须通过 --say 提供原话，其他场景使用预设原话")
    if any(not 1 <= turn <= len(words) for turn in silent_turns):
        raise DriveError("--allow-silent-turn 必须是 original 场景中从 1 开始的原话序号")
    if (scenario in ("mine", "settle")) != (point is not None):
        raise DriveError("mine 和 settle 场景必须通过 --point 提供当前镜头实测的 GUI 和世界坐标")
    if scenario in SMOKE_SCENARIOS:
        return validate_steps(smoke_steps(scenario))
    steps = [{"city": None}]
    if point is not None:
        steps.append({"point": point})
    if scenario == "original":
        for turn, message in enumerate(words, 1):
            step = {"say": message}
            if turn in silent_turns:
                step["allow_silent"] = True
            steps.append(step)
    else:
        steps.append({"say": SCENARIO_ORDERS[scenario]})
    steps.append({"city": None})
    if scenario == "hold":
        steps.extend(({"say": "好。"}, {"city": None},
                      {"say": "好。", "allow_silent": True}, {"city": None}))
    if scenario == "withdraw":
        steps.extend(({"say": "撤回"}, {"city": None}))
    if scenario in ("research", "mine", "settle"):
        steps.append({"click": PLAN})
    return validate_steps(steps)


def smoke_steps(scenario):
    steps = [{"city": None}, {"open": True, "check": {"panel": "chat"}}]
    if scenario == "ordinary":
        steps[-1]["check"]["trial_open_visible"] = False
    elif scenario == "no-model":
        steps[-1]["check"].update(trial_open_visible=True, model="missing", plan_visible=False)
        steps.extend(({"say": SCENARIO_ORDERS["research"], "expect": "未下令", "check": {"plan_visible": False}},
                      {"click": "#ya-trial-open", "check": {"model": "missing"}},
                      {"click": "#wb-do-research", "reveal": True, "check": {"plan_visible": True}},
                      {"click": PLAN, "expect": "优先科研", "check": {"detail_can_confirm": True}},
                      {"click": "#ya-detail-cancel", "expect": "已撤回",
                       "check": {"detail_can_confirm": False, "detail_can_cancel": False}},
                      {"click": "#ya-detail-close", "expect": "已取消", "check": {"plan_visible": True}},
                      {"city": None}))
    else:
        steps[-1]["check"].update(trial_open_visible=True, model="integration", plan_visible=False)
        steps.extend(({"say": "现在城里有多少粮？", "trace": {"FunctionGemma": "query", "Qwen": "answer"},
                       "check": {"plan_visible": False}}, {"city": None}))
    return steps


def ui_matches(view, expect, check):
    if view is None or any(view.get(key) != value for key, value in check.items()):
        return False
    if expect is None:
        return True
    texts = (*view["status"].values(), view.get("chat", {}).get("reply", ""),
             view.get("last_assistant", ""), *view.get("detail", {}).values())
    return any(expect in text for text in texts)


def read_box(doc, node, key):
    rect = doc.call("getBoxModel", nodeId=node).get(key) or {}
    values = {name: rect.get(name) for name in BOX_FIELDS}
    if not all(type(value) in (float, int) and isfinite(value) for value in values.values()):
        raise DriveError("Apricity 未返回可核对的按钮或面板坐标")
    if values["width"] <= 0 or values["height"] <= 0:
        raise DriveError("按钮或面板没有可见面积")
    return values


def contains_button_center(viewport, button):
    return all(viewport[axis] < button[axis] + button[extent] / 2 < viewport[axis] + viewport[extent]
               for axis, extent in (("x", "width"), ("y", "height")))


def redact(value, secrets):
    if isinstance(value, dict):
        return {key: redact(item, secrets) for key, item in value.items()}
    if isinstance(value, list):
        return [redact(item, secrets) for item in value]
    if not isinstance(value, str):
        return value
    if ENCODED_IMAGE.search(value) or SECRET_LABEL.search(value):
        return "[已省略可能包含凭据或编码图片的文本]"
    for secret in secrets:
        value = value.replace(secret, "[已省略凭据]")
    return value


class Evidence:
    def __init__(self, path, secrets):
        self.path = path
        self.secrets = secrets

    def record(self, kind, **fields):
        record = redact({"event": kind, "utc": datetime.now(timezone.utc).isoformat(), **fields}, self.secrets)
        with self.path.open("a", encoding="utf-8", newline="\n") as handle:
            handle.write(json.dumps(record, ensure_ascii=False) + "\n")


class OrdersDriver(CivicDriver):
    def debug_state(self):
        # AUI 的 DOM 点击不经过 CivicDriver.request 的写入校验。
        health = self.request("/api/health")
        if not self.instance or health.get("port") != self.port or health.get("instance") != self.instance:
            raise DriveError("mcadb 实例已更换，已停止")
        return super().debug_state()

    @staticmethod
    def visible(doc, selector):
        node = doc.query(selector)
        if not node:
            return None
        border = doc.call("getBoxModel", nodeId=node).get("border") or {}
        return node if border.get("width", 0) > 0 and border.get("height", 0) > 0 else None

    def send_order(self, message, allow_silent):
        with self.aui() as ws:
            doc = self.chat_doc(ws)
            before = self.latest(doc)
            if before["busy"]:
                raise DriveError("上一轮问策仍在进行")
            if doc.query(ATTACHMENT):
                raise DriveError("请先在问策面板清空图片草稿")
            doc.fill("#ya-input", message)
            self.debug_state()
            doc.click("#ya-send")

            def completed():
                try:
                    current = self.latest(self.chat_doc(ws))
                except RuntimeError as error:
                    if "Node is detached" in str(error):
                        return None
                    raise
                new_turn = current["sent_count"] > before["sent_count"] or current["prompt"] != before["prompt"]
                self.last_ui = {"panel": "chat", "chat": current}
                if current["error"] and not current["busy"] and (new_turn or current["error"] != before["error"]):
                    raise DriveError(current["error"])
                if (current["prompt"] != message or not new_turn
                        or current["busy"] or current["status"].startswith(WAITING_RECEIPT)):
                    return None
                return current if current["reply"] or allow_silent else None

            return self.wait("本轮玩家消息和问策回执", completed)

    def observe(self, ws):
        state = self.debug_state()
        result = {"screen": self.screen(state), "panel": None, "status": {}}
        for root, name, status_nodes in ((MANUAL, "manual", MANUAL_STATUS), (DETAIL, "detail", DETAIL_STATUS),
                                         (CHAT, "chat", CHAT_STATUS)):
            doc = self.document(ws, root)
            if not doc or not self.visible(doc, root):
                continue
            result["panel"] = name
            for selector in status_nodes:
                node = self.visible(doc, selector)
                if node:
                    result["status"][selector] = doc.text(node)
            if name == "chat":
                turn = self.latest(doc)
                result["chat"] = {key: turn[key] for key in ("prompt", "reply", "status", "busy", "sent_count")}
                assistants = doc.call("queryAll", selector="#ya-log .ya-row.ya-other").get("nodeIds", [])
                result["assistant_count"] = len(assistants)
                result["last_assistant"] = doc.text(assistants[-1]) if assistants else ""
                result["trial_open_visible"] = bool(self.visible(doc, "#ya-trial-open"))
                scope = self.visible(doc, "#wb-scope")
                if scope:
                    result["scope"] = doc.text(scope)
                result["plan_visible"] = bool(self.visible(doc, PLAN))
                if self.visible(doc, "#wb-city-stock"):
                    result["selected_city_stock"] = {
                        resource: doc.text(doc.query(f"#wb-stock-value-{resource}"))
                        for resource in ("wood", "stone", "coal", "iron", "diamond")
                    }
            if name == "detail":
                result["detail"] = {selector: doc.text(node) for selector in DETAIL_TEXT
                                    if (node := self.visible(doc, selector))}
                result["detail_can_confirm"] = self.enabled(doc, self.visible(doc, "#ya-detail-exec"))
                result["detail_can_cancel"] = self.enabled(doc, self.visible(doc, "#ya-detail-cancel"))
            if name == "manual":
                city = OFFICE_CITY.search(result["status"].get("#wb-office-city", ""))
                if city:
                    result["office_city"] = int(city["id"])
                    result["office_city_name"] = city["name"]
                result["city_navigation"] = {selector: self.enabled(doc, self.visible(doc, selector))
                                             for selector in CITY_SELECTORS}
            model_text = result["status"].get("#ya-trial-status", result["status"].get("#wb-office-status", ""))
            result["model_status"] = model_text.partition(" · ")[0]
            for model, labels in MODEL_STATUS.items():
                if result["model_status"] in labels:
                    result["model"] = model
                    break
            break
        return result

    def read_ui(self, ws):
        try:
            self.last_ui = self.observe(ws)
            return self.last_ui
        except RuntimeError as error:
            if "Node is detached" in str(error):
                return None  # 界面重绘时只重试回读。
            raise

    @staticmethod
    def enabled(doc, node):
        if not node:
            return False
        attrs = doc.attributes(node)
        return ("disabled" not in attrs and attrs.get("aria-disabled") != "true"
                and "wb-btn-off" not in attrs.get("class", "").split())

    def office_click_target(self, doc, selector, reveal, measurements):
        def measure(read_focus=False):
            panel = doc.require(MANUAL)
            target = doc.require(selector)
            if not self.enabled(doc, target):
                raise DriveError(f"当前节点不可用 {selector}")
            viewport = read_box(doc, panel, "padding")
            button = read_box(doc, target, "border")
            observation = {"viewport": viewport, "button": button,
                           "center_visible": contains_button_center(viewport, button)}
            if read_focus:
                focus = doc.query(f"{MANUAL} button:focus")
                observation["focus"] = doc.attributes(focus).get("id") if focus else None
            if not measurements or measurements[-1] != observation:
                measurements.append(observation)
            return target, observation

        node, current = measure()
        if current["center_visible"]:
            return node
        if not reveal:
            raise DriveError(f"{selector} 被办事面板裁切，可在此步骤启用 reveal")

        node, current = measure(read_focus=True)
        visited = set()
        while not current["center_visible"]:
            focused = current["focus"]
            if f"#{focused}" == selector:
                def revealed():
                    target, geometry = measure(read_focus=True)
                    if geometry["focus"] != focused:
                        raise DriveError("目标按钮失去焦点，停止点击")
                    return target if geometry["center_visible"] else None

                return self.wait("目标按钮滚入办事面板", revealed)
            if focused in visited:
                raise DriveError(f"TAB 已回到先前焦点，{selector} 仍在面板外")
            visited.add(focused)
            if self.screen(self.debug_state()) != OFFICE_SCREEN:
                raise DriveError("办事页已关闭，停止发送 TAB")
            self.key("TAB")

            def advanced():
                measured = measure(read_focus=True)
                if measured[1]["center_visible"] or measured[1]["focus"] != focused:
                    return measured
                return None

            node, current = self.wait("办事页 TAB 改变焦点或使目标可点", advanced)
        return node

    def click_order(self, ws, selector, reveal=False):
        before = self.wait("点击前的界面读数", lambda: self.read_ui(ws))
        if before.get("chat", {}).get("busy"):
            raise DriveError("问策仍在回复，已停止点击")
        if (selector in CITY_SELECTORS or selector.startswith("#wb-do-")) and before.get("office_city") is None:
            raise DriveError("手动办事页没有可核对的出发城")
        if selector.startswith("#wb-do-") and not hasattr(self, "office_baseline"):
            raise DriveError("请先在本次重放中打开手动办事页，以记录操作前的问策回执")
        doc = self.document(ws, selector)
        if before["panel"] == "manual" and OFFICE_BUTTON.fullmatch(selector) and doc:
            before["office_click"] = self.last_click_measurements = []
            node = self.office_click_target(doc, selector, reveal, self.last_click_measurements)
        else:
            node = self.visible(doc, selector) if doc else None
        if not node:
            raise DriveError(f"当前界面找不到可见节点 {selector}")
        if not self.enabled(doc, node):
            raise DriveError(f"当前节点不可用 {selector}")
        if selector == "#ya-trial-open":
            self.office_baseline = (before.get("assistant_count"), before.get("last_assistant"))
        state = self.debug_state()
        if before["panel"] == "manual" and self.screen(state) != OFFICE_SCREEN:
            raise DriveError("办事页已关闭，停止点击")
        doc.call("click", nodeId=node)
        return before

    def read_click(self, ws, selector, before, expect, check=None):
        current = self.read_ui(ws)
        if not ui_matches(current, expect, check or {}) or not current["panel"] or current.get("chat", {}).get("busy"):
            return None
        if selector.startswith("#wb-do-"):
            receipt = current.get("last_assistant", "")
            received = (current.get("assistant_count"), receipt)
            if current["panel"] != "chat" or received == getattr(self, "office_baseline", None):
                return None
            heading = "【实况】手动办事 · " + before["office_city_name"]
            # AUI 可能合并文字行，仍需识别完整城名后的分隔符。
            from_city = receipt.startswith((heading + " · ", heading + "\n"))
            if from_city and (expect is None or expect in receipt):
                return current
            return None
        if selector in CITY_SELECTORS:
            city = current.get("office_city")
            return current if current["panel"] == "manual" and city and city != before.get("office_city") else None
        target = CLICK_DESTINATION.get(selector)
        if target is not None:
            return current if current["panel"] == target else None
        # 仅由点击触发的卡片状态才能作为确认或撤回证据。
        status = (current["status"].get("#ya-detail-status") or current["status"].get("#ya-plan-state") or "")
        status = status.removeprefix("当前状态：").partition("\n")[0].strip()
        previous = {text.removeprefix("当前状态：") for text in before["status"].values()}
        if (not status or status in previous or status in ("已确认", "正在确认", "待确认")
                or status.startswith(WAITING_RECEIPT)):
            return None
        return current if expect is None or expect in status else None

    def click_and_read(self, selector, expect, check=None, reveal=False):
        if selector == "#ya-trial-open":
            self.open()
        with self.aui() as ws:
            before = self.click_order(ws, selector, reveal)
            after = self.wait("点击后界面或操作状态更新",
                              lambda: self.read_click(ws, selector, before, expect, check))
        return {"before": before, "after": after}

    def read_cities(self, city_id, policy=None):
        state = self.status()
        cities = []
        for city in state["cities"]:
            if city_id is not None and city["id"] != city_id:
                continue
            values = CITY_VALUES.search(city["summary"])
            if not values:
                raise DriveError(f"城 #{city['id']} 的当前服务端读数格式有变")
            facts = {key: value if key == "policy" else int(value)
                     for key, value in values.groupdict().items()}
            cities.append({**city, **facts})
        if city_id is not None and not cities:
            raise DriveError(f"服务端没有城市 #{city_id}")
        if policy is not None and cities[0]["policy"] != policy:
            raise DriveError(f"城市 #{city_id} 当前城策为 {cities[0]['policy']}，预期 {policy}")
        return {"source": "worldbox sim city list", "phase": state["phase"], "day": state.get("sim_day"),
                "city_count": state.get("city_count", 0), "requested_city": city_id, "cities": cities}

    def observe_ui(self, expect=None, check=None, turn=None):
        with self.aui() as ws:
            def observed():
                current = self.read_ui(ws)
                if turn is not None and current is not None:
                    chat = current.get("chat", {})
                    if (chat.get("sent_count") != turn["sent_count"] or chat.get("prompt") != turn["prompt"]
                            or chat.get("busy") or (expect is not None and all(
                                expect not in chat.get(key, "") for key in ("reply", "status")))):
                        return None
                if ui_matches(current, expect, check or {}):
                    return current
                return None

            return self.wait("当前界面读数", observed)

    def replay_step(self, step):
        expect, check = step.get("expect"), step.get("check")
        if "say" in step:
            self.open()
            turn = self.send_order(step["say"], step.get("allow_silent", False))
            return {"prompt": turn["prompt"], "reply": turn["reply"], "chat_status": turn["status"],
                    "ui": self.observe_ui(expect, check, turn)}
        if "point" in step:
            x, y, world_x, world_z = step["point"]
            marked = self.point(x, y, world_x, world_z)
            scopes = {f"选地 {world_x}, {world_z}", f"Site {world_x}, {world_z}"}
            with self.aui() as ws:
                def marked_in_chat():
                    current = self.read_ui(ws)
                    return current if current and current.get("scope") in scopes else None

                ui = self.wait("问策显示刚刚实点的地块", marked_in_chat)
            return {**marked, "ui": ui}
        if "click" in step:
            return self.click_and_read(step["click"], expect, check, step.get("reveal", False))
        if "city" in step:
            return self.read_cities(step["city"], step.get("policy"))
        if "open" in step:
            self.open()
            check = {"panel": "chat", **(check or {})}
        return self.observe_ui(expect, check)


CLICK_DESTINATION = {"#ya-trial-open": "manual", PLAN: "detail", "#ya-detail-close": "chat", "#wb-return": "chat"}


def client_traces(log_text):
    return [{"turn": turn, "source": source, "result": outcome}
            for turn, source, outcome in TRACE.findall(log_text)]


def matching_turn(traces, expected):
    observed = {}
    for trace in traces:
        observed.setdefault(trace["turn"], set()).add((trace["source"], trace["result"]))
    required = set(expected.items())
    candidates = [turn for turn, results in observed.items() if required.issubset(results)]
    return candidates[0] if len(candidates) == 1 else None


def replay(driver, evidence, steps):
    evidence.record("start", world=driver.world_name, port=driver.port, aui_port=driver.aui_port,
                    step_count=len(steps))
    for index, step in enumerate(steps, 1):
        evidence.record("step_started", index=index, input=step)
        driver.last_ui = None
        driver.last_click_measurements = None
        result = None
        traces = []
        matched = None
        try:
            with driver.fresh_log() as read_lines:
                try:
                    result = driver.replay_step(step)
                    if expected := step.get("trace"):
                        matched = driver.wait("同一轮的客户端来源与结果（需启用验收日志）",
                                              lambda: matching_turn(client_traces(read_lines()), expected))
                finally:
                    traces = client_traces(read_lines())
        except (OSError, ValueError, RuntimeError, KeyboardInterrupt) as error:
            evidence.record("step_stopped", index=index, error_type=type(error).__name__,
                            observation=result, last_ui=driver.last_ui, client_traces=traces,
                            office_click=driver.last_click_measurements)
            raise
        evidence.record("step_observed", index=index, observation=result, client_traces=traces, trace_turn=matched)
    evidence.record("complete", steps_observed=len(steps))


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--steps", type=Path, help="重放已有 UTF-8 JSON 步骤文件")
    mode.add_argument("--export-steps", choices=("original", *SCENARIO_ORDERS, *SMOKE_SCENARIOS),
                      help="离线导出指定场景")
    parser.add_argument("--output", type=Path, help="导出至新的 UTF-8 JSON 文件")
    parser.add_argument("--say", action="append", default=[], help="为 original 提供原话，多轮可重复")
    parser.add_argument("--allow-silent-turn", action="append", type=int, default=[],
                        help="original 中允许无回复的原话序号，从 1 开始，多轮可重复")
    parser.add_argument("--point", type=int, nargs=4, metavar=("GUI_X", "GUI_Y", "WORLD_X", "WORLD_Z"),
                        help="为 mine/settle 提供当前镜头的 GUI 像素和实测世界坐标")
    parser.add_argument("--port", type=port_number, help="目标隔离客户端的 mcadb 端口")
    parser.add_argument("--aui-port", type=port_number, help="同一客户端的 Apricity 调试端口")
    parser.add_argument("--run-dir", type=Path, help="本工作树内已启动实例的绝对运行目录")
    parser.add_argument("--world", help="已落地的 _debug_ 测试世界全名")
    parser.add_argument("--evidence-dir", type=Path, help="保存临时 JSONL 观察记录的目录")
    parser.add_argument("--timeout", type=timeout_seconds, default=120, help="每次等待的超时秒数")
    parser.add_argument("--log-encoding", choices=("auto", "utf-8", "gbk"), default="auto")
    args = parser.parse_args(argv)
    live_options = (args.port, args.aui_port, args.run_dir, args.world, args.evidence_dir)
    secrets = {value for name, value in os.environ.items()
               if re.search(r"(?:TOKEN|KEY|SECRET|PASSWORD)", name, re.I) and len(value) >= 6}
    if args.export_steps:
        if not args.output or any(option is not None for option in live_options):
            parser.error("导出需要 --output，不接受重放实例参数")
        try:
            steps = export_steps(args.export_steps, args.say, args.point, args.allow_silent_turn)
            if any(redact(word, secrets) != word for word in args.say):
                raise DriveError("输入包含可能的凭据或图片数据")
            with args.output.open("x", encoding="utf-8", newline="\n") as handle:
                json.dump(steps, handle, ensure_ascii=False, indent=2)
                handle.write("\n")
        except DriveError as error:
            parser.error(str(error))
        except OSError:
            parser.error("无法创建导出文件，请检查目标路径、目录权限和同名文件")
        return 0
    if args.output or args.say or args.point is not None or args.allow_silent_turn:
        parser.error("--output、--say、--point 和 --allow-silent-turn 只用于导出步骤")
    if any(option is None for option in live_options):
        parser.error("重放需要 --port、--aui-port、--run-dir、--world 和 --evidence-dir")
    if not DEBUG_WORLD.fullmatch(args.world) or args.port == args.aui_port:
        parser.error("请指定确切的 _debug_ 世界名和两个不同端口")
    run_dir = args.run_dir.resolve()
    if not args.run_dir.is_absolute() or not run_dir.is_relative_to(PROJECT):
        parser.error("--run-dir 必须是本工作树内的绝对路径")
    world_dir = (run_dir / "saves" / args.world).resolve()
    if not world_dir.is_relative_to(run_dir) or not world_dir.is_dir():
        parser.error("指定运行目录内没有同名的隔离测试世界目录")

    try:
        steps = read_steps(args.steps)
        settings = json.loads((run_dir / "apricity" / "debug.json").read_text(encoding="utf-8-sig"))
        aui_token = settings.get("token")
        secrets.update(value for value in (aui_token, os.environ.get("MCADB_TOKEN")) if value)
        if any(redact(step.get("say", ""), secrets) != step.get("say", "") for step in steps):
            raise DriveError("输入包含本机凭据，已停止")
        driver = OrdersDriver(args)
        driver.verify_instance()
        args.evidence_dir.mkdir(parents=True, exist_ok=True)
        path = (args.evidence_dir / f"trial-orders-{uuid4().hex}.jsonl").resolve()
        path.touch(exist_ok=False)
        print(f"证据文件 {path}", flush=True)
        replay(driver, Evidence(path, sorted(secrets, key=len, reverse=True)), steps)
    except (OSError, ValueError, RuntimeError, KeyboardInterrupt) as error:
        # 第三方错误可能带整份回包。
        reason = type(error).__name__
        if type(error) is DriveError and not str(error).startswith(("mcadb /api/", "Apricity")):
            reason = redact(str(error), secrets)
        print(f"重放停止（{reason}）。请核对当前界面与记录后决定是否继续。", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
