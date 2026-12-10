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
  1. 拍照轮（带 image 块，或系统提示词里有「本轮是拍照轮」）→ 照片回复，并把坐标/天数/
     速度/城名回显出来。为什么两种都认：云端桩引擎没有视觉能力（客户端日志
     `视觉能力：NO`），yumoai 会把 image 块降级掉，只剩拍照轮的 header；本门禁要判的是
     **世界信息源给的取景坐标进没进系统提示词**，不该被视觉能力卡住。
  2. 最后一条 user 消息里已有 tool_result → 收尾文字（只看最后一条：更早轮次的旧结果
     不能再触发，否则「先问世界再出计划」的第二轮会被收尾文字抢走）
  3. 最后一条 user 文字里在问「看哪/在哪」→ 把系统提示词里的光标世界点回显出来
  4. 最后一条 user 文字里有「计划/规划/安排/plan」且 tools 里有 submit_plan → submit_plan
  5. tools 非空且还没有 tool_result → 一次 query_world 工具调用
  6. 其余 → 普通中文文字；文字里有标点的「我想说的是这里」，回标点应答

读数从两处取：玩家这条消息（`#ya-input` 里写的话）**和系统提示词**。玩法模组注册的
ContextSource（worldbox 的 `worldbox.world` / `worldbox.advisor`）把坐标、天数、速度、
镜头视角都拼在系统提示词里，只看 user 文本会读不到。

每次请求都把 image 块个数、各自字节数、请求体字节数、这一轮回的剧本追加进 STUB_MODEL_LOG
（默认脚本同目录 stub-model.log），给两类门禁当读数：
  - `body_bytes` / `status`：连发照片的「图上去了没有、请求体多大」
  - `reply=`：界面截图场景等「这一轮回的是文字还是哪个工具调用」
  - `context day_hits= src_day_hits= src_speed_hits= photo_turn= photo_header= chat_header=
    aim= src_aim= src_cursor= view= sys_coord=`：
    系统提示词里那几段世界信息长什么样（天数有没有被两份来源各写一遍、拍照轮的取景坐标
    进没进去），门禁不用看像素就能断言。`src_*` 只数世界信息源自己那一段（从它的段标题截到
    下一个空行），整份 `day_hits` 会掺参谋的事件行「[第 N 天] …」，不能拿它判「重复了没」。
照片回复里回显的坐标/天数/速度/城名也进同一份日志（`photo coord= day= speed= city=`），
带标点预填的发言进 `pin coord= day= speed= city=`。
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
PIN_REPLY = "收到，你说的是那个位置，先把那儿的外圈补上。"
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
PIN_MARK = "我想说的是这里"
LOOK_WORDS = ("我在看哪", "我在这哪", "看哪", "看着哪", "在哪")
LOOK_REPLY = "镜头这会儿对着"
# 拍照之后再问一次用这套：开场白不同，门禁才能分清是这一轮的回话而不是上一轮那条
LOOK_AGAIN_WORDS = ("拍完", "现在看哪", "还看哪", "拍到了哪")
LOOK_AGAIN_REPLY = "照片拍完了，镜头这会儿还在"

# 世界信息（玩法模组注册的 ContextSource）会把这些话送进系统提示词，也可能出现在玩家消息里：
#   "- 光标世界点：沙盘平面格 (495, 512)，地表 y=64"
#   "- 取景坐标：方块坐标 (495, 63, 512)"
#   "- 视角：沙盘视角" / "- 我的政体：#1「青国」"
#   "本轮是拍照轮，玩家刚拍了一张截图，取景是沙盘平面格 (495, 512)，地表 y=64"
GRID_RE = re.compile(r"沙盘平面格 \((-?\d+), (-?\d+)\)")
BLOCK_RE = re.compile(r"方块坐标 \((-?\d+), (-?\d+), (-?\d+)\)")
COORD_RE = re.compile(r"坐标 (-?\d+), (-?\d+)")
DAY_RE = re.compile(r"第 (\d+) 天")
SPEED_RE = re.compile(r"(\d+) 倍速")
POLITY_RE = re.compile(r"我的政体[：:]\s*(.+)")
NEAR_RE = re.compile(r"在「([^」]+)」附近")
VIEW_RE = re.compile(r"视角[：:]\s*([^\n，,。]+)")
AIM_RE = re.compile(r"取景是([^\n]+)")
# 世界信息源自己那两行：拍照轮写「- 取景坐标：…」，普通轮写「- 光标世界点：…」
SOURCE_LINE_RE = re.compile(r"(取景坐标|光标世界点)[：:]\s*([^\n]+)")

