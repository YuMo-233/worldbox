#!/usr/bin/env python3
"""云端桩模型：冒充 llama-server，讲 Anthropic Messages 协议。

云端跑图没有真模型引擎，yumoai 的 YumoAiRuntime 又要按 llama-server 的命令行拉起来
（`<home>/bin/llama-server.exe -m ... --port N --api-key X ...`），所以这里做一个
只讲协议、不出真话的桩：进程命令行原样容忍，只认 `--port`。

覆盖的端点（少一个客户端就起不来）：
  - GET  /health                → 2xx，YumoAiRuntime.waitHealthy 判就绪
  - POST /v1/messages           → 非流式 `{"type":"message"}`（自检也走这条）
  - POST /v1/messages + stream  → SSE 事件流
  - POST /v1/messages/count_tokens → 估算 token 数

剧本（按请求内容挑，不看调用次数，回放稳定）：
  1. 请求里带 image 块 → 照片回复，并把那一轮系统提示词里的坐标/天数/速度/城名回显出来
     （Item 191 起这些读数走 ContextSource 拼进系统提示词，不再随附在玩家消息里）
  2. 最后一条 user 消息里已有 tool_result → 收尾文字（只看最后一条：更早轮次的旧结果
     不能再触发，否则「先问世界再出计划」的第二轮会被收尾文字抢走）
  3. 最后一条 user 文字里有「计划/规划/安排/plan」且 tools 里有 submit_plan → submit_plan
  4. tools 非空且还没有 tool_result → 一次 query_world 工具调用
  5. 玩家问「我在看哪 / 刚才拍的是哪儿」→ 世界信息回显（天数 + 最近一次拍照对准的坐标）
  6. 其余 → 普通中文文字

每次请求都把 image 块个数、各自字节数、请求体字节数、这一轮回的剧本追加进 STUB_MODEL_LOG
（默认脚本同目录 stub-model.log），给两类门禁当读数：
  - `body_bytes` / `status`：连发照片的「图上去了没有、请求体多大」
  - `reply=`：界面截图场景等「这一轮回的是文字还是哪个工具调用」
拍照轮与追问轮回显的坐标/天数/速度/城名也进同一份日志（`photo coord= day= speed= city=` 与
`world coord= day= speed= city=`），门禁不用看像素就能断言「照片信息真的到了模型」
「追问时「最近一次拍照对准」真的带出了坐标」。
"""

import base64
import json
import os
import re
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HERE = os.path.dirname(os.path.abspath(__file__))
LOG_PATH = os.environ.get("STUB_MODEL_LOG") or os.path.join(HERE, "stub-model.log")

TEXT_REPLY = "你现在 3 座城，粮食够吃 2 天，先把粮仓补满再往北扩。"
PHOTO_REPLY = "看到了，图上这片地在河边，先修粮仓更稳。"
PLAN = {
    "summary": "先把三座城稳住，再往外扩一步",
    "steps": [
        {"title": "补粮仓", "detail": "把主城粮仓补到 200，先保证 3 天不断粮"},
        {"title": "并哨站", "detail": "把北边 2 个哨站并进主城辖区，省一份驻军"},
        {"title": "探邻邦", "detail": "往东派 1 队斥候，摸清邻邦这 3 天的动向"},
    ],
    "risk": "邻邦这 3 天可能动手，扩得太快会顾不过来",
}

PLAN_WORDS = ("计划", "规划", "安排", "plan")
# 玩家拍照后追问「我刚拍的是哪儿」：worldbox 的 WorldInfoSource 会把「- 最近一次拍照对准：…」
# 写进系统提示词，桩模型照抄回来，门禁只看文字就能断言读数真的到了模型。
WHERE_WORDS = ("我在看哪", "刚才拍的是哪", "拍的是哪儿")
WHERE_REPLY = "刚拍的是这一块："

# worldbox 的 WorldInfoSource 会把这些话拼进系统提示词（Item 191）：
#   "沙盘世界信息（画面就是玩家刚拍的这张截图）："
#   "- 取景：沙盘平面格 (495, 512)，地表 y=64"
#   "- 天数：第 138 天"
#   "- 我的政体：#1「南国」"
# 普通轮的同一节标题是「沙盘世界信息（每轮实时读数）：」，另有一行「- 最近一次拍照对准：…」。
GRID_RE = re.compile(r"沙盘平面格 \((-?\d+), (-?\d+)\)")
BLOCK_RE = re.compile(r"方块坐标 \((-?\d+), (-?\d+), (-?\d+)\)")
COORD_RE = re.compile(r"坐标 (-?\d+), (-?\d+)")
DAY_RE = re.compile(r"第 (\d+) 天")
SPEED_RE = re.compile(r"(\d+) 倍速")
POLITY_RE = re.compile(r"我的政体[：:]\s*(.+)")
NEAR_RE = re.compile(r"在「([^」]+)」附近")


