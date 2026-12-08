#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""G268 引擎请求取证：本机回环上的透明 TCP 中转。

为什么不用抓包：yumoai 的请求体是它自己拼的（base64 PNG 塞进 Anthropic Messages），
worldbox 侧只知道 PNG 多少字节。要看「每个请求的请求体字节、带几张图、回包是不是 500、
各用多少 token」，只能在链路上量。这个脚本在 127.0.0.1:<listen> 收，原样转给
127.0.0.1:<upstream>，途中只读不改。

用法：起客户端**之前**先跑它，再把 `run/config/yumoai-client.toml` 的 `[engine] port`
指到 --listen（引擎本体仍在 --upstream，别动）。

    python tools/g268_engine_tap.py --listen 11500 --upstream 11446 --log .tmp-photo/engine-tap.jsonl

逐请求一行 JSON：path、请求体字节、body 里 image 块个数、HTTP 状态、input/output tokens。
"""
import argparse
import json
import re
import socket
import socketserver
import threading
import time

HEADER_END = b"\r\n\r\n"
IMAGE_RE = re.compile(rb'"type"\s*:\s*"image"')
REQ_RE = re.compile(rb"^(GET|POST|PUT|DELETE|PATCH) (\S+) HTTP/1\.[01]")
STATUS_RE = re.compile(rb"^HTTP/1\.[01] (\d{3})")
TOKENS_RE = re.compile(rb'"(input_tokens|output_tokens)"\s*:\s*(\d+)')

STATE = {"log": None, "lock": threading.Lock(), "seq": 0, "upstream": 11446}


def emit(record):
    record["t"] = time.strftime("%H:%M:%S")
    with STATE["lock"]:
        STATE["seq"] += 1
        record["n"] = STATE["seq"]
        line = json.dumps(record, ensure_ascii=False)
        print(line, flush=True)
        if STATE["log"]:
            with open(STATE["log"], "a", encoding="utf-8") as f:
                f.write(line + "\n")


class RequestWatch:
    """客户端→引擎方向：认请求行与 Content-Length，数 body 里几张图。"""

    def __init__(self):
        self.buf = b""
        self.current = None

    def feed(self, chunk):
        self.buf += chunk
        while True:
            if self.current is None:
                idx = self.buf.find(HEADER_END)
                if idx < 0:
                    return
                head, self.buf = self.buf[:idx], self.buf[idx + len(HEADER_END):]
                m = REQ_RE.search(head)
                if not m:
                    continue
                length = 0
                cm = re.search(rb"(?i)content-length:\s*(\d+)", head)
                if cm:
                    length = int(cm.group(1))
                self.current = {
                    "method": m.group(1).decode(),
                    "path": m.group(2).decode(),
                    "request_body_bytes": length,
                    "image_blocks": 0,
                    "remaining": length,
                    "header_bytes": idx + len(HEADER_END),
                }
            if self.current["remaining"] <= 0:
                self.finish()
                continue
            take = self.buf[:self.current["remaining"]]
            self.buf = self.buf[len(take):]
            self.current["remaining"] -= len(take)
            self.current["image_blocks"] += len(IMAGE_RE.findall(take))
            if self.current["remaining"] <= 0:
                self.finish()

    def finish(self):
        req = self.current
        req.pop("remaining", None)
        self.current = None
        emit(req)


class ResponseWatch:
    """引擎→客户端方向：认状态行与 SSE 里的 token 用量。"""

    def __init__(self):
        self.pending_status = None

    def feed(self, chunk):
        sm = STATUS_RE.search(chunk)
        if sm:
            self.pending_status = int(sm.group(1))
            emit({"direction": "response", "status": self.pending_status})
        for name, value in TOKENS_RE.findall(chunk):
            emit({"direction": "response", "usage": {name.decode(): int(value)}})


def pump(src, dst, watcher):
    try:
        while True:
            data = src.recv(65536)
            if not data:
                break
            if watcher is not None:
                try:
                    watcher.feed(data)
                except Exception as e:      # 解析炸了也不能断转发
                    emit({"parse_error": repr(e)})
            dst.sendall(data)
    except OSError:
        pass
    finally:
        for sock in (src, dst):
            try:
                sock.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass


class Handler(socketserver.BaseRequestHandler):
    def handle(self):
        try:
            upstream = socket.create_connection(("127.0.0.1", STATE["upstream"]), timeout=10)
        except OSError as e:
            emit({"connect_error": repr(e)})
            return
        upstream.settimeout(None)
        req = RequestWatch()
        resp = ResponseWatch()
        t = threading.Thread(target=pump, args=(upstream, self.request, resp), daemon=True)
        t.start()
        pump(self.request, upstream, req)
        t.join(timeout=5)


class Server(socketserver.ThreadingTCPServer):
    daemon_threads = True
    allow_reuse_address = True


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--listen", type=int, default=11500)
    parser.add_argument("--upstream", type=int, default=11446)
    parser.add_argument("--log", default="")
    args = parser.parse_args()
    STATE["log"] = args.log or None
    STATE["upstream"] = args.upstream
    with Server(("127.0.0.1", args.listen), Handler) as srv:
        print("tap 127.0.0.1:%d -> 127.0.0.1:%d" % (args.listen, args.upstream), flush=True)
        srv.serve_forever()


if __name__ == "__main__":
    main()