# 拍照轮的 header 与两份世界信息源的标题（worldbox 的 WorldInfoSource）：门禁靠它们判
# 「普通轮没混进拍照字样」「拍照轮的取景坐标真进了系统提示词」。
PHOTO_TURN_MARK = "本轮是拍照轮"
PHOTO_HEADER = "本次取景（worldbox.world）"
CHAT_HEADER = "当前镜头与选中（worldbox.world）"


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
    """系统提示词：Anthropic 协议里可以是字符串，也可以是 text 块列表。"""
    system = (body or {}).get("system")
    if isinstance(system, str):
        return system
    parts = []
    for block in blocks_of(system or ""):
        if isinstance(block, dict) and block.get("type") == "text":
            parts.append(block.get("text") or "")
    return "\n".join(parts)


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
    """从一段文本里抠出坐标/天数/速度/城名/视角，给门禁当读数。"""
    coord = ""
    grid = GRID_RE.search(text or "")
    block = BLOCK_RE.search(text or "")
    plain = COORD_RE.search(text or "")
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
        city = (polity.group(1) or "").strip()
        if city in ("无", "-", "没有"):
            city = ""
    view = (VIEW_RE.search(text or "") or [None, ""])[1]
    return {"coord": coord, "day": day, "speed": speed, "city": city, "view": view}


def readout_line(prefix, info):
    return "%s coord=%s day=%s speed=%s city=%s" % (
        prefix, info["coord"] or "-", info["day"] or "-", info["speed"] or "-", info["city"] or "-")


def photo_reply(text):
    """照片回复：把这一轮真收到的坐标/天数/速度/城名回显出来。

    {@code text} 由调用方拼好（玩家的话 + 系统提示词），因为取景坐标走的是
    ContextSource → 系统提示词，不在玩家消息里。
    """
    info = readout(text)
    bits = []
    if info["coord"]:
        bits.append("坐标 " + info["coord"])
    if info["day"]:
        bits.append("第 " + info["day"] + " 天")
    if info["speed"]:
        bits.append(info["speed"] + " 倍速")
    if info["view"]:
        bits.append(info["view"])
    if info["city"]:
        bits.append("「" + info["city"] + "」")
    if bits:
        return PHOTO_REPLY + " 你给的是" + "、".join(bits) + "。"
    return PHOTO_REPLY


def look_reply(text, head=None):
    """「我在看哪」的答复：把系统提示词里的光标世界点回显出来（门禁靠它判信息到没到）。

    {@code head} 换成另一句开场白：拍照之后再问一次时用它，门禁才能靠**开场白**分清
    是哪一轮的回话（聊天记录里前一轮的同款回话还在，光等关键词会立刻命中旧的那条）。
    """
    lead = head or LOOK_REPLY
    info = readout(text)
    bits = []
    if info["view"]:
        bits.append(info["view"])
    if info["coord"]:
        bits.append("坐标 " + info["coord"])
    if info["day"]:
        bits.append("第 " + info["day"] + " 天")
    if info["speed"]:
        bits.append(info["speed"] + " 倍速")
    if info["city"]:
        bits.append("「" + info["city"] + "」")
    if bits:
        return lead + "：" + "、".join(bits) + "。"
    return lead + "一片没算出来的地方，先给我坐标。"


def section_of(sys_text, header):
    """系统提示词里某一份来源那一段：从它的标题到下一个空行为止。"""
    idx = sys_text.find(header)
    if idx < 0:
        return ""
    rest = sys_text[idx + len(header):]
    end = rest.find("\n\n")
    return rest if end < 0 else rest[:end]


