#!/usr/bin/env python3
"""在已落地的隔离试玩中顺序重放 JSON 步骤，逐步保存真实观察。

--steps 文件示例：
[{"say": "现在城里有多少粮？"}, {"city": null}, {"click": "#ya-trial-open"},
 {"click": "#wb-do-build_mine"}, {"click": "#ya-plan"},
 {"click": "#ya-detail-cancel", "expect": "已取消"},
 {"click": "#ya-detail-close"}, {"city": 1}]
say 等本轮回复。click 点一次节点，expect 可指定回执包含的文字。
city 读服务端城市数据，null 表示全部。{"observe": true} 读当前界面。
observe 也可带 expect，等待状态区域包含指定的文字。
"""

import argparse
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import re
import sys
from uuid import uuid4

sys.dont_write_bytecode = True
from civic_playcheck import CivicDriver
from counsel_playcheck import DEBUG_WORLD, PROJECT, DriveError, port_number, timeout_seconds


CHAT = "#wb-side"
MANUAL = "#wb-trial-orders"
DETAIL = "#ya-detail-exec"
PLAN = "#ya-plan"
CHAT_STATUS = ("#ya-status", "#ya-trial-status", "#ya-plan-summary", "#ya-plan-state")
DETAIL_STATUS = ("#ya-detail-summary", "#ya-detail-status")
CLICK_NODE = re.compile(r"#(?:ya-trial-open|ya-plan|ya-detail-(?:exec|cancel|close)|wb-do-[a-z0-9_-]+)")
TRACE = re.compile(r"\[trial-talk\] turn=([0-9a-f]{1,16}) source=(FunctionGemma|Qwen|game) result=([a-zA-Z0-9_-]{1,64})(?=\s|$)")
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
    steps = json.loads(path.read_text(encoding="utf-8-sig"))
    if not isinstance(steps, list) or not steps:
        raise DriveError("步骤必须是非空 JSON 数组")
    for index, step in enumerate(steps, 1):
        if isinstance(step, dict):
            keys = set(step)
            if keys == {"say"} and single_line(step["say"]):
                continue
            if (keys in ({"click"}, {"click", "expect"}) and isinstance(step["click"], str)
                    and CLICK_NODE.fullmatch(step["click"]) and single_line(step.get("expect", "可见"))):
                continue
            if keys == {"city"} and (step["city"] is None or type(step["city"]) is int and step["city"] > 0):
                continue
            if (keys in ({"observe"}, {"observe", "expect"}) and step["observe"] is True
                    and single_line(step.get("expect", "可见"))):
                continue
        raise DriveError(f"第 {index} 步格式不对，请使用 say、click、city 或 observe")
    return steps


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

    def observe(self, ws):
        state = self.debug_state()
        result = {"screen": self.screen(state), "panel": None, "status": {}}
        for root, name, status_nodes in ((MANUAL, "manual", ()), (DETAIL, "detail", DETAIL_STATUS),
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
                result["chat"] = {key: turn[key] for key in ("prompt", "reply", "busy", "sent_count")}
                result["plan_visible"] = bool(self.visible(doc, PLAN))
                if self.visible(doc, "#wb-city-stock"):
                    result["selected_city_stock"] = {
                        resource: doc.text(doc.query(f"#wb-stock-value-{resource}"))
                        for resource in ("wood", "stone", "coal", "iron", "diamond")
                    }
            break
        return result

    def read_ui(self, ws):
        try:
            return self.observe(ws)
        except RuntimeError as error:
            if "Node is detached" in str(error):
                return None  # 界面重绘时只重试回读。
            raise

    def click_order(self, ws, selector):
        before = self.wait("点击前的界面读数", lambda: self.read_ui(ws))
        if before.get("chat", {}).get("busy"):
            raise DriveError("问策仍在回复，已停止点击")
        doc = self.document(ws, selector)
        node = self.visible(doc, selector) if doc else None
        if not node:
            raise DriveError(f"当前界面找不到可见节点 {selector}")
        attrs = doc.attributes(node)
        if ("disabled" in attrs or attrs.get("aria-disabled") == "true"
                or "wb-btn-off" in attrs.get("class", "").split()):
            raise DriveError(f"当前节点不可用 {selector}")
        self.debug_state()
        doc.call("click", nodeId=node)
        return before

    def read_click(self, ws, selector, before, expect):
        current = self.read_ui(ws)
        if not current or not current["panel"] or current.get("chat", {}).get("busy"):
            return None
        if expect is not None and not any(expect in text for text in current["status"].values()):
            return None
        target = CLICK_DESTINATION.get(selector)
        if selector.startswith("#wb-do-"):
            target = "chat"
        if target is not None:
            return current if current["panel"] == target else None
        # 确认可返回问策，也可在详情保留拒绝原因；撤回通常留在详情。
        keys = ("screen", "panel", "status", "plan_visible")
        return current if any(current.get(key) != before.get(key) for key in keys) else None

    def click_and_read(self, selector, expect):
        if selector == "#ya-trial-open":
            self.open()
        with self.aui() as ws:
            before = self.click_order(ws, selector)
            after = self.wait("点击后界面或操作状态更新",
                              lambda: self.read_click(ws, selector, before, expect))
        return {"before": before, "after": after}

    def read_cities(self, city_id):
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
        return {"source": "worldbox sim city list", "phase": state["phase"], "day": state.get("sim_day"),
                "city_count": state.get("city_count", 0), "requested_city": city_id, "cities": cities}

    def observe_ui(self, expect=None):
        with self.aui() as ws:
            def observed():
                current = self.read_ui(ws)
                if current and (expect is None or any(expect in text for text in current["status"].values())):
                    return current
                return None

            return self.wait("当前界面读数", observed)

    def replay_step(self, step):
        if "say" in step:
            self.open()
            turn = self.send(step["say"])
            return {"reply": turn["reply"], "chat_status": turn["status"], "ui": self.observe_ui()}
        if "click" in step:
            return self.click_and_read(step["click"], step.get("expect"))
        if "city" in step:
            return self.read_cities(step["city"])
        return self.observe_ui(step.get("expect"))


CLICK_DESTINATION = {"#ya-trial-open": "manual", PLAN: "detail", "#ya-detail-close": "chat"}


def replay(driver, evidence, steps):
    evidence.record("start", world=driver.world_name, port=driver.port, step_count=len(steps))
    for index, step in enumerate(steps, 1):
        evidence.record("step_started", index=index, input=step)
        try:
            with driver.fresh_log() as read_lines:
                result = driver.replay_step(step)
                traces = [{"turn": turn, "source": source, "result": outcome}
                          for turn, source, outcome in TRACE.findall(read_lines())]
        except (OSError, ValueError, RuntimeError, KeyboardInterrupt) as error:
            evidence.record("step_stopped", index=index, error_type=type(error).__name__)
            raise
        evidence.record("step_observed", index=index, observation=result, client_traces=traces)
    evidence.record("complete", steps_observed=len(steps))


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--port", type=port_number, required=True, help="目标隔离客户端的 mcadb 端口")
    parser.add_argument("--aui-port", type=port_number, required=True, help="同一客户端的 Apricity 调试端口")
    parser.add_argument("--run-dir", type=Path, required=True, help="本工作树内已启动实例的绝对运行目录")
    parser.add_argument("--world", required=True, help="已落地的 _debug_ 测试世界全名")
    parser.add_argument("--steps", type=Path, required=True, help="测试者提供的 UTF-8 JSON 步骤文件")
    parser.add_argument("--evidence-dir", type=Path, required=True, help="保存临时 JSONL 观察记录的目录")
    parser.add_argument("--timeout", type=timeout_seconds, default=120, help="每次等待的超时秒数")
    parser.add_argument("--log-encoding", choices=("auto", "utf-8", "gbk"), default="auto")
    args = parser.parse_args(argv)
    if not DEBUG_WORLD.fullmatch(args.world) or args.port == args.aui_port:
        parser.error("请指定确切的 _debug_ 世界名和两个不同端口")
    run_dir = args.run_dir.resolve()
    if not args.run_dir.is_absolute() or not run_dir.is_relative_to(PROJECT):
        parser.error("--run-dir 必须是本工作树内的绝对路径")
    world_dir = (run_dir / "saves" / args.world).resolve()
    if not world_dir.is_relative_to(run_dir) or not world_dir.is_dir():
        parser.error("指定运行目录内没有同名的隔离测试世界目录")

    secrets = {value for name, value in os.environ.items()
               if re.search(r"(?:TOKEN|KEY|SECRET|PASSWORD)", name, re.I) and len(value) >= 6}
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
