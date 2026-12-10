#!/usr/bin/env python3
"""Apricity 外部调试服（127.0.0.1:25321）的纯标准库客户端。

为什么自己搓 WebSocket：云端 runner 上没有 websocket-client，而 AUI 调试协议
（JSON-RPC over WebSocket）是点 AUI 界面的唯一正路——
`/api/screen/ui` 只 walk 原版 GuiEventListener/AbstractWidget，AUI 自绘界面 dump 出来
widgets 为空，读不到 `.ya-panel` 和注入按钮。

协议要点（见 ApricityUI `dev/debug/DebugProtocolSession.java`）：
- 每条连接一个 DebugProtocolSession，sessionId 必须和连接一起用；
  跨连接复用 sessionId 会报 `Session is detached`。
- `Target.list` 只列 active 文档；`Target.attach {targetId}` → `{sessionId, targetId, path}`。
- DOM.* 全部要带 `sessionId`；query=`selector`；click/hover/getBoxModel=`nodeId`。
- `DOM.getBoxModel` 的 rect 已经是 GUI（screen）坐标，可直接和 guiScale 相乘得窗口像素。
- `DOM.click` 在进程内造 MouseEvent（自带 clientX/clientY），不走 GLFW 真光标，
  所以 AI/HUMAN 任何控制权下都点得动。

用法：
  aui_dom.py ready                # 聊天面板在不在（#ya-send 存在则退 0；不在退 2）
  aui_dom.py query <selector>     # 打印 nodeId
  aui_dom.py click <selector>
  aui_dom.py fill <selector> <value>
  aui_dom.py text <selector>
  aui_dom.py textall <selector>   # 每命中一个元素打一行文本（DOM.queryAll；取「最后一条气泡」用它）
  aui_dom.py docdump <selector>   # 每个 active 文档一行：targetId  path  文本字数  前 200 字（诊断多文档用）
  aui_dom.py aicount              # 所有文档里 #ya-log .ya-msg.ya-ai 的最大条数（发送前数一遍）
  aui_dom.py ai_reply <sent> <before>
                                  # 取本轮回复：先看发送后新冒出来的 AI 气泡，取不到就在
                                  # #ya-log 整块文本里按「我方原话」切尾；跨全部 active 文档取最全的一份
  aui_dom.py ailast <n>           # #ya-log 尾部最后 n 个字符（n 取客户端日志「本轮回复 N 字」；
                                  # 回复永远是整块文本的尾巴，按字数取就不怕 textContent 不带分隔符）
  aui_dom.py box <selector>       # 一行 "x y w h"（GUI 坐标，content 框）
  aui_dom.py borderbox <selector> # 一行 "x y w h"（GUI 坐标，border 框；溢出判据用它）
  aui_dom.py attrs <selector>     # 每行 "key=value"（元素属性；img 的 src 在这里）
  aui_dom.py css <selector>       # 计算样式（cssText）
  aui_dom.py boxes                # 聊天面板的发送键与输入框矩形 + 打印门禁读数

退出码：0 成功；2 界面没开 / 元素找不到；3 调试服没起来；1 协议错误。
"""
import base64
import json
import os
import socket
import struct
import sys
import time
import urllib.parse

HOST = "127.0.0.1"
PORT = int(os.environ.get("AUI_PORT", "25321"))
PATH = "/apricity"

CHAT_SEND_ID = "ya-send"
CHAT_INPUT_ID = "ya-input"

# 聊天框底部状态栏（YumoAiUi 的 #ya-status）的文案会被 #ya-log 的 textContent 一起读进来，
# 切回复时要当截止符，否则「说完了。Enter 继续说。」会被当成模型正文记进读数（run11 第 2/3 步）。
STATUS_NOISE = ("说完了。Enter 继续说。", "Enter 继续说")


class NoServer(Exception):
    pass


class NoElement(Exception):
    pass


def run_dir():
    return os.environ.get("VB_RUN_DIR") or "run"


def token():
    path = os.path.join(run_dir(), "apricity", "debug.json")
    try:
        with open(path, "r", encoding="utf-8") as handle:
            return json.load(handle).get("token") or ""
    except OSError:
        return ""