def context_line(body):
    """系统提示词里那几段世界信息长什么样 —— 给门禁当读数，不看像素。

    读数含义（门禁 G191 组就断言这几个键）：
      day_hits       系统提示词里「第 N 天」出现几次（参谋局势段与事件行都会算，只做参考）
      src_day_hits   世界信息源**自己那一段**里「第 N 天」出现几次（必须 0：天数只由参谋那份写）
      src_speed_hits 同上，「速度 xN / N 倍速」出现几次（必须 0）
      photo_turn     有没有拍照轮的 header
      photo_header   拍照那一份世界信息源的标题在不在
      chat_header    普通轮那一份世界信息源的标题在不在
      aim            拍照轮 header 里写的取景（PhotoAim.text()）
      src_aim        世界信息源自己那行「- 取景坐标：…」
      src_cursor     世界信息源自己那行「- 光标世界点：…」
      sys_coord      系统提示词里第一个坐标
    """
    sys_text = system_text(body)
    info = readout(sys_text)
    aim = AIM_RE.search(sys_text)
    src = {}
    for match in SOURCE_LINE_RE.finditer(sys_text):
        key = "aim" if match.group(1) == "取景坐标" else "cursor"
        src.setdefault(key, readout(match.group(2))["coord"] or "-")
    section = section_of(sys_text, PHOTO_HEADER) + "\n" + section_of(sys_text, CHAT_HEADER)
    return ("context day_hits={} src_day_hits={} src_speed_hits={} photo_turn={} photo_header={} chat_header={} "
            "aim={} src_aim={} src_cursor={} view={} sys_coord={} grid_hits={} sys_bytes={}").format(
        len(DAY_RE.findall(sys_text)),
        len(DAY_RE.findall(section)), len(SPEED_RE.findall(section)),
        int(PHOTO_TURN_MARK in sys_text),
        int(PHOTO_HEADER in sys_text), int(CHAT_HEADER in sys_text),
        (aim.group(1).strip() if aim else "-") or "-",
        src.get("aim", "-"), src.get("cursor", "-"),
        info["view"] or "-", info["coord"] or "-",
        len(GRID_RE.findall(sys_text)), len(sys_text))


def pick_blocks(body):
    """按剧本挑这一轮要回什么。返回值是 [(kind, payload), ...]。"""
    messages = body.get("messages") or []
    tools = tool_names(body.get("tools"))
    text = user_text(messages)
    sys_text = system_text(body)
    if image_blocks(messages) or PHOTO_TURN_MARK in sys_text:
        # 带图、或系统提示词里明说「本轮是拍照轮」就回照片回复（回显坐标/天数/速度/城名）；
        # 这一轮有没有 tool_result 都不影响，免得照片过了一次工具调用之后再被收尾文字顶掉。
        # 取景坐标在系统提示词里，两处一起给。没视觉能力时 image 块会被 yumoai 降级掉，
        # 只剩这个 header —— 所以两种信号都认。
        return [("text", photo_reply(text + "\n" + sys_text))]
    if has_tool_result(messages):
        return [("text", TEXT_REPLY)]
    if any(word in text for word in LOOK_AGAIN_WORDS):
        # 拍完照再问一次：内容与第一次一样，开场白换成 LOOK_AGAIN_REPLY 方便门禁认轮次
        return [("text", look_reply(text + "\n" + sys_text, LOOK_AGAIN_REPLY))]
    if any(word in text for word in LOOK_WORDS):
        # 「我在看哪」：直接照着世界信息回答，别去调工具（玩家的问法不产生工具调用）。
        return [("text", look_reply(text + "\n" + sys_text))]
    if "submit_plan" in tools and any(word in text.lower() for word in PLAN_WORDS):
        return [("tool_use", ("submit_plan", PLAN))]
    if tools:
        # 第一轮：调一次世界查询，客户端会带 tool_result 再来一次。
        return [("tool_use", ("query_world", {}))]
    if PIN_MARK in text:
        return [("text", PIN_REPLY)]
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
            self._send(200, {"model_path": "stub"})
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
        log_line(context_line(body))
        if images:
            log_line(readout_line("photo", readout(text + "\n" + system_text(body))))
        elif PIN_MARK in text:
            log_line(readout_line("pin", readout(text)))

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
