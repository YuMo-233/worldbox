#!/usr/bin/env python
"""G115-8：反复进出沙盘 20 轮，核对贴图创建/释放配对、GL 报错、结束状态。

走 aiscaffold 的 HTTP 端点，比 mcadb.cmd 快一个数量级：
  - 服务端指令（/worldbox enter|leave）只能灌聊天栏：/api/input/text + /api/input/key
  - 查询玩家维度：/api/state

判定：
  - 每轮 leave/enter 都要看到玩家维度真的翻过去（没翻就记失败，不空转）
  - 结束发 /worldbox view fade，读「贴图 建/废」两个计数必须相等
  - 日志里不许出现 GL 报错 / Exception / crash

用法：
    python tools/g115_cycles.py --cycles 20
    python tools/g115_cycles.py --cycles 20 --start leave
"""
from __future__ import annotations

import argparse
import http.client
import json
import re
import time


def _post(port: int, path: str, body: dict, timeout: float = 10.0) -> dict:
    payload = json.dumps(body).encode("utf-8")
    conn = http.client.HTTPConnection("127.0.0.1", port, timeout=timeout)
    try:
        conn.request("POST", path, body=payload, headers={"Content-Type": "application/json"})
        return json.loads(conn.getresponse().read().decode("utf-8", "replace") or "{}")
    finally:
        conn.close()


def _get(port: int, path: str, timeout: float = 10.0) -> dict:
    conn = http.client.HTTPConnection("127.0.0.1", port, timeout=timeout)
    try:
        conn.request("GET", path)
        return json.loads(conn.getresponse().read().decode("utf-8", "replace") or "{}")
    finally:
        conn.close()


def player_dimension(port: int) -> str:
    try:
        return str(_get(port, "/api/state").get("player", {}).get("dimension", ""))
    except Exception:  # noqa: BLE001
        return ""


def send_server_command(port: int, command: str) -> bool:
    """灌聊天栏发服务端指令。开聊天栏失败就重试（世界刚切完那一下会被吞）。"""
    for attempt in range(1, 4):
        opened = _post(port, "/api/input/text", {"text": command})
        if opened.get("openedChat") or opened.get("mode") == "screen":
            time.sleep(0.08)
            _post(port, "/api/input/key", {"key": "ENTER"})
            return True
        print(f"  chat 没开成（attempt {attempt}）：{opened}")
        time.sleep(0.8)
    return False


def wait_dimension(port: int, expected: str, timeout: float) -> tuple[bool, float]:
    start = time.time()
    while time.time() - start < timeout:
        if expected in player_dimension(port):
            return True, time.time() - start
        time.sleep(0.15)
    return False, time.time() - start


def read_log_tail(lines: int = 400) -> str:
    try:
        with open("run/logs/latest.log", "rb") as handle:
            handle.seek(0, 2)
            size = handle.tell()
            handle.seek(max(0, size - 300_000))
            chunk = handle.read()
    except OSError:
        return ""
    return chunk.decode("gbk", "replace")


def texture_counts(log_text: str) -> tuple[int, int]:
    """从日志里取最后一次 fade 收尾时的 建/废 计数。"""
    made = freed = -1
    for match in re.finditer(r"贴图 建/废=(\d+)/(\d+)", log_text):
        made, freed = int(match.group(1)), int(match.group(2))
    return made, freed


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--port", type=int, default=25641)
    parser.add_argument("--cycles", type=int, default=20)
    parser.add_argument("--start", choices=["leave", "enter"], default="leave")
    parser.add_argument("--timeout", type=float, default=30.0)
    args = parser.parse_args()

    sandbox = "worldbox:sandbox"
    current = player_dimension(args.port)
    print(f"start dimension={current!r} cycles={args.cycles} first={args.start}")
    if not current:
        print("拿不到玩家状态，退出")
        return 1

    order = ["leave", "enter"] if args.start == "leave" else ["enter", "leave"]
    failures: list[str] = []
    started = time.time()
    for cycle in range(1, args.cycles + 1):
        for action in order:
            target = sandbox if action == "enter" else "minecraft:overworld"
            before = player_dimension(args.port)
            if not send_server_command(args.port, f"/worldbox {action}"):
                failures.append(f"cycle {cycle} {action}: 聊天栏没打开")
                break
            ok, elapsed = wait_dimension(args.port, target, args.timeout)
            after = player_dimension(args.port)
            mark = "OK" if ok else "FAIL"
            print(f"cycle {cycle:02d} {action:5s} {before} -> {after} ({elapsed:.1f}s) {mark}")
            if not ok:
                failures.append(f"cycle {cycle} {action}: still {after!r}")
                # 失败后不要继续叠加，先回报
                break
            # 维度翻转立刻返回，但 600ms 过渡和新世界加载还在跑；等它收尾再发下一条
            time.sleep(1.2)
        if failures:
            break

    total = time.time() - started
    log_text = read_log_tail()
    made, freed = texture_counts(log_text)
    print(f"done in {total:.1f}s failures={len(failures)}")
    print(f"texture counters 建/废={made}/{freed}")

    diag_before = log_text.count("fade 贴图创建")
    _post(args.port, "/api/clientcommand", {"command": "/worldbox view fade"})
    time.sleep(0.4)
    log_after = read_log_tail()
    diag_lines = [line for line in log_after.splitlines() if "过渡状态=" in line]
    if diag_lines:
        print("diag: " + diag_lines[-1].split("]: ", 1)[-1])

    gl_errors = [
        line for line in log_after.splitlines()
        if re.search(r"GL error|GL_INVALID|Exception|crash|FATAL", line)
    ]
    print(f"GL/异常行 {len(gl_errors)} 条")
    for line in gl_errors[-5:]:
        print("  " + line[-160:])

    made_final, freed_final = texture_counts(log_after)
    print(f"final counters 建/废={made_final}/{freed_final}")
    if made_final != freed_final:
        failures.append(f"texture leak: {made_final}/{freed_final}")
    if gl_errors:
        failures.append("gl/exception lines present")
    print("RESULT " + ("PASS" if not failures else "FAIL " + "; ".join(failures)))
    return 0 if not failures else 2


if __name__ == "__main__":
    raise SystemExit(main())