class WS:
    def __init__(self, sock, leftover=b""):
        self.sock = sock
        self.buf = bytearray(leftover)
        self.next_id = 0

    @classmethod
    def connect(cls):
        try:
            sock = socket.create_connection((HOST, PORT), timeout=30)
        except OSError as exc:
            raise NoServer("连不上 %s:%d（%s）" % (HOST, PORT, exc)) from exc
        key = base64.b64encode(os.urandom(16)).decode("ascii")
        request = (
            "GET %s?token=%s HTTP/1.1\r\n"
            "Host: %s:%d\r\n"
            "Upgrade: websocket\r\n"
            "Connection: Upgrade\r\n"
            "Sec-WebSocket-Key: %s\r\n"
            "Sec-WebSocket-Version: 13\r\n"
            "\r\n"
        ) % (PATH, urllib.parse.quote(token()), HOST, PORT, key)
        sock.sendall(request.encode("ascii"))
        head = b""
        while b"\r\n\r\n" not in head:
            chunk = sock.recv(4096)
            if not chunk:
                raise NoServer("调试服握手时连接被关")
            head += chunk
        status, _, rest = head.partition(b"\r\n\r\n")
        if b" 101 " not in status.split(b"\r\n", 1)[0] + b" ":
            raise NoServer("调试服握手失败：%s" % status.split(b"\r\n", 1)[0].decode("latin-1"))
        return cls(sock, rest)

    def _read(self, size):
        while len(self.buf) < size:
            chunk = self.sock.recv(65536)
            if not chunk:
                raise NoServer("调试服把连接关了")
            self.buf += chunk
        out = bytes(self.buf[:size])
        del self.buf[:size]
        return out

    def _send_frame(self, opcode, payload=b""):
        header = bytearray([0x80 | opcode])
        count = len(payload)
        mask = os.urandom(4)
        if count < 126:
            header.append(0x80 | count)
        elif count < 65536:
            header.append(0x80 | 126)
            header += struct.pack("!H", count)
        else:
            header.append(0x80 | 127)
            header += struct.pack("!Q", count)
        header += mask
        body = bytes(byte ^ mask[index % 4] for index, byte in enumerate(payload))
        self.sock.sendall(bytes(header) + body)

    def send_text(self, text):
        self._send_frame(0x1, text.encode("utf-8"))

    def recv_text(self):
        while True:
            first = self._read(2)
            opcode = first[0] & 0x0F
            count = first[1] & 0x7F
            masked = bool(first[1] & 0x80)
            if count == 126:
                count = struct.unpack("!H", self._read(2))[0]
            elif count == 127:
                count = struct.unpack("!Q", self._read(8))[0]
            key = self._read(4) if masked else b""
            data = bytearray(self._read(count))
            if masked:
                for index in range(count):
                    data[index] ^= key[index % 4]
            if opcode == 0x8:
                raise NoServer("调试服发了 close 帧")
            if opcode == 0x9:
                self._send_frame(0xA, bytes(data))
                continue
            if opcode == 0xA:
                continue
            if opcode == 0x1:
                return data.decode("utf-8", "replace")

    def call(self, method, params=None):
        self.next_id += 1
        self.send_text(json.dumps({"jsonrpc": "2.0", "id": self.next_id, "method": method, "params": params or {}}))
        deadline = time.time() + 60
        while time.time() < deadline:
            message = json.loads(self.recv_text())
            if message.get("id") != self.next_id:
                continue
            if "error" in message:
                raise RuntimeError("%s 失败：%s" % (method, message["error"]))
            return message.get("result") or {}
        raise RuntimeError("%s 超时" % method)


def find(ws, selector):
    """在所有 active 文档里找 selector，返回 (targetId, sessionId, nodeId)。"""
    targets = ws.call("Target.list").get("targets") or []
    errors = []
    for target in targets:
        if not target.get("active"):
            continue
        try:
            attached = ws.call("Target.attach", {"targetId": target["targetId"]})
            session = attached["sessionId"]
            node = ws.call("DOM.query", {"sessionId": session, "selector": selector}).get("nodeId")
        except RuntimeError as exc:
            errors.append(str(exc))
            continue
        if node:
            return target["targetId"], session, node
    if errors:
        raise RuntimeError("；".join(errors))
    raise NoElement("找不到 %s（active 文档 %d 个）" % (selector, len(targets)))