def log_line(text):
    stamp = time.strftime("%Y-%m-%d %H:%M:%S")
    line = f"{stamp} {text}"
    try:
        with open(LOG_PATH, "a", encoding="utf-8") as handle:
            handle.write(line + "\n")
    except OSError:
        pass
    # 同时进 stdout：YumoAiRuntime 把子进程输出落到 <home>/logs/llama-server.log。
    print(line, flush=True)


def blocks_of(content):
    return content if isinstance(content, list) else [{"type": "text", "text": str(content)}]


def last_user(messages):
    for message in reversed(messages or []):
        if isinstance(message, dict) and message.get("role") == "user":
            return blocks_of(message.get("content"))
    return []


def user_text(messages):
    parts = []
    for block in last_user(messages):
        if isinstance(block, dict) and block.get("type") == "text":
            parts.append(block.get("text") or "")
    return "\n".join(parts)


def system_text(body):
    """系统提示词正文（Anthropic 允许 system 是字符串或文本块数组）。

    Item 191 起世界读数（天数 / 速度 / 光标世界点 / 取景 / 我的政体）走 ContextSource
    拼在系统提示词末尾，玩家消息里已经没有了，读数要从这儿抠。
    """
    raw = body.get("system")
    if isinstance(raw, str):
        return raw
    parts = []
    for block in blocks_of(raw):
        if isinstance(block, dict) and block.get("type") == "text":
            parts.append(block.get("text") or "")
    return "\n".join(parts)


AIM_PREFIXES = ("- 取景：", "- 最近一次拍照对准：")


def aim_line(text):
    """取景坐标那一行，比光标世界点更该被回显。

    拍照轮是「- 取景：…」（按下快门那一刻对准的点）；聊天轮是「- 最近一次拍照对准：…」
    （玩家拍完照追问「我在看哪」，照片本身不进聊天历史，只有这一行带得出来）。
    """
    for line in (text or "").splitlines():
        stripped = line.strip()
        for prefix in AIM_PREFIXES:
            if stripped.startswith(prefix):
                return stripped[len(prefix):]
    return ""


def has_tool_result(messages):
    """只看最后一条：第二轮请求的最后一条才是 tool_result；更早轮次的旧结果不能再触发。"""
    if not messages or not isinstance(messages[-1], dict):
        return False
    for block in blocks_of(messages[-1].get("content")):
        if isinstance(block, dict) and block.get("type") == "tool_result":
            return True
    return False


