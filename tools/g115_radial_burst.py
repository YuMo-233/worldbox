#!/usr/bin/env python
"""G115 并行连拍：等日志出现 fade start 后，同时发 N 个截图请求。

为什么并行：aiscaffold 的 ScreenshotCapture 每帧只从队列里取一个请求
（`onRenderFrame` 里 `PENDING.poll()`），所以同时挂 N 个请求，服务端会把它
们摊到接下来 N 帧上拍 —— 相当于拿到了连续 N 帧，而不是「每张等上一张回来」。
600ms 的过渡里单线程串行只能拍到 2~3 帧，容易正好跨过中间态。

用法：
    python tools/g115_radial_burst.py --prefix enter --count 8 --command "/worldbox enter"
    python tools/g115_radial_burst.py --prefix leave --count 8 --command "/worldbox leave"
    python tools/g115_radial_burst.py --prefix phase --count 6 --command "/worldbox view force near"

产物：<outdir>/<prefix>-ref.png（过渡前）、<prefix>-1..N.png、<prefix>-post.png（1.5s 后）。
另外把每张的时间戳写成 <prefix>.manifest.tsv，便于跟日志里的 fade start 对表。
"""
from __future__ import annotations

import argparse
import concurrent.futures
import http.client
import os
import time

LOG_PATH = "run/logs/latest.log"


def now_ms() -> int:
    return int(time.time() * 1000)


def _json_str(value: str) -> str:
    out = ['"']
    for ch in value:
        if ch in ('"', "\\"):
            out.append("\\" + ch)
        elif ch == "\n":
            out.append("\\n")
        elif ch == "\t":
            out.append("\\t")
        elif ord(ch) < 0x20:
            out.append("\\u%04x" % ord(ch))
        else:
            out.append(ch)
    out.append('"')
    return "".join(out)


def post(port: int, path: str, body: str, timeout: float = 10.0) -> str:
    conn = http.client.HTTPConnection("127.0.0.1", port, timeout=timeout)
    try:
        conn.request(
            "POST",
            path,
            body=body.encode("utf-8"),
            headers={"Content-Type": "application/json", "Content-Length": str(len(body.encode("utf-8")))},
        )
        resp = conn.getresponse()
        return resp.read().decode("utf-8", "replace")
    finally:
        conn.close()


def send_command(port: int, command: str) -> None:
    out = post(port, "/api/clientcommand", '{"command":%s}' % _json_str(command))
    if "unknown_command" in out:
        post(port, "/api/input/text", '{"text":%s}' % _json_str(command))
        time.sleep(0.05)
        post(port, "/api/input/key", '{"key":"ENTER"}')
        print(f"command(chat) {command}")
    else:
        print(f"command {command} -> {out.strip()}")


def shot(port: int, path: str, timeout: float = 20.0) -> tuple[int, int, bool]:
    """返回 (完成时刻, 字节数, 是否 PNG)。服务端队列满了会回 JSON busy，照样落盘但不 label 成帧。"""
    conn = http.client.HTTPConnection("127.0.0.1", port, timeout=timeout)
    try:
        conn.request("GET", "/api/screen/shot")
        resp = conn.getresponse()
        payload = resp.read()
    finally:
        conn.close()
    with open(path, "wb") as handle:
        handle.write(payload)
    end = now_ms()
    return end, len(payload), payload[:8] == b"\x89PNG\r\n\x1a\n"