def main(argv):
    command = argv[1] if len(argv) > 1 else ""
    if command not in ("ready", "targets", "boxes", "aicount") and len(argv) < 3:
        print(__doc__.strip().splitlines()[-1], file=sys.stderr)
        return 1
    selector = argv[2] if len(argv) > 2 else ""
    try:
        ws = WS.connect()
        if command == "ready":
            try:
                find(ws, "#" + CHAT_SEND_ID)
            except NoElement:
                print("聊天面板没开")
                return 2
            print("ready")
            return 0
        if command == "targets":
            # 给 G269 用：每行「active path」，active=1 表示这份文档还挂着。
            for target in ws.call("Target.list").get("targets") or []:
                print("%s %s" % ("1" if target.get("active") else "0", target.get("path")))
            return 0
        if command == "boxes":
            # 缺哪个打「找不到」但继续量下一个：判据要一次拿全（缺一个就少一条读数）
            missing = 0
            # Item 191：worldbox 不再往输入行注入「标点」「拍照」按钮（拍照按钮归 yumoai 的 #ya-photo），
            # 这里只量聊天面板自己的两个控件。
            for item in ["#" + CHAT_SEND_ID, "#" + CHAT_INPUT_ID]:
                try:
                    _, session, node = find(ws, item)
                    content = ws.call("DOM.getBoxModel", {"sessionId": session, "nodeId": node})["content"]
                    print("%s x=%d y=%d w=%d h=%d" % (
                        item, content["x"], content["y"], content["width"], content["height"]))
                except NoElement:
                    print("%s 找不到" % item)
                    missing = 1
            return 2 if missing else 0
        if command == "textall":
            # 一条命中一行。聊天记录要的是「最后一条 AI 气泡」，而 find() 只给第一个命中；
            # AUI 协议本身有 DOM.queryAll（DebugDom.querySelectorAll），这里直接用它。
            printed = 0
            for target in ws.call("Target.list").get("targets") or []:
                if not target.get("active"):
                    continue
                try:
                    session = ws.call("Target.attach", {"targetId": target["targetId"]})["sessionId"]
                    ids = ws.call("DOM.queryAll", {"sessionId": session, "selector": selector}).get("nodeIds") or []
                    for node_id in ids:
                        text = ws.call("DOM.getText", {"sessionId": session, "nodeId": node_id}).get("text", "")
                        print(text)
                        printed += 1
                except RuntimeError:
                    continue
            return 0 if printed else 2

        if command == "docdump":
            # 同一个路径可能有多份文档（viewport 与 overlay 各一份 chat-screen.html），
            # find() 只取第一个命中，读的是哪一份会随文档顺序变化。逐份打出来才知道。
            for target in ws.call("Target.list").get("targets") or []:
                if not target.get("active"):
                    continue
                try:
                    session = ws.call("Target.attach", {"targetId": target["targetId"]})["sessionId"]
                    node = ws.call("DOM.query", {"sessionId": session, "selector": selector}).get("nodeId")
                    if not node:
                        print("%s\t%s\t-\t无命中" % (target.get("targetId"), target.get("path", "")))
                        continue
                    text = ws.call("DOM.getText", {"sessionId": session, "nodeId": node}).get("text", "")
                    print("%s\t%s\t%d\t%s" % (target.get("targetId"), target.get("path", ""),
                                              len(text), text[:200]))
                except RuntimeError as exc:
                    print("%s\t%s\t!\t%s" % (target.get("targetId"), target.get("path", ""), exc))
            return 0

        if command == "aicount":
            top = 0
            for target in ws.call("Target.list").get("targets") or []:
                if not target.get("active"):
                    continue
                try:
                    session = ws.call("Target.attach", {"targetId": target["targetId"]})["sessionId"]
                    ids = ws.call("DOM.queryAll",
                                  {"sessionId": session, "selector": "#ya-log .ya-msg.ya-ai"}
                                  ).get("nodeIds") or []
                    top = max(top, len(ids))
                except RuntimeError:
                    continue
            print(top)
            return 0

        if command == "ailast":
            # 客户端每轮收尾都打 `本轮回复 N 字`，N 就是模型这一轮正文的**准确字数**；
            # #ya-log 的回复永远排在整块文本的**最后**（下一轮原话还没发），所以取最后 N 个字符
            # 就够，完全绕开「textContent 不带分隔符」「渲染晚一拍切到半截」这些坑。
            # 多份文档取最长的那个（本轮画出来的那一份），长度对不上就返回空，交给调用方重试。
            want = int(selector) if selector.isdigit() else 0
            if want <= 0:
                return 2
            best = ""
            for target in ws.call("Target.list").get("targets") or []:
                if not target.get("active"):
                    continue
                try:
                    session = ws.call("Target.attach", {"targetId": target["targetId"]})["sessionId"]
                    node = ws.call("DOM.query", {"sessionId": session, "selector": "#ya-log"}).get("nodeId")
                    if not node:
                        continue
                    text = ws.call("DOM.getText", {"sessionId": session, "nodeId": node}).get("text", "")
                    text = text.rstrip()
                    if len(text) < want:
                        continue
                    cand = text[-want:]
                    if len(cand) > len(best):
                        best = cand
                except RuntimeError:
                    continue
            if not best:
                return 2
            print(best)
            return 0

        if command == "ai_reply":
            # 跨全部 active 文档取最全的一份：先在气泡里找「发送后新冒出来的最后一条 AI」，
            # 找不到就在 #ya-log 整块文本里按「我方原话」切尾。
            # 一份文档里本轮没画出来时（面板开了两份、渲染晚一点），另一份往往已经画好。
            #
            # #ya-log 的 textContent 是**不带分隔符的纯拼接**（我方原话与 AI 正文直接贴在一起，
            # 实测：「…别提交计划。18座 1027人」），所以切尾必须再按「后面的提示词」截断，
            # 否则这一步的回复会连下一轮的原话一起吞掉。stops 就是按时间顺序发过的全部提示词。
            sent = argv[3] if len(argv) > 3 else ""
            before = int(argv[4]) if len(argv) > 4 and argv[4].isdigit() else 0
            stops = [s for s in argv[5:] if s]
            best = ""
            for target in ws.call("Target.list").get("targets") or []:
                if not target.get("active"):
                    continue
                try:
                    session = ws.call("Target.attach", {"targetId": target["targetId"]})["sessionId"]
                    log = ws.call("DOM.query", {"sessionId": session, "selector": "#ya-log"}).get("nodeId")
                    if not log:
                        continue
                    text = ws.call("DOM.getText", {"sessionId": session, "nodeId": log}).get("text", "")
                    tail = ""
                    if sent:
                        i = text.rfind(sent)
                        if i >= 0:
                            tail = text[i + len(sent):]
                            cut = len(tail)
                            for stop in list(stops) + list(STATUS_NOISE):
                                if stop == sent:
                                    continue
                                j = tail.find(stop)
                                if j >= 0:
                                    cut = min(cut, j)
                            tail = tail[:cut].strip()
                    ids = ws.call("DOM.queryAll",
                                  {"sessionId": session, "selector": "#ya-log .ya-msg.ya-ai"}
                                  ).get("nodeIds") or []
                    bubbles = []
                    for node_id in ids[before:]:
                        one = ws.call("DOM.getText", {"sessionId": session, "nodeId": node_id}
                                      ).get("text", "").strip()
                        if one:
                            bubbles.append(one)
                    if bubbles:
                        candidate = bubbles[-1]
                    elif tail:
                        candidate = tail
                    else:
                        continue
                    if candidate in STATUS_NOISE:
                        candidate = ""
                    if len(candidate) > len(best):
                        best = candidate
                except RuntimeError:
                    continue
            print(best)
            return 0 if best else 2

        _, session, node = find(ws, selector)
        if command == "query":
            print(node)
        elif command == "click":
            ws.call("DOM.click", {"sessionId": session, "nodeId": node})
            print("clicked " + selector)
        elif command == "fill":
            if len(argv) < 4:
                print("fill 需要 value", file=sys.stderr)
                return 1
            result = ws.call("DOM.fill", {"sessionId": session, "nodeId": node, "value": argv[3]})
            print("filled " + selector + " -> " + str(result.get("value")))
        elif command == "text":
            print(ws.call("DOM.getText", {"sessionId": session, "nodeId": node}).get("text", ""))
        elif command == "box":
            content = ws.call("DOM.getBoxModel", {"sessionId": session, "nodeId": node})["content"]
            print("%d %d %d %d" % (content["x"], content["y"], content["width"], content["height"]))
        elif command == "borderbox":
            # 溢出判据（G371）用边框框：padding 里的东西再往里，收边要看真正画出来的边。
            border = ws.call("DOM.getBoxModel", {"sessionId": session, "nodeId": node})["border"]
            print("%d %d %d %d" % (border["x"], border["y"], border["width"], border["height"]))
        elif command == "attrs":
            attrs = ws.call("DOM.getAttributes", {"sessionId": session, "nodeId": node}).get("attributes") or {}
            for key in sorted(attrs):
                print("%s=%s" % (key, attrs[key]))
        elif command == "css":
            print(ws.call("DOM.getComputedStyle", {"sessionId": session, "nodeId": node}).get("cssText", ""))
        else:
            print("未知命令 " + command, file=sys.stderr)
            return 1
        return 0
    except NoServer as exc:
        print(str(exc), file=sys.stderr)
        return 3
    except NoElement as exc:
        print(str(exc), file=sys.stderr)
        return 2
    except RuntimeError as exc:
        print(str(exc), file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