def image_blocks(messages):
    found = []
    for message in messages or []:
        if not isinstance(message, dict):
            continue
        for block in blocks_of(message.get("content")):
            if isinstance(block, dict) and block.get("type") == "image":
                data = ((block.get("source") or {}).get("data") or "")
                found.append(len(data) * 3 // 4 if data else 0)
    return found


def tool_names(tools):
    names = []
    for tool in tools or []:
        if isinstance(tool, dict):
            name = tool.get("name")
            if name:
                names.append(name)
    return names


def readout(text):
    """从世界信息里抠出坐标/天数/速度/城名，给门禁当读数。

    坐标优先取「- 取景：」那一行（拍照轮按下快门时对准的点）；没有取景行时按老顺序
    在整段里找平面格 / 方块坐标 / 「坐标 x, z」。
    """
    aim = aim_line(text)
    scope = aim or (text or "")
    coord = ""
    grid = GRID_RE.search(scope)
    block = BLOCK_RE.search(scope)
    plain = COORD_RE.search(scope)
    if grid:
        coord = "%s,%s" % (grid.group(1), grid.group(2))
    elif block:
        coord = "%s,%s,%s" % (block.group(1), block.group(2), block.group(3))
    elif plain:
        coord = "%s,%s" % (plain.group(1), plain.group(2))
    day = (DAY_RE.search(text or "") or [None, ""])[1]
    speed = (SPEED_RE.search(text or "") or [None, ""])[1]
    city = ""
    near = NEAR_RE.search(text or "")
    polity = POLITY_RE.search(text or "")
    if near:
        city = near.group(1)
    elif polity:
        raw = (polity.group(1) or "").strip()
        inner = re.search(r"「([^」]*)」", raw)
        city = inner.group(1) if inner else raw
    return {"coord": coord, "day": day, "speed": speed, "city": city}


def readout_line(prefix, info):
    return "%s coord=%s day=%s speed=%s city=%s" % (
        prefix, info["coord"] or "-", info["day"] or "-", info["speed"] or "-", info["city"] or "-")


def world_reply(text):
    info = readout(text)
    bits = []
    if info["coord"]:
        bits.append("坐标 " + info["coord"])
    if info["day"]:
        bits.append("第 " + info["day"] + " 天")
    if info["speed"]:
        bits.append(info["speed"] + " 倍速")
    if info["city"]:
        bits.append("「" + info["city"] + "」")
    if bits:
        return WHERE_REPLY + "、".join(bits) + "。"
    return "刚拍的地方没打到地面，说不清是哪儿。"


def photo_reply(text):
    info = readout(text)
    bits = []
    if info["coord"]:
        bits.append("坐标 " + info["coord"])
    if info["day"]:
        bits.append("第 " + info["day"] + " 天")
    if info["speed"]:
        bits.append(info["speed"] + " 倍速")
    if info["city"]:
        bits.append("「" + info["city"] + "」")
    if bits:
        return PHOTO_REPLY + " 你给的是" + "、".join(bits) + "。"
    return PHOTO_REPLY


def pick_blocks(body):
    """按剧本挑这一轮要回什么。返回值是 [(kind, payload), ...]。"""
    messages = body.get("messages") or []
    tools = tool_names(body.get("tools"))
    text = user_text(messages)
    if image_blocks(messages):
        # 带图就回照片回复（回显坐标/天数/速度/城名）；这一轮有没有 tool_result 都不影响，
        # 免得照片过了一次工具调用之后再被收尾文字顶掉。
        return [("text", photo_reply(system_text(body)))]
    if has_tool_result(messages):
        return [("text", TEXT_REPLY)]
    if any(word in text for word in WHERE_WORDS):
        # 追问「我在看哪」：读数在系统提示词的「最近一次拍照对准」那一行。
        return [("text", world_reply(system_text(body)))]
    if "submit_plan" in tools and any(word in text.lower() for word in PLAN_WORDS):
        return [("tool_use", ("submit_plan", PLAN))]
    if tools:
        # 第一轮：调一次世界查询，客户端会带 tool_result 再来一次。
        return [("tool_use", ("query_world", {}))]
    return [("text", TEXT_REPLY)]


def message_json(body, blocks):
    content = []
    for kind, payload in blocks:
        if kind == "text":
            content.append({"type": "text", "text": payload})
        else:
            name, data = payload
            content.append({"type": "tool_use", "id": f"toolu_stub_{int(time.time() * 1000) % 100000}",
                            "name": name, "input": data})
    stop = "tool_use" if any(kind == "tool_use" for kind, _ in blocks) else "end_turn"
    return {
        "id": "msg_stub", "type": "message", "role": "assistant",
        "model": body.get("model") or "stub", "content": content,
        "stop_reason": stop, "stop_sequence": None,
        # 假 token：门禁只判「非 5xx + images=1 + 请求体字节」，token 真值必须本机真引擎。
        "usage": {"input_tokens": 8, "output_tokens": 24},
    }


def sse(event, data):
    return f"event: {event}\ndata: {json.dumps(data, ensure_ascii=False)}\n\n".encode("utf-8")


def sse_stream(body, blocks):
    out = [
        sse("message_start", {"type": "message_start", "message": {
            "id": "msg_stub", "type": "message", "role": "assistant",
            "model": body.get("model") or "stub", "content": [],
            "stop_reason": None, "stop_sequence": None,
            "usage": {"input_tokens": 8, "output_tokens": 0}}}),
        sse("ping", {"type": "ping"}),
    ]
    for index, (kind, payload) in enumerate(blocks):
        if kind == "text":
            out.append(sse("content_block_start", {"type": "content_block_start", "index": index,
                                                   "content_block": {"type": "text", "text": ""}}))
            for chunk in [payload[i:i + 12] for i in range(0, len(payload), 12)]:
                out.append(sse("content_block_delta", {"type": "content_block_delta", "index": index,
                                                       "delta": {"type": "text_delta", "text": chunk}}))
        else:
            name, data = payload
            out.append(sse("content_block_start", {"type": "content_block_start", "index": index,
                                                   "content_block": {"type": "tool_use",
                                                                     "id": f"toolu_stub_{index}",
                                                                     "name": name, "input": {}}}))
            out.append(sse("content_block_delta", {"type": "content_block_delta", "index": index,
                                                   "delta": {"type": "input_json_delta",
                                                             "partial_json": json.dumps(data, ensure_ascii=False)}}))
        out.append(sse("content_block_stop", {"type": "content_block_stop", "index": index}))
    stop = "tool_use" if any(kind == "tool_use" for kind, _ in blocks) else "end_turn"
    out.append(sse("message_delta", {"type": "message_delta",
                                     "delta": {"stop_reason": stop, "stop_sequence": None},
                                     "usage": {"output_tokens": 24}}))
    out.append(sse("message_stop", {"type": "message_stop"}))
    return b"".join(out)


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):  # 不要 BaseHTTPRequestHandler 那套 stderr 噪声
        pass

    def _send(self, code, payload, ctype="application/json"):
        body = payload if isinstance(payload, bytes) else json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("content-type", ctype)
        self.send_header("content-length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _read_json(self):
        length = int(self.headers.get("content-length") or 0)
        raw = self.rfile.read(length) if length else b"{}"
        self.last_request_bytes = length
        try:
            return json.loads(raw.decode("utf-8") or "{}")
        except ValueError:
            return {}

    def do_GET(self):
        if self.path.startswith("/health"):
            self._send(200, {"status": "ok", "slots_idle": 1})
        elif self.path.startswith("/props"):
            # yumoai 的 VisionCapability.parseProps 只看 modalities.vision：
            # 没这个字段就当「老引擎不支持视觉」→ 拍照降级成纯文字，image 块根本不会发出来。
            # 桩要验的就是「照片真的上去了」，所以这里必须自报能看图。
            self._send(200, {"model_path": "stub", "modalities": {"vision": True}})
        else:
            self._send(404, {"error": "not found"})

    def do_POST(self):
        body = self._read_json()
        path = self.path.split("?")[0]
        if path.endswith("/count_tokens"):
            text = user_text(body.get("messages") or [])
            self._send(200, {"input_tokens": max(1, len(text) // 2)})
            return
        if not path.endswith("/v1/messages"):
            self._send(404, {"type": "error", "error": {"type": "not_found_error", "message": path}})
            return

        images = image_blocks(body.get("messages") or [])
        tools = tool_names(body.get("tools"))
        text = user_text(body.get("messages") or [])
        blocks = pick_blocks(body)
        request_bytes = getattr(self, "last_request_bytes", 0)
        log_line("messages stream={} status=200 tools={} images={} bytes={} body_bytes={} blocks={} reply={}".format(
            bool(body.get("stream")), ",".join(tools) or "-", len(images),
            ",".join(str(size) for size in images) or "-", request_bytes,
            ",".join(kind for kind, _ in blocks),
            ",".join(payload[0] if kind == "tool_use" else "text" for kind, payload in blocks)))
        if images:
            log_line(readout_line("photo", readout(system_text(body))))
        elif any(word in text for word in WHERE_WORDS):
            log_line(readout_line("world", readout(system_text(body))))

        if body.get("stream"):
            payload = sse_stream(body, blocks)
            self.send_response(200)
            self.send_header("content-type", "text/event-stream")
            self.send_header("cache-control", "no-cache")
            self.send_header("content-length", str(len(payload)))
            self.end_headers()
            self.wfile.write(payload)
        else:
            self._send(200, message_json(body, blocks))


def main(argv):
    port = 11434
    for index, arg in enumerate(argv):
        if arg == "--port" and index + 1 < len(argv):
            port = int(argv[index + 1])
        elif arg.startswith("--port="):
            port = int(arg.split("=", 1)[1])
    log_line(f"stub-model 起在 127.0.0.1:{port}，日志 {LOG_PATH}")
    server = ThreadingHTTPServer(("127.0.0.1", port), Handler)
    server.serve_forever()


if __name__ == "__main__":
    main(sys.argv[1:])