def wait_log(pattern: str, timeout: float) -> int | None:
    """从日志当前末尾开始等 pattern，返回命中时刻的毫秒时间戳。日志是 GBK。"""
    try:
        offset = os.path.getsize(LOG_PATH)
    except OSError:
        offset = 0
    deadline = time.time() + timeout
    while time.time() < deadline:
        try:
            with open(LOG_PATH, "rb") as handle:
                handle.seek(offset)
                chunk = handle.read()
        except OSError:
            chunk = b""
        if pattern in chunk.decode("gbk", "replace"):
            return now_ms()
        time.sleep(0.005)
    return None


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--port", type=int, default=25641)
    parser.add_argument("--outdir", default="docs/debug_shots/fade")
    parser.add_argument("--prefix", required=True)
    parser.add_argument("--count", type=int, default=8)
    parser.add_argument("--inflight", type=int, default=4,
                        help="同时在途的截图请求数；aiscaffold 的待处理上限就是 4，超了会回 busy")
    parser.add_argument("--command", default=None)
    parser.add_argument("--wait-log", default="fade start", help="等这个日志子串出现再开拍；空串=立即开拍")
    parser.add_argument("--wait-timeout", type=float, default=20.0)
    parser.add_argument("--delay-ms", type=float, default=0.0,
                        help="看到 fade start 之后再等这么多毫秒才开始挂截图（300ms 的视角段过渡用得上）")
    parser.add_argument("--spacing-ms", type=float, default=0.0,
                        help="每张截图请求之间隔这么多毫秒提交；0=同时挂满 inflight，>0=摊到不同帧")
    parser.add_argument("--post-delay", type=float, default=1.5)
    args = parser.parse_args()

    os.makedirs(args.outdir, exist_ok=True)
    manifest_path = os.path.join(args.outdir, f"{args.prefix}.manifest.tsv")
    lines: list[str] = []

    ref_path = os.path.join(args.outdir, f"{args.prefix}-ref.png")
    t_ref, ref_bytes, ref_png = shot(args.port, ref_path)
    lines.append(f"{t_ref}\tREF\t{ref_bytes}\t{ref_path}")
    print(f"ref t={t_ref} bytes={ref_bytes}")

    if args.command:
        send_command(args.port, args.command)

    if args.wait_log:
        marker = wait_log(args.wait_log, args.wait_timeout)
        if marker is None:
            print(f"WAIT_TIMEOUT 没等到 {args.wait_log}")
        else:
            print(f"marker '{args.wait_log}' at {marker}")

    paths = [os.path.join(args.outdir, f"{args.prefix}-{i}.png") for i in range(1, args.count + 1)]
    for path in paths:
        if os.path.exists(path):
            os.remove(path)

    if args.delay_ms > 0:
        time.sleep(args.delay_ms / 1000.0)
        print(f"delay {args.delay_ms:.0f}ms 后开拍")

    with concurrent.futures.ThreadPoolExecutor(max_workers=max(1, args.inflight)) as pool:
        futures = []
        for path in paths:
            futures.append(pool.submit(shot, args.port, path))
            if args.spacing_ms > 0:
                time.sleep(args.spacing_ms / 1000.0)
        for index, (path, future) in enumerate(zip(paths, futures), start=1):
            try:
                end, size, is_png = future.result(timeout=60)
            except Exception as exc:  # noqa: BLE001
                print(f"frame{index} FAILED {exc}")
                continue
            if not is_png:
                lines.append(f"{end}\tBUSY{index}\t{size}\t{path}")
                print(f"frame{index} BUSY t={end} bytes={size}（服务端队列满了）")
                continue
            lines.append(f"{end}\tFRAME{index}\t{size}\t{path}")
            print(f"frame{index} t={end} bytes={size}")

    if args.post_delay > 0:
        time.sleep(args.post_delay)
        post_path = os.path.join(args.outdir, f"{args.prefix}-post.png")
        t_post, post_bytes, post_png = shot(args.port, post_path)
        lines.append(f"{t_post}\tPOST\t{post_bytes}\t{post_path}")
        print(f"post t={t_post} bytes={post_bytes}")

    with open(manifest_path, "w", encoding="utf-8") as handle:
        handle.write("timestamp_ms\tslot\tbytes\tpath\n")
        handle.write("\n".join(lines) + "\n")
    print(f"manifest={manifest_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
